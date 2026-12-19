package com.thiago.raft;

/**
 * A client command. The pair (client, seq) identifies it, so that a retried command is applied only once.
 */
public record Command(Op op, String client, long seq, String key, String value) {

    public static Command noop() {
        return new Command(Op.NOOP, "", 0, "", "");
    }

    public static Command put(String client, long seq, String key, String value) {
        return new Command(Op.PUT, client, seq, key, value);
    }

    public static Command get(String client, long seq, String key) {
        return new Command(Op.GET, client, seq, key, "");
    }

    @Override
    public String toString() {
        return switch (op) {
            case NOOP -> "noop";
            case PUT -> "put " + key + "=" + value;
            case GET -> "get " + key;
        };
    }
}
