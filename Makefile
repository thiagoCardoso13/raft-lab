.PHONY: test build campaign mutations timeline demo report

test:
	./mvnw -B verify

build:
	./mvnw -q -B compile

# A million runs on seeds that were not used while the code was written. Totals per 10,000 seeds.
campaign: build
	java -cp target/classes com.thiago.raft.sim.Campaign 10000000 1000000 --batch=10000 > docs/campaign.csv

# Puts 14 plausible bugs into the code, one at a time, and records which check notices each.
mutations:
	python3 scripts/mutation_check.py

timeline: build
	java -cp target/classes com.thiago.raft.sim.Timeline 17 > docs/timeline.json

demo: build
	java -cp target/classes com.thiago.raft.sim.Demo 17

report:
	python3 scripts/build_report.py
