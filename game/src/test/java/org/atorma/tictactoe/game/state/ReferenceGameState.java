package org.atorma.tictactoe.game.state;

import java.util.*;

/**
 * Test-only copy of {@link GameState} as of commit f943945, before its sequence and allowed-move bookkeeping
 * was optimised, used as the reference in {@link GameStateEquivalenceTests}. The code is unchanged except for
 * the class name, the removed Jackson annotations and the removed {@code probe} method.
 */
public class ReferenceGameState {

    private int connectHowMany;
    private Board board;
    private Piece nextPlayer;
    private List<Cell> allowedMoves;
    private Sequence longestSequenceX;
    private Sequence longestSequenceO;
    private Set<Sequence> updatedSequences = new HashSet<>(4);
    private Map<Piece, List<Sequence>> allSequences;


    public static Builder builder() {
        return new ReferenceGameState.Builder();
    }

    private ReferenceGameState() {}


    /**
     * Returns a new state object resulting from a move to given position.
     *
     * @see
     * #update(Cell)
     */
    public ReferenceGameState next(Cell position) {
        ReferenceGameState next = this.getCopy();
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

        board.set(position, nextPlayer);

        nextPlayer = nextPlayer.other();

        findSequencesThatCrossCell(position);

        if (allowedMoves != null) {
            int positionIndex = Collections.binarySearch(allowedMoves, position, new CellRowOrderComparator());
            allowedMoves.remove(positionIndex);
        }
    }

    public ReferenceGameState getCopy() {
        ReferenceGameState nextState = new ReferenceGameState();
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
        if (allowedMoves == null) {
            checkAllowedMoves();
        }
        return Collections.unmodifiableList(allowedMoves);
    }

