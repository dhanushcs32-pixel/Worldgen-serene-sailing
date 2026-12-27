package com.sereneworldgen.util;

import com.sereneworldgen.datagen.DataGenerators;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.structures.BuriedTreasureStructure;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentStructure;
import net.minecraft.world.level.levelgen.structure.structures.OceanRuinStructure;
import net.minecraft.world.level.levelgen.structure.structures.ShipwreckStructure;
import net.minecraft.world.level.levelgen.structure.structures.SwampHutStructure;
import net.minecraft.world.level.levelgen.structure.structures.WoodlandMansionStructure;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rejects land-only surface structures (vanilla and modded) whose footprint falls over open ocean
 * in Endless Ocean worlds, while leaving aquatic, underground, and sky structures untouched.
 */
public final class StructureDryLandGuard {

    /** Cardinals first for faster fail-fast rejection along coastlines. */
    private static final int[][] DIRECTIONS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    private static final Map<Structure, Boolean> AQUATIC_CACHE = new ConcurrentHashMap<>();

    private StructureDryLandGuard() {}

    public static void clearCache() {
        AQUATIC_CACHE.clear();
    }

    public static boolean isValidPlacement(Structure structure, Structure.GenerationContext context, Structure.GenerationStub stub) {
        if (!(context.chunkGenerator() instanceof NoiseBasedChunkGenerator noiseGen)
                || !noiseGen.generatorSettings().is(DataGenerators.ENDLESS_OCEAN_KEY)) {
            return true;
        }

        if (structure.step() != GenerationStep.Decoration.SURFACE_STRUCTURES) {
            return true;
        }

        if (structure instanceof ShipwreckStructure
                || structure instanceof OceanMonumentStructure
                || structure instanceof OceanRuinStructure
                || structure instanceof BuriedTreasureStructure) {
            return true;
        }

        if (isExclusivelyAquaticStructure(structure)) {
            return true;
        }

        int seaLevel = context.chunkGenerator().getSeaLevel();
        BlockPos pos = stub.position();
        if (pos.getY() > seaLevel + 120) {
            return true;
        }

        int cx = pos.getX();
        int cz = pos.getZ();
        int centerFloor = oceanFloorY(context, cx, cz);

        // Exempt genuinely underground structures buried beneath solid terrain, not structures sitting on an underwater seabed.
        if (pos.getY() < centerFloor - 4) {
            return true;
        }

        if (structure instanceof SwampHutStructure) {
            return centerFloor >= seaLevel - 4;
        }

        if (centerFloor < seaLevel) {
            return false;
        }

        if (structure instanceof WoodlandMansionStructure) {
            return hasDryFootprint(context, cx, cz, seaLevel, 32, 16, 0.75, 1);
        }
        if (structure instanceof JigsawStructure) {
            return hasDryFootprint(context, cx, cz, seaLevel, 28, 14, 0.75, 1);
        }

        return hasDryFootprint(context, cx, cz, seaLevel, 12, 0, 0.80, 0);
    }

    private static boolean isExclusivelyAquaticStructure(Structure structure) {
        return AQUATIC_CACHE.computeIfAbsent(structure, s -> {
            boolean hasAny = false;
            boolean hasOcean = false;
            for (Holder<Biome> biome : s.biomes()) {
                hasAny = true;
                if (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_DEEP_OCEAN)) {
                    hasOcean = true;
                } else if (!biome.is(BiomeTags.IS_BEACH) && !biome.is(BiomeTags.IS_RIVER) && !biome.is(Biomes.STONY_SHORE)) {
                    return false;
                }
            }
            return hasAny && hasOcean;
        });
    }

    private static boolean hasDryFootprint(Structure.GenerationContext context, int cx, int cz, int seaLevel,
                                           int outerRadius, int innerRadius, double minDryRatio, int maxOuterDeepWater) {
        int maxTotal = 1 + (innerRadius > 0 ? DIRECTIONS.length : 0) + DIRECTIONS.length;
        int minDryNeeded = (int) Math.ceil(maxTotal * minDryRatio - 1.0e-9);
        int checked = 1;
        int dry = 1; // Center was already verified >= seaLevel

        if (innerRadius > 0) {
            int diagInner = (int) Math.round(innerRadius * 0.7071);
            for (int[] dir : DIRECTIONS) {
                int r = (dir[0] != 0 && dir[1] != 0) ? diagInner : innerRadius;
                int floorY = oceanFloorY(context, cx + dir[0] * r, cz + dir[1] * r);
                if (floorY < seaLevel - 3) {
                    return false;
                }
                checked++;
                if (floorY >= seaLevel) {
                    dry++;
                } else if (dry + (maxTotal - checked) < minDryNeeded) {
                    return false;
                }
            }
        }

        int outerDeepWater = 0;
        int diagOuter = (int) Math.round(outerRadius * 0.7071);
        for (int[] dir : DIRECTIONS) {
            int r = (dir[0] != 0 && dir[1] != 0) ? diagOuter : outerRadius;
            int floorY = oceanFloorY(context, cx + dir[0] * r, cz + dir[1] * r);
            if (floorY < seaLevel - 3 && ++outerDeepWater > maxOuterDeepWater) {
                return false;
            }
            checked++;
            if (floorY >= seaLevel) {
                dry++;
            } else if (dry + (maxTotal - checked) < minDryNeeded) {
                return false;
            }
        }

        return dry >= minDryNeeded;
    }

    private static int oceanFloorY(Structure.GenerationContext context, int x, int z) {
        return context.chunkGenerator().getBaseHeight(
                x, z, Heightmap.Types.OCEAN_FLOOR_WG, context.heightAccessor(), context.randomState());
    }
}
