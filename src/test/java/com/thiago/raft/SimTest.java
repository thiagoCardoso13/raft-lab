package com.thiago.raft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thiago.raft.sim.Invariants;
import com.thiago.raft.sim.RunResult;
import com.thiago.raft.sim.Sim;
import com.thiago.raft.sim.SimConfig;
import com.thiago.raft.sim.Violation;
import org.junit.jupiter.api.Test;

class SimTest {

    @Test
    void theSameSeedGivesTheSameRun() {
        RunResult a = new Sim(42).run();
        RunResult b = new Sim(42).run();
        assertEquals(a.trace(), b.trace());
        assertEquals(a.stats().messages, b.stats().messages);
        assertEquals(a.stats().opsDone, b.stats().opsDone);
        assertEquals(a.timeline(), b.timeline());
    }

    @Test
    void differentSeedsGiveDifferentRuns() {
        assertNotEquals(new Sim(1).run().stats().messages, new Sim(2).run().stats().messages);
    }

    @Test
    void theRunsHaveRealFaultsAndRealWork() {
        long crashes = 0;
        long partitions = 0;
        long dropped = 0;
        long duplicated = 0;
        long leaders = 0;
        for (long seed = 1; seed <= 20; seed++) {
            RunResult r = new Sim(seed).run();
            assertNull(r.violation());
            assertTrue(r.stats().opsDone > 20, "seed " + seed + " did too little work");
            assertEquals(r.stats().opsInvoked, r.stats().opsDone, "after the faults stop, every operation is answered");
            crashes += r.stats().crashes;
            partitions += r.stats().partitions;
            dropped += r.stats().dropped;
            duplicated += r.stats().duplicated;
            leaders += r.stats().leadersElected;
        }
        assertTrue(crashes > 20 && partitions > 20 && dropped > 100 && duplicated > 100 && leaders > 40);
    }

    @Test
    void threeHundredSeedsPass() {
        for (long seed = 1; seed <= 300; seed++) {
            RunResult r = new Sim(seed).run();
            assertNull(r.violation(), "seed " + seed + (r.violation() == null ? "" : ": " + r.violation().getMessage()));
        }
    }

    @Test
    void configurationsVaryWithTheSeed() {
        boolean three = false;
        boolean five = false;
        for (long seed = 0; seed < 50; seed++) {
            int n = SimConfig.forSeed(seed).nodes();
            three |= n == 3;
            five |= n == 5;
        }
        assertTrue(three && five);
    }

    // ---- the checkers must fail when they should ----

    private static Invariants invariants(int n, MemStorage[] storage) {
        for (int i = 0; i < n; i++) {
            storage[i] = new MemStorage();
        }
        return new Invariants(n, storage);
    }

    private static LogEntry entry(long term, String value) {
        return new LogEntry(term, Command.put("c", term, "k", value));
    }

    @Test
    void twoLeadersInOneTermAreCaught() {
        Invariants inv = invariants(3, new MemStorage[3]);
        inv.becameLeader(0, 0, 4);
        inv.becameLeader(1, 0, 5);
        Violation v = assertThrows(Violation.class, () -> inv.becameLeader(2, 1, 4));
        assertEquals("election safety", v.kind());
    }

    @Test
    void twoDifferentEntriesAtOneCommittedIndexAreCaught() {
        Invariants inv = invariants(3, new MemStorage[3]);
        inv.applied(0, 0, 1, 1, entry(1, "a"));
        inv.applied(1, 1, 1, 1, entry(1, "a"));
        Violation v = assertThrows(Violation.class, () -> inv.applied(2, 2, 1, 1, entry(1, "b")));
        assertEquals("state machine safety", v.kind());
    }

    @Test
    void aLeaderWithoutACommittedEntryIsCaught() {
        MemStorage[] storage = new MemStorage[3];
        Invariants inv = invariants(3, storage);
        storage[0].append(entry(1, "a"));
        inv.applied(0, 0, 1, 1, entry(1, "a"));
        Violation v = assertThrows(Violation.class, () -> inv.becameLeader(5, 1, 2));
        assertEquals("leader completeness", v.kind());
    }

    @Test
    void aStaleLeaderOfAnOlderTermIsNotBlamedForALaterCommit() {
        MemStorage[] storage = new MemStorage[3];
        Invariants inv = invariants(3, storage);
        inv.applied(0, 0, 5, 1, entry(5, "a"));
        inv.becameLeader(5, 1, 4);
    }

    @Test
    void logsThatAgreeOnAnEntryButDifferBeforeItAreCaught() {
        MemStorage[] storage = new MemStorage[3];
        Invariants inv = invariants(3, storage);
        storage[0].append(entry(1, "a"));
        storage[0].append(entry(2, "x"));
        storage[1].append(entry(1, "b"));
        storage[1].append(entry(2, "x"));
        Violation v = assertThrows(Violation.class, () -> inv.scan(0, new Node[3]));
        assertEquals("log matching", v.kind());
    }
}
