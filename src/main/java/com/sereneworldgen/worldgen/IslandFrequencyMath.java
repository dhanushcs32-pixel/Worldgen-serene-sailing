package com.sereneworldgen.worldgen;

import com.sereneworldgen.util.SereneWorldgenRuntime;

/**
 * Pure-Java stratified cellular archipelago mask with organic C2 domain warping.
 *
 * <p>Tiles the world into 960-block cells grouped into 4x4 (3840x3840) macro-blocks.
 * Each macro-block receives a zero-allocation bijective permutation of 16 rank buckets so
 * island density scales linearly and consistently across every region without 5000-block
 * dead zones, grid-line artifacts, or steep cliffs.</p>
 */
public final class IslandFrequencyMath {

    /** Size of one archipelago gating cell in blocks. */
    private static final double CELL_SIZE = 960.0;
    private static final double INV_CELL_SIZE = 1.0 / CELL_SIZE;

    /** Smooth low-frequency warp cell size and amplitude (WARP_AMP / WARP_CELL < 0.2 -> diffeomorphism). */
    private static final double WARP_CELL_SIZE = 1280.0;
    private static final double INV_WARP_CELL_SIZE = 1.0 / WARP_CELL_SIZE;
    private static final double WARP_AMP = 220.0;

    private static final long WARP_SEED_X = 0x517CC1B727220A95L;
    private static final long WARP_SEED_Z = 0x94D049BB133111EBL;
    private static final long RANK_SUB_SALT = 0xD1B54A32D192ED03L;

    private static final double[] GRAD_X = new double[16];
    private static final double[] GRAD_Z = new double[16];

    static {
        for (int i = 0; i < 16; i++) {
            double angle = (i * Math.PI) / 8.0;
            GRAD_X[i] = Math.cos(angle);
            GRAD_Z[i] = Math.sin(angle);
        }
    }

    private IslandFrequencyMath() {}

    /** Maps slider frequency [0.0, 1.0] to active cell fraction [0.0, 1.0] (1.0 at >= 0.90). */
    public static double activeFractionFor(double freq) {
        if (freq >= SereneWorldgenRuntime.DEFAULT_FREQUENCY - 1.0e-4) {
            return 1.0;
        }
        if (freq <= 1.0e-4) {
            return 0.0;
        }
        return Math.clamp(freq / SereneWorldgenRuntime.DEFAULT_FREQUENCY, 0.0, 1.0);
    }

