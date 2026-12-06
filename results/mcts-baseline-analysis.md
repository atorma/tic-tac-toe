# MCTS performance baseline and analysis

 Baseline measured 2026-11-23 on branch `improve-performance`, before any optimisation. The optimisation steps that followed (2-4) are summarised in [Results of steps 2-4](#results-of-steps-2-4); everything from [Setup](#setup) onwards describes the baseline only.
 
## Conclusion

Board copying is not the main CPU cost in any rollout strategy. Each strategy is dominated by something else:

| Strategy | Dominant cost | Share of CPU |
|---|---|---|
| Naive | `MandatoryMovePlayer.getMandatoryMoves` lookahead | 73-87% |
| Random nearby | `NearbyEmptyCellTracker` rebuilt about once per simulated move | 73% |
| Uniform random | `GameState.update` sequence scan on each played move | 75% |

- **Copying between simulations and turns is negligible.** Node expansion (`MoveNode.<init>`) is at most 1.1% of CPU; the per-game copy in `Simulator.run` is at most 2.4% of allocation.
- **The lookahead copies in the naive strategy are real but secondary.** They produce about 60% of naive allocation (4-13 GB/s of `Piece[]`) and GC pauses take 2-7% of wall time, but a board copy is only about 28% of each `GameState.next()` call (`getCopy()` 56-60 ns of `next()` 199-213 ns).
- **The larger cost is the sequence update after each copy.** `findSequencesThatCrossCell` allocates a `Cell` and an iterator per step and does hash-set work; it is the other 72% of `next()`.
- **The tracker rebuild is a bug.** `NearbyCellPlayer.move` rebuilds the tracker whenever `currentState.getNumPieces() <= updatedState.getNumPieces()`, which is always true mid-game. Besides dominating random nearby, it costs 8-10% of naive CPU.
- **The global lock in `MCTSPlayer` is not a bottleneck on this machine.** Threads were blocked 1.3-2.8% of the time, and bare rollouts with no tree and no lock scale the same as full MCTS. This held only at baseline speeds: once steps 2-4 made rollouts faster, the lock became a limit (see below).
- **The cloud JSON round trip is small:** 25-77 KB and roughly 2-8 ms of CPU per turn, excluding network.

## Results of steps 2-4

Step 1 was the benchmark and this baseline. Steps 2-4 were the first three items of the recommended order below, plus most of item 4.

| Step | Commit | Change |
|---|---|---|
| 2 | 33a69f5 | `NearbyCellPlayer` updates its nearby-cell tracker incrementally instead of rebuilding it every move |
| 3 | f943945 | Mandatory-move lookahead uses a non-mutating probe (`GameState.probe`, `MandatoryMoves`) instead of `state.next(move)` |
| 4 | 8f1a2bb | Allocation-free sequence update in `GameState.update`; one-scan next-longest sequence for `NaivePlayer`; cheaper tracker and allowed-moves bookkeeping; `Cell.of` cache |

A behaviour fix landed between steps 2 and 3 (78b9c2a): `MCTSPlayer` now searches among several mandatory moves and picks by expected reward. It is not a performance change.

### Bare rollouts, single thread, moves per second

Each step was measured against the code just before it, old and new alternated in one session. The "now / baseline" column multiplies across sessions, so it is approximate.

| Strategy | Pieces | Baseline | After step 2 | After step 3 | After step 4 | Now / baseline |
|---|---|---|---|---|---|---|
| Naive | 10 | 11.2k | 12.2k | 65.6k | 2.1x step 3 (~140-170k) | ~13x |
| Naive | 30 | 16.8k | 17.2k | 214k | 1.13x step 3 (~240k) | ~14x |
| Naive | 60 | 8.4-8.8k | 9.0k | 61.7k | 2.35x step 3 (~145-157k) | ~17x |
| Random nearby | all | 106-158k | ~950k | - | 3.6M | ~25-30x |
| Uniform random | all | 2.9-3.7M | - | - | 7.3M | ~2-2.5x |

- **Step 2** removed the per-move tracker rebuild: random nearby went from about 120k to about 950k moves per second.
- **Step 3** removed the lookahead copies: naive allocation fell from 6.4 GB/s to 1.6 GB/s. The 12.4x at 30 pieces is larger than the baseline profile predicted and is unexplained.
- **Step 4** on 8 threads: uniform random 13.8M to 36M, random nearby 4.4M to 16.9M, naive 2.2x / 1.16x / 2.3x at 10 / 30 / 60 pieces.

Naive at 10 pieces varied between about 140k and 170k moves per second from one JVM to the next on identical classes, so its step 4 figure is a range.

### Step 4: allocation per simulated move, single thread

| Strategy | Before | After |
|---|---|---|
| Naive, 10 / 30 / 60 pieces | 22.6 KB / 8.3 KB / 26.6 KB | 1.9 KB / 2.9 KB / 2.4 KB |
| Random nearby | 2.0-3.0 KB | 120-130 B |
| Uniform random | 670-690 B | 24-29 B |

### Step 4: full MCTS, games per second, 1 thread / 8 threads

Indicative only, since games per second depends on game length.

| Strategy | 10 pieces | 30 pieces | 60 pieces |
|---|---|---|---|
| Naive, before | 4.5k / 22.6k | 15.2k / 81k | 3.7k / 8.2k |
| Naive, after | 10.3k / 55k | 26.8k / 114k | 6.0k / 21.5k |
| Random nearby, before | 21k / 81k | 19k / 74k | 17k / 73k |
| Random nearby, after | 73k / 205k | 73k / 219k | 64k / 241k |
| Uniform random, before | 26k / 112k | 31k / 130k | 34k / 153k |
| Uniform random, after | 51k / 287k | 61k / 295k | 71k / 342k |

### Findings along the way

- **The naive 60-piece scaling question was a metric artefact.** With 8 threads the search reaches deeper positions with longer games (26.2 moves per game against 15.1 with 1 thread). In moves per second it scaled 4.0x before step 4 and 4.4x after, like bare rollouts.
- **The lock now limits full MCTS.** After step 4, random nearby at 30 pieces scaled 2.8x from 1 to 8 threads in full MCTS against 4.6x in bare rollouts, with about 36% of thread time blocked in `propagateSimulationResult`. This is what step 5 addresses; it is not covered in this file.
- **Behaviour.** Steps 2-4 are checked against test-only copies of the old code (`Reference*` classes and `*EquivalenceTests`). The one intended difference is in `RandomNearbyPlayer`: the pick is still uniform over the same cells, but a given random draw maps to a different cell. Rollout win rates and game lengths before and after step 4 agreed within noise; the naive comparison had limited power.
- **JSON.** After step 4 the game state JSON no longer contains `updatedSequences`. JSON from older code, which has the field, is rejected by the new code, so the server and the cloud function must be deployed at the same version.

### Profile after step 4 (bare rollouts, single thread)

| Strategy | Main remaining costs |
|---|---|
| Naive | `GameState.probe` under `MandatoryMoves.find` 54-63%; board rescan about 14% at 60 pieces; tracker hash set about 20% at 30 pieces |
| Random nearby | tracker updates and rebuild about 80%; `GameState.update` 15-19% |
| Uniform random | allowed-moves lookup and removal about 45%; sequence counting 38%; `checkAllowedMoves` 9% |

## Recommended order of work

Written at the baseline. Items 1-3 are done (steps 2-4); of item 4, the next-longest sequence scan is done and `checkAllowedMoves` is cheaper but still a full scan.

1. **Fix the tracker rebuild** in `NearbyCellPlayer`. Flipping `<=` is not enough: in rollouts the stored and incoming state are the same mutated object, and players are reused across the games of one iteration. Track the piece count after the player's own move and update incrementally only when the incoming count is exactly one more and an opponent move is given.
2. **Replace `state.next(move)` in `getMandatoryMoves` with a non-mutating probe** that returns the sequences through a cell if a piece were placed there. It must replace the whole `next()` call, not only the copy.
3. **Make `findSequencesThatCrossCell` allocation-free** (int-indexed walks, no `Cell` per step, no hash set). This is the dominant cost for uniform random and most of what remains in naive after item 2.
4. Smaller: `checkAllowedMoves` full scan per game (6.7% CPU in uniform random), `getMoveElongatingNextLongestSequence` (13% of naive CPU at 60 pieces).

Not worth pursuing on the baseline evidence: lock scope, boxing in backpropagation, JSON round trip. Lock scope became worth pursuing after step 4.

Use **bare-rollout moves per second** as the before/after metric for items 1-3. Games per second depends on game length, which varies with position (see caveats).

## Setup

- Machine: 8 logical CPUs (4 performance + 4 efficiency cores, Apple Silicon), 16 GB RAM, Temurin 21.0.13, `-Xmx1g`.
- Board 18x18, connect 5. Fixed positions with 10, 30 and 60 pieces, X to move, generated once with seeded random adjacent moves and accepted only if there was no winner and no mandatory move.
- Production presets from `InMemoryPlayerRegistry`: naive 10 games per rollout, random nearby 25, uniform random 700. Think time 5000 ms, search radius 1.
- One JVM per case, 1 discarded warm-up run plus 3 measured runs. Matrix run twice (pass A / pass B).
- Simulated games counted from the root's `getNumPlays()` with `pruneParent=false` and `pruneSiblings=false` (pruning runs after planning, so throughput is unaffected).

## Full MCTS: simulated games per second

Mean of 3 runs, pass A / pass B.

| Strategy | Pieces | 1 thread | 8 threads | 8/1 | Tree size, 8 threads |
|---|---|---|---|---|---|
| Naive | 10 | 833 / 890 | 2597 / 2473 | ~3x | ~1300 |
| Naive | 30 | 2182 / 2162 | 6877 / 6528 | 3.0-3.2x | ~3400 |
| Naive | 60 | 276 / 249 | 1945 / 2268 | 7-9x (artefact) | ~1000 |
| Random nearby | 10 | 2682 / 2807 | 11515 / 8856 | 3.2-4.3x | ~2000 |
| Random nearby | 30 | 2210 / 2292 | 9481 / 7159 | 3.1-4.3x | ~1700 |
| Random nearby | 60 | 1965 / 1945 | 7865 / 6951 | 3.6-4.0x | ~1500 |
| Uniform random | 10 | 26488 / 25889 | 114793 / 102251 | 3.9-4.3x | ~800 |
| Uniform random | 30 | 31667 / 31151 | 129774 / 123346 | 4.0-4.1x | ~900 |
| Uniform random | 60 | 34651 / 36032 | 150075 / 156453 | 4.3x | ~1100 |

- 4 threads, 30 pieces: naive 4556, random nearby 6590 (2.9x), uniform random 94126 (3.0x).
- Iterations per second = games per second / games per rollout.
- Wall time per move was 4993-5032 ms against 5000 ms think time.

## Bare rollouts: simulated moves per second

No tree, no lock. This is the per-move baseline.

| Strategy | Pieces | Moves per game | 1 thread | 4 threads | 8 threads |
|---|---|---|---|---|---|
| Naive | 10 | 70.4 | 11.2k | - | - |
| Naive | 30 | 7.0 | 16.8k | 52k | 37k |
| Naive | 60 | 32.0 | 8.4-8.8k | 27.6k | 31.6k |
| Random nearby | 10 | 57.2 | 158k | - | - |
| Random nearby | 30 | 55 | 126k | 410k | 513k |
| Random nearby | 60 | 55 | 106k | 314k | 414k |
| Uniform random | 10 | 127.2 | 2.9M | - | - |
| Uniform random | 30 | 108 | 2.9-3.7M | 11.7M | 14.8M |
| Uniform random | 60 | 94 | 2.8-3.7M | 11.4M | 14.4M |

Uniform random single-thread figures differed by about 25% between two passes; treat that as the spread for this metric.

## JFR profile, 30-piece position

Shares are of CPU samples or allocation whose stack includes the method.

**Naive, 1 thread** (8 threads within 3 points):

- `getMandatoryMoves`: 86.7% CPU, 95.9% allocation. Within it, `GameState.update` 67.9% CPU and `isVictoryIn{Two,Three}Turns` 39% CPU.
- `getCopy` under it: 65% of allocation (0% CPU is a sampling blind spot; see caveats).
- Tracker rebuild: 8.3% CPU.
- `MoveNode.<init>` 0.2% CPU, `propagateSimulatedResult` 0.3% CPU.
- Hottest self frames: `findSequencesThatCrossCell` 35%, plus HashMap/HashSet inside it 29%.

Naive allocation:

| | 1 thread | 8 threads |
|---|---|---|
| Total | 6.4 GB/s | 22.8 GB/s |
| `Piece[]` (board copies) | 3.9 GB/s, 61% | 12.7 GB/s, 56% |
| `Cell` | 12% | 12% |
| Line iterators + `Sequence` | ~13% | ~15% |
| HashMap nodes | ~4% | ~8% |

**Naive, 60 pieces, 1 thread:** `getMandatoryMoves` 73% CPU / 92% allocation, tracker 10%, `getMoveElongatingNextLongestSequence` 13%.

**Random nearby:** `NearbyEmptyCellTracker.<init>` 72.9% CPU and 93.9% allocation; `addOccupiedCell` about 20% CPU. Allocation 3.6 GB/s at 1 thread and 12.9 GB/s at 8, about 70% of it `Cell`. About 125k tracker objects per second against 126-129k simulated moves per second, i.e. one rebuild per move.

**Uniform random:** `GameState.update` 75% CPU and 84% allocation; `checkAllowedMoves` 6.7% CPU and 13% allocation; board copy 2.3% of allocation; `MoveNode.<init>` 0.4-1.1% CPU; `propagateSimulatedResult` 0.3-1.0% CPU.

GC pause share of wall time (all young-generation G1):

| | 1 thread | 8 threads |
|---|---|---|
| Naive | 2.7% | 7.0% |
| Random nearby | 1.3% | 4.6% |
| Uniform random | 0.7% | 2.9% |

Monitor contention at 8 threads (almost all in `propagateSimulationResult`):

| | Blocked entries | Total blocked | Share of thread time | Mean wait |
|---|---|---|---|---|
| Naive | 3561 | 1.6 s | 2.0% | 454 µs |
| Random nearby | 2400 | 1.0 s | 1.3% | 422 µs |
| Uniform random | 14267 | 2.2 s | 2.8% | 156 µs |

## JSON round trip (cloud profile)

One turn from a fresh player, 30-piece position, all cores, `pruneDescendantLevelsGreaterThan=2`, median of 20 iterations.

| Strategy | Nodes | `ComputationOutput` | `ComputationInput` | Serialise | Deserialise |
|---|---|---|---|---|---|
| Naive | 78 | 24.9 KB | 26.3 KB | 0.3-0.4 ms | 1.4 ms |
| Random nearby | 145 | 44.3 KB | 45.7 KB | 0.3-0.4 ms | 2.2-2.3 ms |
| Uniform random | 247 | 75.7 KB | 77.1 KB | 0.4 ms | 3.3 ms |

## Caveats

- **Games per second depends on game length.** Naive games from the 30-piece position average 7 moves, against 70 at 10 pieces and 32 at 60. The naive 60-piece "7-9x scaling" is the same artefact.
- **Run-to-run spread.** Single-thread results agree within about 5% between passes; all-core results moved by up to 23%. Background load was about half a core; thermal state was not tracked.
- **JFR.** Recording cost about 5-10% throughput. CPU samples were dropped (about 38 per second on a busy thread against 100 expected), which is why `getCopy` shows 0% CPU; the copy share comes from the micro-timing instead. Blocked-time figures only count waits where a thread parked, so they are a lower bound.
- **Scaling ceiling.** The roughly 4x limit on 8 threads is attributed to the 4+4 core mix and memory/GC; this is inferred, not measured. Why 4 threads give only about 3x is unexplained.
- **Soft references.** With a 1 GB heap, node states were never cleared, so `MoveNode.reconstructState` never ran. A small production container could behave differently.
- **Positions** are "quiet" by construction and may be calmer than real games.
- **JSON** was measured on a first-turn tree; trees later in a game may be larger.

## Reproducing

The benchmark is `game/src/test/java/org/atorma/tictactoe/game/player/mcts/MCTSBenchmark.java`. Since 3e2b493 the test group is a pom property, so `mvn -pl game test -Dgroups=SlowTests -Dtest=MCTSBenchmark` runs it. Always give a `-Dtest=` filter with `SlowTests`: without one, `AiPlayTests` runs too and takes hours. For one JVM per case, run it through `main`:

```
mvn -q -pl game test-compile
mvn -q -pl game dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=/tmp/cp.txt
CP=game/target/classes:game/target/test-classes:$(cat /tmp/cp.txt)
M=org.atorma.tictactoe.game.player.mcts.MCTSBenchmark

# full MCTS matrix, one JVM per case
for s in NAIVE RANDOM_NEARBY UNIFORM_RANDOM; do for p in 10 30 60; do for t in 1 all; do
  java -Xmx1g -Dbenchmark.mode=matrix -Dbenchmark.strategies=$s -Dbenchmark.positions=$p \
       -Dbenchmark.threads=$t -Dbenchmark.runs=3 -cp $CP $M | grep '^RESULT'
done; done; done

# bare rollouts
java -Xmx1g -Dbenchmark.mode=rollouts -Dbenchmark.strategies=NAIVE -Dbenchmark.positions=30,60 \
     -Dbenchmark.rollouts.threads=1,4,8 -cp $CP $M | grep '^ROLLOUT '

# JSON round trip
java -Xmx1g -Dbenchmark.mode=json -cp $CP $M | grep '^JSON'

# JFR profile
java -Xmx1g -XX:StartFlightRecording=settings=profile,filename=naive-30-t1.jfr \
     -Dbenchmark.mode=matrix -Dbenchmark.strategies=NAIVE -Dbenchmark.positions=30 \
     -Dbenchmark.threads=1 -cp $CP $M
```

The original JFR recordings and analysis scripts were kept in a temporary session directory and are not part of this repository.
