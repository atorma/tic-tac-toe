package org.atorma.tictactoe.game.player;

import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.atorma.tictactoe.game.state.TestPositions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that {@link NearbyEmptyCellTracker} holds the same cells in the same iteration order as the original
 * implementation, {@link ReferenceNearbyEmptyCellTracker}. The order matters: {@code MandatoryMoves.find} returns
 * the first mandatory move found in the order of the candidates, which are these cells.
 */
@Tag("FastTests")
public class NearbyEmptyCellTrackerEquivalenceTests {

    private static final long SEED = 20261127L;

    /** rows, columns, connect, games */
    private static final int[][] CONFIGS = {
            {1, 1, 1, 10}, {1, 1, 2, 10}, {1, 6, 3, 30}, {6, 1, 3, 30}, {2, 2, 2, 30}, {3, 3, 3, 100},
            {4, 9, 4, 40}, {9, 4, 4, 40}, {7, 7, 4, 60}, {10, 10, 5, 30}, {18, 18, 5, 40}, {13, 25, 5, 10}
    };

    private int checks;

    @Test
    public void same_cells_in_same_order_as_original() {
        Random random = new Random(SEED);
        for (int[] config : CONFIGS) {
            for (int distance = 1; distance <= 3; distance++) {
                for (int game = 0; game < config[3]; game++) {
                    playGame(config[0], config[1], config[2], distance, random);
                }
            }
        }
        System.out.println("NearbyEmptyCellTrackerEquivalenceTests: " + checks + " checks");
        assertTrue(checks > 30000);
    }

    private void playGame(int rows, int cols, int connect, int distance, Random random) {
        GameState state = randomStart(rows, cols, connect, random);
        var tracker = new NearbyEmptyCellTracker(state, distance);
        var indexed = new NearbyEmptyCellTracker(state, distance, true);
        var reference = new ReferenceNearbyEmptyCellTracker(state, distance);
        compare(reference, tracker, indexed);
        while (!state.isAtEnd()) {
            List<Cell> moves = state.getAllowedMoves();
            Cell move = random.nextInt(3) > 0 && !reference.getEmptyCellsNearOccupied().isEmpty()
                    ? new ArrayList<>(reference.getEmptyCellsNearOccupied()).get(random.nextInt(reference.getEmptyCellsNearOccupied().size()))
                    : moves.get(random.nextInt(moves.size()));
            if (random.nextBoolean()) {
                // As for the player's own move: the state does not include the move yet
                tracker.addOccupiedCell(state, move);
                indexed.addOccupiedCell(state, move);
                reference.addOccupiedCell(state, move);
                state = state.next(move);
            } else {
                // As for the opponent's move: the state includes it, and may be at the end
                state = state.next(move);
                tracker.addOccupiedCell(state, move);
                indexed.addOccupiedCell(state, move);
                reference.addOccupiedCell(state, move);
            }
            compare(reference, tracker, indexed);
            int r = random.nextInt(40);
            if (r == 0) {
                tracker = new NearbyEmptyCellTracker(state, distance);
                indexed = new NearbyEmptyCellTracker(state, distance, true);
                reference = new ReferenceNearbyEmptyCellTracker(state, distance);
                compare(reference, tracker, indexed);
            } else if (r == 1) {
                Cell odd = switch (random.nextInt(4)) {
                    case 0 -> null;
                    case 1 -> new Cell(-1, random.nextInt(cols));
                    case 2 -> new Cell(rows, cols);
                    default -> new Cell(random.nextInt(rows), random.nextInt(cols)); // possibly occupied
                };
                tracker.addOccupiedCell(state, odd);
                indexed.addOccupiedCell(state, odd);
                reference.addOccupiedCell(state, odd);
                compare(reference, tracker, indexed);
            }
        }
        // Rebuilt at the end of the game
        compare(new ReferenceNearbyEmptyCellTracker(state, distance), new NearbyEmptyCellTracker(state, distance),
                new NearbyEmptyCellTracker(state, distance, true));
    }

    private void compare(ReferenceNearbyEmptyCellTracker expected, NearbyEmptyCellTracker actual, NearbyEmptyCellTracker indexed) {
        // The indexed tracker has the same cells in some order, and access by index enumerates them
        Set<Cell> cells = expected.getEmptyCellsNearOccupied();
        assertEquals(cells, indexed.getEmptyCellsNearOccupied());
        assertEquals(indexed.getEmptyCellsNearOccupied(), cells);
        assertEquals(cells.size(), indexed.getNumEmptyCellsNearOccupied());
        Set<Cell> byIndex = new HashSet<>();
        for (int i = 0; i < indexed.getNumEmptyCellsNearOccupied(); i++) {
            byIndex.add(indexed.getEmptyCellNearOccupied(i));
        }
        assertEquals(cells, byIndex);
        assertEquals(cells.size(), List.copyOf(indexed.getEmptyCellsNearOccupied()).size());
        assertThrows(IndexOutOfBoundsException.class, () -> indexed.getEmptyCellNearOccupied(cells.size()));
        compare(expected, actual);
    }

    private void compare(ReferenceNearbyEmptyCellTracker expected, NearbyEmptyCellTracker actual) {
        assertEquals(expected.getAllowedDistance(), actual.getAllowedDistance());
        assertEquals(expected.getEmptyCellsNearOccupied(), actual.getEmptyCellsNearOccupied());
        assertEquals(List.copyOf(expected.getEmptyCellsNearOccupied()), List.copyOf(actual.getEmptyCellsNearOccupied()),
                "Iteration order differs");
        List<Cell> cells = List.copyOf(expected.getEmptyCellsNearOccupied());
        assertEquals(cells.size(), actual.getNumEmptyCellsNearOccupied());
        for (int i = 0; i < cells.size(); i++) {
            assertEquals(cells.get(i), actual.getEmptyCellNearOccupied(i));
        }
        assertThrows(IndexOutOfBoundsException.class, () -> actual.getEmptyCellNearOccupied(cells.size()));
        assertThrows(IndexOutOfBoundsException.class, () -> actual.getEmptyCellNearOccupied(-1));
        checks++;
    }

    /** Empty board, or random pieces (possibly a won or full board) with probability 1/2. */
    private static GameState randomStart(int rows, int cols, int connect, Random random) {
        Piece[][] board = new Piece[rows][cols];
        if (random.nextBoolean()) {
            double fill = random.nextDouble() * 0.7;
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    if (random.nextDouble() < fill) {
                        board[r][c] = random.nextBoolean() ? Piece.X : Piece.O;
                    }
                }
            }
        }
        if (rows == cols && random.nextInt(4) == 0) {
            return TestPositions.emptyState(rows, connect);
        }
        return GameState.builder().setBoard(board).setConnectHowMany(connect)
                .setNextPlayer(random.nextBoolean() ? Piece.X : Piece.O).build();
    }
}
