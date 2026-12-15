package org.atorma.tictactoe.game.player.mcts;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import org.atorma.tictactoe.game.Utils;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.ref.Reference;
import java.lang.ref.SoftReference;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * Node in Monte Carlo Tree Search.
 * <p/>
 * Stores
 * <ul>
 * <li>a move and the game state it lead to</li>
 * <li>expected total reward each player will receive if this move is chosen (based on simulations done by other components)</li>
 * </ul>
 */
public class MoveNode {
    private static final Logger LOGGER = LoggerFactory.getLogger(MoveNode.class);

    private final String id;

    private Reference<GameState> stateRef;
    private final Cell cell;
    private final Piece nextPlayer;
    private final boolean isEndState;

    private MoveNode parent;

    private final List<Cell> unexpandedMoves;
    private final List<MoveNode> children;

    private final Map<Piece, Integer> wins = new EnumMap<>(Piece.class);
    private final Map<Piece, Double> rewardSums = new EnumMap<>(Piece.class);
    private int numPlays = 0;

    // The side that wins from this node whatever the other side does, null if not known. Written only while
    // the tree is locked for selection; volatile so that the planning threads can poll it without the lock.
    private volatile Piece provenWinner;
    // True for a past move whose alternatives were pruned: its children no longer tell if all moves lose
    private boolean siblingsPruned;

    private MoveNode root;
    /* Stored in root only */
    private RewardScheme rewardScheme;
    private GameState rootState;
    private MoveFilter moveFilter;

    /**
     * Creates the root node of a game tree.
     *
     * @param gameState
     *  starting state
     * @param cell
     *  the move that lead to the starting state, or null if no move (empty board)
     * @param rewardScheme
     *  the reward scheme to use for scoring nodes
     * @param moveFilter
     *  a move filter
     */
    public MoveNode(GameState gameState, Cell cell, RewardScheme rewardScheme, MoveFilter moveFilter) {
        init();

        this.root = this;
        this.rewardScheme = rewardScheme;
        this.parent = null;
        this.rootState = gameState.getCopy();
        this.moveFilter = moveFilter;

        this.id = UUID.randomUUID().toString();
        this.cell = cell;
        this.isEndState = gameState.isAtEnd();
        this.provenWinner = gameState.getWinner();
        this.nextPlayer = gameState.getNextPlayer();
        this.children = new ArrayList<>();
        // sorted by rows then columns
        this.unexpandedMoves = moveFilter.getMovesToExpand(gameState);
    }

    public MoveNode(GameState gameState, Cell cell, RewardScheme rewardScheme) {
        this(gameState, cell, rewardScheme, new AllMovesAllowedFilter());
    }

    private MoveNode(MoveNode parent, Cell cell) {
        init();
        GameState myState = parent.getGameState().next(cell);
        this.parent = parent;
        this.root = parent.root;

        this.id = UUID.randomUUID().toString();
        this.cell = cell;
        this.isEndState = myState.isAtEnd();
        this.provenWinner = myState.getWinner();
        this.nextPlayer = myState.getNextPlayer();
        this.stateRef = new SoftReference<>(myState);
        this.children = new ArrayList<>();
        // sorted by rows then columns
        this.unexpandedMoves = getMoveFilter().getMovesToExpand(myState);
    }

    @JsonCreator
    public MoveNode(MCTSTreeDTO dto) {
        this(dto, dto.rootNodeId(), null, null);
    }

