package com.sereneworldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Pure static validation of shipped JSONs, lang files, resource casing, and mixin config. */
public class ResourceAndSchemaTest {

    private static Path resourcesRoot() throws URISyntaxException {
        String prop = System.getProperty("sereneworldgen.resourcesDir");
        if (prop != null && !prop.isBlank()) {
            return Path.of(prop);
        }
        URL url = ResourceAndSchemaTest.class.getResource("/sereneworldgen.mixins.json");
        assertNotNull(url, "sereneworldgen.mixins.json must be on the test classpath");
        return Path.of(url.toURI()).getParent();
    }

    @Test
    @DisplayName("Every shipped .json and .mcmeta file parses cleanly as valid JSON")
    void allJsonFilesParseCleanly() throws IOException, URISyntaxException {
        Path root = resourcesRoot();
        List<String> failures = new ArrayList<>();
        int count = 0;

        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> files = walk.filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return name.endsWith(".json") || name.endsWith(".mcmeta");
                    })
                    .toList();
            for (Path file : files) {
                count++;
                try {
                    String content = Files.readString(file, StandardCharsets.UTF_8);
                    JsonElement parsed = JsonParser.parseString(content);
                    assertNotNull(parsed);
                    assertTrue(parsed.isJsonObject() || parsed.isJsonArray(),
                            "Expected JSON object or array in " + root.relativize(file));
                } catch (Exception e) {
                    failures.add(root.relativize(file) + ": " + e.getMessage());
                }
            }
        }
        assertTrue(count >= 18, "Expected at least 18 JSON/mcmeta files, found " + count);
        assertTrue(failures.isEmpty(), "Invalid JSON files: " + failures);
    }

    @Test
    @DisplayName("All assets/ and data/ resource paths are strictly lowercase (Linux case-sensitivity safety)")
    void resourcePathsAreLowercase() throws IOException, URISyntaxException {
        Path root = resourcesRoot();
        List<String> badPaths = new ArrayList<>();

        for (String top : List.of("assets", "data")) {
            Path dir = root.resolve(top);
            if (!Files.exists(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir)) {
                for (Path p : walk.toList()) {
                    String rel = root.relativize(p).toString().replace('\\', '/');
                    if (!rel.equals(rel.toLowerCase(Locale.ROOT))) {
                        badPaths.add(rel);
                    }
                }
            }
        }
        assertTrue(badPaths.isEmpty(), "Non-lowercase resource paths will fail on Linux: " + badPaths);
    }

    @Test
    @DisplayName("pack.mcmeta and neoforge.mods.toml have no unexpanded Gradle ${...} placeholders")
    void processedMetadataHasNoPlaceholders() throws IOException, URISyntaxException {
        Path root = resourcesRoot();
        for (String rel : List.of("pack.mcmeta", "META-INF/neoforge.mods.toml")) {
            Path file = root.resolve(rel);
            assertTrue(Files.exists(file), "Missing " + rel);
            String content = Files.readString(file, StandardCharsets.UTF_8);
            assertFalse(content.contains("${"), "Unexpanded placeholder found in " + rel);
        }
    }

    @Test
    @DisplayName("en_us.json contains required keys with no UTF-8 mojibake")
    void langFileKeysAndEncoding() throws IOException, URISyntaxException {
        Path langFile = resourcesRoot().resolve("assets/sereneworldgen/lang/en_us.json");
        String raw = Files.readString(langFile, StandardCharsets.UTF_8);
        assertFalse(raw.contains("\u00e2\u20ac"), "Detected mojibake in en_us.json");
        assertFalse(raw.contains("\uFFFD"), "Detected replacement character in en_us.json");

        JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
        for (String key : List.of(
                "generator.sereneworldgen.endless_ocean",
                "screen.sereneworldgen.customize.title",
                "screen.sereneworldgen.customize.subtitle",
                "screen.sereneworldgen.customize.slider",
                "screen.sereneworldgen.customize.reset",
                "sereneworldgen.configuration.islandFrequency")) {
            assertTrue(obj.has(key) && !obj.get(key).getAsString().isBlank(), "Missing lang key: " + key);
        }
    }

    @Test
    @DisplayName("sereneworldgen.mixins.json references existing classes and isolates client-only mixins")
    void mixinConfigIntegrity() throws IOException, URISyntaxException {
        Path mixinFile = resourcesRoot().resolve("sereneworldgen.mixins.json");
        JsonObject obj = JsonParser.parseString(Files.readString(mixinFile, StandardCharsets.UTF_8)).getAsJsonObject();

        String pkg = obj.get("package").getAsString();
        ClassLoader loader = ResourceAndSchemaTest.class.getClassLoader();

        List<String> commonMixins = readStringArray(obj.getAsJsonArray("mixins"));
        List<String> clientMixins = readStringArray(obj.getAsJsonArray("client"));

        assertFalse(commonMixins.isEmpty(), "Expected common mixins");
        assertTrue(clientMixins.contains("WorldOpenFlowsMixin"), "WorldOpenFlowsMixin must be registered under client");
        assertFalse(commonMixins.contains("WorldOpenFlowsMixin"), "Client mixin must not be in common mixins");

        for (String name : commonMixins) {
            String res = (pkg + "." + name).replace('.', '/') + ".class";
            assertNotNull(loader.getResource(res), "Missing compiled common mixin class: " + res);
        }
        for (String name : clientMixins) {
            String res = (pkg + "." + name).replace('.', '/') + ".class";
            assertNotNull(loader.getResource(res), "Missing compiled client mixin class: " + res);
        }
    }

    @Test
    @DisplayName("world_preset/endless_ocean.json has valid dimensions and multi-noise biome parameter bounds")
    void worldPresetSchema() throws IOException, URISyntaxException {
        Path presetPath = resourcesRoot().resolve("data/sereneworldgen/worldgen/world_preset/endless_ocean.json");
        JsonObject root = JsonParser.parseString(Files.readString(presetPath, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject dims = root.getAsJsonObject("dimensions");
        assertNotNull(dims);

        for (String dim : List.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end")) {
            assertTrue(dims.has(dim), "Missing dimension: " + dim);
        }

        JsonObject overworldGen = dims.getAsJsonObject("minecraft:overworld").getAsJsonObject("generator");
        assertEquals("sereneworldgen:endless_ocean", overworldGen.get("settings").getAsString());

        JsonArray biomes = overworldGen.getAsJsonObject("biome_source").getAsJsonArray("biomes");
        assertTrue(biomes.size() >= 30, "Expected full biome list in endless_ocean preset");

        List<String> rangeParams = List.of("temperature", "humidity", "continentalness", "erosion", "depth", "weirdness");
        for (int i = 0; i < biomes.size(); i++) {
            JsonObject entry = biomes.get(i).getAsJsonObject();
            String biomeId = entry.get("biome").getAsString();
            JsonObject params = entry.getAsJsonObject("parameters");
            assertNotNull(params, "Missing parameters for " + biomeId);
            assertTrue(params.has("offset"), "Missing offset for " + biomeId);

            for (String paramName : rangeParams) {
                JsonElement p = params.get(paramName);
                assertNotNull(p, "Missing " + paramName + " for " + biomeId);
                if (p.isJsonArray()) {
                    JsonArray arr = p.getAsJsonArray();
                    assertEquals(2, arr.size(), paramName + " range must have 2 values for " + biomeId);
                    double min = arr.get(0).getAsDouble();
                    double max = arr.get(1).getAsDouble();
                    assertTrue(min <= max, "Inverted " + paramName + " range [" + min + "," + max + "] for " + biomeId);
                } else {
                    assertTrue(p.isJsonPrimitive() && p.getAsJsonPrimitive().isNumber(),
                            paramName + " must be number or [min,max] for " + biomeId);
                }
            }
        }
    }

    @Test
    @DisplayName("noise_settings/endless_ocean.json wires custom router continents, depth, and sloped_cheese")
    void noiseSettingsWiring() throws IOException, URISyntaxException {
        Path settingsPath = resourcesRoot().resolve("data/sereneworldgen/worldgen/noise_settings/endless_ocean.json");
        String raw = Files.readString(settingsPath, StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(raw).getAsJsonObject();

        assertEquals(63, root.get("sea_level").getAsInt());
        JsonObject router = root.getAsJsonObject("noise_router");
        assertEquals("sereneworldgen:router_continents", router.get("continents").getAsString());
        assertEquals("sereneworldgen:depth", router.get("depth").getAsString());
        assertTrue(raw.contains("\"sereneworldgen:sloped_cheese\""), "final_density must reference sereneworldgen:sloped_cheese");
        String prelimJson = router.get("preliminary_surface_level").toString();
        assertTrue(prelimJson.contains("\"sereneworldgen:terrain_offset\""),
                "preliminary_surface_level must reference sereneworldgen:terrain_offset (prevents dry ocean craters)");
        assertFalse(prelimJson.contains("\"minecraft:overworld/offset\""),
                "preliminary_surface_level must not reference vanilla minecraft:overworld/offset");
    }

    private static List<String> readStringArray(JsonArray arr) {
        List<String> out = new ArrayList<>();
        if (arr != null) {
            for (JsonElement el : arr) {
                out.add(el.getAsString());
            }
        }
        return out;
    }
}
