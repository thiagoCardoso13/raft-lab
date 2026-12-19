# raft-lab

[![CI](https://github.com/thiagoCardoso13/raft-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/thiagoCardoso13/raft-lab/actions/workflows/ci.yml)

Raft consensus in Java 21 with no dependencies, tested by a deterministic simulator and a linearizability checker.
Leader election, log replication, and a replicated key-value store whose commands are applied exactly once.

**[Read the test report](https://thiagocardoso13.github.io/raft-lab/)**

![A simulated cluster, and the same run with one bug put in](docs/demo.gif)

## Why this is built the way it is

Distributed systems fail in ways that a unit test does not reach: a message arrives after the node that sent it has
crashed and come back, a leader is cut off while it still believes it leads, a disk loses the last write. To test
that, the node here knows nothing about threads, clocks or sockets. It is a state machine with three inputs:

```java
node.tick(now);                        // time passed
node.receive(message, now);            // a message arrived
node.propose(command, now);            // a client wants a command in the log
```

so a simulator can run a whole cluster in one thread on a virtual clock. It delays, reorders, duplicates and drops
messages, cuts the network into groups, crashes nodes (they restart with only what they had written to disk) and runs
clients that retry whatever times out. Every random choice comes from one seed, which makes a run repeatable:
the same seed gives the same run, byte for byte, and a failing seed is a complete bug report.

## What is checked

While a run goes, the safety properties of figure 3 of the Raft paper: election safety, leader append-only, log
matching, leader completeness, state machine safety, plus one vote per term. At the end of a run: liveness (one leader,
every operation answered, all nodes in the same state) and **linearizability** of everything the clients saw, with a
checker in the style of Wing and Gong and Lowe, one key at a time.

## Results

| | |
|---|---|
| Simulated runs on unseen seeds | 1,000,000 |
| Client operations checked | 210 million |
| Node crashes / network partitions | 10.7 million / 4.4 million |
| Violations | 0 |
| Plausible bugs put into the code, caught by the simulation | 14 of 14 (the unit tests alone caught 7) |

Two things went wrong on the way, and the report tells both: the first violation the campaign found was a bug in my
own checker, and the classic "commit an old-term entry" bug stayed invisible to the simulation until the batch size
of the messages became part of the seed. See the [report](https://thiagocardoso13.github.io/raft-lab/).

## Run it

Needs a JDK 21. No other dependency; Maven is downloaded by the wrapper.

```bash
./mvnw test                                                    # unit tests + 300 simulated runs
java -cp target/classes com.thiago.raft.sim.Demo 17            # the story of one seed
java -cp target/classes com.thiago.raft.sim.Campaign 1 5000    # one CSV row per seed
make campaign                                                  # a million runs, totals per 10,000
make mutations                                                 # the 14 deliberate bugs
```

## Layout

```
src/main/java/com/thiago/raft/
  Node.java            elections, replication, commit rule
  KvStateMachine.java  the store, with a session per client for exactly-once commands
  Storage.java         what must survive a crash (term, vote, log); MemStorage is the in-memory version
  Message.java         the four RPCs
src/main/java/com/thiago/raft/sim/
  Sim.java             the cluster, the network, the nemesis and the clients on a virtual clock
  Invariants.java      the safety properties, checked while a run goes
  Linearizability.java the history checker
  Campaign.java        many seeds; Demo.java and Timeline.java tell one run
scripts/               mutation check, report, demo animation
docs/                  the report and the data behind it
```

## Limits

Not implemented: log compaction and snapshots, changes of cluster membership, a real network and a real disk. A crash
happens between two events, so a torn write is not part of the nemesis. The linearizability checker only knows
puts and gets. The simulator and the node were written by the same person, so they share assumptions.

## License

MIT
