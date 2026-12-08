package com.sereneworldgen.util;

import com.sereneworldgen.config.SereneWorldgenConfig;
import com.sereneworldgen.worldgen.IslandFrequencyMath;

/**
 * Thread-safe, atomic runtime holder for the currently loaded world's island frequency, seed,
 * and precomputed active cell fraction.
 */
public final class SereneWorldgenRuntime {

    /** Matches the original OceanWorldGen island density (90%). */
    public static final double DEFAULT_FREQUENCY = 0.90;

    public record ActiveWorld(double frequency, long seed, double activeFraction) {
        public static ActiveWorld of(double frequency, long seed) {
            double clamped = clampFrequency(frequency);
            return new ActiveWorld(clamped, seed, IslandFrequencyMath.activeFractionFor(clamped));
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

    public static void setActiveWorld(double frequency, long seed) {
        activeWorld = ActiveWorld.of(frequency, seed);
    }

    public static void setActiveWorldFrequency(double value) {
        ActiveWorld prev = activeWorld;
        long seed = prev != null ? prev.seed() : 0L;
        activeWorld = ActiveWorld.of(value, seed);
    }

    public static void clearActiveWorldFrequency() {
        activeWorld = null;
    }

    public static ActiveWorld resolveActiveWorld() {
        ActiveWorld current = activeWorld;
        if (current != null) {
            return current;
        }
        return ActiveWorld.of(SereneWorldgenConfig.getIslandFrequency(), 0L);
    }

    public static double resolveActiveFrequency() {
        return resolveActiveWorld().frequency();
    }

    public static long resolveActiveSeed() {
        return resolveActiveWorld().seed();
    }
}
