package com.thiago.raft.sim;

import com.thiago.raft.Op;
import java.util.ArrayList;
import java.util.List;

/** What the clients saw: each operation with the time it started and the time its answer came back. */
public final class History {

    public static final long NEVER = Long.MAX_VALUE;

    /** One operation. result is null for a get of a missing key; done is false until an answer arrives. */
    public static final class Call {
        public final String client;
        public final long seq;
        public final Op op;
        public final String key;
        public final String value;
        public final long invoke;
        public long ret = NEVER;
        public String result;
        public boolean done;

        Call(String client, long seq, Op op, String key, String value, long invoke) {
            this.client = client;
            this.seq = seq;
            this.op = op;
            this.key = key;
            this.value = value;
            this.invoke = invoke;
        }

        @Override
        public String toString() {
            String what = op == Op.PUT ? "put " + key + "=" + value : "get " + key;
            String end = done ? "ret " + ret + " -> " + result : "no answer";
            return client + "#" + seq + " " + what + " [" + invoke + ", " + end + "]";
        }
    }

    private final List<Call> calls = new ArrayList<>();

    public Call invoke(String client, long seq, Op op, String key, String value, long now) {
        Call c = new Call(client, seq, op, key, value, now);
        calls.add(c);
        return c;
    }

    /** Records the first answer only: a retried command may be answered more than once. */
    public void complete(Call call, String result, long now) {
        if (!call.done) {
            call.done = true;
            call.ret = now;
            call.result = result;
        }
    }

    public List<Call> calls() {
        return calls;
    }

    public int pending() {
        int count = 0;
        for (Call c : calls) {
            if (!c.done) {
                count++;
            }
        }
        return count;
    }
}
