package com.sereneworldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import com.sereneworldgen.worldgen.IslandFrequencyMask;
import com.sereneworldgen.worldgen.IslandFrequencyOffset;
import com.sereneworldgen.worldgen.IslandSizeScale;
import com.sereneworldgen.worldgen.SpawnIslandBias;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Validates custom MapCodecs and decodes shipped worldgen JSONs through Minecraft's real Codecs. */
public class WorldgenCodecTest {

    private static RegistryOps<JsonElement> stubRegistryOps;

    @BeforeAll
    static void setup() {
        TestMinecraftBootstrap.ensureBootstrapped();
        RegistryOps.RegistryInfoLookup lookup = new RegistryOps.RegistryInfoLookup() {
            @Override
            public <T> Optional<RegistryOps.RegistryInfo<T>> lookup(ResourceKey<? extends Registry<? extends T>> registryKey) {
                HolderOwner<T> owner = new HolderOwner<>() {};
                HolderGetter<T> getter = new HolderGetter<>() {
                    @Override
                    public Optional<Holder.Reference<T>> get(ResourceKey<T> id) {
                        return Optional.of(Holder.Reference.createStandAlone(owner, id));
                    }

                    @Override
                    public Optional<HolderSet.Named<T>> get(TagKey<T> tag) {
                        return Optional.empty();
                    }
                };
                return Optional.of(new RegistryOps.RegistryInfo<>(owner, getter, Lifecycle.stable()));
            }
        };
        stubRegistryOps = RegistryOps.create(JsonOps.INSTANCE, lookup);
    }

    private static Path resourcesRoot() throws URISyntaxException {
        URL url = WorldgenCodecTest.class.getResource("/pack.mcmeta");
        assertNotNull(url);
        return Path.of(url.toURI()).getParent();
    }

    @Test
    @DisplayName("Custom DensityFunction MapCodecs round-trip cleanly through JsonOps")
    void customCodecsRoundTrip() {
        Codec<SpawnIslandBias> biasCodec = SpawnIslandBias.CODEC.codec();
        SpawnIslandBias bias = new SpawnIslandBias(130.0, 40.0);
        JsonElement biasJson = biasCodec.encodeStart(JsonOps.INSTANCE, bias).getOrThrow();
        assertEquals(bias, biasCodec.parse(JsonOps.INSTANCE, biasJson).getOrThrow());

        Codec<IslandFrequencyMask> maskCodec = IslandFrequencyMask.CODEC.codec();
        IslandFrequencyMask maskDefault = new IslandFrequencyMask(-1.0);
        IslandFrequencyMask maskCustom = new IslandFrequencyMask(0.35);
        assertEquals(maskDefault, maskCodec.parse(JsonOps.INSTANCE,
                maskCodec.encodeStart(JsonOps.INSTANCE, maskDefault).getOrThrow()).getOrThrow());
        assertEquals(maskCustom, maskCodec.parse(JsonOps.INSTANCE,
                maskCodec.encodeStart(JsonOps.INSTANCE, maskCustom).getOrThrow()).getOrThrow());

        Codec<IslandFrequencyOffset> offsetCodec = IslandFrequencyOffset.CODEC.codec();
        IslandFrequencyOffset offset = new IslandFrequencyOffset(
                DensityFunctions.constant(-0.45),
                DensityFunctions.constant(0.75),
                -1.05,
                0.60);
        JsonElement offsetJson = offsetCodec.encodeStart(stubRegistryOps, offset).getOrThrow();
        IslandFrequencyOffset decodedOffset = offsetCodec.parse(stubRegistryOps, offsetJson).getOrThrow();
        assertEquals(offset.deepFloor(), decodedOffset.deepFloor(), 1e-9);
        assertEquals(offset.frequencyOverride(), decodedOffset.frequencyOverride(), 1e-9);
        var ctx = new WorldgenLoadTest.DummyContext(100, 64, 100);
        assertEquals(offset.naturalOffset().compute(ctx), decodedOffset.naturalOffset().compute(ctx), 1e-9);
        assertEquals(offset.mask().compute(ctx), decodedOffset.mask().compute(ctx), 1e-9);
        assertEquals(offset.compute(ctx), decodedOffset.compute(ctx), 1e-9);

        Codec<IslandSizeScale> scaleCodec = IslandSizeScale.CODEC.codec();
        IslandSizeScale scale = new IslandSizeScale(DensityFunctions.constant(-0.35), 1.50);
        JsonElement scaleJson = scaleCodec.encodeStart(stubRegistryOps, scale).getOrThrow();
        IslandSizeScale decodedScale = scaleCodec.parse(stubRegistryOps, scaleJson).getOrThrow();
        assertEquals(scale.sizeOverride(), decodedScale.sizeOverride(), 1e-9);
        assertEquals(scale.compute(ctx), decodedScale.compute(ctx), 1e-9);
    }

