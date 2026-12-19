package com.sereneworldgen.handler;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.Arrays;
import java.util.stream.LongStream;

public class FlockGridSavedData extends SavedData {
    public static final String DATA_NAME = "sereneworldgen_flock_grid";

    public static final Codec<FlockGridSavedData> CODEC = RecordCodecBuilder.create(instance ->
            instance.group(
                    Codec.LONG_STREAM.optionalFieldOf("Cells", LongStream.empty())
                            .forGetter(data -> Arrays.stream(data.grid.toLongArray()))
            ).apply(instance, FlockGridSavedData::fromLongStream)
    );

    public static final SavedDataType<FlockGridSavedData> TYPE = new SavedDataType<>(
            DATA_NAME,
            FlockGridSavedData::new,
            CODEC
    );

    private final FlockGrid grid = new FlockGrid();

    public FlockGridSavedData() {
    }

    private static FlockGridSavedData fromLongStream(LongStream cells) {
        FlockGridSavedData data = new FlockGridSavedData();
        cells.forEach(data.grid::addRawKey);
        return data;
    }

    public static FlockGridSavedData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    public boolean tryReserve(int blockX, int blockZ) {
        boolean reserved = grid.tryReserve(blockX, blockZ);
        if (reserved) {
            setDirty();
        }
        return reserved;
    }

    public boolean isReserved(int blockX, int blockZ) {
        return grid.isReserved(blockX, blockZ);
    }

    public FlockGrid getGrid() {
        return grid;
    }
}
