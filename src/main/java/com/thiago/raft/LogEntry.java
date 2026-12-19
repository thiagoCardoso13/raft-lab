package com.thiago.raft;

public record LogEntry(long term, Command command) {
}
