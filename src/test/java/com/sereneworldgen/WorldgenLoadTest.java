package com.sereneworldgen;

import com.sereneworldgen.handler.SpawnIslandHandler;
import com.sereneworldgen.handler.SpawnSearchPattern;
import com.sereneworldgen.worldgen.IslandFrequencyOffset;
import com.sereneworldgen.worldgen.IslandSizeScale;
import com.sereneworldgen.worldgen.SpawnIslandBias;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class WorldgenLoadTest {

    @BeforeAll
    static void setupMinecraft() {
        TestMinecraftBootstrap.ensureBootstrapped();
    }

    record DummyContext(int blockX, int blockY, int blockZ) implements DensityFunction.FunctionContext {
        @Override
        public Blender getBlender() {
            return Blender.empty();
        }
    }

    @Test
    @DisplayName("Island weight: 1 in the core, smooth fade, 0 at and beyond the radius; always within [min, max]")
    void testIslandWeightProfile() {
        SpawnIslandBias weight = new SpawnIslandBias(130.0, 40.0);

        assertEquals(1.0, weight.compute(new DummyContext(0, 64, 0)), 1e-9, "spawn is fully inside the island");
        assertEquals(1.0, weight.compute(new DummyContext(40, 64, 0)), 1e-9, "core edge");
        assertEquals(0.5, weight.compute(new DummyContext(85, 64, 0)), 1e-9, "midpoint of the fade (40..130)");
        assertEquals(0.0, weight.compute(new DummyContext(130, 64, 0)), 1e-9, "outer edge");
        assertEquals(0.0, weight.compute(new DummyContext(1500, 64, 1500)), 1e-9, "far away: untouched natural world");

        for (int x = -300; x <= 300; x += 7) {
            for (int z = -300; z <= 300; z += 7) {
                double v = weight.compute(new DummyContext(x, 64, z));
                assertTrue(Double.isFinite(v), "finite at " + x + "," + z);
                assertTrue(v >= weight.minValue() && v <= weight.maxValue(), "within [min,max] at " + x + "," + z);
            }
        }
    }

    @Test
    @DisplayName("Island weight never increases with distance and has no cliff at the edge, for any radius")
    void testWeightIsMonotonicAndContinuous() {
        for (double radius : new double[]{20.0, 50.0, 130.0, 400.0}) {
            SpawnIslandBias weight = new SpawnIslandBias(radius, radius * 0.3);

            double previous = weight.compute(new DummyContext(0, 64, 0));
            for (int x = 1; x <= (int) radius + 5; x++) {
                double value = weight.compute(new DummyContext(x, 64, 0));
                assertTrue(value <= previous + 1e-9, "radius " + radius + ": weight increased at x=" + x);
                assertTrue(previous - value < 0.25, "radius " + radius + ": jump of " + (previous - value) + " at x=" + x);
                previous = value;
            }
            assertEquals(0.0, previous, 1e-9, "radius " + radius + ": zero beyond the edge");
        }
    }

    @Test
    @DisplayName("Island weight is robust against NaN / infinite / negative / inverted parameters")
    void testWeightEdgeCases() {
        for (SpawnIslandBias bias : new SpawnIslandBias[]{
                new SpawnIslandBias(Double.NaN, Double.NaN),
                new SpawnIslandBias(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY),
                new SpawnIslandBias(-500.0, -1.0),
                new SpawnIslandBias(50.0, 500.0),   // core larger than radius
                new SpawnIslandBias(0.0, 0.0)}) {
            for (int x : new int[]{0, 10, 60, 200, 5000}) {
                double v = bias.compute(new DummyContext(x, 64, 0));
                assertTrue(Double.isFinite(v), bias + " must be finite at x=" + x);
                assertTrue(v >= bias.minValue() && v <= bias.maxValue(), bias + " out of range at x=" + x);
            }
        }
        assertEquals(0.0, new SpawnIslandBias(130.0, 40.0).compute(null), "null context must return 0.0 safely");
    }

    @Test
    @DisplayName("Spawn search layers cover the whole configured search radius")
    void testSpawnSearchCoversConfiguredRadius() {
        assertEquals(SpawnIslandHandler.MAX_SEARCH_RADIUS,
                SpawnIslandHandler.MAX_SEARCH_LAYERS * SpawnIslandHandler.SEARCH_STEP,
                "MAX_SEARCH_RADIUS must be a whole number of rings");
        assertEquals(289, SpawnSearchPattern.candidateCount(SpawnIslandHandler.MAX_SEARCH_LAYERS),
                "rings 0..8 must contain 289 candidates");
    }

    @Test
    @DisplayName("IslandFrequencyOffset: 90% passthrough, <90% preserves trenches & submerges peaks, 100% lifts only seamounts")
    void testIslandFrequencyOffsetRegimes() {
        var ctx = new DummyContext(1000, 64, 1000);

        // 90% default: exact passthrough
        var atDefault = new IslandFrequencyOffset(DensityFunctions.constant(-0.20), DensityFunctions.constant(0.0), -1.05, 0.90);
        assertEquals(-0.20, atDefault.compute(ctx), 1e-9);

        // <90% suppressed (mask=0): land submerged to deepFloor, existing trenches preserved
        var suppressedLand = new IslandFrequencyOffset(DensityFunctions.constant(0.10), DensityFunctions.constant(0.0), -1.05, 0.30);
        assertEquals(-1.05, suppressedLand.compute(ctx), 1e-9);
        var preservedTrench = new IslandFrequencyOffset(DensityFunctions.constant(-1.40), DensityFunctions.constant(0.0), -1.05, 0.30);
        assertEquals(-1.40, preservedTrench.compute(ctx), 1e-9);

        // 100%: open ocean untouched, near-surface seamount gently lifted
        var openOcean = new IslandFrequencyOffset(DensityFunctions.constant(-0.80), DensityFunctions.constant(1.0), -1.05, 1.00);
        assertEquals(-0.80, openOcean.compute(ctx), 1e-9);
        var seamount = new IslandFrequencyOffset(DensityFunctions.constant(-0.50), DensityFunctions.constant(1.0), -1.05, 1.00);
        assertTrue(seamount.compute(ctx) > -0.50 && seamount.compute(ctx) <= -0.45, "seamount should rise gently without creating continents");
        // Uniform two-stage submergence: at m=0.60 both peaks and plains sit cleanly below sea level (-0.508)
        var peakAt060 = new IslandFrequencyOffset(DensityFunctions.constant(0.20), DensityFunctions.constant(0.60), -1.05, 0.30);
        var plainsAt060 = new IslandFrequencyOffset(DensityFunctions.constant(-0.46), DensityFunctions.constant(0.60), -1.05, 0.30);
        assertTrue(peakAt060.compute(ctx) < -0.508, "mountain peak must submerge cleanly with coast at m=0.60");
        assertEquals(peakAt060.compute(ctx), plainsAt060.compute(ctx), 1e-9, "uniformSubmergenceAt060");

        // At m=0.80 plains are untouched while mountains gently roll down
        var plainsAt080 = new IslandFrequencyOffset(DensityFunctions.constant(-0.46), DensityFunctions.constant(0.80), -1.05, 0.30);
        assertEquals(-0.46, plainsAt080.compute(ctx), 1e-9);
    }

    @Test
    @DisplayName("Starter sheep footing allows snow/sand/terracotta/gravel/stone only for starter flocks and rejects powder_snow/water")
    void testSnowyStarterSheepGround() {
        assertTrue(SpawnIslandHandler.isValidSheepGround(Blocks.GRASS_BLOCK.defaultBlockState(), false));
        assertFalse(SpawnIslandHandler.isValidSheepGround(Blocks.SNOW_BLOCK.defaultBlockState(), false));
        assertFalse(SpawnIslandHandler.isValidSheepGround(Blocks.SAND.defaultBlockState(), false));
        assertFalse(SpawnIslandHandler.isValidSheepGround(Blocks.TERRACOTTA.defaultBlockState(), false));
        assertTrue(SpawnIslandHandler.isValidSheepGround(Blocks.SNOW_BLOCK.defaultBlockState(), true));
        assertTrue(SpawnIslandHandler.isValidSheepGround(Blocks.SNOW.defaultBlockState(), true));
        assertTrue(SpawnIslandHandler.isValidSheepGround(Blocks.SAND.defaultBlockState(), true));
        assertTrue(SpawnIslandHandler.isValidSheepGround(Blocks.TERRACOTTA.defaultBlockState(), true));
        assertTrue(SpawnIslandHandler.isValidSheepGround(Blocks.GRAVEL.defaultBlockState(), true));
        assertTrue(SpawnIslandHandler.isValidSheepGround(Blocks.STONE.defaultBlockState(), true));
        assertFalse(SpawnIslandHandler.isValidSheepGround(Blocks.POWDER_SNOW.defaultBlockState(), true));
        assertFalse(SpawnIslandHandler.isValidSheepGround(Blocks.WATER.defaultBlockState(), true));
    }

    @Test
    @DisplayName("IslandSizeScale: 1.0x passthrough, 2.0x halves sampled coords, 0.5x doubles sampled coords, floors negatives")
    void testIslandSizeScaleCoordinates() {
        DensityFunction echoX = new DensityFunction.SimpleFunction() {
            @Override public double compute(FunctionContext ctx) { return ctx.blockX(); }
            @Override public double minValue() { return -1e9; }
            @Override public double maxValue() { return 1e9; }
            @Override public net.minecraft.util.KeyDispatchDataCodec<? extends DensityFunction> codec() { return null; }
        };

        assertEquals(100.0, new IslandSizeScale(echoX, 1.00).compute(new DummyContext(100, 64, 0)), 1e-9);
        assertEquals(50.0, new IslandSizeScale(echoX, 2.00).compute(new DummyContext(100, 64, 0)), 1e-9);
        assertEquals(200.0, new IslandSizeScale(echoX, 0.50).compute(new DummyContext(100, 64, 0)), 1e-9);
        assertEquals(-1.0, new IslandSizeScale(echoX, 2.00).compute(new DummyContext(-1, 64, 0)), 1e-9, "negative floor avoids seam at 0");
        assertEquals(0.0, new IslandSizeScale(echoX, 1.50).compute(null), 1e-9, "null context safe");
        assertEquals(1.0, IslandSizeScale.fadeWeightFor(0.40, 0.0), 1e-9);
        assertEquals(1.0, IslandSizeScale.fadeWeightFor(1.00, 0.0), 1e-9);
        assertEquals(0.0, IslandSizeScale.fadeWeightFor(2.50, 0.0), 1e-9);
        assertEquals(0.15, IslandSizeScale.fadeWeightFor(2.50, 0.15), 1e-9);
        assertEquals(0.0, IslandSizeScale.fadeWeightFor(4.00, 0.0), 1e-9);
        assertEquals(0.15, IslandSizeScale.fadeWeightFor(4.00, 0.15), 1e-9);
        assertEquals(0.0, new IslandSizeScale(DensityFunctions.constant(-1.0), 4.00, 0.0).compute(new DummyContext(100, 64, 0)), 1e-9);
        assertEquals(0.15, new IslandSizeScale(DensityFunctions.constant(1.0), 4.00, 0.15).compute(new DummyContext(100, 64, 0)), 1e-9);
    }
}
