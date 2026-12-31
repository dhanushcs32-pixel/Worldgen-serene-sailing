package com.sereneworldgen;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.MapCodec;
import com.sereneworldgen.command.SereneIslandsCommand;
import com.sereneworldgen.config.SereneWorldgenConfig;
import com.sereneworldgen.datagen.DataGenerators;
import com.sereneworldgen.handler.SpawnIslandHandler;
import com.sereneworldgen.selftest.SereneWorldgenSelfTest;
import com.sereneworldgen.worldgen.IslandFrequencyMask;
import com.sereneworldgen.worldgen.IslandFrequencyOffset;
import com.sereneworldgen.worldgen.IslandSizeScale;
import com.sereneworldgen.worldgen.SpawnIslandBias;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

@Mod(SereneOceanWorldgen.MOD_ID)
public class SereneOceanWorldgen {
    public static final String MOD_ID = "sereneworldgen";
    public static final Logger LOGGER = LogUtils.getLogger();

    public static final DeferredRegister<MapCodec<? extends DensityFunction>> DENSITY_FUNCTION_TYPES =
            DeferredRegister.create(BuiltInRegistries.DENSITY_FUNCTION_TYPE, MOD_ID);

    public static final DeferredHolder<MapCodec<? extends DensityFunction>, MapCodec<SpawnIslandBias>> SPAWN_ISLAND_BIAS =
            DENSITY_FUNCTION_TYPES.register("spawn_island_bias", () -> SpawnIslandBias.CODEC);

    public static final DeferredHolder<MapCodec<? extends DensityFunction>, MapCodec<IslandFrequencyMask>> ISLAND_FREQUENCY_MASK =
            DENSITY_FUNCTION_TYPES.register("island_frequency_mask", () -> IslandFrequencyMask.CODEC);

    public static final DeferredHolder<MapCodec<? extends DensityFunction>, MapCodec<IslandFrequencyOffset>> ISLAND_FREQUENCY_OFFSET =
            DENSITY_FUNCTION_TYPES.register("island_frequency_offset", () -> IslandFrequencyOffset.CODEC);

    public static final DeferredHolder<MapCodec<? extends DensityFunction>, MapCodec<IslandSizeScale>> ISLAND_SIZE_SCALE =
            DENSITY_FUNCTION_TYPES.register("island_size_scale", () -> IslandSizeScale.CODEC);

    public SereneOceanWorldgen(IEventBus modEventBus, ModContainer modContainer) {
        LOGGER.info("[SereneOceanWorldgen] Initializing Oceanic Worldgen Presets.");
        DENSITY_FUNCTION_TYPES.register(modEventBus);
        modEventBus.addListener(DataGenerators::gatherData);

        modContainer.registerConfig(ModConfig.Type.COMMON, SereneWorldgenConfig.SPEC);

        NeoForge.EVENT_BUS.register(SpawnIslandHandler.class);
        NeoForge.EVENT_BUS.register(SereneIslandsCommand.class);
        if (SereneWorldgenSelfTest.isEnabled()) {
            NeoForge.EVENT_BUS.register(SereneWorldgenSelfTest.class);
        }
    }
}
