#!/usr/bin/env python3
"""Builds docs/index.html from the result files. Standard library only.

Inputs: docs/campaign.csv (totals per batch of seeds), docs/mutations.csv and docs/timeline.json
(see the Makefile: `make campaign mutations timeline`).
"""
import csv
import html
import json
import pathlib

DOCS = pathlib.Path(__file__).resolve().parent.parent / "docs"
REPO = "https://github.com/thiagoCardoso13/raft-lab"


def rows(name):
    with open(DOCS / name, newline="") as f:
        return list(csv.DictReader(f))


def n(x, digits=0):
    return f"{x:,.{digits}f}"


def table(head, body):
    cells = "".join(f"<th>{html.escape(h)}</th>" for h in head)
    lines = "".join("<tr>" + "".join(f"<td>{c}</td>" for c in row) + "</tr>" for row in body)
    return f'<div class="scroll"><table><tr>{cells}</tr>{lines}</table></div>'


def timeline_svg(tl):
    """One run as lanes: what each node was (follower, candidate, leader, down) and when the network was cut."""
    nodes, end = tl["nodes"], tl["end_ms"]
    left, width, lane_h, top = 60, 806, 26, 34
    h = top + nodes * lane_h + 58
    x = lambda t: left + width * t / end
    out = [f'<svg viewBox="0 0 {left + width + 14} {h}" role="img" aria-label="Roles of the nodes over time in one run">']
    # partition strip
    cut_from = None
    detail = ""
    cuts = []
    for e in tl["events"]:
        if e["kind"] == "partition":
            if cut_from is not None:
                cuts.append((cut_from, e["t"], detail))
            cut_from, detail = e["t"], e["detail"]
        elif e["kind"] in ("heal", "quiet") and cut_from is not None:
            cuts.append((cut_from, e["t"], detail))
            cut_from = None
    out.append(f'<text x="{left - 8}" y="{top - 14}" text-anchor="end">network</text>')
    out.append(f'<rect class="ok" x="{left}" y="{top - 22}" width="{width}" height="12" rx="2"/>')
    for a, b, d in cuts:
        out.append(f'<rect class="cut" x="{x(a):.1f}" y="{top - 22}" width="{max(1.5, x(b) - x(a)):.1f}" height="12"><title>{html.escape(d)}</title></rect>')
    for i in range(nodes):
        y = top + i * lane_h
        out.append(f'<text x="{left - 8}" y="{y + 15}" text-anchor="end">n{i}</text>')
        role, since = "follower", 0
        spans = []
        for e in tl["events"]:
            if e["node"] != i:
                continue
            new = {"follower": "follower", "candidate": "candidate", "leader": "leader", "down": "down", "restart": "follower"}.get(e["kind"])
            if new is None or new == role:
                continue
            spans.append((since, e["t"], role))
            role, since = new, e["t"]
        spans.append((since, end, role))
        for a, b, r in spans:
            if b <= a:
                continue
            out.append(f'<rect class="{r}" x="{x(a):.1f}" y="{y + 3}" width="{max(1.0, x(b) - x(a)):.1f}" height="{lane_h - 6}"/>')
    qx = x(tl["fault_ms"])
    out.append(f'<line class="quiet" x1="{qx:.1f}" x2="{qx:.1f}" y1="{top - 24}" y2="{top + nodes * lane_h + 4}"/>')
    out.append(f'<text x="{qx + 6:.1f}" y="{top + nodes * lane_h + 18}">faults stop</text>')
    for s in range(0, int(end // 1000) + 1, 5):
        out.append(f'<text x="{x(s * 1000):.1f}" y="{top + nodes * lane_h + 18}" text-anchor="middle">{s} s</text>' if abs(x(s * 1000) - qx) > 40 else "")
    ly = h - 14
    for k, (cls, label) in enumerate([("leader", "leader"), ("candidate", "candidate"), ("follower", "follower"), ("down", "crashed"), ("cut", "network cut")]):
        lx = left + k * 120
        out.append(f'<rect class="{cls}" x="{lx}" y="{ly - 10}" width="14" height="12"/><text x="{lx + 20}" y="{ly}">{label}</text>')
    out.append("</svg>")
    return "".join(out)


def main():
    camp = rows("campaign.csv")
    tot = {k: sum(int(r[k]) for r in camp) for k in camp[0] if k != "first_seed"}
    first_seed = int(camp[0]["first_seed"])
    muts = rows("mutations.csv")
    tl = json.loads((DOCS / "timeline.json").read_text())
    caught_sim = sum(m["caught_by"] != "not caught" for m in muts)
    caught_unit = sum(m["unit_tests"] == "caught" for m in muts)
    assert tot["failures"] == 0 and tot["search_gave_up"] == 0, "the campaign file has failures: do not publish it as clean"

    mut_rows = [
        [
            html.escape(m["description"]),
            "caught" if m["unit_tests"] == "caught" else '<b class="fail">missed</b>',
            html.escape(m["caught_by"]) if m["caught_by"] != "not caught" else '<b class="fail">not caught</b>',
            n(int(m["runs_until_caught"])),
        ]
        for m in muts
    ]
    fig8 = next(m for m in muts if m["mutation"] == "commit_old_term")
    page = f"""<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>raft-lab: test report</title>
<style>
:root {{ color-scheme: light dark; --fg:#1b1f24; --bg:#fff; --mute:#66707a; --line:#d8dde3; --a:#1f6feb; --b:#d9480f; --lead:#2da44e; --cand:#e8a33d; --foll:#c5ccd6; --down:transparent; }}
@media (prefers-color-scheme: dark) {{ :root {{ --fg:#e6edf3; --bg:#0d1117; --mute:#8b949e; --line:#30363d; --a:#58a6ff; --b:#ff8c42; --lead:#3fb950; --cand:#d29922; --foll:#4a5361; --down:transparent; }} }}
body {{ font: 16px/1.55 system-ui, sans-serif; color: var(--fg); background: var(--bg); max-width: 820px; margin: 0 auto; padding: 24px; }}
a {{ color: var(--a); }} h1 {{ line-height: 1.2; }} h2 {{ margin-top: 2em; }}
.scroll {{ overflow-x: auto; }} table {{ border-collapse: collapse; width: 100%; font-size: 14px; }}
th, td {{ text-align: left; padding: 6px 10px; border-bottom: 1px solid var(--line); }}
td {{ font-variant-numeric: tabular-nums; }}
.fail {{ color: var(--b); }}
svg {{ width: 100%; height: auto; }} svg text {{ fill: var(--mute); font-size: 12px; }}
svg .leader {{ fill: var(--lead); }} svg .candidate {{ fill: var(--cand); }} svg .follower {{ fill: var(--foll); }}
svg .down {{ fill: var(--down); stroke: var(--mute); stroke-width: 1; stroke-dasharray: 3 2; }} svg .cut {{ fill: var(--b); }} svg .ok {{ fill: var(--line); }}
svg .quiet {{ stroke: var(--mute); stroke-dasharray: 4 3; }}
.note {{ color: var(--mute); font-size: 14px; }}
.big {{ display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 10px; margin: 18px 0; }}
.big div {{ border: 1px solid var(--line); border-radius: 6px; padding: 10px 12px; }}
.big b {{ display: block; font-size: 22px; font-variant-numeric: tabular-nums; }} .big span {{ color: var(--mute); font-size: 13px; }}
code {{ font-size: 14px; }}
</style></head><body>
<h1>raft-lab: Raft consensus, tested by simulation</h1>
<p>Raft in Java 21 with no dependencies: leader election, log replication, a replicated key-value store with
exactly-once commands. The node is a plain state machine with no threads or clocks, so a simulator can run a whole
cluster on a virtual clock, break it in every way it can think of, and repeat any run from its seed.
<a href="{REPO}">Source code</a></p>

<div class="big">
<div><b>{n(tot["runs"])}</b><span>simulated runs, seeds {first_seed:,} to {first_seed + tot["runs"] - 1:,} (none used while writing the code)</span></div>
<div><b>{n(tot["ops"] / 1e6, 1)} M</b><span>client operations, every one checked for linearizability</span></div>
<div><b>{n(tot["crashes"] / 1e6, 1)} M</b><span>node crashes, and {n(tot["partitions"] / 1e6, 1)} M network partitions</span></div>
<div><b>{tot["failures"]}</b><span>violations of any property</span></div>
</div>

<h2>What one run looks like</h2>
<p>Seed {tl["seed"]}: {tl["nodes"]} nodes and 5 clients. For {tl["fault_ms"] / 1000:.1f} seconds a nemesis cuts the network into groups,
crashes nodes (they restart with only what they had written to disk) and makes the network drop and duplicate
messages. Then the faults stop and the cluster has {int((tl["end_ms"] - tl["fault_ms"]) / 1000)} seconds to settle.
The clients retry whatever times out the whole time; in this run {n(tl["ops"])} operations all got an answer.</p>
{timeline_svg(tl)}
<p class="note">Green is the leader of a term. Leaders come and go as the network is cut and nodes crash; the term
numbers climb to 20 in this run. Hover an orange mark in the network strip for the groups.</p>

<h2>What is checked</h2>
<p>Every run checks, while it goes, the safety properties of the Raft paper (figure 3) and one more, and at the end
it checks what the clients saw.</p>
<ul>
<li><b>Election safety</b>: at most one leader per term. <b>One vote per term</b>, read from the disk of each node.</li>
<li><b>Leader append-only</b>: a leader never removes an entry from its own log.</li>
<li><b>Log matching</b>: if two logs have an entry with the same index and term, they are the same up to there.</li>
<li><b>Leader completeness</b>: a new leader has every entry committed in an earlier term.</li>
<li><b>State machine safety</b>: no two nodes apply different commands at the same index.</li>
<li><b>Liveness</b>: once the faults stop, one leader emerges, every client operation is answered and all nodes end
with the same state.</li>
<li><b>Linearizability</b>: the history of puts and gets, with the time each started and the time its answer came back,
can be put in one order that respects real time and in which every get returns the latest put. It is the search of
Wing and Gong with the memoization of Lowe, one key at a time. Gets go through the log, so they are not stale.</li>
</ul>
<p>In {n(tot["runs"])} runs the safety checks ran {n(tot["checks"] / 1e9, 2)} billion times and the
linearizability search visited {n(tot["search_states"] / 1e6, 0)} million states, and never gave up.
Nothing failed. {n(tot["messages"] / 1e9, 2)} billion messages were sent, {n(tot["dropped"] / 1e6, 0)} million of them
lost.</p>

<h2>Would the checks notice a bug?</h2>
<p>A clean result means little unless the checks are known to fail when the code is wrong. So {len(muts)} plausible
mistakes were put into the implementation one at a time (<code>scripts/mutation_check.py</code>). For each, the
hand-written unit tests of the node and of the checker ran first, then the simulation on seeds 1, 2, 3 and so on until a
check failed.</p>
{table(["Mistake put into the code", "Unit tests", "Simulation found it as", "Runs it took"], mut_rows)}
<p>The unit tests caught {caught_unit} of {len(muts)}. The simulation caught {caught_sim} of {len(muts)}, most of them in
the first few runs. Two mistakes, a stale read and a retried command applied twice, break nothing inside Raft: every
node agrees, but a client sees an impossible history. Only the linearizability checker notices them.</p>

<h2>What I got wrong along the way</h2>
<ul>
<li><b>The first violation was a bug in my checker, not in Raft.</b> Out of the first 20,000 runs, two failed
leader completeness. A candidate of an old term had won its election late, after a newer leader had already committed
entries it did not have. That is allowed: the property only covers entries committed in <i>earlier</i> terms. The
checker now compares terms, and a unit test keeps the case.</li>
<li><b>The figure 8 bug hid from the simulation.</b> Committing an old-term entry because a majority holds it is the
famous mistake of the Raft paper, and a hand-written unit test catches it at once. The simulation did not: a 20,000-run
campaign missed it, it showed up once in 87,744 runs, and a nemesis that crashes leaders right after they accept a
command changed nothing (300,000 runs, no catch). The reason is that a new leader starts its term with a no-op entry
that travels in the same message as the old entry, so the old entry is never acknowledged alone. Letting a message carry
only 1 or 2 entries in some runs (the batch size is part of the seed) exposed it: {fig8["runs_until_caught"]} runs.</li>
<li><b>Both kinds of test are needed.</b> The unit tests miss mistakes that need a particular interleaving; the simulation
misses mistakes that need a particular shape of run, until someone thinks of the shape.</li>
</ul>

<h2>Limits</h2>
<ul>
<li>Not implemented: log compaction and snapshots, changes of cluster membership, and a real network or disk. The
nodes talk through the simulator and keep their state in memory objects that survive a crash.</li>
<li>A crash happens between two events, so a torn write to disk, or a disk that acknowledges before it persists,
is not modelled by the nemesis. The two durability mutations above model that by hand.</li>
<li>The linearizability checker knows registers (put and get), not other operations, and each run has at most
five clients and about 300 operations, so that the search stays fast.</li>
<li>The cluster has 3 or 5 nodes. The timeouts and latencies are fixed ranges, not measured from a real network.</li>
<li>The simulator and the node were written by the same person, so they share assumptions.</li>
</ul>

<h2>Run it</h2>
<div class="note"><code>./mvnw test</code> runs the unit tests and 300 seeds. <code>make campaign</code> runs a million. A failing seed is a
complete bug report: <code>java -cp target/classes com.thiago.raft.sim.Demo SEED</code> tells its story.</div>
</body></html>
"""
    (DOCS / "index.html").write_text(page)
    print("wrote docs/index.html")


if __name__ == "__main__":
    main()
