package org.atorma.tictactoe.game.player.mcts;

import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plans one move with many threads and checks that the search tree is consistent afterwards:
 * no move expanded twice or lost, and every simulated game recorded.
 */
@Tag("FastTests")
public class MCTSPlayerConcurrencyTests {

    @Test
    public void tree_is_consistent_after_planning_with_many_threads_when_nodes_have_fewer_moves_than_threads() {
        // Six empty cells and no way to win, so the whole game tree is searched. Threads often find that
        // other threads are creating the nodes of all the remaining moves of a node.
        Piece X = Piece.X, O = Piece.O;
        Piece[][] board = {
                {X, O, X, O},
                {O, X, O, X},
                {X, O, null, null},
                {null, null, null, null}};
        GameState state = GameState.builder().setConnectHowMany(5).setBoard(board).setNextPlayer(X).build();
        planAndCheckTree(state, Cell.of(2, 1), MCTSParameters.SimulationStrategy.UNIFORM_RANDOM, 1);
    }

    @Test
    public void tree_is_consistent_after_planning_with_many_threads_on_a_larger_board() {
        Piece[][] board = new Piece[9][9];
        board[4][4] = Piece.X;
        board[4][5] = Piece.O;
        board[3][4] = Piece.X;
        board[5][3] = Piece.O;
        GameState state = GameState.builder().setConnectHowMany(5).setBoard(board).setNextPlayer(Piece.X).build();
        planAndCheckTree(state, Cell.of(5, 3), MCTSParameters.SimulationStrategy.RANDOM_NEARBY, 2);
    }

    private void planAndCheckTree(GameState state, Cell lastMove, MCTSParameters.SimulationStrategy strategy, int gamesPerRollout) {
        CountingScheme scheme = new CountingScheme();
        MCTSParameters params = new MCTSParameters();
        params.simulationStrategy = strategy;
        params.numPlanningThreads = 8;
        params.gamesPerRollout = gamesPerRollout;
        params.maxThinkTimeMillis = 200;
        params.maxRolloutsNum = 5000; // keeps the tree small enough to check quickly
        params.rewardScheme = scheme;
        params.pruneSiblings = false;
        params.pruneParent = false;
        MCTSPlayer player = new MCTSPlayer(params);
        player.setPiece(Piece.X);

        // A thread spinning in selection while holding the lock would hang here
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> player.move(state, lastMove));

        MoveNode root = player.getLastMove().getRoot();
        assertTrue(scheme.games.get() > 0);
        assertEquals(scheme.games.get(), root.getNumPlays());
        checkTree(root);
    }

    private static void checkTree(MoveNode root) {
        List<MoveNode> nodes = new ArrayList<>();
        List<MoveNode> queue = new ArrayList<>(List.of(root));
        while (!queue.isEmpty()) {
            MoveNode node = queue.removeLast();
            nodes.add(node);
            queue.addAll(node.getChildren());
        }

        for (MoveNode node : nodes) {
            GameState state = node.getGameState();
            long childPlays = 0;
            for (MoveNode child : node.getChildren()) {
                assertSame(node, child.getParent());
                assertSame(root, child.getRoot());
                GameState expected = state.next(child.getMove());
                assertEquals(expected.getStringRepresentation(), child.getGameState().getStringRepresentation());
                assertEquals(expected.getNextPlayer(), child.getNextPlayer());
                assertEquals(expected.isAtEnd(), child.isEndState());
                childPlays += child.getNumPlays();
            }
            assertTrue(node.getNumPlays() >= childPlays, "plays of " + node + " < sum over children");

            // Expanding the rest of the moves shows that children and unexpanded moves together are
            // exactly the allowed moves that pass the filter, each once
            node.expandAll();
            List<Cell> moves = node.getChildren().stream().map(MoveNode::getMove).toList();
            Set<Cell> allowed = new HashSet<>();
            for (Cell move : state.getAllowedMoves()) {
                if (root.getMoveFilter().isAllowed(state, move)) {
                    allowed.add(move);
                }
            }
            assertEquals(moves.size(), new HashSet<>(moves).size(), "duplicate moves at " + node);
            assertEquals(allowed, new HashSet<>(moves), "moves at " + node);
        }
    }

    /** Counts simulated games: the reward of X is asked once per game. */
    private static class CountingScheme implements RewardScheme {
        private final WinLossDrawScheme delegate = new WinLossDrawScheme();
        private final AtomicLong games = new AtomicLong();

        @Override
        public double getReward(Piece player, GameState gameState) {
            if (player == Piece.X) {
                games.incrementAndGet();
            }
            return delegate.getReward(player, gameState);
        }

        @Override
        public double getExplorationBonus(Piece player, MoveNode candidate) {
            return delegate.getExplorationBonus(player, candidate);
        }
    }
}
