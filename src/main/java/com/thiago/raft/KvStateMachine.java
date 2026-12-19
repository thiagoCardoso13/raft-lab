package com.thiago.raft;

import java.util.Map;
import java.util.TreeMap;

/**
 * The replicated state: a map of strings. It remembers the last command of each client, so that a command
 * the client had to retry is not applied twice.
 */
public final class KvStateMachine {

    private record Session(long seq, String result) {
    }

    private final TreeMap<String, String> data = new TreeMap<>();
    private final TreeMap<String, Session> sessions = new TreeMap<>();

    /** Applies a command and returns its result: "ok" for a put, the value (or null) for a get. */
    public String apply(Command c) {
        if (c.op() == Op.NOOP) {
            return null;
        }
        Session s = sessions.get(c.client());
        if (s != null && c.seq() <= s.seq()) {
            return c.seq() == s.seq() ? s.result() : null;
        }
        String result;
        if (c.op() == Op.PUT) {
            data.put(c.key(), c.value());
            result = "ok";
        } else {
            result = data.get(c.key());
        }
        sessions.put(c.client(), new Session(c.seq(), result));
        return result;
    }

    public Map<String, String> snapshot() {
        return Map.copyOf(data);
    }
}
