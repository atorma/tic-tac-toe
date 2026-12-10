package org.atorma.tictactoe.game.player.naive;

import org.atorma.tictactoe.game.Simulator;
import org.atorma.tictactoe.game.player.NearbyEmptyCellTracker;
import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.atorma.tictactoe.game.state.Sequence;
import org.atorma.tictactoe.game.state.TestPositions;
import org.atorma.tictactoe.game.player.naive.ReferenceMandatoryMoves.Tier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that {@link MandatoryMoves#find} returns exactly the same moves, in the same iteration order,
 * as the original copy-based implementation kept in {@link ReferenceMandatoryMoves}.
 */
@Tag("FastTests")
public class MandatoryMovesEquivalenceTests {

    private static final long SEED = 20261124L;

    @Test
    public void connect_5_on_18x18() {
        Random random = new Random(SEED);
        List<GameState> positions = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            positions.addAll(TestPositions.randomNearbyGame(18, 5, random));
        }
        for (int i = 0; i < 40; i++) {
            positions.addAll(naiveLikeGame(18, 5, random));
        }
        positions.addAll(randomFills(18, 5, new double[]{0.05, 0.15, 0.3, 0.5, 0.7, 0.9}, 15, random));

        var tiers = checkAll("18x18 connect 5", positions, random).get(Candidates.NEARBY);

        for (Tier tier : Tier.values()) {
            assertTrue(tiers.get(tier) >= 20, "Too few positions with result " + tier + ": " + tiers);
        }
    }

    @Test
    public void connect_4_on_7x7() {
        Random random = new Random(SEED + 1);
        List<GameState> positions = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            positions.addAll(TestPositions.randomNearbyGame(7, 4, random));
        }
        for (int i = 0; i < 100; i++) {
            positions.addAll(naiveLikeGame(7, 4, random));
        }
        positions.addAll(randomFills(7, 4, new double[]{0.2, 0.4, 0.6, 0.8}, 25, random));

        var tiers = checkAll("7x7 connect 4", positions, random).get(Candidates.NEARBY);

        for (Tier tier : Tier.values()) {
            assertTrue(tiers.get(tier) >= 20, "Too few positions with result " + tier + ": " + tiers);
        }
    }

    /** Lines of 2 to connect - 1 pieces, some broken or blocked, many at edges and corners. */
    @Test
    public void positions_with_threats() {
        Random random = new Random(SEED + 4);
        for (int[] config : new int[][]{{18, 5}, {7, 4}}) {
            List<GameState> positions = new ArrayList<>();
            while (positions.size() < 1500) {
                GameState state = TestPositions.withThreats(config[0], config[1], random);
                if (state != null) {
                    positions.add(state);
                }
            }

            var tiers = checkAll(config[0] + "x" + config[0] + " connect " + config[1] + " with threats", positions, random)
                    .get(Candidates.NEARBY);

            for (Tier tier : Tier.values()) {
                assertTrue(tiers.get(tier) >= 20, "Too few positions with result " + tier + ": " + tiers);
            }
        }
    }

    @Test
    public void connect_3_on_3x3_all_positions() {
        List<GameState> positions = TestPositions.allNonEndStates(3, 3);

        var tiers = checkAll("3x3 connect 3", positions, new Random(SEED + 2)).get(Candidates.NEARBY);

        // On 3x3 a sequence of 2 never has two free ends, so there are no wins in two turns
        for (Tier tier : List.of(Tier.NONE, Tier.MY_WIN_IN_ONE, Tier.BLOCK_WIN_IN_ONE)) {
            assertTrue(tiers.get(tier) >= 20, "Too few positions with result " + tier + ": " + tiers);
        }
    }

    /**
     * Connect 2 makes single-cell sequences pass the length check of a win in two turns, so their free ends
     * (all empty neighbours) count. With candidates next to occupied cells a win or block in one move is always
     * found first, so that check is only reached with candidates away from all pieces.
     */
    @Test
    public void connect_2_on_small_boards() {
        Random random = new Random(SEED + 3);
        List<GameState> positions = new ArrayList<>();
        for (int size : new int[]{4, 6}) {
            for (int i = 0; i < 200; i++) {
                positions.addAll(TestPositions.randomNearbyGame(size, 2, random));
            }
            positions.addAll(randomFills(size, 2, new double[]{0.1, 0.25, 0.4}, 100, random));
        }

        var tiers = checkAll("4x4 and 6x6 connect 2", positions, random);

        for (Tier tier : List.of(Tier.MY_WIN_IN_ONE, Tier.BLOCK_WIN_IN_ONE)) {
            assertTrue(tiers.get(Candidates.NEARBY).get(tier) >= 20, "Too few positions with result " + tier + ": " + tiers);
        }
        assertTrue(tiers.get(Candidates.AWAY).get(Tier.MY_WIN_IN_TWO) >= 20, "Too few wins in two: " + tiers);
    }

    /** NaivePlayers playing each other, checked on the candidate sets their own trackers produce. */
    @Test
    public void naive_players_in_simulated_games() {
        var tiers = new EnumMap<Tier, Integer>(Tier.class);
        for (Tier tier : Tier.values()) tiers.put(tier, 0);
        int[][] configs = {{18, 5, 40}, {7, 4, 60}, {3, 3, 60}};
        for (int[] config : configs) {
            for (int game = 0; game < config[2]; game++) {
                var player1 = new CheckedNaivePlayer(tiers);
                var player2 = new CheckedNaivePlayer(tiers);
                player1.setPiece(Piece.X);
                player2.setPiece(Piece.O);
                var simulator = new Simulator(TestPositions.emptyState(config[0], config[1]), player1, player2);
                simulator.setCopyBoard(game % 2 == 0);
                simulator.run();
            }
        }
        System.out.println("MandatoryMovesEquivalenceTests naive games: " + total(tiers) + " checks, results " + tiers);
        for (Tier tier : Tier.values()) {
            assertTrue(tiers.get(tier) > 0, "No checks with result " + tier + ": " + tiers);
        }
    }

    @Test
    public void side_must_be_the_next_player() {
        GameState state = TestPositions.emptyState(3, 3);
        assertThrows(IllegalArgumentException.class, () -> MandatoryMoves.find(state, Piece.O, List.of(new Cell(1, 1))));
    }

    /** Candidate cells passed to the functions. */
    enum Candidates {
        /** Empty cells next to occupied cells, as used by the players */
        NEARBY,
        /** Empty cells within distance 2 from occupied cells */
        DISTANCE_2,
        /** All empty cells in row-major order */
        ALL,
        /** Empty cells not next to any occupied cell, in row-major order */
        AWAY
    }

    /**
     * Checks each position with both sides to move. NEARBY candidates are checked for every position,
     * the others for about a quarter of them. Returns the counts of reference results by candidate type.
     */
    private static Map<Candidates, Map<Tier, Integer>> checkAll(String name, List<GameState> positions, Random random) {
        var tiers = new EnumMap<Candidates, Map<Tier, Integer>>(Candidates.class);
        for (Candidates candidates : Candidates.values()) {
            var counts = new EnumMap<Tier, Integer>(Tier.class);
            for (Tier tier : Tier.values()) counts.put(tier, 0);
            tiers.put(candidates, counts);
        }
        int checks = 0;
        for (GameState position : positions) {
            for (Piece side : Piece.values()) {
                GameState state = TestPositions.withNextPlayer(position, side);
                for (Candidates type : Candidates.values()) {
                    if (type != Candidates.NEARBY && random.nextInt(4) != 0) {
                        continue;
                    }
                    Tier tier = check(state, side, candidates(state, type));
                    tiers.get(type).merge(tier, 1, Integer::sum);
                    checks++;
                }
            }
        }
        var byPieces = new java.util.TreeMap<String, Integer>();
        for (GameState position : positions) {
            int n = position.getNumPieces();
            String bucket = n < 10 ? "a:0-9" : n < 30 ? "b:10-29" : n < 60 ? "c:30-59" : n < 100 ? "d:60-99" : n < 200 ? "e:100-199" : "f:200+";
            byPieces.merge(bucket, 1, Integer::sum);
        }
        System.out.printf("MandatoryMovesEquivalenceTests %s: %d positions (by pieces %s), %d checks, reference results %s%n",
                name, positions.size(), byPieces, checks, tiers);
        return tiers;
    }

    private static Collection<Cell> candidates(GameState state, Candidates type) {
        return switch (type) {
            case NEARBY -> new NearbyEmptyCellTracker(state, 1).getEmptyCellsNearOccupied();
            case DISTANCE_2 -> new NearbyEmptyCellTracker(state, 2).getEmptyCellsNearOccupied();
            case ALL -> state.getAllowedMoves();
            case AWAY -> {
                Set<Cell> nearby = new NearbyEmptyCellTracker(state, 1).getEmptyCellsNearOccupied();
                yield state.getAllowedMoves().stream().filter(cell -> !nearby.contains(cell)).toList();
            }
        };
    }

    private static Tier check(GameState state, Piece side, Collection<Cell> candidates) {
        String before = state.getStringRepresentation();
        var expected = ReferenceMandatoryMoves.find(state, side, candidates);
        Set<Cell> actual = MandatoryMoves.find(state, side, candidates);
        String context = side + " to move, connect " + state.getConnectHowMany() + ", candidates " + candidates
                + ", reference result " + expected.tier() + " in\n" + before;
        assertEquals(expected.moves(), actual, context);
        assertEquals(List.copyOf(expected.moves()), List.copyOf(actual), "Iteration order differs. " + context);
        assertEquals(before, state.getStringRepresentation(), "State modified. " + context);
        return expected.tier();
    }

    private static List<GameState> randomFills(int size, int connect, double[] fills, int perFill, Random random) {
        List<GameState> states = new ArrayList<>();
        for (double fill : fills) {
            for (int i = 0; i < perFill; i++) {
                GameState state = TestPositions.randomFill(size, connect, (int) Math.round(fill * size * size), random);
                if (state != null) {
                    states.add(state);
                }
            }
        }
        return states;
    }

    /**
     * Like a game between NaivePlayers but reproducible from the random generator: usually takes a mandatory move,
     * otherwise elongates the longest sequence, sometimes plays a random nearby move. Returns the states before each move.
     */
    private static List<GameState> naiveLikeGame(int size, int connect, Random random) {
        List<GameState> states = new ArrayList<>();
        GameState state = TestPositions.emptyState(size, connect);
        while (!state.isAtEnd()) {
            states.add(state.getCopy());
            Cell move = null;
            if (random.nextInt(10) < 8) {
                var candidates = TestPositions.emptyCellsNextToOccupied(state);
                var mandatory = new ArrayList<>(ReferenceMandatoryMoves.find(state, state.getNextPlayer(), candidates).moves());
                if (!mandatory.isEmpty()) {
                    move = mandatory.get(random.nextInt(mandatory.size()));
                } else {
                    Sequence longest = state.getLongestSequence(state.getNextPlayer());
                    List<Cell> ends = ReferenceMandatoryMoves.getFreeSequenceEnds(state, longest);
                    if (!ends.isEmpty()) {
                        move = ends.get(random.nextInt(ends.size()));
                    }
                }
            }
            if (move == null) {
                move = TestPositions.randomNearbyMove(state, random);
            }
            state.update(move);
        }
        return states;
    }

    private static int total(Map<Tier, Integer> tiers) {
        return tiers.values().stream().mapToInt(Integer::intValue).sum();
    }

    private static class CheckedNaivePlayer extends NaivePlayer {
        private final Map<Tier, Integer> tiers;

        CheckedNaivePlayer(Map<Tier, Integer> tiers) {
            this.tiers = tiers;
        }

        @Override
        protected Set<Cell> getMandatoryMoves() {
            var expected = ReferenceMandatoryMoves.find(currentState, getPiece(), getEmptyCellsNearOccupied());
            Set<Cell> actual = super.getMandatoryMoves();
            String context = "Naive " + getPiece() + " with reference result " + expected.tier() + " in\n"
                    + currentState.getStringRepresentation();
            assertEquals(expected.moves(), actual, context);
            assertEquals(List.copyOf(expected.moves()), List.copyOf(actual), "Iteration order differs. " + context);
            tiers.merge(expected.tier(), 1, Integer::sum);
            return actual;
        }
    }
}
