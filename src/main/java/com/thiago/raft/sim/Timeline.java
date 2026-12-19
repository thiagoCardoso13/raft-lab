package com.thiago.raft.sim;

/**
 * Prints the timeline of one run as JSON, for the report to draw.
 *
 * <pre>
 * java -cp target/classes com.thiago.raft.sim.Timeline SEED
 * </pre>
 */
public final class Timeline {

    private Timeline() {
    }

    public static void main(String[] args) {
        long seed = Long.parseLong(args[0]);
        SimConfig cfg = SimConfig.forSeed(seed);
        RunResult r = new Sim(seed).run();
        StringBuilder sb = new StringBuilder();
        sb.append("{\"seed\":").append(seed).append(",\"nodes\":").append(cfg.nodes())
                .append(",\"fault_ms\":").append(cfg.faultMs()).append(",\"end_ms\":").append(r.stats().endTime)
                .append(",\"ops\":").append(r.stats().opsDone).append(",\"events\":[");
        boolean first = true;
        for (Sim.Event e : r.timeline()) {
            if (e.kind().equals("op")) {
                continue;
            }
            sb.append(first ? "" : ",").append("{\"t\":").append(e.time()).append(",\"kind\":\"").append(e.kind())
                    .append("\",\"node\":").append(e.node()).append(",\"detail\":\"").append(e.detail()).append("\"}");
            first = false;
        }
        sb.append("],\"op_times\":[");
        first = true;
        for (Sim.Event e : r.timeline()) {
            if (e.kind().equals("op")) {
                sb.append(first ? "" : ",").append(e.time());
                first = false;
            }
        }
        sb.append("]}");
        System.out.println(sb);
    }
}
