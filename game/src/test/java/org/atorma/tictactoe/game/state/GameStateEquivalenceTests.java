package org.atorma.tictactoe.game.state;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Plays the same random games on {@link GameState} and on {@link ReferenceGameState}, the implementation before
 * the sequence and allowed-move bookkeeping was optimised, and compares everything observable after every move:
 * updated sequences (contents), the longest sequence of each side (which one of equally long
 * sequences is kept), winner, tie, allowed moves (contents and order), number of pieces, the board, the JSON and
 * the results of {@code getAllSequences()}, which recomputes the longest sequences from scratch.
 */
@Tag("FastTests")
public class GameStateEquivalenceTests {

    private static final long SEED = 20261125L;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** rows, columns, connect, games */
    private static final int[][] CONFIGS = {
            {1, 1, 1, 20}, {1, 1, 2, 20}, {1, 1, 5, 20},
            {1, 2, 1, 20}, {1, 2, 2, 20}, {2, 1, 2, 20},
            {1, 6, 3, 40}, {6, 1, 3, 40}, {1, 9, 9, 20},
            {2, 2, 2, 40}, {2, 3, 2, 40}, {3, 2, 3, 40},
            {3, 3, 1, 20}, {3, 3, 2, 40}, {3, 3, 3, 150}, {3, 3, 4, 40},
            {4, 7, 4, 80}, {7, 4, 4, 80}, {5, 9, 3, 60}, {9, 5, 5, 60},
            {6, 6, 5, 80}, {7, 7, 4, 80}, {8, 8, 6, 40},
            {3, 20, 5, 40}, {20, 3, 3, 40},
            {10, 10, 5, 60}, {18, 18, 5, 60}, {18, 18, 3, 20}, {13, 25, 5, 20}
    };

    private int moves;
    private int moveChecks;
    private int jsonChecks;
    private int allSequencesChecks;
    private int longestTieChecks;

    @Test
    public void random_games_on_many_board_sizes() throws Exception {
        Random random = new Random(SEED);
        for (int[] config : CONFIGS) {
            for (int game = 0; game < config[3]; game++) {
                playGame(config[0], config[1], config[2], random);
            }
        }
        System.out.printf("GameStateEquivalenceTests: %d moves, %d full checks, %d JSON checks, %d getAllSequences checks, "
                + "%d checks where the longest sequence kept differed from a rescan%n", moves, moveChecks, jsonChecks, allSequencesChecks, longestTieChecks);
        assertTrue(moves > 20000, "Too few moves " + moves);
        assertTrue(longestTieChecks > 1000, "Too few checks depending on which longest sequence is kept " + longestTieChecks);
    }

