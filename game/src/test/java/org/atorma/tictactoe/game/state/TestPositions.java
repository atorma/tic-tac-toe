package org.atorma.tictactoe.game.state;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Generators of reproducible game positions for tests. All returned states are independent copies. */
public final class TestPositions {

    private TestPositions() {
    }

    public static GameState emptyState(int size, int connect) {
        return GameState.builder()
                .setBoard(new Piece[size][size])
                .setConnectHowMany(connect)
                .setNextPlayer(Piece.X)
                .build();
    }

    /**
     * Plays a game where every move is a random empty cell next to an occupied cell
     * (the first move is a random cell) and returns the states before each move,
     * i.e. all states of the game that are not at the end.
     */
    public static List<GameState> randomNearbyGame(int size, int connect, Random random) {
        List<GameState> states = new ArrayList<>();
        GameState state = emptyState(size, connect);
        while (!state.isAtEnd()) {
            states.add(state.getCopy());
            state.update(randomNearbyMove(state, random));
        }
        return states;
    }

    /** A random empty cell next to an occupied cell, or any random empty cell if there are none. */
    public static Cell randomNearbyMove(GameState state, Random random) {
        List<Cell> nearby = new ArrayList<>(emptyCellsNextToOccupied(state));
        if (nearby.isEmpty()) {
            return state.getAllowedMoves().get(random.nextInt(state.getAllowedMoves().size()));
        }
        return nearby.get(random.nextInt(nearby.size()));
    }

    /** Empty cells next to occupied cells in row-major order. */
    public static List<Cell> emptyCellsNextToOccupied(GameState state) {
        List<Cell> cells = new ArrayList<>();
        for (int r = 0; r < state.getBoardRows(); r++) {
            for (int c = 0; c < state.getBoardCols(); c++) {
                if (state.getPiece(r, c) == null && hasOccupiedNeighbour(state, r, c)) {
                    cells.add(new Cell(r, c));
                }
            }
        }
        return cells;
    }

    private static boolean hasOccupiedNeighbour(GameState state, int row, int col) {
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                int r = row + dr;
                int c = col + dc;
                if ((dr != 0 || dc != 0) && r >= 0 && r < state.getBoardRows() && c >= 0 && c < state.getBoardCols()
                        && state.getPiece(r, c) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Places pieces X, O, X, ... on random cells anywhere on the board, skipping cells where the piece would win,
     * until there are {@code numPieces} pieces. Returns null if no non-winning move was left before that.
     */
    public static GameState randomFill(int size, int connect, int numPieces, Random random) {
        GameState state = emptyState(size, connect);
        while (state.getNumPieces() < numPieces) {
            List<Cell> moves = new ArrayList<>(state.getAllowedMoves());
            Collections.shuffle(moves, random);
            Cell nonWinning = null;
            for (Cell move : moves) {
                if (state.next(move).getWinner() == null) {
                    nonWinning = move;
                    break;
                }
            }
            if (nonWinning == null) {
                return null;
            }
            state.update(nonWinning);
        }
        return state.isAtEnd() ? null : state;
    }

    /**
     * A position rich in threats: a few random pieces plus several lines of 2 to at most {@code connect - 1} pieces of
     * one side, some with a gap of one empty cell, some blocked at one end by the other side. Many lines start at an edge
     * or a corner of the board, and many start near the previous line with the same side, so that lines cross.
     * Some lines are pairs of {@code connect - 3} pieces meeting at an empty cell.
     * The side to move is random. Returns null if the position has a winner.
     */
    public static GameState withThreats(int size, int connect, Random random) {
        Piece[][] board = new Piece[size][size];
        for (int i = random.nextInt(2 * size); i > 0; i--) {
            board[random.nextInt(size)][random.nextInt(size)] = random.nextBoolean() ? Piece.X : Piece.O;
        }
        // Lines no longer than this, so that some positions have only short lines that can make wins in three turns
        int longest = 2 + random.nextInt(Math.max(1, connect - 2));
        Piece piece = Piece.X;
        int r = 0;
        int c = 0;
        for (int line = 1 + random.nextInt(5); line > 0; line--) {
            if (random.nextBoolean()) {
                // Near the previous line, with the same side
                r += random.nextInt(5) - 2;
                c += random.nextInt(5) - 2;
            } else {
                piece = random.nextBoolean() ? Piece.X : Piece.O;
                r = random.nextInt(size);
                c = random.nextInt(size);
                switch (random.nextInt(3)) {
                    case 0 -> { r = random.nextBoolean() ? 0 : size - 1; c = random.nextBoolean() ? 0 : size - 1; }
                    case 1 -> r = random.nextBoolean() ? 0 : size - 1;
                    default -> c = random.nextBoolean() ? 0 : size - 1;
                }
            }
            int[] step = {-1, 0, 1};
            int dr = step[random.nextInt(3)];
            int dc = dr == 0 ? (random.nextBoolean() ? 1 : -1) : step[random.nextInt(3)];
            if (random.nextInt(3) == 0) {
                // Two lines of connect - 3 pieces pointing at the empty cell (r, c), e.g. a win in three turns
                int dr2 = dc;
                int dc2 = -dr; // At right angles, or at 45 degrees below
                if (random.nextBoolean()) {
                    dr2 = Integer.signum(dr + dc);
                    dc2 = Integer.signum(dc - dr);
                }
                for (int k = 1; k <= connect - 3; k++) {
                    set(board, r + k * dr, c + k * dc, piece);
                    set(board, r + k * dr2, c + k * dc2, piece);
                }
                set(board, r, c, null);
                continue;
            }
            int pieces = 2 + random.nextInt(longest - 1);
            int gap = random.nextInt(3) == 0 ? 1 + random.nextInt(pieces - 1) : -1;
            if (random.nextInt(3) == 0) {
                set(board, r - dr, c - dc, piece.other());
            }
            for (int k = 0; k < pieces + (gap > 0 ? 1 : 0); k++) {
                set(board, r + k * dr, c + k * dc, k == gap ? null : piece);
            }
        }
        GameState state = GameState.builder()
                .setBoard(board)
                .setConnectHowMany(connect)
                .setNextPlayer(random.nextBoolean() ? Piece.X : Piece.O)
                .build();
        return state.getWinner() != null || state.isAtEnd() ? null : state;
    }

    private static void set(Piece[][] board, int row, int col, Piece piece) {
        if (row >= 0 && row < board.length && col >= 0 && col < board[row].length) {
            board[row][col] = piece;
        }
    }

    /** All states reachable from the empty board that are not at the end, each once. */
    public static List<GameState> allNonEndStates(int size, int connect) {
        List<GameState> result = new ArrayList<>();
        collect(emptyState(size, connect), new HashSet<>(), result);
        return result;
    }

    private static void collect(GameState state, Set<String> seen, List<GameState> result) {
        if (state.isAtEnd() || !seen.add(state.getStringRepresentation() + state.getNextPlayer())) {
            return;
        }
        result.add(state);
        for (Cell move : state.getAllowedMoves()) {
            collect(state.next(move), seen, result);
        }
    }

    /** The same position with the given side to move. */
    public static GameState withNextPlayer(GameState state, Piece nextPlayer) {
        return GameState.builder().setTemplate(state).setNextPlayer(nextPlayer).build();
    }
}
