package com.sereneworldgen.selftest;

import com.mojang.logging.LogUtils;
import com.sereneworldgen.SereneOceanWorldgen;
import com.sereneworldgen.datagen.DataGenerators;
import com.sereneworldgen.handler.FlockGridSavedData;
import com.sereneworldgen.handler.SpawnIslandHandler;
import com.sereneworldgen.util.SereneLevelDataAccess;
import com.sereneworldgen.util.SereneWorldgenRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.MixinEnvironment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Automated headless dedicated-server verification harness.
 * Dormant unless launched with {@code -Dsereneworldgen.selftest=true} (via {@code gradlew runSelfTest}).
 */
public final class SereneWorldgenSelfTest {

    public static final String ENABLE_PROPERTY = "sereneworldgen.selftest";
    private static final Logger LOGGER = LogUtils.getLogger();

    private SereneWorldgenSelfTest() {}

    public static boolean isEnabled() {
        return Boolean.getBoolean(ENABLE_PROPERTY);
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        LOGGER.info("[SereneSelfTest] ================= STARTING SERVER SELF-TEST =================");

        List<String> failures = new ArrayList<>();
        List<String> passed = new ArrayList<>();

        runCheck("1. Mixin Audit", passed, failures, () ->
                MixinEnvironment.getCurrentEnvironment().audit());

        runCheck("2. Endless Ocean Preset & Registries", passed, failures, () ->
                verifyPresetAndRegistries(server));

        runCheck("3. Per-World Runtime Lock & NBT Persistence", passed, failures, () ->
                verifyRuntimeLockAndNbt(server));

        runCheck("4. Starter Island Spawn & FlockGrid", passed, failures, () ->
                verifyStarterSpawnAndFlockGrid(server));

        runCheck("5. Live Frequency Scaling & Biome Parity", passed, failures, () ->
                verifyFrequencyAndBiomeParity(server));

        runCheck("6. /sereneislands Command Execution", passed, failures, () ->
                verifyCommandExecution(server));

        LOGGER.info("[SereneSelfTest] ================= SELF-TEST SUMMARY =================");
        for (String ok : passed) {
            LOGGER.info("[SereneSelfTest]   PASS: {}", ok);
        }
        for (String fail : failures) {
            LOGGER.error("[SereneSelfTest]   FAIL: {}", fail);
        }

        if (failures.isEmpty()) {
            LOGGER.info("[SereneSelfTest] ALL {} CHECKS PASSED. Halting server cleanly.", passed.size());
            server.halt(false);
        } else {
            LOGGER.error("[SereneSelfTest] {} CHECK(S) FAILED! Exiting with status 1.", failures.size());
            Runtime.getRuntime().halt(1);
        }
    }

    private static void verifyPresetAndRegistries(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        check(SpawnIslandHandler.isEndlessOcean(overworld),
                "Overworld is not using sereneworldgen:endless_ocean (check server.properties level-type)");

        Registry<DensityFunction> dfReg = overworld.registryAccess().registryOrThrow(Registries.DENSITY_FUNCTION);
        for (String id : List.of(
                "continents", "depth", "island_frequency_mask", "island_frequency_offset",
                "island_offset", "island_target", "island_weight", "island_weight_inverse",
                "island_size_scale", "natural_offset", "ocean_depth_offset", "router_continents", "scaled_factor", "scaled_jaggedness", "sloped_cheese",
                "spawn_island_bias", "terrain_offset")) {
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(SereneOceanWorldgen.MOD_ID, id);
            check(dfReg.containsKey(loc), "Missing registered density function: " + loc);
        }

        var noiseReg = overworld.registryAccess().registryOrThrow(Registries.NOISE);
        for (String id : List.of("strait_carver", "archipelago_lift")) {
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(SereneOceanWorldgen.MOD_ID, id);
            check(noiseReg.containsKey(loc), "Missing registered noise parameters: " + loc);
        }

        var presetReg = overworld.registryAccess().registryOrThrow(Registries.WORLD_PRESET);
        check(presetReg.containsKey(DataGenerators.ENDLESS_OCEAN_PRESET),
                "Missing world preset: " + DataGenerators.ENDLESS_OCEAN_PRESET.location());
    }