    /** Evaluates the C2-smooth archipelago mask in [0.0, 1.0] at world coordinate (x, z). */
    public static double evaluateAt(double x, double z, long seed, double activeFraction) {
        if (activeFraction >= 1.0 - 1.0e-4) {
            return 1.0;
        }
        if (activeFraction <= 1.0e-4) {
            return 0.0;
        }

        double wx = x + WARP_AMP * smoothPerlin2D(x, z, seed ^ WARP_SEED_X);
        double wz = z + WARP_AMP * smoothPerlin2D(x + 640.0, z + 640.0, seed ^ WARP_SEED_Z);

        double gx = wx * INV_CELL_SIZE;
        double gz = wz * INV_CELL_SIZE;
        int ix = fastFloor(gx);
        int iz = fastFloor(gz);
        double fx = gx - ix;
        double fz = gz - iz;

        double w00 = cellRank(ix,     iz,     seed) < activeFraction ? 1.0 : 0.0;
        double w10 = cellRank(ix + 1, iz,     seed) < activeFraction ? 1.0 : 0.0;
        double w01 = cellRank(ix,     iz + 1, seed) < activeFraction ? 1.0 : 0.0;
        double w11 = cellRank(ix + 1, iz + 1, seed) < activeFraction ? 1.0 : 0.0;

        if (w00 == w10 && w00 == w01 && w00 == w11) {
            return w00;
        }

        double u = fade(fx);
        double v = fade(fz);
        double nx0 = w00 + u * (w10 - w00);
        double nx1 = w01 + u * (w11 - w01);
        double raw = nx0 + v * (nx1 - nx0);

        // Expand flat 1.0 island plateaus and 0.0 deep-ocean basins while preserving ~200+ block slopes.
        double t = Math.clamp((raw - 0.12) / 0.76, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    /** Convenience overload accepting raw slider frequency [0.0, 1.0]. */
    public static double evaluateForFrequency(double x, double z, long seed, double freq) {
        return evaluateAt(x, z, seed, activeFractionFor(freq));
    }

    /**
     * Exact bijective permutation of {0..15} for macro-block (mx, mz) and seed.
     * Built exclusively from invertible 4-bit operations (XOR, odd multiply mod 16, 2-bit swap).
     * <p>
     * NOTE (worldgen compatibility - DO NOT CHANGE in 1.3.x): Because 4-bit odd-multiply + 2-bit swap
     * preserves parity differences, adjacent cells have a slight horizontal/diagonal pairing bias (~+28%
     * at 10-15% frequency), mostly masked in-game by the 220-block domain warp. Altering this moves
     * islands on existing seeds and causes chunk-border cliffs; only replace (e.g. Fisher-Yates / 1-bit
     * rotation) in a major worldgen-breaking release.
     */
    public static int perm16(int localIdx, int mx, int mz, long seed) {
        long h = hashCoords(mx, mz, seed);
        int v = localIdx & 15;
        int k1 = (int) (h & 15L);
        int o1 = (int) (((h >>> 4) & 7L) * 2L + 1L);
        int k2 = (int) ((h >>> 8) & 15L);
        int o2 = (int) (((h >>> 12) & 7L) * 2L + 1L);
        int k3 = (int) ((h >>> 16) & 15L);
        int o3 = (int) (((h >>> 20) & 7L) * 2L + 1L);

        v = ((v ^ k1) * o1) & 15;
        v = ((v & 3) << 2) | (v >>> 2);
        v = ((v ^ k2) * o2) & 15;
        v = ((v & 3) << 2) | (v >>> 2);
        v = ((v ^ k3) * o3) & 15;
        return v;
    }

    /**
     * Deterministic stratified rank in [0.0, 1.0) for cell (cx, cz).
     * Every 4x4 macro-block has exactly one cell in each 1/16 bucket.
     */
    public static double cellRank(int cx, int cz, long seed) {
        int mx = cx >> 2;
        int mz = cz >> 2;
        int localIdx = ((cz & 3) << 2) | (cx & 3);
        int slot = perm16(localIdx, mx, mz, seed);

        long h = hashCoords(cx, cz, seed ^ RANK_SUB_SALT);
        double sub = (h & 0xFFFFL) / 65536.0;
        return (slot + sub) / 16.0;
    }

    /** Single-octave isotropic 2D quintic Perlin noise in [-0.707, +0.707] used for organic domain warp. */
    public static double smoothPerlin2D(double x, double z, long seed) {
        double gx = x * INV_WARP_CELL_SIZE;
        double gz = z * INV_WARP_CELL_SIZE;
        int ix = fastFloor(gx);
        int iz = fastFloor(gz);
        double fx = gx - ix;
        double fz = gz - iz;

        double u = fade(fx);
        double v = fade(fz);

        double n00 = gradDot(ix,     iz,     fx,       fz,       seed);
        double n10 = gradDot(ix + 1, iz,     fx - 1.0, fz,       seed);
        double n01 = gradDot(ix,     iz + 1, fx,       fz - 1.0, seed);
        double n11 = gradDot(ix + 1, iz + 1, fx - 1.0, fz - 1.0, seed);

        double nx0 = n00 + u * (n10 - n00);
        double nx1 = n01 + u * (n11 - n01);
        return nx0 + v * (nx1 - nx0);
    }

    private static int fastFloor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    private static long hashCoords(int ix, int iz, long seed) {
        long h = seed ^ 0x9E3779B97F4A7C15L;
        h ^= (long) ix * 0xBF58476D1CE4E5B9L;
        h ^= (long) iz * 0x94D049BB133111EBL;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    private static double gradDot(int ix, int iz, double dx, double dz, long seed) {
        int idx = (int) (hashCoords(ix, iz, seed) & 15L);
        return GRAD_X[idx] * dx + GRAD_Z[idx] * dz;
    }
}
