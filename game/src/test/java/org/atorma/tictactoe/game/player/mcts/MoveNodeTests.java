package org.atorma.tictactoe.game.player.mcts;

import org.atorma.tictactoe.game.Utils;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("FastTests")
public class MoveNodeTests {

    @Test
    public void find_move_returns_correct_move_even_if_node_not_expanded_yet() {
        GameState startingState = GameState.builder().setConnectHowMany(3).setBoard(new Piece[3][3]).setNextPlayer(Piece.X).build();
        MoveNode root = new MoveNode(startingState, null, new WinLossDrawScheme());
        assertTrue(root.getChildren().isEmpty());

        Cell position = new Cell(0, 0);
        MoveNode child = root.findMoveTo(position);
        assertEquals(position, child.getMove());
    }

    @Test
    public void when_root_node_is_end_state_then_no_allowed_moves() {
        Piece[][] alreadyAtEndBoard = new Piece[3][3];
        alreadyAtEndBoard[0][0] = Piece.X;
        alreadyAtEndBoard[1][1] = Piece.X;
        alreadyAtEndBoard[2][2] = Piece.X;
        alreadyAtEndBoard[0][1] = Piece.O;
        alreadyAtEndBoard[0][2] = Piece.O;

        GameState alreadyAtEndState = GameState.builder().setConnectHowMany(3).setBoard(alreadyAtEndBoard).setNextPlayer(Piece.O).build();
        alreadyAtEndState.print();

        MoveNode root = new MoveNode(alreadyAtEndState, null, new WinLossDrawScheme());
        root.expandAll();
        assertTrue(root.getChildren().isEmpty());
    }

    @Test
    public void when_child_node_is_end_state_then_no_allowed_moves() {
        Piece[][] almostAtEndBoard = new Piece[3][3];
        almostAtEndBoard[1][1] = Piece.X;
        almostAtEndBoard[2][2] = Piece.X;
        almostAtEndBoard[0][1] = Piece.O;
        almostAtEndBoard[0][2] = Piece.O;

        GameState nearlyEndState = GameState.builder().setConnectHowMany(3).setBoard(almostAtEndBoard).setNextPlayer(Piece.X).build();
        nearlyEndState.print();

        MoveNode root = new MoveNode(nearlyEndState, null, new WinLossDrawScheme());
        root.expandAll();
        MoveNode endStateNode = root.findMoveTo(new Cell(0, 0));
        GameState endState = nearlyEndState.next(endStateNode.getMove());
        endState.print();
        assertTrue(endState.isAtEnd());
        assertTrue(endState.getAllowedMoves().isEmpty());
        endStateNode.expandAll();
        assertTrue(endStateNode.getChildren().isEmpty());
    }

    @Test
    public void expand_random_in_allowed_set_returns_allowed_move_in_set_and_adds_it_as_child_node() {
        var board = new Piece[][] {
                {null, null, null, null, null, null, null},
                {null, null, null, null, null, null, null},
                {null, null, null, null, null, null, null},
                {null, null, null, Piece.X, null, null, null},
                {null, null, null, null, null, null, null},
                {null, null, null, Piece.O, null, null, null},
                {null, null, null, null, null, null, null},
        };

        Set<Cell> allowedNextMoves = new HashSet<>(Arrays.asList(
                new Cell(2, 2),
                new Cell(2, 3),
                new Cell(2, 4),
                new Cell(3, 2),
                new Cell(3, 4),
                new Cell(4, 2),
                new Cell(4, 3),
                new Cell(4, 4),
                new Cell(5, 2),
                new Cell(5, 4),
                new Cell(6, 2),
                new Cell(6, 3),
                new Cell(6, 4)
        ));

        GameState state = GameState.builder()
                .setConnectHowMany(3)
                .setBoard(board)
                .setNextPlayer(Piece.X)
                .build();
        MoveNode root = new MoveNode(state, new Cell(5, 3), new WinLossDrawScheme(), new NearbyMovesFilter(1));
        assertTrue(root.getChildren().isEmpty());
        assertFalse(root.isFullyExpanded());

        for (var i = 1; i <= allowedNextMoves.size(); i++) {
            var child = root.expandRandom();
            assertTrue(allowedNextMoves.contains(child.getMove()));
            assertTrue(root.getChildren().contains(child));
            assertEquals(i == allowedNextMoves.size(), root.isFullyExpanded());
        }

        var child = root.getBestExploratoryMoves().getFirst();
        var grandChild = child.expandRandom();
        assertTrue(Cell.getDistance(grandChild.getMove(), child.getMove()) == 1 ||
                Cell.getDistance(grandChild.getMove(), new Cell(3, 3)) == 1 ||
                Cell.getDistance(grandChild.getMove(), new Cell(5, 3)) == 1);
    }

