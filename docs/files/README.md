# Per-file docs

Each doc says what a major file does and what each big section does, so the source need not be re-read. They are
prose; `CODEMAP.md` (repo root) is the auto outline with line numbers. **Update the matching doc whenever you
change the code** (rule 1 in `CLAUDE.md`). Halcyon (the renderer) keeps its own docs in its repo.

| Doc | Covers |
|---|---|
| GeoSettings.md | `core/GeoSettings` — settings, hashes, `WORLDGEN_VERSION` |
| L0Sim-and-Hydrology.md | `core/sim/L0Sim`, `Hydrology` — macro planet model |
| ColumnSampler.md | `core/model/ColumnSampler` — runtime terrain per column |
| Countries.md | `core/model/Countries` — dales, glens, alpine meadows, red desert, lochs, estuaries |
| GeoChunkGenerator.md | `mod/world/GeoChunkGenerator` — chunk generation |
| SurfaceBuilder-and-FastFeatures.md | surface materials, fast decoration |
| Structures.md | rarity, groups, variants, roads, jigsaw mixins |
| LodAndHalcyonBridge.md | far-terrain LOD, Halcyon providers, API copy |
| Seasons.md | calendar, seasonal temperature, wine, plant colours |
| Weather.md | the state of the air at any place and time, map, command, Halcyon |
| Sea.md | the waves of the sea: a function of seed, wind and depth; what rides them (boats, swimmers, mobs, items), on server and client |
| Screens.md | Customize screen, world map, structures UI |
| Geoforge-entry-and-infra.md | entrypoint, ModelCache, TravelGovernor, SelfTest, biomes |

Not yet documented (add when touched): `Caverns`/`KarstRivers`/`LavaTubes`/`DeepOres`/`Geothermal`,
`MapRender`/CLI tools, `GeoNetwork`/`GeoCommands`, `ErosionField`/`MacroL0`.
