# Structures  (`mod/.../structure/*`, `mixin/Structure*`, `RandomSpread*`, `Jigsaw*`)
- **StructureRarity** — every random_spread set gets spacing = global "Spacing" x category multiplier x optional
  per-set override (`classify` sorts sets into `Category`; preview helpers for the UI).
- **StructureGroups** — pools: several sets (e.g. villages from different mods) share one placement grid; one member
  per site, picked deterministically (seed + site + group salt) among members that fit the biome. Data:
  `data/geoforge/geoforge/structure_groups/`. Loading + placement sections.
- **StructureVariants** — for structures other mods replace in code (YUNG strongholds, mineshafts, fortresses,
  monuments): host keeps its placement, one of host + variants is picked per site; variants' own sets are off.
  Data: `.../structure_variants/`. Mixin: `StructureVariantsMixin`.
- **StructureBiomes** (+ `StructureBiomesMixin`), `StructureSuppressMixin`, `MoogsSpacingMixin`,
  `MoogsStartHeightMixin`, `JigsawHeights` + `JigsawStartHeightMixin` (start heights vs datum).
- **StructureHeights** (`StructureHeightMixin` wraps `Structure.generate`) — structure types with their own code: the start point is asked
  for once in vanilla heights; near the ground = an offset, kept; anything else = a vanilla level, re-anchored like a jigsaw's. Then
  `settle`: fixed-height surface starts sit on the ground of their first piece, buried ones stay 6 blocks under steep ground (not
  under the sea, not taller than 64 blocks: those have entrances); every piece is checked at its corners and centre (sampling 32 centres let
  epic:large_dungeon break out of a hillside, worldgen 19). `PieceFields`: moving a start also shifts BlockPos fields of mod pieces that do
  not override `move` (Better Mineshafts' vertical entrance kept `centerPos` and its shaft rose by the whole shift, 106 blocks seen). `BelowSeaLevelMixin`: mineshafts pick a level in the virtual vanilla column.
- **StructureGround** — vanilla's `terrain_adaptation` for a height field. `gather` + `shape` in `fillFromNoise` raise the sampled ground
  under the blocks a structure stands on (up to 24, slope over 12 blocks) and, for beard_*, cut the hill back (up to 16); `hollow` makes
  the cavity of buried beard_box (ancient cities); `rockAround`/`restoreRock` keep caves out of encapsulate/bury.
  `adjustBoundingBox` is inflated for `none` surface structures too, or neighbour chunks would not know the start.
  Off for comparisons: `-Dgeoforge.structureGround=false` (`-PnoStructureGround`). LODs extend walls down instead of raising ground.
- **StructureSurvey** — `-PstructureSurvey=n`: every structure n times on vanilla and Geoforge ground, compare with
  `python tools/structure_survey.py`; `-PstructureChunks=n`: plants n on slopes and counts base columns with no ground under them.
  2026-12-22: 13 of 16 hung before, 1 of 16 after. Gotcha: starts of pyramids, shipwrecks, treasure show y 64..90 until placed: not a fault.
- **LodStructures** — real structures for LODs before their chunks exist (used by the LOD fill). `fits` asks the biome first, coarsely: vanilla asks last, and 97 of 100 sites were
  built for nothing (10,669 to 1,306 sites a view, 53.5 to 15.2 s on 4 threads with the points below). For columns over 4 blocks they stand on coarse ground
  (`GeoChunkGenerator.onCoarseGround`) and are kept apart (`COARSE`); 94 % are the same as the exact ones. `ready` never builds, `gather` can be stopped.
- **TemplateLoadMixin** — templates are read outside the shared map's lock (threads stood in line for half their time) and skip Brewin' and Chewin's upgrade, which takes each one apart to
  rename one item; those that contain it are still upgraded. Real chunks: blocks identical with and without (`-PblockHash`, 18,710 sections). Look again when that mod is updated.
  Threads building for LODs (`BUILDING`) get thinned templates from a store of their own (`thin`, `TEMPLATES`), never a real chunk. Gotcha: large templates in full through the game's
  format upgrade on several threads filled 4 GB at once: a 450 to 600 ms pause in flight.
- LodStructures, what is kept: only columns with blocks (`Foot.pack`; five of six have none). Pieces without a template show as their box; boxes over 128 blocks tall are left out
  (Better Mineshafts' vertical entrance has one of 1,599 blocks: it stood as a pillar to the sky).
- UI: `client/screen/StructuresScreen.java`. Roads between settlements: `world/Roads.java` (uses the village group grid). Sites are judged with `ColumnSampler.prepareSite` (no streams), the same as placement.
Pool membership/biomes change -> check the modpack in `MODS.txt`.
