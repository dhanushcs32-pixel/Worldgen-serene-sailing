package com.sereneworldgen.handler;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

/**
 * Allows at most one sheep flock per 64 x 64 block cell.
 * Uses a primitive LongOpenHashSet to avoid boxing on chunk loads.
 * Not thread-safe: use from the server thread only.
 */
public final class FlockGrid {
    public static final int CELL_SHIFT = 6; // 64 blocks

    private final LongSet occupiedCells = new LongOpenHashSet();

    /** @return true if the cell containing this block position was free (and is now reserved). */
    public boolean tryReserve(int blockX, int blockZ) {
        int cellX = blockX >> CELL_SHIFT;
        int cellZ = blockZ >> CELL_SHIFT;
        long key = ((long) cellX << 32) | (cellZ & 0xFFFFFFFFL);
        return occupiedCells.add(key);
    }

    public boolean isReserved(int blockX, int blockZ) {
        int cellX = blockX >> CELL_SHIFT;
        int cellZ = blockZ >> CELL_SHIFT;
        long key = ((long) cellX << 32) | (cellZ & 0xFFFFFFFFL);
        return occupiedCells.contains(key);
    }

    public void addRawKey(long key) {
        occupiedCells.add(key);
    }

    public long[] toLongArray() {
        return occupiedCells.toLongArray();
    }

    public void clear() {
        occupiedCells.clear();
    }

    public int size() {
        return occupiedCells.size();
    }
}
