package org.atorma.tictactoe.game.player.mcts;

import org.atorma.tictactoe.game.Simulator;
import org.atorma.tictactoe.game.player.Player;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;

import java.io.FileOutputStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Head to head of MCTSPlayer vs MCTSPlayer with the production presets, differing only in maxThinkTimeMillis
 * (long vs short). Fresh players every game; each keeps its own tree across its own turns, as in production.
 * The long side plays X in odd-numbered games (strict alternation by game number, so resuming keeps it).
 * <p>
 * Not a JUnit test: 100 games per match take hours. Run the main method, e.g.
 * <pre>
 * mvn -q -pl game test-compile
 * mvn -q -pl game dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=/tmp/cp.txt
 * caffeinate -is java -Xmx4g -Dcsv=games.csv -DmovesCsv=moves.csv -Dmatches=naive,nearby -Dgames=100 \
 *   -cp game/target/classes:game/target/test-classes:$(cat /tmp/cp.txt) \
 *   org.atorma.tictactoe.game.player.mcts.ThinkTimeMatch
 * </pre>
 * System properties: csv (required; one row per finished game, appended and used to resume),
 * movesCsv (required; one row per move), matches (comma list of naive|nearby, default both),
 * games (per match, default 100), maxGamesThisRun (limit for smoke runs).
 * Results of the first run: results/mcts-strength-thinktime-analysis.md
 */
public class ThinkTimeMatch {

    static final Field ROLLOUTS;
    static final Field POOL;

