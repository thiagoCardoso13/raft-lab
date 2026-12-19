package com.thiago.raft;

import com.thiago.raft.Message.AppendEntries;
import com.thiago.raft.Message.AppendReply;
import com.thiago.raft.Message.RequestVote;
import com.thiago.raft.Message.VoteReply;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * One Raft server. It owns no thread and no clock: the caller feeds it time with {@link #tick} and messages
 * with {@link #receive}, and it answers through {@link Out}. That is what lets a simulator run it
 * deterministically.
 */
public final class Node {

    /** Where outgoing messages go. Delivery is not guaranteed. */
    public interface Out {
        void send(int to, Message message);
    }

    /** Observers, used by the tests and the simulator. */
    public interface Listener {
        default void roleChanged(int node, Role role, long term) {
        }

        default void applied(int node, long index, LogEntry entry, String result) {
        }
    }

    public record Config(int heartbeatMs, int electionMinMs, int electionMaxMs, int maxBatch) {
        public static Config defaults() {
            return new Config(50, 300, 600, 64);
        }
    }

    /** The answer to {@link #propose}: accepted with a log index, or refused with a guess of who leads. */
    public record Proposal(boolean accepted, long index, int leaderHint) {
    }

    private final int id;
    private final int n;
    private final Storage st;
    private final Out out;
    private final Random rng;
    private final Config cfg;
    private final Listener listener;
    private final KvStateMachine sm = new KvStateMachine();

    private Role role = Role.FOLLOWER;
    private int leaderId = -1;
    private long commitIndex;
    private long lastApplied;
    private long electionDeadline;
    private long nextHeartbeat;
    private final long[] nextIndex;
    private final long[] matchIndex;
    private final boolean[] voted;

    public Node(int id, int n, Storage storage, Out out, Random rng, Config cfg, Listener listener) {
        this.id = id;
        this.n = n;
        this.st = storage;
        this.out = out;
        this.rng = rng;
        this.cfg = cfg;
        this.listener = listener;
        this.nextIndex = new long[n];
        this.matchIndex = new long[n];
        this.voted = new boolean[n];
    }

    /** Starts the election timer. Call once, when the node boots or restarts. */
    public void start(long now) {
        resetElectionTimer(now);
    }

    public void tick(long now) {
        if (role == Role.LEADER) {
            if (now >= nextHeartbeat) {
                broadcastAppend(now);
            }
        } else if (now >= electionDeadline) {
            startElection(now);
        }
    }

    public void receive(Message m, long now) {
        if (m.term() > st.term()) {
            st.setTermAndVote(m.term(), -1);
            stepDown();
        }
        switch (m) {
            case RequestVote rv -> onRequestVote(rv, now);
            case VoteReply vr -> onVoteReply(vr, now);
            case AppendEntries ae -> onAppendEntries(ae, now);
            case AppendReply ar -> onAppendReply(ar, now);
        }
    }

    /** A client command. Only the leader accepts it, and it is applied once it is committed. */
    public Proposal propose(Command command, long now) {
        if (role != Role.LEADER) {
            return new Proposal(false, 0, leaderId);
        }
        st.append(new LogEntry(st.term(), command));
        matchIndex[id] = st.lastIndex();
        if (n == 1) {
            advanceCommit();
        }
        broadcastAppend(now);
        return new Proposal(true, st.lastIndex(), id);
    }

    // ---- elections ----

    private void startElection(long now) {
        role = Role.CANDIDATE;
        leaderId = -1;
        st.setTermAndVote(st.term() + 1, id);
        Arrays.fill(voted, false);
        voted[id] = true;
        resetElectionTimer(now);
        listener.roleChanged(id, role, st.term());
        if (votes() >= majority()) {
            becomeLeader(now);
            return;
        }
        long lastIndex = st.lastIndex();
        for (int p = 0; p < n; p++) {
            if (p != id) {
                out.send(p, new RequestVote(id, st.term(), lastIndex, st.termAt(lastIndex)));
            }
        }
    }

    private void onRequestVote(RequestVote rv, long now) {
        boolean grant = false;
        if (rv.term() == st.term()
                && (st.votedFor() == -1 || st.votedFor() == rv.from())
                && upToDate(rv.lastLogTerm(), rv.lastLogIndex())) {
            st.setTermAndVote(st.term(), rv.from());
            grant = true;
            resetElectionTimer(now);
        }
        out.send(rv.from(), new VoteReply(id, st.term(), grant));
    }

    /** Is a log that ends with (lastTerm, lastIndex) at least as up to date as ours? */
    private boolean upToDate(long lastTerm, long lastIndex) {
        long myLastTerm = st.termAt(st.lastIndex());
        return lastTerm > myLastTerm || (lastTerm == myLastTerm && lastIndex >= st.lastIndex());
    }

    private void onVoteReply(VoteReply vr, long now) {
        if (role != Role.CANDIDATE || vr.term() != st.term() || !vr.granted()) {
            return;
        }
        voted[vr.from()] = true;
        if (votes() >= majority()) {
            becomeLeader(now);
        }
    }

    private void becomeLeader(long now) {
        role = Role.LEADER;
        leaderId = id;
        Arrays.fill(nextIndex, st.lastIndex() + 1);
        Arrays.fill(matchIndex, 0);
        listener.roleChanged(id, role, st.term());
        // A leader may only count replicas for entries of its own term, so it opens the term with one.
        st.append(new LogEntry(st.term(), Command.noop()));
        matchIndex[id] = st.lastIndex();
        if (n == 1) {
            advanceCommit();
        }
        broadcastAppend(now);
    }

    private void stepDown() {
        if (role != Role.FOLLOWER) {
            role = Role.FOLLOWER;
            listener.roleChanged(id, role, st.term());
        }
        leaderId = -1;
    }

    // ---- replication ----

    private void broadcastAppend(long now) {
        nextHeartbeat = now + cfg.heartbeatMs();
        for (int p = 0; p < n; p++) {
            if (p != id) {
                sendAppend(p);
            }
        }
    }

    private void sendAppend(int p) {
        long next = nextIndex[p];
        long prev = next - 1;
        List<LogEntry> entries = st.slice(next, Math.min(st.lastIndex(), next + cfg.maxBatch() - 1));
        out.send(p, new AppendEntries(id, st.term(), prev, st.termAt(prev), entries, commitIndex));
    }

    private void onAppendEntries(AppendEntries ae, long now) {
        if (ae.term() < st.term()) {
            out.send(ae.from(), new AppendReply(id, st.term(), false, 0, 0));
            return;
        }
        if (role != Role.FOLLOWER) {
            role = Role.FOLLOWER;
            listener.roleChanged(id, role, st.term());
        }
        leaderId = ae.from();
        resetElectionTimer(now);

        long prev = ae.prevLogIndex();
        if (prev > st.lastIndex()) {
            out.send(ae.from(), new AppendReply(id, st.term(), false, 0, st.lastIndex() + 1));
            return;
        }
        if (st.termAt(prev) != ae.prevLogTerm()) {
            long conflictTerm = st.termAt(prev);
            long hint = prev;
            while (hint > 1 && st.termAt(hint - 1) == conflictTerm) {
                hint--;
            }
            out.send(ae.from(), new AppendReply(id, st.term(), false, 0, hint));
            return;
        }
        long index = prev;
        for (LogEntry e : ae.entries()) {
            index++;
            if (index <= st.lastIndex()) {
                if (st.termAt(index) != e.term()) {
                    st.truncateFrom(index);
                    st.append(e);
                }
            } else {
                st.append(e);
            }
        }
        long lastNew = prev + ae.entries().size();
        long newCommit = Math.min(ae.leaderCommit(), lastNew);
        if (newCommit > commitIndex) {
            commitIndex = newCommit;
            applyCommitted();
        }
        out.send(ae.from(), new AppendReply(id, st.term(), true, lastNew, 0));
    }

    private void onAppendReply(AppendReply ar, long now) {
        if (role != Role.LEADER || ar.term() != st.term()) {
            return;
        }
        int p = ar.from();
        if (ar.success()) {
            matchIndex[p] = Math.max(matchIndex[p], ar.matchIndex());
            nextIndex[p] = matchIndex[p] + 1;
            advanceCommit();
            if (nextIndex[p] <= st.lastIndex()) {
                sendAppend(p);
            }
        } else {
            nextIndex[p] = Math.max(1, Math.min(ar.hint(), nextIndex[p] - 1));
            sendAppend(p);
        }
    }

    /** Commits the highest entry of the current term that a majority holds. Older entries commit with it. */
    private void advanceCommit() {
        for (long index = st.lastIndex(); index > commitIndex; index--) {
            if (st.termAt(index) != st.term()) {
                break;
            }
            int count = 0;
            for (int p = 0; p < n; p++) {
                if (matchIndex[p] >= index) {
                    count++;
                }
            }
            if (count >= majority()) {
                commitIndex = index;
                applyCommitted();
                break;
            }
        }
    }

    private void applyCommitted() {
        while (lastApplied < commitIndex) {
            lastApplied++;
            LogEntry e = st.entry(lastApplied);
            String result = sm.apply(e.command());
            listener.applied(id, lastApplied, e, result);
        }
    }

    // ---- helpers and read access ----

    private void resetElectionTimer(long now) {
        electionDeadline = now + cfg.electionMinMs() + rng.nextInt(cfg.electionMaxMs() - cfg.electionMinMs() + 1);
    }

    private int votes() {
        int count = 0;
        for (boolean v : voted) {
            if (v) {
                count++;
            }
        }
        return count;
    }

    private int majority() {
        return n / 2 + 1;
    }

    public int id() {
        return id;
    }

    public Role role() {
        return role;
    }

    public long term() {
        return st.term();
    }

    public int leaderId() {
        return leaderId;
    }

    public long commitIndex() {
        return commitIndex;
    }

    public long lastApplied() {
        return lastApplied;
    }

    public Map<String, String> data() {
        return sm.snapshot();
    }
}
