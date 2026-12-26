# ColumnSampler  (`core/.../core/model/ColumnSampler.java`, ~3000 lines)
L2 runtime terrain: surface height, water level and water kind for any column, computed on demand from the macro
model (no cross-chunk state). **Not thread-safe: one instance per thread.** Inputs/outputs are GAME coordinates
(spawn offset applied inside). It is the single source of terrain truth for chunks, LODs and the map.

## Sections (grep the `// ----` comments)
- `prepare(gx,gz,size,step)` — samples a grid; `Snapshot` hands results from one chunk-gen step to the next.
- `heights()` — surface heights with a border of `RIM` (3) neighbour columns, for slope rules. `Snapshot.rim` carries them.
- geology lattice (`buildLattice`) and L1 nodes (`cacheNodes`): per-region caches feeding the column.
- rivers (meandering channels, valleys, levees), dendritic drainage (sub-L1 valleys), small lakes, volcanoes.
- `column(idx,mx,mz)` — the main per-column recipe. Its big parts are methods of their own (`lakes`, `volcanoes`, `rivers`, `riverForms`,
  `surfaceForms`); water level, kind and the like travel in the fields `fw`, `fk`, `fKeep`, `fNear`, `fDist`... `detail` has the numbered passes: 1 eroded hills, 2 valley network (3 scales),
  3 player-scale undulation, 4 broad rolling + basins, 5 mountains (valley system first, massifs between),
  5b gullies, 5c horns, 5d limestone massifs, 6 mesa country, 6a karst (dolines/poljes), 6b sand seas,
  7 sea cliffs, 7b low sandy coasts.
- 6' desert ranges (`hajar`, v20): the Hajar of Oman in about two thirds of the hot deserts (`Geology.F_HAJAR`, `hajarRange`). Pointed, straight-sided
  mountains (`peaks`, three sizes) 130 to 280 blocks high between flat gravel wadis, a gravel fan at their foot, then `linearDunes`. `oBare` holds the
  ordinary valleys and the erosion back there, else both round the ridges off. Surfaces SP_DESERT_ROCK / SP_FAN / SP_ORANGE_DUNE (SP_WADI on the floors).
- 6'' countries (v22): dales, glens, alpine meadows under rock walls, red desert with buttes and canyons, lochs, tidal flats: `Countries.md`.
- small streams (v20, `StreamField`): see below.
- landforms (v10): inselbergs, granite tors, yardangs, pingos, landslide scars.
- sea floor: below `DEEP` (-360) it bends towards `DEEPEST`, 90 % of the way from sea level to the bottom of the world (v22; the deepest found is y -424);
  coastal wetlands, peat bogs; wadis, desert pavement, patterned ground; fire, windthrow, avalanche tracks
  (these are surface-cover modifiers, not height).
- `crease(v,w,uShape,karst)` — valley cross-section helper used by the valley passes.

- `nz` (`Noise.Cells`): the 2D noises remember their last grid cell per call site. A new noise call needs free slot numbers, one per octave.

## Small streams (`StreamField.java`)
One spring at most per 320-block cell, where it is humid, hilly and not frozen (scaled by the river density setting). It runs downhill on an 8-block lattice to a river, lake or sea within 768
blocks, over rims of up to 5 blocks; in a deeper closed hollow it ends in a tarn (most do: the noise terrain is full of them).
- Two passes: `Course` on the land **before erosion** (cheap, decides that there is a stream), then `Stream` on the eroded ground, within 48 blocks of the
  course, only for grids near it. Tracing with erosion everywhere made the first chunk take 4.6 s; keeping the first course cut trenches up to 20 deep.
- `gatherStreams` fetches the streams near a grid (steps 1 to 4 only), `streams` cuts the channel and banks it.
- Water lies on whole blocks; a bank is as high as the highest water it touches (`touch`), or a step leaks.
- Out of a hollow: `spill` searches the lowest rim with `Front`, a heap and a table of whole numbers (no objects, no boxing); one per `View`, emptied before each search.
- `-Dgeoforge.dev.noStreams=true` turns them off for comparison.
- **Village and road sites are judged without streams** (`prepareSite`, v24). Looking for streams traces 36 spring cells around a column, and `Roads` judges 441 sites
  4.3 km apart before the first chunk of a new area: 58 s on the server thread near spawn (the game froze on a map teleport), 0.1 s without. `SiteCheckTest` holds it.

## Gotchas
- **No method over 8000 bytes of bytecode**: Java never compiles one, it runs interpreted for good. `column` did until 2026-12-23
  (3.4 us a column, 1.4 since it was split). `HugeMethodTest` watches over `core`.
- **Only strict maths**: `StrictMath.*`, `Trig.sin/cos` (StrictMath's bits, twice as fast, no garbage), `Noise.hypot` and the `Noise` polynomials. `Math.sin/cos/pow/exp/...` may differ between
  machines, and server and client must agree. (`Math.sqrt/abs/min/max/floor` are exact.)
- The geology lattice starts at each grid's own corner: the same column can differ by 1 block between two grids (~1%).
- Any change alters terrain: bump `WORLDGEN_VERSION`, check `DeterminismTest`.
- Hot path (called per column, also by LOD/Halcyon providers): profile before and after.
- Speed is measured with `core/.../cli/SamplerBench` (one hash per step: a change that must not alter terrain leaves them all). It asks the
  same grids in the same order, so it does not see what depends on order.
- Small lakes ask a sampler of their own (`siteProbe`, `aim`) for their level. Until v19 they used the valleys of whatever grid came before: up to 71 blocks
  off in 5 to 10 % of LOD grids at steps 8 and 16.
- `hornCache` is a direct-mapped array cache (no boxed `Long` keys): far LOD grids look up ~20k cells per `prepare`.