    @Test
    public void when_board_is_empty_and_nearby_move_filter_used_then_xxx() {
        GameState state = GameState.builder()
                .setConnectHowMany(3)
                .setBoard(new Piece[3][3])
                .setNextPlayer(Piece.X)
                .build();
        MoveNode root = new MoveNode(state, null, new WinLossDrawScheme(), new NearbyMovesFilter(1));
        assertTrue(root.getChildren().isEmpty());
        assertFalse(root.isFullyExpanded());
        root.expandRandom();
    }

    @Test
    public void propagate_results_using_win_loss_draw_scheme() {
        GameState startingState = GameState.builder().setConnectHowMany(3).setBoard(new Piece[3][3]).setNextPlayer(Piece.X).build();
        MoveNode root = new MoveNode(startingState, null, new WinLossDrawScheme());
        root.expandAll();

        MoveNode child1 = root.getChildren().get(0);
        MoveNode child2 = root.getChildren().get(1);

        child1.expandAll();
        MoveNode grandChild1 = child1.getChildren().get(0);

        GameState crossWins = GameState.builder().setConnectHowMany(3).setBoard(new Piece[][]{
                {Piece.X, Piece.O, Piece.O},
                {Piece.O, Piece.X, Piece.O},
                {null, Piece.X, Piece.X}
        }).setNextPlayer(Piece.O).build();

        child1.propagateSimulatedResult(crossWins);

        assertEquals(1, root.getNumPlays());
        assertEquals(1, root.getWins(Piece.X));
        assertEquals(0, root.getWins(Piece.O));
        assertEquals(1, root.getExpectedReward(Piece.X), 0);
        assertEquals(-1, root.getExpectedReward(Piece.O), 0);

        assertEquals(1, child1.getNumPlays());
        assertEquals(1, child1.getWins(Piece.X));
        assertEquals(0, child1.getWins(Piece.O));
        assertEquals(1, child1.getExpectedReward(Piece.X), 0);
        assertEquals(-1, child1.getExpectedReward(Piece.O), 0);

        assertEquals(0, child2.getNumPlays());
        assertEquals(0, child2.getWins(Piece.X));
        assertEquals(0, child2.getWins(Piece.O));
        assertEquals(0, child2.getExpectedReward(Piece.O), 0);
        assertEquals(0, child2.getExpectedReward(Piece.X), 0);

        assertEquals(0, grandChild1.getNumPlays());
        assertEquals(0, grandChild1.getWins(Piece.X));
        assertEquals(0, grandChild1.getWins(Piece.O));
        assertEquals(0, grandChild1.getExpectedReward(Piece.X), 0);
        assertEquals(0, grandChild1.getExpectedReward(Piece.O), 0);


        grandChild1.propagateSimulatedResult(crossWins);

        assertEquals(2, root.getNumPlays());
        assertEquals(2, root.getWins(Piece.X));
        assertEquals(0, root.getWins(Piece.O));
        assertEquals(1, root.getExpectedReward(Piece.X), 0);
        assertEquals(-1, root.getExpectedReward(Piece.O), 0);

        assertEquals(2, child1.getNumPlays());
        assertEquals(2, child1.getWins(Piece.X));
        assertEquals(0, child1.getWins(Piece.O));
        assertEquals(1, child1.getExpectedReward(Piece.X), 0);
        assertEquals(-1, child1.getExpectedReward(Piece.O), 0);

        assertEquals(0, child2.getNumPlays());
        assertEquals(0, child2.getWins(Piece.X));
        assertEquals(0, child2.getWins(Piece.O));
        assertEquals(0, child2.getExpectedReward(Piece.X), 0);
        assertEquals(0, child2.getExpectedReward(Piece.O), 0);

        assertEquals(1, grandChild1.getNumPlays());
        assertEquals(1, grandChild1.getWins(Piece.X));
        assertEquals(0, grandChild1.getWins(Piece.O));
        assertEquals(1, grandChild1.getExpectedReward(Piece.X), 0);
        assertEquals(-1, grandChild1.getExpectedReward(Piece.O), 0);


        GameState roundWins = GameState.builder().setConnectHowMany(3).setBoard(new Piece[][]{
                {Piece.X, Piece.X, Piece.O},
                {Piece.O, Piece.O, Piece.O},
                {null, Piece.X, Piece.X}
        }).setNextPlayer(Piece.X).build();

        child2.propagateSimulatedResult(roundWins);

        assertEquals(3, root.getNumPlays());
        assertEquals(2, root.getWins(Piece.X));
        assertEquals(1, root.getWins(Piece.O));
        assertEquals(0.33333, root.getExpectedReward(Piece.X), 0.01);
        assertEquals(-0.3333, root.getExpectedReward(Piece.O), 0.01);

        assertEquals(2, child1.getNumPlays());
        assertEquals(2, child1.getWins(Piece.X));
        assertEquals(0, child1.getWins(Piece.O));
        assertEquals(1, child1.getExpectedReward(Piece.X), 0);
        assertEquals(-1, child1.getExpectedReward(Piece.O), 0);

        assertEquals(1, child2.getNumPlays());
        assertEquals(0, child2.getWins(Piece.X));
        assertEquals(1, child2.getWins(Piece.O));
        assertEquals(-1, child2.getExpectedReward(Piece.X), 0);
        assertEquals(1, child2.getExpectedReward(Piece.O), 0);

        assertEquals(1, grandChild1.getNumPlays());
        assertEquals(1, grandChild1.getWins(Piece.X));
        assertEquals(0, grandChild1.getWins(Piece.O));
        assertEquals(1, grandChild1.getExpectedReward(Piece.X), 0);
        assertEquals(-1, grandChild1.getExpectedReward(Piece.O), 0);


        GameState tie = GameState.builder().setConnectHowMany(3).setBoard(new Piece[][]{
                {Piece.X, Piece.X, Piece.O},
                {Piece.O, Piece.O, Piece.X},
                {Piece.X, Piece.O, Piece.X}
        }).setNextPlayer(Piece.O).build();

        grandChild1.propagateSimulatedResult(tie);

        assertEquals(4, root.getNumPlays());
        assertEquals(2, root.getWins(Piece.X));
        assertEquals(1, root.getWins(Piece.O));

        assertEquals(3, child1.getNumPlays());
        assertEquals(2, child1.getWins(Piece.X));
        assertEquals(0, child1.getWins(Piece.O));

        assertEquals(1, child2.getNumPlays());
        assertEquals(0, child2.getWins(Piece.X));
        assertEquals(1, child2.getWins(Piece.O));


        assertEquals(1, grandChild1.getWins(Piece.X));
        assertEquals(0, grandChild1.getWins(Piece.O));
        assertEquals(2, grandChild1.getNumPlays());
    }

