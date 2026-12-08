package com.sereneworldgen.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.sereneworldgen.util.SereneWorldgenRuntime;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * Applies {@link IslandFrequencyMask} to the natural ocean/island offset:
 * <ul>
 *   <li>{@code freq == 0.90}: returns {@code naturalOffset} unchanged.</li>
 *   <li>{@code freq < 0.90}: first gently lowers high mountain peaks toward coastal hills as the
 *       mask drops, then smoothly submerges the entire island into deep ocean so peaks never
 *       remain poking out as bare stone cliffs once their foothills are underwater.</li>
 *   <li>{@code freq > 0.90}: gently lifts only near-surface seamounts ({@code nat in [-0.58, -0.36]})
 *       by up to {@code +0.05} at 100%, leaving open ocean untouched.</li>
 * </ul>
 */
public record IslandFrequencyOffset(
        DensityFunction naturalOffset,
        DensityFunction mask,
        double deepFloor,
        double frequencyOverride
) implements DensityFunction {

    public static final double DEFAULT_DEEP_FLOOR = -1.05;
    private static final double COAST_LEVEL_REF = -0.46;
    private static final double MAX_SEAMOUNT_BOOST = 0.05;

    public static final MapCodec<IslandFrequencyOffset> CODEC = RecordCodecBuilder.mapCodec(instance ->
            instance.group(
                    DensityFunction.HOLDER_HELPER_CODEC.fieldOf("natural_offset").forGetter(IslandFrequencyOffset::naturalOffset),
                    DensityFunction.HOLDER_HELPER_CODEC.fieldOf("mask").forGetter(IslandFrequencyOffset::mask),
                    Codec.DOUBLE.optionalFieldOf("deep_floor", DEFAULT_DEEP_FLOOR).forGetter(IslandFrequencyOffset::deepFloor),
                    Codec.DOUBLE.optionalFieldOf("frequency", -1.0).forGetter(IslandFrequencyOffset::frequencyOverride)
            ).apply(instance, IslandFrequencyOffset::new)
    );

    public static final KeyDispatchDataCodec<IslandFrequencyOffset> KEY_CODEC = KeyDispatchDataCodec.of(CODEC);

    @Override
    public double compute(FunctionContext ctx) {
        double nat = this.naturalOffset.compute(ctx);
        double freq = resolveFrequency();
        if (Math.abs(freq - SereneWorldgenRuntime.DEFAULT_FREQUENCY) <= 1.0e-4) {
            return nat;
        }
        if (freq < SereneWorldgenRuntime.DEFAULT_FREQUENCY) {
            double m = Math.clamp(this.mask.compute(ctx), 0.0, 1.0);
            if (m >= 0.9999) {
                return nat;
            }
            if (m <= 1.0e-4) {
                return Math.min(nat, this.deepFloor);
            }
            double peakCompress = smoothstep(0.60, 1.0, m);
            double leveledNat = nat > COAST_LEVEL_REF
                    ? (COAST_LEVEL_REF + peakCompress * (nat - COAST_LEVEL_REF))
                    : nat;

            double sinkMask = smoothstep(0.0, 0.75, m);
            double suppressed = Math.min(leveledNat, this.deepFloor);
            return suppressed + sinkMask * (leveledNat - suppressed);
        }
        if (nat <= -0.58 || nat >= -0.36) {
            return nat;
        }
        double extra = Math.clamp((freq - SereneWorldgenRuntime.DEFAULT_FREQUENCY)
                / (1.0 - SereneWorldgenRuntime.DEFAULT_FREQUENCY), 0.0, 1.0);
        double seamountBell = smoothstep(-0.58, -0.52, nat) * (1.0 - smoothstep(-0.46, -0.36, nat));
        return nat + MAX_SEAMOUNT_BOOST * extra * seamountBell;
    }

    @Override
    public void fillArray(double[] array, ContextProvider contextProvider) {
        if (Math.abs(resolveFrequency() - SereneWorldgenRuntime.DEFAULT_FREQUENCY) <= 1.0e-4) {
            this.naturalOffset.fillArray(array, contextProvider);
            return;
        }
        contextProvider.fillAllDirectly(array, this);
    }

    @Override
    public DensityFunction mapAll(Visitor visitor) {
        return visitor.apply(new IslandFrequencyOffset(
                this.naturalOffset.mapAll(visitor),
                this.mask.mapAll(visitor),
                this.deepFloor,
                this.frequencyOverride
        ));
    }

    @Override
    public double minValue() {
        return Math.min(this.naturalOffset.minValue(), this.deepFloor);
    }

    @Override
    public double maxValue() {
        return this.naturalOffset.maxValue() + MAX_SEAMOUNT_BOOST;
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return KEY_CODEC;
    }

    private double resolveFrequency() {
        if (this.frequencyOverride >= 0.0 && Double.isFinite(this.frequencyOverride)) {
            return SereneWorldgenRuntime.clampFrequency(this.frequencyOverride);
        }
        return SereneWorldgenRuntime.resolveActiveFrequency();
    }

    private static double smoothstep(double edge0, double edge1, double x) {
        double t = Math.clamp((x - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
