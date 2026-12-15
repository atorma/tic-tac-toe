package org.atorma.tictactoe.game.player.mcts;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.atorma.tictactoe.game.application.ComputationInput;
import org.atorma.tictactoe.game.application.ComputationOutput;
import org.atorma.tictactoe.game.Simulator;
import org.atorma.tictactoe.game.player.Player;
import org.atorma.tictactoe.game.player.naive.MandatoryMovePlayer;
import org.atorma.tictactoe.game.player.naive.NaivePlayer;
import org.atorma.tictactoe.game.player.random.RandomNearbyPlayer;
import org.atorma.tictactoe.game.player.random.RandomPlayer;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Throughput benchmark for {@link MCTSPlayer}: simulated games per second for the production
 * presets on fixed 18x18 connect-5 mid-game positions, single-threaded and with all cores,
 * plus the JSON round trip used by the cloud profile.
 * <p>
 * Not run by the default build (FastTests only). Run either with
 * {@code java -cp <test classpath> org.atorma.tictactoe.game.player.mcts.MCTSBenchmark}
 * or as a JUnit test. Configuration through system properties:
 * <ul>
 *     <li>{@code benchmark.mode}: {@code all} (default), {@code matrix}, {@code rollouts}, {@code json}</li>
 *     <li>{@code benchmark.rollouts.millis}: measuring time per case in rollouts mode, default 5000</li>
 *     <li>{@code benchmark.rollouts.threads}: independent rollout threads in rollouts mode, default {@code 1}</li>
 *     <li>{@code benchmark.strategies}: default {@code NAIVE,RANDOM_NEARBY,UNIFORM_RANDOM}</li>
 *     <li>{@code benchmark.positions}: default {@code 10,30,60} (pieces on board)</li>
 *     <li>{@code benchmark.threads}: default {@code 1,all}</li>
 *     <li>{@code benchmark.thinkMillis}: default 5000 (matrix)</li>
 *     <li>{@code benchmark.forcedMovesInTree}: default true (matrix, json)</li>
 *     <li>{@code benchmark.useProvenResults}: default true (matrix, json); planning then ends before the think
 *     time when the outcome is proven, so compare wall times too</li>
 *     <li>{@code benchmark.runs}: measured runs per case, default 3 (one extra warm-up run is discarded)</li>
 *     <li>{@code benchmark.json.strategies}, {@code benchmark.json.position} (30),
 *     {@code benchmark.json.thinkMillis} (5000), {@code benchmark.json.iterations} (20)</li>
 * </ul>
 * {@code main generate} prints freshly generated positions (used once to produce the hard-coded ones).
 * <p>
 * Simulated games are counted from the MCTS tree: every simulated game is propagated up to the
 * tree root, so with a fresh player the root's play count is the number of games simulated during
 * the turn. Because the default pruning detaches the chosen move from the root, the matrix runs
 * with {@code pruneParent = false} and {@code pruneSiblings = false}. Pruning happens after
 * planning, so it does not affect the measured search.
 */
@Tag("SlowTests")
public class MCTSBenchmark {

    private static final int BOARD_SIZE = 18;
    private static final int CONNECT = 5;

    /** Production presets from InMemoryPlayerRegistry. */
    private static final Map<MCTSParameters.SimulationStrategy, Integer> GAMES_PER_ROLLOUT = new EnumMap<>(Map.of(
            MCTSParameters.SimulationStrategy.NAIVE, 10,
            MCTSParameters.SimulationStrategy.RANDOM_NEARBY, 25,
            MCTSParameters.SimulationStrategy.UNIFORM_RANDOM, 700
    ));