    @Test
    public void propagating_results_together_gives_same_statistics_as_propagating_them_one_by_one() {
        GameState crossWins = GameState.builder().setConnectHowMany(3).setBoard(new Piece[][]{
                {Piece.X, Piece.O, Piece.O},
                {Piece.O, Piece.X, Piece.O},
                {null, Piece.X, Piece.X}
        }).setNextPlayer(Piece.O).build();
        GameState roundWins = GameState.builder().setConnectHowMany(3).setBoard(new Piece[][]{
                {Piece.X, Piece.X, Piece.O},
                {Piece.O, Piece.O, Piece.O},
                {null, Piece.X, Piece.X}
        }).setNextPlayer(Piece.X).build();
        GameState tie = GameState.builder().setConnectHowMany(3).setBoard(new Piece[][]{
                {Piece.X, Piece.X, Piece.O},
                {Piece.O, Piece.O, Piece.X},
                {Piece.X, Piece.O, Piece.X}
        }).setNextPlayer(Piece.O).build();
        // A simulation can also stop before the game ends (time or turn limit)
        GameState unfinished = GameState.builder().setConnectHowMany(3).setBoard(new Piece[][]{
                {Piece.X, Piece.X, null},
                {null, Piece.O, null},
                {null, null, null}
        }).setNextPlayer(Piece.O).build();
        assertNull(tie.getWinner());
        assertTrue(tie.isAtEnd());
        assertNull(unfinished.getWinner());
        assertFalse(unfinished.isAtEnd());

        List<GameState> endStates = List.of(crossWins, tie, crossWins, roundWins, unfinished, crossWins, tie);
        int xWins = 3, oWins = 1;

        // The sequence length scheme also rewards games that end without a winner
        for (RewardScheme scheme : List.of(new WinLossDrawScheme(), new SequenceLengthDifferenceScheme(3))) {
            GameState startingState = GameState.builder().setConnectHowMany(3).setBoard(new Piece[3][3]).setNextPlayer(Piece.X).build();

            MoveNode oneByOneRoot = new MoveNode(startingState, null, scheme);
            MoveNode oneByOneChild = oneByOneRoot.findMoveTo(new Cell(1, 1));
            MoveNode oneByOneGrandChild = oneByOneChild.findMoveTo(new Cell(0, 0));
            MoveNode oneByOneSibling = oneByOneRoot.findMoveTo(new Cell(0, 1));
            for (GameState endState : endStates) {
                oneByOneGrandChild.propagateSimulatedResult(endState);
            }

            MoveNode togetherRoot = new MoveNode(startingState, null, scheme);
            MoveNode togetherChild = togetherRoot.findMoveTo(new Cell(1, 1));
            MoveNode togetherGrandChild = togetherChild.findMoveTo(new Cell(0, 0));
            MoveNode togetherSibling = togetherRoot.findMoveTo(new Cell(0, 1));
            MoveNode.SimulationResults results = togetherGrandChild.newSimulationResults();
            endStates.forEach(results::add);
            togetherGrandChild.propagateSimulatedResults(results);

            double xRewardSum = endStates.stream().mapToDouble(s -> scheme.getReward(Piece.X, s)).sum();
            double oRewardSum = endStates.stream().mapToDouble(s -> scheme.getReward(Piece.O, s)).sum();

            List<MoveNode> oneByOnePath = List.of(oneByOneRoot, oneByOneChild, oneByOneGrandChild);
            List<MoveNode> togetherPath = List.of(togetherRoot, togetherChild, togetherGrandChild);
            for (int i = 0; i < oneByOnePath.size(); i++) {
                for (MoveNode node : List.of(oneByOnePath.get(i), togetherPath.get(i))) {
                    assertEquals(endStates.size(), node.getNumPlays());
                    assertEquals(xWins, node.getWins(Piece.X));
                    assertEquals(oWins, node.getWins(Piece.O));
                    assertEquals(xRewardSum / endStates.size(), node.getExpectedReward(Piece.X), 0);
                    assertEquals(oRewardSum / endStates.size(), node.getExpectedReward(Piece.O), 0);
                }
            }
            for (MoveNode sibling : List.of(oneByOneSibling, togetherSibling)) {
                assertEquals(0, sibling.getNumPlays());
                assertEquals(0, sibling.getWins(Piece.X));
                assertEquals(0, sibling.getWins(Piece.O));
                assertEquals(0, sibling.getExpectedReward(Piece.X), 0);
                assertEquals(0, sibling.getExpectedReward(Piece.O), 0);
            }

            if (scheme instanceof WinLossDrawScheme) {
                assertEquals(3 - 1, xRewardSum, 0);
                assertEquals(1 - 3, oRewardSum, 0);
            } else {
                assertEquals(1, scheme.getReward(Piece.X, unfinished), 0);
                assertEquals(-1, scheme.getReward(Piece.O, unfinished), 0);
            }
        }
    }

