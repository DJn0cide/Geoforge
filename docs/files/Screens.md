# Client screens  (`mod/src/client/.../client/screen/`)
- **GeoCustomizeScreen** (~700 lines): world-creation "Customize": sliders, live map preview (coarse P-1 while
  dragging, L0 when idle, "Refine" for L0+L1 hydrology), layer selection, click-to-pick spawn with zone view and
  validator. Sections: input (`mouseClicked`...), rendering (`uploadIfPending`). New `GeoSettings` field -> add a
  control here only if the user wants it exposed. The day-length slider sits beside the seed (under it in one column), as eight rows are all that fit at GUI height 240. The bottom row (Waves, Weather, Seasons, Sites, Structures, Done, Cancel)
  just fits at GUI width 427. Hooked by `client/mixin/WorldCreationUiStateMixin`.
- **WeatherLayer**: button "Weather" of the map: rain, damp air, temperature or wind of this moment over the chosen view, its own texture, renewed every 10 s (`Weather.md`).
- **GeoMapScreen**: in-game map (key 0): drag pan, scroll zoom, click to pick, Teleport (operator). Far zoom draws
  the macro model, bottom right the date; below 256 blocks/pixel it samples real columns with hillshading.
  - Structure sites are listed **in the background** (`StructureRarity.sites`), with biome lookups that skip mountain streams (`GeoBiomeSource.siteBiome`). Run on the
    server thread with full lookups, it froze the world for over 40 s after a teleport. The log says how long a listing took.
- **StructuresScreen**: per-category structure rarity UI. **Slider**: shared widget.
- `GeoforgeClient.java`: client init, key binding, client commands.
