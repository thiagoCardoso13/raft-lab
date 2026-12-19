package com.thiago.raft.sim;

import com.thiago.raft.Op;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Checks that a history of puts and gets on registers is linearizable: that the operations can be put in one
 * order that respects real time and in which every get returns the last put. This is the search of Wing and
 * Gong with the memoization of Lowe, run one key at a time because registers do not interact.
 *
 * An operation that never got an answer may have taken effect or not; a get without an answer says nothing,
 * so it is dropped, and a put without an answer may be placed anywhere after it started, or left out.
 */
public final class Linearizability {

    /** ok is false when no order exists; explored counts the search states, and gaveUp means it ran out of budget. */
    public record Result(boolean ok, boolean gaveUp, long explored, String key, String detail) {
    }

    private static final long BUDGET = 20_000_000L;

    private Linearizability() {
    }

    public static Result check(List<History.Call> calls) {
        Map<String, List<History.Call>> byKey = new TreeMap<>();
        for (History.Call c : calls) {
            if (c.op == Op.GET && !c.done) {
                continue;
            }
            byKey.computeIfAbsent(c.key, k -> new ArrayList<>()).add(c);
        }
        long explored = 0;
        for (Map.Entry<String, List<History.Call>> e : byKey.entrySet()) {
            Search s = new Search(e.getValue());
            boolean ok = s.run();
            explored += s.explored;
            if (s.gaveUp) {
                return new Result(false, true, explored, e.getKey(), "search budget exhausted on " + e.getValue().size() + " operations");
            }
            if (!ok) {
                return new Result(false, false, explored, e.getKey(), s.describeFailure());
            }
        }
        return new Result(true, false, explored, null, "");
    }

    private static final class Search {
        private final List<History.Call> ops;
        private final int size;
        private final Set<Memo> failed = new HashSet<>();
        private int deepest;
        private History.Call stuckOn;
        long explored;
        boolean gaveUp;

        private record Memo(BitSet done, String state) {
        }

        Search(List<History.Call> ops) {
            this.ops = new ArrayList<>(ops);
            this.ops.sort((a, b) -> Long.compare(a.invoke, b.invoke));
            this.size = this.ops.size();
        }

        boolean run() {
            return solve(new BitSet(size), null, 0);
        }

        private boolean solve(BitSet done, String state, int count) {
            if (++explored > BUDGET) {
                gaveUp = true;
                return false;
            }
            // Finished when every operation that got an answer is placed; unanswered puts may stay out.
            long minRet = History.NEVER;
            boolean anyCompleted = false;
            for (int i = 0; i < size; i++) {
                if (!done.get(i) && ops.get(i).done) {
                    anyCompleted = true;
                    minRet = Math.min(minRet, ops.get(i).ret);
                }
            }
            if (!anyCompleted) {
                return true;
            }
            Memo memo = new Memo((BitSet) done.clone(), state);
            if (failed.contains(memo)) {
                return false;
            }
            if (count > deepest) {
                deepest = count;
                stuckOn = null;
            }
            for (int i = 0; i < size; i++) {
                History.Call c = ops.get(i);
                if (done.get(i)) {
                    continue;
                }
                if (c.invoke > minRet) {
                    break;
                }
                String next;
                if (c.op == Op.PUT) {
                    next = c.value;
                } else {
                    if (!Objects.equals(c.result, state)) {
                        if (count == deepest && stuckOn == null) {
                            stuckOn = c;
                        }
                        continue;
                    }
                    next = state;
                }
                done.set(i);
                boolean ok = solve(done, next, count + 1);
                done.clear(i);
                if (ok) {
                    return true;
                }
                if (gaveUp) {
                    return false;
                }
            }
            failed.add(memo);
            return false;
        }

        String describeFailure() {
            String where = stuckOn == null ? "" : " The search got stuck on " + stuckOn
                    + ": no put can come right before it.";
            return "no order of the " + size + " operations on this key is consistent with what the clients saw."
                    + where;
        }
    }
}
