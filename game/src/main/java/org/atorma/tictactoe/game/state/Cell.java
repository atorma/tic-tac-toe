package org.atorma.tictactoe.game.state;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Describes one cell location on the board.
 * Position row = 0, column = 0 is the upper left
 * corner.
 */
public class Cell {

    public final int row;
    public final int column;

    @JsonCreator
    public Cell(@JsonProperty("row") int row, @JsonProperty("column") int column) {
        this.row = row;
        this.column = column;
    }


    private static final int CACHE_SIZE = 64;
    private static final Cell[] CACHE = new Cell[CACHE_SIZE * CACHE_SIZE];
    static {
        for (int row = 0; row < CACHE_SIZE; row++) {
            for (int column = 0; column < CACHE_SIZE; column++) {
                CACHE[row * CACHE_SIZE + column] = new Cell(row, column);
            }
        }
    }

    /**
     * Returns a cell equal to {@code new Cell(row, column)}, without allocating for small non-negative
     * coordinates. Cells are immutable and compared with {@link #equals}, so shared instances can be used anywhere.
     */
    public static Cell of(int row, int column) {
        if (row >= 0 && row < CACHE_SIZE && column >= 0 && column < CACHE_SIZE) {
            return CACHE[row * CACHE_SIZE + column];
        }
        return new Cell(row, column);
    }

    public int getColumn() {
        return this.column;
    }

    public int getRow() {
        return this.row;
    }


    public static int getDistance(Cell pos1, Cell pos2) {
        int hDist = Math.abs(pos1.getRow() - pos2.getRow());
        int vDist = Math.abs(pos1.getColumn() - pos2.getColumn());

        if (hDist == vDist) { // diagonally aligned
            return hDist;
        } else if (hDist == 0 || vDist == 0) {
            return hDist + vDist; // horizontally or vertically aligned
        } else {
            return Integer.MAX_VALUE; // misaligned
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Cell)) return false;

        Cell other = (Cell) o;
        return row == other.row && column == other.column;

    }

    @Override
    public int hashCode() {
        int result = row;
        result = 31 * result + column;
        return result;
    }

    @Override
    public String toString() {
        return "Cell{" +
                "row=" + row +
                ", column=" + column +
                '}';
    }
}
