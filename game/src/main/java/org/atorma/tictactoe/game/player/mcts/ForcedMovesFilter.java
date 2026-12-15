package org.atorma.tictactoe.game.player.mcts;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.atorma.tictactoe.game.player.naive.MandatoryMoves;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;

import java.util.List;
import java.util.Set;

/**
 * Narrows the moves that a node is expanded with to the forced moves of its state, when there are any
 * (see {@link MandatoryMoves#findForced}): the search then does not spend simulations on moves that
 * e.g. leave the opponent's win in one unblocked.
 * <p>
 * The forced moves are looked for among the moves the wrapped filter lets through. Which single moves
 * are allowed is still decided by the wrapped filter alone, so a move that ignores a forced one remains
 * a legal move for an opponent to play.
 * <p>
 * The wrapped filter must let through every empty cell next to an occupied one. Then the forced moves
 * are {@link #isExhaustive exhaustive}: a win, all the blocks of a win, or a move that wins next turn.
 */
public class ForcedMovesFilter implements MoveFilter {
    @JsonProperty("filter")
    private final MoveFilter filter;

    @JsonCreator
    public ForcedMovesFilter(@JsonProperty("filter") MoveFilter filter) {
        this.filter = filter;
    }

    @Override
    public boolean isAllowed(GameState gameState, Cell move) {
        return filter.isAllowed(gameState, move);
    }

    @Override
    public List<Cell> getMovesToExpand(GameState gameState) {
        List<Cell> moves = filter.getMovesToExpand(gameState);
        if (moves.isEmpty() || gameState.isAtEnd()) {
            return moves;
        }
        Set<Cell> forced = MandatoryMoves.findForced(gameState, gameState.getNextPlayer(), moves);
        if (!forced.isEmpty()) {
            moves.retainAll(forced); // keeps the order of the moves
        }
        return moves;
    }

    @Override
    public boolean isExhaustive(GameState gameState) {
        if (gameState.isAtEnd()) {
            return true;
        }
        List<Cell> moves = filter.getMovesToExpand(gameState);
        if (!moves.isEmpty() && !MandatoryMoves.findForced(gameState, gameState.getNextPlayer(), moves).isEmpty()) {
            return true;
        }
        return filter.isExhaustive(gameState);
    }
}