    private void checkAllowedMoves() {
        allowedMoves = new ArrayList<>(getBoardRows()*getBoardCols() - getNumPieces());

        if (getWinner() != null) {
            return;
        }

        for (int i = 0; i < getBoardRows(); i++) {
            for (int j = 0; j <getBoardCols(); j++) {
                Cell cell = new Cell(i, j);
                if (board.get(cell) == null) {
                    allowedMoves.add(cell);
                }
            }
        }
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
     *  sequences updated in the previous move, empty list of no previous move
     */
    public Set<Sequence> getUpdatedSequences() {
        return Collections.unmodifiableSet(updatedSequences);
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

    public Map<Piece, List<Sequence>> getAllSequences() {
        allSequences = new HashMap<>();
        for (Piece piece : Piece.values()) {
            allSequences.put(piece, new ArrayList<>());
        }
        findSequencesFromScratch();
        Map<Piece, List<Sequence>> retVal = allSequences;
        allSequences = null; // to prevent high memory consumption in case states are stored
        return retVal;
    }

    /**
     * Finds longest sequences by going through the entire game board (4 times).
     * If {@link #allSequences} is not null, finds also all sequences.
     *
     * @see #findSequencesThatCrossCell(Cell)
     */
    private void findSequencesFromScratch() {
        initLongestSequences();

        int checked = 0;
        for (int i = 0; i < getBoardRows(); i++) {
            HorizontalIterator iter = new HorizontalIterator(i, -1);
            checked += findSequencesInLine(iter);
        }
        assert checked == getBoardRows()*getBoardCols();

        checked = 0;
        for (int j = 0; j < getBoardCols(); j++) {
            VerticalIterator iter = new VerticalIterator(-1, j);
            checked += findSequencesInLine(iter);
        }
        assert checked == getBoardRows()*getBoardCols();

        checked = 0;
        for (int j = 0; j < getBoardCols(); j++) { // Upper half
            LeftRightDiagonalIterator iter = new LeftRightDiagonalIterator(-1, j-1);
            checked += findSequencesInLine(iter);
        }
        for (int i = 1; i < getBoardRows(); i++) { // Lower half
            LeftRightDiagonalIterator iter = new LeftRightDiagonalIterator(i-1, -1);
            checked += findSequencesInLine(iter);
        }
        assert checked == getBoardRows()*getBoardCols();

        checked = 0;
        for (int j = getBoardCols() - 1; j >= 0; j--) { // Upper half
            RightLeftDiagonalIterator iter = new RightLeftDiagonalIterator(-1, j+1);
            checked += findSequencesInLine(iter);
        }
        for (int i = 1; i < getBoardRows(); i++) { // Lower half
            RightLeftDiagonalIterator iter = new RightLeftDiagonalIterator(i-1, getBoardCols());
            checked += findSequencesInLine(iter);
        }
        assert checked == getBoardRows()*getBoardCols();

    }

    private void initLongestSequences() {
        longestSequenceX = new Sequence(null, null);
        longestSequenceO = new Sequence(null, null);
    }

    private int findSequencesInLine(Iterator<Cell> lineIterator) {
        Cell start = lineIterator.next();
        Cell prev;
        Cell end = start;
        Piece current = board.get(start);
        int checked = 1;

        while (lineIterator.hasNext()) {
            prev = end;
            end = lineIterator.next();
            Piece piece = board.get(end);
            if (piece != current) {
                recordSequence(current, new Sequence(start, prev));
                start = end;
                current = piece;
            }
            checked++;
        }
        recordSequence(current, new Sequence(start, end));

        return checked;
    }

    private void recordSequence(Piece piece, Sequence sequence) {
        if (piece == null) return;

        if (piece == Piece.X) {
            if (longestSequenceX.getLength() < sequence.getLength()) {
                longestSequenceX = sequence;
            }
        } else {
            if (longestSequenceO.getLength() < sequence.getLength()) {
                longestSequenceO = sequence;
            }
        }

        if (allSequences != null) {
            allSequences.get(piece).add(sequence);
        }
    }


    /**
     * After a move (assuming sequences are up-to-date) we can update sequences by
     * just looking in all the directions starting from the updated cell until
     * we hit a different piece.
     *
     * @param lastMove
     *  an updated cell (all found sequences cross this cell)
     */
    private void findSequencesThatCrossCell(Cell lastMove) {
        updatedSequences.clear();
        findSequencesThatCrossCell(lastMove, Sequence.Direction.HORIZONTAL);
        findSequencesThatCrossCell(lastMove, Sequence.Direction.VERTICAL);
        findSequencesThatCrossCell(lastMove, Sequence.Direction.LEFT_RIGHT_DIAGONAL);
        findSequencesThatCrossCell(lastMove, Sequence.Direction.RIGHT_LEFT_DIAGONAL);
    }

    private void findSequencesThatCrossCell(Cell lastMove, Sequence.Direction direction) {
        ListIterator<Cell> iter1 = getIterator(lastMove, direction);
        ListIterator<Cell> iter2 = getIterator(lastMove, direction);

        Piece piece = board.get(lastMove);

        Cell last = lastMove;
        while (iter1.hasNext()) {
            Cell next = iter1.next();
            if (board.get(next) != piece) {
                break;
            }
            last = next;
        }

        Cell first = lastMove;
        while (iter2.hasPrevious()) {
            Cell prev = iter2.previous();
            if (board.get(prev) != piece) {
                break;
            }
            first = prev;
        }

        Sequence sequence = new Sequence(first, last);
        updatedSequences.add(sequence);
        recordSequence(piece, sequence);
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

    public GameStateDTO toDTO() {
        return new GameStateDTO(this.connectHowMany, this.board, this.nextPlayer);
    }

    public ReferenceGameState(GameStateDTO gameStateDTO) {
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
        private ReferenceGameState template = null;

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
        public Builder setTemplate(ReferenceGameState template) {
            this.template = template;
            return this;
        }

        public ReferenceGameState build() {
            ReferenceGameState state;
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

                state = new ReferenceGameState();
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
