package com.thiago.raft.sim;

import java.util.List;

/** The outcome of one simulated run. violation is null when every check passed. */
public record RunResult(long seed, int nodes, Violation violation, Stats stats, List<String> trace,
        List<Sim.Event> timeline) {

    public boolean ok() {
        return violation == null;
    }

    /** Counters of what happened during the run. */
    public static final class Stats {
        public long messages;
        public long dropped;
        public long partitionedAway;
        public long duplicated;
        public int elections;
        public int leadersElected;
        public int crashes;
        public int partitions;
        public int opsInvoked;
        public int opsDone;
        public int retries;
        public long committed;
        public long invariantChecks;
        public long searchStates;
        public boolean searchGaveUp;
        public long endTime;
    }
}
