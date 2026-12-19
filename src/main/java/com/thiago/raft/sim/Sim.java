package com.thiago.raft.sim;

import com.thiago.raft.Command;
import com.thiago.raft.LogEntry;
import com.thiago.raft.MemStorage;
import com.thiago.raft.Message;
import com.thiago.raft.Node;
import com.thiago.raft.Op;
import com.thiago.raft.Role;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;

/**
 * A whole cluster in one thread, on a clock that only moves when the simulator says so. Messages travel through
 * a network that delays, reorders, duplicates and drops them; a nemesis cuts the network into groups and
 * crashes nodes; clients keep issuing puts and gets and retry what times out. Everything random comes from one
 * seed, so a run can be repeated exactly.
 */
public final class Sim {

    /** Something worth drawing on a timeline: a role change, a crash, a partition, a finished operation. */
    public record Event(long time, String kind, int node, String detail) {
    }

    private record Scheduled(long time, long order, Runnable action) {
    }

    private static final long MAX_EVENTS = 3_000_000;

    private final long seed;
    private final SimConfig cfg;
    private final Node.Config nodeCfg;
    private final Random rng;
    private final boolean verbose;

    private final PriorityQueue<Scheduled> queue = new PriorityQueue<>((a, b) ->
            a.time() != b.time() ? Long.compare(a.time(), b.time()) : Long.compare(a.order(), b.order()));
    private long order;
    private long now;

    private final int n;
    private final MemStorage[] storage;
    private final Node[] nodes;
    private final boolean[] up;
    private final int[] group;
    private double dropProb;
    private double dupProb;
    private double spikeProb;
    /** When set, the next leader to accept a command is crashed a few milliseconds later. */
    private boolean trap;

    private final Invariants invariants;
    private final History history = new History();
    private final Client[] clients;
    private final Map<String, Long> waiters = new HashMap<>();
    private final RunResult.Stats stats = new RunResult.Stats();
    private final ArrayDeque<String> trace = new ArrayDeque<>();
    private final List<Event> timeline = new ArrayList<>();
    private final long end;
    private final long stopIssuing;

    public Sim(long seed) {
        this(seed, SimConfig.forSeed(seed), false);
    }

    public Sim(long seed, SimConfig cfg, boolean verbose) {
        this.seed = seed;
        this.cfg = cfg;
        this.verbose = verbose;
        this.rng = new Random(seed);
        this.nodeCfg = new Node.Config(50, 300, 600, cfg.maxBatch());
        this.n = cfg.nodes();
        this.storage = new MemStorage[n];
        this.nodes = new Node[n];
        this.up = new boolean[n];
        this.group = new int[n];
        this.dropProb = cfg.dropProb();
        this.dupProb = cfg.dupProb();
        this.spikeProb = cfg.spikeProb();
        this.end = cfg.faultMs() + cfg.quiesceMs();
        this.stopIssuing = cfg.faultMs() + cfg.quiesceMs() / 2;
        for (int i = 0; i < n; i++) {
            storage[i] = new MemStorage();
        }
        this.invariants = new Invariants(n, storage);
        this.clients = new Client[cfg.clients()];
    }

    // ---- running ----

    public RunResult run() {
        Violation violation = null;
        try {
            for (int i = 0; i < n; i++) {
                boot(i);
            }
            at(cfg.tickMs(), this::tickAll);
            at(500 + rng.nextInt(500), this::nemesis);
            at(cfg.faultMs(), this::quiesce);
            for (int c = 0; c < clients.length; c++) {
                clients[c] = new Client("c" + c);
                Client client = clients[c];
                at(rng.nextInt(300), client::next);
            }
            long events = 0;
            while (!queue.isEmpty() && queue.peek().time() <= end) {
                Scheduled s = queue.poll();
                now = s.time();
                s.action().run();
                if (++events > MAX_EVENTS) {
                    throw new Violation("runaway", now, "more than " + MAX_EVENTS + " events: the cluster is flooding itself");
                }
            }
            now = end;
            finalChecks();
        } catch (Violation v) {
            violation = v;
        } catch (RuntimeException e) {
            violation = new Violation("crash", now, "a node threw " + e);
        }
        stats.invariantChecks = invariants.checks();
        stats.opsInvoked = history.calls().size();
        stats.opsDone = history.calls().size() - history.pending();
        stats.endTime = now;
        return new RunResult(seed, n, violation, stats, List.copyOf(trace), List.copyOf(timeline));
    }