    /**
     * Fixed positions, X to move, with the last O move. Generated with {@link #generate(int, long)}
     * and hard-coded so that they stay identical while the production code changes.
     */
    private static final Map<Integer, Position> POSITIONS = new LinkedHashMap<>();
    static {
        // generated with seed 10
        POSITIONS.put(10, new Position(10, new String[]{
                "..................",
                "..................",
                "..................",
                "..................",
                "..................",
                "..................",
                "..........XX......",
                "...........XO.....",
                "..........OO......",
                ".........X.O......",
                "...........O......",
                "............X.....",
                "..................",
                "..................",
                "..................",
                "..................",
                "..................",
                "..................",
        }, new Cell(7, 12)));
        // generated with seed 30
        POSITIONS.put(30, new Position(30, new String[]{
                "..................",
                "..................",
                "..................",
                "..................",
                "..................",
                "........O.........",
                ".......O..........",
                "...O...OX.........",
                "....X.XXOX........",
                "....X.O.OXX.......",
                ".....O.O..X.......",
                "......OXX..O......",
                ".......O..........",
                ".....O.X..........",
                "......XO..........",
                "........OX........",
                ".........X........",
                "..................",
        }, new Cell(11, 11)));
        // generated with seed 60
        POSITIONS.put(60, new Position(60, new String[]{
                "..................",
                "..................",
                "........O.........",
                "..X.O.O.OXO.......",
                "...XO..XXO........",
                "...OOXXOO.X.......",
                ".OX.X..XXO........",
                ".O...OXOXXX.......",
                ".X..OOOX.OO.......",
                ".O..X.OXOXOX......",
                "..X..X.X.XOXO.....",
                "..X.....XO.O......",
                ".......OX.........",
                "..................",
                "..................",
                "..................",
                "..................",
                "..................",
        }, new Cell(6, 1)));
    }

