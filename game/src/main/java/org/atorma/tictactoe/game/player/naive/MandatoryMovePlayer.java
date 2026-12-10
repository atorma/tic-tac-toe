package org.atorma.tictactoe.game.player.naive;

import org.atorma.tictactoe.game.player.random.NearbyCellPlayer;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Sequence;

import java.util.*;

public abstract class MandatoryMovePlayer extends NearbyCellPlayer {

    // Valid for the current game, kept up to date with the nearby cells. Package-private for tests.
    final MandatoryMoves.Cache cache = new MandatoryMoves.Cache();

    public MandatoryMovePlayer(int nearbyCellDistance) {
        super(nearbyCellDistance);
    }

    /**
     * Mandatory moves for this player in the current state among the empty cells near occupied cells.
     *
     * @see MandatoryMoves#find
     */
    protected Set<Cell> getMandatoryMoves() {
        return MandatoryMoves.find(currentState, getPiece(), getEmptyCellsNearOccupied(), cache);
    }

    @Override
    protected void trackerRebuilt(GameState state) {
        cache.clear(state);
    }

    @Override
    protected void cellOccupied(GameState state, Cell cell) {
        cache.cellOccupied(state, cell);
    }

    protected List<Cell> getFreeSequenceEnds(GameState state, Sequence sequence) {
        List<Cell> candidates = new ArrayList<>();

        if (sequence.getLength() == 0) {
            return candidates;
        }

        if (sequence.hasDirection(Sequence.Direction.HORIZONTAL)) {
            int row = sequence.getStart().getRow();

            int col = sequence.getStart().getColumn() - 1;
            if (col >= 0 && state.getPiece(row, col) == null) {
                candidates.add(Cell.of(row, col));
            }

            col = sequence.getEnd().getColumn() + 1;
            if (col < state.getBoardCols() && state.getPiece(row, col) == null) {
                candidates.add(Cell.of(row, col));
            }
        }

        if (sequence.hasDirection(Sequence.Direction.VERTICAL)) {
            int col = sequence.getStart().getColumn();

            int row = sequence.getStart().getRow() - 1;
            if (row >= 0 && state.getPiece(row, col) == null) {
                candidates.add(Cell.of(row, col));
            }

            row = sequence.getEnd().getRow() + 1;
            if (row < state.getBoardRows() && state.getPiece(row, col) == null) {
                candidates.add(Cell.of(row, col));
            }
        }

        if (sequence.hasDirection(Sequence.Direction.LEFT_RIGHT_DIAGONAL)) {

            int row = sequence.getStart().getRow() - 1;
            int col = sequence.getStart().getColumn() - 1;
            if (row >= 0 && col >= 0 && state.getPiece(row, col) == null) {
                candidates.add(Cell.of(row, col));
            }

            row = sequence.getEnd().getRow() + 1;
            col = sequence.getEnd().getColumn() + 1;
            if (row < state.getBoardRows() && col < state.getBoardCols() && state.getPiece(row, col) == null) {
                candidates.add(Cell.of(row, col));
            }
        }

        if (sequence.hasDirection(Sequence.Direction.RIGHT_LEFT_DIAGONAL)) {

            int row = sequence.getStart().getRow() - 1;
            int col = sequence.getStart().getColumn() + 1;
            if (row >= 0 && col < state.getBoardCols() && state.getPiece(row, col) == null) {
                candidates.add(Cell.of(row, col));
            }

            row = sequence.getEnd().getRow() + 1;
            col = sequence.getEnd().getColumn() - 1;
            if (row < state.getBoardRows() && col >= 0 && state.getPiece(row, col) == null) {
                candidates.add(Cell.of(row, col));
            }
        }

        return candidates;
    }
}
