package com.thiago.raft;

import java.util.List;

/** The four RPCs of Raft, each as a one-way message. Replies carry the sender's term. */
public sealed interface Message {

    int from();

    long term();

    record RequestVote(int from, long term, long lastLogIndex, long lastLogTerm) implements Message {
    }

    record VoteReply(int from, long term, boolean granted) implements Message {
    }

    record AppendEntries(int from, long term, long prevLogIndex, long prevLogTerm, List<LogEntry> entries,
            long leaderCommit) implements Message {
    }

    /** On failure, hint is the index where the leader should try again (the first index of a conflicting term). */
    record AppendReply(int from, long term, boolean success, long matchIndex, long hint) implements Message {
    }
}