    private MoveNode(MCTSTreeDTO treeDTO, String nodeId, MoveNode parent, GameState parentState) {
        var isRoot = parent == null;

        var moveDTO = treeDTO.nodes().get(nodeId);

        this.id = nodeId;
        this.cell = moveDTO.cell();
        this.nextPlayer = moveDTO.nextPlayer();
        this.isEndState = moveDTO.isEndState();

        this.wins.putAll(moveDTO.wins());
        this.rewardSums.putAll(moveDTO.rewardSums());
        this.numPlays = moveDTO.numPlays();

        GameState myState;
        if (isRoot) {
            this.parent = null;
            this.root = this;
            this.rewardScheme = treeDTO.nodes().get(nodeId).rewardScheme();
            this.moveFilter = treeDTO.nodes().get(nodeId).moveFilter();
            this.rootState = treeDTO.nodes().get(nodeId).rootState();
            myState = this.rootState;
        } else {
            this.parent = parent;
            this.root = parent.root;
            this.rewardScheme = null;
            this.rootState = null;
            myState = parentState.next(this.cell);
            this.stateRef = new SoftReference<>(myState);
        }

        this.children = moveDTO.expandedChildren().stream()
                .map(childId -> new MoveNode(treeDTO, childId, this, myState))
                .collect(Collectors.toList());
        this.provenWinner = this.isEndState ? myState.getWinner() : moveDTO.provenWinner();
        this.unexpandedMoves = getMoveFilter().getMovesToExpand(myState);
        this.unexpandedMoves.removeIf(c -> this.children.stream().anyMatch(n -> n.cell.equals(c)));
    }

    @JsonValue
    public MCTSTreeDTO toDTO() {
        var movesToProcess = new LinkedList<MoveNode>();
        movesToProcess.add(this);
        var moveNodeDTOs = new HashMap<String, MoveNodeDTO>();

        while (!movesToProcess.isEmpty()) {
            var moveNode = movesToProcess.poll();
            moveNodeDTOs.put(moveNode.getId(), new MoveNodeDTO(
                    moveNode.cell,
                    moveNode.nextPlayer,
                    moveNode.isEndState,
                    moveNode.children.stream().map(c -> c.id).toList(),
                    moveNode.wins,
                    moveNode.rewardSums,
                    moveNode.numPlays,
                    moveNode.provenWinner,
                    moveNode.id.equals(this.id) ? this.root.rewardScheme : null,
                    moveNode.id.equals(this.id) ? this.root.moveFilter : null,
                    moveNode.id.equals(this.id) ? this.root.rootState : null
            ));
            movesToProcess.addAll(moveNode.children);
        }

        return new MCTSTreeDTO(this.id, moveNodeDTOs);
    }

    private void init() {
        this.wins.put(Piece.X, 0);
        this.wins.put(Piece.O, 0);
        this.rewardSums.put(Piece.X, (double) 0);
        this.rewardSums.put(Piece.O, (double) 0);
    }

    public String getId() {
        return id;
    }

    /**
     * @return
     *  the move that took the game in this state, null if this node represents
     *  an initial state. The move was made by the other player compared to {@link #getNextPlayer()}.
     */
    public Cell getMove() {
        return cell;
    }

    /**
     * @return
     *  the player who makes the move from this state
     */
    public Piece getNextPlayer() {
        return nextPlayer;
    }

    /**
     * @return
     *  whether this move is an end state of the game
     */
    public boolean isEndState() {
        return isEndState;
    }

    /**
     * Returns the state of the game after this move.
     *
     * @see #getMove()
     */
    public GameState getGameState() {
        if (rootState != null) {
            return rootState;
        }

        GameState state = this.stateRef.get();
        if (state == null) {
            state = reconstructState();
            this.stateRef = new SoftReference<>(state);
        }
        return state;
    }

    private GameState reconstructState() {
        List<MoveNode> path = getPathToRoot();
        Collections.reverse(path);
        GameState state = path.get(0).getGameState().getCopy();
        path.stream().skip(1).forEachOrdered(n -> state.update(n.getMove()));
        return state;
    }


    public MoveNode getRoot() {
        return root;
    }

    /** Returns the previous state/move. */
    public MoveNode getParent() {
        return parent;
    }

    /**
     * Returns the currently expanded next moves.
     *
     * @see #expandAll()
     * @see #expandRandom()
     */
    public List<MoveNode> getChildren() {
        return Collections.unmodifiableList(children);
    }

    public boolean isFullyExpanded() {
        return unexpandedMoves.isEmpty();
    }

    /**
     * Computes the next possible moves from this move and sets them as children of this node.
     * This can be a huge memory hog.
     */
    public void expandAll() {
        while (!isFullyExpanded()) {
            expand(0);
        }
    }

