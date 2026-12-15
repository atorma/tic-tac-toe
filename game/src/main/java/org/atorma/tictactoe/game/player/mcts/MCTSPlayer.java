package org.atorma.tictactoe.game.player.mcts;


import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import org.atorma.tictactoe.game.Simulator;
import org.atorma.tictactoe.game.Utils;
import org.atorma.tictactoe.game.player.Configurable;
import org.atorma.tictactoe.game.player.Player;
import org.atorma.tictactoe.game.player.NearbyEmptyCellTracker;
import org.atorma.tictactoe.game.player.naive.MandatoryMoves;
import org.atorma.tictactoe.game.player.naive.NaivePlayer;
import org.atorma.tictactoe.game.player.random.RandomNearbyPlayer;
import org.atorma.tictactoe.game.player.random.RandomPlayer;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Monte Carlo Tree Search using a reinforcement learning type of approach to score moves.
 * <p>
 * References
 * <ul>
 * <li>Browne et al, A Survey of Monte Carlo Tree Search Methods, IEEE Transactions on Computational Intelligence and AI in Games, vol. 4, no. 1, March 2012</li>
 * <li><a href="https://en.wikipedia.org/wiki/Monte_Carlo_tree_search">Wikipedia: Monte Carlo Tree Search</a>
 * </ul>
 */
public class MCTSPlayer implements Player, Configurable {
    private static final Logger LOGGER = LoggerFactory.getLogger(MCTSPlayer.class);

    private static final MCTSParameters DEFAULT_PARAMS = new MCTSParameters();
    private MCTSParameters params;

    private Piece mySide;

    private GameState currentState;
    private Cell opponentsLastMove;
    // Stores MCTS results. Last move overall, may be my move or opponent's move, depending on algorithm progress.
    private MoveNode lastMove;

    private long planningStartTime;
    private final AtomicInteger planningRollouts = new AtomicInteger();
    private int numPlanningThreads;
    private ExecutorService workerPool;
    // Set during planning when every next move is proven, so that there is nothing left to find out
    private volatile boolean allMovesProven;

    public MCTSPlayer() {
        this(DEFAULT_PARAMS);
    }

    public MCTSPlayer(MCTSParameters params) {
        configure(params);
    }

    @JsonCreator
    public MCTSPlayer(MCTSPlayerDTO dto) {
        this(dto.params());
        this.mySide = dto.mySide();
        this.lastMove = dto.lastMove();
    }

    @JsonValue
    public MCTSPlayerDTO toDTO() {
        return new MCTSPlayerDTO(this.params, this.mySide, this.lastMove);
    }

    @Override
    public void configure(Object configuration) {
        MCTSParameters incoming = (MCTSParameters) configuration;
        if (incoming == null) throw new IllegalArgumentException("Parameters missing");
        if (incoming.numPlanningThreads != null && incoming.numPlanningThreads < 1)
            throw new IllegalArgumentException("Invalid planning thread number " + incoming.numPlanningThreads + ". Must be >= 1.");

        this.params = incoming;
        this.numPlanningThreads = Optional.ofNullable(incoming.numPlanningThreads)
                .orElse(Runtime.getRuntime().availableProcessors());
        this.workerPool = Executors.newFixedThreadPool(numPlanningThreads);

        LOGGER.info("Configuration: {}", params);
        LOGGER.info("Planning threads: {}", numPlanningThreads);
    }

    @Override
    public boolean moveIsHeavyComputation() {
        return true;
    }

    @Override
    public Piece getPiece() {
        return this.mySide;
    }

    @Override
    public void setPiece(Piece p) {
        this.mySide = p;
    }


