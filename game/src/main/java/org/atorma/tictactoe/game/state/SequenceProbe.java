package org.atorma.tictactoe.game.state;

import java.util.HashSet;
import java.util.Set;

/**
 * The sequences that would cross an empty cell if a given piece were placed there,
 * as computed by {@link GameState#probe(int, int, Piece, SequenceProbe)}. One instance
 * can be reused for many probes to avoid allocation; each probe overwrites the previous result.
 * <p>
 * Directions are indexed by {@link Sequence.Direction#ordinal()}. Along each direction, "before"
 * is the side towards the {@link Sequence#getStart() start} of the sequence and "after" the side
 * towards its {@link Sequence#getEnd() end}, as in {@link GameState#getUpdatedSequences()}.
 */
public final class SequenceProbe {

    public static final int NUM_DIRECTIONS = 4;

    // Step from a sequence's start towards its end, indexed by Sequence.Direction.ordinal()
    static final int[] ROW_STEP = {0, 1, 1, 1};
    static final int[] COL_STEP = {1, 0, 1, -1};

    int row;
    int col;
    // Number of cells with the probed piece before / after the probed cell
    final int[] before = new int[NUM_DIRECTIONS];
    final int[] after = new int[NUM_DIRECTIONS];
    // Whether the cell just before / after the sequence is on the board and empty
    final boolean[] freeBefore = new boolean[NUM_DIRECTIONS];
    final boolean[] freeAfter = new boolean[NUM_DIRECTIONS];

    public int getRow() {
        return row;
    }

    public int getColumn() {
        return col;
    }

    /** Length of the sequence crossing the probed cell in the given direction, at least 1. */
    public int getLength(int direction) {
        return before[direction] + after[direction] + 1;
    }

    /** Length of the longest sequence crossing the probed cell. */
    public int getLongestLength() {
        int longest = 0;
        for (int d = 0; d < NUM_DIRECTIONS; d++) {
            longest = Math.max(longest, getLength(d));
        }
        return longest;
    }

    /**
     * Number of free ends (0-2) of the sequence in the given direction: the cells just before its start
     * and just after its end, along the direction, that are on the board and empty.
     */
    public int getFreeEnds(int direction) {
        return (freeBefore[direction] ? 1 : 0) + (freeAfter[direction] ? 1 : 0);
    }

    /** Number of the probed cell's (up to 8) neighbours that are on the board and empty. */
    public int getEmptyNeighbours() {
        int count = 0;
        for (int d = 0; d < NUM_DIRECTIONS; d++) {
            // With no own pieces on a side, the free-end check was made on the immediate neighbour
            if (before[d] == 0 && freeBefore[d]) count++;
            if (after[d] == 0 && freeAfter[d]) count++;
        }
        return count;
    }

    /** The sequence crossing the probed cell in the given direction. Allocates. */
    public Sequence getSequence(int direction) {
        int b = before[direction];
        int a = after[direction];
        int dr = ROW_STEP[direction];
        int dc = COL_STEP[direction];
        return new Sequence(new Cell(row - b * dr, col - b * dc), new Cell(row + a * dr, col + a * dc));
    }

    /**
     * The probed sequences as a set, equal to {@link GameState#getUpdatedSequences()} after placing the piece.
     * As there, directions in which the sequence is only the probed cell yield one element. Allocates.
     */
    public Set<Sequence> toSequenceSet() {
        Set<Sequence> sequences = new HashSet<>(NUM_DIRECTIONS);
        for (int d = 0; d < NUM_DIRECTIONS; d++) {
            sequences.add(getSequence(d));
        }
        return sequences;
    }

    @Override
    public String toString() {
        return "SequenceProbe{cell=(" + row + ", " + col + "), sequences=" + toSequenceSet() + "}";
    }
}