    /**
     * Expands this node by one random move and adds it as a child node.
     *
     * @return
     *  child node representing the added move, or null if no more moves to expand
     */
    public MoveNode expandRandom() {
        if (unexpandedMoves.isEmpty()) {
            return null;
        }
        return expand(ThreadLocalRandom.current().nextInt(unexpandedMoves.size()));
    }

    private MoveNode expand(int unexpandedIndex) {
        Cell move = unexpandedMoves.get(unexpandedIndex);
        unexpandedMoves.remove(unexpandedIndex);
        return addChild(move);
    }

    private MoveNode addChild(Cell move) {
        MoveNode child = new MoveNode(this, move);
        this.children.add(child);
        if (child.provenWinner != null) {
            child.propagateProof();
        }
        return child;
    }

    public MoveNode findMoveTo(Cell nextPosition) {
        // Already expanded?
        for (var node : children) {
            if (node.getMove().equals(nextPosition)) {
                return node;
            }
        }

        // Is it an unexpanded move, passing moveFilter?
        for (int i = 0; i < unexpandedMoves.size(); i++) {
            var move = unexpandedMoves.get(i);
            if (move.equals(nextPosition)) {
                return expand(i);
            }
        }

        // Maybe the opponent chose an unexpected move that is not
        // in unexpandedMoves?
        var optMove = getGameState().getAllowedMoves().stream()
                .filter(m -> m.equals(nextPosition))
                .findFirst();
        return optMove.map(this::addChild).orElse(null);
    }

    /**
     * Selects next moves that have the highest expected reward for the player
     * whose turn it is at this node.
     * <p>
     * Only considers the current children of this node, not unexpanded moves.
     * <p>
     * Use this after searching using {@link #getBestExploratoryMoves()} and running
     * simulations from them.
     *
     * @return
     *  the best moves candidates to play (all have equal expected reward)
     * @throws IllegalStateException
     *  if this node has no children (game at end or no children expanded)
     */
    public List<MoveNode> getBestMoves() throws IllegalStateException {
        if (children.isEmpty()) {
            throw new IllegalStateException("Node has no children");
        }

        return Utils.max(children, c -> c.getExpectedReward(this.nextPlayer));
    }

    /**
     * Selects the best moves to explore for the player whose turn it
     * is at this node.
     * <p>
     * Only considers the current children of this node, not unexpanded moves.
     * <p>
     * Ties are broken randomly.
     *
     * @return
     *  the best move candidates to explore (all have equal exploration score)
     * @throws IllegalStateException
     *  if this node has no children (game at end or no children expanded)
     */
    public List<MoveNode> getBestExploratoryMoves() throws IllegalStateException {
        if (children.isEmpty()) {
            throw new IllegalStateException("Node has no children");
        }

        return Utils.max(children, c -> c.getExplorationScore(this.nextPlayer));
    }

    /**
     * As {@link #getBestExploratoryMoves()}, but only among the children whose result is not proven,
     * if there are any: simulating more games from a proven move tells nothing new.
     */
    public List<MoveNode> getBestUnprovenExploratoryMoves() throws IllegalStateException {
        List<MoveNode> unproven = new ArrayList<>(children.size());
        for (MoveNode child : children) {
            if (child.provenWinner == null) {
                unproven.add(child);
            }
        }
        if (unproven.isEmpty()) {
            return getBestExploratoryMoves();
        }
        return Utils.max(unproven, c -> c.getExplorationScore(this.nextPlayer));
    }

    /**
     * The side that wins the game from this node whatever the other side does, or null if that is not known.
     * <p>
     * A win is proven by the rules of the game alone: a node where the game has ended with a winner is proven,
     * a node with a child proven for its side to move is proven for her, and a node whose every move is proven
     * for the other side is proven for the other side. The last rule is applied only when the node's moves are
     * {@link MoveFilter#isExhaustive exhaustive}, so that no defence is overlooked. Draws are not proven.
     */
    public Piece getProvenWinner() {
        return provenWinner;
    }

    public boolean isProven() {
        return provenWinner != null;
    }

