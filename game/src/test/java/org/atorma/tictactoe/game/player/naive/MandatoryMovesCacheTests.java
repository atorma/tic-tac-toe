package org.atorma.tictactoe.game.player.naive;

import org.atorma.tictactoe.game.Simulator;
import org.atorma.tictactoe.game.player.Player;
import org.atorma.tictactoe.game.player.random.RandomNearbyPlayer;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.atorma.tictactoe.game.state.TestPositions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a {@link MandatoryMovePlayer}, which keeps candidate classifications between its moves in a game,
 * finds exactly the same mandatory moves, in the same iteration order, as a search from scratch, and that every
 * classification in its cache equals a fresh one, whenever it searches.
 */
@Tag("FastTests")
public class MandatoryMovesCacheTests {

    private static final int GAMES = 20;

    static Stream<Arguments> boards() {
        return Stream.of(
                Arguments.of(18, 5, 0, false), Arguments.of(18, 5, 0, true),
                Arguments.of(18, 5, 30, false), Arguments.of(18, 5, 30, true),
                Arguments.of(7, 4, 0, false), Arguments.of(7, 4, 8, true),
                Arguments.of(3, 3, 0, false), Arguments.of(3, 3, 2, true));
    }

    /** As in MCTS rollouts: the same players for consecutive games from the same start. */
    @ParameterizedTest(name = "{0}x{0} connect {1}, {2} pieces at start, copyBoard {3}")
    @MethodSource("boards")
    public void naive_players_reused_for_consecutive_games(int size, int connect, int startPieces, boolean copyBoard) {
        var counts = new Counts();
        Random random = new Random(size * 1000L + startPieces);
        GameState start = startState(size, connect, startPieces, random);
        var player1 = new CheckedNaivePlayer(counts);
        var player2 = new CheckedNaivePlayer(counts);

        playGames(start, player1, player2, copyBoard, GAMES);

        counts.assertCacheUsed(size + "x" + size + ", " + startPieces + " pieces", minShare(size));
    }

    @ParameterizedTest(name = "{0}x{0} connect {1}, {2} pieces at start, copyBoard {3}")
    @MethodSource("boards")
    public void naive_player_against_random_nearby_players_on_both_sides(int size, int connect, int startPieces,
                                                                       boolean copyBoard) {
        var counts = new Counts();
        Random random = new Random(size * 1000L + startPieces + 1);
        GameState start = startState(size, connect, startPieces, random);
        var naive = new CheckedNaivePlayer(counts);
        for (int distance : new int[]{1, 2}) {
            playGames(start, naive, new RandomNearbyPlayer(distance), copyBoard, GAMES / 2);
            playGames(start, new RandomNearbyPlayer(distance), naive, copyBoard, GAMES / 2);
        }

        counts.assertCacheUsed(size + "x" + size + " against random nearby players", minShare(size));
    }

    /**
     * A game stopped after a few turns and continued by a new simulation from that state with the same players,
     * whose first move then gets no opponent's move.
     */
    @Test
    public void game_continued_from_a_mid_game_state() {
        var counts = new Counts();
        var player1 = new CheckedNaivePlayer(counts);
        var player2 = new CheckedNaivePlayer(counts);
        player1.setPiece(Piece.X);
        player2.setPiece(Piece.O);
        for (int game = 0; game < GAMES; game++) {
            GameState state = TestPositions.emptyState(18, 5);
            while (!state.isAtEnd()) {
                var simulator = new Simulator(state, player1, player2);
                simulator.setCopyBoard(game % 2 == 0);
                state = simulator.run(Long.MAX_VALUE, 1 + game % 7);
            }
        }

        counts.assertCacheUsed("continued games", 0.1);
    }