    @Test
    public void getBestMove_and_getExploratoryMove_return_some_move_when_no_visits_to_next_moves() {
        GameState emptyBoardCrossStarts = GameState.builder().setConnectHowMany(3).setBoard(new Piece[3][3]).setNextPlayer(Piece.X).build();
        MoveNode root = new MoveNode(emptyBoardCrossStarts, null, new WinLossDrawScheme());
        root.expandAll();

        MoveNode nextMove = root.getBestMoves().get(0);
        assertNotNull(nextMove);
        assertTrue(emptyBoardCrossStarts.getAllowedMoves().contains(nextMove.getMove()));

        nextMove = root.getBestExploratoryMoves().get(0);
        assertNotNull(nextMove);
        assertTrue(emptyBoardCrossStarts.getAllowedMoves().contains(nextMove.getMove()));
    }

    @Test
    public void getBestMove_returns_move_with_highest_expected_value() {
        GameState emptyBoardCrossStarts = GameState.builder().setConnectHowMany(3).setBoard(new Piece[3][3]).setNextPlayer(Piece.X).build();
        MoveNode root = new MoveNode(emptyBoardCrossStarts, null, new WinLossDrawScheme());

        root.expandAll();
        MoveNode crossWinsMove = root.getChildren().get(0);
        MoveNode roundWinsMove = root.getChildren().get(1);

        // Assume these are results of two simulations

        GameState crossWinsState = GameState.builder().setConnectHowMany(3).setBoard(new Piece[][]{
                {Piece.X, Piece.O, Piece.O},
                {Piece.O, Piece.X, Piece.O},
                {null, Piece.X, Piece.X}
        }).setNextPlayer(Piece.O).build();
        GameState roundWinsState = GameState.builder().setConnectHowMany(3).setBoard(new Piece[][]{
                {Piece.X, Piece.X, Piece.O},
                {Piece.O, Piece.O, Piece.O},
                {null, Piece.X, Piece.X}
        }).setNextPlayer(Piece.X).build();

        crossWinsMove.propagateSimulatedResult(crossWinsState);
        roundWinsMove.propagateSimulatedResult(roundWinsState);

        MoveNode nextMove = root.getBestMoves().get(0);
        assertEquals(crossWinsMove, nextMove);
    }