    private static final Field PLANNING_ROLLOUTS;
    private static final Field WORKER_POOL;
    static {
        try {
            PLANNING_ROLLOUTS = MCTSPlayer.class.getDeclaredField("planningRollouts");
            PLANNING_ROLLOUTS.setAccessible(true);
            WORKER_POOL = MCTSPlayer.class.getDeclaredField("workerPool");
            WORKER_POOL.setAccessible(true);
        } catch (NoSuchFieldException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    record Position(int pieces, String[] rows, Cell lastMove) {
        GameState state() {
            Piece[][] board = new Piece[BOARD_SIZE][BOARD_SIZE];
            for (int r = 0; r < BOARD_SIZE; r++) {
                for (int c = 0; c < BOARD_SIZE; c++) {
                    char ch = rows[r].charAt(c);
                    board[r][c] = ch == 'X' ? Piece.X : ch == 'O' ? Piece.O : null;
                }
            }
            return GameState.builder()
                    .setConnectHowMany(CONNECT)
                    .setBoard(board)
                    .setNextPlayer(Piece.X)
                    .build();
        }
    }

    record RunResult(long games, int iterations, int treeSize, double wallMillis) {
        double gamesPerSec() {
            return games / (wallMillis / 1000.0);
        }

        double iterationsPerSec() {
            return iterations / (wallMillis / 1000.0);
        }
    }

    @Test
    public void benchmark() throws Exception {
        run();
    }

    public static void main(String[] args) throws Exception {
        try {
            if (args.length > 0 && args[0].equals("generate")) {
                for (int pieces : new int[]{10, 30, 60}) {
                    printPosition(generate(pieces, pieces));
                }
            } else {
                run();
            }
        } finally {
            System.out.flush();
            System.exit(0); // MCTSPlayer worker pools are non-daemon
        }
    }

    private static void run() throws Exception {
        Locale.setDefault(Locale.ROOT); // decimal points in the printed tables
        int cores = Runtime.getRuntime().availableProcessors();
        System.out.printf("BENCH env: availableProcessors=%d, maxHeap=%d MB, java=%s, slf4j=%s, MCTSPlayer INFO enabled=%s%n",
                cores, Runtime.getRuntime().maxMemory() / (1024 * 1024), System.getProperty("java.version"),
                LoggerFactory.getILoggerFactory().getClass().getName(),
                LoggerFactory.getLogger(MCTSPlayer.class).isInfoEnabled());

        for (Position p : POSITIONS.values()) {
            validate(p);
        }

        String mode = System.getProperty("benchmark.mode", "all");
        if (mode.equals("all") || mode.equals("matrix")) {
            runMatrix(cores);
        }
        if (mode.equals("all") || mode.equals("rollouts")) {
            runRollouts();
        }
        if (mode.equals("all") || mode.equals("json")) {
            runJson();
        }
    }

    // ------------------------------------------------------------------ bare rollouts

    /**
     * Plays rollout games directly from each position with the same players MCTSPlayer uses
     * (single thread, no tree), to separate per-move cost from game length.
     */
    private static void runRollouts() {
        var strategies = parseStrategies(System.getProperty("benchmark.strategies", "NAIVE,RANDOM_NEARBY,UNIFORM_RANDOM"));
        var positions = Arrays.stream(System.getProperty("benchmark.positions", "10,30,60").split(","))
                .map(String::trim).map(Integer::parseInt).toList();
        long millis = Long.getLong("benchmark.rollouts.millis", 5000);
        int cores = Runtime.getRuntime().availableProcessors();
        var threadCounts = Arrays.stream(System.getProperty("benchmark.rollouts.threads", "1").split(","))
                .map(String::trim).map(t -> t.equals("all") ? cores : Integer.parseInt(t)).toList();

        List<String> table = new ArrayList<>();
        table.add(String.format("%-14s %6s %7s %10s %10s %12s", "strategy", "pieces", "threads", "games/s", "moves/game", "moves/s"));
        for (var strategy : strategies) {
            for (int pieces : positions) {
                Position position = POSITIONS.get(pieces);
                for (int threads : threadCounts) {
                    playRolloutsInParallel(strategy, position, millis / 2, threads); // warm-up, discarded
                    long[] r = playRolloutsInParallel(strategy, position, millis, threads);
                    double secs = millis / 1000.0;
                    String row = String.format("%-14s %6d %7d %10.0f %10.1f %12.0f",
                            strategy, pieces, threads, r[0] / secs, (double) r[1] / r[0], r[1] / secs);
                    table.add(row);
                    System.out.println("ROLLOUT " + row);
                }
            }
        }
        System.out.println();
        System.out.printf("BENCH rollouts: no MCTS tree or lock, %d ms per case after a discarded %d ms warm-up, " +
                "players recreated every gamesPerRollout games as in MCTSPlayer%n", millis, millis / 2);
        table.forEach(line -> System.out.println("ROLLOUTS " + line));
    }

    /** Runs {@link #playRollouts} on independent threads; returns summed {games, moves}. */
    private static long[] playRolloutsInParallel(MCTSParameters.SimulationStrategy strategy, Position position,
                                                 long millis, int threads) {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            var futures = new ArrayList<java.util.concurrent.Future<long[]>>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> playRollouts(strategy, position, millis)));
            }
            long games = 0, moves = 0;
            for (var f : futures) {
                long[] r = f.get();
                games += r[0];
                moves += r[1];
            }
            return new long[]{games, moves};
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            pool.shutdownNow();
        }
    }

    /** @return {games, moves, nanos} */
    private static long[] playRollouts(MCTSParameters.SimulationStrategy strategy, Position position, long millis) {
        GameState start = position.state();
        int perBatch = GAMES_PER_ROLLOUT.get(strategy);
        long games = 0, moves = 0;
        long t0 = System.nanoTime();
        long deadline = t0 + millis * 1_000_000L;
        while (System.nanoTime() < deadline) {
            Player p1 = rolloutPlayer(strategy), p2 = rolloutPlayer(strategy);
            p1.setPiece(Piece.X);
            p2.setPiece(Piece.O);
            for (int i = 0; i < perBatch; i++) {
                Simulator simulator = new Simulator(start, p1, p2);
                simulator.setCopyBoard(false);
                GameState end = simulator.run();
                moves += end.getNumPieces() - start.getNumPieces();
                games++;
            }
        }
        return new long[]{games, moves, System.nanoTime() - t0};
    }

    private static Player rolloutPlayer(MCTSParameters.SimulationStrategy strategy) {
        return switch (strategy) {
            case NAIVE -> new NaivePlayer();
            case RANDOM_NEARBY -> new RandomNearbyPlayer(1);
            case UNIFORM_RANDOM -> new RandomPlayer();
        };
    }

    // ------------------------------------------------------------------ matrix

    private static void runMatrix(int cores) {
        var strategies = parseStrategies(System.getProperty("benchmark.strategies", "NAIVE,RANDOM_NEARBY,UNIFORM_RANDOM"));
        var positions = Arrays.stream(System.getProperty("benchmark.positions", "10,30,60").split(","))
                .map(String::trim).map(Integer::parseInt).toList();
        var threadCounts = Arrays.stream(System.getProperty("benchmark.threads", "1,all").split(","))
                .map(String::trim).map(t -> t.equals("all") ? cores : Integer.parseInt(t)).toList();
        long thinkMillis = Long.getLong("benchmark.thinkMillis", 5000);
        int runs = Integer.getInteger("benchmark.runs", 3);

        List<String> table = new ArrayList<>();
        table.add(String.format("%-14s %6s %7s %10s %21s %10s %9s %9s %9s",
                "strategy", "pieces", "threads", "games/s", "(min - max)", "iter/s", "tree", "wall ms", "think ms"));

        for (var strategy : strategies) {
            for (int pieces : positions) {
                Position position = POSITIONS.get(pieces);
                if (position == null) throw new IllegalArgumentException("No position with " + pieces + " pieces");
                for (int threads : threadCounts) {
                    RunResult warmup = runOnce(strategy, position, threads, thinkMillis);
                    System.out.printf("BENCH warmup %s pieces=%d threads=%d games=%d wall=%.0f ms (discarded)%n",
                            strategy, pieces, threads, warmup.games(), warmup.wallMillis());

                    List<RunResult> results = new ArrayList<>();
                    for (int i = 0; i < runs; i++) {
                        RunResult r = runOnce(strategy, position, threads, thinkMillis);
                        results.add(r);
                        System.out.printf("BENCH run %s pieces=%d threads=%d #%d games=%d iterations=%d tree=%d wall=%.0f ms games/s=%.0f%n",
                                strategy, pieces, threads, i + 1, r.games(), r.iterations(), r.treeSize(), r.wallMillis(), r.gamesPerSec());
                    }

                    var gps = results.stream().mapToDouble(RunResult::gamesPerSec).summaryStatistics();
                    double ips = results.stream().mapToDouble(RunResult::iterationsPerSec).average().orElse(0);
                    double tree = results.stream().mapToDouble(RunResult::treeSize).average().orElse(0);
                    double wall = results.stream().mapToDouble(RunResult::wallMillis).average().orElse(0);
                    String row = String.format("%-14s %6d %7d %10.0f %21s %10.0f %9.0f %9.0f %9d",
                            strategy, pieces, threads, gps.getAverage(),
                            String.format("(%.0f - %.0f)", gps.getMin(), gps.getMax()),
                            ips, tree, wall, thinkMillis);
                    table.add(row);
                    System.out.println("RESULT " + row);
                }
            }
        }

        System.out.println();
        System.out.printf("BENCH results: %d measured runs per case after 1 discarded warm-up, think time %d ms, " +
                "games/s and iter/s over move() wall time%n", runs, thinkMillis);
        table.forEach(line -> System.out.println("TABLE " + line));
    }

    private static RunResult runOnce(MCTSParameters.SimulationStrategy strategy, Position position, int threads, long thinkMillis) {
        MCTSParameters params = preset(strategy);
        params.numPlanningThreads = threads;
        params.maxThinkTimeMillis = thinkMillis;
        // Keep the whole tree so the root's play count and the tree size can be read after the move
        params.pruneParent = false;
        params.pruneSiblings = false;

        MCTSPlayer player = new MCTSPlayer(params);
        player.setPiece(Piece.X);
        GameState state = position.state();
        try {
            long start = System.nanoTime();
            player.move(state, position.lastMove());
            double wallMillis = (System.nanoTime() - start) / 1e6;

            MoveNode chosen = player.getLastMove();
            MoveNode root = chosen.getRoot();
            if (chosen.getParent() != root || root.getParent() != null) {
                throw new IllegalStateException("Unexpected tree shape after move");
            }
            int iterations = ((AtomicInteger) PLANNING_ROLLOUTS.get(player)).get();
            return new RunResult(root.getNumPlays(), iterations, MoveNode.getTreeSize(root), wallMillis);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        } finally {
            shutdown(player);
        }
    }

    // ------------------------------------------------------------------ JSON round trip

    private static void runJson() throws Exception {
        var strategies = parseStrategies(System.getProperty("benchmark.json.strategies", "NAIVE,RANDOM_NEARBY,UNIFORM_RANDOM"));
        int pieces = Integer.getInteger("benchmark.json.position", 30);
        long thinkMillis = Long.getLong("benchmark.json.thinkMillis", 5000);
        int iterations = Integer.getInteger("benchmark.json.iterations", 20);
        int warmups = 5;
        Position position = POSITIONS.get(pieces);
        ObjectMapper objectMapper = new ObjectMapper();

        List<String> table = new ArrayList<>();
        table.add(String.format("%-14s %-22s %7s %10s %12s %12s %12s %12s",
                "strategy", "payload", "nodes", "bytes", "ser med ms", "ser min ms", "deser med ms", "deser min ms"));

        for (var strategy : strategies) {
            MCTSParameters params = preset(strategy);
            params.maxThinkTimeMillis = thinkMillis;
            params.pruneDescendantLevelsGreaterThan = 2; // MCTS_MAX_DESCENDANT_LEVEL in k8s/deployment.yaml
            // pruneSiblings, pruneParent and numPlanningThreads at production defaults

            MCTSPlayer player = new MCTSPlayer(params);
            player.setPiece(Piece.X);
            GameState state = position.state();
            Cell myMove = player.move(state, position.lastMove());
            shutdown(player);

            MoveNode tree = player.getLastMove();
            int nodes = MoveNode.getTreeSize(tree);

            // Function -> server: the player with its pruned tree and the chosen move
            var output = new ComputationOutput(player, myMove);
            // Server -> function on the next turn: the same player plus the opponent's reply
            GameState afterMyMove = state.next(myMove);
            Cell reply = tree.getChildren().stream()
                    .max(Comparator.comparingInt(MoveNode::getNumPlays))
                    .map(MoveNode::getMove)
                    .orElse(afterMyMove.getAllowedMoves().getFirst());
            var input = new ComputationInput(player, afterMyMove.next(reply), reply);

            table.add(timeRoundTrip(objectMapper, strategy, "ComputationOutput", output, ComputationOutput.class,
                    nodes, warmups, iterations));
            table.add(timeRoundTrip(objectMapper, strategy, "ComputationInput", input, ComputationInput.class,
                    nodes, warmups, iterations));
            table.add(timeRoundTrip(objectMapper, strategy, "MoveNode tree only", tree, MoveNode.class,
                    nodes, warmups, iterations));
        }

        System.out.println();
        System.out.printf("BENCH json: %d-piece position, one turn with think time %d ms, all cores, " +
                "pruneDescendantLevelsGreaterThan=2, %d timed iterations after %d warm-ups. " +
                "Production does one input and one output round trip per turn.%n", pieces, thinkMillis, iterations, warmups);
        table.forEach(line -> System.out.println("JSON " + line));
    }

    private static String timeRoundTrip(ObjectMapper objectMapper, MCTSParameters.SimulationStrategy strategy,
                                        String label, Object value, Class<?> type,
                                        int nodes, int warmups, int iterations) throws Exception {
        double[] ser = new double[iterations];
        double[] deser = new double[iterations];
        int bytes = 0;
        for (int i = -warmups; i < iterations; i++) {
            long t0 = System.nanoTime();
            byte[] json = objectMapper.writeValueAsBytes(value);
            long t1 = System.nanoTime();
            Object back = objectMapper.readValue(json, type);
            long t2 = System.nanoTime();
            shutdownDeserialized(back);
            bytes = json.length;
            if (i >= 0) {
                ser[i] = (t1 - t0) / 1e6;
                deser[i] = (t2 - t1) / 1e6;
            }
        }
        Arrays.sort(ser);
        Arrays.sort(deser);
        return String.format("%-14s %-22s %7d %10d %12.1f %12.1f %12.1f %12.1f",
                strategy, label, nodes, bytes, ser[iterations / 2], ser[0], deser[iterations / 2], deser[0]);
    }

    private static void shutdownDeserialized(Object value) {
        if (value instanceof ComputationInput in && in.player() instanceof MCTSPlayer p) shutdown(p);
        if (value instanceof ComputationOutput out && out.player() instanceof MCTSPlayer p) shutdown(p);
    }

    // ------------------------------------------------------------------ positions

    /** Records the mandatory moves that MCTSPlayer's mandatory-move check would find for the side to move. */
    private static class MandatoryMoveProbe extends MandatoryMovePlayer {
        private Piece piece;
        private Set<Cell> found;

        MandatoryMoveProbe(Piece piece) {
            super(1);
            this.piece = piece;
        }

        @Override
        protected Cell planMove() {
            found = getMandatoryMoves();
            return null;
        }

        @Override
        public void setPiece(Piece p) {
            this.piece = p;
        }

        @Override
        public Piece getPiece() {
            return piece;
        }

        static Set<Cell> find(GameState state) {
            var probe = new MandatoryMoveProbe(state.getNextPlayer());
            probe.move(state, null);
            return probe.found;
        }
    }

    private static void validate(Position p) {
        GameState state = p.state();
        long x = Arrays.stream(p.rows()).flatMapToInt(String::chars).filter(c -> c == 'X').count();
        long o = Arrays.stream(p.rows()).flatMapToInt(String::chars).filter(c -> c == 'O').count();
        if (state.getNumPieces() != p.pieces() || x != o
                || state.getWinner() != null || state.isAtEnd()
                || state.getPiece(p.lastMove()) != Piece.O) {
            throw new IllegalStateException("Invalid benchmark position with " + p.pieces() + " pieces");
        }
        var mandatory = MandatoryMoveProbe.find(state);
        if (!mandatory.isEmpty()) {
            throw new IllegalStateException("Position with " + p.pieces() + " pieces has mandatory moves " + mandatory);
        }
    }

    /**
     * Plays {@code pieces} moves, X first in the centre, each move to a random empty cell adjacent to
     * an existing piece such that the game is not won and the side to move has no mandatory move
     * (no win, block or forcing sequence in MandatoryMovePlayer's sense). Candidate cells are
     * enumerated in row-major order so the result depends only on the seed.
     */
    static Position generate(int pieces, long seed) {
        for (long s = seed; ; s++) {
            Position p = tryGenerate(pieces, new Random(s));
            if (p != null) {
                System.out.println("// generated with seed " + s);
                return p;
            }
        }
    }

    private static Position tryGenerate(int pieces, Random random) {
        GameState state = GameState.builder()
                .setConnectHowMany(CONNECT)
                .setBoard(new Piece[BOARD_SIZE][BOARD_SIZE])
                .setNextPlayer(Piece.X)
                .build();
        Cell last = new Cell(BOARD_SIZE / 2, BOARD_SIZE / 2);
        state.update(last);
        for (int i = 1; i < pieces; i++) {
            List<Cell> candidates = new ArrayList<>();
            for (int r = 0; r < BOARD_SIZE; r++) {
                for (int c = 0; c < BOARD_SIZE; c++) {
                    if (state.getPiece(r, c) == null && hasNeighbour(state, r, c)) {
                        candidates.add(new Cell(r, c));
                    }
                }
            }
            Collections.shuffle(candidates, random);
            Cell accepted = null;
            for (Cell c : candidates) {
                GameState next = state.next(c);
                if (next.getWinner() == null && MandatoryMoveProbe.find(next).isEmpty()) {
                    accepted = c;
                    break;
                }
            }
            if (accepted == null) {
                return null;
            }
            state.update(accepted);
            last = accepted;
        }
        String[] rows = new String[BOARD_SIZE];
        for (int r = 0; r < BOARD_SIZE; r++) {
            StringBuilder sb = new StringBuilder();
            for (int c = 0; c < BOARD_SIZE; c++) {
                Piece piece = state.getPiece(r, c);
                sb.append(piece == null ? '.' : piece.toString().charAt(0));
            }
            rows[r] = sb.toString();
        }
        return new Position(pieces, rows, last);
    }

    private static boolean hasNeighbour(GameState state, int row, int col) {
        for (int r = Math.max(0, row - 1); r <= Math.min(BOARD_SIZE - 1, row + 1); r++) {
            for (int c = Math.max(0, col - 1); c <= Math.min(BOARD_SIZE - 1, col + 1); c++) {
                if ((r != row || c != col) && state.getPiece(r, c) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void printPosition(Position p) {
        StringBuilder sb = new StringBuilder();
        sb.append("        POSITIONS.put(").append(p.pieces()).append(", new Position(").append(p.pieces()).append(", new String[]{\n");
        for (String row : p.rows()) {
            sb.append("                \"").append(row).append("\",\n");
        }
        sb.append("        }, new Cell(").append(p.lastMove().getRow()).append(", ").append(p.lastMove().getColumn()).append(")));");
        System.out.println(sb);
    }

    // ------------------------------------------------------------------ helpers

    private static MCTSParameters preset(MCTSParameters.SimulationStrategy strategy) {
        MCTSParameters params = new MCTSParameters();
        params.simulationStrategy = strategy;
        params.gamesPerRollout = GAMES_PER_ROLLOUT.get(strategy);
        params.forcedMovesInTree = Boolean.parseBoolean(System.getProperty("benchmark.forcedMovesInTree", "true"));
        params.useProvenResults = Boolean.parseBoolean(System.getProperty("benchmark.useProvenResults", "true"));
        return params;
    }

    private static List<MCTSParameters.SimulationStrategy> parseStrategies(String value) {
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .map(MCTSParameters.SimulationStrategy::valueOf)
                .toList();
    }

    private static void shutdown(MCTSPlayer player) {
        try {
            ((ExecutorService) WORKER_POOL.get(player)).shutdownNow();
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }
}
