package org.atorma.tictactoe.game.player.mcts;

import org.atorma.tictactoe.game.Simulator;
import org.atorma.tictactoe.game.player.Player;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;

import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Head to head of MCTSPlayer vs MCTSPlayer with the production presets and the same think time, differing only
 * in {@link MCTSParameters#useProvenResults}: side "proofs" (true) against side "stats" (false). Both have
 * {@link MCTSParameters#forcedMovesInTree} on. Fresh players every game; each keeps its own tree across its own
 * turns, as in production. The "proofs" side plays X in odd-numbered games (strict alternation by game number,
 * so resuming keeps it).
 * <p>
 * The "proofs" side stops planning when the outcome is proven, so the sides do not use the same time: the mean
 * move times are logged. Both sides' trees track proofs, so the moves that each side played with a proven result
 * in its own tree are counted for both ("stats" does not use that knowledge).
 * <p>
 * Not a JUnit test: 100 games per match take hours. Run the main method, e.g.
 * <pre>
 * mvn -q -pl game test-compile
 * mvn -q -pl game dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=/tmp/cp.txt
 * caffeinate -is java -Xmx4g -Dcsv=games.csv -Dmatches=nearby,naive -Dgames=100 \
 *   -cp game/target/classes:game/target/test-classes:$(cat /tmp/cp.txt) \
 *   org.atorma.tictactoe.game.player.mcts.ProvenResultsMatch
 * </pre>
 * System properties: csv (required; one row per finished game, appended and used to resume),
 * matches (comma list of naive|nearby, default both), games (per match, default 100),
 * thinkMs (both sides, default 5000), maxGamesThisRun (limit for smoke runs).
 */
public class ProvenResultsMatch {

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

    /** Wraps an MCTSPlayer and records statistics of its moves without changing what it does. */
    static class Measured implements Player {
        final MCTSPlayer p;
        final String label;
        final List<Integer> iters = new ArrayList<>();
        long maxMoveMs;
        long sumMoveMs;
        int provenWinMoves;
        int provenLossMoves;
        int firstProvenPly = -1;

        Measured(MCTSPlayer p, String label) {
            this.p = p;
            this.label = label;
        }

        @Override
        public Cell move(GameState state, Cell opponentsLastMove) {
            long t0 = System.nanoTime();
            Cell cell = p.move(state, opponentsLastMove);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            maxMoveMs = Math.max(maxMoveMs, ms);
            sumMoveMs += ms;
            Piece provenWinner = p.getLastMove().getProvenWinner();
            if (provenWinner != null) {
                if (provenWinner == p.getPiece()) provenWinMoves++;
                else provenLossMoves++;
                if (firstProvenPly < 0) firstProvenPly = state.getNumPieces() + 1;
            }
            try {
                iters.add(((AtomicInteger) ROLLOUTS.get(p)).get());
            } catch (IllegalAccessException e) {
                throw new RuntimeException(e);
            }
            return cell;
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

        double meanMoveMs() {
            return iters.isEmpty() ? 0 : (double) sumMoveMs / iters.size();
        }

        /** Median, as moves in decided positions run many times the usual number of iterations. */
        double medianIters() {
            if (iters.isEmpty()) return 0;
            int[] a = iters.stream().mapToInt(Integer::intValue).sorted().toArray();
            int n = a.length;
            return n % 2 == 1 ? a[n / 2] : (a[n / 2 - 1] + a[n / 2]) / 2.0;
        }
    }

    static MCTSParameters preset(String match, long thinkMs, boolean useProvenResults) {
        // Copied from InMemoryPlayerRegistry (env vars unset): everything else stays at MCTSParameters defaults
        MCTSParameters params = new MCTSParameters();
        switch (match) {
            case "naive" -> {
                params.gamesPerRollout = 10;
                params.simulationStrategy = MCTSParameters.SimulationStrategy.NAIVE;
            }
            case "nearby" -> {
                params.gamesPerRollout = 50;
                params.simulationStrategy = MCTSParameters.SimulationStrategy.RANDOM_NEARBY;
            }
            default -> throw new IllegalArgumentException(match);
        }
        params.pruneDescendantLevelsGreaterThan = Integer.MAX_VALUE;
        params.maxThinkTimeMillis = thinkMs;
        params.forcedMovesInTree = true;
        params.useProvenResults = useProvenResults;
        return params;
    }

    static final String HEADER = "match,game,think_ms,x_side,winner_side,winner_piece,moves,wall_s,"
            + "iters_proofs_median,iters_stats_median,move_ms_proofs_mean,move_ms_stats_mean,move_ms_proofs_max,move_ms_stats_max,"
            + "proven_win_moves_proofs,proven_loss_moves_proofs,first_proven_ply_proofs,"
            + "proven_win_moves_stats,proven_loss_moves_stats,first_proven_ply_stats,finished_at";

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        String[] matches = System.getProperty("matches", "nearby,naive").split(",");
        int games = Integer.getInteger("games", 100);
        int maxThisRun = Integer.getInteger("maxGamesThisRun", Integer.MAX_VALUE);
        long thinkMs = Long.getLong("thinkMs", 5000);
        Path csv = Path.of(System.getProperty("csv"));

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
                int proofsWins = 0, statsWins = 0, draws = 0;
                for (String l : lines) {
                    String[] f = l.split(",");
                    if (!f[0].equals(match)) continue;
                    if (Long.parseLong(f[2]) != thinkMs) throw new IllegalStateException("CSV has games at another think time: " + l);
                    last = Math.max(last, Integer.parseInt(f[1]));
                    switch (f[4]) {
                        case "proofs" -> proofsWins++;
                        case "stats" -> statsWins++;
                        default -> draws++;
                    }
                }
                System.out.printf("Match %s: %d games already logged, playing %d..%d%n", match, last, last + 1, games);
                System.out.println("  proofs: " + preset(match, thinkMs, true));
                System.out.println("  stats:  " + preset(match, thinkMs, false));
                for (int g = last + 1; g <= games; g++) {
                    if (playedThisRun >= maxThisRun) {
                        System.out.println("maxGamesThisRun reached");
                        System.exit(0);
                    }
                    boolean proofsIsX = g % 2 == 1;
                    Measured proofs = new Measured(new MCTSPlayer(preset(match, thinkMs, true)), "proofs");
                    Measured stats = new Measured(new MCTSPlayer(preset(match, thinkMs, false)), "stats");
                    proofs.setPiece(proofsIsX ? Piece.X : Piece.O);
                    stats.setPiece(proofsIsX ? Piece.O : Piece.X);
                    Measured x = proofsIsX ? proofs : stats;
                    Measured o = proofsIsX ? stats : proofs;
                    GameState start = GameState.builder().setConnectHowMany(5).setBoard(new Piece[18][18])
                            .setNextPlayer(Piece.X).build();
                    long t0 = System.nanoTime();
                    GameState end = new Simulator(start, x, o).run();
                    double wall = (System.nanoTime() - t0) / 1e9;
                    ((ExecutorService) POOL.get(proofs.p)).shutdownNow();
                    ((ExecutorService) POOL.get(stats.p)).shutdownNow();

                    Piece w = end.getWinner();
                    String winnerSide = w == null ? "draw" : (w == proofs.getPiece() ? "proofs" : "stats");
                    if (w == null) draws++;
                    else if (w == proofs.getPiece()) proofsWins++;
                    else statsWins++;
                    String row = String.format("%s,%d,%d,%s,%s,%s,%d,%.1f,%.1f,%.1f,%.0f,%.0f,%d,%d,%d,%d,%d,%d,%d,%d,%s",
                            match, g, thinkMs, x.label, winnerSide, w == null ? "none" : w.toString(), end.getNumPieces(), wall,
                            proofs.medianIters(), stats.medianIters(), proofs.meanMoveMs(), stats.meanMoveMs(), proofs.maxMoveMs, stats.maxMoveMs,
                            proofs.provenWinMoves, proofs.provenLossMoves, proofs.firstProvenPly,
                            stats.provenWinMoves, stats.provenLossMoves, stats.firstProvenPly, Instant.now());
                    out.write((row + "\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    out.getChannel().force(true);
                    System.out.printf("GAME %s   [%s: proofs %d, stats %d, draws %d]%n", row, match, proofsWins, statsWins, draws);
                    playedThisRun++;
                    // Do not let the finished game's trees inflate the next game's GC
                    proofs = stats = x = o = null;
                    System.gc();
                }
            }
        }
        System.out.println("DONE");
        System.exit(0);
    }
}