    private void at(long time, Runnable action) {
        queue.add(new Scheduled(time, order++, action));
    }

    private void after(long delay, Runnable action) {
        at(now + delay, action);
    }

    private void tickAll() {
        for (int i = 0; i < n; i++) {
            if (up[i]) {
                nodes[i].tick(now);
            }
        }
        if (now % 200 < cfg.tickMs()) {
            invariants.scan(now, nodes);
        }
        after(cfg.tickMs(), this::tickAll);
    }

    // ---- nodes ----

    private void boot(int i) {
        storage[i].onRestart();
        Node.Out out = (to, m) -> send(i, to, m);
        Node.Listener listener = new Node.Listener() {
            @Override
            public void roleChanged(int node, Role role, long term) {
                onRole(node, role, term);
            }

            @Override
            public void applied(int node, long index, LogEntry entry, String result) {
                onApplied(node, index, entry, result);
            }
        };
        nodes[i] = new Node(i, n, storage[i], out, new Random(rng.nextLong()), nodeCfg, listener);
        up[i] = true;
        nodes[i].start(now);
    }

    private void onRole(int node, Role role, long term) {
        timeline.add(new Event(now, role.name().toLowerCase(), node, "term " + term));
        log("n" + node + " " + role.name().toLowerCase() + " term " + term);
        if (role == Role.CANDIDATE) {
            stats.elections++;
        } else if (role == Role.LEADER) {
            stats.leadersElected++;
            invariants.becameLeader(now, node, term);
        }
    }

    private void onApplied(int node, long index, LogEntry entry, String result) {
        invariants.applied(now, node, nodes[node].term(), index, entry);
        Command c = entry.command();
        if (c.op() == Op.NOOP) {
            return;
        }
        String key = node + "/" + c.client();
        Long waiting = waiters.get(key);
        if (waiting != null && waiting == c.seq() && nodes[node].role() == Role.LEADER) {
            waiters.remove(key);
            stats.committed++;
            reply(c.client(), c.seq(), result);
        }
    }

    private void crash(int i) {
        if (!up[i]) {
            return;
        }
        up[i] = false;
        nodes[i] = null;
        waiters.keySet().removeIf(k -> k.startsWith(i + "/"));
        stats.crashes++;
        timeline.add(new Event(now, "down", i, ""));
        log("n" + i + " crashed");
    }

    private void restart(int i) {
        if (up[i]) {
            return;
        }
        boot(i);
        timeline.add(new Event(now, "restart", i, ""));
        log("n" + i + " restarted");
    }

    // ---- network ----

    private void send(int from, int to, Message m) {
        stats.messages++;
        if (group[from] != group[to]) {
            stats.partitionedAway++;
            return;
        }
        if (rng.nextDouble() < dropProb) {
            stats.dropped++;
            return;
        }
        deliverLater(from, to, m);
        if (rng.nextDouble() < dupProb) {
            stats.duplicated++;
            deliverLater(from, to, m);
        }
    }

    private void deliverLater(int from, int to, Message m) {
        long latency = cfg.latMin() + rng.nextInt(cfg.latMax() - cfg.latMin() + 1);
        if (rng.nextDouble() < spikeProb) {
            latency += rng.nextInt(cfg.spikeMax());
        }
        after(latency, () -> {
            if (up[to]) {
                if (verbose) {
                    log("n" + from + " -> n" + to + " " + m);
                }
                nodes[to].receive(m, now);
            }
        });
    }

    private int networkDelay() {
        return cfg.latMin() + rng.nextInt(cfg.latMax() - cfg.latMin() + 1);
    }

    // ---- nemesis ----

