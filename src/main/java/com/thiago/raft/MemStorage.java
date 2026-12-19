package com.thiago.raft;

import java.util.ArrayList;
import java.util.List;

/** Storage in memory. The simulator keeps it alive when it crashes a node, which is what a disk does. */
public final class MemStorage implements Storage {

    private long term;
    private int votedFor = -1;
    private final ArrayList<LogEntry> log = new ArrayList<>();
    private long truncations;

    @Override
    public long term() {
        return term;
    }

    @Override
    public int votedFor() {
        return votedFor;
    }

    @Override
    public void setTermAndVote(long term, int votedFor) {
        this.term = term;
        this.votedFor = votedFor;
    }

    @Override
    public long lastIndex() {
        return log.size();
    }

    @Override
    public LogEntry entry(long index) {
        return log.get((int) index - 1);
    }

    @Override
    public long termAt(long index) {
        return index == 0 ? 0 : log.get((int) index - 1).term();
    }

    @Override
    public void append(LogEntry entry) {
        log.add(entry);
    }

    @Override
    public void truncateFrom(long index) {
        if (index <= log.size()) {
            truncations++;
        }
        while (log.size() >= index) {
            log.remove(log.size() - 1);
        }
    }

    @Override
    public List<LogEntry> slice(long from, long to) {
        if (to < from) {
            return List.of();
        }
        return List.copyOf(log.subList((int) from - 1, (int) to));
    }

    /** How many times entries were removed. A leader must never do it. */
    public long truncations() {
        return truncations;
    }

    /** Called by the simulator when the node restarts. A real disk keeps everything it acknowledged. */
    public void onRestart() {
    }
}
