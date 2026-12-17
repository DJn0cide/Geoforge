# L0Sim + Hydrology  (`core/.../sim/L0Sim.java`, `sim/Hydrology.java`)
The macro planet model, built once per settings (~11-12 s in game, `ModelCache`, daemon thread).

## L0Sim (1024-block cells)
Pipeline in order, each a method: `plates()` (warped weighted Voronoi plates, boundary types from relative motion) ->
`crustAndUplift()` -> `hotspotsAndOldRanges()` (hotspot chains, cratons, old ranges, detail) -> `erode()` (8
iterations: priority-flood drainage + implicit stream power + diffusion + re-uplift; sea level by percentile) ->
`climate()` (latitude temperature, continentality, lapse rate, moisture advection with orographic lift, ITCZ,
aridity -> humidity) -> `pack()` (datum + provinces). Deterministic: per-cell work may run in parallel.

## Hydrology (L1, 512-block cells)
Priority-flood depression filling, lakes at spill level (lake budget: lakes only grow until evaporation balances
inflow), drainage incision, two-pass discharge x runoff, endorheic basins -> salt lake / salt flat, rivers where
discharge >= 40/riverDensity (width = max(3, 0.455 sqrt(Q))). Inner classes `Lakes`, `IntArr`.

## Gotchas
Changing either changes the whole planet: bump `WORLDGEN_VERSION`, update the macro-hash inputs if a new setting is used.
