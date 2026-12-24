# L0Sim + Hydrology  (`core/.../sim/L0Sim.java`, `sim/Hydrology.java`)
The macro planet model, built once per settings (~10 s in game, `ModelCache`, daemon thread).

## L0Sim (1024-block cells)
Pipeline in order, each a method: `plates()` (warped weighted Voronoi plates, boundary types from relative motion) ->
`crustAndUplift()` -> `hotspotsAndOldRanges()` (hotspot chains, cratons, old ranges, detail) -> `erode()` (8
iterations: priority-flood drainage + implicit stream power + diffusion + re-uplift; sea level by percentile) ->
`climate()` (latitude temperature, continentality, lapse rate, moisture advection with orographic lift, ITCZ,
aridity -> humidity; `MacroL0.seasonalSwing` adds the year at run time, see `Seasons.md`) -> `pack()` (datum + provinces). Deterministic: per-cell work may run in parallel.

## Continents (`sim/Continents.java`, v20)
Decides where land goes; plates only add belts and small pieces. 5 to 7 continents with fixed shares of the land (33, 20, 17, 13, 7.5, 5, 3.5 %), the best of 60
layouts, 0 to 2 land bridges; each is a bent, tapering chain of 2 to 4 lobes with peninsulas; 8 to 12 groups of islands lie between.
`crustAndUplift` takes 0.9 x this field + coast noise at four scales. Check a change with `cli/PlanetStats seed...` (or `mask.png`), which cuts narrow
necks and counts masses. Earth: 5 masses, largest 38 % of the land, second 18 %, 70 islands, coast 9.0. v19: 2.2 masses, largest 68 %, coast 7.1.
v20 over 24 seeds: 5.6 masses, 36 %, 18 %, 49 islands, coast 8.6.

## Hydrology (L1, 1024-block cells)
Priority-flood depression filling, lakes at spill level (lake budget: lakes only grow until evaporation balances
inflow), drainage incision, two-pass discharge x runoff, endorheic basins -> salt lake / salt flat, rivers where
discharge >= 40/riverDensity (width = max(3, 0.455 sqrt(Q))). Inner classes `Lakes`, `IntArr`.

## Gotchas
- **Sea is one rule in three places:** the map's edge sea plus large enclosed seas (`L0Sim.enclosedSeas`, used by both models), and every column below 0 in `ColumnSampler`. Until v17 Hydrology
  only knew the edge sea, so rivers and lakes ran on along the bed of inland seas (12 % of all river cells) and stood in the water as dry shafts. What is left below sea level (small hollows)
  is hidden by `HydroL1.lake` and raised to 0 by `HydroL1.river`. `DeterminismTest.theSeaHasNoDryShafts` holds a place that had it.
Changing either changes the whole planet: bump `WORLDGEN_VERSION`, update the macro-hash inputs if a new setting is used.
