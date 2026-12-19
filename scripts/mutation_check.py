#!/usr/bin/env python3
"""Breaks the implementation on purpose, one change at a time, and records who notices.

A test suite proves little unless it is known to fail when the code is wrong. Each mutation is a plausible
mistake in a Raft implementation. For each one this runs the unit tests (do the hand-written tests of the node and of the checker notice?) and
then the simulation campaign on seeds 1.. until a check fails (how many runs does it take?). The source is
restored afterwards. Writes docs/mutations.csv. Standard library only; needs mvn and java.
"""
import csv
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "src/main/java/com/thiago/raft"
MAX_SEEDS = 300000

NODE = SRC / "Node.java"
STORE = SRC / "MemStorage.java"
KV = SRC / "KvStateMachine.java"
SIM = SRC / "sim/Sim.java"

MUTATIONS = [
    ("vote_not_durable", "A node forgets whom it voted for when it restarts", STORE,
     "    public void onRestart() {\n    }",
     "    public void onRestart() {\n        votedFor = -1;\n    }"),
    ("log_not_durable", "A node loses the last two entries it acknowledged when it restarts", STORE,
     "    public void onRestart() {\n    }",
     "    public void onRestart() {\n        for (int i = 0; i < 2 && !log.isEmpty(); i++) {\n            log.remove(log.size() - 1);\n        }\n    }"),
    ("vote_ignores_log", "A node votes for a candidate whose log is behind its own", NODE,
     "&& upToDate(rv.lastLogTerm(), rv.lastLogIndex())", "&& true"),
    ("vote_twice", "A node votes for several candidates in the same term", NODE,
     "(st.votedFor() == -1 || st.votedFor() == rv.from())", "true"),
    ("candidate_forgets_own_vote", "A candidate does not record its vote for itself", NODE,
     "st.setTermAndVote(st.term() + 1, id);", "st.setTermAndVote(st.term() + 1, -1);"),
    ("commit_old_term", "A leader commits an entry of an older term because a majority holds it (figure 8)", NODE,
     "st.termAt(index) != st.term()", "false"),
    ("minority_commit", "A leader commits with one acknowledgement fewer than a majority", NODE,
     "count >= majority()", "count >= majority() - 1"),
    ("skip_prev_term_check", "A follower checks the index before the new entries but not the term", NODE,
     "if (st.termAt(prev) != ae.prevLogTerm()) {", "if (false) {"),
    ("keep_conflicting_entries", "A follower keeps its own entry when the leader sends a different one", NODE,
     "if (st.termAt(index) != e.term()) {", "if (false) {"),
    ("commit_past_verified", "A follower commits up to the end of its own log, not of what the leader sent", NODE,
     "Math.min(ae.leaderCommit(), lastNew)", "Math.min(ae.leaderCommit(), st.lastIndex())"),
    ("match_overclaim", "A follower reports its whole log as matching, not just what was sent", NODE,
     "new AppendReply(id, st.term(), true, lastNew, 0)", "new AppendReply(id, st.term(), true, st.lastIndex(), 0)"),
    ("no_dedup", "A retried command is applied again instead of answered from memory", KV,
     "if (s != null && c.seq() <= s.seq()) {", "if (false) {"),
    ("stale_local_read", "The leader answers a get from its own state instead of waiting for the log", SIM,
     "            if (p.accepted()) {\n                waiters.put",
     "            if (p.accepted() && cmd.op() == Op.GET) {\n                reply(cmd.client(), cmd.seq(), nodes[target].data().get(cmd.key()));\n            } else if (p.accepted()) {\n                waiters.put"),
    ("same_election_timeout", "Every node uses the same election timeout, with no randomness", NODE,
     "rng.nextInt(cfg.electionMaxMs() - cfg.electionMinMs() + 1)", "0"),
]


def run(cmd, timeout=900):
    return subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=timeout)


def main():
    only = set(sys.argv[1:])
    rows = []
    for name, desc, path, old, new in MUTATIONS:
        if only and name not in only:
            continue
        original = path.read_text()
        if original.count(old) != 1:
            sys.exit(f"{name}: the text to replace occurs {original.count(old)} times in {path.name}")
        print(f"== {name}", flush=True)
        try:
            path.write_text(original.replace(old, new))
            compiled = run(["mvn", "-q", "compile"])
            if compiled.returncode != 0:
                sys.exit(f"{name}: does not compile\n{compiled.stdout}{compiled.stderr}")
            tests = run(["mvn", "-q", "test", "-Dtest=NodeTest,LinearizabilityTest"])
            unit = "caught" if tests.returncode != 0 else "missed"
            failed_tests = sorted(set(re.findall(r"(?:FAIL|ERROR)\]\s+\S+\.(\w+\.\w+)", tests.stdout)))
            camp = run(["java", "-cp", "target/classes", "com.thiago.raft.sim.Campaign", "1", str(MAX_SEEDS), "--stop"])
            first = None
            runs = 0
            for line in camp.stdout.splitlines()[1:]:
                runs += 1
                fields = next(csv.reader([line]))
                if fields[2] != "ok":
                    first = fields
                    break
            if first:
                rows.append([name, desc, unit, first[0], first[2], runs, first[-1]])
            else:
                rows.append([name, desc, unit, "", "not caught", runs, ""])
            print(f"   unit tests: {unit}; campaign: {rows[-1][4]} (seed {rows[-1][3]}, {runs} runs)", flush=True)
        finally:
            path.write_text(original)
    run(["mvn", "-q", "compile"])
    if not only:
        with open(ROOT / "docs/mutations.csv", "w", newline="") as f:
            w = csv.writer(f)
            w.writerow(["mutation", "description", "unit_tests", "first_seed", "caught_by", "runs_until_caught", "detail"])
            w.writerows(rows)
    caught = sum(1 for r in rows if r[4] != "not caught")
    print(f"{caught} of {len(rows)} mutations caught by the campaign")


if __name__ == "__main__":
    main()
