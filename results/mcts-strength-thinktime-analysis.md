# MCTS play strength: does 4x think time win more games?

Measured 2026-12-07/08 (16:51-01:07 UTC) on branch `improve-performance` at 9b680b5. No production code was changed; this is a measurement only. Per-game data: [`strength-thinktime-games.csv`](strength-thinktime-games.csv).

## Answer

**Yes. At production settings, 5000 ms think time beat 1250 ms think time clearly in both presets, so a 4x difference in search is detectable in 100 games.**

- **Naive rollouts:** 5000 ms won 61, lost 38, drew 1. Score 61.5% (95% interval 51.7-70.4%), p = 0.027, about +81 Elo (+12 to +151).
- **Random nearby rollouts:** 5000 ms won 73, lost 27. Score 73.0% (63.6-80.7%), p = 0.000005, about +173 Elo (+97 to +249).
- **Measured search ratio:** the 5000 ms side ran 4.06 times as many iterations per move as the 1250 ms side (median per move, in both matches), so the test is a genuine 4x comparison. By game phase the ratio was 3.98-4.11 for random nearby and 3.45-4.71 for naive.

The question was "if 4x is not detectable in 100 games, further speed work is not worth it". 4x is detectable, so that condition does not rule speed work out.

What the result shows directly is that a 4x *slower* engine (1250 ms) loses to production. Whether a 4x *faster* engine would gain as much over production is inferred, not measured: that would be 20000 ms against 5000 ms, which was not run. MCTS gains usually shrink as the search grows, so the next 4x may be worth less than these numbers. See [What this can and cannot tell](#what-this-can-and-cannot-tell).

## Results

Score is for the 5000 ms side, with a draw counted as half a win. The 95% interval is the Wilson interval on the score, and the Elo interval transforms its bounds. The p-value is a two-sided exact binomial test against 50% on decisive games only (draws dropped).

| Match | Games | 5000 ms W-L-D | Score 5000 ms | 95% interval | p | Elo (interval) |
|---|---|---|---|---|---|---|
| Naive (10 games/rollout) | 100 | 61-38-1 | 61.5% | 51.7-70.4% | 0.027 | +81 (+12, +151) |
| Random nearby (25 games/rollout) | 100 | 73-27-0 | 73.0% | 63.6-80.7% | 4.7e-6 | +173 (+97, +249) |

### Split by who played X

Each side played X in exactly 50 games: the 5000 ms side in odd-numbered games, the 1250 ms side in even-numbered ones.

| Match | 5000 ms played | Games | 5000 ms W-L-D | Score | 95% interval | p | Elo (interval) |
|---|---|---|---|---|---|---|---|
| Naive | X | 50 | 34-15-1 | 69.0% | 55.2-80.1% | 0.009 | +139 (+36, +242) |
| Naive | O | 50 | 27-23-0 | 54.0% | 40.4-67.0% | 0.67 | +28 (-68, +123) |
| Random nearby | X | 50 | 44-6-0 | 88.0% | 76.2-94.4% | 3e-8 | +346 (+202, +490) |
| Random nearby | O | 50 | 29-21-0 | 58.0% | 44.2-70.6% | 0.32 | +56 (-40, +152) |

- **First-move advantage:** X won 57 of 99 decisive naive games (57.5% score) and 65 of 100 random nearby games. It is moderate, not dominant, so it does not use up most of the 100 games' information.
- **The colour split is what a constant search advantage plus a first-move advantage predicts.** As X, the 5000 ms side has both on its side; as O, it must first overcome X's edge. So the 50% null in the O rows is the wrong reference point: scoring 54% and 58% as O means beating an opponent who holds the first move. Two cells per match cannot show whether extra search helps one colour more than the other, and nothing here suggests it helps only X.

### Game lengths (plies, both sides' moves)

| Match | Mean | Median | Min | Max | Mean when 5000 ms won | Mean when 1250 ms won |
|---|---|---|---|---|---|---|
| Naive | 58.4 | 46.5 | 17 | 324 | 50.4 | 64.2 |
| Random nearby | 36.5 | 27.5 | 13 | 108 | 36.5 | 36.2 |

The single draw (naive game 79) filled the board: 324 plies, 17 minutes. Wall time was 5.08 h for naive (183 s per game) and 3.18 h for random nearby (114 s per game).

### Stability

- **Halves:** naive went 31-19 in games 1-50 and 30-19 (plus the draw) in games 51-100. Random nearby went 39-11, then 34-16.
- **Without disturbed games:** dropping naive games 1-10 and the games flagged under [Disturbances](#disturbances) leaves 56-30-1 (64.9%).

## Simulation ratio check

Per move, the harness read `MCTSPlayer.planningRollouts` (iterations) and the play count of the node the search started from, before and after the move (new simulated games). It also recorded the plays already on that node at the start (inherited from the previous turn's tree) and the wall time of `move()`.

Median iterations per move, by game phase. "Ply" is the move number in the game; both sides have about the same number of moves in each range.

| Match | Plies | 5000 ms | 1250 ms | Ratio | Ratio of new simulated games |
|---|---|---|---|---|---|
| Naive | 1-10 | 7,964 | 1,938 | 4.11 | 4.05 |
| Naive | 11-20 | 8,726 | 2,054 | 4.25 | 4.26 |
| Naive | 21-30 | 9,349 | 1,986 | 4.71 | 4.71 |
| Naive | 31-40 | 8,044 | 1,922 | 4.19 | 4.19 |
| Naive | 41-60 | 8,021 | 1,998 | 4.01 | 4.02 |
| Naive | 61+ | 6,048 | 1,752 | 3.45 | 3.46 |
| Naive | all moves | 7,872 | 1,938 | **4.06** | |
| Random nearby | 1-10 | 59,975 | 14,810 | 4.05 | 4.08 |
| Random nearby | 11-20 | 63,908 | 15,552 | 4.11 | 4.11 |
| Random nearby | 21-30 | 63,846 | 15,590 | 4.10 | 4.10 |
| Random nearby | 31-40 | 57,710 | 14,503 | 3.98 | 3.98 |
| Random nearby | 41-60 | 53,485 | 13,224 | 4.04 | 4.05 |
| Random nearby | 61+ | 47,428 | 11,677 | 4.06 | 4.06 |
| Random nearby | all moves | 60,425 | 14,870 | **4.06** | |

- **Medians, not means or totals.** The ratio of total iterations is 6.05 (naive) and 5.41 (random nearby), and per-game means vary much more. Once a game is decided, many iterations reach an end state and simulate nothing, so a move in a lost or won position can run 10-100x the usual iteration count (up to about 1.2 million in one move). Those moves dominate means and totals but say nothing about search effort in contested positions.
- **The naive 61+ ply ratio (3.45) was not investigated.** Those moves come from the long naive games only. Over all moves the medians give 4.06.
- **Think time used:** mean `move()` wall time was 5002-5004 ms against 1250-1251 ms, a ratio of 4.00. The maximum was 5035 ms and 1270 ms. Overshoot past the deadline is at most one simulated game per worker thread, because `maxThinkTimeIncludesSimulation` is false.
- **GC:** collection took about 1.7% (naive) and 3.4% (random nearby) of move time, the same for both sides. The largest heap in use at a move end was 2.4 GB, for both players' trees together, garbage included (`-Xmx4g`).

### Tree reuse

Each player keeps its tree between its own turns, so a move starts with the plays left from the previous search below the opponent's actual reply. Medians of per-game medians:

| Match | Side | Inherited plays at move start | New plays during move | Inherited share of total |
|---|---|---|---|---|
| Naive | 5000 ms | 8,838 | 93,028 | 9% |
| Naive | 1250 ms | 798 | 21,527 | 4% |
| Random nearby | 5000 ms | 502,039 | 1,568,296 | 24% |
| Random nearby | 1250 ms | 39,665 | 381,580 | 9% |

Inherited plays grow faster than 4x: the larger search covers the opponent's actual reply more deeply. Counting inherited plus new plays, the 5000 ms side's statistics at the end of a move rest on about 4.6x (naive) to 4.9x (random nearby) as many games as the 1250 ms side's. A 4x faster engine would get the same compounding, because its previous search would also be 4x larger. Reuse is therefore part of what a faster engine buys, not a flaw in the proxy.

## Is 4x think time a fair stand-in for a 4x faster engine?

For the search itself, yes (measured):

- **Fixed per-move costs inside the time budget:** the mandatory-move scan, submitting tasks and choosing the final move all run after the clock starts at `planningStartTime`. If they mattered, they would eat a larger share of the 1250 ms budget, and the iteration ratio would come out above 4. It came out 4.06 over all moves, so they are negligible.
- **Costs outside the budget:** tree pruning, logging and the harness bookkeeping add 1-4 ms per move. They affect wall time only, not the search.
- **Tree reuse:** covered above. It scales with search size, as it would for a faster engine.

Where a 4x faster engine would differ from 4x think time (inferred, not measured):

- **Production serialization:** in production (Spring profile `cloud`), the server sends the whole player to the move cloud function as JSON on every move, including the full kept tree (`MCTSPlayerDTO`, `MoveNode.toDTO()`; the tree is never depth-pruned with the presets). The function returns the updated player, and `Game.playTurn` stores it, so production does reuse the tree across turns, as this run did. A faster engine builds proportionally larger trees, so serialization time and request size would grow by about the same factor. This run kept trees in memory and did not measure that path. Before taking a large speed-up to production, check request sizes and the round-trip time.
- **Absolute speed:** production runs on Cloud Functions with 8 CPUs and 4 GiB (`move-function/deploy.sh`), not on this machine. The absolute number of simulations per move there is unknown; only the ratio is tested here.

## What this can and cannot tell

Measured:

- At 5000 ms against 1250 ms with the production presets, the longer search wins. It is significant for both presets, and strongly so for random nearby.
- The naive gain is at least about +12 Elo and at most about +151 at 95% confidence. The random nearby gain is +97 to +249.
- The search ratio really was about 4x, and both players behaved as in production: their own trees kept across turns, and no thinking during the opponent's turn.

Not measured, or only inferred:

- **5000 against 20000 ms** (a 4x faster engine at the production setting) was not run. This test compares production with a 4x slower engine. The usual pattern in tree search is that each further doubling of search buys less, so the gain from the next 4x is probably smaller than +81/+173 Elo. It could still be sizeable for random nearby, whose lower bound is far from zero.
- **Precise effect size for naive:** the interval runs from about +12 to +151 Elo. 100 games cannot tell "small but real" from "large".
- **Strength against humans:** this is self-play between identical engines. A stronger self-play result usually, but not necessarily, means stronger play against people.
- **Colour interaction:** whether the gain differs between X and O cannot be told from 50 games per colour (see [Split by who played X](#split-by-who-played-x)).
- **Earlier null results:** the earlier matches in `mcts-lock-contention-analysis.md` did not vary the amount of search at production think time. They compared code versions at equal iteration budgets, or games per rollout at 300 ms. Each could resolve only about ±10 points (roughly ±70 Elo). This is the first direct test of search amount at production settings.

## Setup

- **Players:** `MCTSPlayer` against `MCTSPlayer`, same code (HEAD 9b680b5, `game/src/main/java` compiled fresh into a scratch directory). Both used the same parameters except `maxThinkTimeMillis`: 5000 (production) or 1250.
- **Presets**, copied from `InMemoryPlayerRegistry` with no environment variables set; everything else stays at the `MCTSParameters` defaults:
  - Naive: `simulationStrategy = NAIVE`, `gamesPerRollout = 10`, `pruneDescendantLevelsGreaterThan = Integer.MAX_VALUE`.
  - Random nearby: `simulationStrategy = RANDOM_NEARBY`, `gamesPerRollout = 25`, `pruneDescendantLevelsGreaterThan = Integer.MAX_VALUE`.
  - Defaults: `numPlanningThreads = null` (8 here), `searchRadius = 1`, `pruneSiblings = true`, `pruneParent = true`, `maxThinkTimeIncludesSimulation = false`, `maxRolloutsNum` and `maxSimulatedGameTurns` unlimited, `WinLossDrawScheme`.
- **Games:** empty 18x18 board, connect 5, X first. 100 games per match. The 5000 ms side played X in odd games and O in even games (strict alternation by game number). Naive ran first, then random nearby, in one JVM.
- **Fresh players every game,** as production creates a player per game (`InMemoryPlayerRegistry.createPlayer`). Each keeps its own tree across its turns (`pruneSiblings`, `pruneParent`, no depth pruning), and both worker pools are shut down after the game.
- **No pondering:** `MCTSPlayer` searches only inside `move()`. Its worker pool idles while the opponent thinks, so the players never search at the same time.
- **Game loop:** `org.atorma.tictactoe.game.Simulator`, which copies the board for each move. Each player is wrapped in a delegating `Player` that only measures: it reads `planningRollouts` by reflection after the move and looks up node play counts read-only. It does not call `findMoveTo` or change the tree.
- **Machine:** 8 logical CPUs (4 performance + 4 efficiency, Apple Silicon), 16 GB, Temurin 21.0.13.1, `-Xmx4g`, G1, under `caffeinate -is`, nothing else of ours running.
- **Logging:** WARN. Production logs `org.atorma` at DEBUG, which also walks the tree for size logging after each search. That happens outside the think timer and changes wall time only.

## Disturbances

- **Before the run:** Chrome, WindowServer and IntelliJ IDEA were using about 1-1.3 cores, and memory was tight (about 1 GB of swap in use).
- **During the run:** `top` was sampled every 20 minutes (25 samples). Background use was mostly below 0.3 cores, with these exceptions:
  - **16:52 UTC, naive games 1-2:** WindowServer at 42% and Chrome active.
  - **About 19:52 UTC, during naive game 59:** `mediaanalysisd` at 60%.
  - Short `sysmond` and Activity Monitor bursts of 10-24%.
- **Load average is unreliable on this machine.** It read 34-105 just after the smoke run, with the CPU 70% idle and nothing of ours running, so it was not used.
- **Per-game check:** for each game, the median iterations per move over plies 1-20, compared with the match median.
  - **Naive:** games 4, 5, 8, 9, 15, 32 and 53 fell below 75% of the median for one or both sides. These are mostly in the first ten games (16:51-17:30 UTC), when the user's applications were active; rates were otherwise flat over the run. A slowdown hits both sides in proportion, so the ratio is kept, but both search a little less. None was discarded; excluding them does not change the result (see [Stability](#stability)).
  - **Random nearby:** no game fell below 75%. Per-decile medians stayed between 60,400 and 63,400 iterations per move (5000 ms side).
- **Smoke runs did not count.** They went to scratch files, and the CSV contains only the 200 real games. In order:
  - two naive games with a first version of the harness, which logged only means;
  - one attempt with the final harness, which crashed on a format bug while writing the row of its first game;
  - one naive game and one random nearby game with the fixed harness.

## The CSV

`results/strength-thinktime-games.csv`, one row per finished game, flushed and synced to disk after each game. The harness resumes from it.

- `match` (naive, nearby), `game` (1-100), `x_side` (which think time played X), `winner_side` (5000, 1250, draw), `winner_piece`, `moves` (plies), `wall_s`.
- `iters_*_mean`, `games_*_mean`, `reused_*_mean`: per-side means over the game. They are skewed by decided positions; the `games` and `reused` means also exclude each side's first move (no earlier tree to read from), while the `iters` mean includes it.
- `iters_*_median`, `games_*_median`, `reused_*_median`: the robust versions. Use these.
- `iters_*_open10`: mean over the side's first 10 moves. It is not robust either: a short game reaches decided positions within ten moves (in game 1 it equals the mean).
- `move_ms_*_mean`, `move_ms_*_max`: wall time of `move()`.
- `gc_ms_*`: GC time during that side's moves.
- `heap_max_mb`: largest heap in use after a move, both players together, garbage included.
- `loadavg_1m`: unreliable (see [Disturbances](#disturbances)).
- `finished_at`: UTC timestamp.

The per-move log behind the phase tables (`moves.csv`: match, game, side, piece, ply, iterations, new games, inherited games, ms) was written to the session scratch directory and is not in the repository.

## Reproducing

The harness is `game/src/test/java/org/atorma/tictactoe/game/player/mcts/ThinkTimeMatch.java` (a main class, not a JUnit test; it was called `ThinkH2H` during the run). The analysis scripts (`analyze.py`, `moves.py`, `disturb.py`) were kept in a temporary session directory and are not in the repository.

```
mvn -q -pl game test-compile
mvn -q -pl game dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=/tmp/cp.txt
caffeinate -is java -Xmx4g \
  -Dcsv=results/strength-thinktime-games.csv -DmovesCsv=/tmp/moves.csv -Dmatches=naive,nearby -Dgames=100 \
  -cp game/target/classes:game/target/test-classes:$(cat /tmp/cp.txt) \
  org.atorma.tictactoe.game.player.mcts.ThinkTimeMatch
```

The run resumes from the CSV, so point `-Dcsv` at a new file to start a fresh match. The original run also passed a logback configuration with the root level at WARN to keep the console quiet.

What `ThinkTimeMatch` does:

- For each match, it reads the CSV, finds the highest logged game number and continues from the next one. X is decided by game-number parity, so a resumed run keeps the alternation.
- For each game, it creates two fresh `MCTSPlayer`s with the preset and 5000 or 1250 ms, wraps each in the measuring `Player`, runs `new Simulator(start, x, o).run()`, shuts down both worker pools, then appends and syncs the row.
- If a game throws, the JVM exits with the stack trace and the game number is not skipped.

Statistics:

- Wilson interval on the score (wins plus half the draws, out of the games played).
- Exact two-sided binomial test on wins out of decisive games, against p = 0.5.
- Elo = -400 log10(1/score - 1), applied to the score and to both interval bounds.

Compiling into a scratch directory avoids depending on `game/target/classes`, which was older than the HEAD sources at the time of this run.
