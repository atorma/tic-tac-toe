# MCTS lock contention: where the lock is held, and building nodes outside it (step 6)

Measured 2026-12-06 on branch `improve-performance`, on top of d6c57aa (step 5, batched back-propagation). "Old" below means d6c57aa, "new" means d6c57aa plus the change described in [The change](#the-change).

**Outcome: the change was not adopted.** It was measured and then reverted, because about +1% throughput did not justify the extra API and the third lock acquisition. The repository code is d6c57aa; of this step only `MCTSPlayerConcurrencyTests` (which also passes on the old code) and this document remain. The three `MoveNodeTests` described under [Behaviour checks](#behaviour-checks) were reverted with the change, so the fast test count is 93, not 96.

## Summary

- **Threads wait at back-propagation because other threads hold the lock in selection (measured).** Back-propagation holds the lock about 1 µs per iteration; selection and expansion hold it 23-31 µs. With 8 threads the lock is busy 20-48% of the time in the contended cases (naive at 10 and 30 pieces, random nearby at all three).
- **Node construction is about half of that hold time, not most of it (measured).** It is 37-60% of all hold time with 8 threads (42-52% for naive at 30 pieces, the most contended case, across four instrumented JVMs); descending the tree and scoring children by UCT is the rest. So the second half of the hypothesis fails where contention is worst. The step was planned to stop at that point; the change was implemented anyway so that its value could be measured against the alternative below. Within construction, filtering the allowed moves (`NearbyMovesFilter`) is 81-94%.
- **The change** builds the new node outside the lock: reserve the move under the lock, build the node without it, add it to the tree under the lock. It halves lock hold time and cuts the time threads spend waiting by 23% (naive) and 45% (random nearby) at 30 pieces. The extra lock acquisition to add the node costs back part of the naive gain.
- **Throughput effect is small:** about +1% for random nearby in the one drift-free old/new alternation over all positions (+4-7% in other sessions), naive unresolved (its run-to-run spread is larger than the effect), uniform random unchanged. No difference in play strength at equal iteration budgets (100 games per strategy), tree shape or wasted work was detected.
- **Doubling `gamesPerRollout` removes more contention than the change, with no code,** and did not measurably cost throughput (random nearby gained 5-9% in the sweep table, from 2 runs per cell); 4x the preset played even with the preset at equal think time (100 games each for naive and random nearby, 300 ms).
- **Recommendation: preset change only, for random nearby (25 to 50 games per rollout);** leave naive and uniform random as they are; the code change is optional. See [Recommendation](#recommendation).

## Background

`MCTSPlayer` plans a move with several worker threads that share one search tree, guarded by one lock (`synchronized (this)` in `MCTSPlayer`). Each worker repeats an iteration:

1. **Selection and expansion, under the lock:** descend the tree by UCT score to a node that still has unexpanded moves, pick one of them at random and build its node (`MoveNode.<init>`: copy and update the game state, generate a UUID, filter the allowed moves into the new node's unexpanded moves).
2. **Simulation, without the lock:** play `gamesPerRollout` games from the new node with the rollout players.
3. **Back-propagation, under the lock:** add the results to the node and all its ancestors (batched once per iteration since step 5).

After step 5 (earlier session), JFR showed threads blocked about 8% of the time with random nearby rollouts and about 19% with naive rollouts, almost all of it at the back-propagation site, although back-propagation itself is short. The hypothesis carried into this step was that threads wait at back-propagation because another thread holds the lock in selection/expansion, and that most of that holding time is node construction. JFR records where a thread waited, not who held the lock, so the hypothesis had to be tested by timing the critical sections directly.

## Setup

- Machine: 8 logical CPUs (4 performance + 4 efficiency cores, Apple Silicon), Temurin 21.0.13.1, default heap. Benchmark commands were run under `caffeinate -is`, strictly one at a time.
- Positions: the fixed 18x18 connect-5 positions of `MCTSBenchmark` with 10, 30 and 60 pieces, X to move. 30 pieces is the case profiled in depth.
- Presets as in `InMemoryPlayerRegistry`: naive 10 games per rollout, random nearby 25, uniform random 700; search radius 1; think time 5000 ms; `pruneParent` and `pruneSiblings` off so that the whole tree can be inspected after the move (pruning runs after planning and does not affect the search).
- Harness: a scratch program (`Bench6`, not in the repository; derived from the step 5 harness) calls `MCTSPlayer.move()` on a fresh player, one JVM per variant, one 2 s warm-up move and then 2-3 measured 5 s moves per case. It counts simulated games and moves through a wrapper around the reward scheme (asked once per simulated game) and checks that the root's play count equals the number of games counted. It reports:
  - **simulated moves per second** (the main throughput figure; games per second depends on game length), iterations per second, games per second;
  - **busy cores**: CPU time of the worker threads divided by wall time;
  - **tree shape**: size, maximum and mean depth, nodes with no plays, share of plays at the best root children.
- **Lock hold and wait times** come from a scratch-only instrumented copy of `MCTSPlayer` and `MoveNode` (old and new), placed ahead of the real classes on the class path. It takes `System.nanoTime()` before entering each `synchronized` block, on entering it and before leaving it, and also times the parts of node construction and counts descent steps. Wait = entry time - request time; hold = leave time - entry time.
- **JFR** runs were separate from throughput runs: `settings=profile` plus `jdk.JavaMonitorEnter#threshold=0ms`. Throughput comparisons ran without JFR, without the instrumented classes and without JVM contention monitoring.

## Before: where the lock is held (old code)

Instrumented old code, 8 threads, one JVM, mean of 2 measured 5 s moves per row. "Descent and rest" is everything in the selection critical section except building the node: walking down the tree and scoring children by UCT.

| Strategy | Pieces | Lock held, % of wall: selection / propagation | Hold per iteration, µs: construction / descent and rest / propagation | Construction, share of all hold | Waiting, % of thread time: at selection / at propagation | Busy cores |
|---|---|---|---|---|---|---|
| Naive | 10 | 19.5 / 1.1 | 14.1 / 17.2 / 1.8 | 43% | 0.4 / 5.3 | 6.89 |
| Naive | 30 | 47.9 / 1.9 | 10.2 / 13.2 / 0.9 | 42% | 3.6 / 30.5 | 4.96 |
| Naive | 60 | 5.1 / 0.1 | 12.9 / 10.1 / 0.6 | 55% | 0.0 / 0.6 | 7.23 |
| Random nearby | 10 | 31.5 / 1.8 | 15.5 / 8.9 / 1.4 | 60% | 0.5 / 7.5 | 6.84 |
| Random nearby | 30 | 34.5 / 1.4 | 14.3 / 13.1 / 1.1 | 50% | 0.7 / 8.3 | 6.79 |
| Random nearby | 60 | 40.6 / 1.9 | 11.7 / 18.7 / 1.4 | 37% | 1.7 / 11.4 | 6.55 |
| Uniform random | 10 | 1.0 / 0.1 | 19.7 / 6.0 / 2.4 | 70% | 0.0 / 0.0 | 7.26 |
| Uniform random | 30 | 1.4 / 0.0 | 18.4 / 11.2 / 0.9 | 60% | 0.0 / 0.0 | 7.23 |
| Uniform random | 60 | 1.7 / 0.1 | 17.3 / 12.7 / 0.9 | 56% | 0.0 / 0.0 | 7.26 |

With 1 thread (no lock taken), the same sections take 11-15 µs per iteration, of which construction is 60-88%.

Inside node construction (8 threads, per node): filtering the allowed moves through `NearbyMovesFilter` 11-16 µs (81-94% of construction), `UUID.randomUUID()` 0.6-2.7 µs, `GameState.next` 0.4-0.5 µs. The filter checks the 3x3 neighbourhood of every empty cell on the board (about 290 cells at 30 pieces). Scoring one child during descent costs about 50-110 ns with 8 threads (30-50 ns with 1 thread), and naive at 30 pieces scores about 260 children per iteration.

What this says:

- **The waiting-behind-selectors part of the hypothesis holds (measured).** Back-propagation holds the lock for about 1 µs per iteration, yet threads spend 5-31% of their time waiting to enter it. The lock is busy with selection 20-48% of the wall time in the contended cases, so a thread arriving at back-propagation usually finds a selector inside.
- **The "most of the hold is node construction" part does not hold where contention is worst (measured).** Construction is 37-60% of all hold time with 8 threads; for naive at 30 pieces, the worst case, it is 42% in this run (42-52% across four instrumented JVMs), and descent is 54%. Construction is clearly the larger part only for random nearby at 10 pieces and for the uncontended cases.
- **Hold times double with 8 threads** compared with 1 thread, for both construction and descent. Likely causes are the efficiency cores and cache misses on a tree written by other cores (inferred, not measured). Hold time here is wall-clock time and includes any GC pause or preemption while the lock was held, so the utilisation figures are an upper bound.
- **Uniform random is not contended** (about 1.5% lock utilisation): its iterations run 700 games.

Moving construction out of the lock could therefore remove about half of the selection hold time, not most of it. The change was implemented on that basis and then judged on measured contention and throughput; see [Verdict on the change](#verdict-on-the-change).

## The change

Selection and expansion used to run in one critical section: descend the tree, remove a random unexpanded move from the leaf and construct its node, all while holding the `MCTSPlayer` lock. Now:

1. **Under the lock:** descend (`selectMctsMove`) and reserve a move (`MoveNode.reserveRandomMove()`): the move is removed from the node's unexpanded moves and returned together with the node and the node's game state, as a `MoveNode.Expansion`.
2. **Without the lock:** `Expansion.createNode()` builds the child: copies the parent's state and plays the move (`GameState.next`), generates the id, and filters the allowed moves into the child's unexpanded moves.
3. **Under the lock again:** `addChild(child)` adds the child to the parent's children. Then simulation and back-propagation proceed as before.

`selectMctsMove` now only descends; it stops at an end state, at a node that still has unexpanded moves, or at a node that has neither unexpanded moves nor children. The last case is new: it happens when other threads are building the nodes of all of a node's remaining moves. The iteration then simulates from that node. With the old loop shape, a thread would spin there forever holding the lock (a scratch variant with the old loop hung in the test position below; with the change, the position reaches this case 45-76 times per `move()`).

`expandRandom()`, `expandAll()` and `findMoveTo()` keep their behaviour; `expandRandom()` is now reserve + create + add in one call.

### Why this is safe

- **No move is expanded twice.** A move is removed from `unexpandedMoves` under the lock before anything else happens, so no other thread can reserve it.
- **No half-built node is visible.** The new node becomes reachable only when it is added to `children`, under the lock, after its constructor has finished. Every reader of `children` during planning (descent, UCT scoring, back-propagation) holds the same lock, so the lock's happens-before edge makes the finished node visible to them.
- **Reading the parent's state outside the lock is safe.** The state object is fetched under the lock (`getGameState()` can rebuild a soft-referenced state and write `stateRef`, so that call stays inside). Building the child only calls `getCopy()` on it, which reads fields and does not write. No one modifies a tree state during planning:
  - `Simulator.run` always starts from `startingState.getCopy()`; `setCopyBoard(false)` only skips the per-move copies of the simulation's own state.
  - `GameState.getAllowedMoves()` initialises its cached list lazily, which is a write. During planning it is only called on the new node's own state inside its constructor, before the node is published. The other callers on tree states (`pruneDescendantLevelsGreaterThan`, the fallback in `findMoveTo`, `NaivePlayer` in `selectNextMoveBasedOnExpectedReward`) run after planning on the calling thread.
  - `reconstructState()` copies the root state and updates the copy.
  - The child also reads `parent.root` and the root's move filter, which are written only before planning (construction, `makeRoot`).
- **A reserved move cannot be lost.** Nothing between reserve and add checks the think time or can return early. Only an exception could interrupt it, and an exception in a worker already fails `planMove` (`ExecutionException` is rethrown). Each worker finishes its iteration before its task ends, and `planMove` joins all the tasks (`Future.get()`, which also gives happens-before) before it reads the tree.
- **Nothing reads the tree while a move is in neither list.** `findMoveTo`, `expandAll`, the pruning methods, `makeRoot`, `getTreeSize` and `toDTO` run on the thread that calls `move()`, before the planning tasks are submitted or after all of them have been joined.
- **Single thread.** Without the lock the same calls run in the same order and draw the same random numbers (one `nextInt(size)` on the same list per expansion), and the new descent loop stops exactly where the old one expanded. A node with neither unexpanded moves nor children cannot occur with one thread.

### What was not changed

`Player`, `Simulator`, the rollout players, `GameState`, the JSON/DTO format, mandatory-move logic, UCT and selection maths, pruning, and the step 5 batched back-propagation.

A pre-existing race remains, unchanged: `simulateGame` calls `getGameState()` without the lock, and if the soft reference had been cleared, it would rebuild the state and write `stateRef` without synchronisation. With the default heap the references are never cleared (`reconstructCount` was 0 in every instrumented run).

## After: contention

### Lock hold and wait times (instrumented, 30 pieces, 8 threads)

Old and new instrumented classes alternated in one session (old, new, new, old, then B, old, new, B, new, old); 8 runs of 5 s per variant (4 for B).

| Strategy | Variant | Lock held, % of wall: selection / attach / propagation | Hold per iteration, µs: construction / descent and rest / attach / propagation | Waiting, % of thread time: selection / attach / propagation | Waiting per iteration, µs | Iterations/s | Busy cores |
|---|---|---|---|---|---|---|---|
| Naive | old | 41.2 / - / 1.6 | 12.6 / 13.7 / - / 1.0 | 3.0 / - / 20.0 | 117 | 15.6k | 5.74 |
| Naive | new | 22.5 / 0.1 / 1.6 | - / 13.5 / 0.08 / 1.0 | 1.6 / 6.6 / 9.4 | 84 | 16.7k | 6.00 |
| Naive | B (scratch only) | 21.5 / - / 1.9 | - / 14.1 / - / 1.2 | 2.0 / - / 10.8 | 68 | 15.2k | 6.33 |
| Random nearby | old | 33.6 / - / 1.5 | 15.5 / 13.8 / - / 1.3 | 0.7 / - / 8.0 | 61 | 11.5k | 6.80 |
| Random nearby | new | 14.0 / 0.1 / 1.3 | - / 12.4 / 0.07 / 1.1 | 0.4 / 2.0 / 2.4 | 34 | 11.3k | 6.95 |
| Random nearby | B (scratch only) | 15.4 / - / 1.5 | - / 13.5 / - / 1.3 | 0.6 / - / 3.4 | 28 | 11.4k | 6.92 |

At 10 and 60 pieces (one instrumented JVM per variant, 2 runs each), waiting per iteration went from 65 to 20 µs (naive 10), 21 to 2 µs (naive 60), 50 to 6 µs (random nearby 10) and 72 to 58 µs (random nearby 60). Uniform random waits stayed at 1-5 µs per iteration (its iterations take about 15 ms).

What this shows (measured):

- **The lock is held about half as long.** Construction leaves the critical section; descent stays and is now nearly all of the selection hold (12-14 µs per iteration at 30 pieces).
- **Waiting falls by 45% for random nearby (8.7% to 4.8% of thread time; 61 to 34 µs per iteration) but only by 23% for naive (23.0% to 17.6% of thread time; 117 to 84 µs per iteration, -28%).** The new third lock acquisition, which adds the finished node to the tree, holds the lock for under 0.1 µs but waits about 38 µs per expansion for naive (15 µs for random nearby): a thread that needs the lock for a moment still queues behind whoever is descending. That gives back about half of the naive gain.
- **Variant B** (scratch only, not proposed): add the node in the back-propagation critical section instead of in a third one. It waits least (68 and 28 µs per iteration) but hides each new node from other threads for the whole simulation, 0.6-0.8 ms instead of 33-53 µs, and no other thread then descends into a node that is being simulated. That is close to a "virtual loss" change of the search, and it also changes the step 5 back-propagation block, so it was not adopted.
- **The remaining contention is descent.** Where descent dominates the hold time (naive 30, random nearby 60) the change helps least.

### Blocked time by site (JFR, 30 pieces, 8 threads)

`jdk.JavaMonitorEnter` with threshold 0, measured move only (one 5 s move per JVM, 40 thread-seconds). Line numbers identify the site: in the new code line 246 is the selection block, 259 the attach block, 257 is `createNode()`, where threads now meet on the `SecureRandom` lock inside `UUID.randomUUID()`.

| Strategy | Step 5 session (earlier, after step 5) | Old (this session) | New |
|---|---|---|---|
| Naive | ~19% of thread time: propagation 9.7 s, selection 1.2 s | 21.8%: propagation 7.8 s (32.3k entries, mean 242 µs), selection 0.9 s | 20.6%: propagation 4.2 s (25.2k, 165 µs), attach 3.5 s (25.5k, 136 µs), selection 0.6 s, `SecureRandom` 0.03 s |
| Random nearby | ~8%: propagation 4.0 s, selection 0.37 s | 10.7%: propagation 3.9 s (18.9k, 204 µs), selection 0.4 s | 3.9%: propagation 0.75 s, attach 0.63 s, selection 0.12 s, `SecureRandom` 0.05 s |
| Uniform random | ~0 | 0.07% | 0.01% |

The naive JFR runs ran at 14.8k (old) and 16.4k (new) iterations per second, so per iteration the blocked time is 118 µs (old) and 100 µs (new). Before step 5, random nearby at 30 pieces was blocked about 36% of the time ([baseline document](mcts-baseline-analysis.md#findings-along-the-way)).

### CPU inside the critical sections (JFR execution samples)

Share of worker CPU samples (1200-1650 samples per run; JFR dropped many samples, as in the baseline, so shares carry roughly ±1 point of noise):

| | Naive old | Naive new | Random nearby old | Random nearby new | Step 5 session (naive / random nearby) |
|---|---|---|---|---|---|
| All of `selectMctsMoveThreadSafe` | 7.8% | 10.4% | 6.9% | 7.4% | 6.3% / 8.2% |
| of which `MoveNode.<init>` | 4.3% | 5.1% (outside the lock) | 4.0% | 4.3% (outside the lock) | 3.5% / 5.9% |
| of which `NearbyMovesFilter.isAllowed` | 2.4% | 3.3% | 2.5% | 2.7% | |
| of which `getAllowedMoves` (allowed-move list) | 0.7% | 1.1% | 1.0% | 0.7% | |
| of which `GameState.next`, `UUID.randomUUID` | <0.3% | <0.1% | <0.2% | <0.1% | |
| descent (`getBestExploratoryMoves`) | 3.4% | 5.2% | 2.9% | 3.2% | |
| `propagateSimulatedResults` | 0.1% | 0.4% | 0.1% | 0.1% | |
| simulation | 91.6% | 88.6% | 91.9% | 91.5% | |

Uniform random spends 0.1-0.3% of CPU in selection. The descent samples land in `Utils.max` (with `ArrayList.add`/`clear` as the leaf frame, and `ArrayList.grow` visible), i.e. in collecting the children with the best score. That the candidate lists grow suggests many tied scores, but this is inferred from frames, not measured.

## After: throughput

Plain classes, no JFR or contention monitoring. Three sessions, all alternating old and new JVMs:

| Strategy, 8 threads | Matrix pass (old, new, new, old; 4 runs each) | 30-piece gate (old, new, new, old twice; 12 runs each) | Sweep preset row (2 old runs vs 4 new) |
|---|---|---|---|
| Naive 10 | 0.93M -> 1.02M (+10%) | | |
| Naive 30 | 1.20M -> 1.20M (0%) | 1.05M -> 1.13M (+8%); +5.5% at equal moves per game | 1.08M -> 0.97M (-10%) |
| Naive 60 | 0.44M -> 0.45M (+2%) | | |
| Random nearby 10 | 14.38M -> 14.61M (+1.6%) | | |
| Random nearby 30 | 12.54M -> 12.65M (+0.9%) | 10.89M -> 11.50M (+5.6%; +4.0% without the first old run, 9.00M) | 11.67M -> 12.47M (+7%) |
| Random nearby 60 | 10.99M -> 10.94M (-0.5%) | | |
| Uniform random 10 / 30 / 60 | -0.7% / +0.2% / 0% | | |

Simulated moves per second. With 1 thread the change is within ±4% in every case (it takes no lock there; the differences are noise).

What it means:

- **Random nearby gains about 1%** in the matrix pass, the one alternation without visible drift; the other two sessions show +4-7% but the sweep figure depends on dropping its first, faster old pass (with it, about +3%). All point the same way, and each gain is within the run-to-run spread.
- **Naive is unresolved.** At 30 pieces naive throughput depends on which lines the search explores: runs where the simulated games are short (6.7 moves per game) reach 1.25-1.44M moves per second and runs with 9 moves per game 0.83-0.96M, for both old and new. The sign of the change differs between sessions.
- **Uniform random is unaffected,** as expected with an uncontended lock.
- **Busy cores** rise a little where contention fell (naive 30 instrumented: 5.74 to 6.00; random nearby 6.80 to 6.95), but in naive they also fall as iterations per second rise, so they are only comparable at similar iteration rates.

## Behaviour checks

- **New fast tests** (`FastTests`):
  - `MoveNodeTests`: reserving every move of a node yields each filtered move exactly once and leaves the move in neither list until added; each reserved-then-added child equals the child `findMoveTo`/`expandAll` builds (move, state, next player, end state, and the same unexpanded moves in the same order); nothing to reserve at an end state; `addChild` rejects a node built for another parent.
  - `MCTSPlayerConcurrencyTests`: plans one move with 8 threads (200 ms, at most 5000 iterations) and then checks every node: children and unexpanded moves together are exactly the filtered allowed moves, without duplicates; each child's parent, root and state are consistent; a node's plays are at least the sum over its children; the root's plays equal the number of games simulated. One position is a nearly full 4x4 board where nodes have fewer moves than there are threads, under a 30 s timeout. That position reaches the "every move is being built" case 45-76 times per move (measured with the instrumented copy), and a scratch variant with the old loop shape hung on it.
- **Existing tests:** `mvn -pl game test` 96 tests (91 before plus 5 new), `mvn -pl game test -Dgroups=SlowTests -Dtest=MCTSPlayerTests` 13 tests, `mvn -pl server -am test` 96 + 25 tests; all pass.
- **Tree invariants under load:** the benchmark harness checked the same invariants (through reflection on the unexpanded moves, without expanding anything) on every node of the new code's 18x18 trees after 8-thread planning, all three strategies at 10, 30 and 60 pieces (18 trees, up to 66k nodes), without a violation. The root's plays matched the counted games in every benchmark run.
- **JSON round trip:** a player serialised after a move (with `pruneDescendantLevelsGreaterThan=2`), deserialised, given the opponent's reply and asked to move again works with old and new classes.

## Search behaviour and end-of-turn waste

From the instrumented runs (5 s and 300 ms think time; counts per `move()`):

| | Old | New |
|---|---|---|
| Time a reserved move is in neither list (reserve to attach) | 0 (built under the lock) | 33-58 µs (naive, random nearby, 5 s), 20-25 µs at 300 ms, 22-94 µs uniform random |
| Descent steps into a child with zero plays, per 1000 iterations (30 pieces, 5 s) | naive 11-16, random nearby 15-20 | naive 7-12, random nearby 15-17 |
| Iterations that started from a node another thread was already simulating, per 1000 | naive 28-44, random nearby 16-21 | naive 41-47, random nearby 10-17 |
| Descents through a node whose children were partly still being built, per 1000 iterations | - | 1.5-2.4 |
| Selections that found every move of a node being built ("simulate from the node itself") | - | 0 on 18x18; 45-76 per move on the 4x4 test position |
| Iterations with no game simulated (time ran out after expansion; leaves a node with zero plays) | 0-1 | 0-2 |
| Iterations cut short by the think time | about 1 per thread | about 1 per thread |
| Games not played because an iteration was cut short, share of the move's games | naive/random nearby 0.003-0.03% at 5 s, 0.13-0.15% at 300 ms; uniform random 0.16-0.26% at 5 s, 3.8-3.9% at 300 ms | same within noise |
| Tree size, depth, share of plays at the best root move | | equal within run-to-run noise (e.g. random nearby 30: 52k vs 52k nodes, max depth 6.2 vs 6.4) |

- **Nothing simulated is discarded.** Every simulated game is back-propagated in both versions; the root's play count matched the counted games in every run. At the end of a turn each thread has at most one cut-short iteration, and in old and new alike up to 2 nodes per move end with zero plays. The "missing" games are games never started, not wasted work.
- **Visibility changes are small.** A node is invisible for tens of microseconds, against iterations that take 0.5-1 ms per thread (naive, random nearby) or about 15 ms (uniform random). When a parent's remaining moves are all being built, other threads still choose among its finished children, as before; only a parent with no finished children is simulated from itself, which happened only on the tiny test board.
- **What this cannot exclude:** a systematic effect on play strength too small for the matches below to detect.

## Alternative without a code change: more games per rollout

Each iteration takes the lock a fixed number of times, so doubling `gamesPerRollout` halves the lock acquisitions and the hold time per second. The expectation written down before the sweep was that waiting would fall by more than half per doubling.

30 pieces, 8 threads. Throughput: plain classes, old code in two passes (first and last of an old, new, new, old sequence), new code in the two middle passes, 2 runs of 5 s per JVM. The first old pass ran about 10% faster than all the others for every strategy, including uncontended uniform random, so it is treated as drift and the old figure below is from the last pass (2 runs). Waiting and tree shape: instrumented classes, one JVM each, 2 runs.

| Strategy | Games per rollout | Iterations/s | Moves/s, old / new | Waiting, % of thread time, old / new | Waiting per iteration, µs, old / new | Tree nodes after 5 s | Depth, max / mean | Plays at the best root child |
|---|---|---|---|---|---|---|---|---|
| Naive | 10 (preset) | 10-17k | 1.08M / 0.97M | 14.7 / 19.0 | 112 / 92 | 73k | 7.8 / 4.6 | 84% |
| Naive | 20 | 7.8k | 1.04M / 1.05M | 8.6 / 1.9 | 99 / 26 | 33k | 5.2 / 3.5 | 67% |
| Naive | 40 | 4.5k | 0.98M / 0.92M | 1.5 / 0.2 | 43 / 7 | 17k | 5.5 / 3.1 | 63% |
| Naive | 100 | 0.96k | 0.79M / 0.85M | 0.2 / 0.0 | 17 / 2 | 4.8k | 3.0 / 2.2 | 2% |
| Random nearby | 25 (preset) | 11.8k | 11.7M / 12.5M | 8.7 / 4.4 | 63 / 32 | 53k | 6.2 / 3.9 | 56% |
| Random nearby | 50 | 5.9k | 12.6M / 13.1M | 3.2 / 1.5 | 46 / 22 | 29k | 7.0 / 3.8 | 57% |
| Random nearby | 100 | 2.9k | 12.7M / 13.2M | 0.8 / 0.2 | 25 / 7 | 14k | 6.0 / 3.5 | 64% |
| Random nearby | 250 | 1.2k | 12.9M / 12.8M | 0.2 / 0.0 | 15 / 4 | 5.9k | 5.5 / 3.1 | 60% |
| Uniform random | 700 (preset) | 456 | 29.7M / 29.4M | 0 / 0 | 5 / 2 | 2.3k | 4.0 / 2.7 | 45% |
| Uniform random | 1400 | 214 | 28.3M / 29.9M | 0 / 0 | 9 / 2 | 1.1k | 3.0 / 2.1 | 17% |
| Uniform random | 2800 | 105 | 29.0M / 30.2M | 0 / 0 | 9 / 5 | 530 | 3.0 / 1.9 | 15% |
| Uniform random | 7000 | 43 | 29.4M / 29.8M | 0 / 0 | 54 / 3 | 220 | 2.2 / 1.7 | 21% |

The naive preset row mixes the two modes naive shows at this position (see [Caveats](#caveats)): the instrumented old run happened to run at 10.5k iterations per second and the new one at 16.4k, so its waiting percentages are not comparable; the per-iteration figures are.

Waiting by site, old code, % of thread time (selection / propagation): naive 1.8 / 12.9 at 10 games per rollout, 1.3 / 7.3 at 20, 0.2 / 1.3 at 40; random nearby 0.8 / 7.9 at 25, 0.2 / 3.0 at 50, 0.0 / 0.8 at 100. New code (selection / attach / propagation): naive 1.7 / 6.9 / 10.4 at 10 and 0.2 / 0.7 / 1.0 at 20; random nearby 0.3 / 1.9 / 2.2 at 25 and 0.1 / 0.6 / 0.8 at 50. Busy cores, old code (plain classes): naive 5.4, 6.6, 6.9, 7.1 and random nearby 6.8, 7.0, 7.0, 7.1 from the preset to 10x; uniform random 7.1-7.3 throughout.

What it shows (measured):

- **The expectation held for random nearby but not for naive's first doubling.** Doubling cut random nearby's waiting by 63% (8.7% to 3.2% of thread time); naive's fell by 41% (14.7% to 8.6%), then to 1.5% at 4x.
- **Doubling `gamesPerRollout` removes more contention than the code change does.** The change alone takes random nearby from 8.7% to 4.4%, against 3.2% for doubling; at 4x about 1% is left.
- **Throughput.** Random nearby simulated 5-9% more moves per second at 2x-4x than at the preset in the table above, old and new (2 runs per cell, with one old pass dropped as drift, against a run-to-run spread of up to 20%, so this is thin). Naive is mixed: at 2x the five comparisons (three plain, two instrumented) range from -18% to +12%, i.e. no measurable effect either way.
- **The tree gets smaller and shallower.** At 2x it has about half the nodes; mean depth drops a little (random nearby 3.9 to 3.8, naive 4.6 to 3.5). At 10x naive spreads its 960 iterations per second so thinly over 65 root moves that no root move gets more than 2% of the plays after 5 s, i.e. the search barely starts to concentrate.
- **The code change is complementary but mostly unnecessary at 2x.** With both, waiting is 1.9% (naive) and 1.5% (random nearby), against 8.6% and 3.2% with 2x alone; at 4x there is almost nothing left for the change to remove.

## Play strength

Head-to-head matches on an empty 18x18 connect-5 board, 8 planning threads per player, players alternating as X, production pruning defaults. The two players think in turn, never at the same time. Score is wins of the second-named side; there were no draws. The 95% interval is the normal approximation for 100 games (about ±10 points).

| Match | Settings | Games | Score of second side | 95% interval | X won |
|---|---|---|---|---|---|
| Random nearby: old vs new | equal budget, 1500 iterations per move (`maxRolloutsNum`), 25 games per rollout | 100 | new 54% | 44-64% | 60% |
| Naive: old vs new | equal budget, 1000 iterations per move, 10 games per rollout | 100 | new 45.5% (45 wins, 1 draw) | 36-55% | 53% |
| Random nearby: 25 vs 100 games per rollout (old code) | 300 ms think time | 100 | 100 games/rollout 49% | 39-59% | 73% |
| Naive: 10 vs 40 games per rollout (old code) | 300 ms think time | 100 | 40 games/rollout 52% | 42-62% | 52% |

- **The naive old-vs-new match** stood at 16-6 for old after 22 games; the lead did not persist (final 54-45 with one draw, inside the interval).
- **Equal iteration budgets** isolate the effect of interleaving (what other threads see while a node is built) from throughput. The iteration counter may overshoot by up to 7 iterations (one per extra thread) on both sides.
- **Equal think time** is the fair test for games per rollout, since the trade is more, shallower-sampled nodes against fewer, better-sampled ones.
- **What these can exclude:** a large difference, roughly a side scoring below 40% or above 60%. They cannot detect a difference of a few points. The games-per-rollout matches ran at 300 ms think time, not the production 5000 ms, to be affordable; how the trade-off moves with think time is not measured.

## Verdict on the change

Measured: the change halves the time the lock is held and cuts waiting by 23% (naive, 30 pieces, share of thread time) to 45% (random nearby, 30 pieces), and more at 10 and 60 pieces. Throughput gains are small: about +1% for random nearby in the drift-free matrix pass (+4-7% in other sessions), unresolved for naive, none for uniform random, which was never contended. No play-strength difference was detected at equal iteration budgets, and the trees have the same shape.

It falls short of the expectation it was implemented under, for two reasons: node construction is only 37-60% of the lock hold time with 8 threads (descent is the rest), and the extra lock acquisition to add the node gives back part of the gain for naive.

## Recommendation

**Preset change only, for random nearby: 25 to 50 games per rollout. Leave naive at 10 and uniform random at 700. The code change is optional.** A 2x setting was not played in a match, and nothing was played at the production think time of 5 s.

Why:

- **Random nearby at 2x** waits 63% less (8.7% to 3.2% of thread time, against 4.4% with the code change), simulated 5-9% more moves per second in the sweep (thin: 2 runs per cell), and keeps half the tree. 4x played even with the preset (49% for 4x over 100 games at 300 ms), and 2x lies between the two; that 2x is at least as strong is inferred, not measured.
- **Naive at 2x** waits less (14.7% to 8.6% in one run) but shows no throughput benefit: the five comparisons range from -18% to +12%. Naive throughput at this position is dominated by which lines the search explores, not by the lock. With no measured benefit and a halved tree, leave it at 10; 4x played even with 10 (52% over 100 games at 300 ms), so raising it is not shown to hurt either.
- **Uniform random** is not contended at 700 games per rollout; raising it only shrinks its tree.
- **The code change** is safe and tested, and is the remedy that helps if the presets stay as they are: about +1% (matrix pass) to +7% for random nearby, nothing measurable for naive. On top of 2x it lowers waiting further (random nearby 3.2% to 1.5%), worth at most a few percent on this 8-core machine; it would matter more with more cores. Take it only if that is worth the extra API (`MoveNode.reserveRandomMove`, `MoveNode.Expansion`, public `addChild(MoveNode)`) and the third lock acquisition per iteration.
- **No code is needed for the preset:** `MCTS_RANDOM_NEARBY_GAMES_PER_ROLLOUT=50` in the server's environment, or the default in `InMemoryPlayerRegistry`.

### Further options (not implemented)

- **Cheaper move filter.** `NearbyMovesFilter` checks all ~290 empty cells for every new node (81-94% of construction time). A child's filtered moves could be derived from its parent's: the parent's list minus the played cell, plus the played cell's empty neighbours. That would cut construction CPU by an order of magnitude, inside or outside the lock (inferred from the cost split, not measured). It touches the move filter and the order of unexpanded moves, so it needs its own equivalence check.
- **Cheaper descent.** Descent is now nearly all of the remaining hold time. `getBestExploratoryMoves` scores every child with `Math.log` of the parent's plays (the same value for every child), boxed `EnumMap` lookups and a candidate list in `Utils.max`. Computing the log once per parent and avoiding boxing could perhaps halve it (inferred). This changes no maths, but is outside this step's constraints.
- **Variant B** (add the node during back-propagation): measured above, waits least, but hides in-flight nodes for the whole simulation; equivalent in effect to a crude virtual loss.
- **Virtual loss, per-node locks or atomics, lock striping:** not tried, as instructed. With waiting at 1.5-5% of thread time after either remedy, the remaining upside of finer-grained locking on this 8-core machine is a few percent at most (inferred from the waiting share). It would matter more on machines with many more cores.

## Caveats

- **Run-to-run spread.** Back-to-back JVMs differ by up to about 20%; in one session the first pass ran about 10% faster than the rest for every strategy, including uncontended uniform random, which looks like machine drift (thermal state or background load; not tracked). Every comparison alternated old and new JVMs, but effects under about 5% are not resolved.
- **Naive at 30 pieces is bimodal.** Its throughput follows the lines the search happens to explore (6.7 vs 9 simulated moves per game, 1.4M vs 0.85M moves per second), in both versions. Naive waiting percentages are only comparable at similar iteration rates; the per-iteration figures are more robust.
- **Instrumentation.** The instrumented classes call `System.nanoTime()` about six times per iteration and update a few `LongAdder`s, some inside the critical sections (tens of nanoseconds against 12-30 µs holds). Their throughput was within the spread of the plain classes. Hold time is wall-clock time and includes GC pauses and preemption while holding the lock, so lock utilisation is an upper bound. The scratch copies differ from the repository code only by the timing lines.
- **JFR** dropped execution samples (about 1200-1650 per 40 thread-seconds instead of 4000), so CPU shares carry about ±1 point of noise. `JavaMonitorEnter` counts only entries that blocked; mean wait per entry is from JFR, waits per iteration from the instrumentation.
- **Soft references.** With the default heap, node states were never cleared (`reconstructState` never ran), so the case where a state is rebuilt was not exercised under load.
- **Positions** are the quiet benchmark positions; real games may be sharper.
- **Measured vs inferred.** Hold, wait, throughput, tree and counter figures are measured. The causes offered for doubled hold times with 8 threads (efficiency cores, cache misses) and for the descent cost (tied scores in `Utils.max`) are inferred.

## Reproducing

The harness, the instrumented copies and the analysis scripts were kept in a temporary session directory and are not part of the repository. `MCTSBenchmark` in the repository runs the same positions and presets but reports simulated games per second only. Moves per second, iterations per second, busy cores, tree shape and the games-per-rollout sweep came from the session harness, which does what `MCTSBenchmark`'s matrix mode does plus:

- wraps the reward scheme to count games and moves (`getReward(X, endState)` is called once per simulated game; moves = pieces at the end minus pieces at the start);
- reads the iteration count from `MCTSPlayer.planningRollouts` and worker CPU time from `ThreadMXBean.getThreadCpuTime` for the `pool-*` threads created by the move;
- walks the tree after the move for size, depth and play shares, and optionally checks the tree invariants listed under [Behaviour checks](#behaviour-checks);
- sets `gamesPerRollout` from a system property.

The repository benchmark gives the games-per-second part:

```
mvn -q -pl game test-compile
mvn -q -pl game dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=/tmp/cp.txt
CP=game/target/classes:game/target/test-classes:$(cat /tmp/cp.txt)
M=org.atorma.tictactoe.game.player.mcts.MCTSBenchmark

# throughput, one JVM per case; repeat with the old and new classes alternately (old, new, new, old)
for s in NAIVE RANDOM_NEARBY UNIFORM_RANDOM; do for p in 10 30 60; do for t in 1 all; do
  caffeinate -is java -Dbenchmark.mode=matrix -Dbenchmark.strategies=$s -Dbenchmark.positions=$p \
       -Dbenchmark.threads=$t -Dbenchmark.runs=3 -cp $CP $M | grep '^RESULT'
done; done; done

# games-per-rollout sweep: the matrix mode uses the presets, so set MCTSParameters.gamesPerRollout
# in a copy of the benchmark (the session harness took -Dgpr=<n>)

# JFR, 30 pieces, 8 threads
java -XX:StartFlightRecording=filename=naive-30.jfr,settings=profile,jdk.JavaMonitorEnter#threshold=0ms \
     -Dbenchmark.mode=matrix -Dbenchmark.strategies=NAIVE -Dbenchmark.positions=30 \
     -Dbenchmark.threads=all -Dbenchmark.runs=1 -cp $CP $M
jfr view --width 200 contention-by-site naive-30.jfr
jfr view --width 200 hot-methods naive-30.jfr
jfr print --json --stack-depth 96 --events jdk.JavaMonitorEnter naive-30.jfr > monitor.json
jfr print --json --stack-depth 96 --events jdk.ExecutionSample naive-30.jfr > samples.json
```

`jfr view` covers the whole recording, including the warm-up move. The per-site blocked times above come from the JSON output, keeping only the measured move's worker threads (`pool-N-thread-*` with the highest N; the warm-up move has its own pool) and grouping `jdk.JavaMonitorEnter` events by the first `MCTSPlayer` frame and line. The CPU shares count those threads' execution samples whose stack contains the named method.

Lock hold and wait times need an instrumented copy of `MCTSPlayer` and `MoveNode`: record `System.nanoTime()` before each `synchronized (this)`, as the first statement inside it and as the last, accumulate (entry - request) as wait and (last - entry) as hold per site, and time `expandRandom()` (old) or `createNode()` (new) and the three parts of the `MoveNode` constructor. Put the instrumented classes ahead of `game/target/classes` on the class path.

Head-to-head matches load the `org.atorma.tictactoe.game.player.mcts` package of each side through its own child-first class loader (old and new class directories), with everything else shared; each match alternates which side plays X. Settings are given in [Play strength](#play-strength).

Tests:

```
mvn -pl game test
mvn -pl game test -Dgroups=SlowTests -Dtest=MCTSPlayerTests
mvn -pl server -am test
```

Never run `-Dgroups=SlowTests` without a `-Dtest=` filter: `AiPlayTests` takes hours.