    @Override
    public Cell move(GameState updatedState, Cell opponentsLastMove) {
        if (lastMove == null) {
            MoveFilter moveFilter = params.searchRadius < Integer.MAX_VALUE ? new NearbyMovesFilter(params.searchRadius) : new AllMovesAllowedFilter();
            if (params.forcedMovesInTree) {
                moveFilter = new ForcedMovesFilter(moveFilter);
            }
            lastMove = new MoveNode(updatedState, opponentsLastMove, params.rewardScheme, moveFilter);
            LOGGER.info("New game started! Simulation strategy {}.", params.simulationStrategy.toString().toLowerCase());
        } else {
            LOGGER.info("Own last move: {}", lastMove.printStatsFor(mySide));
            LOGGER.info("Tree size before opponent's move: {}", MoveNode.getTreeSize(lastMove));
            lastMove = lastMove.findMoveTo(opponentsLastMove);
        }

        this.currentState = updatedState;
        this.opponentsLastMove = opponentsLastMove;

        LOGGER.info("Opponent's last move: {}", opponentsLastMove);
        LOGGER.info("Starting planning from move {}", lastMove.printStatsFor(mySide));

        // Don't prune here. Seems it can cause so much GC activity that it steals CPU resources for simulation.

        /* Main work */
        lastMove = planMove();

        LOGGER.info("Best move selected out of {} expanded", lastMove.getParent().getChildren().size());

        if (LOGGER.isInfoEnabled()) {
            LOGGER.info("MCTS tree size before pruning: {}", MoveNode.getTreeSize(lastMove.getRoot()));
        }

        if (params.pruneSiblings) {
            lastMove.pruneOtherBranchesOnPathToRoot();
        }
        if (params.pruneParent) {
            lastMove.makeRoot();
        }
        if (params.pruneDescendantLevelsGreaterThan < Integer.MAX_VALUE) {
            lastMove.pruneDescendantLevelsGreaterThan(params.pruneDescendantLevelsGreaterThan);
        }

        if (LOGGER.isInfoEnabled()) {
            LOGGER.info("MCTS tree size after pruning: {}", MoveNode.getTreeSize(lastMove.getRoot()));
        }

        return lastMove.getMove();
    }


    private MoveNode planMove() {
        planningStartTime = System.currentTimeMillis();

        // Which of the mandatory moves to play, if there are several, is decided by MCTS below
        Set<Cell> mandatoryMoves = MandatoryMoves.find(currentState, mySide,
                new NearbyEmptyCellTracker(currentState, 1).getEmptyCellsNearOccupied());
        List<MoveNode> mandatoryMoveNodes = new ArrayList<>();
        for (Cell cell : mandatoryMoves) {
            MoveNode moveNode = lastMove.findMoveTo(cell);
            if (moveNode != null) {
                mandatoryMoveNodes.add(moveNode);
            }
        }
        boolean isMandatoryMove = !mandatoryMoveNodes.isEmpty();

        // If there are mandatory moves, search only among them: with one, the time is used to plan
        // ahead from that state, with many, the simulations also tell which of them is the best.
        final List<MoveNode> rolloutStartMoves = isMandatoryMove ? mandatoryMoveNodes : List.of(lastMove);

        planningRollouts.set(0);
        allMovesProven = false;
        List<Future> results = new ArrayList<>();
        for (int i = 0; i < numPlanningThreads; i++) {
            Runnable task = () -> {
                while (isThinkTimeLeft() && planningRollouts.get() < params.maxRolloutsNum && !isOutcomeProven()) {
                    planningRollouts.incrementAndGet();
                    runMctsIteration(rolloutStartMoves);
                }
            };
            results.add(workerPool.submit(task));
        }
        LOGGER.trace("Created {} planning tasks", results.size());

        for (Future result : results) {
            try {
                result.get();
            } catch (InterruptedException e) {
                LOGGER.warn("Interrupted", e);
            } catch (ExecutionException e) {
                LOGGER.error("Rollout exception", e);
                throw new RuntimeException(e);
            }
        }

        MoveNode bestMove = chooseMove(mandatoryMoveNodes);

        LOGGER.info("{} rollouts in {} ms", planningRollouts, System.currentTimeMillis() - planningStartTime);
        LOGGER.info("Chose {} {}", isMandatoryMove ? "mandatory" : "MCTS", bestMove.printStatsFor(mySide));

        return bestMove;
    }


    /**
     * True when more searching cannot change the move to play: the state I move from is proven
     * (I have a move proven to win, or all my moves are proven to lose), or every next move is proven.
     */
    private boolean isOutcomeProven() {
        return params.useProvenResults && (lastMove.isProven() || allMovesProven);
    }

    /**
     * Chooses the move to play after the search.
     *
     * @param mandatoryMoveNodes
     *  the moves the search was restricted to, empty if it was not restricted
     */
    private MoveNode chooseMove(List<MoveNode> mandatoryMoveNodes) {
        List<MoveNode> candidates = mandatoryMoveNodes.isEmpty() ? lastMove.getChildren() : mandatoryMoveNodes;

        if (params.useProvenResults) {
            // A move proven to win is played even if it is not among the mandatory moves, which are partly heuristic
            if (lastMove.getProvenWinner() == mySide && lastMove.getProofMove() != null) {
                return lastMove.getProofMove();
            }
            // A move proven to lose is not played if there is another: first another mandatory move,
            // then any other move that the search has looked at
            List<MoveNode> notLost = getMovesNotProvenLost(candidates);
            if (notLost.isEmpty() && !mandatoryMoveNodes.isEmpty()) {
                notLost = getMovesNotProvenLost(lastMove.getChildren());
            }
            if (!notLost.isEmpty()) {
                candidates = notLost;
            }
        }

        if (candidates.isEmpty()) {
            throw new IllegalStateException("No moves to choose from");
        }
        if (candidates.size() == 1) {
            return candidates.getFirst();
        }
        return selectNextMoveBasedOnExpectedReward(Utils.max(candidates, node -> node.getExpectedReward(mySide)));
    }

