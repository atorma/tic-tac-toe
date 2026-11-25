package org.atorma.tictactoe.game.state;

import com.fasterxml.jackson.annotation.JsonTypeInfo;

@JsonTypeInfo(use = JsonTypeInfo.Id.CLASS, property = "@class")
public interface Board {

    int getNumRows();
    int getNumCols();

    Piece get(Cell cell);

    /** Same as {@link #get(Cell)}; implementations may override this to avoid allocating a {@link Cell}. */
    default Piece get(int row, int col) {
        return get(new Cell(row, col));
    }

    void set(Cell cell, Piece piece);

    int getNumPieces();

    Board copy();
}
