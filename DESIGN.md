# Geoforge — design notes

Planet-scale Overworld generator for Minecraft 1.21.1 / Fabric (loader 0.19.3, Fabric API 0.116.17+1.21.1, Java 21).
New worlds only. Pipeline: plates → terrain → hydrology → climate → biomes → ores/structures.

## Modules
- `core/` — pure Java (no Minecraft): macro simulation, hydrology, column sampler, biome classifier, ore provinces,
  map rendering, CLI tools, JUnit tests. Packed into the mod jar.
- `mod/` — Fabric mod (Loom, Mojang mappings, split client source set). Distant Horizons 3.3.2 is compiled against
  as a local jar (`mod/libs/`, not committed; `-PwithDH` adds it to the dev runtime).

## Scale & vertical layout
- 1 block = 8 m. Map 5,000,000 × 2,500,000 blocks, equator at mid-Z, peaks ≈ 1,100 blocks above sea.
- Dimension type `geoforge:planet`: `min_y -944`, `height 2512`, sea level 63 (vanilla value).
- Spawn offset: map point picked in the UI becomes game (0,0) (`WorldModel.toMapX/Z`). Persisted in the generator codec.

## Macro model (core)
- **L0** (1024-block cells, 4883×2442): domain-warped weighted Voronoi plates, boundary types from relative motion,
  crust noise (decoupled from plates), hotspot chains, cratons, old ranges, polar layouts; 8 erosion iterations
  (Barnes priority-flood drainage + implicit stream power + diffusion + re-uplift); sea level by percentile;
  inland basins sediment-filled. Climate: latitude temperature, continentality, lapse 0.052 K/block, moisture
  advection along wind bands with orographic lift/recycling, ITCZ, aridity → humidity. ≈6.5 s, ≈170 MB.
- **L1 hydrology** (512-block cells): bicubic(L0)+fbm, priority flood, lakes (depth ≥ 6/lakeDensity, not on ice),
  two-pass discharge, endorheic → salt lake / salt flat, rivers where Q ≥ 40/riverDensity (width = max(3, 0.455√Q)),
  sparse maps. Model total ≈ 11–12 s in game, built once per settings (ModelCache) on a daemon thread.
- **L2 ColumnSampler** (per thread): bicubic L1 + detail/ridged noise, lake carving with shore containment, meandering
  river channels/valleys, levees, ocean, beaches. 0.035–0.07 ms per 16×16 grid.

## Local datum D(x,z)
Min filter over ~20 km then 3×3 mean of L0 terrain, quantised to 4 blocks. A thread-local datum is set per stage
(carvers per start chunk; features, structure starts per chunk). Mixins on `VerticalAnchor` map a virtual vanilla
column: `absolute y → y + D − 63`, `above_bottom k → D − 127 + k`, `below_top k → D + 256 − k`. Climate uses true
altitude; structures/ores/caves use the datum. Biome temperature for snow/rain uses `pos.below(D − 63)`.

## Chunk generation
`GeoChunkGenerator extends NoiseBasedChunkGenerator` (access widener; `CarvingContext` needs an NBCG). Standard stage
order kept. Fill writes single-value stone/deepslate sections where possible; deepslate below D−63; bedrock gradient.
Own surface builder (biome specs + table overrides; slope → stone, snow/ice by temperature, salt flats, badlands bands).
Carvers from the registry with a disabled aquifer (lava below D−117). Static water, no fluid ticks.
**Geothermal** post-pass: magma from ~350 blocks below datum to ~40 % by ~700, lava-filled cave air from ~500; scaled by
strength × (0.5 + geothermal province). Sampled positions per layer (2.4 ms/chunk).