    @Test
    public void prune_other_branches_on_path_to_root() {
        GameState startingState = GameState.builder().setConnectHowMany(3).setBoard(new Piece[3][3]).setNextPlayer(Piece.X).build();
        MoveNode root = new MoveNode(startingState, null, new WinLossDrawScheme());
        root.expandAll();
        root.getChildren().forEach(c -> {
            c.expandAll();
            c.getChildren().forEach(MoveNode::expandAll);
        });

        MoveNode someChild = Utils.pickRandom(root.getChildren());
        MoveNode someGrandChild = Utils.pickRandom(someChild.getChildren());
        MoveNode someGrandGrandChild = Utils.pickRandom(someGrandChild.getChildren());
        someGrandGrandChild.expandAll();

        someGrandGrandChild.pruneOtherBranchesOnPathToRoot();

        assertEquals(Arrays.asList(someChild), root.getChildren());
        assertEquals(Arrays.asList(someGrandChild), someChild.getChildren());
        assertEquals(Arrays.asList(someGrandGrandChild), someGrandChild.getChildren());
        assertTrue(someGrandGrandChild.getChildren().size() > 1);
    }

    @Test
    public void make_node_the_root_node() {
        GameState startingState = GameState.builder().setConnectHowMany(3).setBoard(new Piece[3][3]).setNextPlayer(Piece.X).build();
        MoveNode root = new MoveNode(startingState, null, new WinLossDrawScheme());
        root.expandAll();
        MoveNode someChild = Utils.pickRandom(root.getChildren());

        someChild.makeRoot();
        assertNull(someChild.getParent());

        someChild.expandAll();
        assertTrue(someChild.getChildren().size() > 1);
    }

    @Test
    public void prune_descendant_levels() {
        GameState startingState = GameState.builder().setConnectHowMany(3).setBoard(new Piece[3][3]).setNextPlayer(Piece.X).build();
        MoveNode root = new MoveNode(startingState, null, new WinLossDrawScheme());
        root.expandAll();
        root.getChildren().forEach(child -> {
            child.expandAll();
            child.getChildren().forEach(grandChild -> grandChild.expandAll());
        });
        int rootNumChildren = root.getChildren().size();

        assertTrue(root.isFullyExpanded());
        MoveNode someChild = Utils.pickRandom(root.getChildren());
        assertTrue(someChild.isFullyExpanded());

        // This should do nothing because we have only two levels expanded
        root.pruneDescendantLevelsGreaterThan(100);
        assertTrue(root.isFullyExpanded());
        someChild = Utils.pickRandom(root.getChildren());
        assertTrue(someChild.isFullyExpanded());

        // This should leave only the child nodes but prune grandchildren
        root.pruneDescendantLevelsGreaterThan(1);
        assertTrue(root.isFullyExpanded());
        someChild = Utils.pickRandom(root.getChildren());
        assertFalse(someChild.isFullyExpanded());
        assertTrue(someChild.getChildren().isEmpty());

        // This should prune all descendants
        root.pruneDescendantLevelsGreaterThan(0);
        assertFalse(root.isFullyExpanded());
        assertTrue(root.getChildren().isEmpty());

        // Expand again
        root.expandAll();
        assertEquals(rootNumChildren, root.getChildren().size());
        assertTrue(root.isFullyExpanded());
    }

    private static GameState connect5(Piece nextPlayer, int[][] xs, int[][] os) {
        Piece[][] board = new Piece[10][10];
        for (int[] x : xs) board[x[0]][x[1]] = Piece.X;
        for (int[] o : os) board[o[0]][o[1]] = Piece.O;
        return GameState.builder().setConnectHowMany(5).setBoard(board).setNextPlayer(nextPlayer).build();
    }