    /**
     * X asked to move in states that do not follow from its previous move by one opponent's move: with two
     * extra moves in between, with the opponent's move unknown, or after it has been asked to move in an earlier
     * state of the game or in a state of another game. The piece count tells these apart from a continuation,
     * except for a state of another game with exactly one piece more than after X's previous move, which
     * {@link org.atorma.tictactoe.game.player.random.NearbyCellPlayer} assumes never happens.
     */
    @Test
    public void states_that_do_not_follow_from_the_previous_move() {
        var counts = new Counts();
        var player = new CheckedNaivePlayer(counts);
        player.setPiece(Piece.X);
        Random random = new Random(20261208);
        for (int game = 0; game < 3 * GAMES; game++) {
            GameState other = startState(18, 5, 2 * random.nextInt(20), random);
            GameState state = TestPositions.emptyState(18, 5);
            List<GameState> earlier = new ArrayList<>();
            Cell lastMove = null;
            while (!state.isAtEnd()) {
                if (state.getNextPlayer() == Piece.O) {
                    if (random.nextInt(8) == 0) {
                        // Two moves that X does not see
                        state.update(TestPositions.randomNearbyMove(state, random));
                        state.update(TestPositions.randomNearbyMove(state, random));
                        if (state.isAtEnd()) {
                            break;
                        }
                    }
                    lastMove = TestPositions.randomNearbyMove(state, random);
                    state.update(lastMove);
                    continue;
                }

                GameState detour = switch (random.nextInt(8)) {
                    case 0 -> earlier.isEmpty() ? null : earlier.get(random.nextInt(earlier.size())).getCopy();
                    case 1 -> other.getCopy();
                    default -> null;
                };
                if (detour != null && detour.getNumPieces() != state.getNumPieces() - 2) {
                    player.move(detour, null);
                }
                earlier.add(state.getCopy());
                Cell move = player.move(state, random.nextInt(10) == 0 ? null : lastMove);
                state.update(move);
            }
        }

        // Most searches here follow a rebuilt cache
        counts.assertCacheUsed("states that do not follow", 0.02);
    }

    /** Games on small boards are short, so fewer classifications can be reused; on 3x3 hardly any. */
    private static double minShare(int size) {
        return size >= 18 ? 0.1 : size >= 7 ? 0.05 : 0;
    }

    private static void playGames(GameState start, Player player1, Player player2, boolean copyBoard, int games) {
        player1.setPiece(start.getNextPlayer());
        player2.setPiece(start.getNextPlayer().other());
        for (int game = 0; game < games; game++) {
            var simulator = new Simulator(start, player1, player2);
            simulator.setCopyBoard(copyBoard);
            assertTrue(simulator.run().isAtEnd());
        }
    }

    /** A state with the given number of random nearby pieces and no winner. */
    private static GameState startState(int size, int connect, int pieces, Random random) {
        while (true) {
            GameState state = TestPositions.emptyState(size, connect);
            while (state.getNumPieces() < pieces && !state.isAtEnd()) {
                state.update(TestPositions.randomNearbyMove(state, random));
            }
            if (!state.isAtEnd()) {
                return state;
            }
        }
    }

    /** The flags that a search from scratch gives the cell, read from a fresh cache. */
    private static int freshFlags(GameState state, Cell cell) {
        var fresh = new MandatoryMoves.Cache();
        fresh.clear(state);
        // With one candidate, the search classifies it before it can return
        MandatoryMoves.find(state, state.getNextPlayer(), List.of(cell), fresh);
        return fresh.get(cell);
    }

    private static class Counts {
        int searches;
        int candidates;
        int cached;

        /** Asserts that at least the given share of candidates was classified before the search. */
        void assertCacheUsed(String name, double minShare) {
            System.out.printf("MandatoryMovesCacheTests %s: %d searches, %d candidates, %d (%.0f%%) classified before the search%n",
                    name, searches, candidates, cached, 100.0 * cached / candidates);
            assertTrue(searches >= 50, "Too few searches: " + searches);
            assertTrue(cached >= minShare * candidates, "Cache rarely used: " + cached + " of " + candidates);
        }
    }

    private static class CheckedNaivePlayer extends NaivePlayer {
        private final Counts counts;

        CheckedNaivePlayer(Counts counts) {
            this.counts = counts;
        }

        @Override
        protected Set<Cell> getMandatoryMoves() {
            GameState state = currentState;
            String context = "Naive " + getPiece() + " in\n" + state.getStringRepresentation();
            int cached = 0;
            for (int row = 0; row < state.getBoardRows(); row++) {
                for (int col = 0; col < state.getBoardCols(); col++) {
                    Cell cell = new Cell(row, col);
                    int flags = cache.get(cell);
                    if (flags != MandatoryMoves.Cache.UNKNOWN) {
                        assertEquals(null, state.getPiece(row, col), "Classified cell " + cell + " is occupied. " + context);
                        assertEquals(freshFlags(state, cell), flags, "Classification of " + cell + " differs. " + context);
                        cached++;
                    }
                }
            }
            Set<Cell> candidates = getEmptyCellsNearOccupied();
            assertTrue(candidates.size() >= cached, context);

            Set<Cell> expected = MandatoryMoves.find(state, getPiece(), candidates);
            Set<Cell> actual = super.getMandatoryMoves();

            assertEquals(expected, actual, context);
            assertEquals(List.copyOf(expected), List.copyOf(actual), "Iteration order differs. " + context);
            counts.searches++;
            counts.candidates += candidates.size();
            counts.cached += cached;
            return actual;
        }
    }
}