    private List<MoveNode> getMovesNotProvenLost(List<MoveNode> moves) {
        List<MoveNode> notLost = new ArrayList<>();
        for (MoveNode move : moves) {
            if (move.getProvenWinner() != mySide.other()) {
                notLost.add(move);
            }
        }
        return notLost;
    }

    private boolean isThinkTimeLeft() {
        return (System.currentTimeMillis() - planningStartTime) < params.maxThinkTimeMillis;
    }

    private void runMctsIteration(List<MoveNode> startNodes) {
        // Selection and expansion
        MoveNode selected = selectMctsMoveThreadSafe(startNodes);

        // Simulation
        LOGGER.trace("{} starts simulating games", Thread.currentThread());
        List<Player> players = initSimulationPlayers();
        MoveNode.SimulationResults results = selected.newSimulationResults();
        for (int i = 0; i < params.gamesPerRollout; i++) {
            if (!isThinkTimeLeft()) {
                break;
            }
            results.add(simulateGame(selected, players));
        }

        // Back-propagation of all the games at once, so that the tree is locked once per iteration
        propagateSimulationResults(selected, results);
    }

    private MoveNode selectMctsMoveThreadSafe(List<MoveNode> startNodes) {
        LOGGER.trace("{} starts selecting node", Thread.currentThread());
        MoveNode selected;
        if (numPlanningThreads > 1) {
            synchronized (this) {
                selected = selectMctsMove(selectStartNode(startNodes));
            }
        } else {
            selected = selectMctsMove(selectStartNode(startNodes));
        }
        LOGGER.trace("{} selected node {}", Thread.currentThread(), selected);
        return selected;
    }

    /**
     * Chooses where to start an iteration when the search is restricted to some of my next moves
     * (sibling nodes), in the same way as selection chooses among the children of a node.
     */
    private MoveNode selectStartNode(List<MoveNode> startNodes) {
        if (params.useProvenResults) {
            return selectUnprovenStartNode(startNodes);
        }
        if (startNodes.size() == 1) {
            return startNodes.getFirst();
        }
        return Utils.pickRandom(Utils.max(startNodes, node -> node.getExplorationScore(mySide)));
    }

    /**
     * As {@link #selectStartNode}, but leaves out the start nodes whose result is proven. If all of them
     * are proven, the search widens to all my next moves: mandatory moves are partly heuristic, so when
     * they all lose, another move may not.
     */
    private MoveNode selectUnprovenStartNode(List<MoveNode> startNodes) {
        List<MoveNode> unproven = new ArrayList<>(startNodes.size());
        for (MoveNode node : startNodes) {
            if (!node.isProven()) {
                unproven.add(node);
            }
        }
        if (unproven.isEmpty() || unproven.getFirst() == lastMove) {
            if (lastMove.isFullyExpanded() && lastMove.getChildren().stream().allMatch(MoveNode::isProven)) {
                allMovesProven = true;
            }
            return lastMove;
        }
        if (unproven.size() == 1) {
            return unproven.getFirst();
        }
        return Utils.pickRandom(Utils.max(unproven, node -> node.getExplorationScore(mySide)));
    }

    /**
     * Selection: each side chooses the best move given earlier simulations,
     * trying to maximize her own expected reward (+ exploration bonus).
     * <p>
     * Returns a promising move, or one that ends the game.
     * <p>
     * <a href="https://en.wikipedia.org/wiki/Monte_Carlo_tree_search">Wikipedia</a>:
     * This [in backpropagation, crediting with a win only those nodes where the current player is the one who won
     * but incrementing total number of plays in all nodes on the path] ensures that during selection,
     * each player's choices expand towards the most promising moves for that player,
     * which mirrors the goal of each player to maximize the value of their move.
     */
    private MoveNode selectMctsMove(MoveNode startNode) {
        MoveNode moveNode = startNode;

        while (!moveNode.isEndState()) {
            if (params.useProvenResults && moveNode.isProven()) {
                // Nothing to find out below a proven node: follow the proof to the end of the game,
                // whose result is then recorded as from any finished game
                MoveNode proofMove = moveNode.getProofMove();
                if (proofMove == null) {
                    return moveNode;
                }
                moveNode = proofMove;
                continue;
            }
            MoveNode child = moveNode.expandRandom();
            if (child != null) { // not yet fully expanded in nearby cells
                return child;
            } else { // all children visited at least once, now continue to searching in the most promising branch
                if (!moveNode.getChildren().isEmpty()) {
                    moveNode = Utils.pickRandom(params.useProvenResults
                            ? moveNode.getBestUnprovenExploratoryMoves()
                            : moveNode.getBestExploratoryMoves());
                }
            }
        }

        return moveNode;
    }