    private static Set<Cell> expandAllAndGetMoves(MoveNode node) {
        node.expandAll();
        Set<Cell> moves = new HashSet<>();
        node.getChildren().forEach(child -> moves.add(child.getMove()));
        return moves;
    }

    private static final MoveFilter FORCED_NEARBY = new ForcedMovesFilter(new NearbyMovesFilter(1));

    @Test
    public void forced_moves_filter_expands_only_a_winning_move() {
        // X has four in a row with both ends free, O has four too
        GameState state = connect5(Piece.X,
                new int[][] {{4, 3}, {4, 4}, {4, 5}, {4, 6}},
                new int[][] {{6, 3}, {6, 4}, {6, 5}, {6, 6}});
        MoveNode root = new MoveNode(state, null, new WinLossDrawScheme(), FORCED_NEARBY);

        Set<Cell> moves = expandAllAndGetMoves(root);

        assertEquals(1, moves.size());
        Cell move = moves.iterator().next();
        assertTrue(move.equals(new Cell(4, 2)) || move.equals(new Cell(4, 7)), move.toString());
        assertTrue(root.getChildren().get(0).isEndState());
    }

    @Test
    public void forced_moves_filter_expands_only_blocks_of_opponents_win_in_one() {
        // O has four in a row with both ends free, X cannot win at once
        GameState state = connect5(Piece.X,
                new int[][] {{4, 3}, {4, 4}, {4, 5}, {2, 2}},
                new int[][] {{6, 3}, {6, 4}, {6, 5}, {6, 6}});
        MoveNode root = new MoveNode(state, null, new WinLossDrawScheme(), FORCED_NEARBY);

        assertEquals(Set.of(new Cell(6, 2), new Cell(6, 7)), expandAllAndGetMoves(root));
    }

    @Test
    public void forced_moves_filter_expands_only_a_move_that_wins_on_next_turn() {
        // X has three in a row with two free cells at both ends, O has no four
        GameState state = connect5(Piece.X,
                new int[][] {{4, 3}, {4, 4}, {4, 5}},
                new int[][] {{6, 3}, {6, 4}, {8, 8}});
        MoveNode root = new MoveNode(state, null, new WinLossDrawScheme(), FORCED_NEARBY);

        Set<Cell> moves = expandAllAndGetMoves(root);

        assertEquals(1, moves.size());
        Cell move = moves.iterator().next();
        assertTrue(move.equals(new Cell(4, 2)) || move.equals(new Cell(4, 6)), move.toString());
    }

    @Test
    public void forced_moves_filter_does_not_restrict_to_blocks_of_opponents_open_three() {
        // O threatens to make an open four, which X may also answer with a counter-threat
        GameState state = connect5(Piece.X,
                new int[][] {{4, 3}, {4, 4}, {1, 8}},
                new int[][] {{6, 3}, {6, 4}, {6, 5}});
        MoveFilter nearby = new NearbyMovesFilter(1);

        Set<Cell> restricted = expandAllAndGetMoves(new MoveNode(state, null, new WinLossDrawScheme(), FORCED_NEARBY));
        Set<Cell> unrestricted = expandAllAndGetMoves(new MoveNode(state, null, new WinLossDrawScheme(), nearby));

        assertEquals(unrestricted, restricted);
        assertTrue(restricted.size() > 10);
    }

    @Test
    public void forced_moves_filter_applies_to_child_nodes_and_same_moves_without_filter_are_unrestricted() {
        // O makes an open four, after which X must block one of its ends
        GameState state = connect5(Piece.O,
                new int[][] {{4, 3}, {4, 4}, {2, 2}},
                new int[][] {{6, 3}, {6, 4}, {6, 5}});
        Cell makesOpenFour = new Cell(6, 6);

        MoveNode child = new MoveNode(state, null, new WinLossDrawScheme(), FORCED_NEARBY).findMoveTo(makesOpenFour);
        assertEquals(Set.of(new Cell(6, 2), new Cell(6, 7)), expandAllAndGetMoves(child));

        MoveNode unrestrictedChild = new MoveNode(state, null, new WinLossDrawScheme(), new NearbyMovesFilter(1)).findMoveTo(makesOpenFour);
        assertTrue(expandAllAndGetMoves(unrestrictedChild).size() > 10);
    }

