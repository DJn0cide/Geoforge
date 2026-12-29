# GeoChunkGenerator  (`mod/.../world/GeoChunkGenerator.java`)
The `geoforge:planet` chunk generator. Extends `NoiseBasedChunkGenerator` (extendable through the access widener)
so carvers and mods expecting a noise generator keep working, but terrain, biomes, surface and heights come from the
macro model via `ColumnSampler`.

## Sections
- per-thread `Scratch` (samplers/buffers; never share across threads); dune fields only in sandy biomes.
- dimensions: `getMinY/getGenDepth/getSeaLevel` (dimension type `geoforge:planet`, min_y -944, height 2512, sea 63).
- biomes `createBiomes` -> `BiomePicker` / `BiomeClassifier`.
- terrain fill (`fillFromNoise` path), surface `buildSurface` (-> `SurfaceBuilder`, `SurfaceDetails`, `SnowModel`).
- carvers `applyCarvers` (datum per start chunk; `GeoCarvingContext` answers top materials from our surface table;
  `LavaLevel`), features & structures with datum `applyBiomeDecoration` (-> `FastFeatures`, `PlacementLoop`).
- heights `getBaseHeight` (used by structure placement, spawn); the last 64 columns are remembered per thread (`Scratch.known`).

## Gotchas
Chunk gen is the performance-critical server path (`Perf`, `FeatureBudget`, `TravelGovernor`). Output changes ->
bump `WORLDGEN_VERSION`. `SelfTest` (`-Dgeoforge.selftest=...`) gives timings.

Sea ice goes straight into the chunk section, not through `chunk.setBlockState`: ice stops motion, so the height map `OCEAN_FLOOR_WG` would take the sheet for the ground, and the carvers cut dry caves
through the open sea below it (worldgen 21, 2026-12-24).

## Chunks outside the world (`mod/api/PrivateChunks`)
Farfield runs the generator's steps on chunks that never enter the world, on its own thread, all inside `PrivateChunks.run`. What the generator notes per chunk between its steps
(`SnowModel`'s snow heights, `TreeMask`'s trees) then stays with that thread. A new per-chunk note that one step leaves for a later one has to go through it, too, or a private chunk
would take the note of the game's own chunk at the same place away. Notes that are only worked out again when missing (`sampled`) need nothing.
