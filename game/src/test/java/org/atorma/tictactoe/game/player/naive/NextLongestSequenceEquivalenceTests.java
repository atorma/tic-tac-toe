package org.atorma.tictactoe.game.player.naive;

import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;
import org.atorma.tictactoe.game.state.Piece;
import org.atorma.tictactoe.game.state.ReferenceGameState;
import org.atorma.tictactoe.game.state.Sequence;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that {@link GameState#findLongestSequenceWithFreeEnd}, used by {@link NaivePlayer} to elongate its next
 * longest sequence, gives the same candidate moves, in the same order, as the original implementation
 * {@code getAllSequences().get(side).stream().sorted(by decreasing length).map(getFreeSequenceEnds).filter(nonEmpty).findFirst()}
 * run on {@link ReferenceGameState}, and leaves the same longest sequences behind (the rescan replaces them, possibly
 * by other equally long sequences, and later moves of the naive players read them).
 * <p>
 * The positions come from games played in lock step on both implementations, so their incrementally updated
 * longest sequences are those of the original code.
 */
@Tag("FastTests")
public class NextLongestSequenceEquivalenceTests {

    private static final long SEED = 20261126L;

    /** rows, columns, connect, games */
    private static final int[][] CONFIGS = {
            {1, 1, 1, 5}, {1, 1, 3, 5}, {1, 7, 3, 30}, {7, 1, 3, 30}, {2, 2, 2, 30}, {2, 5, 3, 30},
            {3, 3, 3, 200}, {4, 9, 4, 60}, {9, 4, 4, 60}, {6, 6, 5, 60}, {7, 7, 4, 80},
            {10, 10, 5, 40}, {18, 18, 5, 40}, {12, 18, 6, 15}
    };

    private final NaivePlayer player = new NaivePlayer(); // for getFreeSequenceEnds
    private int checks;
    private int longestHasNoFreeEnd;
    private int foundSequence;
    private int notFound;
    private int longestReplacedByRescan;

    @Test
    public void same_candidates_and_longest_sequences_as_original() {
        Random random = new Random(SEED);
        for (int[] config : CONFIGS) {
            for (int game = 0; game < config[3]; game++) {
                playGame(config[0], config[1], config[2], random);
            }
        }
        System.out.printf("NextLongestSequenceEquivalenceTests: %d checks; longest sequence without free ends in %d; "
                        + "sequence found %d, not found %d; rescan replaced a longest sequence in %d%n",
                checks, longestHasNoFreeEnd, foundSequence, notFound, longestReplacedByRescan);
        assertTrue(checks > 20000);
        assertTrue(longestHasNoFreeEnd > 1000);
        assertTrue(notFound > 100);
        assertTrue(longestReplacedByRescan > 1000);
    }

    private void playGame(int rows, int cols, int connect, Random random) {
        GameState state = GameState.builder().setBoard(new Piece[rows][cols]).setConnectHowMany(connect).setNextPlayer(Piece.X).build();
        ReferenceGameState reference = ReferenceGameState.builder().setBoard(new Piece[rows][cols]).setConnectHowMany(connect).setNextPlayer(Piece.X).build();
        Cell[] lastMoveOf = new Cell[2];
        while (true) {
            for (Piece side : Piece.values()) {
                check(reference, state, side);
            }
            if (state.isAtEnd()) {
                break;
            }
            Cell move = pickMove(state, lastMoveOf[state.getNextPlayer().ordinal()], random);
            lastMoveOf[state.getNextPlayer().ordinal()] = move;
            if (random.nextInt(25) == 0) {
                // As the naive players do in simulations, rescan the state that the game continues from
                Piece side = random.nextBoolean() ? Piece.X : Piece.O;
                reference.getAllSequences();
                state.findLongestSequenceWithFreeEnd(side);
            }
            reference.update(move);
            state.update(move);
        }
    }

    private void check(ReferenceGameState reference, GameState state, Piece side) {
        ReferenceGameState referenceCopy = reference.getCopy();
        GameState copy = state.getCopy();
        String context = side + " in\n" + state.getStringRepresentation();
        assertEquals(reference.getStringRepresentation(), state.getStringRepresentation());
        assertEquals(reference.getLongestSequence(side), state.getLongestSequence(side), context);

        if (player.getFreeSequenceEnds(state, state.getLongestSequence(side)).isEmpty()) {
            longestHasNoFreeEnd++;
        }

        // Original NaivePlayer.getMoveElongatingNextLongestSequence, but returning all the candidates
        Optional<List<Cell>> expected = referenceCopy.getAllSequences().get(side).stream()
                .sorted((o1, o2) -> o2.getLength() - o1.getLength())
                .map(sequence -> player.getFreeSequenceEnds(state, sequence))
                .filter(sequenceEnds -> !sequenceEnds.isEmpty())
                .findFirst();

        Sequence sequence = copy.findLongestSequenceWithFreeEnd(side);
        Optional<List<Cell>> actual = Optional.ofNullable(sequence).map(s -> player.getFreeSequenceEnds(copy, s));

        assertEquals(expected, actual, context);
        for (Piece piece : Piece.values()) {
            assertEquals(referenceCopy.getLongestSequence(piece), copy.getLongestSequence(piece), "Longest sequence of " + piece + " after rescan, " + context);
            if (!referenceCopy.getLongestSequence(piece).equals(reference.getLongestSequence(piece))) {
                longestReplacedByRescan++;
            }
        }
        assertEquals(state.getStringRepresentation(), copy.getStringRepresentation());
        if (actual.isPresent()) {
            foundSequence++;
        } else {
            notFound++;
        }
        checks++;
    }

    /** Mostly moves that extend a line through the side's previous move, otherwise random empty cells. */
    private static Cell pickMove(GameState state, Cell myLast, Random random) {
        if (myLast != null && random.nextInt(3) > 0) {
            int d = random.nextInt(4);
            int sign = random.nextBoolean() ? 1 : -1;
            int[] dr = {0, 1, 1, 1};
            int[] dc = {1, 0, 1, -1};
            for (int step = 1; step < 6; step++) {
                Cell cell = new Cell(myLast.row + sign * step * dr[d], myLast.column + sign * step * dc[d]);
                if (state.isAllowed(cell)) {
                    return cell;
                }
            }
        }
        List<Cell> moves = new ArrayList<>(state.getAllowedMoves());
        return moves.get(random.nextInt(moves.size()));
    }
}
