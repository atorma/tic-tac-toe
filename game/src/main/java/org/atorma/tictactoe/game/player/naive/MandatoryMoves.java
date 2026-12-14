package org.atorma.tictactoe.game.player.naive;

import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.atorma.tictactoe.game.state.SequenceProbe;

import java.util.Arrays;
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
    // A cell's flags for both sides in one int: X's in the lowest bits, O's shifted left by O_SHIFT
    private static final int X_MASK = WIN_IN_ONE | WIN_IN_TWO | WIN_IN_THREE;
    private static final int O_SHIFT = 3;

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
        return find(state, side, candidates, null);
    }

    /**
     * Same as {@link #find(GameState, Piece, Collection)}, but takes a candidate's classification from {@code cache}
     * if it is there, and otherwise stores it there.
     *
     * @param cache
     *  classifications from earlier searches, valid in {@code state}; null to classify every candidate
     */
    static Set<Cell> find(GameState state, Piece side, Collection<Cell> candidates, Cache cache) {
        return find(state, side, candidates, cache, false);
    }

    /**
     * Returns only the mandatory moves that are forced in the strict sense, i.e. the result of the first three
     * steps of {@link #find(GameState, Piece, Collection)}: a winning move, else all blocks of the opponent's
     * win in one move, else a move after which {@code side} wins on her next turn. Any other move loses to (or is
     * no better than) one of these, as long as {@code candidates} contains all empty cells next to occupied ones.
     * <p>
     * The later steps of {@code find} are heuristics (e.g. a threat can also be answered with a counter-threat),
     * so they are left out here.
     *
     * @return
     *  a new mutable set of forced moves, empty if there are none
     */
    public static Set<Cell> findForced(GameState state, Piece side, Collection<Cell> candidates) {
        return find(state, side, candidates, null, true);
    }

    private static Set<Cell> find(GameState state, Piece side, Collection<Cell> candidates, Cache cache, boolean forcedOnly) {
        if (side != state.getNextPlayer()) {
            throw new IllegalArgumentException("Side " + side + " is not the next player " + state.getNextPlayer());
        }

        var mandatoryMoves = new HashSet<Cell>();
        int connect = state.getConnectHowMany();
        SequenceProbe xProbe = new SequenceProbe();
        SequenceProbe oProbe = new SequenceProbe();

        // Each candidate is classified once for both sides; later steps read the stored results
        // in the same candidate order.
        Cell[] cells = candidates.toArray(new Cell[0]);
        int[] mine = new int[cells.length];
        int[] theirs = new int[cells.length];

        // Can I win with one move?
        for (int i = 0; i < cells.length; i++) {
            int flags = cache == null ? Cache.UNKNOWN : cache.get(cells[i]);
            if (flags == Cache.UNKNOWN) {
                state.probe(cells[i].row, cells[i].column, Piece.X, xProbe);
                state.probe(cells[i].row, cells[i].column, Piece.O, oProbe);
                flags = classify(xProbe, connect) | classify(oProbe, connect) << O_SHIFT;
                if (cache != null) {
                    cache.put(cells[i], flags);
                }
            }
            int xFlags = flags & X_MASK;
            int oFlags = flags >> O_SHIFT;
            mine[i] = side == Piece.X ? xFlags : oFlags;
            theirs[i] = side == Piece.X ? oFlags : xFlags;
            if ((mine[i] & WIN_IN_ONE) != 0) {
                mandatoryMoves.add(cells[i]);
                return mandatoryMoves; // No point in looking further if victory is guaranteed
            }
        }

        // Can my opponent win with one move? If yes, block the move.
        for (int i = 0; i < cells.length; i++) {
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
        if (forcedOnly) {
            return mandatoryMoves;
        }

        // Can my opponent make a sequence that will yield a victory in her next turn? If yes, block it.
        for (int i = 0; i < cells.length; i++) {
            if ((theirs[i] & WIN_IN_TWO) != 0) {
                mandatoryMoves.add(cells[i]);
            }
        }
        if (!mandatoryMoves.isEmpty() || forcedOnly) {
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
     * Classifies a probed move by the sequences crossing the cell afterwards:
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
    private static int classify(SequenceProbe probe, int connect) {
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

    /**
     * Classifications of cells, kept between the searches of one player within one game. A stored classification
     * is valid as long as no piece has been placed where the probe that produced it could have read it.
     * <p>
     * A probe reads, along each of its 8 directions, the probed side's pieces next to the cell and the cell after
     * them. In a state that is not at the end, no side has {@code connect} pieces in a row, so the probe reads no
     * cell farther than {@code connect} cells away. Therefore a piece placed at a cell can change the classifications
     * of the cells on its four lines within {@code connect} cells, and of no others.
     */
    static final class Cache {
        static final int UNKNOWN = -1;
        // Row and column steps along the four lines through a cell
        private static final int[][] LINES = {{0, 1}, {1, 0}, {1, 1}, {1, -1}};

        // The flags of each board cell (see O_SHIFT), or UNKNOWN; indexed by row * cols + column
        private int[] flags = new int[0];
        private int cols;

        /** Forgets all classifications and sizes the cache for the state's board. */
        void clear(GameState state) {
            int size = state.getBoardRows() * state.getBoardCols();
            if (flags.length != size) {
                flags = new int[size];
            }
            Arrays.fill(flags, UNKNOWN);
            cols = state.getBoardCols();
        }

        /** Forgets the classifications that a piece placed at the cell can change. */
        void cellOccupied(GameState state, Cell cell) {
            int rows = state.getBoardRows();
            int connect = state.getConnectHowMany();
            for (int[] line : LINES) {
                for (int k = -connect; k <= connect; k++) {
                    int row = cell.row + k * line[0];
                    int col = cell.column + k * line[1];
                    if (row >= 0 && row < rows && col >= 0 && col < cols) {
                        flags[row * cols + col] = UNKNOWN;
                    }
                }
            }
        }

        int get(Cell cell) {
            return flags[cell.row * cols + cell.column];
        }

        void put(Cell cell, int cellFlags) {
            flags[cell.row * cols + cell.column] = cellFlags;
        }
    }
}
