# Plan

Raft consensus in Java 21 with no dependencies, tested by a deterministic simulator and a linearizability
checker. A study project: it is not a library to run a database on.

## Constraints

- The node is a pure state machine: no threads, no clock, no sockets. The caller feeds it time and messages.
- Everything random in a simulated run derives from one seed, so a seed is a complete bug report.
- Standard library only in the main code; JUnit 5 for the tests.

## Phases

0. Repository, CI.
1. Node: elections, log replication, commit rule, state machine with exactly-once commands.
2. Simulator: virtual clock, lossy network, partitions, crashes and restarts, clients that retry.
3. Checks: the safety properties of figure 3 while the run goes; liveness, convergence and linearizability at
   the end.
4. Tests: unit tests of the node (including the figure 8 case by hand), of the linearizability checker and of the
   checkers themselves.
5. Campaign on a million unseen seeds.
6. Mutation check: 14 plausible bugs, one at a time, to see which check notices each.
7. Demo animation and a report on GitHub Pages.

## What is not done

Log compaction and snapshots, membership changes, a real network, a real disk.
