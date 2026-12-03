package com.sereneworldgen;

import com.sereneworldgen.handler.FlockGrid;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Pure tests: no Minecraft bootstrap needed. */
public class FlockGridTest {

    @Test
    @DisplayName("Only the first flock in a 64x64 cell is allowed")
    void oneFlockPerCell() {
        FlockGrid grid = new FlockGrid();
        assertTrue(grid.tryReserve(0, 0));
        assertFalse(grid.tryReserve(63, 63), "same cell");
        assertFalse(grid.tryReserve(10, 50), "same cell");
        assertTrue(grid.tryReserve(64, 0), "next cell in +x");
        assertTrue(grid.tryReserve(0, 64), "next cell in +z");
    }

    @Test
    @DisplayName("Negative coordinates floor correctly: -1 and 0 are different cells, -1 and -64 are the same")
    void negativeCoordinates() {
        FlockGrid grid = new FlockGrid();
        assertTrue(grid.tryReserve(-1, -1));
        assertTrue(grid.tryReserve(0, 0), "(0,0) is a different cell from (-1,-1)");
        assertFalse(grid.tryReserve(-64, -64), "(-64,-64) is in the same cell as (-1,-1)");
        assertTrue(grid.tryReserve(-65, -1), "(-65,-1) is the next cell in -x");
    }

    @Test
    @DisplayName("A 130-block island gets only a handful of flocks, not one per chunk")
    void islandFlockCountIsBounded() {
        FlockGrid grid = new FlockGrid();
        int flocks = 0;
        // every chunk centre inside a 130-block-diameter disc, as onChunkLoad would present them
        for (int cx = -80; cx <= 80; cx += 16) {
            for (int cz = -80; cz <= 80; cz += 16) {
                if (Math.hypot(cx, cz) <= 65 && grid.tryReserve(cx, cz)) {
                    flocks++;
                }
            }
        }
        assertTrue(flocks <= 6, "expected at most 6 flocks (~15 sheep), got " + flocks);
        assertTrue(flocks >= 3, "island should still get a few flocks, got " + flocks);
    }

    @Test
    @DisplayName("clear() frees all cells (new server session)")
    void clearResets() {
        FlockGrid grid = new FlockGrid();
        grid.tryReserve(5, 5);
        grid.clear();
        assertEquals(0, grid.size());
        assertTrue(grid.tryReserve(5, 5));
    }

    @Test
    @DisplayName("Serialization round trip preserves reserved cells for SavedData persistence")
    void serializationRoundTrip() {
        FlockGrid original = new FlockGrid();
        assertTrue(original.tryReserve(10, 20));
        assertTrue(original.tryReserve(-100, 300));
        assertTrue(original.tryReserve(500, -200));

        long[] serialized = original.toLongArray();
        assertEquals(3, serialized.length);

        FlockGrid restored = new FlockGrid();
        for (long key : serialized) {
            restored.addRawKey(key);
        }

        assertEquals(3, restored.size());
        assertFalse(restored.tryReserve(10, 20));
        assertFalse(restored.tryReserve(-100, 300));
        assertFalse(restored.tryReserve(500, -200));
        assertTrue(restored.tryReserve(1000, 1000));
    }
}
