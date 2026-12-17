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
- **LodStructures** — real structures for LODs before their chunks exist (used by the LOD fill).
- UI: `client/screen/StructuresScreen.java`. Roads between settlements: `world/Roads.java` (uses the village group grid).
Pool membership/biomes change -> check the modpack in `MODS.txt`.