    private List<Player> initSimulationPlayers() {
        Player player1, player2;
        if (params.simulationStrategy == MCTSParameters.SimulationStrategy.NAIVE) {
            player1 = new NaivePlayer();
            player2 = new NaivePlayer();
        } else if (params.simulationStrategy == MCTSParameters.SimulationStrategy.RANDOM_NEARBY) {
            player1 = new RandomNearbyPlayer(params.searchRadius);
            player2 = new RandomNearbyPlayer(params.searchRadius);
        } else if (params.simulationStrategy == MCTSParameters.SimulationStrategy.UNIFORM_RANDOM) {
            player1 = new RandomPlayer();
            player2 = new RandomPlayer();
        } else {
            throw new IllegalArgumentException("Invalid simulation strategy " + params.simulationStrategy);
        }
        player1.setPiece(mySide);
        player2.setPiece(mySide.other());
        return Arrays.asList(player1, player2);
    }

    private GameState simulateGame(MoveNode start, List<Player> players) {
        LOGGER.trace("{} starts simulating game...", Thread.currentThread());
        long startTime = System.currentTimeMillis();

        Simulator simulator = new Simulator(start.getGameState(), players.get(0), players.get(1));
        simulator.setCopyBoard(false);

        long duration = System.currentTimeMillis() - startTime;
        LOGGER.trace("{} done simulating game in {} ms", Thread.currentThread(), duration);

        return runSimulator(simulator);
    }

    /**
     * Simulates a game until it ends, or time runs out, or maximum number of simulated turns is exceeded.
     * This method could be used to simulate a game that is played "well", not just fully at random.
     *
     * @return state where the game ended
     */
    private GameState runSimulator(Simulator simulator) {
        long maxSimulationTime;
        if (params.maxThinkTimeIncludesSimulation) {
            long elapsedTime = System.currentTimeMillis() - planningStartTime;
            maxSimulationTime = params.maxThinkTimeMillis - elapsedTime;
        } else {
            maxSimulationTime = Long.MAX_VALUE;
        }
        return simulator.run(maxSimulationTime, params.maxSimulatedGameTurns);
    }

    private void propagateSimulationResults(MoveNode simulationStartNode, MoveNode.SimulationResults results) {
        long startTime = System.currentTimeMillis();

        if (numPlanningThreads > 1) {
            synchronized (this) {
                simulationStartNode.propagateSimulatedResults(results);
            }
        } else {
            simulationStartNode.propagateSimulatedResults(results);
        }


        long duration = System.currentTimeMillis() - startTime;
        LOGGER.trace("{} done propagating results of games in {} ms", Thread.currentThread(), duration);
    }


    /**
     * @param candidates
     *  the moves that have the highest expected reward for me
     */
    private MoveNode selectNextMoveBasedOnExpectedReward(List<MoveNode> candidates) {
        if (candidates.size() == 1) {
            return candidates.getFirst();
        }

        // NaivePlayer always tries to elongate its longest sequence, so among equally well
        // rewarding moves, a naive move may be a good choice
        NaivePlayer naivePlayer = new NaivePlayer();
        naivePlayer.setPiece(mySide);
        Cell naiveMove = naivePlayer.move(lastMove.getGameState(), lastMove.getMove());
        for (MoveNode candidate : candidates) {
            if (candidate.getMove().equals(naiveMove)) {
                return candidate;
            }
        }

        // Otherwise choose one that is closest to my previous move.
        // A center move is a good first move.
        final Cell target;
        if (lastMove.getParent() != null && lastMove.getParent().getMove() != null) {
            target = lastMove.getParent().getMove();
        } else {
            target = new Cell(currentState.getBoardRows() / 2, currentState.getBoardCols() / 2);
        }
        candidates = Utils.max(candidates, element -> Cell.getDistance(element.getMove(), target));
        return Utils.pickRandom(candidates);
    }

    public MoveNode getLastMove() {
        return lastMove;
    }

    @Override
    public String toString() {
        return "MCTS (" + params.simulationStrategy.toString().toLowerCase() + ")";
    }
}
