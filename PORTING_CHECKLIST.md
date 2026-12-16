# OceanWorldGen - Version Porting & Verification Checklist

## 1. Automated Gate (Run First on Every Version Bump)

1. Update `minecraft_version`, `minecraft_version_range`, `neo_version`, `neo_version_range`, and `mod_version` in `gradle.properties`.
2. Update `pack_format` in `src/main/resources/pack.mcmeta` if Mojang bumped the data/resource pack format.
3. Run `.\verify.ps1 -WithData` to regenerate `endless_ocean.json` with vanilla noise/surface rules and run the full test + self-test + build pipeline. (For everyday local edits without version changes, run `.\verify.ps1 -Offline`.)
4. Inspect `:compileJava` for new `[deprecation]` warnings, especially on `PrimaryLevelData` and `NoiseGeneratorSettings`.

---

## 2. Manual Client Visual & UX Check (~5 Minutes via `.\gradlew.bat runClient`)

Run this once `.\verify.ps1` is green:

- [ ] **Preset & Customize Button:** Open **Create New World -> World -> Serene Sailing - Endless Ocean**. Confirm the **Customize** button lights up.
- [ ] **Slider Controls:** Test mouse drag, **Left/Right** arrow keys (exact 1% steps), **Reset to Default (90%)**, **Cancel**, and **Done**.
- [ ] **Config Screen Sync:** Open **Mods -> OceanWorldGen -> Config**, change `islandFrequency`, return to **Customize**, and verify both display the updated value.
- [ ] **Experimental Warning Bypass:** Create a fresh Endless Ocean world and verify the experimental-settings warning dialog is skipped (without bypassing when external `file/` datapacks or experimental flags are enabled).
- [ ] **Command & Chat Links:** Run `/sereneislands 6000` in-game and click a `[x, y, z]` link to confirm `/tp` execution works.
- [ ] **Terrain & Structures (30% & 90% on same seed):** Teleport to 2-3 islands from `/sereneislands`. Confirm sandy/grassy coastlines (no flat stone-shelf glitches), normal trees/caves, and no land villages/structures floating in open ocean.
- [ ] **Cross-Save Lock:** Create a `30%` world, then create a `90%` world, then reload the `30%` world and teleport to ungenerated chunks (`+5000` blocks) to confirm `level.dat` locked its frequency with zero chunk borders.

---

## 3. Failure-to-File Diagnostic Map

| Failure Symptom | File(s) to Inspect |
| :--- | :--- |
| `runData` fails with `IllegalAccessError` or missing `overworld` method | `src/main/resources/META-INF/accesstransformer.cfg`, `DataGenerators.java` |
| Mixin audit fails during `runSelfTest` | `PrimaryLevelDataMixin.java`, `StructureMixin.java` |
| Mixin audit fails during `runClient` | `WorldOpenFlowsMixin.java` |
| `WorldgenCodecTest` fails on a density function or `endless_ocean.json` | `data/sereneworldgen/worldgen/density_function/*.json`, `noise_settings/endless_ocean.json` |
| `ResourceAndSchemaTest` fails on casing or placeholders | `assets/` / `data/` filenames, `pack.mcmeta`, `neoforge.mods.toml`, `en_us.json` |
| `runSelfTest` crashes with `ClassNotFoundException` (client leak) | `SereneWorldgenClient.java`, `EndlessOceanCustomizeScreen.java`, `sereneworldgen.mixins.json` |
| Spawn submerged or biome parity fails in `runSelfTest` | `router_continents.json`, `island_offset.json`, `IslandFrequencyOffset.java`, `SpawnIslandHandler.java` |
| Customize button greyed out or slider broken | `SereneWorldgenClient.java` (`RegisterPresetEditorsEvent`), `EndlessOceanCustomizeScreen.java` |
| Villages/structures spawn floating on ocean | `StructureMixin.java`, `StructureDryLandGuard.java` |
