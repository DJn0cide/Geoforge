# LOD + Halcyon bridge  (`mod/.../compat/dh/*`, `client/compat/halcyon/*`, `mod/src/halcyonApi/`)
Far terrain without loading chunks. Distant Horizons does not run under Halcyon (Vulkan), so Halcyon has its own LOD
fed by Geoforge.

- **GeoTerrainLodProvider** (entrypoint `halcyon:terrain`): tier-1 heightfield: ground height, water, ground/canopy
  colours. Singleplayer: real biomes/surface/trees via `LodSurface`; multiplayer: climate colours from
  `BiomeClassifier` + `SnowModel`.
- **LodColumns** (tier 2; `structures = false` leaves real structures out, `onlyReady` takes them only when all of the land's are built already, `complete` says so after a fill; `keepRivers`: from 8-block columns on a river keeps its line instead of breaking into dots): block columns (surface layers, arches, water/ice/lava, villages, roads, structure
  footprints, trees, snow) written as segments to a `Sink`, plus biome tints. Needs the server-side generator.
- **LodCaverns** (T5, for Farfield): the big caverns as columns of rock and air without a chunk, from `Caverns.Field`, the same formula `Caverns.apply` carves with; lava lakes and magma as in
  `Geothermal`. A change to either must be made in both: check with Farfield's `-Pcaves`. **CaveLooks**: what covers floors and roofs in lush, dripstone, dark and bare caves, as often as counted in real chunks.
- **GeoDhGenerator**: the same fill logic for Distant Horizons; no chunk pipeline, no features; forests get a leaf
  canopy; Y relative to the level's min height. Helpers: `LodSurface`, `LodTrees`, `TreeFeatures`, `LodSettlements`,
  `LodRebuild`, `DhCompat`, `structure/LodStructures`.
- `GeoClientModel` (client): the current world's `WorldModel`; null outside Geoforge overworlds and until it is ready.
- **GeoWeatherSource** (entrypoint `halcyon:weather`): hands Halcyon the state of the air (`Weather.md`). Both lists of values are compared by name once; a difference switches it off with an error.
- **GeoPlanetPicture** (entrypoint `halcyon:planet`): the ground of the planet below the End, painted by `core/model/PlanetView`, kept by `core/io/PlanetViewIO`.
  - Made once a world in the background after the first login (about 17 s, up to 4 threads at lowest priority), then read from `geoforge-cache/planet-*.view` (some 2 MB, the eight used last stay).
  - Three grids of the map around the spawn (64, 128, 256 blocks apart), then resampled evenly by angle; four looks a place. Large landforms carry the relief, single valleys as fine as the picture would be ripples.
  - Land is painted from what is really there (`PlanetPainter`, a player's own world only): the biome's top block and the **share** of ground under its trees (`LodSurface.cover`, `LodTrees.share`),
    in the mean colour of their textures with the biome's tint. On a server, and in core tools, by the climate (`planet-climate-*`). Water is by depth in both.
  - Gotcha: `SurfaceBuilder` wants the slope from block to block. `LodSurface.fill` gives it that over a whole step, which made every hill bare rock at 64 blocks and more; `cover` uses `cs.slope`.
  - Gotcha: `GeoTerrainLodProvider` cannot be loaded beside Halcyon2, which has no `TerrainLodProvider`: call nothing in it from other bridges.
  - The file's name holds the settings, `WORLDGEN_VERSION`, the view and `LOOK`: raise `LOOK` when colours or relief change. A spawn beyond 50 degrees of latitude is moved to 50.
- **GeoWaterSource** (entrypoint `halcyon:water`): the wave trains, their strengths and limits (`Sea.md`).
- `mod/src/halcyonApi/` is a compile-only copy of Halcyon's API: keep identical to Halcyon's.

- **structure/LodTemplates** reads structure files for LODs: walks the bytes, keeps the two highest and the lowest block of a column and the jigsaws, and brings each
  block state up to date once. A tenth of the time of the game's reader (72.7 to 6.9 s for the pack's 10,606 files). Files it does not know (no version, before 1.13)
  go to the game. Compared with the game's reader for every file: same, but for houses of a wood mod that is not in the pack. Only threads with `LodStructures.BUILDING` use it.
  Gotcha: the game's block entity data fixer knows vanilla ids only. A mod's data is not sent to it: it changes nothing there and logs an error each time.
- **TreeCalibration.Used**: the counts LODs scale trees with are a frozen copy, renewed when the measured ground has doubled and kept in the file. Live counts gave
  the same far tree another kind from start to start.

Gotchas: runs on render/worker threads: no shared samplers. Far chunks never load; LOD is the only far view.
- **LodSettlements.road** uses a per-`Area` cell index (16-block cells, built on the first query) instead of scanning every
  road segment per column; `BiomePicker.isForest` / `closestOld` read their caches with `get` before `computeIfAbsent`.
- **ArchitecturyInvokeMixin** (modpack): Architectury's loop events invoked listeners via `invokeWithArguments`, ~57 GB of
  render-thread garbage per 75 s of flight; now plain reflection.
- **TreeFeatures** reads trees from every decoration step: Nature's Spirit `cedar_thicket` leaves one step out, so its trees are not in
  `VEGETAL_DECORATION` (it had no far trees until 2026-12-22: 0% cover against 89% real). Check: `-PtreeSites=7 -PtreesOnly -PwithDH`.
