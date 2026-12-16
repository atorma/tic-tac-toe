package org.atorma.tictactoe.game.player.naive;


import org.atorma.tictactoe.game.Utils;
import org.atorma.tictactoe.game.player.Player;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.Piece;
import org.atorma.tictactoe.game.state.Sequence;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * A player that tries to elongate its longest sequence,
 * takes a decisive move if possible and tries to block
 * the opponent's decisive move.
 */
public class NaivePlayer extends MandatoryMovePlayer implements Player {
    private Piece mySide;

    public NaivePlayer() {
        super(1);
    }

    @Override
    protected Cell planMove() {
        return Stream.<Supplier<Optional<Cell>>>of(
                this::getMandatoryMove,
                this::getMoveElongatingLongestSequence,
                this::getMoveElongatingNextLongestSequence)
                .map(Supplier::get)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .findFirst()
                .orElseGet(this::getRandomAllowedMove);
    }

    private Optional<Cell> getMandatoryMove() {
        var moves = this.getMandatoryMoves();
        if (!moves.isEmpty()) {
            return Optional.of(Utils.pickRandom(moves.stream().toList()));
        } else {
            return Optional.empty();
        }
    }

    private Optional<Cell> getMoveElongatingLongestSequence() {
        Sequence myLongestSequence = currentState.getLongestSequence(mySide);
        List<Cell> candidates = getFreeSequenceEnds(currentState, myLongestSequence);
        if (!candidates.isEmpty()) {
            return Optional.of(Utils.pickRandom(candidates));
        } else {
            return Optional.empty();
        }
    }

    /**
     * A free end of my longest sequence that has free ends. Same as picking from the free ends of the first
     * sequence with free ends in {@code currentState.getAllSequences().get(mySide)} sorted by decreasing length,
     * including the side effect of recomputing the longest sequences in {@code currentState}.
     */
    private Optional<Cell> getMoveElongatingNextLongestSequence() {
        Sequence sequence = currentState.findLongestSequenceWithFreeEnd(mySide);
        if (sequence == null) {
            return Optional.empty();
        }
        return Optional.of(Utils.pickRandom(getFreeSequenceEnds(currentState, sequence)));
    }

    private Cell getRandomAllowedMove() {
        return Utils.pickRandom(currentState.getAllowedMoves());
    }


    public void setPiece(Piece p) {
        this.mySide = p;
    }

    public Piece getPiece() {
        return this.mySide;
    }

    @Override
    public String toString() {
        return "Naive";
    }
}
