package com.sereneworldgen.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.sereneworldgen.util.SereneWorldgenRuntime;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

import java.util.Arrays;

/**
 * Macro-scale C2-smooth archipelago gate in [0.0, 1.0].
 * Scales cell sampling proportionally with the active world's island size so continents
 * stay intact inside their mask pockets and sloped_cheese jaggedness gating stays aligned.
 */
public record IslandFrequencyMask(double frequencyOverride) implements DensityFunction.SimpleFunction {

    public static final MapCodec<IslandFrequencyMask> CODEC = RecordCodecBuilder.mapCodec(instance ->
            instance.group(
                    Codec.DOUBLE.optionalFieldOf("frequency", -1.0).forGetter(IslandFrequencyMask::frequencyOverride)
            ).apply(instance, IslandFrequencyMask::new)
    );

    public static final KeyDispatchDataCodec<IslandFrequencyMask> KEY_CODEC = KeyDispatchDataCodec.of(CODEC);

    @Override
    public double compute(FunctionContext ctx) {
        if (ctx == null) {
            return 0.0;
        }
        SereneWorldgenRuntime.ActiveWorld world = SereneWorldgenRuntime.resolveActiveWorld();
        double size = world.islandSize();
        double invScale = 1.0 / size;
        double sx = ctx.blockX() * invScale;
        double sz = ctx.blockZ() * invScale;

        if (this.frequencyOverride >= 0.0 && Double.isFinite(this.frequencyOverride)) {
            double activeFraction = IslandFrequencyMath.activeFractionFor(
                    SereneWorldgenRuntime.clampFrequency(this.frequencyOverride));
            return IslandFrequencyMath.evaluateAt(sx, sz, world.seed(), activeFraction);
        }

        return IslandFrequencyMath.evaluateAt(sx, sz, world.seed(), world.activeFraction());
    }

    @Override
    public void fillArray(double[] array, ContextProvider contextProvider) {
        double activeFraction = (this.frequencyOverride >= 0.0 && Double.isFinite(this.frequencyOverride))
                ? IslandFrequencyMath.activeFractionFor(SereneWorldgenRuntime.clampFrequency(this.frequencyOverride))
                : SereneWorldgenRuntime.resolveActiveWorld().activeFraction();
        if (activeFraction >= 1.0 - 1.0e-4) {
            Arrays.fill(array, 1.0);
            return;
        }
        if (activeFraction <= 1.0e-4) {
            Arrays.fill(array, 0.0);
            return;
        }
        contextProvider.fillAllDirectly(array, this);
    }

    @Override
    public double minValue() {
        return 0.0;
    }

    @Override
    public double maxValue() {
        return 1.0;
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return KEY_CODEC;
    }
}
