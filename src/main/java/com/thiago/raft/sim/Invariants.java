package com.thiago.raft.sim;

import com.thiago.raft.LogEntry;
import com.thiago.raft.MemStorage;
import com.thiago.raft.Node;
import com.thiago.raft.Role;
import java.util.HashMap;
import java.util.Map;

/**
 * The safety properties of Raft (figure 3 of the paper), checked while the simulation runs. Any failure throws
 * a {@link Violation}. Every check counts, so the report can say how many times each one looked.
 */
public final class Invariants {

    private final int n;
    private final MemStorage[] storage;
    private final Map<Long, Integer> leaderOfTerm = new HashMap<>();
    private final Map<Long, LogEntry> committed = new HashMap<>();
    /** For each committed index, the term of the first node that applied it: the entry was committed in that term or before. */
    private final Map<Long, Long> committedBy = new HashMap<>();
    private final long[] lastTerm;
    private final int[] lastVoteTerm;
    private final int[] lastVote;
    private final long[] leaderTerm;
    private final long[] leaderTruncations;
    private final long[] leaderLength;
    private long checks;

    public Invariants(int n, MemStorage[] storage) {
        this.n = n;
        this.storage = storage;
        this.lastTerm = new long[n];
        this.lastVoteTerm = new int[n];
        this.lastVote = new int[n];
        this.leaderTerm = new long[n];
        this.leaderTruncations = new long[n];
        this.leaderLength = new long[n];
        java.util.Arrays.fill(leaderTerm, -1);
        java.util.Arrays.fill(lastVoteTerm, -1);
        java.util.Arrays.fill(lastVote, -1);
    }

    public long checks() {
        return checks;
    }

    /** Election safety: at most one leader per term. Leader completeness: it holds everything committed. */
    public void becameLeader(long now, int node, long term) {
        checks++;
        Integer other = leaderOfTerm.putIfAbsent(term, node);
        if (other != null && other != node) {
            throw new Violation("election safety", now,
                    "nodes " + other + " and " + node + " were both leader of term " + term);
        }
        MemStorage log = storage[node];
        for (Map.Entry<Long, LogEntry> e : committed.entrySet()) {
            long index = e.getKey();
            // Only entries committed in an earlier term count: a stale candidate of an old term may win late.
            if (committedBy.get(index) >= term) {
                continue;
            }
            checks++;
            if (index > log.lastIndex() || !log.entry(index).equals(e.getValue())) {
                throw new Violation("leader completeness", now, "node " + node + " became leader of term " + term
                        + " without the committed entry " + index + " (" + e.getValue().command() + ")");
            }
        }
    }

    /** State machine safety: no two nodes apply different entries at the same index. */
    public void applied(long now, int node, long term, long index, LogEntry entry) {
        checks++;
        committedBy.putIfAbsent(index, term);
        LogEntry previous = committed.putIfAbsent(index, entry);
        if (previous != null && !previous.equals(entry)) {
            throw new Violation("state machine safety", now, "node " + node + " applied " + entry + " at index "
                    + index + " but another node applied " + previous);
        }
    }

    /** Checks that need a look at every log: log matching, a leader that only appends, terms that only grow. */
    public void scan(long now, Node[] nodes) {
        for (int a = 0; a < n; a++) {
            MemStorage sa = storage[a];
            checks++;
            if (sa.term() < lastTerm[a]) {
                throw new Violation("term monotonic", now, "node " + a + " went back from term " + lastTerm[a] + " to " + sa.term());
            }
            lastTerm[a] = sa.term();
            if (sa.term() == lastVoteTerm[a] && lastVote[a] != -1 && sa.votedFor() != lastVote[a]) {
                throw new Violation("one vote per term", now, "node " + a + " voted for " + lastVote[a]
                        + " and then for " + sa.votedFor() + " in term " + sa.term());
            }
            lastVoteTerm[a] = (int) sa.term();
            lastVote[a] = sa.votedFor();

            Node node = nodes[a];
            if (node != null && node.role() == Role.LEADER) {
                if (leaderTerm[a] == node.term()) {
                    if (sa.truncations() != leaderTruncations[a] || sa.lastIndex() < leaderLength[a]) {
                        throw new Violation("leader append-only", now, "leader " + a + " of term " + node.term()
                                + " removed entries from its log");
                    }
                }
                leaderTerm[a] = node.term();
                leaderTruncations[a] = sa.truncations();
                leaderLength[a] = sa.lastIndex();
            } else {
                leaderTerm[a] = -1;
            }
            for (int b = a + 1; b < n; b++) {
                logMatching(now, a, b);
            }
        }
    }

    /** If two logs have an entry with the same index and term, they are the same up to that index. */
    private void logMatching(long now, int a, int b) {
        checks++;
        MemStorage x = storage[a];
        MemStorage y = storage[b];
        for (long i = Math.min(x.lastIndex(), y.lastIndex()); i >= 1; i--) {
            if (x.termAt(i) == y.termAt(i)) {
                for (long j = i; j >= 1; j--) {
                    if (!x.entry(j).equals(y.entry(j))) {
                        throw new Violation("log matching", now, "nodes " + a + " and " + b + " agree on term "
                                + x.termAt(i) + " at index " + i + " but differ at index " + j);
                    }
                }
                return;
            }
        }
    }
}