    @Test
    public void find_move_returns_a_move_that_ignores_forced_moves() {
        GameState state = connect5(Piece.X,
                new int[][] {{4, 3}, {4, 4}, {4, 5}, {2, 2}},
                new int[][] {{6, 3}, {6, 4}, {6, 5}, {6, 6}});
        MoveNode root = new MoveNode(state, null, new WinLossDrawScheme(), FORCED_NEARBY);
        root.expandAll();

        Cell notABlock = new Cell(4, 6);
        MoveNode child = root.findMoveTo(notABlock);

        assertNotNull(child);
        assertEquals(notABlock, child.getMove());
        assertEquals(3, root.getChildren().size());
    }

    @Test
    public void forced_moves_are_the_same_after_restoring_tree_from_dto() {
        GameState state = connect5(Piece.X,
                new int[][] {{4, 3}, {4, 4}, {4, 5}, {2, 2}},
                new int[][] {{6, 3}, {6, 4}, {6, 5}, {6, 6}});
        MoveNode root = new MoveNode(state, null, new WinLossDrawScheme(), FORCED_NEARBY);
        MoveNode block = root.findMoveTo(new Cell(6, 2)); // one block expanded, the other not; O then wins at (6, 7)

        MoveNode restored = new MoveNode(root.toDTO());

        assertEquals(1, restored.getChildren().size());
        assertEquals(Set.of(new Cell(6, 2), new Cell(6, 7)), expandAllAndGetMoves(restored));
        MoveNode restoredBlock = restored.findMoveTo(new Cell(6, 2));
        assertEquals(Set.of(new Cell(6, 7)), expandAllAndGetMoves(restoredBlock));
        assertEquals(Set.of(new Cell(6, 7)), expandAllAndGetMoves(block));
    }

