package com.thiago.raft.sim;

import java.util.Locale;

/**
 * Runs one seed and tells the story of the cluster: who led when, what the nemesis did, and what the checks found.
 *
 * <pre>
 * java -cp target/classes com.thiago.raft.sim.Demo SEED
 * </pre>
 */
public final class Demo {

    private Demo() {
    }

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1;
        SimConfig cfg = SimConfig.forSeed(seed);
        Sim sim = new Sim(seed);
        RunResult r = sim.run();
        System.out.printf(Locale.ROOT, "seed %d: %d nodes, %d clients, faults for %.1f s, then %.1f s of quiet%n", seed,
                cfg.nodes(), cfg.clients(), cfg.faultMs() / 1000.0, cfg.quiesceMs() / 1000.0);
        int candidates = 0;
        for (Sim.Event e : r.timeline()) {
            switch (e.kind()) {
                case "candidate" -> candidates++;
                case "leader" -> line(e, "n" + e.node() + " is leader of " + e.detail());
                case "partition" -> line(e, "network cut: " + e.detail());
                case "heal" -> line(e, "network healed");
                case "down" -> line(e, "n" + e.node() + " crashed");
                case "restart" -> line(e, "n" + e.node() + " restarted");
                case "quiet" -> line(e, "faults stop");
                default -> {
                }
            }
        }
        RunResult.Stats s = r.stats();
        System.out.printf(Locale.ROOT, "%d elections, %d leaders, %d crashes, %d partitions, %d messages (%d dropped)%n",
                s.elections, s.leadersElected, s.crashes, s.partitions, s.messages, s.dropped);
        System.out.printf(Locale.ROOT, "%d operations from %d clients, %d answered, %d retries%n", s.opsInvoked,
                cfg.clients(), s.opsDone, s.retries);
        if (r.ok()) {
            System.out.printf(Locale.ROOT, "%d invariant checks passed%n", s.invariantChecks);
            System.out.printf(Locale.ROOT, "linearizable: yes (%d search states)%n", s.searchStates);
        } else {
            System.out.printf(Locale.ROOT, "VIOLATION %s at %.3f s: %s%n", r.violation().kind(),
                    r.violation().time() / 1000.0, r.violation().getMessage());
        }
    }

    private static void line(Sim.Event e, String text) {
        System.out.printf(Locale.ROOT, "%7.3f s  %s%n", e.time() / 1000.0, text);
    }
}
