package com.sereneworldgen.handler;

import com.mojang.logging.LogUtils;
import com.sereneworldgen.datagen.DataGenerators;
import com.sereneworldgen.util.SereneLevelDataAccess;
import com.sereneworldgen.util.SereneWorldgenRuntime;
import com.sereneworldgen.util.StructureDryLandGuard;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.level.storage.WorldData;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

public class SpawnIslandHandler {
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final int SEARCH_STEP = 16;
    public static final int MAX_SEARCH_RADIUS = 128;
    public static final int MAX_SEARCH_LAYERS = MAX_SEARCH_RADIUS / SEARCH_STEP;
    public static final int FOOTPRINT_RADIUS = 24;
    public static final double REQUIRED_LAND_RATIO = 0.65;

    private static final int STARTER_FLOCK_MAX_WAIT_TICKS = 20 * 30;

    public record ColumnSample(int surfaceY, boolean isSolidDry) {}

    private static final class PendingFlock {
        final ServerLevel level;
        final BlockPos pos;
        int ticksLeft = STARTER_FLOCK_MAX_WAIT_TICKS;

        PendingFlock(ServerLevel level, BlockPos pos) {
            this.level = level;
            this.pos = pos;
        }
    }

    private static final List<PendingFlock> PENDING_FLOCKS = new ArrayList<>();

    public static boolean isEndlessOcean(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noiseGenerator
                && noiseGenerator.generatorSettings().is(DataGenerators.ENDLESS_OCEAN_KEY);
    }

    public static boolean shouldEarlyExit(int layer, double bestLandRatio, BlockPos bestCandidate) {
        return layer >= 2 && bestLandRatio >= REQUIRED_LAND_RATIO && bestCandidate != null;
    }

