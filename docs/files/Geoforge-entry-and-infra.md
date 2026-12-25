# Entry point + infrastructure  (`mod/.../Geoforge.java`, `world/ModelCache.java`, `TravelGovernor.java`, `SelfTest.java`)
- **Geoforge**: registers chunk generator + biome source `geoforge:planet`, reload listeners (BiomeTable,
  StructureGroups/variants), server lifecycle (generator seed init, DH compat, structure rarity, SelfTest,
  TreeCalibration save, TravelGovernor load/tick), commands (`GeoCommands`, `/geoforge`), `GeoNetwork` packets.
  Helpers: `overworldGenerator(server)`, `LOG`, `id()`.
- **ModelCache**: builds each world model once, keyed by the macro-settings hash; client and server rebuild
  identical models independently (determinism is a hard requirement).
- **TravelGovernor**: throttles fast travel (elytra, vehicles, aircraft 100+ blocks/s) to what chunk gen can supply.
- **SelfTest** (`-Dgeoforge.selftest=radiusChunks[,cx,cz]`): generates chunks to FULL, prints timings, writes a
  top-down PNG + biome histogram, stops the server. Runs on `:mod:runServer` (a client never starts it). `-PblockHash=<file>` writes a hash
  per 16x16x16 section: two runs of the same code already differ in about 36 % of them (chunks decorate each other in thread order), so
  compare shares, not files. Use it for the "before" numbers of worldgen work.
- **Travel** (`-Ptravel=speeds`): runs a real server tick every 50 ms (`tickServer`) besides polling chunk tasks. Before 2026-12-24 it only polled,
  so tickets were never processed and the server's queued "structure starts available" tasks kept every ProtoChunk: the live heap rose
  ~1 GB per 30 s and looked like a leak. With ticks it holds ~1.8 GB at 40 blocks/s (track with `jcmd <pid> GC.class_histogram`).
- Biomes: `core/model/BiomeClassifier` (pure inputs: terrain class, climate, warped-Voronoi biome patches) ->
  `biome/BiomePicker` (maps to holders via the compat table, thread-safe) + `BiomeTable` (data `geoforge/biomes/*.json`).
  Patches in a named country are pulled towards its climate (`country`: desert ranges, red desert, dales, glens, alp). Around the desert ranges that is a true desert, or dry savanna is drawn there and the dunes vanish. Gotcha: dunes need
  a sandy biome in game (`WorldModel.sandMask`), while core tools without a mask guess from the climate and show too many.
- Cave biomes (`BiomePicker.CaveSearch`, v23): each ~300 x 140 block region is plain stone, deep dark or a draw among the cave biomes, by the depth of its
  middle. A new cave biome from a mod joins the draw only, so it takes from lush and dripstone, not from the plain caves. The self-test logs the
  shares by depth over the planet (`SELFTEST cave biomes`).
- **`api/GeoClimate`**: read-only climate for other mods (Equilibrium). `at(ServerLevel, x, y, z)` gives temperature, yearly mean, humidity and the
  magma and lava levels, or null outside a Geoforge planet. Reads the model only, never a chunk. `temperature` follows the seasons, without day and
  night; equal to `yearlyMean` when they are off. `api/GeoCalendar` gives the date: `Seasons.md`.