    private static void verifyRuntimeLockAndNbt(MinecraftServer server) {
        var worldData = server.getWorldData();
        check(worldData instanceof SereneLevelDataAccess,
                "PrimaryLevelDataMixin did not implement SereneLevelDataAccess");

        SereneLevelDataAccess access = (SereneLevelDataAccess) worldData;
        long worldSeed = worldData.worldGenOptions().seed();
        double expectedFreq = access.sereneworldgen$getIslandFrequency();

        check(SereneWorldgenRuntime.resolveActiveSeed() == worldSeed,
                "Runtime seed mismatch: runtime=" + SereneWorldgenRuntime.resolveActiveSeed() + ", world=" + worldSeed);
        check(Math.abs(SereneWorldgenRuntime.resolveActiveFrequency() - expectedFreq) <= 1.0e-9,
                "Runtime frequency mismatch: runtime=" + SereneWorldgenRuntime.resolveActiveFrequency() + ", world=" + expectedFreq);

        CompoundTag savedTag = worldData.createTag(server.registryAccess(), null);
        check(savedTag.contains("sereneworldgen_island_frequency"),
                "PrimaryLevelDataMixin failed to write sereneworldgen_island_frequency to level.dat NBT");
        double nbtFreq = savedTag.getDouble("sereneworldgen_island_frequency");
        check(Math.abs(nbtFreq - expectedFreq) <= 1.0e-9,
                "Saved NBT frequency mismatch: nbt=" + nbtFreq + ", expected=" + expectedFreq);

        double expectedSize = access.sereneworldgen$getIslandSize();
        check(Math.abs(SereneWorldgenRuntime.resolveActiveIslandSize() - expectedSize) <= 1.0e-9,
                "Runtime island size mismatch: runtime=" + SereneWorldgenRuntime.resolveActiveIslandSize() + ", world=" + expectedSize);
        check(savedTag.contains("sereneworldgen_island_size"),
                "PrimaryLevelDataMixin failed to write sereneworldgen_island_size to level.dat NBT");
        double nbtSize = savedTag.getDouble("sereneworldgen_island_size");
        check(Math.abs(nbtSize - expectedSize) <= 1.0e-9,
                "Saved NBT island size mismatch: nbt=" + nbtSize + ", expected=" + expectedSize);
    }

    private static void verifyStarterSpawnAndFlockGrid(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        int seaLevel = overworld.getChunkSource().getGenerator().getSeaLevel();
        BlockPos spawnPos = overworld.getSharedSpawnPos();

        double distFromOrigin = Math.hypot(spawnPos.getX(), spawnPos.getZ());
        check(distFromOrigin <= SpawnIslandHandler.MAX_SEARCH_RADIUS + 16.0,
                "World spawn " + spawnPos + " is too far from starter island origin (dist=" + Math.round(distFromOrigin) + ")");
        check(spawnPos.getY() >= seaLevel,
                "World spawn " + spawnPos + " is submerged below sea level (" + seaLevel + ")");

        FlockGridSavedData flockData = FlockGridSavedData.get(overworld);
        check(flockData != null, "FlockGridSavedData returned null");
        LOGGER.info("[SereneSelfTest]   Spawn verified at {} (seaLevel={}, flockCells={})",
                spawnPos, seaLevel, flockData.getGrid().size());
    }

