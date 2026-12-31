package com.sereneworldgen.util;

import com.sereneworldgen.config.SereneWorldgenConfig;
import com.sereneworldgen.worldgen.IslandFrequencyMath;

/**
 * Thread-safe, atomic runtime holder for the currently loaded world's island frequency,
 * island size scale, seed, and precomputed active cell fraction.
 */
public final class SereneWorldgenRuntime {

    /** Matches the original OceanWorldGen island density (90%). */
    public static final double DEFAULT_FREQUENCY = 0.90;

    /** Default horizontal island scale (1.00x = 1.4.0 archipelago proportions). */
    public static final double DEFAULT_ISLAND_SIZE = 1.00;
    public static final double MIN_ISLAND_SIZE = 0.40;
    public static final double MAX_ISLAND_SIZE = 2.50;

    public record ActiveWorld(double frequency, double islandSize, long seed, double activeFraction) {
        public static ActiveWorld of(double frequency, double islandSize, long seed) {
            double clampedFreq = clampFrequency(frequency);
            double clampedSize = clampIslandSize(islandSize);
            return new ActiveWorld(clampedFreq, clampedSize, seed, IslandFrequencyMath.activeFractionFor(clampedFreq));
        }

        public static ActiveWorld of(double frequency, long seed) {
            return of(frequency, DEFAULT_ISLAND_SIZE, seed);
        }
    }

    private static volatile ActiveWorld activeWorld = null;

    private SereneWorldgenRuntime() {}

    public static double clampFrequency(double value) {
        if (!Double.isFinite(value)) {
            return DEFAULT_FREQUENCY;
        }
        return Math.clamp(value, 0.0, 1.0);
    }

    public static double clampIslandSize(double value) {
        if (!Double.isFinite(value)) {
            return DEFAULT_ISLAND_SIZE;
        }
        return Math.clamp(value, MIN_ISLAND_SIZE, MAX_ISLAND_SIZE);
    }

    public static void setActiveWorld(double frequency, double islandSize, long seed) {
        activeWorld = ActiveWorld.of(frequency, islandSize, seed);
    }

    public static void setActiveWorld(double frequency, long seed) {
        ActiveWorld prev = activeWorld;
        double size = prev != null ? prev.islandSize() : DEFAULT_ISLAND_SIZE;
        activeWorld = ActiveWorld.of(frequency, size, seed);
    }

    public static void setActiveWorldFrequency(double value) {
        ActiveWorld prev = activeWorld;
        long seed = prev != null ? prev.seed() : 0L;
        double size = prev != null ? prev.islandSize() : DEFAULT_ISLAND_SIZE;
        activeWorld = ActiveWorld.of(value, size, seed);
    }

    public static void setActiveWorldIslandSize(double value) {
        ActiveWorld prev = activeWorld;
        long seed = prev != null ? prev.seed() : 0L;
        double freq = prev != null ? prev.frequency() : DEFAULT_FREQUENCY;
        activeWorld = ActiveWorld.of(freq, value, seed);
    }

    public static void clearActiveWorldFrequency() {
        activeWorld = null;
    }

    public static ActiveWorld resolveActiveWorld() {
        ActiveWorld current = activeWorld;
        if (current != null) {
            return current;
        }
        return ActiveWorld.of(
                SereneWorldgenConfig.getIslandFrequency(),
                SereneWorldgenConfig.getIslandSize(),
                0L);
    }

    public static double resolveActiveFrequency() {
        return resolveActiveWorld().frequency();
    }

    public static double resolveActiveIslandSize() {
        return resolveActiveWorld().islandSize();
    }

    public static long resolveActiveSeed() {
        return resolveActiveWorld().seed();
    }
}
