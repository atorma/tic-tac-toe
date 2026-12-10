package org.atorma.tictactoe.game.player.random;

import org.atorma.tictactoe.game.player.NearbyEmptyCellTracker;
import org.atorma.tictactoe.game.player.Player;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;

import java.util.Collections;
import java.util.Set;

/**
 * Base class for players that restrict moves to cells that are close to occupied cells.
 */
public abstract class NearbyCellPlayer implements Player {
    private static final int UNKNOWN_PIECES = Integer.MIN_VALUE;

    private final int allowedDistance;
    protected GameState currentState;
    private NearbyEmptyCellTracker nearbyEmptyCellTracker;
    // Number of pieces expected right after the move this player last returned
    private int piecesAfterMyMove = UNKNOWN_PIECES;

    public NearbyCellPlayer(int allowedDistance) {
        if (allowedDistance <= 0) {
            throw new IllegalArgumentException("Allowed distance " + allowedDistance + " invalid, must be >= 1");
        }
        this.allowedDistance = allowedDistance;
    }

    public int getAllowedDistance() {
        return allowedDistance;
    }

    public Set<Cell> getEmptyCellsNearOccupied() {
        return nearbyEmptyCellTracker == null ? Collections.emptySet() : nearbyEmptyCellTracker.getEmptyCellsNearOccupied();
    }

    /** Same as {@code getEmptyCellsNearOccupied().size()}. */
    protected int getNumEmptyCellsNearOccupied() {
        return nearbyEmptyCellTracker == null ? 0 : nearbyEmptyCellTracker.getNumEmptyCellsNearOccupied();
    }

    /** Same as {@code new ArrayList<>(getEmptyCellsNearOccupied()).get(index)}, without copying the cells. */
    protected Cell getEmptyCellNearOccupied(int index) {
        if (nearbyEmptyCellTracker == null) {
            throw new IndexOutOfBoundsException("Index " + index + ", size 0");
        }
        return nearbyEmptyCellTracker.getEmptyCellNearOccupied(index);
    }

    @Override
    public Cell move(GameState updatedState, Cell opponentsLastMove) {
        this.currentState = updatedState;
        // Read once: in simulations the state object may be shared and mutated after this method returns.
        int numPiecesNow = updatedState.getNumPieces();

        if (isContinuationOfMyLastMove(updatedState, numPiecesNow, opponentsLastMove)) {
            nearbyEmptyCellTracker.addOccupiedCell(updatedState, opponentsLastMove);
            cellOccupied(updatedState, opponentsLastMove);
        } else {
            // New game, first move, or a state the tracker cannot be updated to with one move
            nearbyEmptyCellTracker = new NearbyEmptyCellTracker(updatedState, this.allowedDistance, !dependsOnNearbyCellOrder());
            trackerRebuilt(updatedState);
        }

        Cell myMove = planMove();

        if (myMove != null) {
            nearbyEmptyCellTracker.addOccupiedCell(updatedState, myMove);
            cellOccupied(updatedState, myMove);
            piecesAfterMyMove = numPiecesNow + 1;
        } else {
            // The move actually played is unknown to the tracker, so rebuild next time
            piecesAfterMyMove = UNKNOWN_PIECES;
        }

        return myMove;
    }

    /**
     * The tracker can be updated incrementally only if exactly one move, the opponent's,
     * has been made after the move this player returned last time. The state object may
     * be the same mutated object on every call (simulations) and a player may be reused
     * for several games, so a new game cannot be detected by comparing states. Instead,
     * any other piece count means a new game (or an unknown history) and causes a rebuild.
     * In particular, when consecutive games start from the same state, this player's first
     * call in a new game always sees fewer pieces than {@code piecesAfterMyMove + 1}.
     */
    private boolean isContinuationOfMyLastMove(GameState updatedState, int numPiecesNow, Cell opponentsLastMove) {
        return nearbyEmptyCellTracker != null
                && opponentsLastMove != null
                && numPiecesNow == piecesAfterMyMove + 1
                && !updatedState.isAtEnd(); // A rebuilt tracker is empty at the end of a game
    }

    protected abstract Cell planMove();

    /**
     * Called when the nearby cells have been found from scratch in {@code state}, i.e. whenever this player cannot
     * tell that the state follows from the previous one by known moves. Does nothing by default.
     */
    protected void trackerRebuilt(GameState state) {
    }

    /**
     * Called when the nearby cells have been updated with a move to {@code cell}, either the opponent's move made
     * in {@code state} or this player's own move about to be made in it. Does nothing by default.
     */
    protected void cellOccupied(GameState state, Cell cell) {
    }

    /**
     * Whether this player's moves depend on the iteration order of {@link #getEmptyCellsNearOccupied()}, as for
     * players that take the first suitable cell. If not, the cells are kept in a structure that is cheaper to update
     * and to pick from by index, and whose iteration order differs.
     */
    protected boolean dependsOnNearbyCellOrder() {
        return true;
    }

}
