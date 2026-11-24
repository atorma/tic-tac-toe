package org.atorma.tictactoe.game.player;

import org.atorma.tictactoe.game.Simulator;
import org.atorma.tictactoe.game.Utils;
import org.atorma.tictactoe.game.player.naive.NaivePlayer;
import org.atorma.tictactoe.game.player.random.NearbyCellPlayer;
import org.atorma.tictactoe.game.player.random.RandomNearbyPlayer;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that {@link NearbyCellPlayer} keeps its empty-cells-near-occupied set up to date
 * incrementally: whenever the player plans a move, the set must equal one computed from
 * scratch for the current state, and within a game the set must not be rebuilt.
 */
@Tag("FastTests")
public class NearbyCellPlayerTrackerTests {

    private static final int GAMES = 10;

    static Stream<Arguments> randomNearbyCases() {
        return Stream.of(
                Arguments.of(1, false, 0), Arguments.of(1, true, 0),
                Arguments.of(1, false, 30), Arguments.of(1, true, 30),
                Arguments.of(2, false, 0), Arguments.of(2, true, 0),
                Arguments.of(2, false, 30), Arguments.of(2, true, 30));
    }

    @ParameterizedTest(name = "distance {0}, copyBoard {1}, {2} pieces at start")
    @MethodSource("randomNearbyCases")
    public void random_nearby_players_reused_for_consecutive_games(int distance, boolean copyBoard, int startPieces) {
        playConsecutiveGames(new CheckedRandomNearbyPlayer(distance), new CheckedRandomNearbyPlayer(distance),
                copyBoard, startPieces);
    }

    @ParameterizedTest(name = "copyBoard {0}")
    @ValueSource(booleans = {false, true})
    public void within_a_single_game_the_tracker_is_updated_not_rebuilt(boolean copyBoard) {
        var player1 = new CheckedRandomNearbyPlayer(1);
        var player2 = new CheckedRandomNearbyPlayer(1);

        playGames(player1, player2, copyBoard, 0, 1);

        assertTrue(player1.checker.plans + player2.checker.plans >= 9); // Shortest possible game
    }

    static Stream<Arguments> naiveCases() {
        return Stream.of(
                Arguments.of(false, 0), Arguments.of(true, 0),
                Arguments.of(false, 30), Arguments.of(true, 30));
    }

    @ParameterizedTest(name = "copyBoard {0}, {1} pieces at start")
    @MethodSource("naiveCases")
    public void naive_players_reused_for_consecutive_games(boolean copyBoard, int startPieces) {
        playConsecutiveGames(new CheckedNaivePlayer(), new CheckedNaivePlayer(), copyBoard, startPieces);
    }

    @ParameterizedTest(name = "copyBoard {0}, {1} pieces at start")
    @MethodSource("naiveCases")
    public void naive_player_against_random_nearby_player_with_distance_2(boolean copyBoard, int startPieces) {
        playConsecutiveGames(new CheckedNaivePlayer(), new CheckedRandomNearbyPlayer(2), copyBoard, startPieces);
    }

    /**
     * Like the mandatory move player in MCTSPlayer: planMove() may return null, after which
     * some other move, unknown to the tracker, is actually played.
     */
    @ParameterizedTest(name = "copyBoard {0}, {1} pieces at start")
    @MethodSource("naiveCases")
    public void when_plan_move_returns_null_and_another_move_is_played_then_tracker_is_still_correct(
            boolean copyBoard, int startPieces) {
        var passing = new SometimesPassingPlayer(1);
        var wrapper = new PlayRandomMoveIfPassingPlayer(passing);
        var opponent = new CheckedRandomNearbyPlayer(1);
        wrapper.setPiece(Piece.X);
        opponent.setPiece(Piece.O);
        GameState start = createStartState(startPieces, Piece.X);

        for (int game = 0; game < GAMES; game++) {
            passing.checker.startGame();
            opponent.checker.startGame();
            var simulator = new Simulator(start, wrapper, opponent);
            simulator.setCopyBoard(copyBoard);
            simulator.run();
        }

        assertTrue(passing.passes > 0 && passing.checker.plans > passing.passes,
                "Expected both null and non-null plans, got " + passing.passes + " nulls in " + passing.checker.plans);
        passing.checker.assertNoRebuildsWithinGame();
        opponent.checker.assertNoRebuildsWithinGame();
    }

