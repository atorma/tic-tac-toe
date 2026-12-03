package org.atorma.tictactoe.game.player.random;

import org.atorma.tictactoe.game.Utils;
import org.atorma.tictactoe.game.player.Player;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.Piece;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public class RandomNearbyPlayer extends NearbyCellPlayer implements Player {
    private Piece myPiece;

    public RandomNearbyPlayer() {
        this(1);
    }

    public RandomNearbyPlayer(int allowedDistance) {
        super(allowedDistance);
    }

    @Override
    protected Cell planMove() {
        int numNearby = getNumEmptyCellsNearOccupied();
        if (numNearby == 0) {
            List<Cell> candidates = currentState.getAllowedMoves();
            return candidates.isEmpty() ? null : Utils.pickRandom(candidates);
        }
        // A uniformly random cell, as Utils.pickRandom(new ArrayList<>(getEmptyCellsNearOccupied())) but without the copy
        return getEmptyCellNearOccupied(ThreadLocalRandom.current().nextInt(numNearby));
    }

    /** Picks uniformly at random, so the order of the cells does not matter. */
    @Override
    protected boolean dependsOnNearbyCellOrder() {
        return false;
    }


    @Override
    public void setPiece(Piece p) {
        myPiece = p;
    }

    @Override
    public Piece getPiece() {
        return myPiece;
    }

    @Override
    public String toString() {
        return "Random Adjacent";
    }
}
