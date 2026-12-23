# L0Sim + Hydrology  (`core/.../sim/L0Sim.java`, `sim/Hydrology.java`)
The macro planet model, built once per settings (~10 s in game, `ModelCache`, daemon thread).

## L0Sim (1024-block cells)
Pipeline in order, each a method: `plates()` (warped weighted Voronoi plates, boundary types from relative motion) ->
`crustAndUplift()` -> `hotspotsAndOldRanges()` (hotspot chains, cratons, old ranges, detail) -> `erode()` (8
iterations: priority-flood drainage + implicit stream power + diffusion + re-uplift; sea level by percentile) ->
`climate()` (latitude temperature, continentality, lapse rate, moisture advection with orographic lift, ITCZ,
aridity -> humidity) -> `pack()` (datum + provinces). Deterministic: per-cell work may run in parallel.

## Hydrology (L1, 1024-block cells)
Priority-flood depression filling, lakes at spill level (lake budget: lakes only grow until evaporation balances
inflow), drainage incision, two-pass discharge x runoff, endorheic basins -> salt lake / salt flat, rivers where
discharge >= 40/riverDensity (width = max(3, 0.455 sqrt(Q))). Inner classes `Lakes`, `IntArr`.

## Gotchas
- **Sea is one rule in three places:** the map's edge sea plus large enclosed seas (`L0Sim.enclosedSeas`, used by both models), and every column below 0 in `ColumnSampler`. Until v17 Hydrology
  only knew the edge sea, so rivers and lakes ran on along the bed of inland seas (12 % of all river cells) and stood in the water as dry shafts. What is left below sea level (small hollows)
  is hidden by `HydroL1.lake` and raised to 0 by `HydroL1.river`. `DeterminismTest.theSeaHasNoDryShafts` holds a place that had it.
Changing either changes the whole planet: bump `WORLDGEN_VERSION`, update the macro-hash inputs if a new setting is used.
