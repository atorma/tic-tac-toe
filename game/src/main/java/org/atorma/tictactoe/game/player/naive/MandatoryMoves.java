package org.atorma.tictactoe.game.player.naive;

import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.atorma.tictactoe.game.state.SequenceProbe;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * Finds moves that the side to move must consider before anything else: a win, a block of the
 * opponent's win, or a move creating (or blocking) a sequence that wins in two or three turns.
 * <p>
 * Candidate moves are evaluated with {@link GameState#probe}, without copying or modifying the state.
 */
public final class MandatoryMoves {

    private static final int WIN_IN_ONE = 1;
    private static final int WIN_IN_TWO = 2;
    private static final int WIN_IN_THREE = 4;

    private MandatoryMoves() {
    }

    /**
     * Returns the mandatory moves among the candidates, checked in this order:
     * <ol>
     *     <li>a move that wins for {@code side} (only the first one found is returned)</li>
     *     <li>all moves that block a win of the opponent's in one move</li>
     *     <li>a move after which {@code side} wins on her next turn (first one found)</li>
     *     <li>all moves that block such a move of the opponent's</li>
     *     <li>if at least 4 pieces must be connected: a move after which {@code side} can win
     *     on her third turn (first one found)</li>
     *     <li>if at least 4 pieces must be connected: all moves that block such a move of the opponent's</li>
     * </ol>
     * The first step that finds moves determines the result, which is empty if no step finds any.
     * "First found" follows the iteration order of {@code candidates}.
     *
     * @param state
     *  current state, not at end
     * @param side
     *  the side to move, must be {@code state.getNextPlayer()}
     * @param candidates
     *  empty cells to consider, typically those near occupied cells
     * @return
     *  a new mutable set of mandatory moves
     */
    public static Set<Cell> find(GameState state, Piece side, Collection<Cell> candidates) {
        if (side != state.getNextPlayer()) {
            throw new IllegalArgumentException("Side " + side + " is not the next player " + state.getNextPlayer());
        }

        var mandatoryMoves = new HashSet<Cell>();
        int connect = state.getConnectHowMany();
        Piece opponent = side.other();
        SequenceProbe probe = new SequenceProbe();

        // Each candidate is probed at most once per side; later steps read the stored results
        // in the same candidate order.
        Cell[] cells = candidates.toArray(new Cell[0]);
        int[] mine = new int[cells.length];
        int[] theirs = new int[cells.length];

        // Can I win with one move?
        for (int i = 0; i < cells.length; i++) {
            mine[i] = classify(state, cells[i], side, connect, probe);
            if ((mine[i] & WIN_IN_ONE) != 0) {
                mandatoryMoves.add(cells[i]);
                return mandatoryMoves; // No point in looking further if victory is guaranteed
            }
        }

        // Can my opponent win with one move? If yes, block the move.
        for (int i = 0; i < cells.length; i++) {
            theirs[i] = classify(state, cells[i], opponent, connect, probe);
            if ((theirs[i] & WIN_IN_ONE) != 0) {
                mandatoryMoves.add(cells[i]);
            }
        }
        // One of these blocking moves must be taken but their value may be different for the current player
        if (!mandatoryMoves.isEmpty()) {
            return mandatoryMoves;
        }

        // Can I make a sequence that will yield a victory on my next turn?
        for (int i = 0; i < cells.length; i++) {
            if ((mine[i] & WIN_IN_TWO) != 0) {
                mandatoryMoves.add(cells[i]);
                return mandatoryMoves; // No point in looking further if victory is guaranteed
            }
        }

        // Can my opponent make a sequence that will yield a victory in her next turn? If yes, block it.
        for (int i = 0; i < cells.length; i++) {
            if ((theirs[i] & WIN_IN_TWO) != 0) {
                mandatoryMoves.add(cells[i]);
            }
        }
        if (!mandatoryMoves.isEmpty()) {
            return mandatoryMoves;
        }

        // The check below looks for sequences of length connectHowMany - 2, which would be
        // single pieces in connect 3, making nearly every move look mandatory.
        if (connect < 4) {
            return mandatoryMoves;
        }

        // Can I make two sequences that can yield a victory on my third move
        // (e.g. two sequences of three cells with free ends in connect 5)?
        // Note that the victory may be delayed, but not prevented, by
        // the opponent creating more urgent moves to block.
        for (int i = 0; i < cells.length; i++) {
            if ((mine[i] & WIN_IN_THREE) != 0) {
                mandatoryMoves.add(cells[i]);
                return mandatoryMoves;
            }
        }

        // Same as above but for the opponent.
        for (int i = 0; i < cells.length; i++) {
            if ((theirs[i] & WIN_IN_THREE) != 0) {
                mandatoryMoves.add(cells[i]);
            }
        }

        return mandatoryMoves;
    }

    /**
     * Classifies a move of {@code piece} to {@code cell} by the sequences crossing it afterwards:
     * <ul>
     *     <li>win in one: a sequence of at least {@code connect} pieces</li>
     *     <li>win in two: a sequence of at least {@code connect - 1} pieces with two free ends</li>
     *     <li>win in three: at least two (counted with multiplicity) of the following: a sequence of at least
     *     {@code connect - 2} pieces with two free ends, a sequence of at least {@code connect - 1} pieces with
     *     a free end</li>
     * </ul>
     * The sequences are counted as a set, as in {@link GameState#getUpdatedSequences()}: the directions in which
     * the sequence is only the cell itself count as one sequence, and the free ends of that one-cell sequence are
     * all its empty neighbours, as returned by {@link MandatoryMovePlayer#getFreeSequenceEnds}. A sequence's free
     * ends are never the cell itself, so they are the same before and after the move.
     */
    private static int classify(GameState state, Cell cell, Piece piece, int connect, SequenceProbe probe) {
        state.probe(cell.row, cell.column, piece, probe);

        int flags = 0;
        int count1 = 0;
        int count2 = 0;
        boolean singleCellCounted = false;
        for (int d = 0; d < SequenceProbe.NUM_DIRECTIONS; d++) {
            int length = probe.getLength(d);
            int freeEnds;
            if (length == 1) {
                if (singleCellCounted) {
                    continue;
                }
                singleCellCounted = true;
                freeEnds = probe.getEmptyNeighbours();
            } else {
                freeEnds = probe.getFreeEnds(d);
            }

            if (length >= connect) {
                flags |= WIN_IN_ONE;
            }
            if (length >= connect - 1 && freeEnds >= 2) {
                flags |= WIN_IN_TWO;
            }
            if (length >= connect - 2 && freeEnds >= 2) {
                count1++;
            }
            if (length >= connect - 1 && freeEnds >= 1) {
                count2++;
            }
        }
        if (count1 + count2 >= 2) {
            flags |= WIN_IN_THREE;
        }
        return flags;
    }
}