    static {
        try {
            ROLLOUTS = MCTSPlayer.class.getDeclaredField("planningRollouts");
            ROLLOUTS.setAccessible(true);
            POOL = MCTSPlayer.class.getDeclaredField("workerPool");
            POOL.setAccessible(true);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static long gcMillis() {
        long t = 0;
        for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans()) t += Math.max(0, b.getCollectionTime());
        return t;
    }

    /** Wraps an MCTSPlayer and records per-move statistics without changing what it does. */
    static class Measured implements Player {
        final MCTSPlayer p;
        final String label;
        int moves;
        long sumIters;
        long sumNewGames;
        int newGamesMoves;
        long sumReused;
        long sumMoveMs;
        long maxMoveMs;
        long gcMs;
        long maxHeap;
        final java.util.ArrayList<Integer> iterList = new java.util.ArrayList<>();
        final java.util.ArrayList<Long> gamesList = new java.util.ArrayList<>();
        final java.util.ArrayList<Long> reusedList = new java.util.ArrayList<>();
        final StringBuilder moveLog = new StringBuilder();

        Measured(MCTSPlayer p, String label) {
            this.p = p;
            this.label = label;
        }

        static MoveNode childAt(MoveNode node, Cell cell) {
            if (node == null || cell == null) return null;
            for (MoveNode c : node.getChildren()) if (cell.equals(c.getMove())) return c;
            return null;
        }

        @Override
        public Cell move(GameState state, Cell opp) {
            // Read-only look at the tree the player kept from its previous turn
            MoveNode prevRoot = p.getLastMove();
            MoveNode startBefore = childAt(prevRoot, opp);
            int playsBefore = startBefore == null ? 0 : startBefore.getNumPlays();

            long gc0 = gcMillis();
            long t0 = System.nanoTime();
            Cell c = p.move(state, opp);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            gcMs += gcMillis() - gc0;

            int iters;
            try {
                iters = ((AtomicInteger) ROLLOUTS.get(p)).get();
            } catch (IllegalAccessException e) {
                throw new RuntimeException(e);
            }
            // After the move, prevRoot's only child is the node planning started from (siblings pruned)
            MoveNode startAfter = childAt(prevRoot, opp);
            long newGames = -1;
            if (prevRoot != null && startAfter != null) {
                newGames = startAfter.getNumPlays() - playsBefore;
                sumNewGames += newGames;
                sumReused += playsBefore;
                newGamesMoves++;
                gamesList.add(newGames);
                reusedList.add((long) playsBefore);
            }
            iterList.add(iters);
            moveLog.append(label).append(',').append(p.getPiece()).append(',').append(state.getNumPieces() + 1).append(',')
                    .append(iters).append(',').append(newGames).append(',').append(newGames < 0 ? -1 : playsBefore).append(',')
                    .append(ms).append('\n');
            moves++;
            sumIters += iters;
            sumMoveMs += ms;
            maxMoveMs = Math.max(maxMoveMs, ms);
            Runtime rt = Runtime.getRuntime();
            maxHeap = Math.max(maxHeap, rt.totalMemory() - rt.freeMemory());
            return c;
        }

        @Override
        public boolean moveIsHeavyComputation() {
            return true;
        }

        @Override
        public void setPiece(Piece piece) {
            p.setPiece(piece);
        }

        @Override
        public Piece getPiece() {
            return p.getPiece();
        }

        double meanIters() { return moves == 0 ? 0 : (double) sumIters / moves; }
        double meanNewGames() { return newGamesMoves == 0 ? 0 : (double) sumNewGames / newGamesMoves; }
        double meanReused() { return newGamesMoves == 0 ? 0 : (double) sumReused / newGamesMoves; }
        static double median(java.util.List<? extends Number> xs) {
            if (xs.isEmpty()) return 0;
            double[] a = xs.stream().mapToDouble(Number::doubleValue).sorted().toArray();
            int n = a.length;
            return n % 2 == 1 ? a[n / 2] : (a[n / 2 - 1] + a[n / 2]) / 2;
        }
        double medIters() { return median(iterList); }
        double medGames() { return median(gamesList); }
        double medReused() { return median(reusedList); }
        /** Mean iterations over the player's first 10 moves, when neither side has a decided position yet. */
        double open10Iters() { return iterList.stream().limit(10).mapToInt(Integer::intValue).average().orElse(0); }
        double meanMoveMs() { return moves == 0 ? 0 : (double) sumMoveMs / moves; }
    }

    static MCTSParameters preset(String match, long thinkMs) {
        // Copied from InMemoryPlayerRegistry (env vars unset): everything else stays at MCTSParameters defaults
        MCTSParameters params = new MCTSParameters();
        switch (match) {
            case "naive" -> {
                params.gamesPerRollout = 10;
                params.pruneDescendantLevelsGreaterThan = Integer.MAX_VALUE;
                params.simulationStrategy = MCTSParameters.SimulationStrategy.NAIVE;
            }
            case "nearby" -> {
                params.simulationStrategy = MCTSParameters.SimulationStrategy.RANDOM_NEARBY;
                params.gamesPerRollout = 25;
                params.pruneDescendantLevelsGreaterThan = Integer.MAX_VALUE;
            }
            default -> throw new IllegalArgumentException(match);
        }
        params.maxThinkTimeMillis = thinkMs;
        return params;
    }

    static final String HEADER = "match,game,x_side,winner_side,winner_piece,moves,wall_s,"
            + "iters_5000_mean,iters_1250_mean,games_5000_mean,games_1250_mean,reused_5000_mean,reused_1250_mean,"
            + "iters_5000_median,iters_1250_median,iters_5000_open10,iters_1250_open10,games_5000_median,games_1250_median,"
            + "reused_5000_median,reused_1250_median,"
            + "move_ms_5000_mean,move_ms_1250_mean,move_ms_5000_max,move_ms_1250_max,gc_ms_5000,gc_ms_1250,"
            + "heap_max_mb,loadavg_1m,finished_at";

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        String[] matches = System.getProperty("matches", "naive,nearby").split(",");
        int games = Integer.getInteger("games", 100);
        int maxThisRun = Integer.getInteger("maxGamesThisRun", Integer.MAX_VALUE);
        long longMs = Long.getLong("longMs", 5000);
        long shortMs = Long.getLong("shortMs", 1250);
        if (longMs != 5000 || shortMs != 1250) throw new IllegalArgumentException("CSV column names assume 5000/1250");
        Path csv = Path.of(System.getProperty("csv"));
        Path movesCsv = Path.of(System.getProperty("movesCsv"));
        if (!Files.exists(movesCsv)) Files.writeString(movesCsv, "match,game,side,piece,ply,iters,new_games,reused_games,ms\n");

        if (!Files.exists(csv) || Files.size(csv) == 0) {
            Files.writeString(csv, HEADER + "\n", StandardCharsets.UTF_8);
        }
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        if (!lines.get(0).equals(HEADER)) throw new IllegalStateException("Unexpected CSV header in " + csv);

        System.out.println("JVM " + System.getProperty("java.version") + " cpus=" + Runtime.getRuntime().availableProcessors()
                + " maxHeapMB=" + Runtime.getRuntime().maxMemory() / 1048576);
        int playedThisRun = 0;
        try (FileOutputStream out = new FileOutputStream(csv.toFile(), true)) {
            for (String match : matches) {
                int last = 0;
                for (String l : Files.readAllLines(csv, StandardCharsets.UTF_8)) {
                    String[] f = l.split(",");
                    if (f[0].equals(match)) last = Math.max(last, Integer.parseInt(f[1]));
                }
                System.out.printf("Match %s: %d games already logged, playing %d..%d%n", match, last, last + 1, games);
                System.out.println("  long:  " + preset(match, longMs));
                System.out.println("  short: " + preset(match, shortMs));
                for (int g = last + 1; g <= games; g++) {
                    if (playedThisRun >= maxThisRun) {
                        System.out.println("maxGamesThisRun reached");
                        System.exit(0);
                    }
                    boolean longIsX = g % 2 == 1;
                    Measured lng = new Measured(new MCTSPlayer(preset(match, longMs)), "5000");
                    Measured sht = new Measured(new MCTSPlayer(preset(match, shortMs)), "1250");
                    lng.setPiece(longIsX ? Piece.X : Piece.O);
                    sht.setPiece(longIsX ? Piece.O : Piece.X);
                    Measured x = longIsX ? lng : sht;
                    Measured o = longIsX ? sht : lng;
                    GameState start = GameState.builder().setConnectHowMany(5).setBoard(new Piece[18][18])
                            .setNextPlayer(Piece.X).build();
                    long t0 = System.nanoTime();
                    GameState end = new Simulator(start, x, o).run();
                    double wall = (System.nanoTime() - t0) / 1e9;
                    ((ExecutorService) POOL.get(lng.p)).shutdownNow();
                    ((ExecutorService) POOL.get(sht.p)).shutdownNow();

                    Piece w = end.getWinner();
                    String winnerSide = w == null ? "draw" : (w == lng.getPiece() ? "5000" : "1250");
                    double load = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
                    String row = String.format("%s,%d,%s,%s,%s,%d,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%.1f,%d,%d,%d,%d,%d,%.2f,%s",
                            match, g, x.label, winnerSide, w == null ? "none" : w.toString(), end.getNumPieces(), wall,
                            lng.meanIters(), sht.meanIters(), lng.meanNewGames(), sht.meanNewGames(),
                            lng.meanReused(), sht.meanReused(),
                            lng.medIters(), sht.medIters(), lng.open10Iters(), sht.open10Iters(), lng.medGames(), sht.medGames(),
                            lng.medReused(), sht.medReused(), lng.meanMoveMs(), sht.meanMoveMs(),
                            lng.maxMoveMs, sht.maxMoveMs, lng.gcMs, sht.gcMs,
                            Math.max(lng.maxHeap, sht.maxHeap) / 1048576, load, Instant.now());
                    out.write((row + "\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    out.getChannel().force(true);
                    System.out.println("GAME " + row);
                    StringBuilder ml = new StringBuilder();
                    for (Measured m : List.of(lng, sht)) {
                        for (String l : m.moveLog.toString().split("\n")) ml.append(match).append(',').append(g).append(',').append(l).append('\n');
                    }
                    Files.writeString(movesCsv, ml.toString(), StandardCharsets.UTF_8,
                            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                    playedThisRun++;
                    // Do not let the finished game's trees inflate the next game's GC
                    lng = sht = x = o = null;
                    System.gc();
                }
            }
        }
        System.out.println("DONE");
        System.exit(0);
    }
}