    @Test
    public void pruned_descendant_levels_are_expanded_again_with_the_filtered_moves() {
        GameState state = connect5(Piece.X,
                new int[][] {{4, 3}, {4, 4}, {4, 5}, {2, 2}},
                new int[][] {{6, 3}, {6, 4}, {6, 5}, {6, 6}});
        MoveNode root = new MoveNode(state, null, new WinLossDrawScheme(), FORCED_NEARBY);
        root.expandAll();

        root.pruneDescendantLevelsGreaterThan(0);

        assertEquals(Set.of(new Cell(6, 2), new Cell(6, 7)), expandAllAndGetMoves(root));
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

    @Test
    public void finished_game_is_proven_for_its_winner_and_so_is_the_move_that_allows_it() {
        MoveNode root = new MoveNode(lostForX(), null, new WinLossDrawScheme());
        assertNull(root.getProvenWinner());

        MoveNode xMove = root.findMoveTo(new Cell(0, 2));
        assertFalse(xMove.isProven());
        MoveNode oWins = xMove.findMoveTo(new Cell(2, 0));

        assertTrue(oWins.isEndState());
        assertEquals(Piece.O, oWins.getProvenWinner());
        assertEquals(Piece.O, xMove.getProvenWinner()); // O, to move, has a winning move
        assertSame(oWins, xMove.getProofMove());
        assertFalse(root.isProven()); // X's other move has not been looked at
    }

    @Test
    public void node_is_proven_lost_when_all_its_moves_are_proven_lost() {
        MoveNode root = new MoveNode(lostForX(), null, new WinLossDrawScheme());
        root.findMoveTo(new Cell(0, 2)).findMoveTo(new Cell(2, 0));
        assertFalse(root.isProven());

        MoveNode otherMove = root.findMoveTo(new Cell(2, 0));
        assertFalse(root.isProven());
        otherMove.findMoveTo(new Cell(0, 2));

        assertEquals(Piece.O, root.getProvenWinner());
        assertNotNull(root.getProofMove());
    }

    @Test
    public void node_is_not_proven_lost_when_filter_leaves_out_moves_that_are_not_known_to_lose() {
        // Only (0, 2) may be expanded for X: it loses, but that tells nothing about (2, 0)
        MoveFilter onlyOneMoveForX = (state, move) -> state.getNextPlayer() == Piece.O || move.equals(new Cell(0, 2));
        MoveNode root = new MoveNode(lostForX(), null, new WinLossDrawScheme(), onlyOneMoveForX);

        root.expandAll();
        assertEquals(1, root.getChildren().size());
        root.getChildren().get(0).expandAll();

        assertEquals(Piece.O, root.getChildren().get(0).getProvenWinner());
        assertTrue(root.isFullyExpanded());
        assertFalse(root.isProven());
    }

    @Test
    public void node_is_not_proven_lost_by_its_only_child_left_after_pruning_siblings() {
        MoveNode root = new MoveNode(lostForX(), null, new WinLossDrawScheme());
        root.expandAll();
        MoveNode played = root.findMoveTo(new Cell(0, 2));
        played.pruneOtherBranchesOnPathToRoot();

        played.expandAll();

        assertEquals(Piece.O, played.getProvenWinner());
        assertEquals(1, root.getChildren().size());
        assertFalse(root.isProven());
    }

    @Test
    public void open_four_is_proven_to_win_when_both_blocks_are_proven_to_lose() {
        // X makes an open four (the only move expanded), O must block one end, X wins at the other
        GameState state = connect5(Piece.X,
                new int[][] {{4, 3}, {4, 4}, {4, 5}},
                new int[][] {{6, 3}, {6, 4}, {8, 8}});
        MoveNode root = new MoveNode(state, null, new WinLossDrawScheme(), FORCED_NEARBY);
        root.expandAll();
        MoveNode openFour = root.getChildren().get(0);
        openFour.expandAll();
        assertEquals(2, openFour.getChildren().size());
        MoveNode block1 = openFour.getChildren().get(0);
        MoveNode block2 = openFour.getChildren().get(1);

        block1.expandAll();
        assertEquals(Piece.X, block1.getProvenWinner());
        assertFalse(openFour.isProven());
        assertFalse(root.isProven());

        block2.expandAll();
        assertEquals(Piece.X, block2.getProvenWinner());
        assertEquals(Piece.X, openFour.getProvenWinner()); // the blocks are all that O needs to consider
        assertEquals(Piece.X, root.getProvenWinner());
        assertSame(openFour, root.getProofMove());
    }

    @Test
    public void all_nearby_moves_losing_does_not_prove_a_loss_without_forced_moves() {
        // Same line of play, but without the forced moves filter
        GameState state = connect5(Piece.X,
                new int[][] {{4, 3}, {4, 4}, {4, 5}},
                new int[][] {{6, 3}, {6, 4}, {8, 8}});
        MoveNode root = new MoveNode(state, null, new WinLossDrawScheme(), new NearbyMovesFilter(1));
        MoveNode openFour = root.findMoveTo(new Cell(4, 6));
        openFour.expandAll();
        for (MoveNode reply : openFour.getChildren()) {
            reply.expandAll();
        }

        // Every nearby reply of O loses at once, but the nearby moves are not all the moves
        assertTrue(openFour.getChildren().stream().allMatch(reply -> reply.getProvenWinner() == Piece.X));
        assertFalse(openFour.isProven());
        assertFalse(root.isProven());
    }

    @Test
    public void unproven_exploratory_moves_leave_out_proven_moves_if_there_are_others() {
        MoveNode root = new MoveNode(lostForX(), null, new WinLossDrawScheme());
        MoveNode proven = root.findMoveTo(new Cell(0, 2));
        proven.findMoveTo(new Cell(2, 0));
        MoveNode unproven = root.findMoveTo(new Cell(2, 0));

        assertEquals(List.of(unproven), root.getBestUnprovenExploratoryMoves());

        unproven.findMoveTo(new Cell(0, 2));
        assertEquals(2, root.getBestUnprovenExploratoryMoves().size()); // all proven: same as without proofs
    }

    @Test
    public void proofs_are_the_same_after_restoring_tree_from_dto() {
        MoveNode root = new MoveNode(lostForX(), null, new WinLossDrawScheme());
        root.findMoveTo(new Cell(0, 2)).findMoveTo(new Cell(2, 0));
        root.findMoveTo(new Cell(2, 0)).findMoveTo(new Cell(0, 2));

        MoveNode restored = new MoveNode(root.toDTO());

        assertEquals(Piece.O, restored.getProvenWinner());
        MoveNode xMove = restored.findMoveTo(new Cell(0, 2));
        assertEquals(Piece.O, xMove.getProvenWinner());
        assertEquals(Piece.O, xMove.findMoveTo(new Cell(2, 0)).getProvenWinner());
        assertNotNull(restored.getProofMove());
    }

    @Test
    public void pruning_descendant_levels_removes_the_proofs_that_were_in_them() {
        MoveNode root = new MoveNode(lostForX(), null, new WinLossDrawScheme());
        root.findMoveTo(new Cell(0, 2)).findMoveTo(new Cell(2, 0));
        root.findMoveTo(new Cell(2, 0)).findMoveTo(new Cell(0, 2));
        assertTrue(root.isProven());

        root.pruneDescendantLevelsGreaterThan(1);

        assertFalse(root.isProven());
        assertTrue(root.getChildren().stream().noneMatch(MoveNode::isProven));
    }
}
