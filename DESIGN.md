# Geoforge — design notes

Planet-scale Overworld generator for Minecraft 1.21.1 / Fabric (loader 0.19.3, Fabric API 0.116.17+1.21.1, Java 21).
New worlds only. Pipeline: plates → terrain → hydrology → climate → biomes → ores/structures.

## Modules
- `core/` — pure Java (no Minecraft): macro simulation, hydrology, column sampler, biome classifier, ore provinces,
  map rendering, CLI tools, JUnit tests. Packed into the mod jar.
- `mod/` — Fabric mod (Loom, Mojang mappings, split client source set). Distant Horizons 3.3.2 is compiled against
  as a local jar (`mod/libs/`, not committed; `-PwithDH` adds it to the dev runtime).

## Horizontal compression (worldgen v4)
`horizontal_scale` (map units per game block, default 2.0, Customize slider "Compress" 1–5): the planet model is
unchanged, game x/z map to map x/z scaled by it, heights are not, so terrain is denser and steeper. River channel
widths, wall slopes, player-scale noise and river distances are converted so they stay in game blocks.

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

## Terrain detail (L2, worldgen v3)
Geology fields (`core/model/Geology`: arc, craton age, rift, climate, hill regions, karst lithology, hardness, cliff and
mesa tendencies) on a 5x5 lattice per sampled block. Shape = eroded hills (slope-damped noise) + massifs + three-scale
dry-valley network (U in old/glaciated, V in young, flat-floored canyons in karst) + ridged mountains (soft crests).
Then a slope-aligned **erosion filter** (phasor stripe noise along the downhill direction, 300/120/46/18-block
octaves, gradient from the lattice) carves gullies and spurs. Karst tables and arid mesas are terraced; sea cliffs
are placed by distance to the macro shoreline. Rivers: nodes jittered off the L1 grid, Catmull-Rom splines through
up/downstream nodes with node-continuous meanders; terrain is never left below the nearest river's water outside its
channel (fixes perched rivers); valley clipping fades before its reach. Mountain streams: lower discharge
threshold on high, steep ground. Minor plates (~1.5x majors, additive-weighted cells inheriting parent type and
motion) add more, moderate ranges. Dev tools: `TerrainAtlas`, `DetailProbe`, `LineProbe`.

## Local datum D(x,z)
Min filter over ~20 km then 3×3 mean of L0 terrain, quantised to 4 blocks. A thread-local datum is set per stage
(carvers per start chunk; features, structure starts per chunk). Mixins on `VerticalAnchor` map a virtual vanilla
column: `absolute y → y + D − 63`, `above_bottom k → D − 127 + k`, `below_top k → D + 256 − k`. Climate uses true
altitude; structures/ores/caves use the datum. Biome temperature for snow/rain uses `pos.below(D − 63)`.

## Chunk generation
`GeoChunkGenerator extends NoiseBasedChunkGenerator` (access widener; `CarvingContext` needs an NBCG). Standard stage
order kept. Fill writes single-value stone/deepslate sections where possible; deepslate below D−63; bedrock gradient.
Own surface builder (biome specs + table overrides; slope → stone, snow/ice by temperature, salt flats, badlands bands).
Carvers from the registry with a disabled aquifer (lava below the lava line). Static water, no fluid ticks.
**Geothermal** post-pass (v13: absolute levels): hot rock from y −400, rare at first and growing (quadratically) to
~45 % at the lava line y −495; hot crust (rifts, arcs, hotspots) lifts the whole zone by up to 60 blocks. Magma where
it borders air/lava, one in four buried (the rest smooth basalt: every magma block is a light source); lava pools on
cave floors below the lava line, carver lava from the lava line. **Caves**: vanilla/modded carvers are kept
7–14 blocks below the surface except ~2.5 % of carver starts (cave mouths, open ravines); a deep cavern pass adds
chambers from ~60 blocks down, halls a few hundred down and enormous caverns around mid-crust (35–40 % air at
500–600 below datum). YUNG's Better Caves carvers are skipped in Geoforge worlds (they need vanilla's noise aquifer
and absolute y); any carver that throws is disabled with one log line.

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

## Snow
`SnowModel`: score from temperature at true altitude and dryness, then shade (pole-facing slopes keep snow), wind
(convex crests scoured, hollows filled), steepness (faces steeper than ~60° stay bare) and patchiness. Drives the
surface (snowfields, glacier firn on gentle very cold ground, bare rock/scree where peak biomes would default to snow),
vanilla snow layers (Biome.shouldSnow mixin: per-chunk scores during worldgen, heightmap at runtime) and the LODs.

## Cave biomes
3D regions (~300 x 140 blocks, warped Voronoi). Since v23 most are plain stone caves (three quarters near the surface, a third deep
down), deep dark grows from nothing at 40 blocks to a third at 300, and the rest draw lush, dripstone or a mod's cave biome by a soft
climate weighting (lush weighs 0.25). Before, no region deep down was plain and lush caves filled 37-51 % of them. The deep cave pass also adds two networks of winding tunnels (intersections of two noise zero-surfaces).

## Mod compatibility notes
- replace_blobs features scan the whole column for their target; bounded to 64 blocks in Geoforge worlds (Nature's
  Spirit strata features went from ~100 ms/chunk to a few).
- River mouths: the last segment is carried past the shoreline; floodplain/levee rules apply on land only.

## Biome zonation
Within a patch: smooth hill/ridge tops of wooded biomes become open summit biomes (meadows above forested slopes),
open grassland gets forest stands (~300–800 blocks), forests get clearings; river corridors get swamps on low flat
ground along ~a quarter of their length and a modest humidity bonus on about half. Rare biomes never win just by being
the closest climate (fixes ice-spike dominance). Curated tables for Nature's Spirit and BloomingNature
(`data/geoforge/geoforge/biomes/*.json`); Meadow / Alpine Whispers / Missing Wilds / Geophilic work through biome
features and need no entries. Not applied: TerraBlender surface rules (dune biomes have table surfaces).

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
- Ocean structures spawn at any depth (no depth rule). Strongholds: rings around game (0,0) = spawn;
  the creation screen warns when the first ring has little land.

