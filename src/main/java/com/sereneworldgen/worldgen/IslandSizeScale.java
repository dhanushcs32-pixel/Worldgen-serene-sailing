package com.sereneworldgen.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.sereneworldgen.util.SereneWorldgenRuntime;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.blending.Blender;

/**
 * Scales the horizontal sampling coordinates (x, z) of its argument by {@code 1 / islandSize}.
 * <ul>
 *   <li>{@code 1.00x}: direct passthrough (seed-identical to 1.4.0).</li>
 *   <li>{@code < 1.00x} (e.g. {@code 0.40x}): compresses features horizontally into smaller islets.</li>
 *   <li>{@code > 1.00x} (up to {@code 4.00x}): stretches features horizontally into broad continents;
 *       when {@code continentFadeMin < 1.0}, smoothly attenuates archipelago-scale noise (straits and
 *       small island lifts) down to {@code continentFadeMin} so true multi-thousand-block continents emerge.</li>
 * </ul>
 */
public record IslandSizeScale(
        DensityFunction argument,
        double sizeOverride,
        double continentFadeMin
) implements DensityFunction {

    public IslandSizeScale(DensityFunction argument, double sizeOverride) {
        this(argument, sizeOverride, 1.0);
    }

    public static final MapCodec<IslandSizeScale> CODEC = RecordCodecBuilder.mapCodec(instance ->
            instance.group(
                    DensityFunction.HOLDER_HELPER_CODEC.fieldOf("argument").forGetter(IslandSizeScale::argument),
                    Codec.DOUBLE.optionalFieldOf("size", -1.0).forGetter(IslandSizeScale::sizeOverride),
                    Codec.DOUBLE.optionalFieldOf("continent_fade_min", 1.0).forGetter(IslandSizeScale::continentFadeMin)
            ).apply(instance, IslandSizeScale::new)
    );

    public static final KeyDispatchDataCodec<IslandSizeScale> KEY_CODEC = KeyDispatchDataCodec.of(CODEC);

    /** Size at which archipelago straits/lifts finish fading so Huge/Continents fuse completely. */
    private static final double CONTINENT_FADE_END = 2.50;

    /** Returns 1.0 for size <= 1.0x, smoothly tapering down to {@code fadeMin} by 2.50x. */
    public static double fadeWeightFor(double size, double fadeMin) {
        if (size <= SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE || fadeMin >= 1.0 - 1.0e-6) {
            return 1.0;
        }
        double clampedMin = Math.clamp(fadeMin, 0.0, 1.0);
        double span = CONTINENT_FADE_END - SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE;
        double t = Math.clamp((size - SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE) / span, 0.0, 1.0);
        double s = t * t * (3.0 - 2.0 * t);
        return 1.0 - (1.0 - clampedMin) * s;
    }

    @Override
    public double compute(FunctionContext ctx) {
        if (ctx == null) {
            return 0.0;
        }
        double size = resolveSize();
        double val;
        if (Math.abs(size - SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE) <= 1.0e-4) {
            val = this.argument.compute(ctx);
        } else {
            double invSize = 1.0 / size;
            MutableScaledContext scaled = SCALED_CTX.get();
            scaled.x = Mth.floor(ctx.blockX() * invSize);
            scaled.y = ctx.blockY();
            scaled.z = Mth.floor(ctx.blockZ() * invSize);
            scaled.blender = ctx.getBlender();
            val = this.argument.compute(scaled);
        }
        double weight = fadeWeightFor(size, this.continentFadeMin);
        return weight < 1.0 ? val * weight : val;
    }

    @Override
    public void fillArray(double[] array, ContextProvider contextProvider) {
        double size = resolveSize();
        if (Math.abs(size - SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE) <= 1.0e-4) {
            this.argument.fillArray(array, contextProvider);
            return;
        }
        contextProvider.fillAllDirectly(array, this);
    }

    @Override
    public DensityFunction mapAll(Visitor visitor) {
        // Strip inner FLAT_CACHE markers inside scaled coordinates so NoiseChunk does not build
        // misaligned 5x5 chunk-local flat caches (outer natural_offset / scaled_factor already flat_cache).
        Visitor innerVisitor = new Visitor() {
            @Override
            public DensityFunction apply(DensityFunction df) {
                if (df instanceof DensityFunctions.MarkerOrMarked marker
                        && ((Object) marker.type()) instanceof StringRepresentable type
                        && "flat_cache".equals(type.getSerializedName())) {
                    return marker.wrapped();
                }
                return visitor.apply(df);
            }

            @Override
            public NoiseHolder visitNoise(NoiseHolder noiseHolder) {
                return visitor.visitNoise(noiseHolder);
            }
        };
        return visitor.apply(new IslandSizeScale(
                this.argument.mapAll(innerVisitor),
                this.sizeOverride,
                this.continentFadeMin
        ));
    }

    @Override
    public double minValue() {
        return Math.min(0.0, this.argument.minValue());
    }

    @Override
    public double maxValue() {
        return Math.max(0.0, this.argument.maxValue());
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return KEY_CODEC;
    }

    private double resolveSize() {
        if (this.sizeOverride > 0.0 && Double.isFinite(this.sizeOverride)) {
            return SereneWorldgenRuntime.clampIslandSize(this.sizeOverride);
        }
        return SereneWorldgenRuntime.resolveActiveIslandSize();
    }

    private static final ThreadLocal<MutableScaledContext> SCALED_CTX =
            ThreadLocal.withInitial(MutableScaledContext::new);

    private static final class MutableScaledContext implements FunctionContext {
        int x, y, z;
        Blender blender = Blender.empty();

        @Override public int blockX() { return this.x; }
        @Override public int blockY() { return this.y; }
        @Override public int blockZ() { return this.z; }
        @Override public Blender getBlender() { return this.blender; }
    }
}
