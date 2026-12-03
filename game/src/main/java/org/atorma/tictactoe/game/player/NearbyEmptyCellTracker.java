package org.atorma.tictactoe.game.player;

import org.atorma.tictactoe.game.state.Cell;
import org.atorma.tictactoe.game.state.GameState;

import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Set;

public class NearbyEmptyCellTracker {
    private final int allowedDistance;
    private final Set<Cell> emptyCellsNearOccupied;
    // The same set as emptyCellsNearOccupied if indexed, otherwise null
    private final IndexedCellSet indexedCells;

    /** A tracker whose cells are iterated in the order of a {@link HashSet} built by the same adds and removes. */
    public NearbyEmptyCellTracker(GameState initialState, int allowedDistance) {
        this(initialState, allowedDistance, false);
    }

    /**
     * @param indexed
     *  if true, the cells are kept in an array for constant time {@link #getEmptyCellNearOccupied(int)}, and their
     *  iteration order is unspecified (it is not that of a {@code HashSet}). Use this only if the order does not
     *  matter, e.g. for picking a uniformly random cell.
     */
    public NearbyEmptyCellTracker(GameState initialState, int allowedDistance, boolean indexed) {
        if (allowedDistance <= 0) {
            throw new IllegalArgumentException("Allowed distance " + allowedDistance + " invalid, must be >= 1");
        }
        this.allowedDistance = allowedDistance;
        if (indexed) {
            indexedCells = new IndexedCellSet(initialState.getBoardRows(), initialState.getBoardCols());
            emptyCellsNearOccupied = indexedCells;
        } else {
            indexedCells = null;
            emptyCellsNearOccupied = new HashSet<>();
        }

        init(initialState);
    }

    public int getAllowedDistance() {
        return allowedDistance;
    }

    public Set<Cell> getEmptyCellsNearOccupied() {
        return Collections.unmodifiableSet(this.emptyCellsNearOccupied);
    }

    /** Same as {@code getEmptyCellsNearOccupied().size()}. */
    public int getNumEmptyCellsNearOccupied() {
        return emptyCellsNearOccupied.size();
    }

    /**
     * The cell at the given position in the iteration order of {@link #getEmptyCellsNearOccupied()},
     * i.e. {@code new ArrayList<>(getEmptyCellsNearOccupied()).get(index)}, without copying the cells.
     */
    public Cell getEmptyCellNearOccupied(int index) {
        if (index < 0 || index >= emptyCellsNearOccupied.size()) {
            throw new IndexOutOfBoundsException("Index " + index + ", size " + emptyCellsNearOccupied.size());
        }
        if (indexedCells != null) {
            return indexedCells.get(index);
        }
        Iterator<Cell> iterator = emptyCellsNearOccupied.iterator();
        for (int i = 0; i < index; i++) {
            iterator.next();
        }
        return iterator.next();
    }

    private void init(GameState initialState) {
        // At the end of a game no move is allowed, so no cell is added
        if (initialState.isAtEnd()) {
            return;
        }
        for (int row = 0; row < initialState.getBoardRows(); row++) {
            for (int col = 0; col < initialState.getBoardCols(); col++) {
                if (initialState.getPiece(row, col) != null) {
                    updateNearbyEmptyCellsAroundCell(initialState, row, col);
                }
            }
        }
    }

    /**
     * Updates empty cells near the given occupied cell in the given state.
     * The state does not have to include the move that occupied the cell if that
     * is the next move.
     *
     * @param state
     * @param occupied
     */
    public void addOccupiedCell(GameState state, Cell occupied) {
        if (occupied == null) {
            return;
        }
        emptyCellsNearOccupied.remove(occupied);
        if (!state.isAtEnd()) { // otherwise no move is allowed, so no cell is added
            updateNearbyEmptyCellsAroundCell(state, occupied.row, occupied.column);
        }
    }

    // Neighbours at distance d are (row + d * ROW_STEP[k], col + d * COL_STEP[k]), in this order
    private static final int[] ROW_STEP = {-1, -1, -1, 0, 0, 1, 1, 1};
    private static final int[] COL_STEP = {-1, 0, 1, -1, 1, -1, 0, 1};

    /** Adds the empty cells near (row, col) in a state that is not at the end. */
    private void updateNearbyEmptyCellsAroundCell(GameState state, int row, int col) {
        int rows = state.getBoardRows();
        int cols = state.getBoardCols();
        int maxDistance = Math.min(Math.max(rows - 1, cols - 1), allowedDistance);
        for (int d = 1; d <= maxDistance; d++) {
            for (int k = 0; k < ROW_STEP.length; k++) {
                int r = row + d * ROW_STEP[k];
                int c = col + d * COL_STEP[k];
                if (r >= 0 && r < rows && c >= 0 && c < cols && state.getPiece(r, c) == null) {
                    emptyCellsNearOccupied.add(Cell.of(r, c));
                }
            }
        }
    }

    /**
     * Set of cells on a board with constant time add, remove, contains and access by index.
     * Removing swaps the last cell into the removed one's place.
     */
    private static final class IndexedCellSet extends AbstractSet<Cell> {
        private final int rows;
        private final int cols;
        // Position + 1 of each board cell in cells, 0 if not in the set
        private final int[] positions;
        private Cell[] cells = new Cell[32];
        private int size;

        IndexedCellSet(int rows, int cols) {
            this.rows = rows;
            this.cols = cols;
            this.positions = new int[rows * cols];
        }

        private int boardIndex(Object o) {
            if (o instanceof Cell cell && cell.row >= 0 && cell.row < rows && cell.column >= 0 && cell.column < cols) {
                return cell.row * cols + cell.column;
            }
            return -1;
        }

        @Override
        public boolean add(Cell cell) {
            int i = boardIndex(cell);
            if (i < 0) {
                throw new IllegalArgumentException("Not on the board: " + cell);
            }
            if (positions[i] != 0) {
                return false;
            }
            if (size == cells.length) {
                cells = Arrays.copyOf(cells, size * 2);
            }
            cells[size++] = cell;
            positions[i] = size;
            return true;
        }

        @Override
        public boolean remove(Object o) {
            int i = boardIndex(o);
            if (i < 0 || positions[i] == 0) {
                return false;
            }
            int position = positions[i] - 1;
            positions[i] = 0;
            size--;
            if (position < size) {
                Cell last = cells[size];
                cells[position] = last;
                positions[last.row * cols + last.column] = position + 1;
            }
            cells[size] = null;
            return true;
        }

        @Override
        public boolean contains(Object o) {
            int i = boardIndex(o);
            return i >= 0 && positions[i] != 0;
        }

        Cell get(int index) {
            return cells[index];
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public Iterator<Cell> iterator() {
            return new Iterator<>() {
                private int next = 0;

                @Override
                public boolean hasNext() {
                    return next < size;
                }

                @Override
                public Cell next() {
                    if (next >= size) {
                        throw new NoSuchElementException();
                    }
                    return cells[next++];
                }
            };
        }
    }
}