    /**
     * A next move on a line that shows why this node is proven: a move that is proven for the winner.
     * Prefers a move that ends the game.
     *
     * @return null if this node is not proven, or the game has ended, or the children have been pruned
     */
    public MoveNode getProofMove() {
        Piece winner = provenWinner;
        MoveNode proofMove = null;
        for (MoveNode child : children) {
            if (child.provenWinner == winner && winner != null) {
                if (child.isEndState) {
                    return child;
                }
                if (proofMove == null) {
                    proofMove = child;
                }
            }
        }
        return proofMove;
    }

    /** Called when this node has become proven: proves its ancestors as far as that follows. */
    private void propagateProof() {
        MoveNode node = this.parent;
        while (node != null && node.provenWinner == null) {
            Piece winner = node.proofFromChildren();
            if (winner == null) {
                break;
            }
            node.provenWinner = winner;
            node = node.parent;
        }
    }

    private Piece proofFromChildren() {
        if (isEndState || children.isEmpty()) {
            return null;
        }
        boolean allMovesLose = true;
        for (MoveNode child : children) {
            if (child.provenWinner == nextPlayer) {
                return nextPlayer; // one winning move is enough
            }
            if (child.provenWinner == null) {
                allMovesLose = false;
            }
        }
        if (allMovesLose && unexpandedMoves.isEmpty() && !siblingsPruned
                && getMoveFilter().isExhaustive(getGameState())) {
            return nextPlayer.other();
        }
        return null;
    }

    public double getExplorationScore(Piece player) {
        return this.getExpectedReward(player) + root.rewardScheme.getExplorationBonus(player, this);
    }

    public double getExpectedReward(Piece player) {
        double n = this.getNumPlays();
        double R = this.rewardSums.get(player);
        double r = n > 0 ? R/n : R;
        return r;
    }

    public int getWins(Piece piece) {
        return wins.get(piece);
    }

    /** Returns the number of simulated game results starting from this node. */
    public int getNumPlays() {
        return numPlays;
    }

    /**
     * Records the result of a simulated game that started from this node
     * and ended at state endState.
     * <p/>
     * This updates the expected rewards of all the previous moves.
     */
    public void propagateSimulatedResult(GameState endState) {
        SimulationResults results = newSimulationResults();
        results.add(endState);
        propagateSimulatedResults(results);
    }

    /**
     * Returns an empty collection of results for games simulated from this node.
     */
    public SimulationResults newSimulationResults() {
        return new SimulationResults(root.rewardScheme);
    }

    /**
     * Records the results of several simulated games that started from this node,
     * updating the expected rewards of all the previous moves in one pass.
     */
    public void propagateSimulatedResults(SimulationResults results) {
        MoveNode current = this;
        while (current != null) {
            for (Piece piece : Piece.values()) {
                current.wins.put(piece, current.wins.get(piece) + results.wins.get(piece));
                current.rewardSums.put(piece, current.rewardSums.get(piece) + results.rewardSums.get(piece));
            }
            current.numPlays = current.numPlays + results.numPlays;

            current = current.parent;
        }
    }

    /**
     * Totals of simulated games, collected so that they can be propagated to the tree at once.
     * <p/>
     * Adding up rewards before propagating them gives the same sums as adding them to the
     * nodes one game at a time, as long as the rewards are whole numbers, as they are in
     * the reward schemes here.
     */
    public static class SimulationResults {
        private final RewardScheme rewardScheme;
        private final Map<Piece, Integer> wins = new EnumMap<>(Map.of(Piece.X, 0, Piece.O, 0));
        private final Map<Piece, Double> rewardSums = new EnumMap<>(Map.of(Piece.X, 0.0, Piece.O, 0.0));
        private int numPlays = 0;

        private SimulationResults(RewardScheme rewardScheme) {
            this.rewardScheme = rewardScheme;
        }

        /** Adds the result of a game that ended at state endState. */
        public void add(GameState endState) {
            Piece winner = endState.getWinner();
            if (winner != null) {
                wins.put(winner, wins.get(winner) + 1);
            }
            for (Piece piece : Piece.values()) {
                rewardSums.put(piece, rewardSums.get(piece) + rewardScheme.getReward(piece, endState));
            }
            numPlays++;
        }
    }

