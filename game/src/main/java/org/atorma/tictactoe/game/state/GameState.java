package org.atorma.tictactoe.game.state;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.*;

/**
 * A representation of a game state.
 */
public class GameState {

    private int connectHowMany;
    private Board board;
    private Piece nextPlayer;
    // Allowed moves sorted by row, then column, computed when first asked for; not copied by getCopy()
    private List<Cell> allowedMoves;
    private List<Cell> allowedMovesView;
    private Sequence longestSequenceX;
    private Sequence longestSequenceO;
    // The move of the last update, null if none; see getUpdatedSequences()
    private Cell lastUpdate;


    public static Builder builder() {
        return new GameState.Builder();
    }

    private GameState() {}


    /**
     * Returns a new state object resulting from a move to given position.
     *
     * @see
     * #update(Cell)
     */
    public GameState next(Cell position) {
        GameState next = this.getCopy();
        next.update(position);
        return next;
    }

    /**
     * Updates THIS state with the given move.
     *
     * @see
     * #next(Cell)
     */
    public void update(Cell position) {
        if (!isAllowed(position)) {
            throw new IllegalArgumentException("Illegal move: " + position);
        }

        Piece piece = nextPlayer;
        board.set(position, piece);

        nextPlayer = piece.other();

        findSequencesThatCrossCell(position, piece);

        if (allowedMoves != null) {
            allowedMoves.remove(indexOfAllowedMove(position));
        }
    }

    public GameState getCopy() {
        GameState nextState = new GameState();
        nextState.connectHowMany = this.connectHowMany;
        nextState.nextPlayer = this.nextPlayer;
        nextState.board = copyBoard();
        nextState.longestSequenceX = this.longestSequenceX;
        nextState.longestSequenceO = this.longestSequenceO;
        return nextState;
    }

    public Board copyBoard() {
        return this.board.copy();
    }


    public int getBoardRows() {
        return board.getNumRows();
    }

    public int getBoardCols() {
        return board.getNumCols();
    }

    public int getNumPieces() {
        return board.getNumPieces();
    }

    public Piece getPiece(int row, int col) {
        return board.get(row, col);
    }

    public Piece getPiece(Cell position) {
        return board.get(position);
    }


    public int getConnectHowMany() {
        return connectHowMany;
    }

    public Piece getNextPlayer() {
        return nextPlayer;
    }


    /**
     * Checks whether a move in the given cell is allowed,
     * i.e. the cell is within the board's boundaries and unoccupied.
     *
     * @param cell
     *  a cell
     * @return
     *  true if the move to the cell is allowed
     */
    public boolean isAllowed(Cell cell) {
        if (cell == null ) {
            return false;
        } else if (isAtEnd()) {
            return false;
        }

        if (cell.getRow() >= 0 && cell.getRow() < getBoardRows()
                && cell.getColumn() >= 0 && cell.getColumn() < getBoardCols()
                && getPiece(cell) == null) {
            return true;
        } else {
            return false;
        }
    }

    /** Returns allowed moves sorted first by row, then by column. */
    public List<Cell> getAllowedMoves() {
        if (isAtEnd()) {
            return Collections.emptyList();
        }
        List<Cell> view = allowedMovesView;
        if (view == null) {
            checkAllowedMoves();
            view = allowedMovesView;
        }
        return view;
    }

