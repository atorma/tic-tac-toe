package org.atorma.tictactoe.game.player.naive;

import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.atorma.tictactoe.game.state.Sequence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Test-only copy of the original, copy-based {@code MandatoryMovePlayer.getMandatoryMoves()}
 * (commit d25f5ab), used as the reference for {@link MandatoryMoves}. The code is unchanged except that
 * {@code currentState}, {@code getPiece()} and {@code getEmptyCellsNearOccupied()} are parameters,
 * and that the step which produced the result is reported.
 */
final class ReferenceMandatoryMoves {

    /** Steps of the check, in order; NONE if no step found mandatory moves. */
    enum Tier { NONE, MY_WIN_IN_ONE, BLOCK_WIN_IN_ONE, MY_WIN_IN_TWO, BLOCK_WIN_IN_TWO, MY_WIN_IN_THREE, BLOCK_WIN_IN_THREE }

    record Result(Set<Cell> moves, Tier tier) {
    }

    private ReferenceMandatoryMoves() {
    }

    static Result find(GameState currentState, Piece side, Collection<Cell> candidates) {
        var mandatoryMoves = new HashSet<Cell>();

        var fakeState = GameState.builder()
                .setTemplate(currentState)
                .setNextPlayer(side.other())
                .build();

        // Can I win with one move?
        for (var move : candidates) {
            if (currentState.next(move).getWinner() == side) {
                mandatoryMoves.add(move);
                return new Result(mandatoryMoves, Tier.MY_WIN_IN_ONE); // No point in looking further if victory is guaranteed
            }
        }


        // Can my opponent win with one move? If yes, block the move.
        for (Cell move : candidates) {
            if (fakeState.next(move).getWinner() == side.other()) {
                mandatoryMoves.add(move);
            }
        }
        // One of these blocking moves must be taken but their value may be different for the current player
        if (!mandatoryMoves.isEmpty()) {
            return new Result(mandatoryMoves, Tier.BLOCK_WIN_IN_ONE);
        }

        // Can I make a sequence that will yield a victory on my next turn?
        for (Cell move : candidates) {
            if (isVictoryInTwoTurns(move, currentState)) {
                mandatoryMoves.add(move);
                return new Result(mandatoryMoves, Tier.MY_WIN_IN_TWO); // No point in looking further if victory is guaranteed
            }
        }

        // Can my opponent make a sequence that will yield a victory in her next turn? If yes, block it.
        for (Cell move : candidates) {
            if (isVictoryInTwoTurns(move, fakeState)) {
                mandatoryMoves.add(move);
            }
        }
        if (!mandatoryMoves.isEmpty()) {
            return new Result(mandatoryMoves, Tier.BLOCK_WIN_IN_TWO);
        }

        // The check below looks for sequences of length connectHowMany - 2, which would be
        // single pieces in connect 3, making nearly every move look mandatory.
        if (currentState.getConnectHowMany() < 4) {
            return new Result(mandatoryMoves, Tier.NONE);
        }

        // Can I make two sequences that can yield a victory on my third move
        // (e.g. two sequences of three cells with free ends in connect 5)?
        // Note that the victory may be delayed, but not prevented, by
        // the opponent creating more urgent moves to block.
        for (Cell move : candidates) {
            if (isVictoryInThreeTurns(move, currentState)) {
                mandatoryMoves.add(move);
                return new Result(mandatoryMoves, Tier.MY_WIN_IN_THREE);
            }
        }

        // Same as above but for the opponent.
        for (Cell move : candidates) {
            if (isVictoryInThreeTurns(move, fakeState)) {
                mandatoryMoves.add(move);
            }
        }

        return new Result(mandatoryMoves, mandatoryMoves.isEmpty() ? Tier.NONE : Tier.BLOCK_WIN_IN_THREE);
    }

    private static boolean isVictoryInTwoTurns(Cell move, GameState state) {
        GameState nextState = state.next(move);
        return nextState.getUpdatedSequences().stream()
                .anyMatch(sequence ->
                        sequence.getLength() >= state.getConnectHowMany() - 1 &&
                                getFreeSequenceEnds(nextState, sequence).size() >= 2
                );
    }

    private static boolean isVictoryInThreeTurns(Cell move, GameState state) {
        GameState nextState = state.next(move);
        var count1 = nextState.getUpdatedSequences().stream()
                .filter(sequence ->
                        sequence.getLength() >= state.getConnectHowMany() - 2 &&
                                getFreeSequenceEnds(nextState, sequence).size() >= 2)
                .count();
        var count2 = nextState.getUpdatedSequences().stream()
                .filter(sequence ->
                        sequence.getLength() >= state.getConnectHowMany() - 1 &&
                                getFreeSequenceEnds(nextState, sequence).size() >= 1)
                .count();
        return count1 + count2 >= 2;
    }

    static List<Cell> getFreeSequenceEnds(GameState state, Sequence sequence) {
        List<Cell> candidates = new ArrayList<>();

        if (sequence.getLength() == 0) {
            return candidates;
        }

        if (sequence.hasDirection(Sequence.Direction.HORIZONTAL)) {
            int row = sequence.getStart().getRow();

            int col = sequence.getStart().getColumn() - 1;
            if (col >= 0 && state.getPiece(row, col) == null) {
                candidates.add(new Cell(row, col));
            }

            col = sequence.getEnd().getColumn() + 1;
            if (col < state.getBoardCols() && state.getPiece(row, col) == null) {
                candidates.add(new Cell(row, col));
            }
        }

        if (sequence.hasDirection(Sequence.Direction.VERTICAL)) {
            int col = sequence.getStart().getColumn();

            int row = sequence.getStart().getRow() - 1;
            if (row >= 0 && state.getPiece(row, col) == null) {
                candidates.add(new Cell(row, col));
            }

            row = sequence.getEnd().getRow() + 1;
            if (row < state.getBoardRows() && state.getPiece(row, col) == null) {
                candidates.add(new Cell(row, col));
            }
        }

        if (sequence.hasDirection(Sequence.Direction.LEFT_RIGHT_DIAGONAL)) {

            int row = sequence.getStart().getRow() - 1;
            int col = sequence.getStart().getColumn() - 1;
            if (row >= 0 && col >= 0 && state.getPiece(row, col) == null) {
                candidates.add(new Cell(row, col));
            }

            row = sequence.getEnd().getRow() + 1;
            col = sequence.getEnd().getColumn() + 1;
            if (row < state.getBoardRows() && col < state.getBoardCols() && state.getPiece(row, col) == null) {
                candidates.add(new Cell(row, col));
            }
        }

        if (sequence.hasDirection(Sequence.Direction.RIGHT_LEFT_DIAGONAL)) {

            int row = sequence.getStart().getRow() - 1;
            int col = sequence.getStart().getColumn() + 1;
            if (row >= 0 && col < state.getBoardCols() && state.getPiece(row, col) == null) {
                candidates.add(new Cell(row, col));
            }

            row = sequence.getEnd().getRow() + 1;
            col = sequence.getEnd().getColumn() - 1;
            if (row < state.getBoardRows() && col >= 0 && state.getPiece(row, col) == null) {
                candidates.add(new Cell(row, col));
            }
        }

        return candidates;
    }
}
