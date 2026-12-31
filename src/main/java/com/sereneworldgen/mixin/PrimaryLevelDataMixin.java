package com.sereneworldgen.mixin;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.Lifecycle;
import com.sereneworldgen.config.SereneWorldgenConfig;
import com.sereneworldgen.util.SereneLevelDataAccess;
import com.sereneworldgen.util.SerenePresetTracker;
import com.sereneworldgen.util.SereneWorldgenRuntime;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.storage.PrimaryLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PrimaryLevelData.class)
public class PrimaryLevelDataMixin implements SereneLevelDataAccess {

    @Unique
    private static final String ISLAND_FREQ_NBT_KEY = "sereneworldgen_island_frequency";

    @Unique
    private static final String ISLAND_SIZE_NBT_KEY = "sereneworldgen_island_size";

    @Unique
    private boolean sereneworldgen$isSereneWorld;

    @Unique
    private double sereneworldgen$islandFrequency = SereneWorldgenRuntime.DEFAULT_FREQUENCY;

    @Unique
    private double sereneworldgen$islandSize = SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE;

    @Override
    public boolean sereneworldgen$isSereneWorld() {
        return this.sereneworldgen$isSereneWorld;
    }

    @Override
    public void sereneworldgen$setSereneWorld(boolean value) {
        this.sereneworldgen$isSereneWorld = value;
    }

    @Override
    public double sereneworldgen$getIslandFrequency() {
        return this.sereneworldgen$islandFrequency;
    }

    @Override
    public void sereneworldgen$setIslandFrequency(double value) {
        this.sereneworldgen$islandFrequency = SereneWorldgenRuntime.clampFrequency(value);
    }

    @Override
    public double sereneworldgen$getIslandSize() {
        return this.sereneworldgen$islandSize;
    }

    @Override
    public void sereneworldgen$setIslandSize(double value) {
        this.sereneworldgen$islandSize = SereneWorldgenRuntime.clampIslandSize(value);
    }

    @Inject(
            method = "<init>(Lnet/minecraft/world/level/LevelSettings;Lnet/minecraft/world/level/levelgen/WorldOptions;Lnet/minecraft/world/level/storage/PrimaryLevelData$SpecialWorldProperty;Lcom/mojang/serialization/Lifecycle;)V",
            at = @At("RETURN")
    )
    private void sereneworldgen$onNew(LevelSettings settings, WorldOptions options, PrimaryLevelData.SpecialWorldProperty prop, Lifecycle lifecycle, CallbackInfo ci) {
        // TODO (future): Preserve source world's locked settings during Singleplayer 'Re-Create World'
        this.sereneworldgen$islandFrequency = SereneWorldgenConfig.getIslandFrequency();
        this.sereneworldgen$islandSize = SereneWorldgenConfig.getIslandSize();
        if (SerenePresetTracker.isCreatingSerene()) {
            this.sereneworldgen$isSereneWorld = true;
        }
    }

    @Inject(
            method = "parse(Lcom/mojang/serialization/Dynamic;Lnet/minecraft/world/level/LevelSettings;Lnet/minecraft/world/level/storage/PrimaryLevelData$SpecialWorldProperty;Lnet/minecraft/world/level/levelgen/WorldOptions;Lcom/mojang/serialization/Lifecycle;)Lnet/minecraft/world/level/storage/PrimaryLevelData;",
            at = @At("RETURN")
    )
    private static void sereneworldgen$onParse(Dynamic<?> dynamic, LevelSettings settings, PrimaryLevelData.SpecialWorldProperty prop, WorldOptions options, Lifecycle lifecycle, CallbackInfoReturnable<PrimaryLevelData> cir) {
        PrimaryLevelData data = cir.getReturnValue();
        double savedFreq = SereneWorldgenRuntime.clampFrequency(
                dynamic.get(ISLAND_FREQ_NBT_KEY).asDouble(SereneWorldgenRuntime.DEFAULT_FREQUENCY));
        double savedSize = SereneWorldgenRuntime.clampIslandSize(
                dynamic.get(ISLAND_SIZE_NBT_KEY).asDouble(SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE));
        if (data instanceof SereneLevelDataAccess access) {
            access.sereneworldgen$setIslandFrequency(savedFreq);
            access.sereneworldgen$setIslandSize(savedSize);
            if (SerenePresetTracker.isSereneDynamic(dynamic)
                    && SerenePresetTracker.hasNoExternalExperimentals(settings.getDataConfiguration())) {
                access.sereneworldgen$setSereneWorld(true);
            }
        }
    }

    @Inject(method = "setTagData", at = @At("RETURN"))
    private void sereneworldgen$saveIslandSettings(RegistryAccess registry, CompoundTag nbt, CompoundTag playerNBT, CallbackInfo ci) {
        nbt.putDouble(ISLAND_FREQ_NBT_KEY, this.sereneworldgen$islandFrequency);
        nbt.putDouble(ISLAND_SIZE_NBT_KEY, this.sereneworldgen$islandSize);
    }

    @Inject(method = "worldGenSettingsLifecycle", at = @At("HEAD"), cancellable = true)
    private void sereneworldgen$forceStableWorldGenSettingsLifecycle(CallbackInfoReturnable<Lifecycle> cir) {
        if (this.sereneworldgen$isSereneWorld) {
            cir.setReturnValue(Lifecycle.stable());
        }
    }
}
