# Geoforge code map

Lookup index: what each file and each section in it does, so you can jump to the right place
instead of reading whole files. **Read only this header (quick index), then grep this file for
the path or symbol** (`grep -n "ColumnSampler" CODEMAP.md`) and open the source at the listed line.

- Each `### file` entry: summary (most seeded from the class's own Javadoc), then an auto outline
  (`L<line>` declarations and `// ---- name` section comments) between `<!-- auto -->` markers.
- Refresh after changing code: `python tools/codemap.py` from the repo root. It keeps the
  summaries, updates line numbers, adds `TODO` stubs for new files and lists deleted ones under
  "Stale entries". Scope is in `tools/codemap.cfg`. Update the summary when a file's job changes.
- The renderer (Halcyon) has its own map: `F:\MinecraftSymbLink\Renderer\Halcyon\CODEMAP.md`.

## Quick index

| Looking for | Go to |
|---|---|
| All world settings, worldgen version, hash | `core/GeoSettings.java` |
| How the planet model is built (plates, erosion, climate) | `core/sim/L0Sim.java`, `sim/Hydrology.java`, `sim/TerrainFunctions.java` |
| Macro layers (height, temperature, humidity... per cell) | `core/model/MacroL0.java`, `model/WorldModel.java` |
| Rivers and lakes | `core/model/HydroL1.java`, `sim/Hydrology.java` |
| Height/water of any column at runtime | `core/model/ColumnSampler.java` |
| Biome choice | `core/model/BiomeClassifier.java` -> `mod/biome/BiomePicker.java` + `BiomeTable.java` (+ data `geoforge/biomes/*.json`) |
| Halcyon far terrain (LOD heightfield + columns) | `client/compat/halcyon/GeoTerrainLodProvider.java` (entrypoint `halcyon:terrain`), `compat/dh/LodSurface.java` (tier 1), `compat/dh/LodColumns.java` (tier 2) |
| Chunk generation entry | `mod/world/GeoChunkGenerator.java` |
| Surface blocks, snow, trees, treeline | `world/SurfaceBuilder.java`, `SnowModel.java`, `TreeMask.java`, `TreeCalibration.java`, `mixin/TreelineMixin.java` |
| Caves, ores, geothermal | `world/Caverns.java`, `KarstRivers.java`, `LavaTubes.java`, `DeepOres.java`, `OreContext.java`, `Geothermal.java`, `mixin/OrePlacementMixin.java` |
| Decoration speed and budgets | `world/FastFeatures.java`, `FeatureBudget.java`, `PlacementLoop.java`, `Perf.java` |
| Datum (local base level) and vertical anchors | `world/Datum.java`, `mixin/*AnchorMixin.java` |
| Structures: rarity, groups, variants, heights | `mod/structure/*`, `mixin/RandomSpread*`, `Structure*Mixin`, `JigsawStartHeightMixin`, data `structure_groups/`, `structure_variants/` |
| Roads | `world/Roads.java` |
| Distant Horizons LODs | `mod/compat/dh/*`, `mixin/dh/*`, `structure/LodStructures.java` |
| Fast-travel chunk-gen limiter | `world/TravelGovernor.java` |
| World customize screen, world map | `client/screen/GeoCustomizeScreen.java`, `GeoMapScreen.java` |
| Client/server packets | `mod/net/GeoNetwork.java` |
| Mod init, lifecycle, commands | `mod/Geoforge.java`, `command/GeoCommands.java`, `client/GeoforgeClient.java` |
| Dev runs with the modpack | `mod/build.gradle` (`-PwithMods`, `-PwithPerf`, `-PwithDH`, `-Ptry`) |
| Dev self-test, CLI tools, determinism test | `world/SelfTest.java`, `core/cli/*`, `core/src/test/.../DeterminismTest.java` |
| Design notes | `DESIGN.md`, `docs/terrain-v*` |

Paths in the table drop the `src/main/java/com/geoforge/` prefixes.

## `/`

### `build.gradle`
Root build: Java 21 toolchain/compile settings shared by `core` and `mod`.

### `settings.gradle`
Plugin repos (Fabric maven), foojay toolchain resolver, subprojects `core` and `mod`.

### `gradle.properties`
Versions pinned to the modpack: Minecraft 1.21.1, Fabric loader 0.20.1, Fabric API 0.116.17+1.21.1, Loom 1.19.7, mod version, Gradle JVM args.

## `core/`

### `core/build.gradle`
Root build: Java 21 toolchain/compile settings shared by `core` and `mod`.

## `core/src/main/java/com/geoforge/core/` — **Pure-Java world model (no Minecraft):** settings, simulation, sampling. Must stay deterministic (see DeterminismTest).

### `core/src/main/java/com/geoforge/core/GeoSettings.java`
All world-generation settings. Immutable; part of the world's identity (see #hash()). Coordinates: X = east-west, Z = north-south, map origin (0,0) = north-west corner, equator at mapHeight/2. Game coordinate = map coordinate - spawn.
<!-- auto -->
- L10 record `GeoSettings` — All world-generation settings.
- L56 `defaults(seed)`
- L61 `withSeed(s)`
- L67 `withSpawn(x, z)`
- L73 `withHorizontalScale(hs)`
- L79 `withWorldScale(ws)`
- L85 `withDayMinutes(minutes)`
- L91 `withSeasons(on)`
- L97 `withLocalWeather(on)`
- L103 `withHighestWaves(blocks)`
- L110 `dayLength(dayMinutes)` — How many game ticks a day of that many minutes takes.
- L116 `dayTicks(gameTime, dayMinutes)` — Whether the time of day moves on in this game tick.
- L121 `withMapSize(w, h)`
- L128 `macroHash()` — Hash of everything that affects the macro simulation (spawn excluded: it only translates).
- L148 `hash()` — Hash of all settings (world identity).
- L161 `effectivePolarLayout()` — Polar layout actually used: 0 = south continent + north ocean (Earth), 1 = mirrored, 2 = both oceans, 3 = b...
<!-- /auto -->

## `core/src/main/java/com/geoforge/core/cli/` — Dev command-line tools (map PNGs, probes, censuses) run via `./gradlew :core:run` or the classes' mains.

### `core/src/main/java/com/geoforge/core/cli/BlockView.java`
Usage: BlockView seed gameX gameZ sizeBlocks step out.png [spawnMapX spawnMapZ] (renders the L2 terrain around a game position).
<!-- auto -->
- L11 class `BlockView` — Usage: BlockView seed gameX gameZ sizeBlocks step out.png [spawnMapX spawnMapZ]  (renders the L2 terrain ar...
- L12 `main(a)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/DetailProbe.java`
Dev: min/mean/max of detail components over an area. Usage: DetailProbe seed gx gz size
<!-- auto -->
- L8 class `DetailProbe` — Dev: min/mean/max of detail components over an area.
- L9 `main(a)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/FindFeatures.java`
Prints game coordinates of the nearest notable features to spawn (dev helper).
<!-- auto -->
- L8 class `FindFeatures` — Prints game coordinates of the nearest notable features to spawn (dev helper).
- L9 `main(a)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/Gallery.java`
Usage: Gallery seed outDir [sizeBlocks step]. Builds the model once, finds characteristic places near spawn (old-craton river, dry plateau river, rift, coasts, uplands) and renders shaded L2 views of each.
<!-- auto -->
- L17 class `Gallery` — Usage: Gallery seed outDir [sizeBlocks step].
- L18 `main(a)`
- L61 `render(m, cs, gx, gz, size, step, file)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/GeoCli.java`
Usage: GeoCli [seed] [cellSize] [outDir] [downscale] Runs the L0 simulation and exports one PNG per layer.
<!-- auto -->
- L14 class `GeoCli` — Usage: GeoCli [seed] [cellSize] [outDir] [downscale] Runs the L0 simulation and exports one PNG per layer.
- L15 `main(args)`
- L59 `stats(m)`
- L75 `pct(a, b)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/LandformCensus.java`
Dev: how common each surface landform (ColumnSampler.SP_*) is over random land/sea tiles, with one example game position per landform. Args: seed [tiles].
<!-- auto -->
- L12 class `LandformCensus` — Dev: how common each surface landform (ColumnSampler.SP_*) is over random land/sea tiles, with one example ...
- L17 `main(a)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/LineProbe.java`
Dev: prints surface/kind/cliff debug along an x line. Usage: LineProbe seed gx0 gz length step
<!-- auto -->
- L8 class `LineProbe` — Dev: prints surface/kind/cliff debug along an x line.
- L9 `main(a)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/MouthCheck.java`
Dev: walks from river-mouth cells to the sea and counts dry gaps along the way. Usage: MouthCheck seed [n]
<!-- auto -->
- L11 class `MouthCheck` — Dev: walks from river-mouth cells to the sea and counts dry gaps along the way.
- L12 `main(a)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/PerchedRivers.java`
Dev tool: `PerchedRivers seed [cells]` looks for river water standing above the lake or sea beside it.
<!-- auto -->
- L10 class `PerchedRivers` — Dev: where a river meets a lake, counts river water standing above the lake water beside it.
- L12 `main(a)`
- L58 `dist(k, w, si, sj)`
- L59 `hasRiver(cs, n)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/PlanetStats.java`
Dev tool: `PlanetStats seed... | mask.png` measures how Earth-like the continents are (masses, shares, islands, coast).
<!-- auto -->
- L14 class `PlanetStats` — Dev: how Earth-like the continents of a planet are.
- L17 `main(a)`
- L33 `mask(arg)`
- L49 `measure(land)` — land share, masses of 3 %+ of the land, share of the largest and second, islands (4 to 400 cells) and their...
- L94 `nb(k, o)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/SamplerBench.java`
Dev: time per column of `ColumnSampler` at every LOD step and for chunks, with a hash per step (a change that must not alter terrain keeps them).
<!-- auto -->
- L13 class `SamplerBench` — Dev: time of ColumnSampler per column at the steps distant land uses (1 to 128) and for chunks (16 x 16 at ...
- L14 `main(a)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/cli/TerrainAtlas.java`
Dev tool: finds contrasting geological sites near spawn and renders hillshaded terrain for each (1 block/px close-up and 4 blocks/px overview), plus roughness stats. Usage: TerrainAtlas seed outDir [closeSize]
<!-- auto -->
- L18 class `TerrainAtlas` — Dev tool: finds contrasting geological sites near spawn and renders hillshaded terrain for each (1 block/px...
- L19 record `Site`
- L21 `main(a)`
- L76 `sheet(files, file)`
- L91 `put(Map<String, f, k, x, z, ok)`
- L95 `relief(l, x, z)`
- L100 `bigRiverNear(m, x, z)`
- L111 `render(m, cs, gx, gz, size, step, file)` — Returns {mean 64-block local range, mean |slope|, total range}.
<!-- /auto -->

## `core/src/main/java/com/geoforge/core/io/` — Map rendering and the binary model cache.

### `core/src/main/java/com/geoforge/core/io/MapRender.java`
Renders macro layers to ARGB pixel arrays (used by the CLI and the in-game preview).
<!-- auto -->
- L6 class `MapRender` — Renders macro layers to ARGB pixel arrays (used by the CLI and the in-game preview).
- L7 `MapRender()`
- L9 enum `Layer`
- L11 `render(m, layer)`
- L71 `heightmapColor(e)` — Grayscale heightmap: black = sea level, white = world height limit, purple = above the limit (would be clip...
- L85 `colorAt(m, g, layer, x, z, e, px, tmp)` — Colour of a layer at an arbitrary map point (bilinear macro data), for zoomable maps.
- L104 `shade(c, sh)` — Multiply an ARGB colour by a brightness factor.
- L110 `tempColor(t)` — Temperature colour (deg C).
- L113 `humColor(h)` — Humidity colour (0..1).
- L116 `climateColor(t, hu)` — Climate-class colour for a land column with temperature t and humidity hu.
- L125 `hypso(e)` — Hypsometric colour for an elevation in blocks relative to sea level.
- L129 `ramp(v, lo, hi, stops)`
- L143 `lerpRgb(a, b, f)`
- L150 `heightColor(m, i, j)`
- L167 `shadeRgb(c, f)`
- L174 `plateColor(id, land)`
- L180 `provinces(m, k)`
- L187 `climateClass(m, k)` — Rough Whittaker climate class colour (for the CLI / preview "climate" layer).
- L206 `writePng(file, w, h, argb)`
- L214 `downscale(px, w, h, f, outWH)` — Nearest-neighbour downscale for quick-look images.
- L223 `renderHydro(m, hy, i0, j0, ww, hh, step)` — L0 height map at L1 resolution with rivers and lakes drawn, for a window of L1 cells.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/io/ModelIO.java`
Binary cache of a built planet model (L0 fields + L1 hydrology): loading it takes a second or two instead of the ~11 s simulation. Keyed by worldgen version and the macro settings hash; any mismatch means rebuild.
<!-- auto -->
- L20 class `ModelIO` — Binary cache of a built planet model (L0 fields + L1 hydrology): loading it takes a second or two instead o...
- L21 `ModelIO()`
- L25 `fileName(s)`
- L29 `write(m, file)`
- L52 `read(s, file)` — Reads a cached model for these settings, or null if the file does not match.
- L73 `shorts(o, a)`
- L80 `shorts(in)`
- L89 `bytes(o, a)`
- L91 `bytes(in)`
- L97 `ints(o, a)`
- L99 `ints(in)`
- L105 `map(o, m)`
- L110 `map(in)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/io/PlanetViewIO.java`
The planet's picture on the disk: colours as JPEG, water mask packed; file names by settings, view and look.
<!-- auto -->
- L17 class `PlanetViewIO` — The planet's picture on the disk: colours as JPEG, water packed; some 2 MB.
- L18 `PlanetViewIO()`
- L24 `fileName(s, v, real)` — real: painted from the world's biomes, not from its climate alone.
- L28 `write(p, file)`
- L66 `check(file)` — Looks at the head and the length alone: a file cut short is made anew.
- L75 `read(file)`
<!-- /auto -->

## `core/src/main/java/com/geoforge/core/math/` — Deterministic hash and noise.

### `core/src/main/java/com/geoforge/core/math/Hash.java`
Deterministic integer hashing (SplitMix64 finaliser). No platform-dependent operations.
<!-- auto -->
- L4 class `Hash` — Deterministic integer hashing (SplitMix64 finaliser).
- L5 `Hash()`
- L7 `mix(z)`
- L13 `hash(seed, a)`
- L17 `hash(seed, x, z)`
- L21 `hash(seed, x, y, z)`
- L26 `unit(h)` — Uniform double in [0,1).
- L31 `signed(h)` — Uniform double in [-1,1).
- L36 class `Rng` — Deterministic sequential RNG (SplitMix64).
- L39 `Rng(seed)`
- L41 `nextLong()`
- L46 `nextDouble()`
- L48 `range(lo, hi)`
- L50 `nextInt(bound)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/math/Noise.java`
Deterministic 2D gradient noise + helpers. Uses only +,-,*,/ and floor so results are bit-identical on every JVM (Java 17+ floating point is strict). Gradient table built with StrictMath.
<!-- auto -->
- L7 class `Noise` — Deterministic 2D gradient noise + helpers.
- L8 `Noise()`
- L23 `hypot(x, z)` — Length of (x, z).
- L25 `fastFloor(v)`
- L30 `fade(t)`
- L34 `grad(seed, ix, iz, dx, dz)`
- L40 `gradient(seed, x, z)` — Gradient noise, roughly in [-1, 1].
- L54 `gradientD(seed, x, z, out)` — Gradient noise with analytic derivatives: out = {value, d/dx, d/dz} (same scaling as #gradient).
- L79 `erodedFbm(seed, x, z, octaves, k, tmp)` — "Eroded" fBm: each octave is damped by the accumulated slope of the coarser octaves, so steep flanks stay s...
- L97 `fbm(seed, x, z, octaves, lacunarity, gain)` — Fractal Brownian motion of gradient noise.
- L109 `fbm(seed, x, z, octaves)`
- L114 `ridgedSoft(seed, x, z, octaves, soft)` — Ridged multifractal with rounded crests (soft |n|): ridgelines without knife-edge cusps.
- L132 `ridged(seed, x, z, octaves)` — Ridged multifractal in [0,1]: sharp crests (1) along noise zero-crossings.
- L149 `gradient3(seed, x, y, z)` — Deterministic 3D value-gradient noise (for caves); roughly [-1,1].
- L167 `g3(seed, ix, iy, iz, dx, dy, dz)`
- L171 `dot3(h, dx, dy, dz)`
- L193 class `Cell3` — #gradient3 for runs of nearby points: keeps the eight corner gradients of the last noise cell (hashing them...
- L198 `Cell3(seed)`
- L200 `cell(x0, y0, z0)`
- L208 `at(x, y, z)`
- L234 class `Cells` — The 2D noises for runs of nearby points: every place in the code that asks for one has a slot (one per octa...
- L240 `Cells(slots)`
- L245 `cell(s, seed, x0, z0)`
- L261 `grad(s, seed, x, z)`
- L277 `gradD(s, seed, x, z)`
- L301 `fbm(slot, seed, x, z, octaves)` — Noise#fbm(long, double, double, int).
- L314 `erodedFbm(slot, seed, x, z, octaves, k)` — Noise#erodedFbm.
- L331 `ridgedSoft(slot, seed, x, z, octaves, soft)` — Noise#ridgedSoft.
- L349 `ridged(slot, seed, x, z, octaves)` — Noise#ridged.
- L366 `clamp(v, lo, hi)`
- L370 `smoothstep(e0, e1, x)`
- L375 `lerp(a, b, t)`
- L379 — fast maths
- L383 `cosTurn(t)` — cos(2 pi t), error below 1e-7.
- L395 `sinTurn(t)` — sin(2 pi t), error below 1e-7.
- L398 `powUnit(x, e)` — x^e for 0 <= x <= 1 and 0 < e < 4, relative error below 1e-6.
- L419 `gauss(d, w)` — Gaussian-like bump exp(-(d/w)^2) via StrictMath (deterministic).
- L425 `cubic(p0, p1, p2, p3, t)` — Cubic (Catmull-Rom) interpolation.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/math/Order.java`
Sorting whole numbers by a key without boxing them (`by`, `of`).
<!-- auto -->
- L7 class `Order` — Sorting whole numbers by a key without boxing them.
- L8 `Order()`
- L11 `by(ids, key)` — The entries of ids, by their key, smallest first.
- L21 `of(v)` — The positions 0 to v.length - 1 by their value, smallest first.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/math/Trig.java`
Sine and cosine with exactly StrictMath's bits, twice as fast and without garbage; the only ones `core` and world generation may use.
<!-- auto -->
- L7 class `Trig` — Sine and cosine, bit for bit those of StrictMath (the published fdlibm algorithm), so worlds stay the same ...
- L8 `Trig()`
- L19 `sin(x)`
- L20 `cos(x)`
- L22 `high(x)`
- L24 `turn(x, quarter)`
- L73 `kernelSin(x, y, tail)`
- L79 `kernelCos(x, y)`
<!-- /auto -->

## `core/src/main/java/com/geoforge/core/model/` — **Runtime model:** L0 macro layers, L1 hydrology, L2 column sampler, biome classifier, geology.

### `core/src/main/java/com/geoforge/core/model/AirPhysics.java`
Formulas of moist air: dew point, relative humidity, the day's swing.
<!-- auto -->
- L4 class `AirPhysics` — Formulas of moist air.
- L5 `AirPhysics()`
- L12 `dewPoint(t, rh)` — The temperature at which air of this temperature and humidity begins to let its water go.
- L18 `relative(t, dewPoint)` — Relative humidity of air of temperature t with this dew point.
- L21 `daySwing(hour, humidity)` — What the hour (0 to 24, 6 = sunrise) adds to the day's mean temperature.
- L25 `swing(humidity)` — How far that goes in air of this humidity, and how much of it at an hour: 1 when it is warmest, -1 when col...
- L27 `cooled(hour)` — How far a clear night has cooled the ground, 0 to 1, by the hour (6 to 30): from sunset on, most at sunrise...
- L32 `breathed(hour)` — How much of what plants breathe out stays between them, 0 to 1, by the hour: most when the evening calms th...
- L35 `near(hour, at, wide)`
- L39 `dayWave(hour)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/BiomeClassifier.java`
Pure biome inputs for a surface column: terrain class, climate and the biome patch it lies in. Patches are warped Voronoi cells of size settings.biomeSize(); land patches use the climate at the patch site so a whole patch resolves to one biome; mountains use column climate (altitude zonation).
<!-- auto -->
- L11 class `BiomeClassifier` — Pure biome inputs for a surface column: terrain class, climate and the biome patch it lies in.
- L18 class `Result` — Mutable result (reuse per thread).
- L45 `standAge(worldSeed, gx, gz)` — Forest stand age at a game position, 0 (young) ..
- L52 `special(sp, r)` — Wetland landforms of the sampler (bogs, salt marsh, mangroves) take wetland biomes whatever the class.
- L67 `BiomeClassifier(m)`
- L90 `sites(ci, cj)`
- L101 `classOf(name)`
- L115 `warpX(mx, mz)` — @param gx,gz    game coordinates @param surfaceY game y of the surface block @param kind     ColumnSampler ...
- L121 `warpZ(mx, mz)`
- L127 `classify(gx, gz, surfaceY, kind, r)`
- L220 `riparian(gx, gz, surfaceY, riverDist, riverRis...)` — River corridors: low flat ground next to rivers turns to wetland (swamp) along roughly a quarter of their l...
- L243 `landscape(gx, gz, topo, slope, r)` — Local landscape structure inside a biome patch: hill/ridge tops, slopes, valley floors (from the sampler's ...
- L268 `lowlandPatch(mx, mz, r)` — The biome patch at a map point as if its ground were ordinary lowland: fills patchId/patchRand and the lowl...
- L275 `border(mx, mz, r)` — The first half of #lowlandPatch: patchId and the distance to the border.
- L304 `country(x, z)` — {weight 0..1, temperature, humidity} a patch (centre at map x, z) is pulled towards by the country it lies ...
- L318 `green(c)`
- L321 `lowland(r)` — The second half: what the patch #border just found is like.
- L334 `relief(mx, mz)` — Large-scale relief (dimensionless slope) from the L0 elevation over ~1 km.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/Calendar.java`
The date from the level's day time: year of 60 days, season, and the yearly wave of the temperature. Pure functions.
<!-- auto -->
- L9 class `Calendar` — The planet's year: 60 days, 15 a season.
- L10 `Calendar()`
- L16 enum `Season`
- L19 `day(dayTime)` — Days since the world's day 0.
- L22 `dayOfYear(dayTime)` — 0 to 59.
- L25 `year(dayTime)` — The first year is 1.
- L28 `season(dayTime, latitude)` — @param latitude degrees, north positive; the equator goes with the north
- L33 `dayOfSeason(dayTime)` — 1 to 15.
- L36 `withDay(dayTime, day)` — The same hour on another day.
- L39 `wave(dayTime)` — Where the year's warmth stands in the north: 1 on the warmest day, -1 on the coldest; moves on smoothly wit...
- L42 `trend(dayTime)` — How fast it rises (above 0) or falls: 1 on day 5, -1 on day 35.
- L44 `angle(dayTime)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/CalmGrid.java`
How high waves may get close by: cells of 8 blocks from the planet's depth and what stands in the loaded chunks, changing slowly. Physics and picture use the same grid.
<!-- auto -->
- L10 class `CalmGrid` — How high waves may get around what stands in the sea or on it: cells of 8 blocks, four a chunk, from the pl...
- L27 interface `Ground`
- L34 class `Chunk`
- L40 `rests(version)`
- L55 `CalmGrid(ground)`
- L58 `moment(seconds)` — Any clock that runs on, seconds: once a tick or frame, before anything is asked.
- L67 `known(cx, cz)`
- L71 `known(cx, cz, again)`
- L87 `asked(cx, cz)`
- L91 `asked(cx, cz, again)`
- L109 `goal(c, cx, cz)` — The lowest of all limits around with what they may rise on the way here; what is calm reaches into the cell...
- L132 `cell(x, z)` — The limit in the middle of a cell, trough to crest.
- L137 `area(x, z, across, out)` — The limits of across x across cells from (x, z) on, x first.
- L163 `at(x, z)` — The limit at a place.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/ColumnSampler.java`
L2 runtime terrain: per-column surface height, water level and water kind, computed on demand from the macro model (no cross-chunk state). NOT thread-safe: use one instance per thread. All inputs/outputs in GAME coordinates (the spawn offset is applied internally).
<!-- auto -->
- L14 class `ColumnSampler` — L2 runtime terrain: per-column surface height, water level and water kind, computed on demand from the macr...
- L124 `ColumnSampler(model, minY, maxY)`
- L166 `model()`
- L169 `prepare(gx, gz, size, step)` — Sample a size x size grid of columns starting at game (gx, gz) with the given block step.
- L206 `boundSegments(mx0, mz0, mx1, mz1, ms)` — Which pieces of each river reach can be the nearest one anywhere on this grid: the columns only search those.
- L246 `standingWater(k, w)`
- L256 `containLakes(mx0, mz0, ms)` — No lake water may stand next to lower dry ground (it would hang as a wall): lake levels come from the smoot...
- L342 `ringIndex(x, z, n)`
- L350 class `Snapshot` — Per-column results of one grid, to hand them from one generation step of a chunk to the next.
- L359 `hash()` — Of every output, for tests that nothing changed.
- L377 `heights()` — Surface heights of the grid of the last prepare() with a border of RIM columns, (size + 2 RIM)^2: the slope...
- L413 `at(side, t, d, n, w)` — Index of the column t along a side, d outside the grid (d = -1 is the first ring).
- L418 `intOut()`
- L419 `byteOut()`
- L420 `floatOut()`
- L424 `save()`
- L435 `restore(s)` — Put a saved grid back into the output arrays (volcano lists and other working state are not restored).
- L443 `sampleColumn(gx, gz)` — Convenience single-column sample; returns surface y (results in index 0).
- L449 `datumY(gx, gz)` — Datum (game y) for a position, quantised to 4 blocks.
- L456 — geology lattice
- L457 `buildLattice(mx0, mz0, span)` — ------------------------------------------------------------------ geology lattice
- L478 `shapeAt(x, z)`
- L483 `geology(mx, mz, out, o)`
- L485 `geoAt(mx, mz)`
- L507 — L1 nodes
- L508 `cacheNodes(mx0, mz0, mx1, mz1)` — ------------------------------------------------------------------ L1 nodes
- L523 `l1Node(i, j)` — L1 node elevation including the drainage incision computed by the hydrology.
- L537 `node(i, j)`
- L544 `l1BicubicLake(mx, mz, id, floor)` — L1 surface with nodes outside lake id raised to at least floor.
- L558 `lakeNode(i, j, id, floor)`
- L563 `l1Bicubic(mx, mz)`
- L585 — rivers
- L594 `gatherRivers(mx0, mz0, mx1, mz1)`
- L636 `nodeX(i, j)` — River node position: cell centre jittered (deterministic), so channels don't follow the 512-block grid.
- L637 `nodeZ(i, j)`
- L640 `upstream(i, j)` — Main upstream cell (widest river cell draining into (i,j)), or null.
- L655 `segment(i, j, ri, rj, la, lb, wa, wb, endLake...)` — Geometry and valley shape of the river reach that starts in cell (i, j): {bbox culling box, points, paramet...
- L750 `branch(r, i, j)` — A side channel that leaves the river and joins it again further down (an anabranch around a big island), or...
- L780 `turn(base0, q)` — Turning of the course at vertex q of a reach (sine of the angle between the pieces meeting there).
- L787 `levelAt(s, t)` — Water level of reach s at t (before incision): straight between the nodes, or in steps where it has waterfa...
- L805 `addSegment(i, j, ri, rj, la, lb, wa, wb, endLake...)`
- L818 `pushSeg(r)`
- L839 — dendritic drainage (sub-L1 valleys)
- L861 `drainBase(bx, bz)` — Routing height at a block position: macro surface minus the L1 drainage incision (bilinear).
- L872 `buildDrainage(mx0, mz0, mx1, mz1)`
- L952 `carveLevel(L, bx, bz)` — 0..1 valley profile of level L at a block position (1 on the channel line).
- L1002 `hypot(x, z)` — Plain sqrt(x^2 + z^2): no overflow care needed at map scale, many times faster than Math.hypot.
- L1004 `segDist2(px, pz, ax, az, bx, bz)`
- L1017 `drainageCarve(bx, bz, base)` — Depth (blocks) of the dendritic valleys at a block position.
- L1030 — small lakes
- L1044 `gatherPonds(mx0, mz0, mx1, mz1)`
- L1069 `probe()`
- L1075 `aim(mx0, mz0, mx1, mz1)` — Ready for single points of the land (coastBase, detail, drainageCarve) in this square, as blocks see it.
- L1084 `pondSite(i, j, cell, dens)`
- L1159 — volcanoes
- L1168 `volcanoCount()` — Volcanoes found by the last prepare(): count, and per volcano game-x/z of the vent, radius (blocks), type, ...
- L1169 `volcanoGameX(v)`
- L1170 `volcanoGameZ(v)`
- L1171 `volcanoRadius(v)`
- L1172 `volcanoType(v)`
- L1173 `volcanoSeed(v)`
- L1176 `gatherVolcanoes(mx0, mz0, mx1, mz1)` — Volcanoes near the block being sampled: volcanic arcs (stratovolcanoes), hotspots (shields), rifts (cinder ...
- L1221 `nearLake(i, j)`
- L1227 `sideSlope(c, width)` — Side slope of a valley wall (vertical per horizontal block) for canyon-ness c.
- L1241 `upland(i, j, level)` — River incision at a node: {depth below the hydrological water level, canyon-ness 0..1, floodplain half-width}.
- L1253 `valley(mx, mz, level, width, lake, cut, above)`
- L1322 `karst(mx, mz)`
- L1326 `ardeche(mx, mz, above)` — Ardeche country 0..1: limestone plateaus whose rivers cut deep, entrenched meanders (and sometimes an arch).
- L1342 `foreland(mx, mz)` — Foreland basin 0..1: low ground within ~100 km of a high range (sediment shed by the mountains fills it: th...
- L1357 `subdivide(base, a, b, sin, hsh, depth)`
- L1369 `growSegs()`
- L1391 — small streams (StreamField)
- L1401 `prepareSite(gx, gz)` — The one column a village or road site is judged by: the land before erosion and without the mountain streams.
- L1408 `forStreams()` — This sampler is the one StreamField traces on: the land without its streams and without erosion.
- L1410 `gatherStreams(gx, gz, size, step)`
- L1439 `streams(idx, x, z, e)` — A narrow channel a block or two deep, cut into the ground or banked where the ground dips, with steps and s...
- L1474 — column
- L1475 `column(idx, mx, mz)` — ------------------------------------------------------------------ column
- L1661 `lakes(idx, mx, mz, base, e)` — L1 lakes, then small lakes and springs.
- L1772 `volcanoes(idx, mx, mz, base, e)` — Volcanic cones, lava flows and craters.
- L1846 `rivers(idx, mx, mz, base, e)` — River channels, valleys and gorges (geometry in game blocks: map distances are divided by hs).
- L2092 `riverForms(mx, mz, qx, qz, base, e, bestS, bestT...)` — What the nearest river builds along its course: braided reaches, islands, oxbow lakes, boulders.
- L2221 `detail(mx, mz, base)`
- L2229 — 5b. slope-aligned erosion: gullies and spurs running straight downhill
- L2246 — 5c. horns: lone peaks on green shoulders
- L2251 — 5d. limestone massifs: forested slopes crowned by a band of cliffs, a tilted table on top (Vercors,
- L2261 — 6. mesa country (only in distinct arid provinces, like the Colorado Plateau or the Moroccan hamada):
- L2267 — 6'. desert ranges (Hajar): bare, sharply cut mountains, flat gravel wadis, fans at their foot
- L2271 — 6''. countries after real places: dales, glens, meadows under rock walls, buttes and canyon plateaus
- L2275 — 6a. karst: dolines (sinkhole funnels pitting the limestone plateau) and poljes (large flat-floored
- L2310 — 6b. sand seas: dunes from ripples to big ridges in hot, dry, flat country
- L2323 — 7. sea cliffs: the land rises abruptly within a few blocks of the shoreline
- L2350 — 7b. low sandy coasts: barrier islands with tidal inlets, shallow lagoons behind them (Landes, Venice,
- L2377 — countries (v22, shapes in Countries)
- L2382 `countries(mx, mz, qx, qz, base, e, mesa)` — Blends the country the column lies in over the ordinary land; they share borders only where both are weak.
- L2416 `canyonRise(mx, mz, base, f)` — How far a canyon plateau was lifted: its rivers stayed where they were (#valley cuts the gorge).
- L2426 `tidalFlats(qx, qz, base, e, f)` — Estuaries and sheltered bays: sand that falls dry between winding channels.
- L2435 — lochs: long narrow lakes on the floors of the side glens (those with a river keep their river)
- L2440 `gatherLochs(mx0, mz0, mx1, mz1)`
- L2458 `lochSite(i, j, cell, dens)` — {map x, map z, half-length, half-width, cos, sin, level, depth, seed}, or empty.
- L2499 `dryGround(px, pz)` — Ground at a point after #aim, side valleys cut, without water.
- L2507 `lochs(mx, mz, e)` — In and out: fw, fk, fKeep.
- L2527 — desert ranges (v20)
- L2534 `hajar(mx, mz, qx, qz, base, e, f)` — The Hajar of Oman and the Emirates: a range rises straight out of the plain as a maze of knife-edged ridges...
- L2573 `peaks(x, z, seed)` — Pointed hills on a jittered grid of cell 1: how much nearer the closest point is than the next; 0 along the...
- L2585 `linearDunes(qx, qz)` — The long parallel dune ridges of the Wahiba and the Empty Quarter: along the wind, 10 to 26 blocks high, jo...
- L2593 — limestone massifs (v15)
- L2597 `massif(qx, qz, base, e, f)`
- L2615 — horns (v15)
- L2628 `gatherHorns(mx0, mz0, mx1, mz1)`
- L2646 `hornSite(i, j, cell)` — {map x, map z, radius in blocks, seed, summits, then per summit: dx, dz, height, shoulder height, radius, f...
- L2721 `nearRiver(mx, mz, blocks)`
- L2729 `horns(mx, mz, qx, qz)` — Height of the peaks above the country around them (blocks); adds their slope to the column's gradient.
- L2783 `crags(qx, qz, base, e, f)` — Crags of horn country: low cliff bands that start and die out along the slopes (streams fall over them in t...
- L2832 `islands(mx, mz)` — Stretches where a lowland river splits around islands, 0..1.
- L2837 `island(qx, qz, ux, uz, cellB, sd)` — Signed distance-like value of the river islands at a column (> 0 inside one): lenses drawn out along the cu...
- L2851 — landforms (v10)
- L2861 `shapeForms(mx, mz, qx, qz, base, e, sandy, mesa)` — Small landforms shaped into the terrain, each where its climate and rock allow it: granite tors on old upla...
- L2869 — inselbergs: steep-sided rock domes standing alone above old, dry shield plains (Uluru, Spitzkoppe)
- L2896 — granite tors: stacks of rounded blocks crowning old crystalline uplands (Dartmoor, Bohemia)
- L2921 — yardangs: streamlined ridges carved by the wind in soft rock, blunt upwind, tapering downwind
- L2949 — pingos: ice-cored mounds on flat permafrost plains, some with a collapsed crater
- L2969 — landslide scars: a bare scarp torn out of a steep wet slope and the debris lobe below it
- L2995 — the sea floor
- L3073 `seamountFloor(id, mx, mz)` — Depth of the smooth sea floor under a seamount's centre (cached per seamount).
- L3090 `iceSheet(idx, mx, mz, base, e)` — Ice sheets (Antarctica, Greenland): where even the warmest month stays below freezing, snow never melts awa...
- L3108 `surfaceForms(idx, mx, mz, base, e)`
- L3121 — coastal wetlands: salt marsh (temperate) and mangroves (tropics) on sheltered low shores
- L3141 — peat bogs: cool, wet, flat lowland hollows - moss, sedge, pools, a few stunted trees
- L3156 — desert ranges: bare rock, gravel in the wadis and on the fans, orange sand around them
- L3164 — countries: fields, moor, red sand; the woods between them keep the surface of their biome
- L3167 — wadis: the floors of desert valleys are dry sand and gravel beds
- L3169 — desert pavement (reg/serir): wind-swept gravel plains between the sand seas
- L3172 — patterned ground: frost-sorted polygons on flat tundra
- L3174 — fire: burned stands in forests with dry summers (Mediterranean, interior west, boreal)
- L3198 — windthrow: storm-felled patches in wet temperate and boreal forest, on exposed ground
- L3214 — avalanche tracks: treeless strips down the couloirs of snowy forested mountain slopes
- L3243 `mesaFactor(arid, fMesa, mtn)`
- L3251 `mesaShape(qx, qz, base, e, f)` — Mesa landscape: a flattened pediment plain, cap-rock tables and buttes (cliff + concave talus apron), and o...
- L3274 `dunes(qx, qz)` — Dune field height (blocks) at detail coords: transverse ridges across a slowly turning wind, asymmetric (ge...
- L3300 `crescents(u, v, L, H, dens, seed)` — Field of crescent dunes on a jittered grid (L = dune length along the wind, H = height): gentle windward ba...
- L3327 `coastBase(mx, mz)` — Macro elevation with rough coastlines: near the shoreline the macro surface is sampled through a domain war...
- L3356 `l1Grad(mx, mz)` — Analytic gradient of the bicubic L1 surface (no extra nodes needed beyond l1Bicubic's).
- L3375 `l0Grad(mx, mz)` — Gradient of the macro (L0) surface, central differences over +-128 blocks (smooth, any distance).
- L3385 `cubicDD(p0, p1, p2, p3, t)`
- L3392 `cubicD(p0, p1, p2, p3, t)`
- L3397 `shapeDetail(mx, mz, base, micro)` — Large-scale terrain shape (hills, valleys, mountains) above the L1 base; uses the geology in gf.
- L3413 — 1. eroded hills
- L3434 — 2. valley network (dry valleys / gullies / karst canyons), three scales
- L3454 — 3. player-scale undulation: smooth, a few blocks
- L3458 — 4. broad rolling + basins
- L3466 — 5. mountains: a valley system first, then the massifs between the valleys
- L3538 `gully(slot, mx, mz, ux, uz, L, seed, hard)` — Phasor stripe noise aligned with the downhill direction (u): stripes run downhill, so the result reads as g...
- L3580 `crease(v, w, uShape, karst)` — Valley cross-section from |noise|: 1 at the valley axis, 0 outside.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/Countries.java`
Shapes of the countries after real places: dales, glens, alpine meadows, red desert buttes, tidal flats; distance to rivers.
<!-- auto -->
- L17 class `Countries` — Shapes of the countries modelled on real places (worldgen 22): the Yorkshire Dales and the coast of Wales, ...
- L28 — what the last shape left for the surface pass
- L36 `Countries(m, hy, cell, hs, sMeander)`
- L42 — distance to the rivers
- L48 `room(mx, mz)` — Blocks to the nearest river (as straight lines between its nodes) or L1 lake, at most #FAR.
- L70 `nodeX(i, j)`
- L71 `nodeZ(i, j)`
- L73 `lines(ci, cj)`
- L89 — the Dales
- L91 `dales(x, z, base, e, room)` — ------------------------------------------------------------------ the Dales Broad, smooth green hills with...
- L112 — the Highlands
- L114 `glens(x, z, base, e, room)` — ------------------------------------------------------------------ the Highlands Deep U-shaped glens betwee...
- L136 `glen(x, z, room)` — 0 on the floor of a glen, 1 on the tops.
- L142 `side(x, z)` — The side glens run along the zero lines of this.
- L147 — the Alpstein
- L149 `alp(x, z, base, e, room)` — ------------------------------------------------------------------ the Alpstein Rolling meadows, then a woo...
- L173 — Monument Valley
- L175 `buttes(x, z, open)` — ------------------------------------------------------------------ Monument Valley What a butte adds to the...
- L220 `cone(d, high, wide)` — Rubble at the foot of a wall: concave, a third as steep at its edge as at the top, with thin beds showing t...
- L226 — tidal flats
- L228 `flats(x, z)` — ------------------------------------------------------------------ tidal flats Height of the sand in a shel...
- L234 `sheltered(x, z)` — Where bays are sheltered enough for #flats, 0..1.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/ErosionField.java`
Fine-grid hydraulic erosion. The land is cut into 512-block tiles; each tile (plus a 64-block margin) samples the dry terrain on a 4-block grid and runs a deterministic water-droplet erosion simulation (Beyer 2015): drops follow the slope, pick up sediment where they speed up and drop it where they slow down.
<!-- auto -->
- L17 class `ErosionField` — Fine-grid hydraulic erosion.
- L32 `ErosionField(model)`
- L44 `delta(gx, gz)` — Height delta (blocks) at a game position; 0 where no erosion applies.
- L47 class `Cursor` — Per-sampler memory of the last tiles used (columns come in runs).
- L52 `delta(gx, gz, cur)`
- L73 `bilinear(a, x, z)`
- L83 class `Tile` — A tile and, while it is being built, the shared state of its build.
- L95 `tile(tx, tz)` — The tile, built on first use.
- L133 `evict()` — Make room: drop the quarter of the tiles that has not been used for longest.
- L141 — simulation
- L142 `sample(t, tx, tz, part)` — ------------------------------------------------------------------ simulation
- L167 `erode(h, strength, tx, tz)`
- L204 `simulate(h, strength, seed)` — Droplet hydraulic erosion on a height grid (blocks), cells CELL blocks apart.
- L268 `brush(h, k, amt, sed)` — Takes amt off the cells within RADIUS of k, weighted by distance (row by row, the order counts: these are f...
- L277 `take(h, k, w, sed)`
- L283 `deposit(h, k, fx, fz, amt)`
- L291 `clear()` — Drop all cached tiles (settings change).
- L294 `smooth(v)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/Geology.java`
Slowly varying geological / climatic fields shared by the terrain sampler and the map preview: tectonic setting (arc, craton age, rift), climate, hill regions, lithology (karst limestone), rock hardness, sea-cliff and mesa tendencies. Thread-safe (stateless apart from seeds).
<!-- auto -->
- L11 class `Geology` — Slowly varying geological / climatic fields shared by the terrain sampler and the map preview: tectonic set...
- L24 `Geology(l0)`
- L38 `sample(mx, mz, out, o)`
- L64 `hajarOf(mx, mz, seaT, hum)` — Desert range country 0..1 (the Hajar mountains of Oman and the Emirates): about two thirds of the hot deser...
- L74 `isles(mx, mz, out, o)` — Three countries of cool, wet land, side by side in regions of their own: the Dales where it is mild, the Hi...
- L87 `hajarRange(mx, mz)` — The ranges inside that country: 1 on the line of a range, falling to 0 a few thousand blocks beside it.
- L96 `hornOf(mx, mz, seaT, hum, arc, rift)` — Horn country 0..1: cool, wet, once glaciated land where stocks of hard rock were left standing as lone peak...
- L102 `horn(mx, mz)`
- L107 `karstOf(lith, arc)` — Karst (limestone tables cut by gorges), 0..1.
- L112 `mesaOf(arid, fMesa)` — Mesa (cap-rock table) province, 0..1: distinct arid regions only.
- L116 `karst(mx, mz)`
- L121 `landform(mx, mz, e, tmp)` — Dominant landform at a map point (macro elevation e above sea, blocks).
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/HydroL1.java`
Sparse L1 hydrology: river cells (with receiver direction, width and water level) and lakes. Cell index = j * w + i on the L1 grid (cellSize blocks, map coordinates).
<!-- auto -->
- L7 class `HydroL1` — Sparse L1 hydrology: river cells (with receiver direction, width and water level) and lakes.
- L21 `HydroL1(cellSize, w, h, rivers, lakeCells, la...)`
- L28 `pack(level, dir, width)`
- L32 `level(packed)`
- L33 `dir(packed)`
- L34 `width(packed)`
- L36 `river(i, j)`
- L43 `incision(i, j)` — Incision at L1 node (i,j), 0 outside the grid.
- L48 `lake(i, j)`
- L54 `contentHash()`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/IntIntMap.java`
Open-addressing int->int hash map (keys >= 0). Read-only use after build is thread-safe.
<!-- auto -->
- L6 class `IntIntMap` — Open-addressing int->int hash map (keys >= 0).
- L11 `IntIntMap(expected)`
- L19 `slot(k)`
- L24 `put(k, v)`
- L34 `get(k, def)` — Value or def when absent.
- L44 `contains(k)`
- L46 `hasExact(k)`
- L56 `size()`
- L58 `grow()`
- L69 `sortedEntries()` — Entries in key order (deterministic serialisation).
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/MacroL0.java`
Compact L0 macro layers (one value per cellSize x cellSize blocks), in MAP coordinates. Immutable after construction; all samplers are thread-safe and allocation-free.
<!-- auto -->
- L11 class `MacroL0` — Compact L0 macro layers (one value per cellSize x cellSize blocks), in MAP coordinates.
- L29 `MacroL0(settings, cellSize, w, h, elev, tSea,...)`
- L36 `clampX(x)`
- L37 `clampZ(z)`
- L40 `elevAt(i, j)` — Elevation at cell (i,j), extrapolated outside the map as abyssal ocean.
- L46 `elevation(x, z)` — Bicubic (Catmull-Rom) elevation at map block coordinates.
- L67 `elevations(x, za, zb, out)` — #elevation at (x, za) and (x, zb), sharing the interpolation along x where both lie in one cell.
- L82 `bytes(f, x, z)`
- L92 `shorts(f, scale, x, z)`
- L103 interface `CellValue` — Generic bilinear sampler over a per-cell accessor.
- L105 `bilinear(f, x, z)`
- L116 `latitude(z)` — Latitude in degrees (+90 = north = map z 0).
- L121 `seaTemperature(x, z)` — Sea-level temperature (degC), with polar extrapolation outside the map.
- L126 `temperature(x, z, heightAboveSea)` — Temperature (degC) at a given height above sea level (blocks): lapse 6.5 K/km at 8 m/block.
- L132 `humidity(x, z)`
- L133 `geothermal(x, z)`
- L134 `arc(x, z)`
- L135 `craton(x, z)`
- L136 `rift(x, z)`
- L137 `crust(x, z)`
- L151 `lowland(x, z)` — How high the low land around lies (mean of the lower third within 8,000 game blocks), blocks above the sea,...
- L163 `buildLow()`
- L196 `continentality(x, z)` — Continentality 0 (open ocean, small islands, windward coasts) ..
- L209 `buildCont()`
- L238 `warmestMonth(x, z, t)` — Mean temperature of the warmest month (degC) for an annual mean t: half the annual swing grows with latitud...
- L247 `seasonalSwing(x, z)` — How far (degC) the seasons move the temperature from its yearly mean: up by this on the north's warmest day...
- L252 `temperature(x, z, heightAboveSea, dayTime)` — Temperature (degC) at a height on a date, without day and night.
- L260 `treeline(x, z, t)` — Climatic tree cover factor 0..1 at annual mean temperature t: trees need a warmest month of about 10 degC (...
- L265 `datum(x, z)` — Datum (blocks above sea level, unquantised).
- L267 `contentHash()`
- L275 `mixArr(hsh, a)`
- L280 `mixArr(hsh, a)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/PlanetView.java`
Paints the ground of the planet as seen from the End, straight down over the spawn, relief shaded by the End's low sun.
<!-- auto -->
- L11 class `PlanetView` — The planet's ground as an eye high above the world's spawn sees it, looking straight down: for the Earth be...
- L13 record `View` — @param size places across; away: from the planet's middle, in its radii; half: angle from the middle to the...
- L15 `hash()` — A number for file names: another view is another picture.
- L23 record `Picture` — @param rgba four bytes a place: colour (sRGB), then 255 where water mirrors the sun.
- L26 interface `Painter` — Who knows what really grows and lies on the ground; one for each thread.
- L43 `PlanetView(model, view, threads, painters)`
- L58 `paint(model, view, threads)` — Takes seconds: run it in the background.
- L61 `paint(model, view, threads, painters)` — painters: null paints by the climate alone.
- L64 `under(angle, away)` — Angle on the globe under a direction this far from straight down; NaN past the limb.
- L71 class `Hand`
- L78 class `Grid` — Colour and height of the ground on a grid of the map around the middle.
- L86 `Grid(level)`
- L104 `far(x, z)` — Angle on the globe from the middle to a place of the map.
- L109 `sample(inner)`
- L136 `paint()`
- L161 `mean(x, z, c)` — Painted land around a place, itself for a quarter: single places of sand or leaves would be specks.
- L175 `height(x, z)` — Mean of a small square, so that valleys as fine as the grid are no ripples.
- L181 `broad(x, z)`
- L189 `relief(x, z, mx, mz)` — Light on the slope against light on level ground.
- L205 `pack(c)`
- L206 `root(ten)`
- L207 `smooth(a, b, x)`
- L208 `mix(c, r, g, b, t)`
- L213 `ground(x, z, up, water, c)` — What a place is made of, from warmth, damp, height and depth; true for open water.
- L221 `guess(x, z, up, water, c)`
- L245 `rough(x, z)` — About -0.5 to 0.5, from 50,000 blocks down to 1,500.
- L251 `value(x, z, seed)`
- L259 `corner(i, j, seed)`
- L265 `paint()`
- L274 `run(n, ()`
- L287 `srgb(c)`
- L289 `look(grids, x, y, sum)`
- L304 `take(g, mx, mz, part, sum)`
- L315 interface `Work`
- L318 `run(n, own, work)` — 0 to n - 1 shared out among the threads, each with something of its own.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/PlantSeason.java`
Yellow, orange and grey of plants from the temperature of a place, and how they are mixed into a plant's own colour.
<!-- auto -->
- L11 record `PlantSeason` — What the season does to the colour of plants at one place, each 0 to 1: yellow of a hot summer, orange of a...
- L15 enum `Kind` — AUTUMN: trees that turn.
- L25 `of(mean, signedSwing, dayTime)` — @param mean        yearly mean temperature there (degC), with its height @param signedSwing MacroL0#seasona...
- L28 `of(mean, signedSwing, wave, trend)` — For many places on one date: Calendar#wave and Calendar#trend worked out once.
- L45 `grid(mean, swing, dayTime, x0, z0, step, a...)` — Many places at once, for far land: yellow, orange, grey, 0 for each point as bytes, x first, then z, then t...
- L63 `mix(rgb, kind, autumn, s, vary)` — A plant's own tint, moved towards the season: it keeps its brightness and part of its hue, so kinds and bio...
- L79 `light(c)`
- L80 `light(r, g, b)`
- L81 `code(v)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/RainCells.java`
Rain and storm per cell of 64 x 64 blocks, asked of the weather once in 10 s; any thread.
<!-- auto -->
- L9 class `RainCells` — Rain and storm of each cell of 64 x 64 blocks as the weather says them for its middle, asked once in #RENEW...
- L14 record `Cell`
- L19 `RainCells(weather)`
- L22 `rain(blockX, blockZ, seconds)` — How hard it rains or snows at a block, 0 to 1.
- L25 `storm(blockX, blockZ, seconds)` — How much of a thunderstorm stands over a block, 0 to 1.
- L27 `cell(blockX, blockZ, seconds)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/Sea.java`
The sea of a planet: how strong its waves are by place and time, from the wind of the last ten minutes, and how high they may get over a depth.
<!-- auto -->
- L4 class `Sea` — How high the waves of a planet's sea are at a place and time: Waves with the wind of Weather and the depth ...
- L12 `held(s)`
- L20 `Sea(model, weather, highest)` — highest: the world's own limit (GeoSettings.highestWaves), blocks.
- L28 `strengths(slot, shift, px, pz, out, from)` — At place (px, pz) * PLACE and moment slot * SLOT of the waves' clock; shift: the weather's clock less that ...
- L44 `rough(storm, instability)` — From how many directions the wind blows, 0 to 1.
- L47 `limit(x, z)` — How high waves may get at a place of the planet, trough to crest; what stands in the water there is not kno...
- L50 `limit(depth)` — The same over so many blocks of water.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/SeaField.java`
The sea of one level at a moment: keeps the wave strengths of the places around, blends them, gives height and slope at a point.
<!-- auto -->
- L10 class `SeaField` — The surface of a sea for whoever asks for many points of one moment: keeps how high the trains are at the p...
- L15 class `Place`
- L26 `SeaField(sea)`
- L29 `moment(seconds, shift)` — The moment of all questions from now on: the waves' clock, and what the weather's clock is ahead of it.
- L37 `place(x, z)`
- L55 `surface(x, z, limit, out)`
- L58 `surface(x, z, limit, later, out)` — Height over the flat sea and how steep it is along x and z, where waves may get as high as limit; later: so...
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/SectionColours.java`
What each chunk section's plants were last built with, and which must be built again when the season moves on.
<!-- auto -->
- L7 class `SectionColours` — The colours (yellow, orange, grey as bytes) each chunk section was last built with.
- L18 `reset()`
- L21 `change(finished)` — The date moves on.
- L24 `look(key, before, now, tick)` — True if the section must be built again.
- L39 `again(tick)` — A section to mark once more by now, or NONE.
- L41 `forget(key)`
- L43 `differs(a, b)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/SpawnFinder.java`
Picks a default spawn: temperate, moderately humid lowland, far from the coast, near the map centre.
<!-- auto -->
- L4 class `SpawnFinder` — Picks a default spawn: temperate, moderately humid lowland, far from the coast, near the map centre.
- L5 `SpawnFinder()`
- L7 `autoSpawn(m)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/StreamField.java`
Small mountain streams: springs, courses to the nearest river or lake or into a tarn (docs/files/ColumnSampler.md).
<!-- auto -->
- L15 class `StreamField` — Small mountain streams: springs in wet, hilly country whose water runs down the real terrain to the nearest...
- L28 class `Course` — Where a stream goes, roughly: traced on the land before erosion, which is cheap.
- L33 `Course(i, j)`
- L38 `near(x0, z0, x1, z1)` — Whether the stream may come near these blocks.
- L47 class `Stream` — From spring to mouth: points in game blocks, water level (blocks above the sea) and half-width at each.
- L52 `Stream(n)`
- L56 `stream(c)` — The stream of a course, on the eroded ground.
- L61 `follow(c)`
- L74 record `Path`
- L76 class `Tile`
- L84 `StreamField(model)`
- L91 `key(a, b)`
- L94 `course(ci, cj)` — The course from the spring of a cell, Course#NONE if it has none.
- L105 `traced()` — Cells whose spring has been looked for (tests).
- L107 `tile(ti, tj)`
- L129 class `View` — the last tile looked at, per trace
- L132 `look(i, j)`
- L143 `closed(i, j)`
- L144 `y(i, j)`
- L145 `end(i, j)`
- L146 `dist(i, j)`
- L151 `trace(ci, cj)`
- L180 `run(v, si, sj)` — Downhill from a spring to water or into a closed hollow; null if that is no mountain stream.
- L210 class `Front` — Places reached so far, by number in the order they were found; the open ones as a heap by height, then number.
- L215 `clear()`
- L218 `see(pi, pj)` — False if it is known already.
- L234 `slot(i, j, mask)`
- L237 `open(height, parent)` — Opens the place seen last.
- L243 `lowest()`
- L253 `before(a, b)`
- L257 `spill(v, i0, j0, y0, pi, pj, len)` — Out of a hollow: the lowest way to lower ground or water.
- L282 `shape(v, p)`
- L326 `cut(a)` — Cuts the corners of a line (one coordinate of it), the ends stay.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/WaterBody.java`
What is in the water of a place, 0 to 1 each: earth, small plants, peat; from climate, height and weather. Called by `Weather`.
<!-- auto -->
- L7 class `WaterBody` — What is in the water of a place, wherever there is some: a pure function of climate, height and weather, so...
- L8 `WaterBody()`
- L14 `of(humid, mean, height, land, rain, wind...)` — Writes dirt, plants and peat, 0 to 1 each.
- L29 `step(a, b, x)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/Waves.java`
64 wave trains from the seed: directions, speeds, strength by wind, height at a point (docs/files/Sea.md).
<!-- auto -->
- L9 class `Waves` — The sea's waves: a fixed set of trains from the seed, each with its length, direction and start.
- L27 `Waves(seed)`
- L43 `limit(depth)` — How high waves may get, trough to crest, over that many blocks of water.
- L49 `strengths(windX, windZ, rough, out, from)` — Writes how high each train is, blocks above the middle: the sea that a wind of that speed (blocks a second,...
- L65 `height(x, z, seconds, strong, from, limit)` — Height of the sea at x, z over its flat level at a time, blocks.
- L72 `surface(x, z, seconds, strong, from, limit, out)` — The same with how steep the surface is: out gets the height and how much it rises a block along x and z.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/Weather.java`
The state of the air (22 values) at any place and time, a pure function. Doc: `Weather.md`.
<!-- auto -->
- L10 class `Weather` — The state of the air at any place and time: a pure function of the planet (its seed) and the clock, so the ...
- L48 `Weather(model)`
- L55 `seconds(dayTime)` — The weather's clock: real seconds at the world's normal pace since its day 0.
- L58 class `Line` — What all places on one line from west to east share at one time, and the river cells last looked up: neighb...
- L65 `Line(gz, seconds)`
- L96 `cell(hy, i, j)` — Share of lake and wide river in a cell of the grid of rivers.
- L106 `fresh(x, z)` — The same at a place on the map, smooth between the cells.
- L117 `at(gx, gz, seconds, out, from)` — Writes #VALUES numbers from out[from] on.
- L120 `fill(seconds, x0, z0, step, across, out)` — The same for a square of across x across places, step blocks apart, row by row from (x0, z0) on: cheaper th...
- L125 `row(seconds, x0, gz, step, across, out, from)` — One such row.
- L130 `at(line, gx, out, from)`
- L216 `aloft(line, climate, gx, gz, storm)`
- L221 `clamp(x)`
- L222 `clamp01(x)`
- L223 `smoothstep(a, b, x)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/WeatherPattern.java`
Drifting weather systems and cells from two noise maps; `rank` spreads them evenly.
<!-- auto -->
- L9 class `WeatherPattern` — Where weather systems and shower cells stand at a time: two tileable noise maps from the seed, carried by t...
- L20 `WeatherPattern(worldSeed)`
- L35 `blend(systems, cells)`
- L38 `systems(x, z, windX, windZ, seconds)` — Weather systems, 0 (settled) to 1 (the middle of a low).
- L41 `cells(x, z, windX, windZ, seconds)` — Cells within them, 0 to 1; a little faster than the systems.
- L44 `systems(windX, windZ, seconds)` — The same for many places with one wind at one time.
- L45 `cells(windX, windZ, seconds)`
- L48 `rank(systems, cells)` — Both together, evenly spread: a share p of all places and times lies below p.
- L59 `stretch(sumOfTwo)` — The mean of two maps is flatter than one: contrast restored.
- L62 class `Phase` — Per-time constants of the drifting layers (age, weight, offsets of both generations of the 4 layers).
- L65 `Phase(seconds)`
- L72 `phase(seconds)`
- L99 class `Drift` — A noise map drifting with the wind, used twice.
- L103 `Drift(map, u, v, p, period, layer)`
- L116 `at(x, z)`
- L127 `lookup(m, x, z)`
- L142 `noiseMap(seed, baseCells)` — Tileable fractal value noise, N x N, with values spread evenly over 0..1 (rank-equalised), so a threshold o...
- L165 `lattice(seed, oct, i, j)`
- L169 `clamp01(x)`
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/model/WorldModel.java`
The complete, immutable macro model of a world (L0 + L1 hydrology). Thread-safe.
<!-- auto -->
- L8 class `WorldModel` — The complete, immutable macro model of a world (L0 + L1 hydrology).
- L16 interface `SandMask` — Where sand seas (dunes) may form: 0..1 at a map point.
- L21 `erosion()` — Fine-grid hydraulic erosion (lazy, cached tiles).
- L29 `streams()` — Small mountain streams (lazy, cached).
- L35 `WorldModel(settings, l0, hydro)`
- L50 `build(s, p)`
- L58 `toMapX(gameX)` — Game block -> map units (horizontal compression GeoSettings#horizontalScale(); spawn = game 0,0).
- L59 `toMapZ(gameZ)`
- L60 `toGameX(mapX)`
- L61 `toGameZ(mapZ)`
- L63 `hScale()` — Map units per game block = compression x world scale.
- L65 `contentHash()`
<!-- /auto -->

## `core/src/main/java/com/geoforge/core/ore/` — Ore richness by geology.

### `core/src/main/java/com/geoforge/core/ore/OreProvinces.java`
Geological ore richness: multiplier on vanilla ore attempts for a column, by ore category. richness = max(FLOOR, province(0.3..4) * district(1, or 5..10 in rare districts) * strength). Pure function of (seed, category, x, z) in map coordinates: deterministic and thread-safe.
<!-- auto -->
- L12 class `OreProvinces` — Geological ore richness: multiplier on vanilla ore attempts for a column, by ore category.
- L13 enum `Category`
- L20 `OreProvinces()`
- L22 `categorize(blockPath)`
- L36 `province(m, c, x, z)` — Province factor in [0.3, 4] from tectonic setting.
- L55 `district(seed, c, x, z)` — District factor: 1 almost everywhere, 5..10 at the centre of rare districts (~1-2 km radius).
- L72 `richness(m, c, x, z, strength)`
- L78 `deepBonus(blocksBelowDatum)` — Deep bonus applied by distance below the local datum: 1 at datum, up to 1.5 by 600 blocks below.
<!-- /auto -->

## `core/src/main/java/com/geoforge/core/sim/` — **Simulation that builds the model:** L0 plates/erosion/climate, L1 hydrology, priority flood.

### `core/src/main/java/com/geoforge/core/sim/Continents.java`
Lays out the 5 to 7 continents, their peninsulas and island groups (docs/files/L0Sim-and-Hydrology.md).
<!-- auto -->
- L12 class `Continents` — Where the continents are: 5 to 7 landmasses with Earth's spread of sizes, each a bent chain of lobes that t...
- L25 `Continents(seed, width, height, landFraction, polar)`
- L111 `lobe(n, c, x, z, r, angle, stretch)`
- L117 `at(x, z, scale, tmp)` — About 1 in the heart of a continent, 0 at its coast, #DEEP in the open ocean.
- L145 `count()`
- L148 `join(a, b, k)` — The larger of the two, rounded over k where they are close.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/sim/Hydrology.java`
L1 hydrology: priority-flood depression filling, lakes at spill level, flow accumulation x runoff, endorheic basins (evaporation > inflow -> salt lake / salt flat), rivers from a discharge threshold below the permanent snow line, width from discharge (hydraulic geometry).
<!-- auto -->
- L17 class `Hydrology` — L1 hydrology: priority-flood depression filling, lakes at spill level, flow accumulation x runoff, endorhei...
- L21 `run(l0, progress)`
- L37 — drainage incision: route water over the raw surface, then cut each cell down in proportion to the area
- L83 — lake budget. Real depressions are rarely brim-full: a lake only grows until evaporation from its surface
- L270 `lakeCap(seed, cells, hum, density)`
- L282 `evapRate(l0, x, z, elev)` — Evaporation from an open water surface per L1 cell, in the same units as #runoff.
- L288 class `Lakes`
- L292 `Lakes(n)`
- L294 `cellsByLake(n)`
- L307 `findLakes(l0, pf, e1, w, h, cs, minDepthKey)` — Connected depression cells deeper than the threshold, grouped into lakes at their spill level.
- L350 `inflow(l0, pf, lk, acc, w, h, cs)` — Flow accumulation (runoff) and the inflow into each lake from outside it.
- L367 `localMin(e, w, h, r)` — Minimum over a (2r+1)^2 window (separable, van Herk / Gil-Werman: O(n) per pass).
- L377 `minLine(src, dst, off, stride, len, r, win)`
- L395 `rangeMin(src, off, stride, lo, hi)`
- L401 `runoff(l0, x, z)`
- L405 `runoffRow(l0, rdir, acc, w, cs, j)`
- L413 class `IntArr`
- L416 `add(v)`
- L417 `get(i)`
- L418 `toArray()`
- L422 `sea(key, w, h, cs)` — The sea on the L1 grid.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/sim/L0Sim.java`
L0 macro simulation: plates -> crust/uplift -> stream-power erosion -> sea level -> climate -> datum/provinces. Deterministic: per-cell work may run in parallel (each cell written by exactly one task, no reductions); all order-dependent steps run sequentially.
<!-- auto -->
- L17 class `L0Sim` — L0 macro simulation: plates -> crust/uplift -> stream-power erosion -> sea level -> climate -> datum/provin...
- L18 interface `Progress`
- L38 class `Plate`
- L47 `L0Sim(s, cellSize, progress)`
- L58 `par(count, body)`
- L62 `cx(i)`
- L63 `cz(j)`
- L65 `run()`
- L82 — plates
- L83 `plates()` — ------------------------------------------------------------------ plates
- L132 `par(h, {)`
- L195 — crust + boundary uplift
- L196 `crustAndUplift()` — ------------------------------------------------------------------ crust + boundary uplift
- L220 `par(h, {)`
- L272 `par(h, {)`
- L369 — hotspots, cratons, old ranges, detail
- L370 `hotspotsAndOldRanges()` — ------------------------------------------------------------------ hotspots, cratons, old ranges, detail
- L377 `par(h, {)`
- L417 `plateBias(p)`
- L424 `featureScale()`
- L427 `superGauss(d, w)` — Flat-topped bell: ~1 across the core, then a steep front (exp(-|d/w|^3)).
- L432 `stamp(bx, bz, radius, amp, geo)`
- L449 — erosion
- L450 `erode()` — ------------------------------------------------------------------ erosion
- L529 `enclosedSeas(ocean, w, h, wet, deepCell, big)` — Cells at or below sea level connected (4-way) to the map border.
- L549 `oceanMask(w, h, e)`
- L553 `oceanMask(w, h, wet)`
- L577 `seaLevel()` — Sea level: the land share is counted outside the polar ice caps (latitudes above ~70 degrees), so a world w...
- L585 `percentileLevel(e, landFraction)` — Elevation t such that the fraction of cells with elev > t equals landFraction (1/8-block histogram).
- L599 — climate
- L600 `climate()` — ------------------------------------------------------------------ climate
- L625 `par(h, {)`
- L640 `par(h, {)`
- L646 `par(w, {)` — meridional transport (fronts, monsoon surges): without it each row only sees its own coast and the climate ...
- L654 `par(h, {)`
- L658 `par(h, {)`
- L680 `par(h, {)`
- L692 `latPrecip(absLat)`
- L705 `sweepLine(start, stride, len, out)` — One-directional moisture transport along a line of cells (start index, index stride, length); result = prec...
- L733 `boxBlur(a, r)`
- L735 `par(h, {)`
- L745 `par(w, {)`
- L757 — datum + pack
- L758 `pack()` — ------------------------------------------------------------------ datum + pack
- L771 `par(h, {)`
- L793 `precipitation()` — Debug access to the raw precipitation layer.
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/sim/PriorityFlood.java`
Priority-Flood (Barnes, Lehman, Mulla 2014, 'Improved' variant with a FIFO pit queue) on an 8-connected grid with integer keys (fixed-point elevation). Bucket queue (O(n)), FIFO within a bucket, so the result is fully deterministic.
<!-- auto -->
- L10 class `PriorityFlood` — Priority-Flood (Barnes, Lehman, Mulla 2014, 'Improved' variant with a FIFO pit queue) on an 8-connected gri...
- L21 `PriorityFlood(w, h, order, rcvDir, fill)`
- L25 `receiver(i)`
- L31 interface `OutletTest`
- L37 `run(w, h, key, outlet)` — @param key   fixed-point elevation per cell (not modified) @param outlet which cells drain freely (map bord...
- L42 `run(w, h, key, outlet, inPlace)` — @param inPlace if true, key is overwritten with the filled keys (saves memory).
<!-- /auto -->

### `core/src/main/java/com/geoforge/core/sim/TerrainFunctions.java`
Pure functions shared by the L1 simulation and the runtime sampler (must stay identical).
<!-- auto -->
- L8 class `TerrainFunctions` — Pure functions shared by the L1 simulation and the runtime sampler (must stay identical).
- L9 `TerrainFunctions()`
- L14 `l1Cell(s)` — L1 (hydrology) cell size in map units: constant in game blocks, so it grows with the world scale.
- L17 `l1Elevation(l0, seed, i, j)` — L1 node elevation (blocks above sea) at L1 node (i,j) whose centre is ((i+0.5)*cell, (j+0.5)*cell).
- L39 `creaseL1(n, w)`
<!-- /auto -->

## `core/src/test/java/com/geoforge/core/` — Determinism golden-hash test.

### `core/src/test/java/com/geoforge/core/AirPhysicsTest.java`
Dew point, humidity, the day's curve.
<!-- auto -->
- L8 class `AirPhysicsTest`
- L10 `dew()`
- L18 `day()` — The same curve as Equilibrium's: 4 degC, up to 9 more in dry air.
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/CalendarTest.java`
Dates (negative ones too), the southern half year, the seasonal temperature and the equator.
<!-- auto -->
- L13 class `CalendarTest`
- L15 `dates()`
- L23 `seasons()`
- L34 `theYearsWave()`
- L43 `swingOnThePlanet()`
- L59 `lengthOfADay()`
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/DeterminismTest.java`
Golden-hash regression: the macro model and sampled terrain must be bit-identical across runs and machines. If an intentional algorithm change alters these hashes, bump GeoSettings.WORLDGEN_VERSION and update GOLDEN_*.
<!-- auto -->
- L13 class `DeterminismTest` — Golden-hash regression: the macro model and sampled terrain must be bit-identical across runs and machines.
- L17 `small()`
- L23 `model()` — The small world, built once for all tests that only read it.
- L25 `columnHash(m)`
- L42 `repeatableAndGolden()`
- L55 `dayLength()` — A day of 24000 steps lasts exactly as many minutes as set, and its length changes nothing in the world.
- L66 `bordersMatchNeighbours()` — The border heights a chunk uses for its slope, snow and scree rules are the ones its neighbour generates.
- L103 `theSeaHasNoDryShafts()` — Big rivers run on under the sea; a cut-off loop there may not push the sea aside (dry shafts down to the se...
- L120 `hornCountry()` — Horn country and its peaks (v15): present, the same on every run, and the same whatever grid samples them.
- L146 `settingsHashStable()`
- L153 `highestWavesSetting()` — The sea's waves change nothing in the terrain, and every change of another setting passes them on.
- L163 `localWeatherSetting()` — Seasons are on by default, change nothing in the terrain, and are passed on by every change of another sett...
- L173 `seasonsSetting()`
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/HugeMethodTest.java`
Fails when a method of `core` is close to 8000 bytes of bytecode (Java would never compile it, only interpret it).
<!-- auto -->
- L16 class `HugeMethodTest` — HotSpot never compiles a method of more than 8000 bytes of bytecode; ColumnSampler.column once ran in the i...
- L18 `everyMethodCanBeCompiled()`
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/PlantSeasonTest.java`
Plant colours for example climates, no jumps through the year, kinds stay different when mixed.
<!-- auto -->
- L10 class `PlantSeasonTest`
- L11 `at(mean, swing, day)`
- L12 `near(a, b, by)`
- L15 `check(mean, swing, day, yellow, orange, grey)`
- L20 `climates()`
- L31 `noJumps()`
- L37 `mixing()`
- L54 `light(c)`
- L57 `aGridIsTheSameAsItsPoints()`
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/SectionColoursTest.java`
Refresh bookkeeping: interrupted passes, sections seen for the first time.
<!-- auto -->
- L9 class `SectionColoursTest` — Which built sections must be built again when the season moves on.
- L12 `onlyWhatChangedEnoughToBeSeen()`
- L15 `assertTrue(s.look(1, 100, SectionColours.SEEN, 0)`
- L19 `aSectionNeverLookedAtIsBuiltAgainAfterAnInterruptedPass()`
- L22 `assertTrue(s.look(7, 200, 200, 0)`
- L27 `assertFalse(s.look(9, 200, 200, 0)`
- L30 `firstSeenIsMarkedTwice()`
- L37 `assertTrue(s.look(3, 200, 100, 2000)`
- L41 `forgotten()`
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/TrigTest.java`
Trig against StrictMath, bit by bit.
<!-- auto -->
- L11 class `TrigTest` — The world hangs on these: every bit must be the one of StrictMath.
- L12 `same(x)`
- L18 `sameBitsAsStrictMath()`
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/WavesTest.java`
Waves: heights by wind, never above the limit, same for the same seed, cost of a point.
<!-- auto -->
- L11 class `WavesTest` — The heights the user asked for, never more than the water allows, the same for everybody.
- L12 `strong(w, wind)`
- L19 `highest(wind, limit)` — Highest wave at one place in eight hours, trough to the next crest; middle of several seeds.
- L37 `asHighAsTheWindSays()`
- L46 `neverMoreThanTheWaterAllows()`
- L59 `theSameTwiceAndNeverJumps()`
- L72 `asSteepAsItIs()`
- L92 `calmAroundWhatIsBuilt()` — All of the sea is 15 high, but one chunk: a full sea again 24 blocks beside it, no step on the way, and no ...
- L118 `aWholeAreaFollows()` — Asked for a whole area, which looks at little where all is at rest: the same as cell by cell, also after so...
- L144 `cheapEnoughForAServer()`
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/WeatherPatternTest.java`
Patterns are evenly spread, smooth, the same everywhere.
<!-- auto -->
- L11 class `WeatherPatternTest`
- L16 `ranksAreEven()` — A share p of all places and times lies below p.
- L30 `smooth()`
- L45 `at(which, x, z, t)`
- L48 `sameEverywhere()`
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/WeatherTest.java`
Rain only under a closed deck, shares by climate, no jumps in time or place, speed.
<!-- auto -->
- L16 class `WeatherTest` — The conditions follow the climate, never rain from open sky, and never jump.
- L23 `build()`
- L36 `place(r, land)` — A random place of the planet, in game blocks; land only when asked.
- L42 `climateHumidity(p)`
- L43 `at(p, seconds)`
- L47 `rainCellsSayWhatTheWeatherSays()` — The game asks by the block and often: a cell answers for all its blocks, for a while, with what the weather...
- L69 `waterByPlace()` — Clear far out, green and brown by climate on land; no sudden change (smoothInPlace and smoothInTime have th...
- L90 `rainOnlyUnderClosedDeck()`
- L105 `mountainsStandAboveTheLowland()` — Clouds hang over the low land: of the highest hundredth of the land nearly all stands well above it, wide p...
- L119 `sharesByClimate()`
- L147 `skyByClimate()` — How much of the sky is covered, as Halcyon's CloudModel makes it of these numbers: layers by the humidity u...
- L175 `step(a, b, x)`
- L179 `foggyMornings()` — Halcyon makes fog where hollows are colder than the dew point and the ground is not dry, and steam where wa...
- L202 `forest(v)` — As Halcyon's FogModel: change both.
- L206 `foggyForests()` — Between plants the air is dampest in the evening and before sunrise: a warm, wet forest is hardly ever with...
- L237 `stormsNeedHeatAndDamp()`
- L250 `gale(v)`
- L253 `thunderOnlyInTheWorstStormsAtSea()`
- L275 `smoothInTime()`
- L292 `smoothInPlace()`
- L305 `widest(a, b, most)`
- L311 `windwardIsWetter()` — The same climate humidity on both sides of the ridge line, so only the wind's side counts.
- L334 `height(x, z)`
- L337 `seaBreeze()`
- L355 `nightsAreDamp()`
- L370 `offTheMap()`
- L380 `sameEverywhere()`
- L391 `clock()` — One second of a day of 24 minutes is 16.7 steps of the day time; longer days take more seconds for the same...
- L396 `speed()`
- L418 `theSeaUnderABoatNeverJumps()` — What floats asks com.geoforge.core.model.SeaField: no jump where two places or two moments of the weather m...
<!-- /auto -->

## `core/src/test/java/com/geoforge/core/model/`

### `core/src/test/java/com/geoforge/core/model/PlanetViewTest.java`
The planet's picture: geometry of the limb, same picture on any number of threads, there and back from the disk.
<!-- auto -->
- L14 class `PlanetViewTest` — The planet as the End sees it.
- L16 `view(size, sunEast)`
- L22 `theEyeSeesAQuarterOfTheWayToThePole()`
- L31 `sameWorldSamePictureAndFile(dir)`
<!-- /auto -->

### `core/src/test/java/com/geoforge/core/model/SiteCheckTest.java`
Judging a village site traces no mountain streams.
<!-- auto -->
- L11 class `SiteCheckTest` — Roads judge hundreds of village sites, kilometres apart, before the first chunk of a new area: each must st...
- L13 `judgingASiteTracesNoStreams()`
<!-- /auto -->

## `mod/`

### `mod/build.gradle`
Root build: Java 21 toolchain/compile settings shared by `core` and `mod`.

## `mod/src/client/java/com/geoforge/mod/client/` — Client side: entrypoint, screens, model access, Halcyon bridge.

### `mod/src/client/java/com/geoforge/mod/client/GeoClientModel.java`
The current Geoforge world's planet model on the client (overworld only, null until ready); used by the Halcyon terrain bridge.
<!-- auto -->
- L13 class `GeoClientModel` — The planet model of the Geoforge world the client is in (overworld only), for renderer bridges such as Halc...
- L14 `GeoClientModel()`
- L16 `current()`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/GeoforgeClient.java`
Client entrypoint: map key (default 0) and `/geoforgemap` `/gmap` open GeoMapScreen; receives `GeoNetwork.WorldInfo` (world settings) and clears it on disconnect.
<!-- auto -->
- L17 class `GeoforgeClient`
- L25 `openMap(mc)`
- L40 `onInitializeClient()`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/LocalRainClient.java`
Client rain and thunder levels follow the air over the camera; a command's weather is kept for the renderer's sky.
<!-- auto -->
- L17 class `LocalRainClient` — The game's rain level on the client follows the air over the camera, so its sounds, splashes and dimming do.
- L23 `LocalRainClient()`
- L26 `held()` — While a command holds the weather: the game's rain and thunder levels, 0 to 1, for the renderer's sky; else...
- L28 `init()`
- L40 `tick(mc)`
<!-- /auto -->

## `mod/src/client/java/com/geoforge/mod/client/compat/halcyon/` — Halcyon bridge (loaded only when Halcyon is installed).

### `mod/src/client/java/com/geoforge/mod/client/compat/halcyon/GeoPlanetPicture.java`
Halcyon's `halcyon:planet`: makes the picture once a world in the background, keeps it in geoforge-cache.
<!-- auto -->
- L20 class `GeoPlanetPicture` — The world's own planet from above, for the End's sky (entrypoint "halcyon:planet"; only loaded when Halcyon...
- L25 `prepare(v)`
- L28 `ground(v)`
- L40 `file(w)`
- L72 `readable(p)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/compat/halcyon/GeoTerrainLodProvider.java`
Feeds Halcyon's tier-1 far terrain (entrypoint `halcyon:terrain`): ground height, water, ground/canopy colours per column. Singleplayer: real biomes, surface blocks and trees via `LodSurface` (colours from biome grass/foliage tints and map colours). Multiplayer: climate-based colours from BiomeClassifier + SnowModel.
<!-- auto -->
- L23 class `GeoTerrainLodProvider` — Far terrain for Halcyon's tier-1 LOD (entrypoint "halcyon:terrain"; only loaded when Halcyon is installed):...
- L24 class `Scratch`
- L49 `priority()`
- L50 `name()`
- L53 `available()`
- L59 `worldKey()`
- L62 `planetRadius()`
- L69 `heightfield(x0, z0, step, n, out)`
- L188 `hasColumns()` — Tier 2 needs the real generator (singleplayer).
- L194 `columns(x0, z0, step, n, out)`
- L208 `generator(m)` — The singleplayer server's Geoforge generator when it belongs to this world model (null in multiplayer).
- L221 `blockColor(st, b, gx, gz)` — Colour of a block seen from afar: biome-tinted blocks (grass, oak-like leaves, vines) take the biome's gras...
- L228 `baseColor(st)`
- L243 `mul(c, f)`
- L248 `mix(a, b, t)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/compat/halcyon/GeoWaterSource.java`
Copy of Halcyon's interface for who knows the waves of the sea.
<!-- auto -->
- L14 class `GeoWaterSource` — The waves of a Geoforge overworld, for Halcyon (entrypoint "halcyon:water"; only loaded when Halcyon asks).
- L20 `ready()`
- L30 `seconds()`
- L36 `shift()`
- L42 `level()`
- L45 `trains(kx, kz, omega, phase)`
- L54 `strengths(slot, shift, px, pz, out, from)`
- L57 `strengths(windX, windZ, rough, out, from)`
- L60 `limits(x0, z0, step, across, out)`
- L66 `limit(depth)`
- L69 `calm(x, z, across, out)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/compat/halcyon/GeoWeatherSource.java`
Hands Halcyon the weather (entrypoint `halcyon:weather`).
<!-- auto -->
- L16 class `GeoWeatherSource` — The state of the air of a Geoforge overworld, for Halcyon (entrypoint "halcyon:weather"; only loaded when H...
- L23 `same()`
- L37 `ready()`
- L46 `seconds()`
- L49 `fill(seconds, x0, z0, step, across, out)`
- L56 `hold(out, points, rain, thunder)` — A command rules the whole world's weather: rain under a closed wet deck, thunder with storms, clear with ne...
- L68 `lava(x, z)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/compat/halcyon/PlanetPainter.java`
Colours the land of the planet's picture from the real world: biome top block, share under trees, mean texture colours with the biome's tint.
<!-- auto -->
- L24 class `PlanetPainter` — The land of the planet's picture as it really is: the biome's top block and the share of ground its trees c...
- L32 enum `Tint`
- L34 record `Look` — Mean colour of a block's upper side (linear), and whose tint it takes.
- L41 `PlanetPainter(generator, ConcurrentHashMap<BlockSta...)`
- L47 `of()` — null where the generator is not at hand.
- L56 `paint(cs, x0, z0, step, n, rgb)`
- L73 `colour(st, b, gx, gz, out)`
- L81 `linear(eight)`
- L86 `look(st)`
- L110 `mean(sprite)` — Of the texture's file: the pixels that are no holes.
<!-- /auto -->

## `mod/src/client/java/com/geoforge/mod/client/mixin/` — Client mixins.

### `mod/src/client/java/com/geoforge/mod/client/mixin/BlockColorsMixin.java`
Wraps every registered block colour with the season; must run before Sodium's mixin at the same place (priority 500).
<!-- auto -->
- L15 class `BlockColorsMixin` — Every block colour, the game's and the mods', comes in through here; renderers with tables of their own cop...
- L17 `geoforge$season(base)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/mixin/ClientDayLengthMixin.java`
Skips the same day ticks as the server (world setting `dayMinutes`), from the settings the server sent on join.
<!-- auto -->
- L12 class `ClientDayLengthMixin` — The client's own clock between two time packets, or the sun would jump back every second.
- L14 `geoforge$dayLength(level, time)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/mixin/SodiumColorsMixin.java`
Stops Sodium from replacing the colours of plants with its own.
<!-- auto -->
- L15 class `SodiumColorsMixin` — Sodium puts its own colours in the place of the game's for grass, oak-like leaves and vines; without that i...
- L17 `geoforge$keepRegistered(provider, blocks, ci)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/mixin/WorldCreationUiStateMixin.java`
Enables the vanilla "Customize" button for the Geoforge world preset.
<!-- auto -->
- L17 class `WorldCreationUiStateMixin` — Enables the vanilla "Customize" button for the Geoforge world preset.
- L18 `getWorldType()`
- L21 `geoforge$editor(cir)`
<!-- /auto -->

## `mod/src/client/java/com/geoforge/mod/client/mixin/sea/`

### `mod/src/client/java/com/geoforge/mod/client/mixin/sea/SeaBoatRendererMixin.java`
Boats are drawn leaning along the wave.
<!-- auto -->
- L16 class `SeaBoatRendererMixin` — The hull lies along the wave.
- L19 `geoforge$lean(boat, yaw, partial, pose, buffers, li...)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/mixin/sea/SeaClientLevelMixin.java`
Client: before an entity ticks the wave moves it (`SeaRide`), afterwards others are put onto the wave drawn.
<!-- auto -->
- L12 class `SeaClientLevelMixin`
- L14 `geoforge$ride(e, ci)`
- L17 `geoforge$rode(e, ci)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/mixin/sea/SeaPacketsMixin.java`
The heights the server sends for others are turned into heights over its wave.
<!-- auto -->
- L13 class `SeaPacketsMixin` — Where something is on the server's wave becomes where it is on ours.
- L15 `geoforge$ontoTheWave(e, x, y, z, yaw, pitch, steps, lerpTo)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/mixin/sea/SeaRiderRendererMixin.java`
Riders lean with their boat.
<!-- auto -->
- L16 class `SeaRiderRendererMixin` — Who sits in a boat leans with it.
- L18 `geoforge$leanWithTheBoat(e, x, y, z, yaw, partial, pose, buffe...)`
<!-- /auto -->

## `mod/src/client/java/com/geoforge/mod/client/screen/` — World customize screen, world map, structure rarity editor.

### `mod/src/client/java/com/geoforge/mod/client/screen/GeoCustomizeScreen.java`
Geoforge "Customize" screen: sliders, live map preview (coarse P-1 while dragging, L0 when idle, "Refine" for L0+L1 hydrology), layer selection, click-to-pick spawn with zone view and validator.
<!-- auto -->
- L41 class `GeoCustomizeScreen` — Geoforge "Customize" screen: sliders, live map preview (coarse P-1 while dragging, L0 when idle, "Refine" f...
- L86 `GeoCustomizeScreen(parent, context)`
- L96 `parseSeed(str)`
- L101 `init()`
- L111 `addRenderableWidget(settings.seed()`
- L137 `slider("Poles", 0, 4, (settings.polarLayout()`
- L149 `addRenderableWidget(off")`
- L155 `addRenderableWidget(spawn")`
- L160 `addRenderableWidget(Button.builder(Component.literal(sett...)`
- L165 `addRenderableWidget(Button.builder(Component.literal(sett...)`
- L170 `addRenderableWidget(Button.builder(Component.literal(wave...)`
- L175 `addRenderableWidget(off")`
- L181 `addRenderableWidget(Button.builder(Component.literal("Str...)`
- L192 `slider(label, min, max, val)`
- L199 `withPolar(s, layout)`
- L206 `pct(v)`
- L208 `set(f)`
- L213 `with(s, k, v)`
- L232 `changed()`
- L240 `startPreview(cell, full)`
- L256 `refine()`
- L273 `rerender()`
- L288 `overlayHydro(px, w, h, r)` — Rivers (large only) and lakes painted where they cover a meaningful share of the pixel.
- L316 `spawnMap()`
- L324 `validate()`
- L352 — input
- L354 `mouseClicked(mx, my, button)` — ------------------------------------------------------------------ input
- L368 `buildZone()` — Zone view: real L2 terrain around the chosen spawn, 16 blocks/pixel over 4096 blocks.
- L417 `prepareStructures()` — Registries of the world being created: structure pools, rarity and modded-biome matching, as the server wil...
- L428 `previewGenerator()`
- L438 `refreshSites()` — Surface structure sites in the zone view (same placement, pools and biome rules as the game; underground on...
- L472 — rendering
- L473 `uploadIfPending()` — ------------------------------------------------------------------ rendering
- L501 `argbToAbgr(c)`
- L506 `tick()`
- L514 `render(g, mouseX, mouseY, delta)`
- L570 `done()`
- L590 `onClose()`
- L595 `removed()`
- L601 `inRow(x)` — The bottom row is 584 wide; on a narrower screen (large GUI scale) it shrinks.
- L603 `waves(s)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/screen/GeoMapScreen.java`
In-game world map (default key 0): drag to pan, scroll to zoom, click to pick a point, Teleport to go there (operator permission). Far zoom draws from the macro model; below 256 blocks/pixel it samples the real terrain columns (rivers, valleys, cliffs) with hillshading.
<!-- auto -->
- L36 class `GeoMapScreen` — In-game world map (default key 0): drag to pan, scroll to zoom, click to pick a point, Teleport to go there...
- L51 record `WeatherPicture` — One finished weather picture and the view it shows.
- L80 `GeoMapScreen(settings)`
- L86 `init()`
- L99 `addRenderableWidget(off")`
- L105 `addRenderableWidget(Button.builder(Component.literal("Str...)`
- L107 `addRenderableWidget(weather.title)`
- L121 `centerOnPlayer()`
- L128 `invalidate()`
- L130 — rendering job
- L131 `startRender()` — ------------------------------------------------------------------ rendering job
- L151 `renderMacro(m, lay, w, h, ccx, ccz, sc)`
- L180 `renderDetail(m, lay, w, h, ccx, ccz, sc, id)`
- L214 `hillshade(px, el, w, h, step, k)` — NW-lit hillshade from per-pixel elevations; k scales the slope response.
- L224 `startWeather()`
- L240 `drawWeather(g)`
- L256 `blit(g, id, w, h, pcx, pcz, pscale)` — Draws a finished picture moved to the current view, so panning and zooming answer at once.
- L264 `show(t, id, p, w, h)`
- L279 `upload()`
- L288 `tick()`
- L295 `render(g, mouseX, mouseY, delta)`
- L329 — structure sites (singleplayer preview)
- L330 `drawSites(g, mouseX, mouseY)` — ------------------------------------------------------------------ structure sites (singleplayer preview)
- L366 `marker(g, X, Z, col)`
- L372 `toMapX(sx)`
- L373 `toMapZ(sy)`
- L375 — input
- L377 `mouseClicked(x, y, button)` — ------------------------------------------------------------------ input
- L383 `mouseDragged(x, y, button, dx, dy)`
- L393 `mouseReleased(x, y, button)`
- L400 `mouseScrolled(x, y, sx, sy)`
- L412 `inMap(x, y)`
- L414 `select(X, Z)`
- L433 `teleport()`
- L440 `isPauseScreen()`
- L443 `removed()`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/screen/Slider.java`
Slider over [min,max] with a label formatter and change callback.
<!-- auto -->
- L10 class `Slider` — Slider over [min,max] with a label formatter and change callback.
- L16 `Slider(x, y, w, label, min, max, value, fmt,...)`
- L22 `real()`
- L24 `updateMessage()`
- L26 `applyValue()`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/screen/StructuresScreen.java`
Structure rarity editor: spacing multiplier per structure category (on top of the world's Spacing setting). Stored in config/geoforge/structures.json, which also lists every structure set for per-set overrides. Changes apply to chunks generated afterwards.
<!-- auto -->
- L14 class `StructuresScreen` — Structure rarity editor: spacing multiplier per structure category (on top of the world's Spacing setting).
- L18 `StructuresScreen(parent, globalSpacing)`
- L26 `init()`
- L34 `addRenderableWidget(defaults")`
- L41 `rarity(spacing)`
- L47 `render(g, mouseX, mouseY, delta)`
- L58 `onClose()`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/screen/WeatherLayer.java`
Weather as see-through colours over the world map.
<!-- auto -->
- L10 enum `WeatherLayer` — The weather as a picture laid over the world map: half see-through colours, ARGB.
- L11 `OFF("off")`
- L14 `WeatherLayer(title)`
- L19 `render(m, weather, w, h, ccx, ccz, sc, seconds)` — w x h pixels around ccx, ccz (map coordinates), sc map blocks each.
- L44 `color(v)`
- L59 `arrow(px, w, h, x, y, wx, wz)`
- L69 `dot(px, w, h, x, y)`
- L74 `mix(a, b, t)`
<!-- /auto -->

## `mod/src/client/java/com/geoforge/mod/client/sea/`

### `mod/src/client/java/com/geoforge/mod/client/sea/SeaClient.java`
The client's sea: its clock, whether this player sees waves (and telling the server so), how hulls and riders lean.
<!-- auto -->
- L21 class `SeaClient` — The client's side of the waves one feels: they count when this player sees them and the server says so.
- L29 `SeaClient()`
- L31 `init()`
- L40 `surface(level)` — The sea of the overworld the player is in; null: elsewhere, or not known yet.
- L52 `draws()` — The renderer draws waves this frame.
- L54 `tick(mc)`
- L65 `lean(boat, partial)` — Lays what is drawn at the boat's own place along the wave under it; null: it lies flat.
- L73 `leanRider(rider, boat, partial, pose)` — The same for who sits in it.
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/sea/SeaRideTest.java`
Dev: `-Dgeoforge.seaRide`, sits in a boat, rows, swims, sinks, takes pictures and numbers; also with two players.
<!-- auto -->
- L30 class `SeaRideTest` — Does the player's boat lie on the wave the picture shows, frame by frame?
- L40 `SeaRideTest()`
- L42 `init()`
- L44 `say(mc, command)`
- L46 `step(mc)`
- L105 `look(mc, part)` — What the frames until the next tick show: how far things are under the wave of the same frame, and how unev...
- L130 `shoot(mc, name)`
- L137 `done(mc)`
<!-- /auto -->

## `mod/src/client/java/com/geoforge/mod/client/season/`

### `mod/src/client/java/com/geoforge/mod/client/season/SeasonRefresh.java`
Has chunks built again as plant colours move on: eight steps a day, nearest first, a few sections a tick.
<!-- auto -->
- L25 class `SeasonRefresh` — Plant colours are part of the built chunks, so chunks are built again as the season moves on: eight steps a...
- L26 `SeasonRefresh()`
- L37 `tick(mc)`
- L51 `wanted(level)`
- L61 `queue(mc)`
- L71 `work(mc)`
- L83 `column(mc, c, budget)`
- L97 `hasPlants(s)`
- L99 `code(d, p, sy)`
- L105 `unload(l, c)`
<!-- /auto -->

### `mod/src/client/java/com/geoforge/mod/client/season/SeasonTint.java`
The season's colour for one block of a chunk; thread-safe, climate cached per thread in 16 x 16 columns.
<!-- auto -->
- L20 class `SeasonTint` — The colour of the season on leaves and grass, put on top of the colour the game (or the plant's mod) gives ...
- L21 `SeasonTint()`
- L24 record `Date` — One date on one planet.
- L25 `Date(model, time)`
- L26 `at(x, y, z)`
- L35 `wrap(base)`
- L43 `tint(d, c, state, getter, pos)`
- L55 class `Cache` — Yearly mean at sea level and swing at the corners of 16 x 16 columns, and the answer given last: a block's ...
- L65 `corner(l0, i, j)`
- L78 `mix(d, c, plant, pos)`
<!-- /auto -->

## `mod/src/halcyonApi/java/net/vulkanmod/halcyon/api/` — Compile-only copy of Halcyon's terrain LOD API (keep identical to Halcyon `src/main/java/net/vulkanmod/halcyon/api/`; not shipped).

### `mod/src/halcyonApi/java/net/vulkanmod/halcyon/api/ColumnGrid.java`
Compile-only copy of Halcyon's tier-2 column output class.
<!-- auto -->
- L12 class `ColumnGrid` — Output of a tier-2 column request (TerrainLodProvider#columns): per column a short list of solid or liquid ...
- L22 `reset(n)`
- L28 `add(c, bottom, top, block)` — Appends [bottom, top) to column c (segments must come bottom to top); merges with the previous one when it ...
<!-- /auto -->

### `mod/src/halcyonApi/java/net/vulkanmod/halcyon/api/HeightfieldGrid.java`
Compile-only copy of Halcyon's heightfield output class.
<!-- auto -->
- L6 class `HeightfieldGrid` — Output of TerrainLodProvider#heightfield: row-major n x n columns.
<!-- /auto -->

### `mod/src/halcyonApi/java/net/vulkanmod/halcyon/api/PlanetPicture.java`
Copy of Halcyon's API for the ground of the planet below the End.
<!-- auto -->
- L10 interface `PlanetPicture` — The ground of the planet that hangs below the End, from whoever knows it: entry point "halcyon:planet".
- L15 record `View` — @param size places across; away: the eye's distance from the planet's middle, in its radii; half: angle to ...
- L18 record `Ground` — @param latitude of the middle, radians; rgba: four bytes a place, colour (sRGB, matt), then 255 where open ...
- L21 `prepare(view)` — Asked in every world, now and then: a good moment to begin making the picture and to keep it on the disk.
- L24 `ground(view)` — The picture for the world the player is in; null where there is none to come.
<!-- /auto -->

### `mod/src/halcyonApi/java/net/vulkanmod/halcyon/api/TerrainLodProvider.java`
Compile-only copy of Halcyon's far-terrain provider API.
<!-- auto -->
- L13 interface `TerrainLodProvider` — Source of far terrain for Halcyon's LODs (see docs/LOD_PLAN.md).
- L15 `priority()` — Higher wins among available providers.
- L18 `available()` — False while this provider has nothing to say (wrong world or dimension, data still loading).
- L21 `name()` — Short name for logs.
- L24 `worldKey()` — Identity of the current world: when it changes, every LOD tile is rebuilt.
- L27 `planetRadius()` — Planet radius in blocks (far terrain sinks below the horizon with it); 0 = flat.
- L33 `heightfield(x0, z0, step, n, out)` — Tier 1: an n x n grid (n <= HeightfieldGrid#MAX) of columns at block (x0 + i * step, z0 + j * step), row-ma...
- L36 `hasColumns()` — Whether #columns can be called now (tier 2).
- L44 `columns(x0, z0, step, n, out)` — Tier 2: an n x n grid (n <= ColumnGrid#MAX) of block columns covering [x0 + i * step, x0 + (i + 1) * step) ...
<!-- /auto -->

### `mod/src/halcyonApi/java/net/vulkanmod/halcyon/api/WaterSource.java`
Copy of Halcyon's interface for who knows the waves of the sea.
<!-- auto -->
- L7 interface `WaterSource` — The waves of the sea in the world the player is in, from whoever knows them: entry point "halcyon:water".
- L13 `ready()` — Can this world be asked now?
- L16 `seconds()` — The waves' clock, seconds: does not jump when the time of day is set.
- L19 `level()` — Height of the flat sea, y.
- L22 `trains(kx, kz, omega, phase)` — Radians a block along x and z and a second, and where each train starts: the height is the sum of strength ...
- L25 `shift()` — The moment the weather is asked for, to be given to #strengths: the weather's clock less the waves'.
- L28 `strengths(slot, shift, px, pz, out, from)` — How high each train is, blocks above the middle, at place (px, pz) * PLACE and moment slot * SLOT: TRAINS n...
- L31 `strengths(windX, windZ, rough, out, from)` — The same for a wind, blocks a second; rough: 0 steady, 1 from everywhere.
- L34 `limits(x0, z0, step, across, out)` — How high waves may get, trough to crest: across x across points from x0, z0 on, x first, step blocks apart;...
- L37 `limit(depth)` — The same for a place with so many blocks of water.
- L44 `calm(x, z, across, out)` — How high waves may get in cells of 8 blocks, across x across from cell (x, z) on, x first, with what stands...
<!-- /auto -->

### `mod/src/halcyonApi/java/net/vulkanmod/halcyon/api/WeatherSource.java`
Copy of Halcyon's interface for the weather: keep identical.
<!-- auto -->
- L8 interface `WeatherSource` — The state of the air in the world the player is in, from whoever knows it: entry point "halcyon:weather".
- L34 `ready()` — Can this world be asked now?
- L37 `seconds()` — The world's clock in real seconds at its normal pace; jumps when the time is set.
- L40 `fill(seconds, x0, z0, step, across, out)` — across x across points from x0, z0 on, x first, step blocks apart, VALUES numbers each.
- L43 `lava(x, z)` — Below which height, y, caves hold lakes of lava at a place; NaN: nobody knows.
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/` — Mod side (Minecraft integration).

### `mod/src/main/java/com/geoforge/mod/Geoforge.java`
Mod entrypoint: registers chunk generator + biome source `geoforge:planet`, reload listeners (BiomeTable, StructureGroups/variants), server lifecycle (seed init of the generator, DH compat, structure rarity, SelfTest, TreeCalibration save, TravelGovernor load/tick), commands, GeoNetwork. `overworldGenerator(server)` helper, `LOG`, `id()`.
<!-- auto -->
- L30 class `Geoforge`
- L34 `id(path)`
- L37 `onInitialize()`
- L88 `overworldGenerator(server)`
- L97 `onServerStarting(server)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/api/`

### `mod/src/main/java/com/geoforge/mod/api/GeoCalendar.java`
The date of a Geoforge world for the mod and other mods, on server and client.
<!-- auto -->
- L12 class `GeoCalendar` — The date of a Geoforge world, for other mods.
- L13 `GeoCalendar()`
- L21 `settings(level)`
- L24 `seasonsOn(level)` — Whether the seasons move this level's temperature: a Geoforge overworld with seasons on.
- L30 `seasonsOn()` — Whether a Geoforge world with seasons is being played here, by either side.
- L36 `worldHasSeasons(level)` — Whether this level's world has seasons, in any of its dimensions: the date is the same in all of them.
- L42 `day(level)` — Days since the world's day 0, the first day of spring in the north.
- L44 `dayOfYear(level)` — 0 to 59.
- L46 `year(level)` — The first year is 1.
- L49 `climateTime(level)` — The day time the climate goes by.
- L51 `climateTime(dayTime)`
- L54 `dayLength(level)` — How many game ticks a day takes here: 24000, more where the world's days are longer.
- L60 `plantTime(level)` — The day time plant colours go by: eight steps a day, the same for loaded chunks and far land.
- L64 `season(level, z)` — The season at a block's z; null outside Geoforge worlds, and on a client whose planet model is not there ye...
- L78 `text(level, z)` — As "Year 1, summer, day 3 of 15"; null when there is no season.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/api/GeoClimate.java`
Read-only climate for other mods (Equilibrium): temperature, yearly mean, humidity, magma and lava levels.
<!-- auto -->
- L13 class `GeoClimate` — Read-only climate for other mods.
- L14 `GeoClimate()`
- L23 record `Sample` — @param temperature degC today (GeoCalendar), corrected for altitude, without day and night; the yearly mean...
- L26 `at(level, x, y, z)` — The climate at a position, or null when the level is not a Geoforge planet.
- L29 `at(level, x, y, z, dayTime)` — The same at another day time, past or coming.
- L45 `plants(level, x0, z0, step, across, y0, ySte...)` — What the season does to plant colours at across x across x high points, for far land (PlantSeason#grid).
- L54 `plant(state)` — How a block takes the season's colour: 0 not at all, 1 autumn, 2 evergreen, 3 grass; its autumn colour from...
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/api/GeoWeather.java`
The weather of a planet or `Level`, for commands, map and other mods.
<!-- auto -->
- L8 class `GeoWeather` — The state of the air of a Geoforge world, on the server and on the client.
- L9 `GeoWeather()`
- L11 record `Known`
- L15 `of(model)` — The weather of a planet; kept for the last one asked.
- L22 `seconds(weather, level)` — The weather's clock in this level, seconds (see Weather#seconds).
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/api/PrivateChunks.java`
Per-chunk notes of the generator kept with the thread that makes chunks outside the world (Farfield): `run`, `snow`, `trees`.
<!-- auto -->
- L10 class `PrivateChunks` — For whoever runs the generator's steps on chunks of its own that never enter the world (Farfield): what the...
- L11 `PrivateChunks()`
- L12 record `Notes`
- L16 `run(steps)` — All the steps of the chunks have to run in here, on this thread.
- L22 `snow(Map<Long, game)`
- L23 `trees(Map<Long, game)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/biome/` — Biome selection from the model and the data-driven biome table.

### `mod/src/main/java/com/geoforge/mod/biome/BiomeDrafts.java`
Auto-drafted table entries for biomes the table does not list (from the biome's own climate and tags).
<!-- auto -->
- L11 class `BiomeDrafts` — Auto-drafted table entries for biomes the table does not list (from the biome's own climate and tags).
- L12 `BiomeDrafts()`
- L14 `tag(id)`
- L23 `draft(id, h)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/biome/BiomePicker.java`
Maps classifier results to biome holders using the compat table (listed + auto-drafted entries). Immutable once built; rebuilt lazily when the table instance changes. Thread-safe.
<!-- auto -->
- L19 class `BiomePicker` — Maps classifier results to biome holders using the compat table (listed + auto-drafted entries).
- L29 class `Candidate`
- L37 `Candidate(entry, holder)`
- L48 `has(c, trait)` — Asked per candidate and column, so without a map and without looking at names.
- L61 `BiomePicker(table, candidates)`
- L91 `table()`
- L93 `holders()`
- L95 `holder(key)`
- L99 `entryFor(h)`
- L106 `roleMult(r)`
- L110 `dist2(e, t, h)`
- L115 `pick(r)`
- L139 — landscape zonation
- L143 `isForest(h)` — Wooded biome (forest, taiga, jungle, groves...)?
- L155 `isOpenGrass(h)`
- L166 `zonate(h, list, r)` — Terrain-driven variety inside a patch: smooth hill/ridge tops of wooded patches become open summit biomes (...
- L209 `closestOld(list, t, hum)`
- L222 `closest(list, t, hum, wooded)` — Closest-climate core/variant candidate that is (or is not) wooded.
- L233 `weighted(list, r, transition, rnd)`
- L275 `cave(seed, gx, y, gz, depthBelowDatum, tem...)` — Cave biome at a block position (game coords), or null to keep the surface biome.
- L280 class `CaveSearch` — #cave for many positions of one chunk: keeps the noise cells, the region centres and the last draw.
- L291 `CaveSearch(seed, temp, hum)`
- L297 `at(gx, y, gz, depthBelowDatum)`
- L330 `draw(best, temp, hum)` — Climate-weighted draw (soft): local climate matters, but every cave biome stays possible.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/biome/BiomeTable.java`
Data-driven biome compatibility table, loaded from data/ /geoforge/biomes/*.json (datapack-overridable; later packs override entries with the same id).
<!-- auto -->
- L20 class `BiomeTable` — Data-driven biome compatibility table, loaded from data/<ns>/geoforge/biomes/*.json (datapack-overridable; ...
- L21 enum `Role`
- L23 record `Surface`
- L27 record `Entry`
- L29 `allows(terrain)`
- L34 `get()`
- L36 `set(t)`
- L40 `BiomeTable(SortedMap<ResourceLocation, entries)`
- L42 `entries()`
- L44 `get(id)`
- L46 `load(rm)`
- L69 `parse(o)`
- L92 `opt(o, k)`
- L96 `toJson(e)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/biome/GeoBiomeSource.java`
Biome source driven by the macro model. The world model is attached by the chunk generator once the effective seed is known; queries before that return the fallback biome.
<!-- auto -->
- L26 class `GeoBiomeSource` — Biome source driven by the macro model.
- L38 `GeoBiomeSource(candidates, settings)`
- L43 `attach(model)`
- L46 `codec()`
- L49 `collectPossibleBiomes()`
- L53 `picker()`
- L69 class `Scratch` — Per-thread scratch.
- L78 `scratch(m)`
- L90 `getNoiseBiome(qx, qy, qz, sampler)`
- L95 `siteBiome(x, y, z)` — The biome of a structure site anywhere in the world, for lists of sites: without the mountain streams, whic...
- L97 `biome(gx, y, gz, site)`
- L113 `findBiomeHorizontal(x, y, z, radius, skip)` — Vanilla looks for a stronghold's biome in every quart within 112 blocks (3249 lookups, for each of 128 stro...
- L119 `resolve(m, cs, cl, r)` — Biome for column index idx of a prepared sampler, at block y.
- L138 `surface(m, cs, idx, gx, gz)` — Fast per-chunk biome classification for the surface (used by the generator).
- L152 `classifier(m)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/command/` — Server commands.

### `mod/src/main/java/com/geoforge/mod/command/GeoCommands.java`
`/geoforge` (op 2): `perf`, `perfreset` (Perf counters), `info` (world settings at your position), `dumpbiomes` (writes listed + auto-drafted biome table entries).
<!-- auto -->
- L28 class `GeoCommands`
- L29 `GeoCommands()`
- L31 `date(src)`
- L40 `weather(m, level, x, z)` — The air at a place, by the world's own clock (every value: core Weather).
- L61 `register(d)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/compat/dh/` — Distant Horizons: LOD generator straight from the model, LOD trees/settlements, rebuild tracking.

### `mod/src/main/java/com/geoforge/mod/compat/dh/CaveLooks.java`
What covers cave floors and roofs in far land, by biome: as often as counted in real chunks.
<!-- auto -->
- L17 class `CaveLooks` — What covers the rock of a cave in far land, by its biome: in patches as wide as the real ones, not the same...
- L22 record `Look` — floors, roofs: blocks and up to which share of the ground each goes; hangs: what hangs from the roof, under...
- L25 `of(b)`
- L37 `CaveLooks(seed)`
- L39 `of(biome)`
- L43 `chance(x, y, z)`
- L44 `lit(l, x, y, z)`
- L46 `floor(l, x, y, z)`
- L47 `roof(l, x, y, z)`
- L49 `hanging(l, x, y, z, room)`
- L54 `pick(blocks, upTo, x, y, z)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/compat/dh/DhCompat.java`
Distant Horizons integration. Loaded only when DH is present. Registers GeoDhGenerator as the world generator override for any server-side overworld that uses the Geoforge chunk generator, so LODs are built straight from the macro model instead of running the full chunk pipeline.
<!-- auto -->
- L17 class `DhCompat` — Distant Horizons integration.
- L18 `DhCompat()`
- L20 `init()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/compat/dh/GeoDhGenerator.java`
LOD columns straight from the Geoforge model (ColumnSampler + biome classifier + surface rules): no chunk pipeline, no features. Forest biomes get a simple leaf canopy so wooded regions read as wooded from afar. Y values are relative to the level's minimum height, as DH expects.
<!-- auto -->
- L39 class `GeoDhGenerator` — LOD columns straight from the Geoforge model (ColumnSampler + biome classifier + surface rules): no chunk p...
- L49 class `Scratch`
- L63 `GeoDhGenerator(level, gen)`
- L71 `getSmallestDataDetailLevel()` — detail 0 must be offered: with N-sized generation off (DH's default) DH asks every generator for full detai...
- L72 `getLargestDataDetailLevel()` — detail 0 must be offered: with N-sized generation off (DH's default) DH asks every generator for full detai...
- L73 `getReturnType()` — detail 0 must be offered: with N-sized generation off (DH's default) DH asks every generator for full detai...
- L74 `runApiValidation()` — detail 0 must be offered: with N-sized generation off (DH's default) DH asks every generator for full detai...
- L75 `preGeneratorTaskStart()` — detail 0 must be offered: with N-sized generation off (DH's default) DH asks every generator for full detai...
- L76 `close()` — detail 0 must be offered: with N-sized generation off (DH's default) DH asks every generator for full detai...
- L79 `generateLod(chunkMinX, chunkMinZ, lodX, lodZ, detail)`
- L94 `benchFill(x0, z0, detail, w)` — Dev benchmark: run the LOD computation for one data source without handing it to DH.
- L97 `benchTreesFull(x0, z0)` — Dev: like benchTrees at full block resolution for one chunk (bit 2 = trunk column).
- L106 `benchTops(x0, z0, heights)` — Dev: top block and its height for one chunk's LOD at detail 0 (generators without a DH level only).
- L113 `benchSnow(x0, z0, detail, w)` — Dev: which columns of a w x w LOD have a white (snow) ground.
- L120 `benchTrees(x0, z0, detail, w)` — Dev: which columns of a w x w LOD at the given detail carry a trunk or leaves (1 = tree).
- L126 `fill(x0, z0, detail, out)`
- L128 `fill(x0, z0, detail, out, w)`
- L130 `fill(x0, z0, detail, out, w, fullRes)`
- L275 `frozen(m, gx, gz, y)`
- L279 `pt(col, out, detail, blockLight, skyLight)`
- L284 `block(st)`
- L289 `biome(b)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/compat/dh/LodCaverns.java`
The big caverns as columns of rock and air without a chunk, for Farfield; same shapes as `Caverns` carves.
<!-- auto -->
- L16 class `LodCaverns` — The deep caves as columns of rock and air, for far land seen from below ground (Farfield): the shapes Caver...
- L22 class `Part` — One chunk's caves on a lattice.
- L39 `fill(gen, x0, z0, step, n, out)` — n x n columns of step blocks from (x0, z0), row-major, bottom to top.
- L63 `lattice(gen, m, seed, p, bx, bz, at, row, apa...)`
- L80 `column(p, x, z, step, apart, nx, lat, c, out)`
- L121 `look(p, x, y, z)` — By the biome in the middle of a cube of 8 blocks: neighbours ask for the same ones, and a look is a hundred...
- L130 `hot(p, x, y, z)` — Hot rock, as common as Geothermal makes it.
- L136 `across(v, q, nx, tx, tz)`
- L142 `rock(out, c, from, to, slate, low, high)` — Rock from one height to another; its lowest and its highest block may be of something else (null: rock, too).
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/compat/dh/LodColumns.java`
Block columns for Halcyon's tier-2 LOD: the GeoDhGenerator fill choices (surface layers, arches, water/ice/lava, villages, roads, structure footprints, trees, snow) written as plain segments to a Sink, plus biome tints. Needs the server-side generator (singleplayer).
<!-- auto -->
- L23 class `LodColumns` — Block columns for renderer LODs outside Distant Horizons (Halcyon's tier 2): the same choices as GeoDhGener...
- L25 interface `Sink` — Receives the segments of one column, bottom to top (air left out).
- L53 `keepRivers(cs, count, step)` — A river narrower than a column falls between the looks and breaks into dots: a column whose middle lies wit...
- L66 `fill(gen, x0, z0, step, n, out)` — n x n columns of step blocks from (x0, z0), row-major.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/compat/dh/LodRebuild.java`
Which real chunks Distant Horizons has to turn into LODs on the server. DH relights and converts every chunk that is loaded or saved, about a third of the CPU time while players explore - although GeoDhGenerator already draws the same land, and every player's own client converts the chunks it has seen.
<!-- auto -->
- L34 class `LodRebuild` — Which real chunks Distant Horizons has to turn into LODs on the server.
- L35 `LodRebuild()`
- L42 `start(level)`
- L52 `stop()`
- L54 `enabled()`
- L79 `skip(mcLevel, chunk)` — True if DH need not convert this chunk: it looks like the LOD generated for it.
- L87 `hasSurfaceStructure(chunk)`
- L94 `changed(chunk, x, y, z, old, now)` — A block of a loaded chunk changed: remember the chunk if that is visible from afar.
- L103 `solid(s)`
- L106 class `Edits` — Chunks whose surface was changed after generation (saved with the world).
- L109 `load(tag, reg)`
- L115 `contains(c)`
- L116 `size()`
- L117 `add(c)`
- L120 `save(tag, reg)`
- L127 `isChanged(p)` — Dev and tests: whether a chunk is remembered as changed.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/compat/dh/LodSettlements.java`
Villages and country roads for LODs, so settlements read from afar before their chunks exist.
<!-- auto -->
- L21 class `LodSettlements` — Villages and country roads for LODs, so settlements read from afar before their chunks exist.
- L22 `LodSettlements()`
- L25 record `House` — One building: oriented rectangle, wall height, roof rise, materials.
- L27 class `Area`
- L30 `isEmpty()`
- L39 `index()`
- L63 `cell(v, n)`
- L73 `gather(gen, seed, x0, z0, x1, z1, step)` — Houses and roads touching the block rectangle; detail decides what is still visible.
- L84 `layout(gen, seed, site, out)`
- L126 `building(a, px, pz, colHalf, out)` — Building at a column: height of walls+roof above the ground, materials in out[0] (walls) / out[1] (roof).
- L139 `road(a, px, pz, colHalf)` — True when the column lies on a road (within half a road width plus half the column).
- L160 `debug(gen, seed, x0, z0, x1, z1)` — Dev: villages, houses and road polylines the LOD would draw in a block rectangle.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/compat/dh/LodSurface.java`
Surface of LOD columns from the real generator rules (biome, top block, snow, coarse tree canopy via LodTrees), for renderer LODs outside Distant Horizons (Halcyon). Server-side generator needed.
<!-- auto -->
- L21 class `LodSurface` — Surface of LOD columns from the real generator rules (biome, surface block, snow, tree canopy), shared by r...
- L36 `LodSurface()`
- L46 `fill(gen, cs, x0, z0, step, n)` — cs must have been prepared with prepare(x0, z0, n, step).
- L49 `cover(gen, cs, x0, z0, step, n)` — The same for a picture from very far: how much is under trees, not which place has one.
- L51 `fill(gen, cs, x0, z0, step, n, shares)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/compat/dh/LodTrees.java`
Tree cover for LODs. Trees sit on a jittered grid (one candidate per cell, kept with the biome's density); each has a species with its own trunk height and crown shape.
<!-- auto -->
- L18 class `LodTrees` — Tree cover for LODs.
- L19 enum `Shape`
- L26 record `Species` — A tree type.
- L27 `Species(log, leaves, hMin, hMax, radius, shape)`
- L33 `success(g)` — Share of placements that succeed on ground with gradient g (blocks per block).
- L40 record `Term` — One position-dependent contribution to a biome's tree count (see TreeFeatures.CountNoise).
- L46 class `Cover` — Tree cover of a biome.
- L54 `Cover(density, cell, species, weights, term...)`
- L61 `Cover(density, cell, species, weights)`
- L63 `density()`
- L64 `cell()`
- L65 `species()`
- L66 `weights()`
- L69 `at(x, z, out)` — The terms at the chunk holding (x, z) (vanilla evaluates it at the chunk origin) into out.terms; their sum.
- L83 `pick(h, sum, out)` — Species pick with the local mix (one grove's species where the noise favours it): sum and out.terms from #at.
- L108 `c(density, cell, sw)`
- L118 `cover(b)` — Tree cover for a biome, read from its own tree features (vanilla and modded); built-in guesses as fallback.
- L130 record `Built` — used: the counts it was made with; new ones, a new cover.
- L133 `hasGuess(h)` — Biomes the guesses consider wooded (used when the feature reader found nothing it understands).
- L135 `state(id, def)`
- L143 `classify(h)`
- L191 class `Column` — Result of a column query (reused per thread).
- L196 — kept from query to query
- L209 record `Tree` — One place for a tree: it stands if chance is below what the stand's density leaves, and the slope is no ste...
- L211 `tree(cov, h, tx, tz, local, out)`
- L221 `around(cov, seed, ci, cj, out)` — Fills out.near with the trees of the 3 x 3 cells around (ci, cj), in the order they are looked at.
- L249 `query(cov, seed, gx, gz, columnSize, factor...)` — Up to columns of 4 blocks: trunk/crown slice for the block column at (gx,gz) (ground = surface y), so a tre...
- L284 `coarse(cov, dens, seed, gx, gz, columnSize, ...)`
- L301 `share(cov, seed, gx, gz, factor, grad, out)` — How much of the ground around a place lies under crowns (0 to 1), and one of its trees in out.species: for ...
- L311 `pickSpecies(cov, h)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/compat/dh/TreeFeatures.java`
Tree cover of a biome read straight from its tree features (vanilla and modded), no world generation needed: expected trees per chunk from the placement modifiers (count, rarity, noise-threshold count) and random selectors; per tree configuration the trunk height, crown radius/depth, leaf and log blocks and crown shape.
<!-- auto -->
- L34 class `TreeFeatures` — Tree cover of a biome read straight from its tree features (vanilla and modded), no world generation needed...
- L35 `TreeFeatures()`
- L41 interface `CountNoise` — A tree count that depends on where the chunk is: vanilla's biome-info noise placements (noise_threshold_cou...
- L43 record `Found`
- L46 `mean(n)` — Mean of a count noise over a large area (normalises the local factor).
- L54 `cover(biome, used)` — @param used what real chunks have measured of this biome, null: nothing yet
- L127 `sources(biome, ra)` — Dev: the top-level vegetation features that lead to trees, with their expected trees per chunk.
- L144 `describe(b)` — One-line description of a biome's LOD tree cover (dev/self-test).
- L157 `walkPlaced(pf, w, noise, out, depth)`
- L164 `walk(ConfiguredFeature<?, cf, w, noise, ou...)`
- L185 `expectedCount(mods, noise)` — Constant expected count of a placement chain; a position-dependent noise count goes to noise[0] (multiplied...
- L218 `isStateAtPosition(p, pr)`
- L221 `isFluidAtPosition(p, pr)`
- L224 `getBlockEntity(p)`
- L226 `getHeightmapPos(t, p)`
- L234 `measure(tc, r)` — Grows the tree a few times in an empty world with its own trunk and foliage placers (as TreeFeature does) a...
- L271 `species(tc, r)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/mixin/` — Worldgen mixins: vertical anchors relative to the datum, placements/budgets, structures (spacing, groups, variants, heights), snow/treeline, perf.

### `mod/src/main/java/com/geoforge/mod/mixin/AboveBottomAnchorMixin.java`
above_bottom(k) -> (datum - 127) + k : the virtual vanilla bottom (-64) sits 127 below the datum.
<!-- auto -->
- L15 class `AboveBottomAnchorMixin` — above_bottom(k) -> (datum - 127) + k : the virtual vanilla bottom (-64) sits 127 below the datum.
- L19 `geoforge$datum(ctx, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/AbsoluteAnchorMixin.java`
absolute(y) -> y + (datum - 63) while a Geoforge datum is active on this thread.
<!-- auto -->
- L15 class `AbsoluteAnchorMixin` — absolute(y) -> y + (datum - 63) while a Geoforge datum is active on this thread.
- L19 `geoforge$datum(ctx, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/ArchitecturyInvokeMixin.java`
Modpack fix: Architectury's event listeners are invoked by plain reflection instead of per-call method handles (render-thread garbage).
<!-- auto -->
- L19 class `ArchitecturyInvokeMixin` — Architectury (modpack) dispatches every loop event listener through MethodHandles.unreflect().bindTo() .inv...
- L21 `geoforge$invoke(listener, method, args, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/BeeRainMixin.java`
Bees ask for rain at their own place.
<!-- auto -->
- L11 class `BeeRainMixin`
- L13 `geoforge$home(everywhere)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/BelowSeaLevelMixin.java`
Mineshafts and strongholds pick their level in the virtual vanilla column.
<!-- auto -->
- L11 class `BelowSeaLevelMixin` — Mineshafts and strongholds pick a level between the world's bottom and the sea: the virtual vanilla column,...
- L13 `geoforge$sea(sea)`
- L16 `geoforge$bottom(minY)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/BelowTopAnchorMixin.java`
below_top(k) -> (datum + 256) - k : the virtual vanilla top (319) sits 256 above the datum.
<!-- auto -->
- L15 class `BelowTopAnchorMixin` — below_top(k) -> (datum + 256) - k : the virtual vanilla top (319) sits 256 above the datum.
- L19 `geoforge$datum(ctx, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/BiomeSnowMixin.java`
Snow layers (worldgen "freeze top layer" feature and runtime snowfall) follow the Geoforge snow model in a Geoforge overworld instead of the biome's height-based snow line.
<!-- auto -->
- L21 class `BiomeSnowMixin` — Snow layers (worldgen "freeze top layer" feature and runtime snowfall) follow the Geoforge snow model in a ...
- L23 `geoforge$snow(level, pos, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/BiomeTemperatureMixin.java`
Snow/rain height adjustment is measured from the local datum instead of absolute y.
<!-- auto -->
- L12 class `BiomeTemperatureMixin` — Snow/rain height adjustment is measured from the local datum instead of absolute y.
- L14 `geoforge$datumRelative(pos)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/CarverSurfaceGuardMixin.java`
Caves very rarely reach the surface: refuse carving near the surface unless the carver start may breach.
<!-- auto -->
- L14 class `CarverSurfaceGuardMixin` — Caves very rarely reach the surface: refuse carving near the surface unless the carver start may breach.
- L16 `geoforge$guard(ctx, config)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/ConcentricRingsPlacementMixin.java`
Stronghold ring distance scales with the structure spacing multiplier (rings stay centred on spawn).
<!-- auto -->
- L14 class `ConcentricRingsPlacementMixin` — Stronghold ring distance scales with the structure spacing multiplier (rings stay centred on spawn).
- L18 `geoforge$distance(cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/CountPlacementAccessor.java`
Accessor: `CountPlacement.count`.
<!-- auto -->
- L9 interface `CountPlacementAccessor`
- L10 `geoforge$count()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/CountPlacementMixin.java`
Scales count placements by the running feature's try budget (Geoforge worlds only; 1 = untouched).
<!-- auto -->
- L14 class `CountPlacementMixin` — Scales count placements by the running feature's try budget (Geoforge worlds only; 1 = untouched).
- L16 `geoforge$budget(random, pos, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/DayLengthMixin.java`
Slows the time of day to the world setting `dayMinutes`: `GeoSettings.dayTicks` says which game ticks count.
<!-- auto -->
- L12 class `DayLengthMixin` — The world's day length: the time of day skips ticks.
- L14 `geoforge$dayLength(level, time)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/EnvironmentScanAccessor.java`
The scan for a floor or ceiling's settings, for `PlacementLoop`.
<!-- auto -->
- L10 interface `EnvironmentScanAccessor`
- L12 `geoforge$direction()`
- L14 `geoforge$target()`
- L16 `geoforge$allowed()`
- L18 `geoforge$steps()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/EveryLayerScanMixin.java`
count_on_every_layer (a Nether placement some mods use for surface puddles and plants) searches every floor down to bedrock, for every try.
<!-- auto -->
- L16 class `EveryLayerScanMixin` — count_on_every_layer (a Nether placement some mods use for surface puddles and plants) searches every floor...
- L19 `geoforge$boundedScan(ctx, ctx2, x, y, z, layer)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/FireRainMixin.java`
Fire asks for rain at its own place.
<!-- auto -->
- L15 class `FireRainMixin` — Fire looks for rain around it only when it rains somewhere: with local rain it always looks, and finds it o...
- L17 `geoforge$look(everywhere, state, level, pos, random)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/GeodeDepthMixin.java`
Geodes form in cavities deep in the rock. Their height range follows the regional datum, which in valleys, gorges and under the sea can lie at or above the local ground: each geode is sunk below the lowest ground around it.
<!-- auto -->
- L19 class `GeodeDepthMixin` — Geodes form in cavities deep in the rock.
- L23 `geoforge$sink(ctx)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/HeightRangeAccessor.java`
Accessor: `HeightRangePlacement.height`.
<!-- auto -->
- L9 interface `HeightRangeAccessor`
- L11 `geoforge$height()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/HeightmapPlacementAccessor.java`
Accessor: `HeightmapPlacement.heightmap`.
<!-- auto -->
- L9 interface `HeightmapPlacementAccessor`
- L11 `geoforge$heightmap()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/HiveRainMixin.java`
Hives ask for rain at their own place.
<!-- auto -->
- L13 class `HiveRainMixin` — Bees stay in while it rains on their hive.
- L15 `geoforge$stay(everywhere, level, pos)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/JigsawStartHeightMixin.java`
Jigsaw start heights in Geoforge worlds. Projected starts keep their vanilla offset above the ground. Jigsaw structures that place their start at a fixed height instead of on the ground (common in structure mods: towers at y=130 "on mountains", sky structures at y=200) assume vanilla terrain heights.
<!-- auto -->
- L31 class `JigsawStartHeightMixin` — Jigsaw start heights in Geoforge worlds.
- L36 `geoforge$anchor(hp, rnd, wgc, op)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/JigsawStructureAccessor.java`
Accessor: `JigsawStructure.startHeight`, `projectStartToHeightmap`.
<!-- auto -->
- L12 interface `JigsawStructureAccessor`
- L13 `geoforge$startHeight()`
- L14 `geoforge$project()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/ListPoolElementAccessor.java`
Accessor: `ListPoolElement.elements`.
<!-- auto -->
- L11 interface `ListPoolElementAccessor`
- L13 `geoforge$elements()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/LocalRainMixin.java`
"Is it raining here" answered from the air over that place.
<!-- auto -->
- L12 class `LocalRainMixin` — "Is it raining here" is asked of the air over that place (farmland, fire, wet creatures, rods: all ask this).
- L14 `geoforge$here(everywhere, pos)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/MinecraftServerMixin.java`
World spawn = game (0,0) (the user-chosen map point), nudged to the nearest dry land.
<!-- auto -->
- L17 class `MinecraftServerMixin` — World spawn = game (0,0) (the user-chosen map point), nudged to the nearest dry land.
- L19 `geoforge$spawn(level, data, bonusChest, debug, ci)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/MoogsSpacingMixin.java`
Moog's Structure Lib's advanced_random_spread (all of Moog's Voyager Structures) computes its own grid, so the Geoforge spacing multiplier (RandomSpreadPlacementMixin) has to be applied here too.
<!-- auto -->
- L22 class `MoogsSpacingMixin` — Moog's Structure Lib's advanced_random_spread (all of Moog's Voyager Structures) computes its own grid, so ...
- L28 `geoforge$spacing(seed, cx, cz, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/MoogsStartHeightMixin.java`
Moog's Structure Lib (Moog's Voyager Structures and others) has its own jigsaw structure type: same start height correction as vanilla jigsaws (JigsawStartHeightMixin), or its structures float datum-63 blocks over the ground.
<!-- auto -->
- L20 class `MoogsStartHeightMixin` — Moog's Structure Lib (Moog's Voyager Structures and others) has its own jigsaw structure type: same start h...
- L23 `geoforge$anchor(hp, rnd, wgc, op)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/NoiseBasedCountAccessor.java`
Accessor: `NoiseBasedCountPlacement` noise ratio/factor/offset.
<!-- auto -->
- L8 interface `NoiseBasedCountAccessor`
- L9 `geoforge$ratio()`
- L10 `geoforge$factor()`
- L11 `geoforge$offset()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/NoiseThresholdCountAccessor.java`
Accessor: `NoiseThresholdCountPlacement` noise level, below/above counts.
<!-- auto -->
- L8 interface `NoiseThresholdCountAccessor`
- L9 `geoforge$level()`
- L10 `geoforge$below()`
- L11 `geoforge$above()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/OceanMonumentMixin.java`
Vanilla builds the ocean monument at a fixed y=39 (just above a vanilla deep-ocean floor) and props it on pillars down to the ground. Geoforge oceans are far deeper, so the monument would hang near the surface on enormous pillars: lower it onto the sea floor.
<!-- auto -->
- L24 class `OceanMonumentMixin` — Vanilla builds the ocean monument at a fixed y=39 (just above a vanilla deep-ocean floor) and props it on p...
- L26 `geoforge$toSeaFloor(builder, ctx, ci)`
- L37 `geoforge$keepHeight(pos, seed, old, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/OrePlacementMixin.java`
Ore provinces: scales the number of times each ore placed-feature runs in a chunk by geological richness. Only active while a Geoforge chunk is being decorated (OreContext set); runs are sequential on the same feature-seeded random, so the result stays deterministic.
<!-- auto -->
- L21 class `OrePlacementMixin` — Ore provinces: scales the number of times each ore placed-feature runs in a chunk by geological richness.
- L24 `geoforge$ores(pf, level, gen, rand, pos, op)`
- L33 `geoforge$ores0(pf, level, gen, rand, pos, op)`
- L46 `geoforge$ores1(pf, level, gen, rand, pos)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/PaletteCopyMixin.java`
A section whose palette grows is copied block by block through both palettes. Geoforge chunks hold dozens of sections of plain rock that get their first cave or ore: all 4096 entries are then entry 0 of the new palette, which is what fresh storage already holds.
<!-- auto -->
- L19 class `PaletteCopyMixin` — A section whose palette grows is copied block by block through both palettes.
- L24 `geoforge$copy(from, old, ci)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/PlacedFeatureLoopMixin.java`
Feature placement as plain loops instead of a chain of streams (see PlacementLoop).
<!-- auto -->
- L22 class `PlacedFeatureLoopMixin` — Feature placement as plain loops instead of a chain of streams (see PlacementLoop).
- L27 `geoforge$loop(ctx, random, pos, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/PlacementFilterInvoker.java`
Invoker: `PlacementFilter.shouldPlace`.
<!-- auto -->
- L11 interface `PlacementFilterInvoker`
- L13 `geoforge$shouldPlace(ctx, random, pos)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/RandomOffsetAccessor.java`
The random offset's two ranges, for `PlacementLoop`.
<!-- auto -->
- L9 interface `RandomOffsetAccessor`
- L11 `geoforge$xz()`
- L13 `geoforge$y()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/RandomSpreadGroupMixin.java`
Structure groups: members share the group's grid, and only the picked member places at a site.
<!-- auto -->
- L15 class `RandomSpreadGroupMixin` — Structure groups: members share the group's grid, and only the picked member places at a site.
- L17 `geoforge$groupGrid(seed, cx, cz, cir)`
- L24 `geoforge$groupPick(state, cx, cz, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/RandomSpreadPlacementMixin.java`
Global structure spacing multiplier for random_spread placements.
<!-- auto -->
- L18 class `RandomSpreadPlacementMixin` — Global structure spacing multiplier for random_spread placements.
- L24 `geoforge$spacing(seed, cx, cz, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/RarityFilterAccessor.java`
Accessor: `RarityFilter.chance`.
<!-- auto -->
- L8 interface `RarityFilterAccessor`
- L9 `geoforge$chance()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/RepeatingPlacementInvoker.java`
Invoker: `RepeatingPlacement.count`.
<!-- auto -->
- L10 interface `RepeatingPlacementInvoker`
- L12 `geoforge$count(random, pos)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/ReplaceBlobsScanMixin.java`
replace_blobs features (used by mods on surface strata, e.g. Nature's Spirit terracotta/kaolin layers) scan down the whole column for their target block. In a 2080-block Geoforge column that is ~1800 reads per attempt and thousands of attempts per chunk; bound the search to 64 blocks in Geoforge worlds.
<!-- auto -->
- L20 class `ReplaceBlobsScanMixin` — replace_blobs features (used by mods on surface strata, e.g. Nature's Spirit terracotta/kaolin layers) scan...
- L22 `geoforge$boundedScan(level, pos, target, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/ServerRainMixin.java`
Snow, cauldrons and lightning where it rains; the game starts no world-wide rain by itself.
<!-- auto -->
- L18 class `ServerRainMixin` — Snow, cauldrons and lightning fall where it rains; the game no longer starts rain for the whole world by it...
- L22 `geoforge$falls(everywhere, pos)`
- L27 `geoforge$rainsOnChunk(everywhere, chunk, randomTicks)`
- L32 `geoforge$thundersOnChunk(everywhere, chunk, randomTicks)`
- L38 `geoforge$noRainByItself(ci)` — The game counts its delays to the next rain down: they never arrive.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/SinglePoolElementInvoker.java`
Invoker: `SinglePoolElement.getTemplate`.
<!-- auto -->
- L10 interface `SinglePoolElementInvoker`
- L12 `geoforge$template(manager)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/StructureBiomesMixin.java`
Biome-specific structures also accept modded biomes of the same kind (StructureBiomes).
<!-- auto -->
- L14 class `StructureBiomesMixin` — Biome-specific structures also accept modded biomes of the same kind (StructureBiomes).
- L16 `geoforge$widen(cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/StructureHeightMixin.java`
Wraps `Structure.generate`: right start heights, room for the fitted ground.
<!-- auto -->
- L31 class `StructureHeightMixin` — Start heights (StructureHeights), and room around surface structures for the ground that is fitted to them ...
- L33 `geoforge$heights(ra, gen, bs, rs, tm, seed)`
- L41 `geoforge$room(bb, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/StructureInvoker.java`
Access to protected `Structure` methods for the height probe.
<!-- auto -->
- L10 interface `StructureInvoker`
- L11 `geoforge$findGenerationPoint(ctx)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/StructurePlacementAccessor.java`
Invoker: `StructurePlacement.salt`.
<!-- auto -->
- L8 interface `StructurePlacementAccessor`
- L10 `geoforge$salt()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/StructureSuppressMixin.java`
Structure sets made only of pool variants (StructureVariants) place nothing by themselves.
<!-- auto -->
- L13 class `StructureSuppressMixin` — Structure sets made only of pool variants (StructureVariants) place nothing by themselves.
- L15 `geoforge$suppress(state, cx, cz, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/StructureTemplateAccessor.java`
Accessor: `StructureTemplate.palettes`.
<!-- auto -->
- L10 interface `StructureTemplateAccessor`
- L12 `geoforge$palettes()`
- L15 `geoforge$setSize(size)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/StructureVariantsMixin.java`
Structure variant pools (StructureVariants): the host's site generates one randomly picked member.
<!-- auto -->
- L22 class `StructureVariantsMixin` — Structure variant pools (StructureVariants): the host's site generates one randomly picked member.
- L25 `geoforge$variant(self, entry, sm, ra)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/TemplateLoadMixin.java`
Structure templates load side by side; for LODs thinned out and kept apart; skips a mod's needless upgrade.
<!-- auto -->
- L40 class `TemplateLoadMixin` — Structure templates are read and updated to today's format outside the map's lock.
- L44 `tryLoad(id)`
- L48 `geoforge$load(id, op)`
- L68 `geoforge$readFar(in, op)` — For LODs only what they look at, read without the detour (a tenth of the time and memory).
- L82 `geoforge$prepare(tag, cir)` — Brewin' and Chewin' takes every template apart and puts it together again to rename one food item, two thir...
- L87 `geoforge$names(t)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/TemplatePaletteInvoker.java`
Makes a template palette from a block list (for `LodTemplates`).
<!-- auto -->
- L10 interface `TemplatePaletteInvoker`
- L12 `geoforge$make(blocks)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/TemplatePieceAccessor.java`
Accessor: `TemplateStructurePiece` template, place settings, position.
<!-- auto -->
- L11 interface `TemplatePieceAccessor`
- L12 `geoforge$template()`
- L13 `geoforge$settings()`
- L14 `geoforge$position()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/TreelineMixin.java`
Treeline and cliffs in Geoforge worlds: forests thin out over the last few degrees below the climatic treeline (altitude temperature, so it is lower towards the poles and on the cold side of ranges) and stop above it; no trees on rock walls. Biomes keep their vegetation below.
<!-- auto -->
- L25 class `TreelineMixin` — Treeline and cliffs in Geoforge worlds: forests thin out over the last few degrees below the climatic treel...
- L27 `geoforge$result(ctx, cir)`
- L51 `geoforge$treeline(ctx, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/WorldDimensionsStabilityMixin.java`
A Geoforge overworld is a supported configuration: don't flag it as "experimental" on create/load.
<!-- auto -->
- L13 class `WorldDimensionsStabilityMixin` — A Geoforge overworld is a supported configuration: don't flag it as "experimental" on create/load.
- L15 `geoforge$stable(stem, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/WorldGenRegionChunkCacheMixin.java`
Features read and write blocks in long runs in the same chunk, and every access looks the chunk up again (through C2ME's chunk holders when it is installed). Remember the last one for all of them - blocks, fluids, heights, biomes: a region is used by one thread for one step, its chunks don't change meanwhile.
<!-- auto -->
- L16 class `WorldGenRegionChunkCacheMixin` — Features read and write blocks in long runs in the same chunk, and every access looks the chunk up again (t...
- L21 `geoforge$cachedChunk(x, z, original)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/mixin/dh/` — Distant Horizons mixins.

### `mod/src/main/java/com/geoforge/mod/mixin/dh/ChunkEditMixin.java`
Remembers chunks whose surface changes after generation (see LodRebuild).
<!-- auto -->
- L14 class `ChunkEditMixin` — Remembers chunks whose surface changes after generation (see LodRebuild).
- L16 `geoforge$edited(pos, state, moved, cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/dh/DhMixinPlugin.java`
The Distant Horizons mixins apply only when Distant Horizons is installed.
<!-- auto -->
- L12 class `DhMixinPlugin` — The Distant Horizons mixins apply only when Distant Horizons is installed.
- L14 `shouldApplyMixin(target, mixin)`
- L15 `onLoad(pkg)`
- L16 `getRefMapperConfig()`
- L17 `acceptTargets(mine, others)`
- L18 `getMixins()`
- L19 `preApply(t, n, m, i)`
- L20 `postApply(t, n, m, i)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/dh/DhServerChunkMixin.java`
Distant Horizons: don't convert server chunks that look like their generated LOD (see LodRebuild).
<!-- auto -->
- L17 class `DhServerChunkMixin` — Distant Horizons: don't convert server chunks that look like their generated LOD (see LodRebuild).
- L21 `geoforge$onlyChanged(chunk, level, ci)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/mixin/sea/`

### `mod/src/main/java/com/geoforge/mod/mixin/sea/SeaBoatMixin.java`
A boat asks the wave, not the blocks, for its water level and whether it floats.
<!-- auto -->
- L15 class `SeaBoatMixin` — Boats float on the wave: never under it, they slide down its slope and it turns them.
- L21 `geoforge$onTheWave(cir)`
- L30 `geoforge$levelOfTheWave(cir)`
- L37 `geoforge$slides(ci)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/sea/SeaEntityMixin.java`
Every entity asks the wave for water: how deep it stands in it, whether its eyes are under, swimming. Holds its `Afloat`.
<!-- auto -->
- L27 class `SeaEntityMixin` — Among waves there is water up to the wave, not up to the blocks: in a crest, too, and not in a trough.
- L32 `getBoundingBox()`
- L33 `getEyeY()`
- L34 `getVehicle()`
- L36 `geoforge$afloat()`
- L37 `geoforge$makeAfloat()`
- L40 `geoforge$inTheWave(fluid, push, cir)`
- L52 `geoforge$eyesInTheWave(ci)`
- L61 `geoforge$swimsInTheWave(block)` — One begins to swim where the block has water; a crest has none.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/sea/SeaFlyingMixin.java`
The server throws nobody out for flying who rides a crest.
<!-- auto -->
- L12 class `SeaFlyingMixin` — On a crest there are no blocks around, but nobody flies there: the server does not throw them out.
- L14 `geoforge$onAWave(none, e)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/sea/SeaPlayerMixin.java`
Players: swimming up and starting to swim by the wave.
<!-- auto -->
- L11 class `SeaPlayerMixin` — A swimmer who looks up rises as long as there is water over them: in a crest, too.
- L13 `geoforge$waterAbove(empty)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/sea/SeaServerLevelMixin.java`
Server: before an entity ticks the wave moves it (`SeaRide`).
<!-- auto -->
- L12 class `SeaServerLevelMixin`
- L14 `geoforge$ride(e, ci)`
- L17 `geoforge$rode(e, ci)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/mixin/vinery/`

### `mod/src/main/java/com/geoforge/mod/mixin/vinery/VineryMixinPlugin.java`
Applies the Vinery mixins only when Vinery is installed.
<!-- auto -->
- L12 class `VineryMixinPlugin` — The Vinery mixins apply only when Vinery is installed.
- L14 `shouldApplyMixin(target, mixin)`
- L15 `onLoad(pkg)`
- L16 `getRefMapperConfig()`
- L17 `acceptTargets(mine, others)`
- L18 `getMixins()`
- L19 `preApply(t, n, m, i)`
- L20 `postApply(t, n, m, i)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/vinery/VineryPlatformMixin.java`
New bottles get 60 days a year, one year a level.
<!-- auto -->
- L15 class `VineryPlatformMixin` — Vinery's config as new bottles take it, so that they are equal to old ones (WineYearComponentMixin) and sta...
- L20 `geoforge$daysPerYear(cir)`
- L23 `geoforge$yearsPerLevel(cir)`
- L30 `geoforge$durationPerYear(cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/vinery/WineYearComponentMixin.java`
Every bottle, old ones too, reads as 60 days a year, one year a level, with the same strength per level.
<!-- auto -->
- L19 class `WineYearComponentMixin` — Every bottle carries the year it was made with (24 days, 6 years a level).
- L24 `geoforge$daysPerYear(cir)`
- L27 `geoforge$yearsPerLevel(cir)`
- L30 `geoforge$durationPerYear(cir)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/mixin/vinery/WineYearsMixin.java`
Vinery's day and year are the calendar's.
<!-- auto -->
- L14 class `WineYearsMixin` — Vinery counts 20-minute days of game time; in worlds with seasons its wine goes by their date.
- L16 `geoforge$days(level, cir)`
- L21 `geoforge$year(level, daysPerYear, cir)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/net/` — Client/server packets.

### `mod/src/main/java/com/geoforge/mod/net/GeoNetwork.java`
Client/server messages: S2C geoforge:world_info: the Geoforge settings of the overworld, sent on join, so the client can build (or reuse, in singleplayer) the same macro model for the in-game map; C2S geoforge:teleport: teleport request from the map (needs permission level 2, like /tp).
<!-- auto -->
- L24 class `GeoNetwork` — Client/server messages: <ul><li>S2C geoforge:world_info: the Geoforge settings of the overworld, sent on jo...
- L25 `GeoNetwork()`
- L27 record `WorldInfo`
- L30 `type()`
- L34 record `HeldWeather` — Whether a command holds the weather in a world with local weather, and then what it says: the client stops ...
- L38 `type()`
- L41 `sendWeather(player, level)`
- L47 record `Waves` — C2S: this player sees waves, so they count for them; S2C: somebody does, so things float on them.
- L50 `type()`
- L53 `sendWaves(player, on)`
- L55 record `Teleport`
- L59 `type()`
- L62 `init()`
- L79 `teleport(player, x, z)`
- L91 `writeSettings(b, s)`
- L99 `readSettings(b)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/sea/`

### `mod/src/main/java/com/geoforge/mod/sea/Afloat.java`
What an entity knows of the wave under it: surface, slope, share, its height a tick ago.
<!-- auto -->
- L6 class `Afloat` — What the sea is for one entity this tick; every entity that ever was in open sea has one (SeaEntityMixin).
- L28 interface `Holder`
- L34 `of(e)` — Null: the flat sea.
- L40 `water(y)` — Is there water at this height, for a place at most a wave away from the surface?
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/sea/SeaRide.java`
Moves whatever floats by what the wave did since its last tick, pushes it down the slope, and places others on the client's wave.
<!-- auto -->
- L15 class `SeaRide` — Whatever is in open sea rises and falls with it.
- L27 `SeaRide()`
- L30 `share(depth)` — The share of a wave's rise and fall so many blocks under the surface.
- L36 `before(e)` — Before an entity that rides on nothing ticks.
- L45 `go(e, sea, a)`
- L70 `look(sea, a, x, z, limit)`
- L80 `feels(e)` — Whose client draws a flat sea swims and rows on one.
- L87 `movesHere(e)` — Does this side say where it is?
- L93 `hook(e, sea, a, limit)` — A hook asks for the blocks all the time: it ticks on the flat sea.
- L105 `after(e)` — After it ticked.
- L115 `carried(e)` — The server throws out who hangs in the air for some seconds: not on a wave.
- L120 — the client: others' boats and creatures, whose places come some ticks late
- L123 `arrives(e, x, y, z)` — Where to put an entity the server says is at x, y, z: as far over this client's wave as it was over the ser...
- L139 `forget(e)`
- L145 `drawn(e)` — After it ticked, on the client: put onto the wave, and the hull laid along it.
- L171 `slide(boat, a)` — Down the slope, and round to lie along the wave: how much a boat turns a tick, degrees.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/sea/SeaSurface.java`
The sea of a level, one a side: looks for what calms it, answers height and slope, null while waves do not count.
<!-- auto -->
- L27 class `SeaSurface` — The surface of a Geoforge overworld's sea, as high as it stands now: what floats asks here, on both sides, ...
- L50 `SeaSurface(level, model, highest)`
- L64 `is(level, model, highest)`
- L67 `of(level)` — The sea whose waves count for entities of this level, ready for this tick; null: the game's flat one.
- L74 `known(level)` — On the client: the sea as the server counts it, though this player sees none.
- L80 `moment()`
- L89 `limit(x, z)` — How high waves may get at a place, trough to crest.
- L92 `surface(x, z, limit, out)` — Height over the flat sea, and how much it rises a block along x and z.
- L96 `now(x, z, limit)` — Only the height; #told: as it was when what just came from the server was sent.
- L97 `told(x, z, limit)`
- L98 `at(x, z, limit, later)`
- L101 `calm(x, z, across, out)` — For the picture: limits of cells of 8 blocks from cell x, z on, across x across.
- L106 `look(cx, cz, own)`
- L137 — the server: waves count while somebody sees them
- L143 `tick(level)` — Before a level ticks.
- L155 `counts()`
- L158 `sees(player, sees)` — A player's client draws waves, or stopped.
- L160 `sees(player)`
- L162 `onStop()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/sea/SeaTest.java`
Dev: `-PseaTest=x,z`, a hundred things on a storm with numbers, then a pier among them.
<!-- auto -->
- L25 class `SeaTest` — Do things stay on the waves, and what does it cost?
- L34 `SeaTest()`
- L36 `init()`
- L45 `step(server, at)`
- L103 `find(sea, x, z)` — The nearest place with waves as high as they get, and 300 blocks of it all around.
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/season/`

### `mod/src/main/java/com/geoforge/mod/season/PlantKinds.java`
Which plant is autumn-coloured, evergreen or grass (`geoforge_plant_kinds.json`).
<!-- auto -->
- L24 class `PlantKinds` — Which plants take which colours of the season: geoforge_plant_kinds.json, one line a tree.
- L25 `PlantKinds()`
- L28 record `Plant` — @param autumn 0xRRGGBB, for Kind#AUTUMN
- L48 `of(state)` — Null: not a plant that takes the season's colour.
- L53 `look(b)`
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/structure/` — Structure placement: rarity, groups, variants, biome matching, jigsaw heights, LOD structures.

### `mod/src/main/java/com/geoforge/mod/structure/JigsawHeights.java`
Reads the fixed start height of jigsaw structures that are not projected onto a heightmap.
<!-- auto -->
- L14 class `JigsawHeights` — Reads the fixed start height of jigsaw structures that are not projected onto a heightmap.
- L15 `JigsawHeights()`
- L18 `absoluteStart(s)` — Absolute start y of a non-projected jigsaw structure, or Integer.MIN_VALUE if not applicable.
- L31 `anchor(v, projected, ctx)` — Start height of a jigsaw structure in a Geoforge world (see JigsawStartHeightMixin): v is the sampled start...
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/LodStructures.java`
Real structures for LODs, before their chunks exist.
<!-- auto -->
- L52 class `LodStructures` — Real structures for LODs, before their chunks exist.
- L53 `LodStructures()`
- L56 class `Foot` — Columns of one structure over its bounding rectangle; top = Integer.MIN_VALUE where it has no block.
- L63 `Foot(x0, z0, w, d)`
- L71 `at(i)` — Where the column's values are, -1 for a column without blocks.
- L77 `pack()` — Keeps only the columns that have blocks; nothing can be put in after that.
- L93 `baseAt(x, z)` — Lowest block of the column, Integer.MAX_VALUE if it has none.
- L94 `put(x, y, z, s)`
- L104 `foot(p, tm)` — The columns of one piece.
- L117 `start(overworld)`
- L118 `stop()`
- L119 `active()`
- L122 `list()` — For checks: every structure kept, as text.
- L129 `report()` — For timing tools: sites built, time, what is kept.
- L136 `gather(x0, z0, x1, z1, step)` — Footprints of the surface structures touching a block rectangle (empty past the given LOD step).
- L139 `gather(x0, z0, x1, z1, step, stop)` — The same, given up (null) between two structures as soon as stop says so.
- L142 `ready(x0, z0, x1, z1, step)` — The same without building anything: null when a structure here has not been built yet.
- L144 `find(x0, z0, x1, z1, step, make, stop)`
- L193 — which sites can hold anything at all
- L197 class `Look`
- L204 `fits(lvl, s, c, key)` — Vanilla asks for the biome last, after the first piece and the exact ground: 97 of 100 sites are given up o...
- L233 `thin(t)` — Leaves of a template just read from its file what an LOD asks for: of every column the two highest blocks a...
- L265 `build(lvl, cp)`
- L293 `piece(p, tm, f)`
- L322 `flatten(e)`
- L331 `skip(s)`
- L337 `template(t, ps, origin, f)`
- L350 `column(feet, x0, z0, size, mats)` — Column query: [top y, base y] or null, and the top block / the block under it in mats[0] / mats[1].
- L356 `row(feet, z0, size, out)` — Of these the ones a row of columns can meet.
- L362 `column(feet, x0, z0, size, mats, range)` — The same into the caller's own array: top y, base y.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/LodTemplates.java`
Structure files for LODs: walks the file's bytes, keeps the top two and lowest blocks of a column and the jigsaws; small two-generation store.
<!-- auto -->
- L38 class `LodTemplates` — Structure templates as LODs need them: of every column the two highest blocks and the lowest, and the block...
- L39 `LodTemplates()`
- L44 — kept templates: two generations, so that finding one takes no lock and keeps no list of who asked last
- L50 `get(id)` — Null when it has not been read yet.
- L56 `put(id, t)`
- L65 `clear()`
- L70 — what is brought up to date, once each
- L71 record `Old` — ---- what is brought up to date, once each
- L76 `update(fixer, type, o, now)`
- L82 `foreign(id)` — The game's fixer knows its own block entities only: for a mod's it logs a long error and gives the data bac...
- L84 `state(blocks, fixer, version, now, t)`
- L95 `data(fixer, version, now, t)`
- L108 class `Unusual` — Something this reader does not know: the game's own way is taken.
- L109 `Unusual(what)`
- L110 `fillInStackTrace()`
- L117 `says(name)` — Block data of the game's own blocks that say nothing about the building: chests, signs, spawners.
- L120 `read(file, blocks, fixer)` — @param file the template as it lies on disk
- L193 `inflate(file)`
- L203 class `Reader` — The parts of a template's file, by walking its bytes.
- L212 `Reader(d)`
- L214 `root()`
- L230 `blocks()`
- L255 `compoundAt(at)`
- L257 `u16()`
- L258 `i32()`
- L259 `i64()`
- L260 `skipName()`
- L262 `name()`
- L269 `skip(type)`
- L285 `tag(type)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/PieceFields.java`
Shifts BlockPos fields of mod structure pieces (those that do not override move) when StructureHeights moves a start; fixes Better Mineshafts shafts rising by the shift.
<!-- auto -->
- L20 class `PieceFields` — Positions other mods keep in their pieces besides the bounding box.
- L21 `PieceFields()`
- L27 `shift(p, dy)`
- L38 `find(c)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/SpreadRandom.java`
Where a random-spread placement puts its site in a cell, without making random sources (same numbers as the game's).
<!-- auto -->
- L9 class `SpreadRandom` — Where in its cell a scattered structure stands.
- L10 `SpreadRandom()`
- L14 `chunk(seed, cx, cz, spacing, separation, mu...)` — Cells of spacing * mul chunks with separation * mul kept free.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/StructureBiomes.java`
Biome-specific structures also spawn in modded biomes of the same kind: a desert temple listed for minecraft:desert also accepts any other desert the Geoforge biome source places.
<!-- auto -->
- L24 class `StructureBiomes` — Biome-specific structures also spawn in modded biomes of the same kind: a desert temple listed for minecraf...
- L25 `StructureBiomes()`
- L40 `widened(s)`
- L42 `clear()`
- L44 `kind(h)`
- L50 `build(ra, picker)` — Call before the levels are created (their structure state reads Structure.biomes()).
- L88 `similar(a, b)` — Same terrain class and close climate (for biomes without a kind tag).
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/StructureGround.java`
Fits the ground to structures: raised under them, cut back around them, rock kept around buried ones.
<!-- auto -->
- L35 class `StructureGround` — Fits the ground to the structures (vanilla's terrain_adaptation, which works on noise density; Geoforge ter...
- L36 `StructureGround()`
- L46 class `Pad` — Per column of the start's surroundings: the ground must reach at least fill and at most cut.
- L59 `clear()`
- L61 — surface
- L64 `gather(gen, sm, chunk)` — The pads that reach into this chunk.
- L75 `pad(gen, st, sm)`
- L85 `build(gen, st)`
- L142 `drop(d10)` — Height the ground gives up over a distance (x10): level at the wall, then steepening to a 45 degree slope a...
- L148 `spread(src, dist, w, d, up)` — Two passes over the grid carry every source height outwards; the winning source of a column is the one that...
- L173 `shape(pads, cs, rim, bx, bz)` — Applies pads (from #gather) to the chunk's sampled heights.
- L218 `standing(gen, st, level)` — Dev check on finished chunks: {columns the start stands on, those with nothing solid within two blocks unde...
- L233 `hanging(gen, st)` — Dev check: share (%) of the columns a start stands on that hang more than a block over the ground, before a...
- L246 — underground
- L248 `keepsRock(st)`
- L255 `rockAround(sm, chunk)` — Rock (true) that caves may not take: a bitset over the chunk column, or null when no such structure is near.
- L280 `restoreRock(rock, chunk, deepslateTop)` — Puts the rock back that was carved out of #rockAround.
- L293 `hollow(sm, chunk)` — The hollow around buried beard_box structures (ancient cities): vanilla's own density term against solid rock.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/StructureGroups.java`
Structure groups ("pools"): several structure sets (e.g. villages from different mods) share one placement grid; at each site exactly one member is picked deterministically (seed + site + group salt), among members whose structures can spawn in the biome there.
<!-- auto -->
- L39 class `StructureGroups` — Structure groups ("pools"): several structure sets (e.g. villages from different mods) share one placement ...
- L40 record `Member`
- L42 class `Group`
- L51 `Group(id)`
- L59 `StructureGroups()`
- L61 — loading
- L63 `loadJson(rm)`
- L78 `build(ra)` — Resolve groups against the live registries.
- L104 `clear()`
- L106 `parse(id, o, sets)`
- L134 `autoVillages(ra, sets, used)`
- L150 — placement
- L152 `isMember(p)`
- L155 `candidate(p, seed, cx, cz, spacingMul)` — Group grid candidate chunk for the cell containing (cx,cz), with the global spacing multiplier applied.
- L162 `settlementSuitable(elev, slope, kind, riverDist, ice, se...)` — Villages go where people settle: gentle ground below the high mountains; valleys and coasts preferred.
- L170 `isSettlementGroup(g)`
- L173 `siteHasMember(g, seed, cx, cz, biome)` — Whether some member of the group is placed at site chunk (cx,cz) for the given surface biome.
- L184 `pickedHere(p, seed, cx, cz)` — True if this placement's member is the one picked at site chunk (cx,cz).
- L203 `valid(m, biome)`
- L208 `pick(g, h, biome)`
- L222 `groups()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/StructureHeights.java`
Start heights of all structures, modded types included.
<!-- auto -->
- L22 class `StructureHeights` — Start heights of all structures in Geoforge worlds (StructureHeightMixin wraps Structure.generate).
- L23 `StructureHeights()`
- L28 `generate(s, ctx, original)`
- L65 `settle(s, st, g, cx, cz)` — The start height was taken at the chunk corner: sit on the ground of the first piece / stay under it on ste...
- L93 `hasEntrance(st, g)` — A shaft that comes up on purpose: a tall narrow piece reaching the ground.
- L102 `span(st)`
- L108 `move(st, dy)`
- L115 `open(c)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/StructureRarity.java`
Structure rarity for Geoforge worlds. A planet-sized world with 32 m blocks should not be as crowded as vanilla, so every random_spread structure set gets a spacing multiplier = global "Spacing" setting x its category's multiplier x an optional per-set override.
<!-- auto -->
- L37 class `StructureRarity` — Structure rarity for Geoforge worlds.
- L38 `StructureRarity()`
- L40 enum `Category`
- L41 `SETTLEMENT("Settlements", 3.0, 0xFFE8C040)`
- L42 `SURFACE(dungeons", 3.0, 0xFFE05030)`
- L43 `UNDERGROUND("Underground", 2.0, 0xFFA070E0)`
- L44 `WATER(coast", 2.5, 0xFF40B0F0)`
- L50 `Category(label, def, color)`
- L51 `key()`
- L54 record `SetInfo`
- L55 record `Site`
- L67 `file()`
- L69 `load()`
- L91 `save()`
- L120 `clamp(v)`
- L122 `category(c)`
- L127 `setCategory(c, v)`
- L133 `mul(p)` — Multiplier for a placement (category x set override); 1 for unknown placements or outside Geoforge worlds.
- L138 `sets()`
- L141 `build(ra)` — Classify all structure sets of the live registries.
- L164 `rebuildMultipliers()`
- L170 `clear()`
- L172 `classify(setId, structures)`
- L202 — preview
- L209 `sites(level, x0, z0, x1, z1, limit)` — Structure sites (placement chunks whose biome suits one of the set's structures) in a game-coordinate recta...
- L216 interface `SurfaceBiome`
- L217 interface `DepthBiome`
- L218 interface `Datum`
- L224 `sites(state, possible)` — Sites in a rectangle, for any biome lookup (the world-creation preview has no level).
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/StructureSurvey.java`
Dev check (`-PstructureSurvey=n`): how starts sit on the ground, vanilla against Geoforge.
<!-- auto -->
- L34 class `StructureSurvey` — Dev check (-PstructureSurvey=n): builds every structure n times on vanilla terrain and on Geoforge terrain,...
- L35 `StructureSurvey()`
- L37 record `Site`
- L38 record `World`
- L40 `run(server, n)`
- L95 `chunks(server, n, cx, cz)` — Dev check (-PstructureChunks=n): n surface structures on uneven ground in finished chunks: how much of thei...
- L131 `hang(g, st)`
- L136 `height(w, x, z, floor)`
- L141 `one(w, server, s, q, seed)` — First piece against the surface and the solid ground at its centre, ground relief under it, share of pieces...
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/structure/StructureVariants.java`
Variant pools for structures that other mods replace in code (YUNG's strongholds, mineshafts, fortresses, monuments) or by overriding the vanilla file: the host structure keeps its vanilla placement, and at each of its sites one of host + variants is picked at random. The variants' own structure sets are switched off.
<!-- auto -->
- L29 class `StructureVariants` — Variant pools for structures that other mods replace in code (YUNG's strongholds, mineshafts, fortresses, m...
- L30 record `Pool`
- L36 `StructureVariants()`
- L38 `loadJson(rm)`
- L50 `build(ra)`
- L83 `clear()`
- L85 `suppressed(p)`
- L88 `poolOf(s)` — The pool hosted by this structure, or null.
- L91 `order(p, seed, cx, cz)` — Members in the order to try at this site: a random first pick, then the others (if the pick's biomes don't ...
<!-- /auto -->

## `mod/src/main/java/com/geoforge/mod/world/` — **Chunk generation:** GeoChunkGenerator plus its passes (surface, caves, ores, decoration, roads, snow, trees) and per-world state.

### `mod/src/main/java/com/geoforge/mod/world/CarveGuard.java`
Per-thread guard used while Geoforge runs the vanilla carvers: blocks may not be carved within a few blocks of the surface, except where caves really open: a share of carver starts (many in limestone, few in soft sediments) may break through, and only where the ground lets a passage meet daylight - valley sides and cliff feet, where a level passage runs out of the slope, and in karst also dolines on flat ground.
<!-- auto -->
- L9 class `CarveGuard` — Per-thread guard used while Geoforge runs the vanilla carvers: blocks may not be carved within a few blocks...
- L20 `get()`
- L21 `set(g)`
- L24 `blocked(x, y, z)` — True if carving at (x,y,z) must be refused.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/Caverns.java`
Deep cave system (runs after the vanilla carvers). Caves grow with depth below the local datum: small chambers from ~60 blocks down, large halls a few hundred blocks down, and enormous caverns (hundreds of blocks across and 100+ tall) around the middle of the crust, shrinking again towards bedrock.
<!-- auto -->
- L21 class `Caverns` — Deep cave system (runs after the vanilla carvers).
- L22 `Caverns()`
- L32 `highest(minSurf, datum)` — No cave above this height, for a chunk whose lowest ground is at minSurf.
- L35 class `Field` — The shape of the caves: open where the value is above 0.
- L43 `Field(seed)`
- L52 `levels(datum, y0, ny)` — The heights to look at: y0, y0 + CY ...
- L55 `levels(datum, y0, ny, every)` — every: the small caves' every height; else, for wide columns far off, every second one there, too.
- L71 `column(x, z, v, at, stride)` — Writes the values of one column to v[at], v[at + stride] ...; false when nothing near it is open.
- L107 `apply(gen, chunk, datum)`
- L171 `rock(st)`
- L177 class `Carver` — Turns rock blocks of one section at a time into air.
- L183 `open(s)`
- L190 `carve(x, y, z)`
- L212 `octaves(seed, n)`
- L218 `fbm3(oct, x, y, z)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/Datum.java`
Thread-local "current datum" (game y of the local base level). While set, vertical anchors resolve relative to a virtual vanilla column centred on the datum (see VerticalAnchorMixin).
<!-- auto -->
- L7 class `Datum` — Thread-local "current datum" (game y of the local base level).
- L8 `Datum()`
- L13 `get()`
- L16 `set(y)` — Sets the datum and returns the previous value (restore it in a finally block).
- L23 `restore(prev)`
- L26 `offset()` — Offset to add to a vanilla absolute y (vanilla sea level 63 maps onto the datum).
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/DeepDecoration.java`
Cave-biome decoration below the vanilla column. Vanilla features resolve their height ranges against a virtual 384-block vanilla column around the datum, but Geoforge's underground is ~1000 blocks deep, so lush caves, dripstone, deep dark and modded cave biomes deeper than ~130 blocks below the datum stayed bare.
<!-- auto -->
- L32 class `DeepDecoration` — Cave-biome decoration below the vanilla column.
- L33 `DeepDecoration()`
- L39 record `Plan`
- L42 `plan(gen, level)`
- L84 `apply(gen, level, chunk, datum)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/DeepOres.java`
Ores of the deep crust. Vanilla's ore features keep their own curves (diamonds are best around y -59 in lowlands) and end 127 blocks below the datum. Below them there is only a thin scatter, until magma appears in the rock: from there every ore gets more and more common down to bedrock.
<!-- auto -->
- L25 class `DeepOres` — Ores of the deep crust.
- L26 `DeepOres()`
- L37 `soft(r)` — Regional richness; beyond 4 (ore districts) it counts less, so a district doesn't turn into solid ore down ...
- L40 record `Ore`
- L53 `apply(gen, chunk, datum)`
- L100 `vein(secs, ore, cx, cy, cz, x0, z0, minY, h)` — A compact, irregular clump: a walk that keeps turning back to its centre.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/FastFeatures.java`
Direct versions of the few decoration features that cost the most. They reach their look by brute force - thousands of overlapping blobs, noisy spheres or simulated spreading per chunk; the result (a lined cave, a replaced rock layer, sculk patches) is drawn here in one pass over the chunk's own blocks.
<!-- auto -->
- L41 class `FastFeatures` — Direct versions of the few decoration features that cost the most.
- L42 `FastFeatures()`
- L47 enum `Kind`
- L49 record `Plan`
- L56 class `Work` — Per chunk being decorated: what is done already, and the cave air of the chunk and one column around it.
- L67 `begin(chunk, datum)`
- L75 `finish(level)` — After the deep decoration: deep parts whose slab was skipped there.
- L81 `end()`
- L87 `handle(pf, level, origin, random, deep)` — Runs the direct version if there is one; true = the original must not run.
- L109 `plan(pf, level)`
- L148 — rock layers
- L150 `layer(w, level, pf, p)` — ------------------------------------------------------------------ rock layers Replaces the target rocks fr...
- L190 `oreLayer(w, level, p, random)` — Big "ore" blobs strewn on the surface to change the bedrock: an uneven skin of the new rock.
- L208 — caves
- L211 `col(x, z)`
- L214 `mask(w, level)` — One bit per block of underground air, for the chunk and the columns next to it (read only).
- L251 `airColumns(sec, w)` — Air of a whole section as 16 bits per column, read in storage order; false if it has a global palette.
- L264 `bits(w, col, y0)` — 16 bits of a column starting at bit y0 (may be negative or past the end: no air there).
- L273 `lostBlocks()`
- L285 `lostCaves(w, level, deep)` — YUNG's lost caves: sand on the floors with sandstone below, layered sandstone in walls and ceilings.
- L322 `biome(level, id)`
- L329 `sculk(w, level, deep)` — Deep dark: patches of sculk on floors, walls and ceilings, veins around them, sensors, shriekers and cataly...
- L371 `veins(w, secs, x, yy, z)` — Veins on the open faces of a block (they sit in the air next to it); only inside the chunk.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/FeatureBudget.java`
Per-feature try budget in Geoforge worlds.
<!-- auto -->
- L15 class `FeatureBudget` — Per-feature try budget in Geoforge worlds.
- L16 `FeatureBudget()`
- L21 `current()`
- L24 `enter(pf, level)` — Sets the factor for the feature about to run; returns the previous one (restore in finally).
- L42 `pointless(pf, level, pos)` — True if the feature cannot place anything in this chunk: Blooming Nature's puddles make 3744 tries per chun...
- L58 `set(f)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/GeoChunkGenerator.java`
Geoforge planet generator. Extends NoiseBasedChunkGenerator (made extendable via access widener) so carvers (CarvingContext) and mods that expect a noise generator keep working, but replaces terrain fill, biomes, surface and heights with the macro-model driven implementation.
<!-- auto -->
- L47 class `GeoChunkGenerator` — Geoforge planet generator.
- L64 `GeoChunkGenerator(settings, biomes, noise)`
- L72 `settings()`
- L74 `biomesForCodec()`
- L76 `geoBiomes()`
- L79 `effectiveSettings()` — Settings with the effective seed (explicit seed, or the world seed when 0).
- L84 `model()`
- L99 — dune fields only in sandy biomes
- L102 class `Sand` — One thread's: neighbours mostly share their patch, so the last answer is kept beside the map.
- L105 `Sand(m)`
- L110 `isSandy(h)` — True for biomes whose surface is loose sand (vanilla desert, sandy modded deserts and dune biomes).
- L117 `installSandMask(m)`
- L132 `initSeed(seed)` — Called with the world seed before any generation; kicks off the model build.
- L142 `codec()`
- L145 `createState(lookup, randomState, seed)`
- L151 — per-thread scratch
- L154 class `Scratch`
- L167 `onCoarseGround(what)` — For LODs: whatever asks this generator for heights on this thread meanwhile gets the ground of far tiles (c...
- L179 `sampler()`
- L186 `datumAt(gx, gz)`
- L193 `siteTerrain(gx, gz)` — Surface biome at a game position, or null if no Geoforge world is active.
- L201 `surfaceBiomeAt(gx, gz)`
- L209 — dimensions
- L210 `getMinY()` — ------------------------------------------------------------------ dimensions
- L211 `getGenDepth()` — ------------------------------------------------------------------ dimensions
- L212 `getSeaLevel()` — ------------------------------------------------------------------ dimensions
- L215 `getSpawnHeight(level)`
- L219 — biomes
- L221 `createBiomes(randomState, blender, sm, chunk)` — ------------------------------------------------------------------ biomes
- L277 — terrain fill
- L283 `fillFromNoise(blender, randomState, sm, chunk)`
- L365 — surface
- L367 `buildSurface(region, sm, randomState, chunk)` — ------------------------------------------------------------------ surface
- L478 `alpineFlowersAndFalls(chunk, cs, m, seed, snow, province, c...)` — Alpine meadows get flowers just below and above the treeline; and where a rock wall drops into a humid vall...
- L533 — carvers (datum per start chunk)
- L535 `applyCarvers(region, seed, randomState, biomeManager)` — ------------------------------------------------------------------ carvers (datum per start chunk)
- L630 `skipCarver(h)`
- L640 `disableCarver(h, ex)`
- L646 class `LavaLevel`
- L654 class `GeoCarvingContext` — Carving context that answers top materials from our surface table instead of vanilla surface rules.
- L655 `GeoCarvingContext(gen, ra, h, rs)`
- L660 `topMaterial(Function<BlockPos, biome, chunk, pos,...)`
- L667 — features & structures with datum
- L669 `applyBiomeDecoration(level, chunk, sm)` — ------------------------------------------------------------------ features & structures with datum
- L700 `createStructures(ra, state, sm, chunk, tm)`
- L710 — heights
- L712 `getBaseHeight(x, z, type, level, rs)` — ------------------------------------------------------------------ heights
- L727 `groundAt(x, z)` — First free y over the solid ground / over ground or water (allocation free, no heightmap type).
- L728 `topAt(x, z)`
- L731 `getBaseColumn(x, z, level, rs)`
- L745 `addDebugScreenInfo(list, rs, pos)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/GeoCodecs.java`
Codec for GeoSettings (stored in level.dat inside the generator).
<!-- auto -->
- L9 class `GeoCodecs` — Codec for GeoSettings (stored in level.dat inside the generator).
- L10 `GeoCodecs()`
- L12 record `MapSize`
- L13 record `Spawn`
- L14 record `Resources`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/GeoState.java`
Process-wide state for the active Geoforge world (one integrated/dedicated server at a time).
<!-- auto -->
- L6 class `GeoState` — Process-wide state for the active Geoforge world (one integrated/dedicated server at a time).
- L7 `GeoState()`
- L18 `datumOffset(gx, gz)` — datum - 63 at a game position (0 when not in a Geoforge world).
- L25 `reset()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/Geothermal.java`
Geothermal post-pass (after carvers and ores): with depth below the datum and the local geothermal factor, replaces stone/deepslate with magma and fills deep cave air with lava. Only touches its own chunk.
<!-- auto -->
- L16 class `Geothermal` — Geothermal post-pass (after carvers and ores): with depth below the datum and the local geothermal factor, ...
- L17 `Geothermal()`
- L26 `factor(m, bx, bz)` — Local geothermal factor 0.5..1.5 (times the strength setting), at a block position.
- L31 `lift(factor)` — Blocks the zone is lifted in hot crust (0 in normal and cold crust).
- L34 `magmaY(m, bx, bz)` — Level where magma starts to appear in the rock at a block position.
- L37 `lavaY(m, bx, bz)` — Top of the lava zone at a block position (Integer.MIN_VALUE when geothermal is off).
- L48 class `View` — One section's blocks as classes, looked up once per palette entry (tags and block sets are slow to ask for ...
- L53 `open(s)`
- L55 `at(x, y, z)`
- L62 `set(x, y, z, s)`
- L67 `classOf(s)`
- L72 `exposed(x, y, z)`
- L79 `apply(gen, chunk, datum)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/KarstRivers.java`
Water under limestone (after the carvers, own chunk only): underground rivers winding at the regional water table, a few blocks deep with an air gap and dripstone above; where the ground dips close to them the roof is gone (karst windows) and where they meet a valley side they spill out as springs.
<!-- auto -->
- L23 class `KarstRivers` — Water under limestone (after the carvers, own chunk only): underground rivers winding at the regional water...
- L24 `KarstRivers()`
- L31 `apply(gen, chunk, datum)`
- L57 — cenotes
- L78 — underground rivers
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/LavaTubes.java`
Lava tubes on the flanks of shield and strato volcanoes: drained lava channels a few blocks under the surface, running from near the summit down the slope (Hawaii, Iceland, Lanzarote). Basalt-lined, with collapsed skylights.
<!-- auto -->
- L16 class `LavaTubes` — Lava tubes on the flanks of shield and strato volcanoes: drained lava channels a few blocks under the surfa...
- L17 `LavaTubes()`
- L22 `apply(gen, chunk, cs)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/LocalRain.java`
Answers the game's rain and thunder questions place by place (world setting "local weather"); commands take over.
<!-- auto -->
- L22 class `LocalRain` — Rain where the air is wet enough (world setting "local weather"): what the game's own questions are answere...
- L33 `LocalRain()`
- L36 `model(level)` — The planet of a level whose rain is asked place by place just now; null: the game's own weather.
- L44 `held(level)` — A command holds the weather: rain, thunder or clear for everyone, or it is just fading out.
- L49 `cells(weather)`
- L56 `at(level, m, pos, storm)` — How hard it rains or snows at a place, 0 to 1, or with storm the thunderstorm over it.
- L64 `raining(level, pos, everywhere)` — The game's "is it raining" for a place; everywhere: what it would say for the whole world.
- L69 `thundering(level, pos, everywhere)`
- L75 `tick(level)` — Tells the clients when a command takes the weather or gives it back.
- L83 `isHeld()`
- L85 `reset()`
- L87 `onStop(server)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/ModelCache.java`
Builds (once) and caches world models keyed by the macro settings hash. The model is a deterministic function of the settings, so client and server rebuild identical models independently.
<!-- auto -->
- L15 class `ModelCache` — Builds (once) and caches world models keyed by the macro settings hash.
- L16 `ModelCache()`
- L24 `key(s)` — Macro data depends only on the macro hash; spawn/biome/structure settings are applied by a cheap wrapper.
- L26 `request(s)`
- L36 `get(s)` — Blocks until the model is available.
- L40 `isReady(s)`
- L45 `cacheDir()`
- L49 `build(s)`
- L82 `prune()` — Keep the four most recent cached models.
- L84 `prunePictures()` — Pictures of the planet are small: the eight used last stay.
- L86 `prune(kind, keep)`
- L94 `build0(s, t0)`
- L109 `clear()` — Drop models no longer needed (e.g. after leaving a world) to free memory.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/OreContext.java`
Per-thread decoration context so the ore wrapper knows which chunk/model it is decorating.
<!-- auto -->
- L14 class `OreContext` — Per-thread decoration context so the ore wrapper knows which chunk/model it is decorating.
- L24 `OreContext(model, mapX, mapZ)`
- L26 `set(m, gameX, gameZ)`
- L27 `clear()`
- L28 `get()`
- L38 `isSurfaceLavaLake(pf, level)` — True for the vanilla (and look-alike) surface lava lake placed features.
- L54 `categoryOf(pf)` — Ore category of a placed feature, or null when it is not an ore feature.
- L59 `compute(pf)`
- L73 `skipCliffPaint(pf, level)` — Features that paint other rock onto exposed cliffs (Nature's Spirit's *_cliff: terracotta, granite, kaolin....
- L90 `multiplier(c)` — Ore attempt multiplier for this chunk (orePerOre overrides applied by OreOverrides).
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/OreOverrides.java`
Optional per-ore-category multipliers from config/geoforge/ores.json, e.g. {"diamond": 0.5, "coal": 2}. Written with defaults on first load. Applied on top of province richness (the 15% floor still applies first).
<!-- auto -->
- L18 class `OreOverrides` — Optional per-ore-category multipliers from config/geoforge/ores.json, e.g. {"diamond": 0.5, "coal": 2}.
- L25 `OreOverrides()`
- L27 `factor(c)`
- L29 `load()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/Perf.java`
Lightweight per-stage timing counters (nanoseconds).
<!-- auto -->
- L6 class `Perf` — Lightweight per-stage timing counters (nanoseconds).
- L7 `Perf()`
- L14 `record(stage, nanos)`
- L19 `report()`
- L36 `feature(pf, nanos)`
- L39 `topFeatures(n, java.util.function.Function<Object...)` — Top-n features by total time, ids resolved through the given registry lookup.
- L46 `reset()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/PlacementLoop.java`
Walks a placed feature's modifiers with plain loops. Vanilla chains them as flat-mapped streams, thousands of short-lived ones per chunk. The order is the stream's (each position goes all the way through before the next one is drawn), so the random numbers and the result are the same.
<!-- auto -->
- L31 class `PlacementLoop` — Walks a placed feature's modifiers with plain loops.
- L32 `PlacementLoop()`
- L37 `run(ConfiguredFeature<?, feature, mods, i...)`
- L82 `scan(s, level, from)` — As EnvironmentScanPlacement.getPositions: the first place that fits on the way up or down, null if none does.
- L97 `computeValue(c)`
- L100 `nearOpenGround(ctx, p)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/RainCheck.java`
Server self-test of local rain (-Prain): farmland, thunder, command override, cost per tick.
<!-- auto -->
- L21 class `RainCheck` — Debug (-Pselftest=1,0,0 -Prain): the game's own rain questions at a rainy and a dry place, and what answeri...
- L22 `RainCheck()`
- L24 `run(server)`
- L37 `places(server, level)`
- L60 interface `Want`
- L66 `find(level, m, what, want)` — A place with what is wanted, in a biome that knows rain (not snow, not none), three blocks above the ground.
- L90 `farm(level, m, at, rain)`
- L106 `cost(level, around)` — What a tick asks of 625 loaded chunks (view distance 12): the chunk's rain and thunder and one block's prec...
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/Roads.java`
Country roads between settlements. Village sites come from the settlement group's placement grid (same choice as the structure itself: grid candidate, terrain suitability, a member that fits the biome).
<!-- auto -->
- L25 class `Roads` — Country roads between settlements.
- L26 `Roads()`
- L34 record `Link` — One road link and the rectangle its route stays in.
- L39 `clear()`
- L41 `cell(k, l)`
- L43 `links(gen, g, seed, mul, k, l, linkMax)`
- L57 `path(gen, k)`
- L59 `sampler(m)`
- L65 `settlements()`
- L71 `site(gen, g, seed, mul, k, l)` — Village site (block x,z) of grid cell (k,l), or null.
- L88 `paint(gen, chunk, cs, rim, seed)` — Paint the roads crossing this chunk.
- L153 `sitesIn(gen, seed, x0, z0, x1, z1, margin)` — Village sites {x, z, k, l} whose centre lies in the block rectangle grown by margin (LODs).
- L168 `pathsIn(gen, seed, x0, z0, x1, z1)` — Routed road polylines crossing the block rectangle (same routes the chunks paint; LODs).
- L186 `debugSummary(gen, seed, x, z, r)` — Dev summary: village sites and road links within r grid cells of a block position.
- L215 `nearest(gen, g, seed, mul, a, maxD)`
- L227 `route(m, a, b)` — A* route on a 32-block grid between two sites; returns a smoothed polyline {x0,z0,x1,z1,...} or empty.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/ScatterReplay.java`
Fast exact replay of the "tens of thousands of darts" rock features.
<!-- auto -->
- L44 class `ScatterReplay` — "Throw tens of thousands of darts, place a block where a test over the blocks around holds" (Nature's Spiri...
- L46 class `Node` — Compiled test: matching_blocks = bit test at an offset; negative kinds are combinations.
- L63 class `No`
- L66 `of(pf)` — The replay of a feature, or null if it is not of this kind.
- L70 `ScatterReplay(pf)`
- L111 `constant(c)`
- L117 `uniform(p)`
- L122 `compile(p)`
- L143 `mask(s)`
- L156 class `Win` — Reused per thread: the window of block classes around the chunk, and the open positions.
- L167 `read(w)` — Reads the blocks of the window into its bits.
- L203 `put(w, q, y, c)` — Adds the classes c to the block at height y (from the window's floor) of column q.
- L211 `bits(a, row, y)` — 64 bits of a row, from height y on.
- L217 `holds(n, w, q, y)` — The test for the 64 heights from y on of column q, one bit each.
- L227 `open(w, q, y, n)` — Where the block would be placed and change something, for the n (up to 64) heights from y on of column q.
- L233 `run(level, origin, random, gen)` — Runs the feature for the chunk at origin; false = not possible here, run the original.
- L350 — dev check
- L355 `check(level, origin, random, gen)`
- L375 `update(w, x, y, z)` — Tests the positions again that look at (x,y,z); returns the change in open positions.
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/SeasonCheck.java`
Self-test `-Pseasons`: date, temperature, cost and wine against what they should be.
<!-- auto -->
- L17 class `SeasonCheck` — Debug (-Pselftest=1,0,0 -Pseasons): the date, the temperature through the year and Vinery's wine, against w...
- L18 `SeasonCheck()`
- L20 `run(server)`
- L35 `check(ok, what)`
- L36 `near(want, got, by, what)`
- L38 `date(server, day)`
- L43 `climate(server, level)`
- L79 `wine(server, level)` — Vinery by reflection: it is not there when this is compiled.
- L110 `date(server, 0)`
- L114 `component(s, type)`
- L119 `call(c, name, args)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/SelfTest.java`
Dev self-test (-Dgeoforge.selftest=radiusChunks[,centerX,centerZ]): generates a square of chunks to FULL, reports timings, writes a top-down PNG and biome histogram, then stops the server.
<!-- auto -->
- L26 class `SelfTest` — Dev self-test (-Dgeoforge.selftest=radiusChunks[,centerX,centerZ]): generates a square of chunks to FULL, r...
- L27 `SelfTest()`
- L30 `oreReport(level, cx0, cz0, r)` — Counts ore blocks in the fully decorated inner chunks and logs them next to the province multipliers.
- L67 `caveReport(level, cx0, cz0, r)` — Air fraction per 100-block depth band below the datum, and surface breaches, over the inner chunks.
- L151 `caveCensus(level, gen)` — Share of each cave biome by depth, over land all over the planet: 300 places, 9 cave regions in each.
- L185 `lodGenerator(gen)` — The LOD generator, or null (said in the log) when Distant Horizons is not in this run.
- L197 `groundReport(level, gen, cx0, cz0, r)` — Snow depth and ice, white ground in chunks vs LOD, rock over geodes, hot rock by depth.
- L272 `oreDepthReport(level, cx, cz, r)` — Ores by height: blocks per 10 000 rock blocks, and how much of it is exposed in caves; plus what lines spec...
- L352 `slice(level, cx, cz, r)` — Picture: a vertical cut through the world from the surface to bedrock, caves black, ores in bright colours.
- L373 `mouthReport(level, gen, cx, cz, r)` — Cave mouths: ground that is missing where the terrain model has it, and whether water stands at the edge.
- L399 `sideBySide(level, gen, cx, cz, r)` — Picture: real chunks (left) and the LOD generated for the same ground (right), from above.
- L433 `lodEditTest(level, cx, cz)` — Distant Horizons chunk filter: which changes mark a chunk for conversion.
- L453 `biomeCensus(level, cx0, cz0)` — Surface biome histogram over the whole map (land only) plus a local 250 km square.
- L473 `structureReport(level, cx0, cz0, r)` — Counts structure starts (STRUCTURE_STARTS status only, cheap) in a (2r+1)^2 chunk square.
- L505 `travel(server, speeds, radius)` — Travel benchmark (-Dgeoforge.selftest.travel=speeds): a simulated player flies in a straight line at each s...
- L590 `treeReport(level, gen, cx0, cz0, r)` — Tree cover of the real (decorated) chunks against the LOD of the same ground, per biome: share of columns u...
- L595 `treeSurvey(level, gen, n)` — Tree survey (-Dgeoforge.selftest.treeSites=n): the tree report over n random land sites, per biome.
- L631 `lodStructureReport(level, cx0, cz0, r)` — LOD structures vs the real chunks: footprints found, build time, and how well the LOD column tops match.
- L680 `treeReport(level, gen, cx0, cz0, r, Map<String, ...)`
- L775 `dhBench(server)` — DH LOD benchmark (-Dgeoforge.selftest.dhbench=true): time the LOD computation per detail level.
- L803 `loadAll(server, level, cx, cz, r)` — Request a square of chunks at once and wait for all of them.
- L817 `fingerprint(level, cx0, cz0, r, file)` — One line per 16x16x16 section that is not all air: position, hash of its blocks, hash of its biomes.
- L834 `cpuTime()`
- L838 `run(server)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/SnowModel.java`
Where snow lies. Not a height cut-off: a score from the temperature at true altitude and dryness, then terrain: steep faces shed snow (bare rock walls), pole-facing (shaded) slopes keep more, convex crests are wind-scoured, hollows and couloirs collect drifts, plus small-scale patchiness.
<!-- auto -->
- L16 class `SnowModel` — Where snow lies.
- L17 `SnowModel()`
- L26 `score(m, gx, gz, y, slope, curv, dhdz, seed)` — @param slope  rise per block (max of the two axes' central differences) @param curv   Laplacian of the surf...
- L50 `layers(score, onLeaves)` — Snow layers (1-8) lying on a column with this score: a dusting at the snow line, knee-deep drifts in cold c...
- L57 `deepen(level, chunk)` — After the vanilla freeze step: turn its single snow layers into real snow depth.
- L84 `put(cx, cz, scores)`
- L88 `get(cx, cz)`
- L89 `drop(cx, cz)`
- L90 `clear()`
- L92 `key(cx, cz)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/Springs.java`
Springs in cave walls where they form, replacing vanilla's random water and lava springs (see OreContext): water: rain soaking down through the rock runs out of the walls of passages above the water table - common under wet country, most of all in limestone, absent under deserts and permafrost; lava: only in hot rock - the band above the lava zone (Geothermal) and the roots of volcanic arcs and hotspots.
<!-- auto -->
- L28 class `Springs` — Springs in cave walls where they form, replacing vanilla's random water and lava springs (see OreContext): ...
- L29 `Springs()`
- L33 `apply(gen, level, chunk, datum)`
- L106 `isRock(s)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/SurfaceBuilder.java`
Surface materials per biome (table override -> built-in defaults by biome id/tags), plus climate/slope rules.
<!-- auto -->
- L22 class `SurfaceBuilder` — Surface materials per biome (table override -> built-in defaults by biome id/tags), plus climate/slope rules.
- L23 `SurfaceBuilder()`
- L26 record `Spec` — cover: 0 open, 1 conifer forest, 2 broadleaf forest, 3 dry country (ground-cover patches).
- L41 `spec(h, picker)`
- L48 `block(id, def)`
- L53 `build(h, picker)`
- L95 `column(m, spec, cs, idx, gx, gz, slope, out,...)` — Materials for one column.
- L103 `column(m, spec, cs, idx, gx, gz, slope, out,...)` — As above, with terrain inputs for the snow model (see SnowModel); the snow score is written to snowOut[0] w...
- L274 `iceLayer(d, thick, jitter)` — Block of an ice sheet d blocks below its surface: wind-packed snow, then glacier ice, old blue ice at depth.
- L279 — rock exposures
- L297 `peakRock(sp)`
- L300 `hornProvince(gx, gz, seed)` — Palette of the peaks and towers around a place: one rock per group of peaks, with ragged contacts.
- L310 `rockProvince(lith, hard, arc)` — Rock province of a chunk: 0 limestone, 1 crystalline, 2 schist, 3 volcanic (columnar basalt), 4 chalk.
- L317 `outcrop(sp, gx, gz, m, hsh)` — Rock of granite tors and inselbergs (red arkose in deserts, grey granite elsewhere, lichen in wet country).
- L326 `wallRock(province, sp, gx, y, gz, seed, m)` — Rock on an exposed wall: the landform's own rock where it has one, else the province's strata.
- L344 `redRock(gx, y, gz, seed)` — Sandstone of the buttes and red canyons: one orange-red rock, dark streaks running down the faces, a thin p...
- L356 `paleRock(gx, y, gz, seed)` — Pale grey limestone of the Alpstein and the scars of the Dales: massive, clean faces, faint beds.
- L365 `scarRock(gx, y, gz, seed)` — Weathered grey limestone of the Dales' scars.
- L372 `stony(gx, gz, seed)` — Patches of stones on desert floors, 5-25 blocks wide with ragged edges: about -1 to 1, high = gravel.
- L382 `desertRock(gx, y, gz, seed)` — Weathered rock of the desert ranges: brown ophiolite in most, grey-buff limestone in the others; low contra...
- L396 `polygon(gx, gz, seed)` — Frost-sorted polygons (~5 blocks): 0 = stony trough on the cell border, 1/2 = moss or grass centre.
- L415 `rock(province, gx, y, gz, seed)` — Bedrock exposed on a cliff or steep wall at (gx, y, gz): folded and tilted beds 2-9 blocks thick, each bed ...
- L433 `scree(province, h)` — Talus/scree at the foot of rock walls.
- L440 `band(y, seed)`
- L446 `temperatureAt(m, gx, y, gz)` — Height-adjusted temperature helper for logging/debug.
- L450 `lapse()`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/SurfaceDetails.java`
Small things placed with the surface, inside the chunk only (no neighbours needed): boulders on scree and slide debris, charred snags and fallen trunks in burns and windthrow, palms and reeds at oases, coral, kelp and seagrass on the sea floor, bubbling hot springs and geyser vents, fumarole pits, and basalt column steps on volcanic shores.
<!-- auto -->
- L19 class `SurfaceDetails` — Small things placed with the surface, inside the chunk only (no neighbours needed): boulders on scree and s...
- L20 `SurfaceDetails()`
- L28 `apply(chunk, cs, m, seed, province, scree, ...)`
- L67 `coldLog(m, gx, gz)`
- L71 `air(c, p, x, y, z)`
- L74 `boulder(c, p, gx, y, gz, province, m, h)` — A fallen rock: one block, or a 2-3 block cluster, of the local rock; mossy in wet country.
- L87 `snag(c, p, gx, y, gz, h)` — A dead, charred trunk left standing after a fire.
- L96 `log(c, p, x, z, bx, bz, cs, h, wood, root...)` — A fallen trunk lying on the ground (3-6 blocks), with an upturned root plate after a windthrow.
- L118 `oasis(c, p, x, z, bx, bz, cs, h, u)` — Date palms around the spring, reeds at the water's edge.
- L134 `palm(c, p, gx, y, gz, h)`
- L153 `fumarole(c, p, gx, y, gz)` — Sulphur-crusted pit with glowing rock at the bottom.
- L160 `geyser(c, p, gx, y, gz)` — Geyser vent: a sinter cone with a water-filled throat bubbling from below.
- L171 `bubbles(c, p, gx, y, gz, wy)` — Hot spring vents: rising bubbles from the pool floor.
- L180 `kelp(c, p, gx, y, gz, depth, h)`
- L188 `seagrass(c, p, gx, y, gz, depth, h)`
- L196 `causeway(c, p, gx, y, gz, seed)` — Polygonal basalt columns stepping down to the sea (Giant's Causeway, Staffa).
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/TravelGovernor.java`
Keeps fast travel (elytra, vehicles, modded aircraft at up to 100+ blocks/s) inside what chunk generation can supply, so a player never outruns the world and the server never piles up half-generated chunks until it runs out of memory.
<!-- auto -->
- L34 class `TravelGovernor` — Keeps fast travel (elytra, vehicles, modded aircraft at up to 100+ blocks/s) inside what chunk generation c...
- L35 `TravelGovernor()`
- L40 record `Track`
- L44 `load()`
- L70 `reset()`
- L72 `lowMemory()`
- L78 `tick(server)`
- L130 `slow(p, mover, factor)`
- L139 `hold(p, mover, safe)`
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/TreeCalibration.java`
How many tree placements really reach the tree feature, per biome and tree type, per chunk of that biome's ground.
<!-- auto -->
- L22 class `TreeCalibration` — How many tree placements really reach the tree feature, per biome and tree type, per chunk of that biome's ...
- L23 `TreeCalibration()`
- L35 `rejected(b, tc)` — The cover factor (treeline, stand age, disturbance, walls) refused the placement.
- L38 `placed(b, tc)` — The tree feature grew the tree.
- L43 `counters(b, tc)`
- L56 class `Used` — The counts of a biome as the LODs use them: a copy taken once enough of it is known and again each time the...
- L59 `Used(area)`
- L62 `perChunk(tc)` — Measured placements of a tree type per chunk of the biome's ground.
- L68 `success(tc)` — Measured share of placements the tree feature completes once the cover factor let them through (the ground ...
- L78 class `Biome_`
- L82 `Biome_(id)`
- L85 `biome(b)`
- L88 `used(b)` — What the LODs know of this biome, null while too little of it was seen.
- L95 `renew(e)`
- L109 `treeKey(tc)` — Stable key of a tree type: trunk and leaves blocks plus the trunk height range.
- L120 `key(tc)`
- L122 `biomeId(b)`
- L125 `area(b, chunks)` — A decorated chunk's ground: share of its surface per biome (16 samples).
- L128 `tried(b, tc)` — A tree placement reached the tree feature (before Geoforge's cover factors).
- L132 `file()`
- L134 `load()`
- L159 `save()` — Saves the counts (server stop).
<!-- /auto -->

### `mod/src/main/java/com/geoforge/mod/world/TreeMask.java`
Per-chunk tree cover factors (ColumnSampler.treeF: stand age, burns, windthrow, avalanche tracks, bogs) kept from surface building to decoration, where the tree mixin thins vanilla and modded trees with them.
<!-- auto -->
- L9 class `TreeMask` — Per-chunk tree cover factors (ColumnSampler.treeF: stand age, burns, windthrow, avalanche tracks, bogs) kep...
- L10 `TreeMask()`
- L17 `put(cx, cz, f)`
- L23 `at(x, z)` — Factor at a block position, or NaN when the chunk's mask is not known (saplings, chunks from older sessions).
- L28 `drop(cx, cz)`
- L30 `key(cx, cz)`
<!-- /auto -->

## `mod/src/main/resources/` — Mod metadata and mixin configs.

### `mod/src/main/resources/fabric.mod.json`
Mod metadata: entrypoints (`main` Geoforge, `client` GeoforgeClient, `halcyon:terrain` GeoTerrainLodProvider), mixin configs, access widener, dependencies.

### `mod/src/main/resources/geoforge.client.mixins.json`
Client mixins (world creation "Customize" button).

### `mod/src/main/resources/geoforge.dh.mixins.json`
Distant Horizons mixins (plugin `DhMixinPlugin` applies them only when DH is present).

### `mod/src/main/resources/geoforge.mixins.json`
Common mixins (worldgen, structures, placements, anchors).

### `mod/src/main/resources/geoforge.vinery.mixins.json`
Mixin config for Vinery, optional.

### `mod/src/main/resources/geoforge_plant_kinds.json`
Block id or tag -> kind of plant and its autumn colour; a new tree mod needs its line.

## `mod/src/main/resources/data/geoforge/dimension_type/` — Overworld dimension type for the planet (taller build range).

### `mod/src/main/resources/data/geoforge/dimension_type/planet.json`
Planet overworld dimension type: logical height 2080 (tall build range), skylight, overworld effects.

## `mod/src/main/resources/data/geoforge/geoforge/biomes/` — Biome compatibility tables (datapack-overridable), one per namespace: which classifier slots each biome fills. Loaded by `biome/BiomeTable.java`.

### `mod/src/main/resources/data/geoforge/geoforge/biomes/bloomingnature.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/biomes/minecraft.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/biomes/natures_spirit.json`
Data file (see the directory note).

## `mod/src/main/resources/data/geoforge/geoforge/structure_groups/` — Structure groups: sets that share one grid and pick one member per site (`structure/StructureGroups.java`).

### `mod/src/main/resources/data/geoforge/geoforge/structure_groups/desert_pyramids.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/structure_groups/igloos.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/structure_groups/jungle_temples.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/structure_groups/villages.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/structure_groups/witch_huts.json`
Data file (see the directory note).

## `mod/src/main/resources/data/geoforge/geoforge/structure_variants/` — Variant pools for structures mods replace in code (`structure/StructureVariants.java`).

### `mod/src/main/resources/data/geoforge/geoforge/structure_variants/fortresses.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/structure_variants/mesa_mineshafts.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/structure_variants/mineshafts.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/structure_variants/ocean_monuments.json`
Data file (see the directory note).

### `mod/src/main/resources/data/geoforge/geoforge/structure_variants/strongholds.json`
Data file (see the directory note).

## `mod/src/main/resources/data/geoforge/tags/worldgen/biome/`

### `mod/src/main/resources/data/geoforge/tags/worldgen/biome/candidates.json`
Biome tag: every biome the biome picker may place.

## `mod/src/main/resources/data/geoforge/worldgen/world_preset/` — The `geoforge:planet` world preset (generator + biome source).

### `mod/src/main/resources/data/geoforge/worldgen/world_preset/planet.json`
World preset `geoforge:planet`: overworld uses generator and biome source `geoforge:planet` over the `#geoforge:candidates` biomes.

## `mod/src/main/resources/data/minecraft/tags/worldgen/world_preset/`

### `mod/src/main/resources/data/minecraft/tags/worldgen/world_preset/normal.json`
Adds `geoforge:planet` to the vanilla `normal` world preset tag (shows in the world type list).
