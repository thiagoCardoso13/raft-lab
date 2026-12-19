package com.thiago.raft;

/** What a client asks the replicated key-value store to do. NOOP is the entry a new leader appends. */
public enum Op {
    NOOP, PUT, GET
}
