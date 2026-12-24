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
- landforms (v10): inselbergs, granite tors, yardangs, pingos, landslide scars.
- sea floor; coastal wetlands, peat bogs; wadis, desert pavement, patterned ground; fire, windthrow, avalanche tracks
  (these are surface-cover modifiers, not height).
- `crease(v,w,uShape,karst)` — valley cross-section helper used by the valley passes.

- `nz` (`Noise.Cells`): the 2D noises remember their last grid cell per call site. A new noise call needs free slot numbers, one per octave.

## Gotchas
- **No method over 8000 bytes of bytecode**: Java never compiles one, it runs interpreted for good. `column` did until 2026-12-23
  (3.4 us a column, 1.4 since it was split). `HugeMethodTest` watches over `core`.
- **Only strict maths**: `StrictMath.*`, `Noise.hypot` and the `Noise` polynomials. `Math.sin/cos/pow/exp/...` may differ between
  machines, and server and client must agree. (`Math.sqrt/abs/min/max/floor` are exact.)
- The geology lattice starts at each grid's own corner: the same column can differ by 1 block between two grids (~1%).
- Any change alters terrain: bump `WORLDGEN_VERSION`, check `DeterminismTest`.
- Hot path (called per column, also by LOD/Halcyon providers): profile before and after.
- Speed is measured with `core/.../cli/SamplerBench` (one hash per step: a change that must not alter terrain leaves them all). It asks the
  same grids in the same order, so it does not see what depends on order.
- **Known fault: small lakes depend on what this sampler did before.** `pondSite` finds its water level with `detail` and `drainageCarve`, but
  `gatherPonds` runs before `buildDrainage`: the valleys are still those of the grid before (none in a new sampler), at that grid's step, and the
  site is kept. Found 2026-12-24: 1 to 5 % of LOD grids at 8 and 16 blocks have such columns, up to 112 blocks off; none in 180 chunk-sized
  grids. Mending it moves lakes in new chunks, so it needs a new `WORLDGEN_VERSION`.
- `hornCache` is a direct-mapped array cache (no boxed `Long` keys): far LOD grids look up ~20k cells per `prepare`.