    @Test
    public void when_asked_to_move_after_the_game_has_ended_then_no_nearby_cells() {
        // O has four in a row on row 5, X can block only one end
        GameState state = GameState.builder()
                .setBoard(new Piece[18][18])
                .setConnectHowMany(5)
                .setNextPlayer(Piece.O)
                .build();
        Cell[] moves = {
                new Cell(5, 5), new Cell(9, 9),
                new Cell(5, 6), new Cell(9, 10),
                new Cell(5, 7), new Cell(9, 12),
                new Cell(5, 8)
        };
        for (Cell move : moves) {
            state.update(move);
        }

        var player = new CheckedRandomNearbyPlayer(1);
        player.setPiece(Piece.X);
        Cell opponentsMove = new Cell(5, 8);
        Cell myMove = player.move(state, opponentsMove);
        state = state.next(myMove);

        // The player has an up-to-date tracker, now O wins
        opponentsMove = state.isAllowed(new Cell(5, 4)) ? new Cell(5, 4) : new Cell(5, 9);
        state = state.next(opponentsMove);
        assertEquals(Piece.O, state.getWinner());

        myMove = player.move(state, opponentsMove);

        assertNull(myMove);
        assertTrue(player.getEmptyCellsNearOccupied().isEmpty());
        assertEquals(2, player.checker.plans);
    }

    private void playConsecutiveGames(CheckedPlayer player1, CheckedPlayer player2, boolean copyBoard, int startPieces) {
        playGames(player1, player2, copyBoard, startPieces, GAMES);
    }

    private void playGames(CheckedPlayer player1, CheckedPlayer player2, boolean copyBoard, int startPieces, int games) {
        player1.setPiece(Piece.X);
        player2.setPiece(Piece.O);
        GameState start = createStartState(startPieces, ThreadLocalRandom.current().nextBoolean() ? Piece.X : Piece.O);

        for (int game = 0; game < games; game++) {
            player1.checker().startGame();
            player2.checker().startGame();
            var simulator = new Simulator(start, player1, player2);
            simulator.setCopyBoard(copyBoard);
            GameState end = simulator.run();
            assertTrue(end.isAtEnd());
        }

        for (var checker : List.of(player1.checker(), player2.checker())) {
            assertTrue(checker.plans >= games, "Too few moves planned: " + checker.plans);
            checker.assertNoRebuildsWithinGame();
        }
    }

    /**
     * A state with the given number of pieces placed near each other, where the next
     * player cannot win with one move, so that both players get to move in every game.
     */
    private static GameState createStartState(int numPieces, Piece nextPlayer) {
        while (true) {
            GameState state = GameState.builder()
                    .setBoard(new Piece[18][18])
                    .setConnectHowMany(5)
                    .setNextPlayer(numPieces % 2 == 0 ? nextPlayer : nextPlayer.other())
                    .build();
            var p1 = new RandomNearbyPlayer(1);
            var p2 = new RandomNearbyPlayer(1);
            p1.setPiece(Piece.X);
            p2.setPiece(Piece.O);
            GameState result = new Simulator(state, p1, p2).run(Long.MAX_VALUE, numPieces);
            if (result.getNumPieces() == numPieces && !result.isAtEnd()
                    && result.getAllowedMoves().stream().noneMatch(move -> result.next(move).getWinner() != null)) {
                return result;
            }
        }
    }