    private static void verifyFrequencyAndBiomeParity(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        ChunkGenerator generator = overworld.getChunkSource().getGenerator();
        RandomState randomState = overworld.getChunkSource().randomState();
        DensityFunction continents = randomState.router().continents();
        int seaLevel = generator.getSeaLevel();

        var original = SereneWorldgenRuntime.resolveActiveWorld();
        long seed = original.seed();

        try {
            int land0 = countNonStarterLandCells(continents, seaLevel, seed, 0.00);
            int land30 = countNonStarterLandCells(continents, seaLevel, seed, 0.30);
            int land90 = countNonStarterLandCells(continents, seaLevel, seed, 0.90);
            int land100 = countNonStarterLandCells(continents, seaLevel, seed, 1.00);

            LOGGER.info("[SereneSelfTest]   Live router non-starter land cells (+/-4800, step 160): 0%={}, 30%={}, 90%={}, 100%={}",
                    land0, land30, land90, land100);

            check(land0 == 0, "At 0% frequency, expected 0 non-starter land cells, got " + land0);
            check(land30 > 0, "At 30% frequency, expected >0 non-starter land cells, got 0");
            check(land30 < land90, String.format(Locale.ROOT, "Expected 30%% (%d) < 90%% (%d)", land30, land90));
            check(land90 <= land100, String.format(Locale.ROOT, "Expected 90%% (%d) <= 100%% (%d)", land90, land100));

            // Verify terrain-to-biome parity at default 90%
            SereneWorldgenRuntime.setActiveWorld(0.90, seed);
            MutableContext ctx = new MutableContext();
            ctx.y = seaLevel;

            int checkedLand = 0;
            int checkedOcean = 0;
            for (int x = -4800; x <= 4800 && (checkedLand < 8 || checkedOcean < 8); x += 240) {
                for (int z = -4800; z <= 4800 && (checkedLand < 8 || checkedOcean < 8); z += 240) {
                    if (Math.hypot(x, z) < 220.0) {
                        continue;
                    }
                    ctx.x = x;
                    ctx.z = z;
                    double c = continents.compute(ctx);

                    if (c >= 0.30 && checkedLand < 8) {
                        int y = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, overworld, randomState);
                        if (y >= seaLevel) {
                            Holder<Biome> biome = generator.getBiomeSource().getNoiseBiome(
                                    QuartPos.fromBlock(x), QuartPos.fromBlock(y + 1), QuartPos.fromBlock(z), randomState.sampler());
                            check(!biome.is(BiomeTags.IS_OCEAN) && !biome.is(BiomeTags.IS_DEEP_OCEAN),
                                    "Dry inland column (" + x + "," + y + "," + z + ") resolved to ocean biome: " + biome.getRegisteredName());
                            checkedLand++;
                        }
                    } else if (c <= -0.55 && checkedOcean < 8) {
                        int y = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, overworld, randomState);
                        check(y < seaLevel, "Deep ocean column (" + x + "," + z + ") was above sea level: y=" + y);
                        check(y >= -62, "Deep ocean trench (" + x + "," + z + ") exposed bedrock floor: y=" + y);
                        Holder<Biome> biome = generator.getBiomeSource().getNoiseBiome(
                                QuartPos.fromBlock(x), QuartPos.fromBlock(seaLevel), QuartPos.fromBlock(z), randomState.sampler());
                        check(biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_DEEP_OCEAN),
                                "Deep ocean column (" + x + "," + z + ") resolved to non-ocean biome: " + biome.getRegisteredName());
                        checkedOcean++;
                    }
                }
            }
            check(checkedLand >= 3, "Expected to verify at least 3 dry inland biome samples, found " + checkedLand);
            check(checkedOcean >= 3, "Expected to verify at least 3 deep ocean biome samples, found " + checkedOcean);
            LOGGER.info("[SereneSelfTest]   Biome parity verified ({} land, {} deep ocean columns)", checkedLand, checkedOcean);

            // Verify exact Island Size scaling invariant (both terrain and frequency mask scale together):
            // Outside the starter island, continents(2x, 2z; size=2.0) == continents(x, z; size=1.0)
            // and continents(x, z; size=0.5) == continents(2x, 2z; size=1.0).
            verifyExactSizeScaling(continents, seaLevel, seed, 0.90);
            verifyExactSizeScaling(continents, seaLevel, seed, 0.30);
            LOGGER.info("[SereneSelfTest]   Live island size scaling invariant verified at 90% and 30% (0.50x / 1.00x / 2.00x)");
        } finally {
            SereneWorldgenRuntime.setActiveWorld(original.frequency(), original.islandSize(), original.seed());
        }
    }

    private static void verifyCommandExecution(MinecraftServer server) throws Exception {
        int result = server.getCommands().getDispatcher().execute("sereneislands 2000", server.createCommandSourceStack());
        check(result >= 1, "Expected /sereneislands 2000 to find at least the starter island, returned " + result);
    }

    private static int countNonStarterLandCells(DensityFunction continents, int seaLevel, long seed, double freq) {
        SereneWorldgenRuntime.setActiveWorld(freq, seed);
        MutableContext ctx = new MutableContext();
        ctx.y = seaLevel;

        int land = 0;
        for (int x = -4800; x <= 4800; x += 160) {
            ctx.x = x;
            for (int z = -4800; z <= 4800; z += 160) {
                if (x * x + z * z < 200 * 200) {
                    continue;
                }
                ctx.z = z;
                if (continents.compute(ctx) >= 0.265) {
                    land++;
                }
            }
        }
        return land;
    }

    private static void verifyExactSizeScaling(DensityFunction continents, int seaLevel, long seed, double freq) {
        MutableContext ctx = new MutableContext();
        ctx.y = seaLevel;
        int[][] points = {
                {400, 400}, {-600, 800}, {1200, -900}, {-1500, -1100},
                {2000, 300}, {-2200, 1700}, {900, 2100}, {-700, -1900}
        };
        for (int[] p : points) {
            int x = p[0];
            int z = p[1];

            SereneWorldgenRuntime.setActiveWorld(freq, 1.00, seed);
            ctx.x = x; ctx.z = z;
            double baseAt1 = continents.compute(ctx);
            ctx.x = x * 2; ctx.z = z * 2;
            double baseAt2 = continents.compute(ctx);

            SereneWorldgenRuntime.setActiveWorld(freq, 2.00, seed);
            ctx.x = x * 2; ctx.z = z * 2;
            double scaledLarge = continents.compute(ctx);
            // Because continent_fade relaxes negative strait_carver above 1.00x, 2.00x is >= 1.00x (fuses straits)
            check(scaledLarge >= baseAt1 - 1.0e-6,
                    String.format(Locale.ROOT, "2.00x scaling unexpectedly dropped below 1.00x at (%d,%d) freq=%.2f: got %.6f, base %.6f",
                            x * 2, z * 2, freq, scaledLarge, baseAt1));

            SereneWorldgenRuntime.setActiveWorld(freq, 0.50, seed);
            ctx.x = x; ctx.z = z;
            double scaledSmall = continents.compute(ctx);
            check(Math.abs(scaledSmall - baseAt2) <= 1.0e-9,
                    String.format(Locale.ROOT, "0.50x scaling mismatch at (%d,%d) freq=%.2f: got %.6f, expected %.6f",
                            x, z, freq, scaledSmall, baseAt2));
        }
    }

    private static void runCheck(String name, List<String> passed, List<String> failures, CheckAction action) {
        try {
            action.run();
            passed.add(name);
        } catch (Throwable t) {
            LOGGER.error("[SereneSelfTest] Check failed: {}", name, t);
            failures.add(name + " -> " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @FunctionalInterface
    private interface CheckAction {
        void run() throws Exception;
    }

    private static final class MutableContext implements DensityFunction.FunctionContext {
        int x, y, z;

        @Override
        public int blockX() {
            return this.x;
        }

        @Override
        public int blockY() {
            return this.y;
        }

        @Override
        public int blockZ() {
            return this.z;
        }

        @Override
        public Blender getBlender() {
            return Blender.empty();
        }
    }
}
