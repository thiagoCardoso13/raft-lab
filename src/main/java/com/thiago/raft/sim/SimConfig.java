package com.thiago.raft.sim;

import java.util.Random;

/**
 * The shape of one simulated run. In a hunter run the nemesis mostly crashes leaders right after they accept a
 * command, to leave entries on a minority of the nodes. Everything derives from the seed, so a seed is a
 * complete bug report. maxBatch is how many log entries one AppendEntries may carry; with 1, a follower
 * acknowledges an old entry before the no-op that follows it.
 */
public record SimConfig(int nodes, int clients, int keys, int opsPerClient, long faultMs, long quiesceMs, int tickMs,
        int latMin, int latMax, double spikeProb, int spikeMax, double dropProb, double dupProb, int clientTimeoutMs,
        int maxBatch, boolean hunter) {

    public static SimConfig forSeed(long seed) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L + 12345);
        int nodes = r.nextInt(3) == 0 ? 5 : (r.nextBoolean() ? 3 : 5);
        return new SimConfig(
                nodes,
                3 + r.nextInt(3),
                2 + r.nextInt(2),
                60,
                12_000 + r.nextInt(8_000),
                10_000,
                5,
                1,
                8 + r.nextInt(12),
                0.02 + r.nextDouble() * 0.04,
                150,
                0.02 + r.nextDouble() * 0.08,
                0.02 + r.nextDouble() * 0.04,
                600,
                new int[] {1, 2, 64}[r.nextInt(3)],
                r.nextInt(3) == 0);
    }
}