## Distant Horizons
`DhCompat` binds `DhApiLevelLoadEvent`; for a server-side overworld using Geoforge it registers `GeoDhGenerator`
(`API_DATA_SOURCES`, detail 0–12). Each 64×64 data source is filled from the ColumnSampler, classifier and surface
rules (stone/filler/top, water/ice, biome-dependent leaf canopy), Y relative to the level minimum. No chunk pipeline.
Multiplayer: DH generates server-side and streams LODs to DH clients, so no Geoforge client handshake/model is needed
(DH does not run generator overrides for client-only levels). Structure silhouettes in LODs: not implemented.

## In-game map
Key 0 (rebindable, "Geoforge" category) or `/geoforgemap`: drag/zoom map with the same views as the creation screen;
macro data when zoomed out, real terrain columns below 256 blocks/px; click to inspect, Teleport (op level 2) via a
C2S payload. The server sends the world settings on join (S2C) so remote clients build the same model.

## Creation UI
Mixin on `WorldCreationUiState.getPresetEditor` enables "Customize" for `geoforge:planet`. Screen: seed (click =
reroll) and 14 sliders, live map (P-1 coarse while dragging, L0 when idle), 8 layers, Refine = full model with river
and lake overlay + spawn-zone view (real L2 columns, 16 blocks/px, 4096 blocks), click = spawn, Auto spawn, hover
map/game coords, validator (ocean spawn, small island, stronghold ring, cold spawn). Views cycle on one button
(incl. a grayscale heightmap: black = sea level, white = height limit, purple = clipped). Done replaces the overworld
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
- Gradle: `:mod:runServer -Pselftest=r[,x,z] [-Pores=off] [-Pstructures=r]`, `:mod:runClient [-PwithDH] [-PwithMods]`
  (`-PwithMods` loads jars from `mod/libs/compat/`, not committed).

## Out of scope / known limitations
Nether/End, river currents, upgrading existing worlds, plate-drift history, Still Life, hardcoded-y mods.
Not done: structure markers in the preview, structure silhouettes in DH LODs, ore deep bonus, per-structure
absolute/datum opt-out list, separate spacing sliders per structure category.

## Worldgen v5/v6 additions
- **World scale** (`world_scale`, default 1:2, slider "World"): map units per block = compression x world scale.
  Macro features (continents, climate, ranges, biome regions) shrink; local detail noise uses detail coordinates
  (map / world scale) so hills/valleys keep their size in blocks; the L1 hydrology cell is 512 x world scale map
  units (constant in blocks). Mountain belts in L0 widen by sqrt(world scale) so ranges don't become walls.
- **Coasts**: near the shoreline the macro surface is sampled through a fractal domain warp of the global L0 field
  (gulfs/headlands up to ~3 km on fjord/ria coasts, coves and inlets on rugged coasts, smooth elsewhere) plus islets.
- **Rivers**: per-column squiggle warp (up to ~24 blocks for small streams); river geometry in blocks.
- **Dunes**: only where the biome patch's lowland biome has a sand surface (`WorldModel.sandMask`, set by the mod;
  badlands/stratified/beaches excluded). Crescent (barchan) fields on a jittered grid (crest, slip face, downwind
  horns; dense fields merge into barchanoid ridges) + soft megadunes; one wind direction per 60k region + warp.
- **Volcanoes**: 9000-block grid; stratovolcanoes in arcs, shields on hotspots, cinder cones in rifts; kept clear of
  rivers; crater lakes (dormant, humid) or lava (active, `ColumnSampler.LAVA`); radial gullies; volcanic rock on
  the upper slopes.
- **Lava safety**: datum <= macro surface - 10; geothermal lava/magma and carver lava never within 30-40 blocks of
  the column's surface.
- **LOD trees**: read from each biome's tree features (count/rarity/noise placement, random selectors, trunk
  height, foliage radius/height, leaf/log blocks, crown shape from the foliage placer); bushes ignored; guesses
  only when a biome's trees use custom feature types. Instant at startup (~10 ms for ~120 biomes).

## Worldgen v7: mountains and terracing

- **Terracing fix.** Arid "mesa" stepping used to cover ~14% of land with 9-17-block contour terraces, and karst plateaus were stepped too. Mesas are now a distinct province (~4% of land): flat pediment plains with one or two cap-rock tiers (cliff plus talus apron). Karst keeps its plateau form without steps.
- **Collision ranges (L0).**
  - Super-Gaussian cross-section (exp(-|d/w|^3)): a high core with steep fronts instead of a 25 km taper.
  - Width varies along strike (0.6-1.4x); the older plate's side is steeper.
  - Broad orogens get a longitudinal furrow (Valais-type trough).
  - Soft ceiling (tanh above 650) replaces the hard 1480 clamp that flattened summits.
  - Mid-ocean-ridge swell no longer lifts continental crust (it produced broad 300-block plateaus); continental hotspots are reduced swells.
- **Drainage (L1).**
  - Winding crease valleys are cut into mountain belts of the L1 surface, and mountain streams have a 90% lower discharge threshold.
  - River long profiles are graded from the outlets upstream (slope ~0.9/sqrt(area)), bounded by regional relief (min over ±20 cells), so trunk rivers cut deep valleys into ranges.
  - The snow-line test uses the graded level.
