# Entry point + infrastructure  (`mod/.../Geoforge.java`, `world/ModelCache.java`, `TravelGovernor.java`, `SelfTest.java`)
- **Geoforge**: registers chunk generator + biome source `geoforge:planet`, reload listeners (BiomeTable,
  StructureGroups/variants), server lifecycle (generator seed init, DH compat, structure rarity, SelfTest,
  TreeCalibration save, TravelGovernor load/tick), commands (`GeoCommands`, `/geoforge`), `GeoNetwork` packets.
  Helpers: `overworldGenerator(server)`, `LOG`, `id()`.
- **ModelCache**: builds each world model once, keyed by the macro-settings hash; client and server rebuild
  identical models independently (determinism is a hard requirement).
- **TravelGovernor**: throttles fast travel (elytra, vehicles, aircraft 100+ blocks/s) to what chunk gen can supply.
- **SelfTest** (`-Dgeoforge.selftest=radiusChunks[,cx,cz]`): generates chunks to FULL, prints timings, writes a
  top-down PNG + biome histogram, stops the server. Use it for the "before" numbers of worldgen work.
- Biomes: `core/model/BiomeClassifier` (pure inputs: terrain class, climate, warped-Voronoi biome patches) ->
  `biome/BiomePicker` (maps to holders via the compat table, thread-safe) + `BiomeTable` (data `geoforge/biomes/*.json`).
