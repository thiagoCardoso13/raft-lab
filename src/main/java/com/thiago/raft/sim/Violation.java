package com.thiago.raft.sim;

/** A property of Raft, or of the key-value store on top of it, that did not hold. */
public final class Violation extends RuntimeException {

    private final String kind;
    private final long time;

    public Violation(String kind, long time, String message) {
        super(message);
        this.kind = kind;
        this.time = time;
    }

    /** Short name of the broken property, for example "election safety". */
    public String kind() {
        return kind;
    }

    /** Simulated time in milliseconds. */
    public long time() {
        return time;
    }
}
