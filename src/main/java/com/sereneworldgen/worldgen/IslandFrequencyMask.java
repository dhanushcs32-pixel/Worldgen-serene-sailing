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
        // Scale by size^0.75 above 1.0x (~2.83x at 4.00x) so multi-thousand-block continents fit intact
        // inside frequency pockets without stretching 4x4 macro-blocks to extreme ~15km voids.
        double maskScale = size > SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE ? Math.pow(size, 0.75) : size;
        double invScale = 1.0 / maskScale;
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
