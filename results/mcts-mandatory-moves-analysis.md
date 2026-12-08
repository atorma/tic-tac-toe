# Mandatory-move search in naive rollouts: analysis (step 7)

Measured 2026-12-07 on branch `improve-performance` at 9b680b5 (clean tree), Temurin 21.0.13, `-Xmx1g`, same machine and positions as [mcts-baseline-analysis.md](mcts-baseline-analysis.md#setup).

## Outcome

**No code change.** The planned optimisation was to probe each candidate cell at most once per side instead of once per tier. That is already in the code: it landed in step 3 (f943945). `MandatoryMoves.find` probes every candidate once for the side to move into `mine[]`, then once for the opponent into `theirs[]`, and evaluates all six tiers on those stored flags. A search makes 1.85-1.98 probes per candidate, about 2K.

2K is the floor for any search that starts from scratch on each move. To return "nothing" or anything below tier 2, the search must rule out tier 1 (own win) and tier 2 (opponent win) on every candidate, and those two tiers alone need one probe per candidate per side. A single pass therefore cannot save any more probes, so the stop condition (a single pass must save at least ~30% of probes) is met.

Probing is still the largest cost: `GameState.probe` is 55-67% of naive rollout CPU. Cutting it further needs a different approach from the one this step was scoped for. The options are in [Possible follow-ups](#possible-follow-ups-not-implemented); none has been implemented or measured.

## Profile before (bare naive rollouts, single thread)

JFR `settings=profile`, 10 s measured after a 5 s warm-up, measured thread only. Each figure is the share of CPU samples whose stack contains the method. There are about 800-835 samples per position (JFR delivered about 80 per second against 100 expected), so each share has a sampling error of roughly ±1.5-2 points.

| | 10 pieces | 30 pieces | 60 pieces |
|---|---|---|---|
| `MandatoryMoves.find` (total) | 71.1% | 80.5% | 75.3% |
| `GameState.probe` under `find` | **56.8%** | **67.2%** | **54.9%** |
| `MandatoryMoves.classify` (including probe) | 64.2% | 72.4% | 61.7% |
| `find` outside `classify` (own loops, `toArray`, result `HashSet`) | 6.9% | 8.0% | 13.7% |
| of which `HashSet`/`toArray` frames | 4.5% | 5.7% | 4.8% |
| `findLongestSequenceWithFreeEnd` (board rescan, via `getMoveElongatingNextLongestSequence`) | 19.1% | 0.0% | 14.7% |
| `NearbyEmptyCellTracker` (mostly `init`) | 6.7% | 12.6% | 6.3% |
| `GameState.update` | 0.8% | 0.0% | 0.7% |

A first set of recordings, taken while IntelliJ was indexing (427% CPU, load average 16.6), gave similar shares: probe 52.0%, 63.8% and 53.3%. Its throughput figures were invalid and are not used.

Hottest self frames: `GameState.probe` (55-67%); `GameState.recordSequence` under `findSequencesFromScratch` (13-16% at 10 and 60 pieces); `MandatoryMoves.find` and `classify` self time (about 9-20% together); `HashSet.add` in the tracker at 30 pieces (about 12%).

## Probe and tier statistics

Collected with a scratch copy of `MandatoryMoves` with counters, placed ahead of the normal classes on the classpath, in a 4 s bare-rollout run per position (single thread). The counts include the 2 s warm-up. Probe and tier counts do not depend on speed, so they did not need a quiet machine.

| | 10 pieces | 30 pieces | 60 pieces |
|---|---|---|---|
| Searches counted | 755k | 1.24M | 824k |
| Candidates per search (K) | 58.1 | 65.6 | 80.6 |
| Probes per search | 114.9 (1.98K) | 121.3 (1.85K) | 158.2 (1.96K) |
| Share of searches that probe the opponent too | 98% | 86% | 97% |
| Probes per search with tier-by-tier probing* | 252.5 | 208.1 | 341.2 |
| Actual probes / tier-by-tier probes | 0.45 | 0.58 | 0.46 |
| Own-side probes with no flag | 99.92% | 99.12% | 99.92% |
| Opponent probes with no flag | 98.85% | 97.72% | 99.36% |
| Own pieces found per probe, all 8 rays | 1.45 | 1.36 | 1.67 |

\* Inferred, not measured: the number of probes a search would make if each tier probed the candidates again, with the same early returns. It is computed from the tier that returned and the index of the first hit.

Share of searches returning in each tier (tier 0 = no mandatory move):

| Tier | 10 pieces | 30 pieces | 60 pieces |
|---|---|---|---|
| 0: none | 47.2% | 14.3% | 50.0% |
| 1: own win in one | 1.8% | 14.3% | 3.1% |
| 2: block opponent win in one | 30.1% | 28.6% | 37.5% |
| 3: own win in two | 1.8% | 14.3% | 0.0% |
| 4: block opponent win in two | 14.6% | 14.3% | 3.1% |
| 5: own win in three | 0.7% | 14.3% | 3.1% |
| 6: block opponent win in three | 3.7% | 0.0% | 3.1% |

What this shows:

- **One pass already saves 42-55% of probes compared with tier-by-tier probing.** That saving was part of step 3's measured speedup. The results table in the baseline file describes step 3 only as "non-mutating probe", which is probably why this step was planned as if one-pass were still to do.
- **Tier 1 rarely stops early,** because a win happens only once per game. Every search that gets past tier 1 has probed all K cells for the side to move, and every search past tier 2 has probed all K for the opponent. Tiers 3-6 already cost no probes.
- **Each probe is almost all fixed cost.** Over 97% of probes return no flag. A probe reads about 9.5 board cells: 8 rays, each ending after about 1.5 own pieces in total across all rays. The walks are short; the cost is the 8 ray starts with their bounds checks, done twice per candidate.
- **The 30- and 60-piece rollouts are scripted.** At 30 pieces the tier counts are exact multiples: every 7-move game makes one search each in tiers 0, 1, 3, 4 and 5, and two in tier 2. At 60 pieces the tier shares are multiples of 1/32 (32 moves per game). The rollouts from these positions follow the same forced lines nearly every time. The tier shares describe these three positions, not naive play in general.

## Throughput before (bare rollouts, simulated moves per second)

`MCTSBenchmark` rollouts mode, 5 s measured after a 2.5 s warm-up per case, one JVM per pass. Passes 1, 3 and 4 ran on a quiet machine. Pass 2 ran while the load average rose to 8-10 and was 10-28% lower, so it is excluded.

| Pieces | Moves per game | 1 thread (passes 1 / 3 / 4) | 8 threads (passes 1 / 3 / 4) | Pass 2, excluded (1 / 8 threads) |
|---|---|---|---|---|
| 10 | 54 | 139k / 140k / 139k | 634k / 638k / 630k | 124k / 470k |
| 30 | 7.0 | 240k / 238k / 240k | 1.06M / 1.06M / 977k | 216k / 768k |
| 60 | 32.0 | 152k / 155k / 157k | 616k / 671k / 625k | 143k / 507k |

These numbers agree with the step 4 figures in the baseline file (10 pieces ~140-170k, 30 pieces ~240k, 60 pieces ~145-157k at 1 thread). The 8-thread / 1-thread ratio is 4.4-4.6x.

Naive games from the 10-piece position now average 54 moves against 70.4 at the baseline. Steps 3-4 were checked as behaviour-preserving against reference copies, so this difference is not explained here (unresolved, not investigated).

## Possible follow-ups (not implemented)

All gains below are inferred from the profile and counters above, not measured.

1. **Probe both sides in one ray walk.**
   - The first cell along a ray settles whose run it is: if it holds X, O's run in that direction is 0 with no free end there; if it is empty, both runs are 0 with a free end.
   - One walk per ray could therefore fill both sides' results. That is about 11-12 board reads per candidate instead of about 19, roughly 40% fewer reads in a function that takes 55-67% of CPU.
   - Expected effect: very roughly 20-25% less naive rollout CPU, if probe time scales with reads.
   - Cost: a second probe variant in `GameState`/`SequenceProbe`, and the opponent's flags would be computed even in the rare searches that stop at tier 1. Moves returned would be unchanged.
2. **Keep probe flags across moves.**
   - A move can only change the flags of cells on its four lines, within `connect` cells of it.
   - Between two searches by the same player, two moves are played. Re-probing only the candidates on their lines, within `connect - 1` cells (at most 64 cells, fewer of them empty candidates), rather than all of them (115-160 probes) has the largest potential.
   - Cost: per-player state that must stay correct across game continuations, MCTS tree reuse and player reuse, like the nearby-cell tracker in step 2. This is the kind of complexity the owner has removed before.
3. **Smaller, independent costs:**
   - `findLongestSequenceWithFreeEnd` still rescans the board (15-19% at 10 and 60 pieces).
   - The nearby-cell tracker's `init` and `HashSet` work is 13% at 30 pieces, where games are only 7 moves long.
   - `find` copies the candidate set with `toArray` and allocates two `int[]` and a result `HashSet` on every call (about 5% in `HashSet`/`toArray` frames).

## What was not run

No code changed, so none of the following was run:

- after-measurements (bare rollouts, allocation, full MCTS);
- equivalence-test coverage work;
- the test suites (`mvn -pl game test`, the slow `MCTSPlayerTests` and `NaivePlayerTests`, `mvn -pl server -am test`).

RANDOM_NEARBY and UNIFORM_RANDOM were not measured.

## Reproducing

Build and classpath as in the baseline file's [Reproducing](mcts-baseline-analysis.md#reproducing) section, with `CP=game/target/classes:game/target/test-classes:$(cat cp.txt)`.

```
M=org.atorma.tictactoe.game.player.mcts.MCTSBenchmark

# throughput, one JVM per pass
caffeinate -is java -Xmx1g -Dbenchmark.mode=rollouts -Dbenchmark.strategies=NAIVE \
    -Dbenchmark.positions=10,30,60 -Dbenchmark.rollouts.threads=1,8 -cp $CP $M | grep '^ROLLOUT '

# profile, one JVM per position
caffeinate -is java -Xmx1g -XX:StartFlightRecording=settings=profile,filename=naive-$p.jfr \
    -Dbenchmark.mode=rollouts -Dbenchmark.strategies=NAIVE -Dbenchmark.positions=$p \
    -Dbenchmark.rollouts.threads=1 -Dbenchmark.rollouts.millis=10000 -cp $CP $M
```

Profile shares come from `jfr print --json --events jdk.ExecutionSample`, restricted to the threads of the last `pool-N` (the measured run; the warm-up uses an earlier pool) and counting samples whose stack contains the named frame.

Tier statistics come from a copy of `MandatoryMoves.java` with an `AtomicLongArray` of counters, compiled against `game/target/classes` and put first on the classpath. It counts:

- searches, candidates and probes per side;
- which `return` in `find` was taken;
- probes with zero flags;
- the sum of `getLength(d) - 1` over the four directions per probe.

The counters are printed from a shutdown hook. The scripts and recordings were kept in a temporary session directory and are not part of this repository.