    @Test
    @DisplayName("Every shipped density_function/*.json decodes cleanly through Minecraft/mod Codecs")
    void allShippedDensityFunctionsDecode() throws IOException, URISyntaxException {
        Path dfDir = resourcesRoot().resolve("data/sereneworldgen/worldgen/density_function");
        Set<String> customFiles = Set.of(
                "spawn_island_bias.json",
                "island_frequency_mask.json",
                "island_frequency_offset.json",
                "island_size_scale.json",
                "scaled_factor.json",
                "scaled_jaggedness.json"
        );

        int vanillaDecoded = 0;
        try (Stream<Path> files = Files.list(dfDir)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                String name = file.getFileName().toString();
                JsonElement json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));

                if (!customFiles.contains(name)) {
                    DataResult<DensityFunction> result = DensityFunction.DIRECT_CODEC.parse(stubRegistryOps, json);
                    assertTrue(result.isSuccess(),
                            () -> "Failed to decode " + name + ": " + result.error().map(DataResult.Error::message).orElse("unknown"));
                    vanillaDecoded++;
                }
            }
        }
        assertEquals(11, vanillaDecoded, "Expected 11 vanilla-codec density function files");

        // Validate the 3 custom-type density function JSONs directly against their registered MapCodecs
        JsonObject biasJson = JsonParser.parseString(
                Files.readString(dfDir.resolve("spawn_island_bias.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("sereneworldgen:spawn_island_bias", biasJson.get("type").getAsString());
        SpawnIslandBias decodedBias = SpawnIslandBias.CODEC.codec().parse(stubRegistryOps, biasJson).getOrThrow();
        assertEquals(130.0, decodedBias.radius(), 1e-9);
        assertEquals(40.0, decodedBias.coreRadius(), 1e-9);

        JsonObject maskJson = JsonParser.parseString(
                Files.readString(dfDir.resolve("island_frequency_mask.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("minecraft:flat_cache", maskJson.get("type").getAsString());
        JsonObject cache2d = maskJson.getAsJsonObject("argument");
        assertEquals("minecraft:cache_2d", cache2d.get("type").getAsString());
        JsonObject innerMask = cache2d.getAsJsonObject("argument");
        assertEquals("sereneworldgen:island_frequency_mask", innerMask.get("type").getAsString());
        IslandFrequencyMask decodedMask = IslandFrequencyMask.CODEC.codec().parse(stubRegistryOps, innerMask).getOrThrow();
        assertEquals(-1.0, decodedMask.frequencyOverride(), 1e-9);

        JsonObject offsetJson = JsonParser.parseString(
                Files.readString(dfDir.resolve("island_frequency_offset.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("sereneworldgen:island_frequency_offset", offsetJson.get("type").getAsString());
        IslandFrequencyOffset decodedOffset = IslandFrequencyOffset.CODEC.codec().parse(stubRegistryOps, offsetJson).getOrThrow();
        assertEquals(-1.05, decodedOffset.deepFloor(), 1e-9);

        JsonObject scaleJson = JsonParser.parseString(
                Files.readString(dfDir.resolve("island_size_scale.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("minecraft:add", scaleJson.get("type").getAsString());
        JsonObject mainScale = scaleJson.getAsJsonObject("argument1");
        assertEquals("sereneworldgen:island_size_scale", mainScale.get("type").getAsString());
        IslandSizeScale decodedMain = IslandSizeScale.CODEC.codec().parse(stubRegistryOps, mainScale).getOrThrow();
        assertEquals(1.0, decodedMain.continentFadeMin(), 1e-9);

        JsonObject archAndStrait = scaleJson.getAsJsonObject("argument2");
        JsonObject archScale = archAndStrait.getAsJsonObject("argument1");
        IslandSizeScale decodedArch = IslandSizeScale.CODEC.codec().parse(stubRegistryOps, archScale).getOrThrow();
        assertEquals(0.15, decodedArch.continentFadeMin(), 1e-9);

        JsonObject straitScale = archAndStrait.getAsJsonObject("argument2");
        IslandSizeScale decodedStrait = IslandSizeScale.CODEC.codec().parse(stubRegistryOps, straitScale).getOrThrow();
        assertEquals(0.0, decodedStrait.continentFadeMin(), 1e-9);

        for (String scaledFile : Set.of("scaled_factor.json", "scaled_jaggedness.json")) {
            JsonObject wrapper = JsonParser.parseString(
                    Files.readString(dfDir.resolve(scaledFile), StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("minecraft:flat_cache", wrapper.get("type").getAsString());
            JsonObject inner = wrapper.getAsJsonObject("argument").getAsJsonObject("argument");
            assertEquals("sereneworldgen:island_size_scale", inner.get("type").getAsString());
            IslandSizeScale decoded = IslandSizeScale.CODEC.codec().parse(stubRegistryOps, inner).getOrThrow();
            assertEquals(-1.0, decoded.sizeOverride(), 1e-9);
        }
    }

    @Test
    @DisplayName("Generated noise_settings/endless_ocean.json decodes cleanly through NoiseGeneratorSettings.DIRECT_CODEC")
    void endlessOceanNoiseSettingsDecodes() throws IOException, URISyntaxException {
        Path settingsPath = resourcesRoot().resolve("data/sereneworldgen/worldgen/noise_settings/endless_ocean.json");
        JsonElement json = JsonParser.parseString(Files.readString(settingsPath, StandardCharsets.UTF_8));

        DataResult<NoiseGeneratorSettings> result = NoiseGeneratorSettings.DIRECT_CODEC.parse(stubRegistryOps, json);
        assertTrue(result.isSuccess(),
                () -> "Failed to decode endless_ocean.json: " + result.error().map(DataResult.Error::message).orElse("unknown"));

        NoiseGeneratorSettings settings = result.getOrThrow();
        assertEquals(63, settings.seaLevel());
        assertTrue(settings.aquifersEnabled());
        assertTrue(settings.oreVeinsEnabled());
    }

    @Test
    @DisplayName("Every shipped worldgen/noise/*.json decodes cleanly through NoiseParameters.DIRECT_CODEC")
    void shippedNoiseParametersDecode() throws IOException, URISyntaxException {
        Path noiseDir = resourcesRoot().resolve("data/sereneworldgen/worldgen/noise");
        assertTrue(Files.isDirectory(noiseDir), "worldgen/noise directory must exist");
        int decoded = 0;
        try (Stream<Path> files = Files.list(noiseDir)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                JsonElement json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
                DataResult<NormalNoise.NoiseParameters> result = NormalNoise.NoiseParameters.DIRECT_CODEC.parse(JsonOps.INSTANCE, json);
                assertTrue(result.isSuccess(),
                        () -> "Failed to decode noise " + file.getFileName() + ": " + result.error().map(DataResult.Error::message).orElse("unknown"));
                decoded++;
            }
        }
        assertEquals(2, decoded, "Expected 2 custom noise parameter files (strait_carver, archipelago_lift)");
    }
}
