package com.thiago.raft.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

/**
 * Runs many seeds and prints one CSV row per run.
 *
 * <pre>
 * java -cp target/classes com.thiago.raft.sim.Campaign FIRST_SEED COUNT [--stop] [--trace] [--batch=N]
 * </pre>
 *
 * --stop ends after the first chunk of 64 seeds that has a failure; --trace prints the tail of the trace of the
 * lowest failing seed on standard error; --batch=N prints one row of totals for every N seeds instead of one row
 * per seed.
 */
public final class Campaign {

    private Campaign() {
    }

    public static void main(String[] args) {
        long first = Long.parseLong(args[0]);
        long count = Long.parseLong(args[1]);
        boolean stop = List.of(args).contains("--stop");
        boolean trace = List.of(args).contains("--trace");
        long batch = 0;
        for (String a : args) {
            if (a.startsWith("--batch=")) {
                batch = Long.parseLong(a.substring(8));
            }
        }
        if (batch > 0) {
            System.out.println("first_seed,runs,failures,ops,ops_done,elections,leaders,crashes,partitions,messages,"
                    + "dropped,committed,checks,search_states,search_gave_up");
        } else {
            System.out.println("seed,nodes,result,ops,ops_done,elections,leaders,crashes,partitions,messages,dropped,"
                    + "committed,checks,search_states,detail");
        }
        long[] sum = new long[12];
        long batchStart = first;
        long batchRuns = 0;
        long batchFailures = 0;
        long runs = 0;
        long failures = 0;
        long chunk = 64;
        for (long start = first; start < first + count; start += chunk) {
            long size = Math.min(chunk, first + count - start);
            List<RunResult> results = LongStream.range(start, start + size).parallel()
                    .mapToObj(s -> new Sim(s).run()).collect(Collectors.toList());
            List<RunResult> bad = new ArrayList<>();
            for (RunResult r : results) {
                if (batch > 0) {
                    RunResult.Stats t = r.stats();
                    long[] v = {t.opsInvoked, t.opsDone, t.elections, t.leadersElected, t.crashes, t.partitions,
                        t.messages, t.dropped, t.committed, t.invariantChecks, t.searchStates, t.searchGaveUp ? 1 : 0};
                    for (int i = 0; i < v.length; i++) {
                        sum[i] += v[i];
                    }
                    batchRuns++;
                    if (!r.ok()) {
                        batchFailures++;
                        System.err.println("seed " + r.seed() + ": " + r.violation().kind() + ": " + r.violation().getMessage());
                    }
                    if (batchRuns == batch) {
                        flush(batchStart, batchRuns, batchFailures, sum);
                        batchStart = r.seed() + 1;
                        batchRuns = 0;
                        batchFailures = 0;
                        java.util.Arrays.fill(sum, 0);
                    }
                } else {
                    System.out.println(row(r));
                }
                runs++;
                if (!r.ok()) {
                    failures++;
                    bad.add(r);
                }
            }
            if (!bad.isEmpty() && trace) {
                RunResult r = bad.get(0);
                RunResult verbose = new Sim(r.seed(), SimConfig.forSeed(r.seed()), false).run();
                System.err.println("seed " + r.seed() + ": " + r.violation().kind() + " at " + r.violation().time()
                        + " ms: " + r.violation().getMessage());
                for (String line : verbose.trace().subList(Math.max(0, verbose.trace().size() - 40), verbose.trace().size())) {
                    System.err.println(line);
                }
            }
            if (!bad.isEmpty() && stop) {
                break;
            }
        }
        if (batch > 0 && batchRuns > 0) {
            flush(batchStart, batchRuns, batchFailures, sum);
        }
        System.err.println(runs + " runs, " + failures + " with a violation");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void flush(long first, long runs, long failures, long[] sum) {
        StringBuilder sb = new StringBuilder().append(first).append(',').append(runs).append(',').append(failures);
        for (int i = 0; i < 12; i++) {
            sb.append(',').append(sum[i]);
        }
        System.out.println(sb);
    }

    static String row(RunResult r) {
        RunResult.Stats s = r.stats();
        String result = r.ok() ? "ok" : r.violation().kind();
        String detail = r.ok() ? (s.searchGaveUp ? "search gave up" : "") : r.violation().getMessage().replace(',', ';').replace('"', '\'');
        return String.join(",", String.valueOf(r.seed()), String.valueOf(r.nodes()), result,
                String.valueOf(s.opsInvoked), String.valueOf(s.opsDone), String.valueOf(s.elections),
                String.valueOf(s.leadersElected), String.valueOf(s.crashes), String.valueOf(s.partitions),
                String.valueOf(s.messages), String.valueOf(s.dropped), String.valueOf(s.committed),
                String.valueOf(s.invariantChecks), String.valueOf(s.searchStates), '"' + detail + '"');
    }
}