    /**
     * Same as {@code Collections.binarySearch(allowedMoves, position, new CellRowOrderComparator())},
     * comparing the cells' row-major board indices.
     */
    private int indexOfAllowedMove(Cell position) {
        int cols = getBoardCols();
        int key = position.row * cols + position.column;
        int low = 0;
        int high = allowedMoves.size() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            Cell cell = allowedMoves.get(mid);
            int midKey = cell.row * cols + cell.column;
            if (midKey < key) {
                low = mid + 1;
            } else if (midKey > key) {
                high = mid - 1;
            } else {
                return mid;
            }
        }
        return -(low + 1);
    }

    private void checkAllowedMoves() {
        List<Cell> moves = new ArrayList<>(getBoardRows()*getBoardCols() - getNumPieces());

        if (getWinner() == null) {
            for (int i = 0; i < getBoardRows(); i++) {
                for (int j = 0; j < getBoardCols(); j++) {
                    if (board.get(i, j) == null) {
                        moves.add(Cell.of(i, j));
                    }
                }
            }
        }

        allowedMoves = moves;
        allowedMovesView = Collections.unmodifiableList(moves);
    }


    public boolean isTie() {
        return getWinner() == null && getNumPieces() == getBoardRows()*getBoardCols();
    }

    public boolean isAtEnd() {
        return getWinner() != null || isTie();
    }

    /**
     * Returns the winner of this game (if any). The winning sequence
     * is obtained using {@link #getLongestSequence(Piece)}.
     *
     * @return
     *  the winner of this game, null if no winner
     *
     * @see #getLongestSequence(Piece)
     */
    public Piece getWinner() {
        if (longestSequenceX.getLength() >= connectHowMany) {
            return Piece.X;
        } else if (longestSequenceO.getLength() >= connectHowMany) {
            return Piece.O;
        } else {
            return null;
        }
    }

    /**
     * Returns sequences that were updated as a result of the previous move.
     *
     * @return
     *  sequences updated in the previous move; empty if this state object has not been updated with a move,
     *  e.g. a newly built, copied or deserialized state
     */
    public Set<Sequence> getUpdatedSequences() {
        if (lastUpdate == null) {
            return Set.of();
        }
        // The board has not changed since the move
        int row = lastUpdate.row;
        int col = lastUpdate.column;
        SequenceProbe probe = probe(row, col, board.get(row, col), new SequenceProbe());
        return Collections.unmodifiableSet(probe.toSequenceSet());
    }

    public Sequence getLongestSequence(Piece player) {
        if (player == Piece.X) {
            return longestSequenceX;
        } else if ( player == Piece.O) {
            return longestSequenceO;
        } else {
            throw new IllegalArgumentException("Invalid piece " + player);
        }
    }

    /**
     * Finds all sequences by going through the entire board. As a side effect, the longest sequences
     * returned by {@link #getLongestSequence(Piece)} are recomputed, which may select a different one
     * among equally long sequences than before.
     *
     * @return
     *  the sequences of each side, in the order of the board scan (see {@link #findSequencesFromScratch})
     */
    public Map<Piece, List<Sequence>> getAllSequences() {
        Map<Piece, List<Sequence>> allSequences = new HashMap<>();
        for (Piece piece : Piece.values()) {
            allSequences.put(piece, new ArrayList<>());
        }
        Scan scan = new Scan();
        scan.allSequences = allSequences;
        findSequencesFromScratch(scan);
        return allSequences;
    }

    /**
     * Returns the longest of the given side's sequences that has a free end, i.e. an empty cell on the board right
     * before its start or right after its end along its direction (for a one-cell sequence, any empty neighbouring
     * cell). Among equally long such sequences, returns the first one in {@link #getAllSequences()}, so the result
     * is the first sequence with a free end in that list sorted by decreasing length with a stable sort.
     * <p>
     * Like {@link #getAllSequences()}, this goes through the entire board and recomputes the longest sequences
     * of both sides, but allocates only the sequences it keeps.
     *
     * @return
     *  the sequence, or null if the side has no sequence with a free end
     */
    public Sequence findLongestSequenceWithFreeEnd(Piece piece) {
        if (piece == null) {
            throw new NullPointerException("Null piece");
        }
        Scan scan = new Scan();
        scan.freeEndPiece = piece;
        findSequencesFromScratch(scan);
        return scan.longestWithFreeEnd;
    }

    /** What to collect in {@link #findSequencesFromScratch(Scan)} besides the longest sequences. */
    private static final class Scan {
        // If not null, collects all sequences
        Map<Piece, List<Sequence>> allSequences;
        // If not null, finds this side's longest sequence with a free end
        Piece freeEndPiece;
        Sequence longestWithFreeEnd;
        int longestWithFreeEndLength;
    }

    private void findSequencesFromScratch() {
        findSequencesFromScratch(new Scan());
    }

    /**
     * Finds the longest sequences by going through the entire game board (4 times): rows from the top, each left
     * to right; columns from the left, each top down; upper left to lower right diagonals starting from the top row
     * left to right, then from the left column top down; upper right to lower left diagonals starting from the top
     * row right to left, then from the right column top down. Of equally long sequences, the first one found is kept.
     *
     * @see #findSequencesThatCrossCell(Cell, Piece)
     */
    private void findSequencesFromScratch(Scan scan) {
        longestSequenceX = new Sequence(null, null);
        longestSequenceO = new Sequence(null, null);
        int rows = getBoardRows();
        int cols = getBoardCols();

        for (int i = 0; i < rows; i++) {
            findSequencesInLine(i, 0, HORIZONTAL, cols, scan);
        }
        for (int j = 0; j < cols; j++) {
            findSequencesInLine(0, j, VERTICAL, rows, scan);
        }
        for (int j = 0; j < cols; j++) { // Upper half
            findSequencesInLine(0, j, LEFT_RIGHT_DIAGONAL, Math.min(rows, cols - j), scan);
        }
        for (int i = 1; i < rows; i++) { // Lower half
            findSequencesInLine(i, 0, LEFT_RIGHT_DIAGONAL, Math.min(rows - i, cols), scan);
        }
        for (int j = cols - 1; j >= 0; j--) { // Upper half
            findSequencesInLine(0, j, RIGHT_LEFT_DIAGONAL, Math.min(rows, j + 1), scan);
        }
        for (int i = 1; i < rows; i++) { // Lower half
            findSequencesInLine(i, cols - 1, RIGHT_LEFT_DIAGONAL, Math.min(rows - i, cols), scan);
        }
    }

    private static final int HORIZONTAL = Sequence.Direction.HORIZONTAL.ordinal();
    private static final int VERTICAL = Sequence.Direction.VERTICAL.ordinal();
    private static final int LEFT_RIGHT_DIAGONAL = Sequence.Direction.LEFT_RIGHT_DIAGONAL.ordinal();
    private static final int RIGHT_LEFT_DIAGONAL = Sequence.Direction.RIGHT_LEFT_DIAGONAL.ordinal();

    /** Records the sequences on the line of {@code length} cells from (row, col) in direction {@code d}. */
    private void findSequencesInLine(int row, int col, int d, int length, Scan scan) {
        int dr = SequenceProbe.ROW_STEP[d];
        int dc = SequenceProbe.COL_STEP[d];
        int start = 0;
        Piece current = board.get(row, col);
        for (int k = 1; k < length; k++) {
            Piece piece = board.get(row + k * dr, col + k * dc);
            if (piece != current) {
                recordSequence(current, row + start * dr, col + start * dc, d, k - start, scan);
                start = k;
                current = piece;
            }
        }
        recordSequence(current, row + start * dr, col + start * dc, d, length - start, scan);
    }

    private void recordSequence(Piece piece, int row, int col, int d, int length, Scan scan) {
        if (piece == null) return;

        Sequence sequence = null;
        if (piece == Piece.X) {
            if (longestSequenceX.getLength() < length) {
                sequence = newSequence(row, col, d, length);
                longestSequenceX = sequence;
            }
        } else {
            if (longestSequenceO.getLength() < length) {
                sequence = newSequence(row, col, d, length);
                longestSequenceO = sequence;
            }
        }

        if (scan.allSequences != null) {
            if (sequence == null) {
                sequence = newSequence(row, col, d, length);
            }
            scan.allSequences.get(piece).add(sequence);
        }

        if (piece == scan.freeEndPiece && length > scan.longestWithFreeEndLength && hasFreeEnd(row, col, d, length)) {
            scan.longestWithFreeEnd = sequence != null ? sequence : newSequence(row, col, d, length);
            scan.longestWithFreeEndLength = length;
        }
    }

    private static Sequence newSequence(int row, int col, int d, int length) {
        int steps = length - 1;
        return new Sequence(Cell.of(row, col),
                Cell.of(row + steps * SequenceProbe.ROW_STEP[d], col + steps * SequenceProbe.COL_STEP[d]));
    }

    /** See {@link #findLongestSequenceWithFreeEnd(Piece)}. */
    private boolean hasFreeEnd(int row, int col, int d, int length) {
        if (length == 1) {
            for (int dr = -1; dr <= 1; dr++) {
                for (int dc = -1; dc <= 1; dc++) {
                    if ((dr != 0 || dc != 0) && isEmptyCell(row + dr, col + dc)) {
                        return true;
                    }
                }
            }
            return false;
        }
        int dr = SequenceProbe.ROW_STEP[d];
        int dc = SequenceProbe.COL_STEP[d];
        return isEmptyCell(row - dr, col - dc) || isEmptyCell(row + length * dr, col + length * dc);
    }

    private boolean isEmptyCell(int row, int col) {
        return row >= 0 && row < board.getNumRows() && col >= 0 && col < board.getNumCols() && board.get(row, col) == null;
    }


    /**
     * After a move (assuming sequences are up-to-date) we can update sequences by
     * just looking in all the directions starting from the updated cell until
     * we hit a different piece.
     *
     * @param lastMove
     *  an updated cell (all found sequences cross this cell)
     */
    private void findSequencesThatCrossCell(Cell lastMove, Piece piece) {
        int row = lastMove.row;
        int col = lastMove.column;
        Sequence longest = piece == Piece.X ? longestSequenceX : longestSequenceO;

        // Directions in the order of Sequence.Direction; a sequence replaces the longest one only if strictly
        // longer, so on ties the first direction wins
        for (int d = 0; d < SequenceProbe.NUM_DIRECTIONS; d++) {
            int dr = SequenceProbe.ROW_STEP[d];
            int dc = SequenceProbe.COL_STEP[d];
            int after = countPieces(row, col, dr, dc, piece);
            int before = countPieces(row, col, -dr, -dc, piece);
            int length = before + after + 1;
            if (longest.getLength() < length) {
                longest = new Sequence(Cell.of(row - before * dr, col - before * dc),
                        Cell.of(row + after * dr, col + after * dc));
            }
        }

        if (piece == Piece.X) {
            longestSequenceX = longest;
        } else {
            longestSequenceO = longest;
        }

        lastUpdate = lastMove;
    }

    /** Number of consecutive cells with {@code piece} from the cell next to (row, col) in direction (dr, dc). */
    private int countPieces(int row, int col, int dr, int dc, Piece piece) {
        int rows = board.getNumRows();
        int cols = board.getNumCols();
        int count = 0;
        int r = row + dr;
        int c = col + dc;
        while (r >= 0 && r < rows && c >= 0 && c < cols && board.get(r, c) == piece) {
            count++;
            r += dr;
            c += dc;
        }
        return count;
    }


    /**
     * Finds the sequences that would cross the given cell if {@code piece} were placed there,
     * without modifying this state and without allocating.
     * <p>
     * For an empty cell, the sequences are the same as {@code next(cell).getUpdatedSequences()}
     * when {@code piece} is the next player (see {@link SequenceProbe#toSequenceSet()}). The cell
     * itself is not read, so the result for an occupied cell is as if its piece were replaced.
     *
     * @param row
     *  row of the cell, must be on the board
     * @param col
     *  column of the cell, must be on the board
     * @param piece
     *  piece to place, not null
     * @param result
     *  object to write the result to, overwriting earlier contents
     * @return
     *  {@code result}
     */
    public SequenceProbe probe(int row, int col, Piece piece, SequenceProbe result) {
        int rows = board.getNumRows();
        int cols = board.getNumCols();
        result.row = row;
        result.col = col;

        for (int d = 0; d < SequenceProbe.NUM_DIRECTIONS; d++) {
            int dr = SequenceProbe.ROW_STEP[d];
            int dc = SequenceProbe.COL_STEP[d];

            int count = 0;
            boolean free = false;
            int r = row + dr;
            int c = col + dc;
            while (r >= 0 && r < rows && c >= 0 && c < cols) {
                Piece p = board.get(r, c);
                if (p != piece) {
                    free = p == null;
                    break;
                }
                count++;
                r += dr;
                c += dc;
            }
            result.after[d] = count;
            result.freeAfter[d] = free;

            count = 0;
            free = false;
            r = row - dr;
            c = col - dc;
            while (r >= 0 && r < rows && c >= 0 && c < cols) {
                Piece p = board.get(r, c);
                if (p != piece) {
                    free = p == null;
                    break;
                }
                count++;
                r -= dr;
                c -= dc;
            }
            result.before[d] = count;
            result.freeBefore[d] = free;
        }

        return result;
    }


    public String getStringRepresentation() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < board.getNumRows(); i++) {
            for (int j = 0; j < board.getNumCols(); j++) {
                Piece piece = board.get(new Cell(i, j));
                String marker;
                if (piece == Piece.X) {
                    marker = " X ";
                } else if (piece == Piece.O) {
                    marker = " O ";
                } else {
                    marker = " - ";
                }
                sb.append(marker);
            }
            sb.append("\n");
        }
        sb.append("\n");
        return sb.toString();
    }

    public void print() {
        System.out.println(getStringRepresentation());
    }

    public ListIterator<Cell> getIterator(Cell cell, Sequence.Direction direction) {
        switch (direction) {
            case HORIZONTAL:
                return new HorizontalIterator(cell);
            case VERTICAL:
                return new VerticalIterator(cell);
            case LEFT_RIGHT_DIAGONAL:
                return new LeftRightDiagonalIterator(cell);
            case RIGHT_LEFT_DIAGONAL:
                return new RightLeftDiagonalIterator(cell);
            default:
                throw new IllegalArgumentException("Invalid direction");
        }
    }

    @JsonValue
    public GameStateDTO toDTO() {
        return new GameStateDTO(this.connectHowMany, this.board, this.nextPlayer);
    }

    @JsonCreator
    public GameState(GameStateDTO gameStateDTO) {
        this.connectHowMany = gameStateDTO.connectHowMany();
        this.board = gameStateDTO.board();
        this.nextPlayer = gameStateDTO.nextPlayer();
        this.findSequencesFromScratch();
    }

    private abstract static class IteratorBase implements ListIterator<Cell> {
        protected int row;
        protected int col;

        public final Cell current() {
            return new Cell(row, col);
        }

        public final Cell next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            updateNext();
            return new Cell(row, col);
        }

        /** Update row and column indices to the next position. */
        protected abstract void updateNext();

        public final Cell previous() {
            if (!hasPrevious()) {
                throw new NoSuchElementException();
            }
            updatePrevious();
            return new Cell(row, col);
        }

        /** Update row and column indices to the previous position. */
        protected abstract void updatePrevious();

        public void remove() {
            throw new UnsupportedOperationException();
        }

        public void set(Cell cell) {
            throw new UnsupportedOperationException();
        }

        public void add(Cell cell) {
            throw new UnsupportedOperationException();
        }
    }

    /** Iterates horizontally starting from the given position. */
    private class HorizontalIterator extends IteratorBase {

        private HorizontalIterator(Cell cell) {
            this(cell.row, cell.column);
        }

        private HorizontalIterator(int row, int col) {
            this.row = row;
            this.col = col;
        }

        public int nextIndex() {
            return col + 1;
        }

        public int previousIndex() {
            return col - 1;
        }

        public boolean hasNext() {
            return nextIndex() < getBoardCols();
        }

        public boolean hasPrevious() {
            return previousIndex() >= 0;
        }

        protected void updateNext() {
            col++;
        }

        protected void updatePrevious() {
            col--;
        }

    }

    /** Iterates vertically starting from the given position. */
    private class VerticalIterator extends IteratorBase {

        private VerticalIterator(Cell cell) {
            this(cell.row, cell.column);
        }

        private VerticalIterator(int row, int col) {
            this.row = row;
            this.col = col;
        }

        public int nextIndex() {
            return row + 1;
        }

        public int previousIndex() {
            return row - 1;
        }

        public boolean hasNext() {
            return nextIndex() < getBoardRows();
        }

        public boolean hasPrevious() {
            return previousIndex() >= 0;
        }

        protected void updateNext() {
            row++;
        }

        protected void updatePrevious() {
            row--;
        }

    }

    /** Iterates diagonally in upper left - lower right manner starting from the given position. */
    private class LeftRightDiagonalIterator extends IteratorBase {
        private int k;
        private final int diagLength;

        private LeftRightDiagonalIterator(Cell cell) {
            this(cell.row, cell.column);
        }

        private LeftRightDiagonalIterator(int row, int col) {
            this.row = row;
            this.col = col;
            this.k = Math.min(row, col);
            int firstRow = row - k;
            int firstCol = col - k;
            diagLength = Math.min(getBoardRows() - firstRow, getBoardCols() - firstCol);
        }

        public int nextIndex() {
            return k + 1;
        }

        public int previousIndex() {
            return k - 1;
        }

        public boolean hasNext() {
            return nextIndex() < diagLength;
        }

        public boolean hasPrevious() {
            return previousIndex() >= 0;
        }

        protected void updateNext() {
            k++;
            row++;
            col++;
        }

        protected void updatePrevious() {
            k--;
            row--;
            col--;
        }

    }

    /** Iterates diagonally in upper right - lower left manner starting from the given position. */
    private class RightLeftDiagonalIterator extends IteratorBase {
        private int k;
        private final int diagLength;

        private RightLeftDiagonalIterator(Cell cell) {
            this(cell.row, cell.column);
        }

        private RightLeftDiagonalIterator(int row, int col) {
            this.row = row;
            this.col = col;
            this.k = Math.min(row, getBoardCols() - 1 - col);
            int firstRow = row - k;
            int firstCol = col + k;
            diagLength = Math.min(getBoardRows() - firstRow, firstCol + 1);
        }

        public int nextIndex() {
            return k + 1;
        }

        public int previousIndex() {
            return k - 1;
        }

        public boolean hasNext() {
            return nextIndex() < diagLength;
        }

        public boolean hasPrevious() {
            return previousIndex() >= 0;
        }

        protected void updateNext() {
            k++;
            row++;
            col--;
        }

        protected void updatePrevious() {
            k--;
            row--;
            col++;
        }

    }

    public static class Builder {

        private Integer connectHowMany = null;
        private Piece[][] board = null;
        private Piece nextPlayer = null;
        private GameState template = null;

        /**
         * @param connectHowMany
         *  how many pieces need to be connected to win
         * @return
         *  this
         */
        public Builder setConnectHowMany(int connectHowMany) {
            this.connectHowMany = connectHowMany;
            return this;
        }

        /**
         * @param board
         *  state of the game board
         * @return
         *  this
         */
        public Builder setBoard(Piece[][] board) {
            this.board = board;
            return this;
        }

        /**
         * @param nextPlayer
         *  player whose turn is next
         * @return
         *  this
         */
        public Builder setNextPlayer(Piece nextPlayer) {
            this.nextPlayer = nextPlayer;
            return this;
        }

        /**
         * @param template
         *  template with which to initialize the new state
         * @return
         *  this
         */
        public Builder setTemplate(GameState template) {
            this.template = template;
            return this;
        }

        public GameState build() {
            GameState state;
            boolean fullInit;

            if (template != null) {
                state = template.getCopy();
                fullInit = false;
                if (board != null) {
                    state.board = new DenseArrayBoard(board);
                    fullInit = true;
                }
                if (connectHowMany != null) {
                    state.connectHowMany = connectHowMany;
                }
                if (nextPlayer != null) {
                    state.nextPlayer = nextPlayer;
                }
            } else {
                if (board == null) {
                    throw new IllegalArgumentException("Initial board is undefined");
                }
                if (connectHowMany == null) {
                    throw new IllegalArgumentException("Number of pieces to connect to win is undefined");
                }
                if (nextPlayer == null) {
                    throw new IllegalArgumentException("Next player is undefined");
                }

                state = new GameState();
                fullInit = true;
                state.nextPlayer = nextPlayer;
                state.board = new DenseArrayBoard(board);
                state.connectHowMany = connectHowMany;

            }

            if (fullInit) {
                state.findSequencesFromScratch();
            }

            return state;
        }
    }
}