    @SubscribeEvent
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
        WorldData worldData = event.getServer().getWorldData();
        double freq = (worldData instanceof SereneLevelDataAccess access)
                ? access.sereneworldgen$getIslandFrequency()
                : SereneWorldgenRuntime.DEFAULT_FREQUENCY;
        double islandSize = (worldData instanceof SereneLevelDataAccess access)
                ? access.sereneworldgen$getIslandSize()
                : SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE;
        long seed = worldData.worldGenOptions().seed();
        SereneWorldgenRuntime.setActiveWorld(freq, islandSize, seed);
        StructureDryLandGuard.clearCache();
        LOGGER.info("[SereneOceanWorldgen] Active world locked: island frequency {}% ({}), island size {}x, seed {}",
                Math.round(freq * 100.0), String.format(Locale.ROOT, "%.2f", freq),
                String.format(Locale.ROOT, "%.2f", islandSize), seed);
    }

    @SubscribeEvent
    public static void onCreateSpawnPosition(LevelEvent.CreateSpawnPosition event) {
        try {
            if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
                return;
            }

            if (serverLevel.dimension() != Level.OVERWORLD || !isEndlessOcean(serverLevel)) {
                return;
            }

            LOGGER.info("[SereneOceanWorldgen] Evaluating world spawn for large island near (0, 0)...");

            BlockPos bestCandidate = null;
            double bestLandRatio = 0.0;
            Long2ObjectMap<ColumnSample> columnCache = new Long2ObjectOpenHashMap<>();

            for (int layer = 0; layer <= MAX_SEARCH_LAYERS; layer++) {
                for (int[] point : SpawnSearchPattern.ring(layer, SEARCH_STEP)) {
                    EvaluationResult result = evaluateCandidate(serverLevel, point[0], point[1], columnCache);
                    if (result.isValidIsland()) {
                        setWorldSpawn(serverLevel, event, result.spawnPos(), result.landRatio());
                        return;
                    }
                    if (result.landRatio() > bestLandRatio) {
                        bestLandRatio = result.landRatio();
                        bestCandidate = result.spawnPos();
                    }
                }

                if (shouldEarlyExit(layer, bestLandRatio, bestCandidate)) {
                    LOGGER.info("[SereneOceanWorldgen] Strong dry island found at {} (dry land: {}%) in non-habitable climate; using early fallback.",
                            bestCandidate, Math.round(bestLandRatio * 100));
                    break;
                }
            }

            if (bestCandidate != null && bestLandRatio > 0.0) {
                LOGGER.warn("[SereneOceanWorldgen] Strict island threshold not met; falling back to best candidate at {} (dry land: {}%)",
                        bestCandidate, Math.round(bestLandRatio * 100));
                setWorldSpawn(serverLevel, event, bestCandidate, bestLandRatio);
            } else {
                LOGGER.warn("[SereneOceanWorldgen] No suitable island candidate found within radius; allowing vanilla spawn placement.");
            }
        } catch (Exception e) {
            LOGGER.error("[SereneOceanWorldgen] Failed to establish world spawn position", e);
        }
    }

    public static EvaluationResult evaluateCandidate(ServerLevel level, int candX, int candZ) {
        return evaluateCandidate(level, candX, candZ, new Long2ObjectOpenHashMap<>());
    }

    public static EvaluationResult evaluateCandidate(ServerLevel level, int candX, int candZ, Long2ObjectMap<ColumnSample> cache) {
        try {
            ServerChunkCache chunkSource = level.getChunkSource();
            ChunkGenerator generator = chunkSource.getGenerator();
            RandomState randomState = chunkSource.randomState();

            ColumnSample centerSample = getOrComputeColumn(level, chunkSource, generator, randomState, cache, candX, candZ);
            int surfaceY = centerSample.surfaceY();

            if (surfaceY < 63 || !centerSample.isSolidDry()) {
                return new EvaluationResult(new BlockPos(candX, Math.max(surfaceY, 64), candZ), 0.0, false);
            }

            BlockPos centerSurfacePos = new BlockPos(candX, surfaceY, candZ);

            int totalColumns = 0;
            int solidDryColumns = 0;

            for (int dx = -FOOTPRINT_RADIUS; dx <= FOOTPRINT_RADIUS; dx += 8) {
                for (int dz = -FOOTPRINT_RADIUS; dz <= FOOTPRINT_RADIUS; dz += 8) {
                    totalColumns++;
                    ColumnSample col = getOrComputeColumn(level, chunkSource, generator, randomState, cache, candX + dx, candZ + dz);
                    if (col.isSolidDry() && col.surfaceY() >= 63) {
                        solidDryColumns++;
                    }
                }
            }

            double landRatio = totalColumns > 0 ? (double) solidDryColumns / totalColumns : 0.0;
            boolean validIsland = (landRatio >= REQUIRED_LAND_RATIO)
                    && isHabitableBiome(generator, randomState, candX, surfaceY, candZ);

            return new EvaluationResult(centerSurfacePos, landRatio, validIsland);
        } catch (Exception e) {
            LOGGER.warn("[SereneOceanWorldgen] Error evaluating candidate at ({}, {})", candX, candZ, e);
            return new EvaluationResult(new BlockPos(candX, 64, candZ), 0.0, false);
        }
    }

    public static ColumnSample computeColumnIfAbsent(Long2ObjectMap<ColumnSample> cache, int x, int z,
                                                     BiFunction<Integer, Integer, ColumnSample> computer) {
        long key = (((long) x) << 32) | (z & 0xFFFFFFFFL);
        ColumnSample cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        ColumnSample sample = computer.apply(x, z);
        cache.put(key, sample);
        return sample;
    }

    public static ColumnSample getOrComputeColumn(ServerLevel level, ServerChunkCache chunkSource, ChunkGenerator generator,
                                                  RandomState randomState, Long2ObjectMap<ColumnSample> cache, int x, int z) {
        return computeColumnIfAbsent(cache, x, z, (sx, sz) -> sampleWorldColumn(level, chunkSource, generator, randomState, sx, sz));
    }

    private static ColumnSample sampleWorldColumn(ServerLevel level, ServerChunkCache chunkSource, ChunkGenerator generator,
                                                  RandomState randomState, int x, int z) {
        int surfaceY;
        boolean solidDry = false;
        ChunkAccess chunk = chunkSource.getChunkNow(x >> 4, z >> 4);
        if (chunk != null) {
            surfaceY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
            if (surfaceY >= 63) {
                BlockState state = chunk.getBlockState(new BlockPos(x & 15, surfaceY - 1, z & 15));
                BlockState above = chunk.getBlockState(new BlockPos(x & 15, surfaceY, z & 15));
                solidDry = state.getFluidState().isEmpty() && !state.isAir() && !state.is(BlockTags.ICE) && above.getFluidState().isEmpty();
            }
        } else {
            // OCEAN_FLOOR_WG requires blocksMotion(), and NoiseBasedChunkGenerator only fills water below seaLevel (63).
            // So surfaceY >= 63 already guarantees solid terrain with dry air above, avoiding a redundant getBaseColumn().
            surfaceY = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, randomState);
            solidDry = surfaceY >= generator.getSeaLevel();
        }
        return new ColumnSample(surfaceY, solidDry);
    }

    static boolean isHabitableBiome(ChunkGenerator generator, RandomState randomState, int x, int y, int z) {
        Holder<Biome> biome = generator.getBiomeSource().getNoiseBiome(
                QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z), randomState.sampler());
        return biome.is(BiomeTags.IS_FOREST)
                || biome.is(BiomeTags.IS_TAIGA)
                || biome.is(BiomeTags.IS_JUNGLE)
                || biome.is(BiomeTags.IS_SAVANNA)
                || biome.is(Biomes.PLAINS)
                || biome.is(Biomes.CHERRY_GROVE)
                || biome.is(Biomes.MEADOW);
    }

    private static void setWorldSpawn(ServerLevel serverLevel, LevelEvent.CreateSpawnPosition event, BlockPos spawnPos, double landRatio) {
        try {
            serverLevel.setDefaultSpawnPos(spawnPos, 0.0f);
            if (serverLevel.getLevelData() instanceof ServerLevelData serverLevelData) {
                serverLevelData.setSpawn(spawnPos, 0.0f);
            }
            if (event.getSettings() != null) {
                event.getSettings().setSpawn(spawnPos, 0.0f);
            }
            event.setCanceled(true);

            LOGGER.info("[SereneOceanWorldgen] Successfully established safe World Spawn at {} on island (dry land: {}%)",
                    spawnPos, Math.round(landRatio * 100));

            PENDING_FLOCKS.add(new PendingFlock(serverLevel, spawnPos));
        } catch (Exception e) {
            LOGGER.error("[SereneOceanWorldgen] Error setting world spawn position", e);
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PENDING_FLOCKS.isEmpty()) {
            return;
        }

        Iterator<PendingFlock> iterator = PENDING_FLOCKS.iterator();
        while (iterator.hasNext()) {
            PendingFlock pending = iterator.next();
            try {
                pending.ticksLeft--;
                int minCx = (pending.pos.getX() - 7) >> 4;
                int maxCx = (pending.pos.getX() + 7) >> 4;
                int minCz = (pending.pos.getZ() - 7) >> 4;
                int maxCz = (pending.pos.getZ() + 7) >> 4;
                boolean areaLoaded = true;
                for (int cx = minCx; cx <= maxCx && areaLoaded; cx++) {
                    for (int cz = minCz; cz <= maxCz; cz++) {
                        if (!pending.level.getChunkSource().hasChunk(cx, cz)) {
                            areaLoaded = false;
                            break;
                        }
                    }
                }
                if (areaLoaded) {
                    var savedData = FlockGridSavedData.get(pending.level);
                    if (savedData.isReserved(pending.pos.getX(), pending.pos.getZ())) {
                        iterator.remove();
                        continue;
                    }
                    if (spawnSheepFlock(pending.level, pending.pos, 2, 3, true)) {
                        savedData.tryReserve(pending.pos.getX(), pending.pos.getZ());
                    } else {
                        LOGGER.warn("[SereneOceanWorldgen] Starter sheep flock could not find valid footing near {}", pending.pos);
                    }
                    iterator.remove();
                } else if (pending.ticksLeft <= 0) {
                    LOGGER.warn("[SereneOceanWorldgen] Spawn chunk at {} never finished loading; starter sheep skipped", pending.pos);
                    iterator.remove();
                }
            } catch (Exception e) {
                LOGGER.error("[SereneOceanWorldgen] Failed to process pending starter flock at {}", pending.pos, e);
                iterator.remove();
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        PENDING_FLOCKS.clear();
        SereneWorldgenRuntime.clearActiveWorldFrequency();
        StructureDryLandGuard.clearCache();
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            PENDING_FLOCKS.removeIf(p -> p.level == serverLevel);
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        try {
            if (!event.isNewChunk()) {
                return;
            }

            if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
                return;
            }

            if (serverLevel.dimension() != Level.OVERWORLD || !isEndlessOcean(serverLevel)) {
                return;
            }

            ChunkAccess chunk = event.getChunk();
            if (!(chunk instanceof LevelChunk)) {
                return;
            }

            ChunkPos chunkPos = chunk.getPos();
            int cx = chunkPos.getMinBlockX() + 8;
            int cz = chunkPos.getMinBlockZ() + 8;

            // Reject open-ocean and frozen-ocean ice chunks (~90%+ of world) before touching SavedData.
            // OCEAN_FLOOR ignores fluids, whereas MOTION_BLOCKING_NO_LEAVES returns water surface (62 + 1 = 63).
            int oceanFloorY = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, 8, 8) + 1;
            if (oceanFloorY < 63 || chunk.getBlockState(new BlockPos(8, oceanFloorY - 1, 8)).is(BlockTags.ICE)) {
                return;
            }

            int surfaceY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 8, 8) + 1;
            if (surfaceY < 63) {
                return;
            }

            // Fast reject before reading block states or scheduling a server-thread task.
            FlockGridSavedData initialGrid = FlockGridSavedData.get(serverLevel);
            if (initialGrid.isReserved(cx, cz)) {
                return;
            }

            BlockPos surfacePos = new BlockPos(cx, surfaceY, cz);
            BlockState ground = chunk.getBlockState(new BlockPos(8, surfaceY - 1, 8));
            BlockState above = chunk.getBlockState(new BlockPos(8, surfaceY, 8));

            if (above.getFluidState().isEmpty()
                    && (ground.is(BlockTags.ANIMALS_SPAWNABLE_ON) || ground.is(Blocks.GRASS_BLOCK) || ground.is(BlockTags.DIRT))) {
                if (serverLevel.getServer() != null) {
                    serverLevel.getServer().execute(() -> {
                        try {
                            if (serverLevel.getServer().isStopped()) {
                                return;
                            }
                            var savedData = FlockGridSavedData.get(serverLevel);
                            if (serverLevel.getChunkSource().hasChunk(chunkPos.x, chunkPos.z) && !savedData.isReserved(cx, cz)) {
                                AABB checkArea = new AABB(surfacePos).inflate(48.0);
                                List<Sheep> existing = serverLevel.getEntitiesOfClass(Sheep.class, checkArea);
                                if (existing.size() >= 3 || spawnSheepFlock(serverLevel, surfacePos, 2, 3)) {
                                    savedData.tryReserve(cx, cz);
                                }
                            }
                        } catch (Exception e) {
                            LOGGER.error("[SereneOceanWorldgen] Failed to evaluate passive animal spawn on chunk load at {}", chunkPos, e);
                        }
                    });
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[SereneOceanWorldgen] Error during chunk load handler", e);
        }
    }

    public static boolean isValidSheepGround(BlockState ground, boolean allowStarterSurface) {
        if (ground.is(BlockTags.ANIMALS_SPAWNABLE_ON) || ground.is(Blocks.GRASS_BLOCK) || ground.is(BlockTags.DIRT)) {
            return true;
        }
        return allowStarterSurface && (ground.is(Blocks.SNOW_BLOCK)
                || ground.is(Blocks.SNOW)
                || ground.is(Blocks.SAND)
                || ground.is(Blocks.RED_SAND)
                || ground.is(BlockTags.SAND)
                || ground.is(Blocks.TERRACOTTA)
                || ground.is(BlockTags.TERRACOTTA)
                || ground.is(Blocks.GRAVEL)
                || ground.is(Blocks.STONE));
    }

    public static boolean spawnSheepFlock(ServerLevel serverLevel, BlockPos centerPos, int minCount, int maxCount) {
        return spawnSheepFlock(serverLevel, centerPos, minCount, maxCount, false);
    }

    public static boolean spawnSheepFlock(ServerLevel serverLevel, BlockPos centerPos, int minCount, int maxCount, boolean allowStarterSurface) {
        try {
            if (serverLevel == null || centerPos == null) {
                return false;
            }

            RandomSource random = serverLevel.getRandom();
            int count = minCount + (maxCount > minCount ? random.nextInt(maxCount - minCount + 1) : 0);
            int spawned = 0;

            for (int attempt = 0; attempt < count * 5 && spawned < count; attempt++) {
                int ox = (attempt == 0) ? 0 : random.nextInt(15) - 7;
                int oz = (attempt == 0) ? 0 : random.nextInt(15) - 7;
                int targetX = centerPos.getX() + ox;
                int targetZ = centerPos.getZ() + oz;

                if (!serverLevel.getChunkSource().hasChunk(targetX >> 4, targetZ >> 4)) {
                    continue;
                }

                int targetY = serverLevel.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, targetX, targetZ);
                BlockPos sheepPos = new BlockPos(targetX, targetY, targetZ);
                BlockState ground = serverLevel.getBlockState(sheepPos.below());
                BlockState feetState = serverLevel.getBlockState(sheepPos);
                BlockState headState = serverLevel.getBlockState(sheepPos.above());

                if (targetY >= 63
                        && feetState.getFluidState().isEmpty()
                        && !feetState.is(Blocks.POWDER_SNOW)
                        && !headState.is(Blocks.POWDER_SNOW)
                        && feetState.getCollisionShape(serverLevel, sheepPos).isEmpty()
                        && headState.getCollisionShape(serverLevel, sheepPos.above()).isEmpty()
                        && isValidSheepGround(ground, allowStarterSurface)) {
                    Sheep sheep = EntityType.SHEEP.create(serverLevel);
                    if (sheep != null) {
                        sheep.moveTo(targetX + 0.5, targetY, targetZ + 0.5, random.nextFloat() * 360.0f, 0.0f);
                        sheep.finalizeSpawn(serverLevel, serverLevel.getCurrentDifficultyAt(sheepPos), MobSpawnType.CHUNK_GENERATION, null);
                        if (serverLevel.addFreshEntity(sheep)) {
                            spawned++;
                        }
                    }
                }
            }

            if (spawned > 0) {
                LOGGER.info("[SereneOceanWorldgen] Placed flock of {} sheep at {}", spawned, centerPos);
                return true;
            }
            return false;
        } catch (Exception e) {
            LOGGER.warn("[SereneOceanWorldgen] Failed to spawn sheep flock near {}", centerPos, e);
            return false;
        }
    }

    public record EvaluationResult(BlockPos spawnPos, double landRatio, boolean isValidIsland) {}
}