    private void playGame(int rows, int cols, int connect, Random random) throws Exception {
        Piece[][] board = randomStart(rows, cols, connect, random);
        Piece first = random.nextBoolean() ? Piece.X : Piece.O;
        GameState state = GameState.builder().setBoard(copy(board)).setConnectHowMany(connect).setNextPlayer(first).build();
        ReferenceGameState reference = ReferenceGameState.builder().setBoard(copy(board)).setConnectHowMany(connect).setNextPlayer(first).build();

        // How often allowed moves are asked for, which changes how they are kept up to date
        double allowedMovesRate = new double[]{0, 0.05, 0.3, 1}[random.nextInt(4)];
        double jsonRate = rows * cols > 100 ? 0.05 : 0.3;
        compare(reference, state, true, true);

        Cell[] lastMoveOf = new Cell[2];
        while (!reference.isAtEnd()) {
            tryIllegalMoves(reference, state, random);

            Cell move = pickMove(reference, lastMoveOf[reference.getNextPlayer().ordinal()], random);
            lastMoveOf[reference.getNextPlayer().ordinal()] = move;
            int kind = random.nextInt(10);
            if (kind == 0) {
                ReferenceGameState referenceBefore = reference;
                GameState before = state;
                String referenceBeforeJson = json(referenceBefore);
                String beforeJson = json(before);
                reference = reference.next(move);
                state = state.next(move);
                assertEquals(referenceBeforeJson, json(referenceBefore));
                assertEquals(beforeJson, json(before));
                compare(referenceBefore, before, false, false);
            } else if (kind == 1) {
                reference = reference.getCopy();
                state = state.getCopy();
                compare(reference, state, random.nextDouble() < allowedMovesRate, false);
                reference.update(move);
                state.update(move);
            } else {
                boolean takeAllowedMoves = random.nextDouble() < allowedMovesRate;
                List<Cell> referenceAllowed = takeAllowedMoves ? reference.getAllowedMoves() : List.of();
                List<Cell> allowed = takeAllowedMoves ? state.getAllowedMoves() : List.of();
                reference.update(move);
                state.update(move);
                // The allowed moves taken before the move reflect it
                assertEquals(referenceAllowed, allowed);
            }
            moves++;

            compare(reference, state, random.nextDouble() < allowedMovesRate, random.nextDouble() < jsonRate);

            if (random.nextInt(20) == 0) {
                Map<Piece, List<Sequence>> expected = reference.getAllSequences();
                Map<Piece, List<Sequence>> actual = state.getAllSequences();
                assertEquals(expected, actual);
                assertEquals(expected.keySet(), actual.keySet());
                allSequencesChecks++;
                compare(reference, state, false, false);
            }

            if (random.nextInt(15) == 0) {
                // Continue from a deserialized state
                String json = json(state);
                state = MAPPER.readValue(json, GameState.class);
                reference = new ReferenceGameState(MAPPER.readValue(json, GameStateDTO.class));
                compare(reference, state, random.nextDouble() < allowedMovesRate, true);
            }
        }
        tryIllegalMoves(reference, state, random);
        compare(reference, state, true, true);
    }

    private void compare(ReferenceGameState expected, GameState actual, boolean allowedMoves, boolean json) throws JsonProcessingException {
        String context = "\n" + expected.getStringRepresentation();
        assertEquals(expected.getStringRepresentation(), actual.getStringRepresentation());
        assertEquals(expected.getNumPieces(), actual.getNumPieces(), context);
        assertEquals(expected.getNextPlayer(), actual.getNextPlayer(), context);
        assertEquals(expected.getConnectHowMany(), actual.getConnectHowMany(), context);
        assertEquals(expected.getBoardRows(), actual.getBoardRows(), context);
        assertEquals(expected.getBoardCols(), actual.getBoardCols(), context);
        assertEquals(expected.getWinner(), actual.getWinner(), context);
        assertEquals(expected.isTie(), actual.isTie(), context);
        assertEquals(expected.isAtEnd(), actual.isAtEnd(), context);
        for (Piece piece : Piece.values()) {
            Sequence e = expected.getLongestSequence(piece);
            Sequence a = actual.getLongestSequence(piece);
            assertEquals(e, a, "Longest sequence of " + piece + context);
            assertEquals(e.getLength(), a.getLength(), context);
        }
        if (incrementalLongestDiffersFromRescan(expected)) {
            longestTieChecks++;
        }
        Set<Sequence> e = expected.getUpdatedSequences();
        Set<Sequence> a = actual.getUpdatedSequences();
        assertEquals(e, a, context);
        assertEquals(a, e, context);
        assertEquals(e.hashCode(), a.hashCode(), context);
        assertEquals(e.size(), a.size(), context);
        assertThrows(UnsupportedOperationException.class, () -> a.add(new Sequence(null, null)));
        assertThrows(UnsupportedOperationException.class, a::clear);
        if (allowedMoves) {
            assertEquals(expected.getAllowedMoves(), actual.getAllowedMoves(), context);
            assertThrows(UnsupportedOperationException.class, () -> actual.getAllowedMoves().add(new Cell(0, 0)));
        }
        if (json) {
            assertEquals(json(expected), json(actual), context);
            jsonChecks++;
        }
        moveChecks++;
    }