    /** Asserts that the tracker is correct at the time of each move planning. */
    static class TrackerChecker {
        int plans;
        int rebuildsWithinGame;
        private Set<Cell> trackerView;
        private boolean myLastPlanReturnedMove;

        void startGame() {
            trackerView = null;
        }

        void beforePlanning(NearbyCellPlayer player, GameState currentState) {
            Set<Cell> expected = new NearbyEmptyCellTracker(currentState, player.getAllowedDistance())
                    .getEmptyCellsNearOccupied();
            Set<Cell> actual = player.getEmptyCellsNearOccupied();
            assertEquals(expected, actual, "Tracked cells differ from a fresh tracker after "
                    + currentState.getNumPieces() + " pieces");

            // The view is a live view of the tracker's set. If the tracker object has been kept since
            // this player's previous move in the same game, the old view still shows the current cells.
            if (trackerView != null && myLastPlanReturnedMove && !trackerView.equals(actual)) {
                rebuildsWithinGame++;
            }
            trackerView = actual;
            plans++;
        }

        void afterPlanning(Cell myMove) {
            myLastPlanReturnedMove = myMove != null;
        }

        void assertNoRebuildsWithinGame() {
            assertEquals(0, rebuildsWithinGame, "Tracker rebuilt within a game in " + rebuildsWithinGame
                    + " of " + plans + " planned moves");
        }
    }

    interface CheckedPlayer extends Player {
        TrackerChecker checker();
    }

    static class CheckedRandomNearbyPlayer extends RandomNearbyPlayer implements CheckedPlayer {
        final TrackerChecker checker = new TrackerChecker();

        CheckedRandomNearbyPlayer(int allowedDistance) {
            super(allowedDistance);
        }

        @Override
        protected Cell planMove() {
            checker.beforePlanning(this, currentState);
            Cell move = super.planMove();
            checker.afterPlanning(move);
            return move;
        }

        @Override
        public TrackerChecker checker() {
            return checker;
        }
    }

    static class CheckedNaivePlayer extends NaivePlayer implements CheckedPlayer {
        final TrackerChecker checker = new TrackerChecker();

        @Override
        protected Cell planMove() {
            checker.beforePlanning(this, currentState);
            Cell move = super.planMove();
            checker.afterPlanning(move);
            return move;
        }

        @Override
        public TrackerChecker checker() {
            return checker;
        }
    }

    /** Returns null for about half of its moves. */
    static class SometimesPassingPlayer extends NearbyCellPlayer {
        final TrackerChecker checker = new TrackerChecker();
        int passes;
        private Piece piece;

        SometimesPassingPlayer(int allowedDistance) {
            super(allowedDistance);
        }

        @Override
        protected Cell planMove() {
            checker.beforePlanning(this, currentState);
            Cell move;
            if (ThreadLocalRandom.current().nextBoolean() || getEmptyCellsNearOccupied().isEmpty()) {
                passes++;
                move = null;
            } else {
                move = Utils.pickRandom(new ArrayList<>(getEmptyCellsNearOccupied()));
            }
            checker.afterPlanning(move);
            return move;
        }

        @Override
        public void setPiece(Piece p) {
            piece = p;
        }

        @Override
        public Piece getPiece() {
            return piece;
        }
    }

    /** Plays a random allowed move, possibly far from other pieces, when the wrapped player returns null. */
    static class PlayRandomMoveIfPassingPlayer implements Player {
        private final Player wrapped;

        PlayRandomMoveIfPassingPlayer(Player wrapped) {
            this.wrapped = wrapped;
        }

        @Override
        public Cell move(GameState currentState, Cell opponentsLastMove) {
            Cell move = wrapped.move(currentState, opponentsLastMove);
            return move != null ? move : Utils.pickRandom(currentState.getAllowedMoves());
        }

        @Override
        public void setPiece(Piece p) {
            wrapped.setPiece(p);
        }

        @Override
        public Piece getPiece() {
            return wrapped.getPiece();
        }
    }
}
