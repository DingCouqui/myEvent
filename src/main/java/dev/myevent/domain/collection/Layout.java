package dev.myevent.domain.collection;

/** One-based positions in row-major order. Lists have one column. */
public record Layout(int rows, int columns) {
    public static final Layout GRID = new Layout(5, 5);

    public Layout {
        if (rows < 1 || columns < 1 || (long) rows * columns > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid layout dimensions");
        }
    }

    public static Layout list(int size) {
        return new Layout(size, 1);
    }

    public int size() {
        return rows * columns;
    }

    public int position(int row, int column) {
        if (row < 1 || row > rows || column < 1 || column > columns) {
            throw new IndexOutOfBoundsException("Position outside layout");
        }
        return (row - 1) * columns + column;
    }
}
