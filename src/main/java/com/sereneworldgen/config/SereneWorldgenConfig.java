package com.sereneworldgen.config;

import com.sereneworldgen.util.SereneWorldgenRuntime;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Common configuration for OceanWorldGen. Controls default island frequency and size used when
 * creating new Endless Ocean worlds (each world locks its settings into level.dat on creation).
 */
public final class SereneWorldgenConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.DoubleValue ISLAND_FREQUENCY;
    public static final ModConfigSpec.DoubleValue ISLAND_SIZE;

    private static volatile double fallbackFrequency = SereneWorldgenRuntime.DEFAULT_FREQUENCY;
    private static volatile double fallbackIslandSize = SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.push("World Generation");
        ISLAND_FREQUENCY = builder
                .comment(
                        "Controls how frequently islands and island chains spawn in new Endless Ocean worlds (0.00 to 1.00).",
                        "0.90 (90%) matches the original default island distribution.",
                        "Lower values (e.g. 0.20 - 0.50) create vast open oceans with intact, distant islands & chains.",
                        "0.00 spawns only the guaranteed starter island at (0, 0). Saved per-world on creation.")
                .defineInRange("islandFrequency", SereneWorldgenRuntime.DEFAULT_FREQUENCY, 0.0, 1.0);
        ISLAND_SIZE = builder
                .comment(
                        "Scales horizontal island and archipelago size in new Endless Ocean worlds (0.40 to 4.00).",
                        "1.00 is the default archipelago scale. Lower values (0.40 - 0.75) create smaller islets;",
                        "higher values (2.50 - 4.00) fuse archipelagos into multi-thousand-block continents. Saved per-world on creation.")
                .defineInRange("islandSize",
                        SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE,
                        SereneWorldgenRuntime.MIN_ISLAND_SIZE,
                        SereneWorldgenRuntime.MAX_ISLAND_SIZE);
        builder.pop();
        SPEC = builder.build();
    }

    private SereneWorldgenConfig() {}

    public static double getIslandFrequency() {
        try {
            if (ISLAND_FREQUENCY != null && SPEC.isLoaded()) {
                return SereneWorldgenRuntime.clampFrequency(ISLAND_FREQUENCY.get());
            }
        } catch (Throwable ignored) {
        }
        return fallbackFrequency;
    }

    public static void setIslandFrequency(double value) {
        double clamped = SereneWorldgenRuntime.clampFrequency(value);
        fallbackFrequency = clamped;
        try {
            if (ISLAND_FREQUENCY != null && SPEC.isLoaded()) {
                ISLAND_FREQUENCY.set(clamped);
                SPEC.save();
            }
        } catch (Throwable ignored) {
        }
    }

    public static double getIslandSize() {
        try {
            if (ISLAND_SIZE != null && SPEC.isLoaded()) {
                return SereneWorldgenRuntime.clampIslandSize(ISLAND_SIZE.get());
            }
        } catch (Throwable ignored) {
        }
        return fallbackIslandSize;
    }

    public static void setIslandSize(double value) {
        double clamped = SereneWorldgenRuntime.clampIslandSize(value);
        fallbackIslandSize = clamped;
        try {
            if (ISLAND_SIZE != null && SPEC.isLoaded()) {
                ISLAND_SIZE.set(clamped);
                SPEC.save();
            }
        } catch (Throwable ignored) {
        }
    }
}