    private void nemesis() {
        if (now >= cfg.faultMs()) {
            return;
        }
        int r = rng.nextInt(100);
        if (cfg.hunter() && r < 45) {
            trap = true;
            log("trap armed: the next leader to accept a command is crashed right after");
        } else if (r < 22) {
            isolate(rng.nextBoolean() ? leader() : rng.nextInt(n));
        } else if (r < 38) {
            split();
        } else if (r < 52) {
            heal();
        } else if (r < 78) {
            int victim = rng.nextBoolean() ? leader() : rng.nextInt(n);
            crash(victim);
            if (victim >= 0) {
                after(100 + rng.nextInt(2500), () -> restart(victim));
            }
        } else if (r < 86) {
            trap = true;
            log("trap armed: the next leader to accept a command is crashed right after");
        } else if (r < 94) {
            double before = dropProb;
            dropProb = 0.35;
            after(400 + rng.nextInt(1200), () -> dropProb = now < cfg.faultMs() ? before : 0);
            log("network drops 35% of messages");
        } else {
            int a = rng.nextInt(n);
            int b = (a + 1 + rng.nextInt(n - 1)) % n;
            crash(a);
            crash(b);
            after(200 + rng.nextInt(2000), () -> {
                restart(a);
                restart(b);
            });
        }
        after(300 + rng.nextInt(1200), this::nemesis);
    }

    private int leader() {
        int best = -1;
        for (int i = 0; i < n; i++) {
            if (up[i] && nodes[i].role() == Role.LEADER && (best < 0 || nodes[i].term() > nodes[best].term())) {
                best = i;
            }
        }
        return best < 0 ? rng.nextInt(n) : best;
    }

    private void isolate(int victim) {
        Arrays.fill(group, 0);
        group[victim] = 1;
        stats.partitions++;
        timeline.add(new Event(now, "partition", victim, describeGroups()));
        log("partition: n" + victim + " alone");
    }

    private void split() {
        int groups = n >= 5 && rng.nextInt(3) == 0 ? 3 : 2;
        int[] g = new int[n];
        do {
            for (int i = 0; i < n; i++) {
                g[i] = rng.nextInt(groups);
            }
        } while (Arrays.stream(g).distinct().count() < 2);
        System.arraycopy(g, 0, group, 0, n);
        stats.partitions++;
        timeline.add(new Event(now, "partition", -1, describeGroups()));
        log("partition: " + describeGroups());
    }

    private void heal() {
        if (Arrays.stream(group).anyMatch(x -> x != 0)) {
            Arrays.fill(group, 0);
            timeline.add(new Event(now, "heal", -1, ""));
            log("network healed");
        }
    }

    private String describeGroups() {
        StringBuilder sb = new StringBuilder();
        for (int g = 0; g < 3; g++) {
            StringBuilder members = new StringBuilder();
            for (int i = 0; i < n; i++) {
                if (group[i] == g) {
                    members.append(members.length() == 0 ? "" : ",").append("n").append(i);
                }
            }
            if (members.length() > 0) {
                sb.append(sb.length() == 0 ? "" : " | ").append(members);
            }
        }
        return sb.toString();
    }

    /** End of the faults: a healthy network, every node running, so the cluster has to settle. */
    private void quiesce() {
        heal();
        dropProb = 0;
        dupProb = 0;
        spikeProb = 0;
        for (int i = 0; i < n; i++) {
            restart(i);
        }
        timeline.add(new Event(now, "quiet", -1, ""));
        log("faults stop");
    }

    // ---- clients ----

    private void reply(String client, long seq, String result) {
        if (rng.nextDouble() < dropProb) {
            stats.dropped++;
            return;
        }
        Client c = clients[Integer.parseInt(client.substring(1))];
        after(networkDelay(), () -> c.onReply(seq, result));
    }

