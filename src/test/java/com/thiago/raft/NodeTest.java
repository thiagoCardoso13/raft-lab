package com.thiago.raft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thiago.raft.Message.AppendEntries;
import com.thiago.raft.Message.AppendReply;
import com.thiago.raft.Message.RequestVote;
import com.thiago.raft.Message.VoteReply;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class NodeTest {

    /** A node whose outgoing messages are collected, so a test can read them and feed answers by hand. */
    private static final class Harness {
        final MemStorage storage = new MemStorage();
        final List<Message> sent = new ArrayList<>();
        final List<Integer> to = new ArrayList<>();
        final List<String> applied = new ArrayList<>();
        final Node node;

        Harness(int id, int n) {
            node = new Node(id, n, storage, (dest, m) -> {
                to.add(dest);
                sent.add(m);
            }, new Random(7), Node.Config.defaults(), new Node.Listener() {
                @Override
                public void applied(int nd, long index, LogEntry entry, String result) {
                    applied.add(index + ":" + entry.command());
                }
            });
            node.start(0);
        }

        void clear() {
            sent.clear();
            to.clear();
        }
    }

    private static LogEntry put(long term, String value) {
        return new LogEntry(term, Command.put("c", term * 100 + value.hashCode() % 100, "k", value));
    }

    @Test
    void aSingleNodeElectsItselfAndCommitsAlone() {
        Harness h = new Harness(0, 1);
        h.node.tick(1_000);
        assertEquals(Role.LEADER, h.node.role());
        assertEquals(1, h.node.term());
        Node.Proposal p = h.node.propose(Command.put("c", 1, "k", "v"), 1_000);
        assertTrue(p.accepted());
        assertEquals(2, h.node.commitIndex());
        assertEquals(List.of("1:noop", "2:put k=v"), h.applied);
    }

    @Test
    void aFollowerStartsAnElectionWhenItHearsNothing() {
        Harness h = new Harness(1, 3);
        h.node.tick(100);
        assertEquals(Role.FOLLOWER, h.node.role());
        h.node.tick(700);
        assertEquals(Role.CANDIDATE, h.node.role());
        assertEquals(1, h.node.term());
        assertEquals(1, h.storage.votedFor());
        assertEquals(2, h.sent.stream().filter(m -> m instanceof RequestVote).count());
    }

    @Test
    void aCandidateBecomesLeaderWithAMajorityAndThenFollowersAnswerItsLog() {
        Harness h = new Harness(0, 3);
        h.node.tick(700);
        h.clear();
        h.node.receive(new VoteReply(1, 1, true), 710);
        assertEquals(Role.LEADER, h.node.role());
        assertEquals(1, h.storage.lastIndex(), "the leader opens its term with a no-op");
        assertEquals(2, h.sent.stream().filter(m -> m instanceof AppendEntries).count());
        h.node.receive(new AppendReply(1, 1, true, 1, 0), 720);
        assertEquals(1, h.node.commitIndex());
    }

    @Test
    void aVoteIsGivenOncePerTerm() {
        Harness h = new Harness(2, 3);
        h.node.receive(new RequestVote(0, 1, 0, 0), 10);
        h.node.receive(new RequestVote(1, 1, 0, 0), 11);
        assertEquals(List.of(true, false), h.sent.stream().map(m -> ((VoteReply) m).granted()).toList());
        h.node.receive(new RequestVote(0, 1, 0, 0), 12);
        assertTrue(((VoteReply) h.sent.get(2)).granted(), "asking again for the same candidate is fine");
    }

    @Test
    void aVoteIsRefusedToACandidateWithAnOlderLog() {
        Harness h = new Harness(2, 3);
        h.storage.append(put(2, "a"));
        h.storage.setTermAndVote(2, -1);
        h.node.receive(new RequestVote(0, 3, 5, 1), 10);
        assertFalse(((VoteReply) h.sent.get(0)).granted(), "longer log, but from an older term");
        assertEquals(3, h.node.term(), "the node still adopts the higher term");
        h.node.receive(new RequestVote(1, 4, 1, 2), 11);
        assertTrue(((VoteReply) h.sent.get(1)).granted());
    }

    @Test
    void aStaleLeaderIsRefusedAndToldTheNewTerm() {
        Harness h = new Harness(1, 3);
        h.storage.setTermAndVote(5, -1);
        h.node.receive(new AppendEntries(0, 3, 0, 0, List.of(put(3, "x")), 0), 10);
        AppendReply r = (AppendReply) h.sent.get(0);
        assertFalse(r.success());
        assertEquals(5, r.term());
        assertEquals(0, h.storage.lastIndex());
    }

    @Test
    void aFollowerRewritesAnUncommittedSuffixThatConflictsWithTheLeader() {
        Harness h = new Harness(1, 3);
        h.storage.setTermAndVote(2, -1);
        h.storage.append(put(1, "a"));
        h.storage.append(put(2, "stale1"));
        h.storage.append(put(2, "stale2"));
        h.node.receive(new AppendEntries(0, 3, 1, 1, List.of(put(3, "new")), 0), 10);
        assertTrue(((AppendReply) h.sent.get(0)).success());
        assertEquals(2, h.storage.lastIndex());
        assertEquals(3, h.storage.termAt(2));
    }

    @Test
    void anEntryThatAlreadyMatchesIsNotTruncatedByAStaleMessage() {
        Harness h = new Harness(1, 3);
        h.storage.append(put(1, "a"));
        h.storage.append(put(1, "b"));
        h.storage.setTermAndVote(1, -1);
        h.node.receive(new AppendEntries(0, 1, 0, 0, List.of(put(1, "a")), 0), 10);
        assertEquals(2, h.storage.lastIndex(), "a late copy of an old message must not cut the log");
    }

    @Test
    void aFollowerWithAGapAnswersWithAHint() {
        Harness h = new Harness(1, 3);
        h.storage.append(put(1, "a"));
        h.node.receive(new AppendEntries(0, 1, 4, 1, List.of(), 0), 10);
        AppendReply r = (AppendReply) h.sent.get(0);
        assertFalse(r.success());
        assertEquals(2, r.hint());
    }

    @Test
    void theCommitIndexOfAFollowerStopsAtTheLastEntryTheLeaderSent() {
        Harness h = new Harness(1, 3);
        h.node.receive(new AppendEntries(0, 1, 0, 0, List.of(put(1, "a")), 9), 10);
        assertEquals(1, h.node.commitIndex());
    }

    @Test
    void aLeaderDoesNotCommitAnOlderTermEntryByCountingReplicas() {
        // The case of figure 8 of the paper: an entry of an old term is on a majority, and still not safe.
        Harness h = new Harness(0, 3);
        h.storage.append(put(1, "old"));
        h.storage.setTermAndVote(1, -1);
        h.node.tick(700);
        h.node.receive(new VoteReply(1, 2, true), 710);
        assertEquals(Role.LEADER, h.node.role());
        h.node.receive(new AppendReply(1, 2, true, 1, 0), 720);
        assertEquals(0, h.node.commitIndex(), "entry 1 is on two nodes but belongs to term 1");
        h.node.receive(new AppendReply(1, 2, true, 2, 0), 730);
        assertEquals(2, h.node.commitIndex(), "once the no-op of term 2 is on a majority, both commit");
    }

    @Test
    void aRetriedCommandIsAppliedOnce() {
        KvStateMachine sm = new KvStateMachine();
        assertEquals("ok", sm.apply(Command.put("c", 1, "k", "a")));
        assertEquals("ok", sm.apply(Command.put("d", 1, "k", "b")));
        assertEquals("ok", sm.apply(Command.put("c", 1, "k", "a")), "the answer is replayed");
        assertEquals("b", sm.apply(Command.get("e", 1, "k")), "and the second copy did not overwrite d's value");
        assertNull(sm.apply(Command.get("e", 2, "missing")));
    }

    @Test
    void aProposalToAFollowerIsRefusedWithTheLeaderHint() {
        Harness h = new Harness(1, 3);
        h.node.receive(new AppendEntries(2, 1, 0, 0, List.of(), 0), 10);
        Node.Proposal p = h.node.propose(Command.put("c", 1, "k", "v"), 20);
        assertFalse(p.accepted());
        assertEquals(2, p.leaderHint());
    }
}
