package com.thiago.raft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thiago.raft.sim.History;
import com.thiago.raft.sim.Linearizability;
import org.junit.jupiter.api.Test;

class LinearizabilityTest {

    private final History h = new History();

    private void put(String client, long seq, String key, String value, long from, long to) {
        History.Call c = h.invoke(client, seq, Op.PUT, key, value, from);
        if (to >= 0) {
            h.complete(c, "ok", to);
        }
    }

    private void get(String client, long seq, String key, String result, long from, long to) {
        History.Call c = h.invoke(client, seq, Op.GET, key, "", from);
        if (to >= 0) {
            h.complete(c, result, to);
        }
    }

    private boolean ok() {
        return Linearizability.check(h.calls()).ok();
    }

    @Test
    void aSequentialHistoryIsLinearizable() {
        put("a", 1, "k", "1", 0, 10);
        get("a", 2, "k", "1", 20, 30);
        put("a", 3, "k", "2", 40, 50);
        get("a", 4, "k", "2", 60, 70);
        assertTrue(ok());
    }

    @Test
    void aReadOfAnOverwrittenValueIsNot() {
        put("a", 1, "k", "1", 0, 10);
        put("b", 1, "k", "2", 20, 30);
        get("a", 2, "k", "1", 40, 50);
        assertFalse(ok());
    }

    @Test
    void aReadOfAValueNobodyWroteIsNot() {
        put("a", 1, "k", "1", 0, 10);
        get("b", 1, "k", "9", 20, 30);
        assertFalse(ok());
    }

    @Test
    void concurrentOperationsMayTakeEffectInEitherOrder() {
        put("a", 1, "k", "1", 0, 100);
        get("b", 1, "k", null, 10, 20);
        get("c", 1, "k", "1", 30, 40);
        assertTrue(ok(), "the first read can come before the write and the second after it");
    }

    @Test
    void readsThatGoBackwardsAreNot() {
        put("a", 1, "k", "1", 0, 100);
        get("b", 1, "k", "1", 10, 20);
        get("c", 1, "k", null, 30, 40);
        assertFalse(ok(), "once a read has seen the write, a later read cannot miss it");
    }

    @Test
    void aWriteWithoutAnAnswerMayHaveHappenedOrNot() {
        put("a", 1, "k", "1", 0, -1);
        get("b", 1, "k", "1", 50, 60);
        assertTrue(ok());
        History other = new History();
        other.invoke("a", 1, Op.PUT, "k", "1", 0);
        other.complete(other.invoke("b", 1, Op.GET, "k", "", 50), null, 60);
        assertTrue(Linearizability.check(other.calls()).ok(), "or it never took effect");
    }

    @Test
    void aWriteWithoutAnAnswerCannotComeBackFromTheFuture() {
        get("b", 1, "k", "1", 0, 10);
        put("a", 1, "k", "1", 50, -1);
        assertFalse(ok(), "the read ended before the write started");
    }

    @Test
    void keysAreCheckedOnTheirOwn() {
        put("a", 1, "x", "1", 0, 10);
        put("a", 2, "y", "2", 20, 30);
        get("b", 1, "x", "1", 40, 50);
        get("b", 2, "y", "2", 60, 70);
        Linearizability.Result r = Linearizability.check(h.calls());
        assertTrue(r.ok());
        assertEquals(false, r.gaveUp());
    }

    @Test
    void theFailureNamesTheKey() {
        put("a", 1, "x", "1", 0, 10);
        get("b", 1, "x", "7", 20, 30);
        Linearizability.Result r = Linearizability.check(h.calls());
        assertFalse(r.ok());
        assertEquals("x", r.key());
    }
}
