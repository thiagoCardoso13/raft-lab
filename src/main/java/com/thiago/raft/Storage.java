package com.thiago.raft;

import java.util.List;

/**
 * What a node must keep across a crash: the current term, the vote it cast in that term, and its log.
 * Log indexes start at 1; index 0 is a virtual entry with term 0.
 */
public interface Storage {

    long term();

    /** The candidate voted for in the current term, or -1. */
    int votedFor();

    void setTermAndVote(long term, int votedFor);

    long lastIndex();

    LogEntry entry(long index);

    /** The term of the entry at index, or 0 for index 0. */
    long termAt(long index);

    void append(LogEntry entry);

    /** Removes the entry at index and every entry after it. */
    void truncateFrom(long index);

    /** Copy of the entries from..to, both included. */
    List<LogEntry> slice(long from, long to);
}