    public List<MoveNode> getPathToRoot() {
        ArrayList<MoveNode> pathToRoot = new ArrayList<>();
        MoveNode current = this;
        while (current != null) {
            pathToRoot.add(current);
            current = current.parent;
        }
        return pathToRoot;
    }

    /**
     * Makes this node the root node of the tree,
     * essentially pruning all the parent and sister
     * nodes of this node.
     */
    public void makeRoot() {
        this.rewardScheme = root.rewardScheme;
        this.moveFilter = root.moveFilter;
        this.rootState = getGameState();
        this.root = this;
        this.parent = null;
    }

    /**
     * Prunes this game tree so that there is only one branch from the root down to this node.
     * In other words, removes all alternative moves that could have been from the root state
     * until this node's state. You can replicate the past game by moving along the child node
     * path from the root to this node.
     */
    public void pruneOtherBranchesOnPathToRoot() {
        MoveNode child = this;
        MoveNode parent = this.parent;
        while (parent != null) {
            parent.children.clear();
            parent.children.add(child);
            parent.siblingsPruned = true;
            child = parent;
            parent = parent.parent;
        }
    }

    /**
     * Prunes this node's descendants that are over given number of levels deep (counting from this node).
     * E.g. pruneDescendantLevelsGreaterThan(1) would leave only the children of this node.
     *
     * @param targetLevel
     *  prune levels >= targetLevel (leave levels <= targetLevel)
     */
    public void pruneDescendantLevelsGreaterThan(int targetLevel) {
        if (targetLevel < 0) throw new IllegalArgumentException("Level must be >= 0");
        pruneDescendantsIfLevelEqualsTarget(0, targetLevel);
    }

    private void pruneDescendantsIfLevelEqualsTarget(int currentLevel, int targetLevel) {
        if (currentLevel == targetLevel) {
            this.children.clear();
            this.unexpandedMoves.clear();
            this.unexpandedMoves.addAll(getMoveFilter().getMovesToExpand(getGameState()));
        } else {
            for (MoveNode child : this.children) {
                child.pruneDescendantsIfLevelEqualsTarget(currentLevel + 1, targetLevel);
            }
        }
        // A proof must stay visible in the children that are left, so that it can be followed
        if (!isEndState) {
            this.provenWinner = proofFromChildren();
        }
    }


    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("MoveNode{");
        if (cell != null) {
            sb.append("Move (").append(cell.getRow()).append(", ").append(cell.getColumn()).append(")");
        } else {
            sb.append("root");
        }
        sb.append(", ");
        sb.append(Piece.X).append(" E[r]: ").append(Utils.round(getExpectedReward(Piece.X), 3));
        sb.append(", ");
        sb.append(Piece.O).append(" E[r]: ").append(Utils.round(getExpectedReward(Piece.O), 3));
        sb.append(", ");
        sb.append(Piece.X).append(" wins: ").append(getWins(Piece.X));
        sb.append(", ");
        sb.append(Piece.O).append(" wins: ").append(getWins(Piece.O));
        sb.append(", ");
        sb.append("Total: ").append(getNumPlays());
        sb.append("}");
        return sb.toString();
    }

    public String printStatsFor(Piece player) {
        StringBuilder sb = new StringBuilder();
        sb.append("MoveNode{");
        if (cell != null) {
            sb.append("Move (").append(cell.getRow()).append(", ").append(cell.getColumn()).append(")");
        } else {
            sb.append("root");
        }
        sb.append(", ");
        sb.append(player).append(" E[r]: ").append(Utils.round(getExpectedReward(player), 3));
        sb.append(", ");
        sb.append(player).append(" wins: ").append(getWins(player)).append(" out of ").append(getNumPlays());
        if (provenWinner != null) {
            sb.append(", proven win for ").append(provenWinner);
        }
        sb.append("}");
        return sb.toString();
    }

    public static int getTreeSize(MoveNode node) {
        int count = 0;
        Queue<MoveNode> queue = new LinkedList<>();
        queue.add(node);
        while (!queue.isEmpty()) {
            node = queue.remove();
            count++;
            queue.addAll(node.getChildren());
        }
        return count;
    }


    public MoveFilter getMoveFilter() {
        return this.root.moveFilter;
    }
}
