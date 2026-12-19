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
    private boolean sereneworldgen$isSereneWorld;

    @Unique
    private double sereneworldgen$islandFrequency = SereneWorldgenRuntime.DEFAULT_FREQUENCY;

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

    @Inject(
            method = "<init>(Lnet/minecraft/world/level/LevelSettings;Lnet/minecraft/world/level/levelgen/WorldOptions;Lnet/minecraft/world/level/storage/PrimaryLevelData$SpecialWorldProperty;Lcom/mojang/serialization/Lifecycle;)V",
            at = @At("RETURN")
    )
    private void sereneworldgen$onNew(LevelSettings settings, WorldOptions options, PrimaryLevelData.SpecialWorldProperty prop, Lifecycle lifecycle, CallbackInfo ci) {
        // TODO (next release): Preserve source world's locked frequency during Singleplayer 'Re-Create World'
        // instead of reading the current global config default if the slider was changed since original creation.
        this.sereneworldgen$islandFrequency = SereneWorldgenConfig.getIslandFrequency();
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
        if (data instanceof SereneLevelDataAccess access) {
            access.sereneworldgen$setIslandFrequency(savedFreq);
            if (SerenePresetTracker.isSereneDynamic(dynamic)
                    && SerenePresetTracker.hasNoExternalExperimentals(settings.getDataConfiguration())) {
                access.sereneworldgen$setSereneWorld(true);
            }
        }
    }

    @Inject(method = "setTagData", at = @At("RETURN"))
    private void sereneworldgen$saveIslandFrequency(RegistryAccess registry, CompoundTag nbt, CompoundTag playerNBT, CallbackInfo ci) {
        nbt.putDouble(ISLAND_FREQ_NBT_KEY, this.sereneworldgen$islandFrequency);
    }

    @Inject(method = "worldGenSettingsLifecycle", at = @At("HEAD"), cancellable = true)
    private void sereneworldgen$forceStableWorldGenSettingsLifecycle(CallbackInfoReturnable<Lifecycle> cir) {
        if (this.sereneworldgen$isSereneWorld) {
            cir.setReturnValue(Lifecycle.stable());
        }
    }
}