    /**
     * Whether the longest sequence kept for some side is not the one a rescan of the board would pick among
     * equally long ones, i.e. whether the check above depended on which of the tied sequences is kept.
     */
    private static boolean incrementalLongestDiffersFromRescan(ReferenceGameState state) {
        ReferenceGameState copy = state.getCopy();
        copy.getAllSequences();
        for (Piece piece : Piece.values()) {
            if (!copy.getLongestSequence(piece).equals(state.getLongestSequence(piece))) {
                return true;
            }
        }
        return false;
    }

    private static void tryIllegalMoves(ReferenceGameState reference, GameState state, Random random) throws JsonProcessingException {
        String referenceJson = json(reference);
        String json = json(state);
        List<Cell> illegal = new ArrayList<>();
        illegal.add(null);
        illegal.add(new Cell(-1, random.nextInt(state.getBoardCols())));
        illegal.add(new Cell(random.nextInt(state.getBoardRows()), state.getBoardCols()));
        illegal.add(new Cell(state.getBoardRows(), 0));
        for (int r = 0; r < state.getBoardRows(); r++) {
            for (int c = 0; c < state.getBoardCols(); c++) {
                if (state.getPiece(r, c) != null || state.isAtEnd()) {
                    illegal.add(new Cell(r, c));
                }
            }
        }
        for (int i = 0; i < 3; i++) {
            Cell cell = illegal.get(random.nextInt(illegal.size()));
            assertEquals(reference.isAllowed(cell), state.isAllowed(cell));
            assertThrows(IllegalArgumentException.class, () -> reference.update(cell));
            assertThrows(IllegalArgumentException.class, () -> state.update(cell));
        }
        assertEquals(referenceJson, json(reference));
        assertEquals(json, json(state));
    }

    /**
     * Half of the moves extend a line through the side's previous move, so that long sequences and
     * ties between equally long sequences are common; the others are random empty cells.
     */
    private static Cell pickMove(ReferenceGameState state, Cell myLast, Random random) {
        if (myLast != null && random.nextBoolean()) {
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
        List<Cell> empty = new ArrayList<>();
        for (int r = 0; r < state.getBoardRows(); r++) {
            for (int c = 0; c < state.getBoardCols(); c++) {
                if (state.getPiece(r, c) == null) {
                    empty.add(new Cell(r, c));
                }
            }
        }
        return empty.get(random.nextInt(empty.size()));
    }

    /** Empty board, or random pieces (possibly a won or full board) with probability 1/3. */
    private static Piece[][] randomStart(int rows, int cols, int connect, Random random) {
        Piece[][] board = new Piece[rows][cols];
        if (random.nextInt(3) == 0) {
            double fill = random.nextDouble() * 0.6;
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    if (random.nextDouble() < fill) {
                        board[r][c] = random.nextBoolean() ? Piece.X : Piece.O;
                    }
                }
            }
        }
        return board;
    }

    private static Piece[][] copy(Piece[][] board) {
        Piece[][] copy = new Piece[board.length][];
        for (int i = 0; i < board.length; i++) {
            copy[i] = board[i].clone();
        }
        return copy;
    }

    private static String json(ReferenceGameState state) throws JsonProcessingException {
        return MAPPER.writeValueAsString(state.toDTO());
    }

    private static String json(GameState state) throws JsonProcessingException {
        return MAPPER.writeValueAsString(state);
    }

    @Test
    public void updated_sequences_of_new_and_copied_states_are_empty() {
        GameState state = TestPositions.emptyState(5, 3);
        assertTrue(state.getUpdatedSequences().isEmpty());
        GameState next = state.next(new Cell(2, 2));
        assertEquals(1, next.getUpdatedSequences().size());
        assertTrue(next.getCopy().getUpdatedSequences().isEmpty());
        assertSame(Piece.O, next.getNextPlayer());
    }
}