## Ores
`OrePlacementMixin` wraps `PlacedFeature.placeWithBiomeCheck` in `ChunkGenerator.applyBiomeDecoration` for features
whose config is `OreConfiguration` (any mod). The feature runs ⌊m⌋ times plus a fractional chance, on the same
feature-seeded random (deterministic). m = max(0.15, province(0.3–4, by arc/craton/rift/geothermal/humidity per ore
category, ×160 km noise) × district(5–10× in rare ~1–2 km districts) × ore slider) × `config/geoforge/ores.json`.
Verified in the self-test: measured on/off ratios match m within ~10 %. Deep bonus (≤1.5×) is implemented in core but
not applied (the wrapper doesn't know the placement y) — limitation.

## Biomes
`GeoBiomeSource` + `BiomeClassifier` (terrain classes deep_ocean … salt_flat) + warped jittered-grid Voronoi patches
of size `biomeSize` (3k–64k). Lowland-type classes use the patch-site climate (solid patches), mountains use column
climate (altitude zonation); patch borders produce transition biomes. Data table `data/<ns>/geoforge/biomes/*.json`
(id, temperature °C, humidity, terrain mask, role CORE/VARIANT/TRANSITION/RARE/CAVE, weight (0 = disabled), surface).
Unlisted biomes are auto-drafted from temperature/downfall/tags. `/geoforge dumpbiomes` writes
`config/geoforge/biome_dump.json` for hand-correction. TerraBlender/Biolith climate ranges are not read; TerraBlender
surface rules are not applied (own surface builder + per-biome override instead).

## Structures
- Spacing slider: mixins on `RandomSpreadStructurePlacement.getPotentialStructureChunk` and concentric rings.
  Unknown placement types are untouched.
- **Groups** (`data/<ns>/geoforge/structure_groups/*.json`): members are structure sets (random_spread only) sharing one
  grid (spacing/separation/salt/spread_type; defaults from the first member); per site one member is picked by
  hash(seed, site, salt) among members whose structures accept the surface biome there; `selection: per_region`
  picks per `region_size` region with per-site fallback. If ≥2 sets contain village structures and no group named
  `villages` exists, an automatic group is made (vanilla village grid 34/8/10387312).
  Implementation: mixins on `getPotentialStructureChunk` + `isPlacementChunk` (no custom placement type needed), so
  frequency/exclusion zones still apply. `/locate` may report a site where another member of the group generated.
- Monuments only where the sea floor is within 70 blocks of sea level. Strongholds: rings around game (0,0) = spawn;
  the creation screen warns when the first ring has little land.

## Distant Horizons
`DhCompat` binds `DhApiLevelLoadEvent`; for a server-side overworld using Geoforge it registers `GeoDhGenerator`
(`API_DATA_SOURCES`, detail 0–12). Each 64×64 data source is filled from the ColumnSampler, classifier and surface
rules (stone/filler/top, water/ice, biome-dependent leaf canopy), Y relative to the level minimum. No chunk pipeline.
Multiplayer: DH generates server-side and streams LODs to DH clients, so no Geoforge client handshake/model is needed
(DH does not run generator overrides for client-only levels). Structure silhouettes in LODs: not implemented.

## Creation UI
Mixin on `WorldCreationUiState.getPresetEditor` enables "Customize" for `geoforge:planet`. Screen: seed (click =
reroll) and 14 sliders, live map (P-1 coarse while dragging, L0 when idle), 8 layers, Refine = full model with river
and lake overlay + spawn-zone view (real L2 columns, 16 blocks/px, 4096 blocks), click = spawn, Auto spawn, hover
map/game coords, validator (ocean spawn, small island, stronghold ring, cold spawn). Done replaces the overworld
generator. Geoforge worlds are marked stable (no "experimental settings" warning).

## Determinism & versioning
StrictMath / own hashes (SplitMix64), no shared mutable state in core, per-thread samplers. `GeoSettings.WORLDGEN_VERSION`
(=1) and the settings hash are written to `<world>/geoforge/world.json`; a mismatch logs an error. Golden hashes in
`DeterminismTest` (model `e38cd9231bb34337`, columns `6bbe35477567775c`): any change to them requires bumping
WORLDGEN_VERSION.

## [VERIFY] results (1.21.1)
- `NoiseBasedChunkGenerator` is final → made extendable via access widener (needed for `CarvingContext`).
- `fillFromNoise(Blender, RandomState, StructureManager, ChunkAccess)` — no Executor parameter.
- `CarvingContext.topMaterial` evaluates surface rules via NoiseChunk → overridden in a subclass (null NoiseChunk).
- `PresetEditor.EDITORS` is immutable → mixin on `WorldCreationUiState.getPresetEditor`.
- `MinecraftServer.setInitialSpawn` is private static → mixin (spawn at 0,0 nudged to dry land within 256 blocks).
- `Biome.ClimateSettings` is a package-private record → access widener.
- No custom `StructurePlacementType` needed for groups (see Structures).
- DH 3.3.2 = API 7.2: `generateLod(chunkMinX, chunkMinZ, lodX, lodZ, dataDetail = sectionDetail − 6, …)`; data points
  Y relative to the level minimum, gap-free columns; `DhApiTerrainDataPoint.create(detail, blockLight, skyLight, bottom, top, block, biome)`.
- Vertical limits: −944/2512 is within the dimension-type limits; heightmaps (12 bits) and lighting work in game.

## Performance (Ryzen dev machine, 625 chunks to FULL)
fill 0.35 ms, surface 0.12 ms, carvers 0.46 ms, features 5.6 ms (geothermal 2.4 ms) per chunk; 21.6 ms/chunk wall
(multi-threaded). FX-9370 target (~100 ms/chunk) should be met with margin.

## Tools & dev flags
- CLI: `GeoCli seed cell outDir downscale`, `BlockView seed gx gz size step out.png [spawnX spawnZ]`, `FindFeatures seed`.
- Commands: `/geoforge perf | perfreset | info | dumpbiomes`.
- Gradle: `:mod:runServer -Pselftest=r[,x,z] [-Pores=off] [-Pstructures=r]`, `:mod:runClient [-PwithDH]`.

## Out of scope / known limitations
Nether/End, river currents, upgrading existing worlds, plate-drift history, Still Life, hardcoded-y mods.
Not done: structure markers in the preview, structure silhouettes in DH LODs, ore deep bonus, per-structure
absolute/datum opt-out list, separate spacing sliders per structure category.