- **Alpine valley system (L2, shapeDetail).**
  - Phasor stripes aligned with the smooth L0 slope (differenced over ±260 blocks, since the stripes' lever arm is long), at 950 blocks plus 400-block side valleys.
  - U-shaped with flat floors where glaciated, V-shaped where warm/dry.
  - Where the direction field turns quickly (crests, troughs), the pattern fades to a flat trunk floor (converging) or isotropic aretes (diverging).
  - Massif heights are modulated so a few groups dominate.
- **River valleys in mountains.** Graded rivers get U-troughs (parabolic walls, shoulders above a trimline at 0.7 of the cut) or V-valleys; gorge ledges stay on plateaus only.

## Worldgen v8: lakes, caves, structures, rock surfaces

- **Lake budget** (`Hydrology`): a closed depression only fills until evaporation balances inflow (endorheic basins
  keep a salt lake or a salt pan in their lowest part, the rest is dry basin floor where streams sink). Exorheic
  lakes larger than a climate cap (log-normal, median ~2 L1 cells dry -> ~80 wet, max 500, seeded from the basin's
  deepest cell) are **breached**: the outlet path is carved down to the level that leaves the capped area and the
  priority flood is re-run (up to 4 rounds). A lake exists only if its hollow is >= 6 blocks deep but covers every
  connected cell below its level. Seed 12345: lake cover 11.4% -> ~0.35% of land at L1, largest ~240 cells.
- **Lake shores** (`ColumnSampler`): each lake in a 4x4 cell window is evaluated separately; shoreline = contour, at
  the lake level, of the L1 bicubic surface with all non-lake nodes lifted to level+3 (cannot leak over the rim into
  lower country), plus clipped local relief and multi-scale shore noise; dry ground next to the water is held above
  the level. The river floodplain fill no longer touches lakes.
- **Small lakes** below L1 resolution (`gatherPonds`): 15-115 blocks, on a 300-block grid, likely in wet and cool
  humid (formerly glaciated) country, never on slopes/near rivers; level = lowest macro surface on the rim.
- **Salt pans**: contour-shaped, dead flat calcite crust with patches of 1-block-deep water.
- **Caves**: carved caverns use `minecraft:air` (environment_scan features only start in air - lush caves were
  bare). `DeepDecoration` re-runs cave-only biome features with the virtual vanilla column stacked every 384 blocks
  below the datum (until the magma zone); heavy whole-slab features only where their biome fills >= 20% of the slab.
- **Structures**: `JigsawStartHeightMixin` - projected starts keep their vanilla offset (the datum shift lifted
  villages etc. by datum-63 on high ground); fixed-height starts are re-anchored (64..189 -> on the ground, >= 190 ->
  same height above ground as over vanilla land, <= 63 -> datum-relative but below the surface).
  `StructureRarity`: per-category spacing multipliers (settlements 3, surface 3, underground 2, water 2.5, sky 4)
  and per-set overrides in config/geoforge/structures.json; editor screen from world creation and the map; map
  "Sites" preview (singleplayer) lists biome-checked placement sites.
- **Rock surfaces**: exposed walls are painted with folded/tilted strata from a per-chunk rock province (limestone,
  crystalline, schist, volcanic); scree aprons below walls; `TreelineMixin` thins trees over the last 4 C above the
  climatic treeline and keeps them off walls.

## Worldgen v9: one continuous eroded land surface

- **L1 drainage incision** (`Hydrology`, `HydroL1.incision`): water is routed over the raw L1 surface; every cell is
  cut down by `0.72 * erosion * relief * smoothstep(0.3, 2.6, log10(drainage area))`, relief = height above the
  regional base (local minimum over ~50 km). Interfluves keep their height, valleys branch and deepen downstream,
  plateaus/forelands are dissected, valleys reaching the coast below sea level drown (rias). The sampler's L1 nodes
  subtract the incision, so hydrology and terrain agree; lake breach cuts are recorded in the same grid.
- **Dendritic sub-L1 valleys** (`ColumnSampler.buildDrainage/drainageCarve`, after Dendry, Gaillard et al. 2019):
  three levels (720/260/96 blocks) of jittered points linked to their lowest neighbour; a point's height includes
  the coarser levels' carving, so finer streams join coarser valleys. Routed on the macro surface minus incision.
  Depth scales with relief potential (coastal flats shallow, forelands/plateaus deep), reduced in mountain belts and
  sand seas, suppressed inside lake and pond basins. The old valley noise is kept mainly for karst canyons.
- **Lake containment**: after sampling a grid, dry columns next to standing water are raised to its level (a
  neighbour ring is sampled so chunk borders agree) - no hanging water walls where detail valleys drop below a lake.
- **Ponds** are clustered into lake districts and much rarer; **biome patch borders** get small-scale warps so they
  meander instead of reading as Voronoi polygons from the air.
- **Climate**: moisture is also carried north-south (30%), stronger evapotranspiration recycling inland - no
  east-west banding, gentler continentality (the subtropical deserts and polar deserts remain).
- **Lakes in relief**: near a lake, detail valleys below its level are filled towards the L1 surface (flat basin).
- **Rivers**: channels shoal to nothing at the edge, banks start flush with the water (no 1-block step), small
  streams cut at most 6 + 3.2 sqrt(discharge) below the surface; varied bed load and gravel/sand bars on low banks.
- **Volcanoes**: radii ~1.8-2.6 x height for stratovolcanoes (block space is 4:1), shields 4-6x, cinder cones 2.6x;
  more lava lakes; dry craters get a magma/blackstone floor.
- **Vegetation**: temperate climates form an open/forest mosaic (meadows on valley floors and gentle ground, forest
  on slopes and ridges); LOD trees use clumped stand density and free jitter instead of a regular grid.
- **River incision** (on top of the graded level) and gorge walls scale with river width: creeks run in shallow
  ravines (extra cut <= 3 + 1.6 w), canyons belong to big rivers.
- **Volcano craters** fill inside the crater (2.5% of H below the rim; 12% for cinder cones); vanilla surface lava
  ponds are skipped in Geoforge worlds.
- **Ocean monuments** are lowered onto the sea floor (vanilla builds them at y=39); the offset survives the
  monument's rebuild on chunk reload. Jigsaw starts at vanilla y 10..63 under the sea keep their relation to the floor.
- **Fine-grid erosion** (`ErosionField`): 512-block tiles (+96-block margins, blended) of deterministic droplet
  hydraulic erosion on a 4-block grid over the dry terrain; cached (768 tiles); applied for sampling steps <= 4
  (chunks, near LODs, ground-height queries), skipped for biome/site queries.
- **Coasts**: sea stacks off cliff coasts; barrier islands with inlets and lagoons on low gentle shelves; lobed
  deltas with distributaries at big river mouths; fjords (hydrology keeps cold mountain rivers at sea level up to
  ~12 cells inland, the sampler drowns the U-trough).
- **Glacial / rivers**: cirque tarns near the snow line, lateral moraines on U-troughs, braided channels on glacial
  valley floors, oxbow lakes on big lowland floodplains, waterfalls where a rock wall drops into a humid valley.
- **Karst / geothermal**: dolines and poljes in limestone country, hot springs with sinter terraces, lava tubes on
  volcano flanks.
- **Vegetation**: slope aspect (shaded slopes cooler forest), gallery forests along rivers in open country, alpine
  meadows with flowers around the treeline, ground cover (podzol, moss, coarse dirt).
- **Settlements & roads**: villages only on suitable ground (gentle, not high, river/coast favoured); A* country
  roads (32-64 block grid, slope-averse, bridges) between neighbouring villages, cached per link.
- **Performance**: model disk cache (`ModelIO`, game dir `geoforge-cache`, 0.3 s instead of 11 s); feature try budget
  (`FeatureBudget` + `CountPlacementMixin`: Nature's Spirit cliff outcrops thinned, deep sculk/replace passes reduced,
  YUNG `*_replace_2` duplicates skipped in deep slabs); deep slabs without open caves skipped. Spawn 83 -> 44 ms and
  alpine 112 -> 64 ms per chunk (wall, with C2ME/Lithium).

## Fast travel and server capacity

Measured with `-Ptravel=speeds -Pradius=8` (simulated player flying in a straight line through fresh terrain, ticket
loading like a real player, 12 GB heap, C2ME/Lithium, Ryzen 7 7800X3D, C2ME's default 7 worker threads):

| speed (blocks/s) | chunks/s needed | holes in view (avg / max of 255) | next to player |
|---|---|---|---|
| 25 | 38 | 0 / 0 | 0 |
| 50 | 64 | 0 / 0 | 0 |
| 100 | 117 | 2.6 / 89 | 0 |
| 150 | 171 | 34 / 125 | up to 6 |
| 200 | 223 | 185 / 245 | up to 25 |

With a 6 GB heap 200 blocks/s ran the server out of memory (in-flight 2512-block-tall proto-chunks pile up). Chunks
are ~55 KB on disk and ~32 KB compressed on the wire (199 KB raw), so a player at 100 blocks/s pulls ~3.7 MB/s.

`TravelGovernor` (config/geoforge/travel.json): caps players and their vehicles at `maxSpeed` (default 100), slows
them in proportion when the chunks ~1.5 s ahead are not generated, holds them at the last safe spot rather than letting
them enter an ungenerated chunk, and caps everyone at `lowMemorySpeed` (30) while the heap is over 85% full.

## Worldgen v10: landforms, disturbance, wetlands, seas, underground water

The sampler tags each column with a landform (`ColumnSampler.special`, SP_*) and a tree cover factor (`treeF`). The
surface rules, the tree mixin (`TreeMask`, per chunk from surface building to decoration), the DH LODs (materials and
`LodTrees` density) and the biome picker all read them, so chunks and LODs agree. Shapes are in `shapeForms` (inside
`detail`), tags in `surfaceForms` (after rivers and lakes).

- Mountains: avalanche tracks (treeless strips down the couloirs of snowy forested slopes, widening into fans),
  landslide scars (scarp plus debris lobe on steep wet slopes), boulders on scree, slide debris and track fans.
- Forests: stand age field (`BiomeClassifier.standAge`, young stands thinner, the oldest switch to an old-growth
  variant when one exists), burn scars in dry-summer and boreal forests (charred snags, fallen trunks, survivors at the
  edges, unburnt islands), windthrow patches (fallen trunks with root plates). Ecotones: within ~150 blocks of a biome
  patch border the two patches interfinger in clumps of 4x4 biome cells, so neighbouring forests mix.
- Wetlands: peat bogs on cool wet flat hollows (moss, mud, sunken pools), salt marsh and mangroves on sheltered low
  coasts with dendritic tidal creeks; these force the wetland biome class. Pools use the new `POOL` kind: standing
  water that keeps the land biome; neighbouring pools are levelled to the lowest one in `containLakes`.
- Seas: fringing reefs and atolls (warm water) with coral and fans, seamounts, submarine canyons down the continental
  slope, kelp forests on cool rocky shelves, seagrass meadows.
- Deserts: wadi floors (axis of the main drainage valleys in arid land), desert pavement, oases (a pond type in hot
  deserts, palms and reeds), yardangs aligned with the dune wind, inselbergs on old dry shields.
- Tundra: patterned ground (5-block frost polygons), pingos, thaw lakes (oriented elliptic ponds in permafrost).
- Volcanic: young lava flows (constant-width tongues running down active cones and shields, lobed fronts), obsidian
  near strato vents, fumarole fields (sulphur, magma pits), geyser vents and bubbling pools at hot springs.
- Underground water (`KarstRivers`, limestone chunks): rivers at the regional water table with dripstone, open where
  the roof is thin and spilling out as springs on valley sides; cenotes in warm karst; springs at the foot of
  limestone and chalk walls.
- Rock: chalk province (white cliffs with flint bands), columnar basalt on volcanic cliffs and causeway steps on
  volcanic shores, granite tors on old uplands.

Cost: terrain sampling +9% (1.04 -> 1.13 ms per chunk prepare, single thread); chunk generation at spawn 46.9 ms per
chunk wall (was ~44). `LandformCensus` (core CLI) reports how common each landform is with example coordinates.

### v10 fixes: river slots, lake counts, lava-zone biomes, decoration cost

- River channels: the channel's cross-section is authoritative (raised as well as lowered). Dendritic side valleys cut
  up to ~70 blocks below a river's level, leaving narrow streams as water-filled slots 60 blocks deep. Near L1 rivers
  the side valleys are also limited to a few blocks below the river's level (-27% raised valley-floor fill).
- Lakes: oxbows were most of the lake water (45% of floodplain cells, even in deserts): now ~13%, scaled down in dry
  climates. Ponds: fewer in humid and cool country, oases 0.012 per cell, hot springs fewer where dry, thaw lakes
  halved. Measured on a 19-plate, world-scale-1.5 world: lake water on dry land 0.14-0.55% -> 0-0.05%.
- Below the top of the lava zone each column keeps one cave biome (no per-cell 3D lookups) and is not deep-decorated.
- Deep sculk patches, YUNG lost-caves sandstone spheres and ceiling patches, and Nature's Spirit cliff outcrops run
  fewer times. Spawn: 49.5 -> 36.9 ms per chunk (wall, C2ME).

### v11: LOD trees match the real chunks; ponds, springs, cave mouths, LOD villages

- One tree cover factor for both: `ColumnSampler.treeF` now includes the climatic treeline, and the tree mixin applies
  only that factor (plus no trees on walls). The treeline is the warmest month ~10 degC (`MacroL0.warmestMonth`: half
  the annual swing grows with latitude and continentality - land share within 100/300/700 km), not an annual-mean
  cut: continental boreal forest at -10 degC annual mean keeps its trees; the alpine meadow belt in `BiomePicker`
  uses the same warmth. Before, real chunks lost every tree above an annual -1.5 degC while the LODs drew full forest.
- Snowfields (snow-block ground) only where trees cannot grow; below the treeline winter snow lies as layers on soil.
- LOD tree counts: the biome's own placement noises (noise_threshold_count, noise_based_count, evaluated at the chunk
  origin like vanilla) instead of an invented clumping; each tree type grown once in an empty world with its own
  trunk/foliage placers to measure its true crown footprint and height; per-type slope tolerance from its clearance
  box (`minimumSize`); Poisson canopy saturation at coarse detail. `TreeCalibration` counts the placements real
  decoration actually makes per biome and tree type (filters that need a real world: sapling survival, modded
  predicates) and the LOD scales its estimate to them; saved in `config/geoforge/lod_tree_calibration.txt`.
  Self-test `-PtreeSites=n` compares real and LOD canopy per biome.
- Ponds: the level comes from the real ground on the rim (hills, valley cuts), not the smooth macro surface - a pond
  in a valley stood on a raised platform at the macro level, a cliff-sided mound in the LODs.
- Vanilla lakes (any fluid) and single-block springs are off. `Springs`: water seeps out of cave walls above the
  water table under wet, unfrozen ground (most in limestone), lava springs only in hot rock (the band above the lava
  zone, volcanic arcs and hotspots).
- Cave mouths: carver starts may break through by lithology (limestone ~27%, hard rock ~5%, soft sediment ~1.5%) and
  only where a passage can meet daylight: valley sides and cliff feet (rise >= 4 within 2 blocks), flat limestone
  (dolines); never under water.
- LOD villages and roads: village sites and road routes are the chunks' own (`Roads`); the LOD draws a stand-in
  layout (houses along a few lanes, walls and roofs in the biome's village materials) until the real chunks exist.

### v12: river forms, shallower world

- Floodplains vs gorges by what really decides them. Aggradation (the river builds a plain): subsiding rift grabens and
  foreland basins at the foot of high ranges (macro relief within ~100 km), low ground, big rivers - floodplains up to
  ~10x wider (Upper Rhine, Danube, Po). Incision (gorges): the land standing above the river (`cut` at the nodes),
  not the river's own height - limestone and dry plateaus 80-400 m above a low river now cut gorges (Ardeche, Verdon).
- Underground rivers (`KarstRivers`): the water table never stands below sea level (it was datum - 12, y ~51 in
  lowlands: open trenches of water below the sea and the rivers next to them, curving with the noise that traces the
  passages - the white-walled crescents); the roof only falls in as short windows, elsewhere the passage keeps 3 blocks
  of rock or is not there; no openings next to surface water.
- Gorges also need the plateau held up to the rim: the macro surface slopes gently into every valley, so cutting walls
  alone never made one (banks never rose more than 16 blocks within 40 blocks of a channel; now up to ~60). The land
  above a river is measured on the two rings of L1 cells around its node (the node's own cell is the valley floor).
- Oxbow lakes only on floodplain ground at the river's level (a loop on ground below the nearest river stood on a ring
  of rock). Fjords only between high walls (a glacial river reaching a flat coast left a 70-block slot in the sea).
- World bottom y -944 -> -512 (height 2080, `ColumnSampler.WORLD_MIN/MAX`). The heat gradient keeps its depths below
  the datum (magma from ~350, lava from ~500 / geothermal factor), so the deepest hot zones are cut off where the
  datum is low; caverns scale with the datum-to-bedrock span. ~30% fewer sections: 50 -> 35 ms per chunk at spawn.

## v14: ice sheets, seamount slopes, lake walls, performance
**Ice sheets** (`ColumnSampler.iceSheet`): where the warmest month stays below freezing (evaluated at no more than 120
blocks of altitude, so mountain glaciers stay with the snow model) an ice cap of ~15-50 blocks over the macro surface
buries valleys, rivers and lakes; peaks stick out; it thins towards its margin and the coast. `iceDepth` drives the
materials (snow, packed ice, blue ice), the biome (snowy plains) and keeps villages away. `SnowModel.deepen` turns
vanilla's single snow layer into 1-8 layers by snow score. The LOD shows snow layers and frozen water like the chunks.
**Seamounts and atolls** stand on a broad cone (about 45 degrees under the top, flattening to the sea floor) sized by the
depth at their centre. **Lakes**: the river loop follows the valley side across a lake (`lakeTop`); where it lies below
the lake's level the lake ends there instead of standing behind a wall. `containLakes` no longer raises the sea floor to
y 0, and pools that would need a bank of more than 2 blocks dry out. **Geodes** sink below the lowest ground around them.

**Performance.** Per-sampler caches for L1 nodes, river reaches and drainage points; nearest point on a river with a
distance bound; bounding circles for drainage links; `Noise.cosTurn/sinTurn/powUnit` and `Cell3` (deterministic, fast).
Erosion tiles sample only the dry terrain (`dryOnly`), share samples between neighbours (world-aligned blocks, margin 16
cells) and are built by all threads that need them instead of one. The surface step reuses the fill step's columns
(`Snapshot`). Stronghold biome search every 28 blocks. `WorldGenRegion` remembers the last chunk it read from.
Measure with `-Pselftest=r,x,z -Pwarmup=9 -PgroundOnly` (all chunks at once, cores saturated), `-Pjfr=file`, `-Pg1`.

**Distant Horizons on dedicated servers** (`LodRebuild`, `mixin/dh`): DH relights and converts every loaded or saved chunk.
The server now passes it only chunks with surface structures and chunks whose surface changed (saved in
`geoforge_lod_edits`; plants, snow, water, leaves and underground changes don't count); the rest keeps the LOD from
`GeoDhGenerator`, and every client still converts the chunks it has loaded itself. Off in singleplayer; switch:
`rebuildAllChunks` in config/geoforge/lod.json, dev `-PlodAll=true|false`. Pinned to 2 cores: ~39 -> ~86 chunks/s.
Deep caverns sample every 8 blocks of height below the small-cave zone; deep cave decoration runs at 40-60 % of its tries.

**Companion mods** (list, versions and settings: MODS.txt). Measured on the jungle benchmark by leaving one out: C2ME 5x,
ScalableLux 22 %, Lithium 3 %; FerriteCore and ModernFix only memory and start-up. `WorldGenRegionChunkCacheMixin` caches the
region's last chunk for every access, in front of C2ME's holders (about 5 % less decoration time). Bench switches: `-Ptry=a,b`
(mods from libs/candidates), `-Pwithout=name`, `-Pj25` (Java 25 as on the server).

**Deep ores** (`DeepOres`): vanilla's ore features keep their curves (relative to the datum: diamonds best around y -59 in
lowlands) and end 127 blocks below it. From there to the magma level there is only a thin scatter (0.2 of each ore's best
vanilla-zone density, measured); from the magma level (y -400, higher in hot crust) the factor rises to 2.2 at bedrock. One
factor for all ores, so their proportions stay the same; `OreProvinces` applies as above (softened beyond 4x). Placed before
the cave walls are decorated. `deep_richness` in config/geoforge/ores.json scales it (0 = off).
**Diamonds** (v15) don't follow the datum: vanilla's diamond features are off (`OrePlacementMixin`) and `DeepOres` alone places
them, by absolute height: none above y -100 (veins reach at most 2 blocks above their centre), then a factor rising as
((-100 - y) / span)^0.8 to 2.2x vanilla's best density at bedrock, times the regional richness (softened beyond 4). Not
scaled by `deep_richness`. Self-test: `SELFTEST diamonds by y band` (highest found: y -122 in two 81-chunk areas).
**Direct features** (`FastFeatures`): one pass over the chunk instead of brute force for YUNG's lost caves lining, sculk
patches and veins, Nature's Spirit's replace_blobs rock layers (any count >= 1000) and Meadow's limestone skin. The cave
passes run in two parts (vanilla zone, deep pass) to keep their order with the other features. Compare with
`-PslowFeatures`; geoforge-slice.png shows a cut through the test area. YUNG's Better Caves is out of the pack: it removed the
vanilla carvers, and with them the shallow caves and cave mouths.

**Same world, less work** (last pass; blocks and biomes checked identical in 563 of 567 chunks over seven landscapes, the other
four vary between runs of the same build too). `ColumnSampler.boundSegments`: per grid, the pieces of each river that can be
nearest, and rivers out of reach looked at last. `PaletteCopyMixin`: a plain rock section that gets its first cave or ore
isn't copied block by block. `Caverns.Carver` writes the storage directly. `BiomePicker.CaveSearch` keeps its noise cells and
region centres; sections above ground or in the lava zone copy one biome container. `FastFeatures.airColumns` reads whole
sections. `PlacementLoop`: feature placement as loops instead of streams, same random order (`-Dgeoforge.placementLoop=false`).

**Baseline** (2026-12-10, seed 12345, seven 25x25 areas, Java 25, ZGC, mean chunks/s; "2 cores" = pinned to 4 threads of the
7800X3D, 17x17 areas). Geoforge chunks are 2080 blocks tall, vanilla's 384.

| | all cores | 2 cores |
|---|---|---|
| Vanilla | 76 | 40 |
| Vanilla + optimisation mods | 250 | 76 |
| Vanilla terrain + whole pack (content mods, DH) | 134 | 33 |
| Geoforge + optimisation mods | 362 | 105 |
| Geoforge + whole pack, before this pass | 245 | 73 |
| Geoforge + whole pack | 304 | 86 |

## v15: horn country and island rivers
Modelled on screenshots the user likes (Conquest Reforged; "very Lord of the Rings").
**Horn country** (`Geology.F_HORN`, violet on the Landforms map): ~5 % of the land, cool to temperate and wet, outside arcs and
rifts, in regions of some 15 km. `ColumnSampler.hornSite`: one massif per 1050-block cell at most, on the highest of seven spots
away from rivers, with 1-4 summits along a bent ridge. A summit is a pyramid of five uneven faces (real aretes, a steep and a
gentle side) with flutes down the faces, scree at the foot, and a broad concave green shoulder. Drainage valleys and the droplet
erosion fade out over the whole shoulder: stopping them at the rock's edge leaves a ring of cliffs, and since land sampled every
8 blocks or more has no erosion, eroded peaks would be 25 blocks lower up close than from afar. `crags`: rows of jointed rock
towers on shoulders and crests (SP_CRAG) and low cliff bands in the woods, with more waterfalls over them. More lakes (p 0.16).
Rock (`SurfaceBuilder.hornProvince`): pale dolomite, brown porphyry or grey gabbro per group of peaks, also in the LODs.
**Island rivers** (`islands`, `island`): stretches of lowland rivers in humid country (from ~9 blocks wide, below ~150 blocks above the sea, not
in gorges or glacial valleys) spread over their floodplain in shallow arms around lens-shaped islands drawn out along the current.
**Lakes**: the basin blend around L1 lakes is smooth (it left straight creases along the cell borders), each lake holds its own rim.

### v15: Ardeche, canyons, waterfalls, massifs, branching rivers
Modelled on the user's photos of the Ardeche and the Vercors.
- **Ardeche country** (`ardeche`: limestone, not volcanic arcs, not arid, rivers 8+ blocks below the land around them; about 5 % of the
  bigger river nodes): rivers are held in cliff-walled gorges through the whole plateau, with entrenched meanders (meander amplitude
  up to 3.4x, a third harmonic for tight loops). In a gorge the outside of a bend is a cliff and the inside a slip-off slope with a beach
  (turning measured at the vertices of the course and interpolated, fading out 90 blocks from the channel). Wide beaches wherever a
  bank is barely above a river 12+ blocks wide.
- **Rock arches** (Pont d'Arc): rare (7 % of the gorge reaches times their Ardeche share), a fin of rock across the river 20-26
  blocks thick with an opening over the channel. The sampler gives the opening as `archLo`/`archHi` (water up to `waterY`, which
  then lies below `surfaceY`); `fillFromNoise` and the DH columns leave it open.
- **Slot canyons** (valley `cn`): small torrents in hard rock (granite, gneiss, basalt), wet climate, 12+ blocks below the land
  around: steep smooth walls (no ledges), a narrow floor, boulders in the stream, nearly always waterfalls.
- **Waterfalls**: steep reaches (and canyons) drop in 1-4 steps of 5-12 blocks; the level between steps is flat (pools), a plunge pool
  below each step, falling water in the column below the lip (`fallTop`, written by `fillFromNoise`).
- **Limestone massifs** (`massif`, ~3 % of land, humid limestone below ~400 blocks): tables 1-3 km across rising 95-190 blocks,
  wooded concave slopes, a crowning cliff band (~half the height) and sometimes a lower band; erosion and valleys left smoother.
- **Rivers**: island reaches in every climate (no humidity condition), and side channels (`branch`: 30 % of slow rivers 8+ blocks
  wide with room on their plain) that leave the river and join it again 35-65 % of a reach further down.
Cost: chunk sampling ~3 % more (1267 -> 1310 us per 16x16 in the core benchmark).
**Gorge walls, second pass** (after the user's Ardeche photos): no more ledges. A wall is a wooded slope (25-70 % of the height,
slope 0.8-1.4), one band of cliff (12-48 %, 4.5-8.5 per block) and wooded ground again up to the rim, the shares wandering along the
river (260/190-block noise), buttresses and gullies at 16 blocks, sometimes a small second band in the lower slope; the outside of a
bend loses most of the lower slope (cliff into the water). Limestone (`rockProvince`: lith > 0.54 outside volcanic arcs) is painted
pale - stone, diorite, calcite, a little andesite - in 9-block beds broken into vertical streaks. In limestone and chalk chunks
Nature's Spirit's `*_cliff` features and vanilla's granite blobs are left out (`OreContext.skipCliffPaint`): they painted gorge walls
terracotta-pink. The arch is a rib of rock out of one wall whose crest falls towards the other bank, ridge-shaped in section, with a
tall vault over the channel and a thin lintel; only on rivers 10-45 blocks wide.
**Arch, third pass**: a vertical-sided wall of rock across the gorge (~14-18 blocks thick), a semicircular vault over the river and
the beach beside it (span = channel + ~12 blocks, 0.8x the arch height), a lintel ~5 blocks thick; one end rises into the gorge
wall, the other runs down to the far bank as a spur.

## v16: Earth-like continents
Why the continents were blobs: (1) the crust field was dominated by one smooth noise at ~1.1x the plate spacing with weak detail,
so continents were round, with smooth coasts; (2) microplates always inherited their parent's crust type, so they added mountain
belts but never a separate landmass or sea; (3) all continental crust stood above the sea (no flooded platforms), and the land share
was taken against the whole map, polar caps included.
`L0Sim.crustAndUplift` now:
- warps the crust field twice (0.4 and 0.1 of the plate spacing) and mixes energy at three scales (1.1 / 0.32 / 0.09 spacing) plus a
  ridged term: peninsulas, gulfs, inland seas, capes;
- sets the crust threshold by percentile so continental crust is ~1.15x the land share; freeboard varies (52 +- 34 blocks), so the
  lowest platforms lie under shallow epicontinental seas (Hudson Bay, North Sea, Baltic, Sunda shelf);
- lets microplates differ from their parent: 20 % of those on continents are oceanic basins (marginal seas), 25 % of those in oceans
  are continental fragments (Madagascar, New Zealand, Japan-sized terranes); minor plates weigh more in the crust field (0.15);
- builds crust along ocean-ocean subduction arcs: island arcs broken into strings of islands (Japan, Aleutians, Antilles).
`L0Sim.seaLevel` counts the land share between 70 S and 70 N only, so polar land doesn't take land from the other continents.
Default land share 0.42 -> 0.35 (in mid latitudes; Earth 0.29). Model time unchanged (~7 s L0, ~4 s hydrology).
**Plate hierarchy and plate-independent shapes** (after the user found 7-plate worlds blobby): the plate setting is the number
of major plates (default 7, slider 4-20, capped at 30); 2x minor plates (additive-bias cells) and 4x microplates (small weighted,
roundish cells) come on top, like Earth's 7 majors, ~10 minors and dozens of microplates. All continental shapes (crust noise,
freeboard, relief, cratons, old ranges, hotspots) use a fixed planet scale (`featureScale`: the spacing of a 24-plate world), so
coasts don't get smoother with fewer plates. Each plate's type pulls the crust up or down (`plateBias`, 0.11-0.12), blended with
the neighbour's towards a border so continental plates join and no plate outline shows. Enclosed seas of 1500+ cells with a
quarter deeper than 80 blocks stay seas (a sea shut in by a continent and a polar ice cap used to be filled into a dead-flat plain);
smaller or shallower hollows still become land. `GeoCli` takes `-Dplates=n`.
**Horns, rarer** (user: they littered the view for kilometres, even over flat land): horn country needs a stronger regional signal
(smoothstep 0.10-0.24); peaks come only in groups - one group per ~10 km cell at most (probability 0.35 x horn country), a group
~2.6 km across holding the 1050-block peak cells inside it; a site needs 45+ blocks of relief across 5 km of the L1 surface; rock
towers and crag bands only within ~1 km of a group (`oNearHorn`). Measured: 4 of 1500 random 512-block tiles in horn country hold
a horn.

### v16b: Earth-like continents and climate (7 plates, 30 % land)
- **Plate pull**: each plate's type (continental up, oceanic down, 0.15-0.2) is box-blurred over ~0.22 of the feature scale, so plates
  decide where the big landmasses and open oceans are and no coast follows a plate border; the large-scale crust noise is weaker (0.34).
- **Raggedness by region** (`srag`, ~2.2 feature scales): compact continents (Africa, Australia) next to torn ones (Europe,
  Indonesia) - the mid/fine coast noise and the second warp scale with it.
- **Freeboard rises inland** (18 + 120 x depth into the crust +- 22): shelf seas along the margins, few inland seas. Crust is 1.18x
  the land share. Polar ocean caps push less and only from ~74 degrees (land reaches 70-78 degrees like Siberia and Canada).
- **Climate**: Earth has two desert belts (~30 N and ~30 S); they cover the west sides and interiors of continents only. The dry
  subtropical term is now cancelled near an ocean to the east (`eastSea`, full within ~500 km, gone by ~2400 km): monsoon east
  coasts (Florida, south China, eastern Australia, southern Brazil).
- Default land share 0.30.
- **Open ocean at the east and west map edges**: the crust field is pulled down by up to 0.55 over the outer 20 % of the width
  (ragged by noise), so continents end in their own coasts before the edge instead of being cut by it.
- **Mountains**: belt height no longer scales with convergence speed (`cvF` = smoothstep 0.05-0.55): every collision or Andean margin
  builds a full range. Profile = steep core + a broad apron (Gaussian ~170 km wide, 200-230 blocks), so land climbs over ~300 km.
  Soft ceiling 450 + 290 tanh: the highest summits come out at y ~920-990 in the game (detail adds ~150-200 blocks to the macro
  surface), across seeds (was y 685 to 1330 depending on the seed).

## v20: a whole planet, desert ranges, small streams
- **Continents** are laid out first (`sim/Continents`): v16's crust noise gave 1 or 2 masses with islands, a piece of a planet. Now 5 to 7 of
  Earth's sizes with peninsulas, gulfs and island groups. Numbers and the tool: `docs/files/L0Sim-and-Hydrology.md`.
- **Desert ranges**: the Hajar mountains and the sands of Oman and the Emirates in about two thirds of the hot deserts.
- **Small streams** in wet mountains, running to the nearest river or lake, or into a tarn. Both: `docs/files/ColumnSampler.md`.

## v22: countries, a floor for the oceans
- **Countries** after real places: Yorkshire Dales, Scottish Highlands, the Alpstein over Appenzell, Monument Valley and Glen Canyon. `docs/files/Countries.md`.
- **Oceans** end at 90 % of the depth of the world at most; before, the abyss lay flat on the bedrock.
- **Lively dunes** are a rare variant of the sand deserts; plain desert is the rule.

## Seasons, step 1 (no new worldgen version)

A year of 60 days on the game's own clock; the temperature of a place swings with latitude and distance from the sea, half a year apart in the south. Only what asks for
the temperature of now sees it (Equilibrium, plant colours); generation keeps the yearly mean. Vinery's wine ages by the same years. Details: `docs/files/Seasons.md`;
what comes next (crops, weather, snow, clouds): `docs/superpowers/specs/2026-12-24-seasons-and-weather-design.md`.
