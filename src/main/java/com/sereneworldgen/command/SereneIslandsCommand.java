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
 * with clickable /tp links, distance/bearing, approximate width, and land coverage percentage.
 */
public final class SereneIslandsCommand {

    private static final int DEFAULT_RADIUS = 3000;
    private static final int MIN_RADIUS = 256;
    private static final int MAX_RADIUS = 12000;
    private static final int MAX_DISPLAYED = 15;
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
        // TODO (next release): Cap max grid dimensions (e.g. step >= Math.max(16, radius / 400) or gridDim <= 801)
        // so /sereneislands 12000 16 (2.25M samples) cannot stall the server thread for ~18-20s.
        int step = requestedStep > 0
                ? requestedStep
                : Math.max(32, ((radius / 60) / 4) * 4);

        Vec3 origin = source.getPosition();
        int centerX = Mth.floor(origin.x);
        int centerZ = Mth.floor(origin.z);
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
                if (c >= 0.145) {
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

            int cells = 0;
            int peakIdx = start;
            double peakVal = values[start];

            while (head < tail) {
                int cur = queue[head++];
                cells++;
                if (values[cur] > peakVal) {
                    peakVal = values[cur];
                    peakIdx = cur;
                }

                int cx = cur % gridDim;
                int cz = cur / gridDim;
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

            int peakX = originX + (peakIdx % gridDim) * step;
            int peakZ = originZ + (peakIdx / gridDim) * step;
            double dist = Math.hypot(peakX - centerX, peakZ - centerZ);
            int estDiameter = (int) Math.round(2.0 * Math.sqrt((double) cells * step * step / Math.PI));
            rawLandmasses.add(new Landmass(peakX, peakZ, cells, estDiameter, dist));
        }

        rawLandmasses.sort(Comparator.comparingDouble(Landmass::distance));

        int inspected = 0;
        int skippedShoals = 0;
        List<VerifiedLandmass> verified = new ArrayList<>();
        for (Landmass m : rawLandmasses) {
            if (verified.size() >= MAX_DISPLAYED) {
                break;
            }
            inspected++;
            int surfaceY = generator.getBaseHeight(m.x, m.z, Heightmap.Types.OCEAN_FLOOR_WG, level, randomState);
            if (surfaceY < seaLevel && m.cells == 1) {
                skippedShoals++;
                continue; // skip 1-sample submerged shoal
            }
            int tpY = Math.max(surfaceY, seaLevel) + 1;
            Holder<Biome> biome = generator.getBiomeSource().getNoiseBiome(
                    QuartPos.fromBlock(m.x), QuartPos.fromBlock(tpY), QuartPos.fromBlock(m.z), randomState.sampler());
            String biomeName = biome.unwrapKey()
                    .map(k -> k.location().getPath())
                    .orElse("unknown");
            verified.add(new VerifiedLandmass(m, tpY, biomeName));
        }

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        double freq = SereneWorldgenRuntime.resolveActiveFrequency();
        double landPct = (100.0 * landCellCount) / totalCells;

        Component header = Component.literal(String.format(
                        Locale.ROOT,
                        "[OceanWorldGen] Freq: %d%% (%.2f) | Radius: %d (step %d) | Land: %.2f%% | Found: %d (%d ms)",
                        Math.round(freq * 100.0), freq, radius, step, landPct, rawLandmasses.size() - skippedShoals, elapsedMs))
                .withStyle(ChatFormatting.GOLD);
        source.sendSuccess(() -> header, false);

        if (verified.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No landmasses found within " + radius + " blocks.")
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }

        int index = 1;
        for (VerifiedLandmass v : verified) {
            Landmass m = v.mass;
            String dir = compassBearing(m.x - centerX, m.z - centerZ);
            boolean isStarter = Math.hypot(m.x, m.z) <= 160.0;

            String coordsText = "[" + m.x + ", " + v.tpY + ", " + m.z + "]";
            MutableComponent coordsLink = Component.literal(coordsText).withStyle(Style.EMPTY
                    .withColor(ChatFormatting.AQUA)
                    .withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                            "/tp @s " + m.x + " " + v.tpY + " " + m.z))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            Component.literal("Click to teleport to " + coordsText))));

            MutableComponent line = Component.literal("#" + index + " ")
                    .withStyle(ChatFormatting.YELLOW)
                    .append(coordsLink)
                    .append(Component.literal(String.format(
                                    Locale.ROOT,
                                    " (%dm %s) ~%dm wide - %s%s",
                                    Math.round(m.distance), dir, m.estDiameter, v.biome,
                                    isStarter ? " [starter]" : ""))
                            .withStyle(ChatFormatting.WHITE));
            source.sendSuccess(() -> line, false);
            index++;
        }

        int remaining = rawLandmasses.size() - inspected;
        if (remaining > 0) {
            int hidden = remaining;
            source.sendSuccess(() -> Component.literal("...and " + hidden + " more further out.")
                    .withStyle(ChatFormatting.GRAY), false);
        }

        return verified.size();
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

    private record Landmass(int x, int z, int cells, int estDiameter, double distance) {}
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
