# Probing candidate cells in naive rollouts: one walk for both sides, and keeping results between moves (step 8)

Measured 2026-12-08 on branch `improve-performance` at 266374c (same game code as 9b680b5), Temurin 21.0.13, `-Xmx1g`, same machine and positions as [mcts-baseline-analysis.md](mcts-baseline-analysis.md#setup). "Base" below is 266374c, "stage 1" is base plus `stage1.patch`, "stage 1 + 2" (or "s2") is stage 1 plus `stage2.patch` and is what the working tree holds; see [Dropping a stage](#dropping-a-stage) for the patches. No commits were made.

**Adopted after this analysis: stage 2 without stage 1** (the cache on the existing single-side probes; `GameState` unchanged). Where this document says the working tree holds stage 1 + 2, that was the state when it was written. The one-walk probe (stage 1), its `SequenceProbeTests` additions and the patch files were not kept in the repository. With the adopted variant: 112 fast tests, 13 `MCTSPlayerTests` and 25 server tests pass.

## Outcome

Bare naive rollouts, simulated moves per second, 1 thread (8 threads within 5 points), mean of the clean JVMs:

| Variant | 10 pieces | 30 pieces | 60 pieces |
|---|---|---|---|
| Base | 140k | 240k | 156k |
| Stage 1 (one walk for both sides) | 169k (x1.20) | 231k (x0.96) | 160k (x1.03) |
| Stage 1 + 2 (keep results between moves), the working tree | 223k (x1.60) | 311k (x1.29) | 272k (x1.75) |
| Stage 2 alone, on two single-side probes (`stage2-without-stage1.patch`) | 243k (x1.76) | 322k (x1.33) | 296k (x1.94) |

The "x" factors are against base in the same session. Full MCTS with 8 threads gains less: stage 1 + 2 is x1.37 / x1.19 / x1.65 against base in simulated moves per second (probably because the tree lock limits at these rates, as step 6 found; not re-measured).

Base has a fast mode: 2 of about 22 base JVMs ran about 20% faster on identical classes (172k / 252k / 177k and 169k / 252k / 173k at 1 thread), and in those two base matched or beat stage 1 in every cell, at 8 threads too. Neither is in the tables. Stage 1's +20% at 10 pieces is therefore against base's usual mode and no larger than base's own JVM-to-JVM gap. Stage 1 + 2 beats even those fast base JVMs, by about x1.30 / x1.23 / x1.55.

- **Stage 1: implemented, small and mixed gain.** +20% at 10 pieces, -4% at 30, +3-8% at 60 (within base's JVM-to-JVM spread). The walk reads about 40% fewer board cells, but the probe got only about 15-20% cheaper and turning probe results into flags got more expensive (see [Profile](#profile-after-stage-1)). Board reads were not the bottleneck; step 7's 20-25% estimate assumed they were.
- **Stage 2: passed the gate (it would avoid 45-69% of the remaining probes) and was implemented.** +32% / +35% / +70% over stage 1, against a predicted +64% / +47% / +77%.
- **With stage 2 in, stage 1 costs speed.** Stage 2 on two single-side probes is 5-9% faster than stage 2 on stage 1's walk in all six bare-rollout cells (7 JVMs each, two sessions) and 7-8% faster in full MCTS (9 moves each). **Recommendation: keep stage 2, drop stage 1.** That variant is `stage2-without-stage1.patch`; it leaves `GameState` untouched. It passed the 112 fast tests, `MCTSPlayerTests` and the server tests in a scratch copy; it was not profiled. See [Dropping a stage](#dropping-a-stage).
- **Moves played are identical.** Both stages, and the recommended variant, return the same mandatory moves in the same order as the code before them (equivalence tests). Fixed-seed rollouts from the three benchmark positions play exactly the same games in base, stage 1, stage 1 + 2 and the recommended variant (same hash of all moves over 2 x 20,000 games per position).
- **Naive games from the 10-piece position average 54 moves against 70.4 at the original baseline because of step 2 (33a69f5), not step 4.** See [Side finding](#side-finding-why-naive-games-got-shorter-after-step-2).

## Stage 1: probe both sides in one walk

### The change

`MandatoryMoves.find` classified each candidate cell for the side to move with one `GameState.probe` and for the opponent with another, so every candidate's 8 rays were walked twice. The first cell along a ray already decides whose run it can be: if it holds X, O has no pieces and no free end in that direction; if it is empty, neither side has pieces and both have a free end. The new `GameState.probe(row, col, piece, result, opponentResult)` walks each ray once and fills both results. `find` calls it once per candidate and classifies both results; the tier logic is unchanged.

Files: `GameState.java` (the two-sided `probe` and its private ray walk, +69 lines), `MandatoryMoves.java` (calls it; `classify` now takes a probe result instead of probing; 15 lines changed). The single-side `probe`, used by `getUpdatedSequences`, is unchanged, so nothing else that uses it can have regressed.

### Why the moves are identical

The two-sided probe produces exactly the two single-side results (lengths and free ends in all 8 directions, checked on every empty cell of 3,732 positions, about a million probe pairs). `find` then evaluates the same flags in the same candidate order. The one difference in work is that the opponent's flags are now also computed for candidates before an own winning move is found (tier 1), which does not affect the result.

### Throughput before and after (bare rollouts, simulated moves/s)

`Roll9` (scratch copy of `MCTSBenchmark`'s rollouts mode: NAIVE players recreated every 10 games, state shared between moves, 5 s measured after a 2.5 s warm-up per case). One JVM per pass, variants alternating (base, s1, s1, base, ...). Two clean sessions pooled: 10 JVMs per variant. Mean, with min-max over JVMs:

| Pieces | Threads | Base | Stage 1 | Stage 1 / base |
|---|---|---|---|---|
| 10 | 1 | 140k (135-142k) | 169k (165-172k) | 1.20 |
| 10 | 8 | 645k (617-698k) | 769k (734-816k) | 1.19 |
| 30 | 1 | 241k (239-247k) | 232k (227-238k) | 0.96 |
| 30 | 8 | 1.03M (0.99-1.13M) | 1.02M (0.99-1.05M) | 0.98 |
| 60 | 1 | 153k (138-160k) | 160k (158-163k) | 1.05 |
| 60 | 8 | 629k (579-701k) | 680k (652-722k) | 1.08 |

- The machine was idle before every JVM (88-94% idle). Short spikes of other processes (`contactsd`, `launchd`, `mds`, Activity Monitor, IntelliJ) were logged during some runs; the one at the start of the first base JVM of the second session coincides with its 135k at 10 pieces, the lowest base figure. These runs are kept.
- A first session (4 JVMs per variant), during which the load average climbed to 47, agreed (+15% / -4% / +0% at 1 thread). Its first base JVM ran 10 pieces at 172k against 135-142k in all other base JVMs; step 4 also saw base at 10 pieces jump between about 140k and 170k from JVM to JVM. That session is not used.
- **60 pieces:** base varies more between JVMs (138-160k) than stage 1 (158-163k), so the gain there is within base's spread; it is not demonstrated.
- **Allocation** rose by about 115 bytes per simulated move (1.80 / 2.81 / 2.23 KB to 1.92 / 2.92 / 2.34 KB at 10 / 30 / 60 pieces, `ThreadMXBean` allocated bytes of the worker threads): the second `SequenceProbe` per search.

### Profile after stage 1

JFR `settings=profile` with `-XX:+DebugNonSafepoints` (without it, inlined frames are attributed imprecisely: `classify` appeared to take 34-44% self time), 10 s single-thread rollouts, about 700 samples per recording, so each share is about ±2 points. Share of CPU samples whose stack contains the frame:

| | 10, base | 10, stage 1 | 30, base | 30, stage 1 | 60, base | 60, stage 1 |
|---|---|---|---|---|---|---|
| `GameState.probe` (incl. the ray walk) | 45.2% | 37.5% | 47.2% | 38.2% | 46.6% | 37.4% |
| `classify`, outside the probe | 19.5% | 22.7% | 23.6% | 32.0% | 23.1% | 28.7% |
| probe + classify | 64.7% | 60.2% | 70.8% | 70.1% | 69.7% | 66.0% |
| `MandatoryMoves.find` (total) | 73.3% | 68.7% | 78.8% | 78.7% | 76.2% | 73.9% |
| `findLongestSequenceWithFreeEnd` (board rescan) | 19.9% | 22.7% | 0% | 0% | 16.2% | 15.8% |
| `NearbyEmptyCellTracker` | 4.6% | 6.1% | 19.0% | 17.8% | 5.9% | 7.7% |

Per simulated move at 30 pieces (shares scaled by the throughput ratio), the probe got about 15% cheaper and `classify` about 40% more expensive. This rests on one recording pair per position with about ±2 points per share; the shifts at 10 and 60 pieces are similar in direction but closer to that noise. The JIT inlines everything into `find` in both versions (checked with `-XX:+PrintInlining`). Why `classify` got slower is not established; a plausible cause is that both sides' results are now written before either is read, so the CPU can overlap less of the walk with the classification. That is inferred, not measured.

## The gate for stage 2

Measured on stage 1 with scratch instrumentation (not in the repository): every naive player simulated a cache of its candidates' classifications, invalidated as stage 2 would, while still probing every candidate so that every kept classification could be compared with a fresh one. 4 s single-thread rollouts per position, 0.7-1.1 million searches each.

| | 10 pieces | 30 pieces | 60 pieces |
|---|---|---|---|
| Probes per search (stage 1: one per candidate looked at) | 57.8 | 65.0 | 80.1 |
| Still needed, invalidating lines within `connect` (stage 2) | 34.9% | 54.5% | 31.0% |
| Still needed, exact read set (only cells a previous walk read) | 19.2% | 40.7% | 17.7% |
| Still needed, oracle (flags actually changed, or never classified) | 7.8% | 33.4% | 9.2% |
| Searches that are a player's first in its game (always full) | 3.7% | 28.6% | 6.2% |
| Probe + classify share of stage 1 CPU (two recordings) | 59-60% | 67-70% | 63-66% |

- The kept classification was never different from a fresh one under either invalidation scheme (checked on every probe).
- The line scheme saves 45-69% of the remaining probes, above the ~30% threshold at all three positions. It is simpler than the exact read-set scheme (no per-ray reach to store), and the exact scheme would save only 14-17 points more.
- At 30 pieces games are 7 moves long, so 29% of searches are a player's first in a game, which no cache can avoid.
- Expected gain if probe time is proportional to probes: 1 / (1 - share x saving) = 1.64x / 1.47x / 1.77x at 10 / 30 / 60 pieces, before the cost of invalidation (about 44 cells per move) and cache lookups. Inferred.
- The 30- and 60-piece rollouts are scripted (every game is the same forced line; see the fixed-seed hashes below), so their numbers describe one line each. This is thin as evidence about naive play in general.

## Stage 2: keep probe results between moves

### The change

Each naive player keeps, for every board cell, the classification (both sides' flags) that its last probe of the cell produced. A search uses a candidate's kept classification if there is one, otherwise probes the cell and keeps the result. Whenever the player's nearby-cell tracker is updated with a move (the opponent's or its own), the player forgets the classifications of the cells on that move's four lines within `connect` cells; whenever the tracker is rebuilt, it forgets all of them. The search is otherwise unchanged and iterates the candidates in the same order.

Files:
- `MandatoryMoves.java`: package-private `find(state, side, candidates, cache)`, which the public `find` calls with no cache; a package-private nested `Cache` (an `int` per board cell holding X's flags and O's flags, or `UNKNOWN`) with `clear` and `cellOccupied`. Both sides' flags are computed before the tier-1 check, so a kept entry is always complete.
- `NearbyCellPlayer.java`: two protected no-op hooks, `trackerRebuilt(state)` and `cellOccupied(state, cell)`, called exactly where the tracker is rebuilt or updated.
- `MandatoryMovePlayer.java`: holds the cache (package-private for the tests), overrides the two hooks, and passes the cache to `find`.

Stage 2 adds no public API besides the two protected hooks (stage 1 added the public two-sided `GameState.probe`). `MCTSPlayer` (including its own mandatory-move check at the real root, which uses the public `find`), `MoveNode`, presets and JSON are unchanged.

### Design decisions

- **Why `connect` cells.** A probe reads, along each of its 8 rays, the run of pieces equal to the first piece met and the cell after the run. In a state that is not at the end, no side has `connect` pieces in a row, so a run is at most `connect - 1` long and the farthest cell read is `connect` cells away. A piece placed anywhere else is never read, so it cannot change the result. `connect - 1` is not enough for the flags: with `connect - 1` own pieces in a row next to the cell, filling the cell after them changes its free end, and so the win-in-two and win-in-three flags (the win-in-one flag stays set, so the returned moves would happen to stay the same, but only through the tier order). The test detects `connect - 1`; see [Tests](#tests).
- **Where the state lives and how it is invalidated.** In the player, next to the tracker, driven by the tracker's own events. The tracker already decides when the state is provably the previous one plus known moves (piece count exactly one more than after this player's last returned move, an opponent's move given, not at the end) and rebuilds otherwise: in a new game, when a player is reused for the next game of a rollout batch, when a game is continued with no opponent's move, after `planMove` returned null, and in `MCTSPlayer`'s own root check (which has no cache). The cache is cleared on every rebuild and updated on every incremental update, so it can be wrong only when the tracker is.
- **Early returns.** Validity is per cell, not per search. A search that stops early (own win in tier 1) leaves the cells after the winner as they were: unknown or still valid. Each entry holds both sides' flags, computed together, so an entry is never half filled.
- **Order.** The search iterates the candidate set in its own order and reads flags that equal a fresh probe's, so the result set is built by the same adds in the same order.
- **Side.** Entries are kept by piece (X, O), not by "mine/theirs", so a `setPiece` between games cannot mix them up.

### Why the moves are identical

Invariant: every kept classification equals what a fresh probe of that cell would give in the current state. It holds after a probe; a move can change only the cells it invalidates (argument above); every other change of state goes through a tracker rebuild, which clears the cache. This rests on the tracker's existing assumption that a state with exactly one piece more than after the player's last move, given with the opponent's move, is that move's continuation; the cache is wrong in exactly the cases where the tracker would be. Given the invariant, `find` sees the same flags as the stage 1 search in the same order and returns the same set built in the same order.

### Throughput before and after (bare rollouts, simulated moves/s)

`Roll9` as above, one session with the variants alternating base, s1, s2, s2, s1, base, twice: 4 JVMs per variant. Mean, with min-max over JVMs:

| Pieces | Threads | Base | Stage 1 | Stage 1 + 2 | s2 / s1 | s2 / base |
|---|---|---|---|---|---|---|
| 10 | 1 | 140k (135-141k) | 169k (165-172k) | 223k (221-226k) | 1.32 | 1.60 |
| 10 | 8 | 624k (617-629k) | 750k (734-766k) | 995k (983-1001k) | 1.33 | 1.59 |
| 30 | 1 | 240k (239-241k) | 231k (229-234k) | 311k (307-313k) | 1.35 | 1.29 |
| 30 | 8 | 1.00M (0.99-1.01M) | 0.99M (0.99-1.00M) | 1.32M (1.30-1.33M) | 1.33 | 1.32 |
| 60 | 1 | 156k (151-160k) | 160k (158-163k) | 272k (271-274k) | 1.70 | 1.75 |
| 60 | 8 | 623k (602-632k) | 662k (652-674k) | 1.12M (1.11-1.12M) | 1.69 | 1.79 |

- **Disturbed sessions, discarded.** The first stage 2 session was interrupted by a game (80-145% CPU) after five JVMs; its first five JVMs agreed with the table (s2 at 1 thread 216-223k / 305-314k / 277-279k). A second session ran with `signpost_reporter` at about 88% of one core for 11 of its 12 JVMs; its results also agreed (s2 / s1 1.31 / 1.27 / 1.67 at 1 thread). The table is a third session, quiet apart from short spikes.
- **Measured against predicted:** s2 / s1 is 1.32 / 1.35 / 1.70, against 1.64 / 1.47 / 1.77 predicted at the gate. 60 pieces meets the prediction; 10 pieces falls well short. Per the profile below, probe + classify fell by about 47% at 10 pieces (in stage 1 time units) although 65% of the probes went: the probes that remain are those near the last moves, where runs are longer and classification does more work. The cache lookups and invalidation add a little. Inferred from the profile, not measured separately.
- **Allocation:** 1.92 / 2.96 / 2.34 KB per simulated move, as stage 1 except at 30 pieces (+36 bytes): each player allocates its board-sized `int[]` cache (1.3 KB) when created, i.e. every 10 games, and games from 30 pieces are 7 moves long.

### Stage 2 on stage 1's walk, or on two single-side probes

Stage 2 does not need stage 1: a cache entry holds both sides' flags, and the search can compute them with two single-side probes as before. This variant (`s2only`: stage 1 + 2 with only the two probe calls in `find` replaced) was measured against stage 1 + 2 in two sessions, alternating, 7 JVMs each:

| Pieces | Threads | Stage 1 + 2 | Stage 2 on single-side probes | Ratio |
|---|---|---|---|---|
| 10 | 1 | 222k (219-228k) | 241k (238-246k) | 1.09 |
| 10 | 8 | 996k (962-1045k) | 1.07M (1.05-1.08M) | 1.08 |
| 30 | 1 | 295k (281-312k) | 320k (309-330k) | 1.09 |
| 30 | 8 | 1.25M (1.17-1.35M) | 1.35M (1.31-1.39M) | 1.08 |
| 60 | 1 | 274k (271-278k) | 291k (284-296k) | 1.06 |
| 60 | 8 | 1.13M (1.11-1.14M) | 1.18M (1.17-1.20M) | 1.05 |

The clean version of that variant (`stage2-without-stage1.patch`, applied to base and built separately) then ran against base in one more session (3 JVMs each): 243k / 322k / 296k at 1 thread (x1.76 / x1.33 / x1.94 over base), 1.09M / 1.37M / 1.20M at 8 threads (x1.71 / x1.34 / x1.93). A possible reading is that once the cache has removed the cheap probes far from the action, the probes left are the kind where the two-sided walk loses, as it already did at 30 pieces in stage 1. That is a hypothesis: the variant also differs in computing both sides' flags in one loop, and "two single-side probes in one loop, without a cache" was not measured against base. The recommendation does not depend on the reason.

### Profile after stage 2

Same JFR settings as for stage 1, 10 s single-thread recordings of stage 1 + 2 (about 690 samples each):

| | 10 pieces | 30 pieces | 60 pieces |
|---|---|---|---|
| probe + classify (stage 1: 60.2% / 70.1% / 66.0%) | 41.8% | 50.9% | 36.1% |
| `MandatoryMoves.find` (total) | 58.9% | 66.0% | 55.9% |
| `find` outside probe and classify (candidate `toArray`, result `HashSet`, cache) | 17.2% | 15.1% | 19.7% |
| of which `HashSet` and `toArray` frames | 11.4% | 11.3% | 12.8% |
| `findLongestSequenceWithFreeEnd` (board rescan) | 25.9% | 0% | 26.4% |
| `NearbyEmptyCellTracker` | 6.7% | 26.1% | 9.3% |
| `GameState.update` | 1.3% | 1.2% | 1.0% |

Probing is no longer the only large cost. What is left besides it: the board rescan in `findLongestSequenceWithFreeEnd` (about a quarter at 10 and 60 pieces), the tracker at 30 pieces (a quarter, mostly its rebuild at the start of each 7-move game), and the per-search copies in `find` (about 11-13%). These are step 7's follow-up 3, unchanged.

### Full MCTS, 8 threads, naive

The step 6 harness (`Bench6`): a fresh `MCTSPlayer` with the naive preset (10 games per rollout), 8 threads, 5 s per move, one 2 s warm-up move and three measured moves per JVM, simulated games and moves counted through a reward-scheme wrapper. Variants alternating base, s1, s2, s2, s1, base: 6 moves per variant.

| Pieces | Base | Stage 1 | Stage 1 + 2 | s2 / s1 | s2 / base | Moves per game (base / s1 / s2) |
|---|---|---|---|---|---|---|
| 10 | 1.03M (0.88-1.10M) | 1.20M (1.18-1.24M) | 1.41M (1.25-1.49M) | 1.17 | 1.37 | 18.4-19.8 / 19.2-20.1 / 19.4-20.6 |
| 30 | 1.07M (0.94-1.18M) | 1.05M (0.93-1.17M) | 1.28M (1.22-1.33M) | 1.21 | 1.19 | 6.8-8.9 / 7.3-9.3 / 6.7-7.8 |
| 60 | 456k (452-464k) | 522k (507-527k) | 751k (736-756k) | 1.44 | 1.65 | 25.9-29.3 / 26.0-27.1 / 23.5-26.0 |

- Simulated moves per second over the move's wall time. Games are shorter in full MCTS than in bare rollouts because the search starts rollouts from deeper nodes; at 30 pieces the game length is bimodal from move to move, so compare those figures loosely.
- An earlier session whose first three JVMs ran during the `signpost_reporter` load gave s2 / s1 1.20 / 1.10 / 1.46 and s2 / base 1.35 / 1.18 / 1.66.
- The gains are smaller than in bare rollouts at 10 and 30 pieces; step 6 found the tree lock limiting at these rates. Not re-measured here.
- **The recommended variant in full MCTS:** one more session, alternating stage 1 + 2 and the variant (s2, alt, alt, s2, s2, alt; 9 moves each): 1.41M / 1.26M / 758k for stage 1 + 2 against 1.50M / 1.36M / 811k for the variant (x1.07 / x1.08 / x1.07; ranges 1.21-1.55M / 1.18-1.34M / 729-772k against 1.38-1.55M / 1.28-1.47M / 786-845k). Against base that is roughly x1.47 / x1.28 / x1.76, combining two sessions (inferred).

### Random nearby, unchanged

Stage 2 changes `NearbyCellPlayer.move`, which random nearby rollouts also run (the two hooks do nothing there). `MCTSBenchmark` rollouts mode with RANDOM_NEARBY, stage 1 against stage 1 + 2, 3 JVMs each: 0.99-1.02x in all six cells (3.2-3.8M moves/s at 1 thread, 14.5-17.9M at 8).

## Behaviour check: fixed-seed rollouts

`Roll9` in check mode fixes the main thread's `ThreadLocalRandom` seed (through reflection, `--add-opens java.base/java.lang`), plays 20,000 naive games from each position exactly as the benchmark does (players reused for 10 games, shared state), and hashes every move played.

| Pieces | Seed | Mean moves | Lengths min / q1 / median / q3 / max | Winner | Base, s1, s1 + 2, s2 alone |
|---|---|---|---|---|---|
| 10 | 1 | 54.07 | 12 / 12 / 16 / 114 / 114 | O 100% | same hash |
| 10 | 2 | 54.69 | 12 / 16 / 58 / 114 / 114 | O 100% | same hash |
| 30 | 1, 2 | 7.00 | 7 throughout | X 100% | same hash, also across seeds |
| 60 | 1, 2 | 32.00 | 32 throughout | O 100% | same hash, also across seeds |

The 30- and 60-piece games do not depend on the random draws at all.

## Tests

- `mvn -pl game test`: 113 pass (93 before, plus 2 in stage 1 and 18 in stage 2). The recommended variant has 112 (no two-sided probe to test); it was run in a scratch copy, together with the two commands below.
- `mvn -pl game test -Dgroups=SlowTests -Dtest=MCTSPlayerTests`: 13 pass, on stage 1 and on stage 2. (`NaivePlayerTests` is a fast test and runs in the 113.)
- `mvn -pl server -am test`: 25 server tests pass (plus the 113 game tests), on stage 1 and on stage 2.

New and changed tests (all `FastTests`):

- **Stage 1, `SequenceProbeTests.probing_both_sides_gives_the_same_results_as_probing_each_side`:** every empty cell (plus a few occupied ones) of 3,732 positions on 18x18/5, 7x7/4, 3x3/3, 4x4/2, 1x1/1 and 2x2/5 boards, both pieces: random nearby games, random fills and up to 400 threat-rich positions per board size. All fields of both results are compared. 1,020,086 probe pairs, 231,238 of them with a sequence longer than 1. Breaking the opponent's free-end rule in the walk makes it fail (checked once).
- **`TestPositions.withThreats`:** seeded threat-rich positions: lines of 2 to `connect - 1` pieces, some with a one-cell gap ("broken" lines), some blocked at one end, many starting at an edge or a corner, many crossing a previous line of the same side, and pairs of `connect - 3` pieces meeting at an empty cell.
- **Stage 1, `MandatoryMovesEquivalenceTests.positions_with_threats`:** 1,500 such positions each on 18x18/5 and 7x7/4, both sides to move, against the reference implementation from step 3. Reference result tiers with the players' candidate set:

  | | none | own win in 1 | block win in 1 | own win in 2 | block win in 2 | own win in 3 | block win in 3 |
  |---|---|---|---|---|---|---|---|
  | 18x18 connect 5 | 2000 | 150 | 146 | 332 | 290 | 41 | 41 |
  | 7x7 connect 4 | 696 | 635 | 551 | 575 | 359 | 106 | 78 |

  The existing tests of that class (random games, fills, naive-like games, all 3x3 positions, connect 2) also pass on both stages; together the class checks about 55,000 searches.
- **Stage 2, `MandatoryMovesCacheTests`:** naive players whose every search first checks that each kept classification on the board belongs to an empty cell and equals a fresh one, then that the cached search returns exactly what the search without a cache returns, in the same order. Scenarios: two naive players reused for 20 consecutive games from the same start (as in rollouts), with and without board copies, on 18x18/5 from 0 and 30 pieces, 7x7/4 and 3x3/3; a naive player against random nearby players with distance 1 and 2 on both sides; games stopped after 1-7 turns and continued by a new simulation with the same players; and one player asked to move in states that do not follow from its previous move (two extra moves in between, opponent's move not given, a detour to an earlier state of the game or to a state of another game). Each scenario asserts that kept classifications were actually used (at least 10% of candidates on 18x18, 5% on 7x7, 2% in the non-consecutive scenario, none on 3x3; 25 repeated runs of the class all passed). In one run, 29-56% of candidates were already classified on 18x18, 15-18% on 7x7, 10% in the non-consecutive scenario and 1-3% on 3x3 (where no minimum is asserted). These games use `ThreadLocalRandom` like the other player tests, so the counts vary from run to run.
- **Mutation check of the stage 2 test (run once, not kept):** invalidating only within `connect - 1` cells, only within 1 cell, not invalidating on the player's own move, not on the opponent's move, or not clearing on a tracker rebuild each made the tests fail (2 to 19 failures each).
- The existing `MandatoryMovesEquivalenceTests.naive_players_in_simulated_games` and `NearbyCellPlayerTrackerTests` now also run through the cached search.

## Side finding: why naive games got shorter after step 2

Fixed-seed runs (4,000 games from the 10-piece position, seed 7) of each step's commit, built from `git archive` in a scratch directory:

| Commit | Mean moves | X wins | Hash |
|---|---|---|---|
| 3e2b493 (baseline) | 70.4 | 16% | ca1f... |
| 33a69f5 (step 2) | 54.2 | 0% | c6da... |
| f943945 (step 3) | 54.2 | 0% | c6da... (same) |
| 8f1a2bb (step 4) | 54.2 | 0% | c6da... (same) |
| 33a69f5 with the tracker always rebuilt | 55.6 | 12% | eefd... |

Steps 3 and 4 play exactly the same games as step 2, so step 4's changed random-draw-to-cell mapping (random nearby only) is not the cause. The change came with step 2. At the baseline, a naive player reused for the next game of a rollout batch saw fewer pieces than in its last state and therefore did not rebuild its tracker: its first move of each new game was chosen from the previous game's end-of-game candidate cells. Step 2 fixed that, which accounts for most of the difference in length (70.4 to 55.6 moves with the tracker always rebuilt). The rest is not small in outcome: with the tracker always rebuilt X still wins 12% of the games, with step 2's incremental tracker X never wins. That part is consistent with the incrementally updated `HashSet` iterating the same candidates in a different order than a freshly built one, which changes which of several equally mandatory moves is "first found"; that part is inferred, not isolated. The 60-piece games are the same at all commits.

## What was not run, and what is thin

- UNIFORM_RANDOM was not measured; it does not use `NearbyCellPlayer` or `MandatoryMoves`. RANDOM_NEARBY was measured only in bare rollouts (unchanged).
- `getUpdatedSequences` and move updates use the unchanged single-side probe and `countPieces`, so they were not re-measured.
- No JMH micro-benchmark; per-probe costs are inferred from JFR shares and throughput.
- The stage 1 explanation for 30 pieces (why `classify` got slower), and why the two-sided walk loses once stage 2 is in, are hypotheses.
- The recommended variant was measured in one bare-rollout session against base, two against stage 1 + 2, and one full-MCTS session against stage 1 + 2; it was not profiled.
- The 30- and 60-piece positions are scripted lines; the 10-piece position is the only one with varied play.
- `AiPlayTests` and `ThinkTimeMatch` were not run, as instructed.

## Dropping a stage

The patches are in the session's scratch directory, `/private/tmp/claude-501/-Users-anssi-Code-tic-tac-toe/dedc2ea2-a9c0-4654-8a79-05c83ccc1f77/scratchpad/p9/`, which is temporary (cleared on reboot); copy them if they are to be kept. All three were checked on copies of the trees.

- `stage1.patch`: base (266374c) to stage 1.
- `stage2.patch`: stage 1 to stage 1 + 2 only, including the new `MandatoryMovesCacheTests.java`.
- `stage2-without-stage1.patch`: base to the recommended variant (stage 2 on two single-side probes, plus the threat-position tests from stage 1; no `GameState` change).

From the working tree (stage 1 + 2), in the repository root:

- Keep stage 1, drop stage 2: `git apply -R stage2.patch`. Leaves exactly the stage 1 sources.
- Keep stage 2, drop stage 1 (recommended): `git apply -R stage2.patch && git apply -R stage1.patch && git apply stage2-without-stage1.patch`. Dropping stage 1 is not a plain reverse of `stage1.patch`, because stage 2's `find` calls the two-sided probe.
- Drop both: `git apply -R stage2.patch && git apply -R stage1.patch` leaves exactly 266374c's `game/src`.

## Reproducing

Build and class path as in the baseline file's [Reproducing](mcts-baseline-analysis.md#reproducing) section; the harnesses below were scratch programs, not part of the repository. Each variant's compiled `game/target/classes` was copied to its own directory and put first on the class path, with the base `test-classes` (for `MCTSBenchmark`'s positions) after it.

- Bare rollouts: `Roll9 -Dmode=rate -Dthreads=1,8 -Dmillis=5000` (moves/s and `ThreadMXBean` allocated bytes per move of the worker threads), one JVM per variant in the order base, s1, s2, s2, s1, base, repeated, under `caffeinate -is`. Before each JVM the script logged `top`'s CPU idle and, every few seconds during the run, any other process above 10% CPU.
- Behaviour: `Roll9 -Dmode=check -Dgames=20000 -Dseed=N --add-opens java.base/java.lang=ALL-UNNAMED`.
- Full MCTS: the step 6 harness `Bench6` (`-Dstrategies=NAIVE -Dpositions=10,30,60 -Dthreads=8 -Druns=3`), which counts simulated games and moves through a reward-scheme wrapper.
- Profiles: `-XX:+UnlockDiagnosticVMOptions -XX:+DebugNonSafepoints -XX:StartFlightRecording=settings=profile`, 10 s single-thread rollouts, measured pool's samples only (step 7's script).
- Gate counters: scratch copies of `NearbyCellPlayer`, `MandatoryMovePlayer` and `MandatoryMoves` (stage 1) plus a counter class, first on the class path.
