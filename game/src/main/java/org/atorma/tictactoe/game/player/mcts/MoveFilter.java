package org.atorma.tictactoe.game.player.mcts;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;

import java.util.ArrayList;
import java.util.List;

@JsonTypeInfo(use = JsonTypeInfo.Id.CLASS, property = "@class")
@FunctionalInterface
public interface MoveFilter {

    /**
     * A function that further restricts allowed moves in the game.
     * The implementation does not need to check basic game rules
     * but e.g. restrict moves near occupied cells.
     *
     * @param gameState The game's state
     * @param move A move
     * @return true if taking the move in the game's state is allowed
     */
    boolean isAllowed(GameState gameState, Cell move);

    /**
     * The moves a search tree node of the given state is expanded with: by default all the moves
     * of the game that are {@link #isAllowed allowed} by this filter, in the order of
     * {@link GameState#getAllowedMoves()}. Must depend on the state only, so that the moves can
     * be computed again when a tree is restored.
     *
     * @return a new mutable list
     */
    default List<Cell> getMovesToExpand(GameState gameState) {
        List<Cell> moves = new ArrayList<>();
        for (Cell move : gameState.getAllowedMoves()) {
            if (isAllowed(gameState, move)) {
                moves.add(move);
            }
        }
        return moves;
    }

}
