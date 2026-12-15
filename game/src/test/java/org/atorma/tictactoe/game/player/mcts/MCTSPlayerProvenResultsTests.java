package org.atorma.tictactoe.game.player.mcts;

import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("FastTests")
public class MCTSPlayerProvenResultsTests {

    /** 10x10, connect 5, X to move: X has an open three and wins by making an open four. */
    private static GameState xWinsInTwo() {
        Piece[][] board = new Piece[10][10];
        board[4][3] = board[4][4] = board[4][5] = Piece.X;
        board[6][3] = board[6][4] = board[8][8] = Piece.O;
        return GameState.builder().setConnectHowMany(5).setBoard(board).setNextPlayer(Piece.X).build();
    }

    /** 3x3, connect 3, X to move: O wins at (0, 2) and at (2, 0), and X can take only one of them. */
    private static GameState lostForX() {
        Piece X = Piece.X, O = Piece.O;
        Piece[][] board = {
                {O, O, null},
                {O, X, X},
                {null, X, O}};
        return GameState.builder().setConnectHowMany(3).setBoard(board).setNextPlayer(X).build();
    }

    private static MCTSPlayer player(long thinkMillis, boolean useProvenResults) {
        MCTSParameters params = new MCTSParameters();
        params.simulationStrategy = MCTSParameters.SimulationStrategy.RANDOM_NEARBY;
        params.gamesPerRollout = 5;
        params.numPlanningThreads = 4;
        params.maxThinkTimeMillis = thinkMillis;
        params.useProvenResults = useProvenResults;
        MCTSPlayer player = new MCTSPlayer(params);
        player.setPiece(Piece.X);
        return player;
    }

    @Test
    public void stops_planning_and_plays_the_move_when_a_win_is_proven() {
        MCTSPlayer player = player(20_000, true);

        Cell move = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> player.move(xWinsInTwo(), new Cell(8, 8)));

        assertTrue(Set.of(new Cell(4, 2), new Cell(4, 6)).contains(move), move.toString());
        assertEquals(Piece.X, player.getLastMove().getProvenWinner());
    }

    @Test
    public void plays_proven_win_to_the_end_without_planning_again() {
        MCTSPlayer player = player(20_000, true);
        GameState state = xWinsInTwo();
        Cell move = player.move(state, new Cell(8, 8));
        state.update(move);
        Cell block = move.equals(new Cell(4, 2)) ? new Cell(4, 1) : new Cell(4, 7);
        state.update(block);

        GameState afterBlock = state;
        Cell winningMove = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> player.move(afterBlock, block));

        state.update(winningMove);
        assertEquals(Piece.X, state.getWinner());
    }

    @Test
    public void stops_planning_and_plays_some_move_when_every_move_is_proven_to_lose() {
        MCTSPlayer player = player(20_000, true);

        Cell move = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> player.move(lostForX(), new Cell(0, 0)));

        assertTrue(Set.of(new Cell(0, 2), new Cell(2, 0)).contains(move), move.toString());
        assertEquals(Piece.O, player.getLastMove().getProvenWinner());
    }

    @Test
    public void uses_the_whole_think_time_when_proven_results_are_not_used() {
        MCTSPlayer player = player(400, false);

        long start = System.currentTimeMillis();
        Cell move = player.move(xWinsInTwo(), new Cell(8, 8));
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(elapsed >= 400, "elapsed " + elapsed);
        assertTrue(Set.of(new Cell(4, 2), new Cell(4, 6)).contains(move), move.toString()); // the only mandatory move
    }
}