    private void request(Client c, int target, Command cmd, int attempt) {
        if (rng.nextDouble() < dropProb) {
            stats.dropped++;
            return;
        }
        after(networkDelay(), () -> {
            if (!up[target]) {
                return;
            }
            Node.Proposal p = nodes[target].propose(cmd, now);
            if (p.accepted()) {
                waiters.put(target + "/" + cmd.client(), cmd.seq());
                if (trap && now < cfg.faultMs()) {
                    trap = cfg.hunter() && rng.nextInt(10) < 7;
                    after(1 + rng.nextInt(4), () -> crash(target));
                    after(300 + rng.nextInt(2500), () -> restart(target));
                }
            } else if (rng.nextDouble() >= dropProb) {
                int hint = p.leaderHint();
                after(networkDelay(), () -> c.onRedirect(cmd.seq(), attempt, hint));
            }
        });
    }

    private final class Client {
        final String id;
        long seq;
        int done;
        int attempt;
        int target;
        boolean waiting;
        Command cmd;
        History.Call call;

        Client(String id) {
            this.id = id;
        }

        void next() {
            if (now >= stopIssuing || done >= cfg.opsPerClient()) {
                return;
            }
            seq++;
            String key = "k" + rng.nextInt(cfg.keys());
            if (rng.nextBoolean()) {
                String value = id + "." + seq;
                cmd = Command.put(id, seq, key, value);
                call = history.invoke(id, seq, Op.PUT, key, value, now);
            } else {
                cmd = Command.get(id, seq, key);
                call = history.invoke(id, seq, Op.GET, key, "", now);
            }
            waiting = true;
            target = rng.nextInt(n);
            send();
        }

        void send() {
            int a = ++attempt;
            long s = seq;
            request(this, target, cmd, a);
            after(cfg.clientTimeoutMs(), () -> {
                if (waiting && seq == s && attempt == a) {
                    stats.retries++;
                    target = rng.nextInt(n);
                    send();
                }
            });
        }

        void onRedirect(long s, int a, int hint) {
            if (waiting && seq == s && attempt == a) {
                target = hint >= 0 && hint < n ? hint : rng.nextInt(n);
                after(20, () -> {
                    if (waiting && seq == s && attempt == a) {
                        send();
                    }
                });
            }
        }

        void onReply(long s, String result) {
            if (!waiting || seq != s) {
                return;
            }
            waiting = false;
            done++;
            history.complete(call, result, now);
            timeline.add(new Event(now, "op", -1, id));
            after(10 + rng.nextInt(120), this::next);
        }
    }

    // ---- the end of a run ----

    private void finalChecks() {
        long leaders = 0;
        long term = -1;
        for (int i = 0; i < n; i++) {
            if (nodes[i].role() == Role.LEADER) {
                if (nodes[i].term() > term) {
                    term = nodes[i].term();
                    leaders = 0;
                }
                if (nodes[i].term() == term) {
                    leaders++;
                }
            }
        }
        if (leaders != 1) {
            throw new Violation("liveness", now, "after the faults stopped there were " + leaders + " leaders");
        }
        if (history.pending() > 0) {
            StringBuilder sb = new StringBuilder();
            for (History.Call c : history.calls()) {
                if (!c.done && sb.length() < 300) {
                    sb.append(c).append("; ");
                }
            }
            throw new Violation("liveness", now, history.pending() + " operations never got an answer: " + sb);
        }
        long commit = nodes[0].commitIndex();
        Map<String, String> data = nodes[0].data();
        for (int i = 1; i < n; i++) {
            if (nodes[i].commitIndex() != commit || !nodes[i].data().equals(data)) {
                throw new Violation("convergence", now, "node " + i + " ended with commit index "
                        + nodes[i].commitIndex() + " and node 0 with " + commit + ", or a different state");
            }
        }
        Linearizability.Result lin = Linearizability.check(history.calls());
        stats.searchStates = lin.explored();
        stats.searchGaveUp = lin.gaveUp();
        if (!lin.ok() && !lin.gaveUp()) {
            throw new Violation("linearizability", now, "key " + lin.key() + ": " + lin.detail());
        }
    }

    private void log(String line) {
        trace.addLast(String.format("%7d ms  %s", now, line));
        if (trace.size() > 400) {
            trace.removeFirst();
        }
    }

    public History history() {
        return history;
    }

    public SimConfig config() {
        return cfg;
    }
}
