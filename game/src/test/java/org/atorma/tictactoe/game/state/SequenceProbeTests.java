package org.atorma.tictactoe.game.state;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks {@link GameState#probe} against actually placing the piece with {@link GameState#next(Cell)}.
 */
@Tag("FastTests")
public class SequenceProbeTests {

    @Test
    public void probe_gives_the_same_sequences_and_free_ends_as_placing_the_piece() {
        Random random = new Random(20261124);
        List<GameState> states = new ArrayList<>();
        //
        int[][] boardSizeAndConnect = {{18, 5}, {7, 4}, {3, 3}, {4, 2}, {1, 1}, {2, 5}};
        for (int[] config : boardSizeAndConnect) {
            int size = config[0];
            int connect = config[1];
            for (int game = 0; game < 10; game++) {
                states.addAll(TestPositions.randomNearbyGame(size, connect, random));
            }
            for (double fill : new double[]{0.1, 0.3, 0.6, 0.9}) {
                for (int i = 0; i < 5; i++) {
                    GameState state = TestPositions.randomFill(size, connect, (int) (fill * size * size), random);
                    if (state != null) {
                        states.add(state);
                    }
                }
            }
        }

        SequenceProbe probe = new SequenceProbe();
        int probes = 0;
        int singleCellOnly = 0;
        for (GameState state : states) {
            List<Cell> empty = state.getAllowedMoves();
            for (int i = 0; i < 20 && !empty.isEmpty(); i++) {
                Cell cell = empty.get(random.nextInt(empty.size()));
                for (Piece piece : Piece.values()) {
                    String before = state.getStringRepresentation();
                    state.probe(cell.row, cell.column, piece, probe);
                    assertEquals(before, state.getStringRepresentation(), "Probe modified the state");

                    GameState next = TestPositions.withNextPlayer(state, piece).next(cell);
                    String context = "Probing " + cell + " with " + piece + " in\n" + before;
                    Set<Sequence> expected = next.getUpdatedSequences();
                    assertEquals(expected, probe.toSequenceSet(), context);

                    int longest = 0;
                    for (int d = 0; d < SequenceProbe.NUM_DIRECTIONS; d++) {
                        Sequence sequence = probe.getSequence(d);
                        Sequence.Direction direction = Sequence.Direction.values()[d];
                        assertEquals(sequence.getLength(), probe.getLength(d), context);
                        assertTrue(sequence.hasDirection(direction), context);
                        longest = Math.max(longest, sequence.getLength());
                        if (sequence.getLength() > 1) {
                            assertEquals(freeEndsAlong(next, sequence, d), probe.getFreeEnds(d), context + " direction " + direction);
                        }
                    }
                    assertEquals(longest, probe.getLongestLength(), context);
                    assertEquals(emptyNeighbours(next, cell), probe.getEmptyNeighbours(), context);
                    if (longest == 1) {
                        singleCellOnly++;
                    }
                    probes++;
                }
            }
        }
        System.out.printf("SequenceProbeTests: %d states, %d probes, %d with only single-cell sequences%n",
                states.size(), probes, singleCellOnly);
        assertTrue(probes > 10000);
        assertTrue(singleCellOnly > 100);
    }

    private static int freeEndsAlong(GameState state, Sequence sequence, int d) {
        int dr = SequenceProbe.ROW_STEP[d];
        int dc = SequenceProbe.COL_STEP[d];
        return (isEmptyCell(state, sequence.getStart().row - dr, sequence.getStart().column - dc) ? 1 : 0)
                + (isEmptyCell(state, sequence.getEnd().row + dr, sequence.getEnd().column + dc) ? 1 : 0);
    }

    private static int emptyNeighbours(GameState state, Cell cell) {
        int count = 0;
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                if ((dr != 0 || dc != 0) && isEmptyCell(state, cell.row + dr, cell.column + dc)) {
                    count++;
                }
            }
        }
        return count;
    }

    private static boolean isEmptyCell(GameState state, int row, int col) {
        return row >= 0 && row < state.getBoardRows() && col >= 0 && col < state.getBoardCols()
                && state.getPiece(row, col) == null;
    }
}
