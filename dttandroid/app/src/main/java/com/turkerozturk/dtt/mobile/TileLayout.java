package com.turkerozturk.dtt.mobile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Dense row-major placement. A zero span tracks the entire width or visible height. */
final class TileLayout {
    static final class Cell {
        final int x, y, w, h;
        Cell(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    private final int columns, viewportRows;
    private final List<Integer> occupied = new ArrayList<>();
    private final Map<Integer, Integer> start = new HashMap<>();

    TileLayout(int columns, int viewportRows) {
        this.columns = columns;
        this.viewportRows = viewportRows;
    }

    int rows() { return occupied.size(); }

    Cell place(int width, int height) {
        int w = width == 0 ? columns : Math.min(width, columns);
        int h = height == 0 ? viewportRows : height;
        int size = h * (columns + 1) + w;
        // Adding tiles can never open a previously rejected row for the same shape.
        for (int y = start.getOrDefault(size, 0); ; y++) {
            int blocked = 0;
            for (int i = y; i < y + h && i < rows(); i++) blocked |= occupied.get(i);
            for (int x = 0; x + w <= columns; x++) {
                int mask = ((1 << w) - 1) << x;
                if ((blocked & mask) != 0) continue;
                while (rows() < y + h) occupied.add(0);
                for (int i = y; i < y + h; i++) occupied.set(i, occupied.get(i) | mask);
                start.put(size, y);
                return new Cell(x, y, w, h);
            }
        }
    }
}
