package com.sereneworldgen.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.sereneworldgen.handler.SpawnIslandHandler;
import com.sereneworldgen.util.SereneWorldgenRuntime;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Diagnostic command: /sereneislands [radius] [step]
 * Scans the Endless Ocean noise router without generating chunks and lists nearby landmasses
 * sorted by nearest shoreline distance with clickable /tp links, centroid anchors, and largest-island highlights.
 */
public final class SereneIslandsCommand {

    private static final int DEFAULT_RADIUS = 3000;
    private static final int MIN_RADIUS = 256;
    private static final int MAX_RADIUS = 12000;
    private static final int MAX_GRID_HALF_CELLS = 400; // caps grid at 801x801 to prevent main-thread stalls
    private static final int MAX_DISPLAYED = 15;
    private static final int MAX_LARGEST_HIGHLIGHTS = 3;
    private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private SereneIslandsCommand() {}

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(
                Commands.literal("sereneislands")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> scanIslands(ctx.getSource(), DEFAULT_RADIUS, -1))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(MIN_RADIUS, MAX_RADIUS))
                                .executes(ctx -> scanIslands(
                                        ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "radius"),
                                        -1))
                                .then(Commands.argument("step", IntegerArgumentType.integer(16, 256))
                                        .executes(ctx -> scanIslands(
                                                ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "radius"),
                                                IntegerArgumentType.getInteger(ctx, "step")))))
        );
    }

    private static int scanIslands(CommandSourceStack source, int radius, int requestedStep) {
        ServerLevel level = source.getLevel();
        if (!SpawnIslandHandler.isEndlessOcean(level)) {
            source.sendFailure(Component.literal("This dimension is not using the Endless Ocean preset."));
            return 0;
        }

        long startNs = System.nanoTime();
        int minSafeStep = Math.max(16, ((radius + MAX_GRID_HALF_CELLS - 1) / MAX_GRID_HALF_CELLS + 3) & ~3);
        int step = requestedStep > 0
                ? Math.max((requestedStep + 3) & ~3, minSafeStep)
                : Math.max(32, ((radius / 60) / 4) * 4);

        Vec3 origin = source.getPosition();
        int centerX = Mth.floor(origin.x) & ~3;
        int centerZ = Mth.floor(origin.z) & ~3;
        int halfCells = Math.max(1, radius / step);
        int gridDim = halfCells * 2 + 1;
        int totalCells = gridDim * gridDim;
        int originX = centerX - halfCells * step;
        int originZ = centerZ - halfCells * step;

        ChunkGenerator generator = level.getChunkSource().getGenerator();
        RandomState randomState = level.getChunkSource().randomState();
        DensityFunction continents = randomState.router().continents();
        int seaLevel = generator.getSeaLevel();

        double[] values = new double[totalCells];
        boolean[] isLand = new boolean[totalCells];
        MutableContext ctx = new MutableContext();
        ctx.y = seaLevel;

        int landCellCount = 0;
        for (int gz = 0; gz < gridDim; gz++) {
            ctx.z = originZ + gz * step;
            int rowOffset = gz * gridDim;
            for (int gx = 0; gx < gridDim; gx++) {
                ctx.x = originX + gx * step;
                double c = continents.compute(ctx);
                int idx = rowOffset + gx;
                values[idx] = c;
                if (c >= 0.265) {
                    isLand[idx] = true;
                    landCellCount++;
                }
            }
        }

        // Group contiguous 8-connected land cells into distinct landmasses
        boolean[] visited = new boolean[totalCells];
        int[] queue = new int[totalCells];
        List<Landmass> rawLandmasses = new ArrayList<>();

        for (int start = 0; start < totalCells; start++) {
            if (!isLand[start] || visited[start]) {
                continue;
            }
            int head = 0;
            int tail = 0;
            visited[start] = true;
            queue[tail++] = start;

            long sumX = 0L;
            long sumZ = 0L;
            double nearestDistSq = Double.POSITIVE_INFINITY;

            while (head < tail) {
                int cur = queue[head++];
                int cx = cur % gridDim;
                int cz = cur / gridDim;
                int wx = originX + cx * step;
                int wz = originZ + cz * step;
                sumX += wx;
                sumZ += wz;

                double dx0 = wx - centerX;
                double dz0 = wz - centerZ;
                double dSq = dx0 * dx0 + dz0 * dz0;
                if (dSq < nearestDistSq) {
                    nearestDistSq = dSq;
                }

                for (int dz = -1; dz <= 1; dz++) {
                    int nz = cz + dz;
                    if (nz < 0 || nz >= gridDim) continue;
                    int nRow = nz * gridDim;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dz == 0) continue;
                        int nx = cx + dx;
                        if (nx < 0 || nx >= gridDim) continue;
                        int nIdx = nRow + nx;
                        if (isLand[nIdx] && !visited[nIdx]) {
                            visited[nIdx] = true;
                            queue[tail++] = nIdx;
                        }
                    }
                }
            }

            // Pick a land cell near the island's centroid (favoring high interior ground) as the teleport anchor
            int cells = tail;
            double centX = (double) sumX / cells;
            double centZ = (double) sumZ / cells;
            int anchorIdx = queue[0];
            double bestScore = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < cells; i++) {
                int idx = queue[i];
                int wx = originX + (idx % gridDim) * step;
                int wz = originZ + (idx / gridDim) * step;
                double distFromCent = Math.hypot(wx - centX, wz - centZ);
                double score = values[idx] * 250.0 - distFromCent;
                if (score > bestScore) {
                    bestScore = score;
                    anchorIdx = idx;
                }
            }

            int anchorX = originX + (anchorIdx % gridDim) * step;
            int anchorZ = originZ + (anchorIdx / gridDim) * step;
            double shoreDist = Math.sqrt(nearestDistSq);
            int estDiameter = (int) Math.round(2.0 * Math.sqrt((double) cells * step * step / Math.PI));
            rawLandmasses.add(new Landmass(anchorX, anchorZ, cells, estDiameter, shoreDist));
        }

        rawLandmasses.sort(Comparator.comparingDouble(Landmass::shoreDistance));

        int inspected = 0;
        int skippedShoals = 0;
        List<VerifiedLandmass> verified = new ArrayList<>();
        for (Landmass m : rawLandmasses) {
            if (verified.size() >= MAX_DISPLAYED) {
                break;
            }
            inspected++;
            VerifiedLandmass vm = verifyLandmass(m, generator, level, randomState, seaLevel);
            if (vm == null) {
                skippedShoals++;
                continue;
            }
            verified.add(vm);
        }

        // Also surface up to 3 largest landmasses hidden further out so big islands are never missed
        List<VerifiedLandmass> largestHidden = new ArrayList<>();
        if (rawLandmasses.size() > inspected) {
            List<Landmass> bySize = new ArrayList<>(rawLandmasses.subList(inspected, rawLandmasses.size()));
            bySize.sort(Comparator.comparingInt(Landmass::estDiameter).reversed());
            for (Landmass m : bySize) {
                if (m.estDiameter < 250 || largestHidden.size() >= MAX_LARGEST_HIGHLIGHTS) {
                    break;
                }
                if (m.cells <= 1) {
                    continue;
                }
                VerifiedLandmass vm = verifyLandmass(m, generator, level, randomState, seaLevel);
                if (vm != null) {
                    largestHidden.add(vm);
                }
            }
        }

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        double freq = SereneWorldgenRuntime.resolveActiveFrequency();
        double size = SereneWorldgenRuntime.resolveActiveIslandSize();
        double landPct = (100.0 * landCellCount) / totalCells;

        int totalFound = rawLandmasses.size() - skippedShoals;
        int shownCount = verified.size() + largestHidden.size();
        String foundSummary = totalFound > shownCount
                ? String.format(Locale.ROOT, "%d (top %d shown)", totalFound, shownCount)
                : String.valueOf(totalFound);
        Component header = Component.literal(String.format(
                        Locale.ROOT,
                        "[OceanWorldGen] Freq: %d%% (%.2f) | Size: %.2fx | Radius: %d (step %d) | Land: %.2f%% | Found: %s (%d ms)",
                        Math.round(freq * 100.0), freq, size, radius, step, landPct, foundSummary, elapsedMs))
                .withStyle(ChatFormatting.GOLD);
        source.sendSuccess(() -> header, false);

        if (verified.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No landmasses found within " + radius + " blocks.")
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }

        int index = 1;
        for (VerifiedLandmass v : verified) {
            sendLandmassLine(source, "#" + index + " ", ChatFormatting.YELLOW, v, centerX, centerZ);
            index++;
        }

        if (!largestHidden.isEmpty()) {
            source.sendSuccess(() -> Component.literal("Largest further out:").withStyle(ChatFormatting.GOLD), false);
            for (VerifiedLandmass v : largestHidden) {
                sendLandmassLine(source, " * ", ChatFormatting.GREEN, v, centerX, centerZ);
            }
        }

        int remaining = rawLandmasses.size() - inspected - largestHidden.size();
        if (remaining > 0) {
            int hidden = remaining;
            source.sendSuccess(() -> Component.literal("...and " + hidden + " more further out.")
                    .withStyle(ChatFormatting.GRAY), false);
        }

        return verified.size();
    }

    private static VerifiedLandmass verifyLandmass(Landmass m, ChunkGenerator generator, ServerLevel level,
                                                   RandomState randomState, int seaLevel) {
        int surfaceY = generator.getBaseHeight(m.x, m.z, Heightmap.Types.OCEAN_FLOOR_WG, level, randomState);
        if (surfaceY < seaLevel && m.cells == 1) {
            return null; // skip 1-sample submerged shoal
        }
        int tpY = Math.max(surfaceY, seaLevel) + 1;
        Holder<Biome> biome = generator.getBiomeSource().getNoiseBiome(
                QuartPos.fromBlock(m.x), QuartPos.fromBlock(tpY), QuartPos.fromBlock(m.z), randomState.sampler());
        String biomeName = biome.unwrapKey()
                .map(k -> k.location().getPath())
                .orElse("unknown");
        return new VerifiedLandmass(m, tpY, biomeName);
    }

    private static void sendLandmassLine(CommandSourceStack source, String prefix, ChatFormatting prefixColor,
                                         VerifiedLandmass v, int centerX, int centerZ) {
        Landmass m = v.mass;
        String dir = Math.round(m.shoreDistance) == 0 ? "here" : compassBearing(m.x - centerX, m.z - centerZ);
        boolean isStarter = Math.hypot(m.x, m.z) <= 160.0;

        String coordsText = "[" + m.x + ", " + v.tpY + ", " + m.z + "]";
        MutableComponent coordsLink = Component.literal(coordsText).withStyle(Style.EMPTY
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                        "/tp @s " + m.x + " " + v.tpY + " " + m.z))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.literal("Click to teleport to " + coordsText))));

        MutableComponent line = Component.literal(prefix)
                .withStyle(prefixColor)
                .append(coordsLink)
                .append(Component.literal(String.format(
                                Locale.ROOT,
                                " (%dm %s) ~%dm wide - %s%s",
                                Math.round(m.shoreDistance), dir, m.estDiameter, v.biome,
                                isStarter ? " [starter]" : ""))
                        .withStyle(ChatFormatting.WHITE));
        source.sendSuccess(() -> line, false);
    }

    private static String compassBearing(int dx, int dz) {
        if (dx == 0 && dz == 0) {
            return "here";
        }
        double deg = Math.toDegrees(Math.atan2(dx, -dz));
        double norm = ((deg % 360.0) + 360.0) % 360.0;
        int idx = (int) Math.round(norm / 45.0) & 7;
        return COMPASS[idx];
    }

    private record Landmass(int x, int z, int cells, int estDiameter, double shoreDistance) {}
    private record VerifiedLandmass(Landmass mass, int tpY, String biome) {}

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
