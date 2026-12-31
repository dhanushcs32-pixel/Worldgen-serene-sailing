package com.sereneworldgen;

import com.sereneworldgen.util.SereneWorldgenRuntime;
import com.sereneworldgen.worldgen.IslandFrequencyMath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Pure math & runtime tests: no Minecraft bootstrap needed. */
public class IslandFrequencyTest {

    @AfterEach
    void cleanup() {
        SereneWorldgenRuntime.clearActiveWorldFrequency();
    }

    @Test
    @DisplayName("90% and 100% return 1.0 everywhere; 0% returns 0.0 everywhere")
    void boundaryFrequencies() {
        for (int x = -4000; x <= 4000; x += 500) {
            for (int z = -4000; z <= 4000; z += 500) {
                assertEquals(1.0, IslandFrequencyMath.evaluateForFrequency(x, z, 12345L, 0.90), 1e-9);
                assertEquals(1.0, IslandFrequencyMath.evaluateForFrequency(x, z, 12345L, 1.00), 1e-9);
                assertEquals(0.0, IslandFrequencyMath.evaluateForFrequency(x, z, 12345L, 0.00), 1e-9);
            }
        }
    }

    @Test
    @DisplayName("4x4 stratified permutation is an exact bijection of 0..15 across seeds and negative coordinates")
    void permutationIsExactBijection() {
        for (long seed : new long[]{0L, 42L, -987654321L}) {
            for (int mx = -3; mx <= 3; mx++) {
                for (int mz = -3; mz <= 3; mz++) {
                    boolean[] seen = new boolean[16];
                    for (int i = 0; i < 16; i++) {
                        int p = IslandFrequencyMath.perm16(i, mx, mz, seed);
                        assertTrue(p >= 0 && p < 16, "out of range: " + p);
                        assertFalse(seen[p], "duplicate slot " + p + " in macro-block (" + mx + "," + mz + ")");
                        seen[p] = true;
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("Mask is strictly non-decreasing with frequency at every coordinate (subset guarantee)")
    void monotonicWithFrequency() {
        double[] freqs = {0.0, 0.05, 0.15, 0.30, 0.45, 0.60, 0.75, 0.85, 0.90, 1.00};
        for (int x = -5000; x <= 5000; x += 350) {
            for (int z = -5000; z <= 5000; z += 350) {
                double prev = -1.0;
                for (double f : freqs) {
                    double m = IslandFrequencyMath.evaluateForFrequency(x, z, 12345L, f);
                    assertTrue(m >= prev - 1e-9, "mask decreased from " + prev + " to " + m + " at freq " + f);
                    assertTrue(m >= 0.0 && m <= 1.0, "mask out of [0,1]: " + m);
                    prev = m;
                }
            }
        }
    }

    @Test
    @DisplayName("Active area scales linearly and stays consistent across all quadrants (no dead zones)")
    void areaScalesLinearlyAndConsistently() {
        double[] testFreqs = {0.15, 0.30, 0.60, 0.75};
        double prevFraction = 0.0;
        for (double f : testFreqs) {
            double activeFrac = IslandFrequencyMath.activeFractionFor(f);
            int total = 0;
            int active = 0;
            for (int x = -8000; x <= 8000; x += 160) {
                for (int z = -8000; z <= 8000; z += 160) {
                    total++;
                    if (IslandFrequencyMath.evaluateAt(x, z, 77777L, activeFrac) >= 0.60) {
                        active++;
                    }
                }
            }
            double measured = (double) active / total;
            assertTrue(measured > prevFraction + 0.05,
                    "frequency " + f + " did not increase active area cleanly: " + measured + " vs " + prevFraction);
            assertEquals(activeFrac, measured, 0.12,
                    "measured active area " + measured + " drifted too far from target " + activeFrac);
            prevFraction = measured;
        }

        // At 30%, every 4000x4000 quadrant must contain active full-strength (mask=1.0) island pockets.
        int[][] quadrants = {{0, 0}, {-4000, 0}, {0, -4000}, {-4000, -4000}};
        double frac30 = IslandFrequencyMath.activeFractionFor(0.30);
        for (int[] q : quadrants) {
            boolean foundFullPocket = false;
            for (int x = q[0]; x < q[0] + 4000 && !foundFullPocket; x += 160) {
                for (int z = q[1]; z < q[1] + 4000; z += 160) {
                    if (IslandFrequencyMath.evaluateAt(x, z, 77777L, frac30) >= 0.999) {
                        foundFullPocket = true;
                        break;
                    }
                }
            }
            assertTrue(foundFullPocket, "barren 4000x4000 dead zone at 30% in quadrant (" + q[0] + "," + q[1] + ")");
        }
    }

    @Test
    @DisplayName("Spatial gradient is tightly bounded (smooth natural seabed slopes, no cliffs)")
    void spatialGradientIsSmooth() {
        double maxStep = 0.0;
        for (double f : new double[]{0.15, 0.30, 0.60}) {
            double af = IslandFrequencyMath.activeFractionFor(f);
            double prev = IslandFrequencyMath.evaluateAt(0, 0, 999L, af);
            for (int x = 1; x <= 8000; x++) {
                double cur = IslandFrequencyMath.evaluateAt(x, 0, 999L, af);
                maxStep = Math.max(maxStep, Math.abs(cur - prev));
                prev = cur;
            }
        }
        assertTrue(maxStep < 0.008, "mask changed too sharply per block: " + maxStep);
    }

    @Test
    @DisplayName("Runtime ActiveWorld stores frequency, seed, and activeFraction and clamps invalid inputs")
    void runtimeActiveWorldAndClamping() {
        SereneWorldgenRuntime.setActiveWorld(0.45, 42L);
        var active = SereneWorldgenRuntime.resolveActiveWorld();
        assertEquals(0.45, active.frequency(), 1e-9);
        assertEquals(42L, active.seed());
        assertEquals(0.50, active.activeFraction(), 1e-9);

        assertEquals(SereneWorldgenRuntime.DEFAULT_FREQUENCY, SereneWorldgenRuntime.clampFrequency(Double.NaN));
        assertEquals(0.0, SereneWorldgenRuntime.clampFrequency(-5.0));
        assertEquals(1.0, SereneWorldgenRuntime.clampFrequency(5.0));

        SereneWorldgenRuntime.setActiveWorld(0.60, 1.75, 99L);
        var sized = SereneWorldgenRuntime.resolveActiveWorld();
        assertEquals(1.75, sized.islandSize(), 1e-9);
        assertEquals(SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE, SereneWorldgenRuntime.clampIslandSize(Double.NaN));
        assertEquals(SereneWorldgenRuntime.MIN_ISLAND_SIZE, SereneWorldgenRuntime.clampIslandSize(0.01));
        assertEquals(SereneWorldgenRuntime.MAX_ISLAND_SIZE, SereneWorldgenRuntime.clampIslandSize(9.0));
    }
}
