# SurfaceBuilder + FastFeatures  (`mod/.../world/`)
## SurfaceBuilder
Surface materials per biome: table override (`geoforge/biomes/*.json`) -> built-in defaults by biome id/tags, plus
climate and slope rules. `Spec.cover`: 0 open, 1 conifer, 2 broadleaf, 3 dry country (ground-cover patches).
Section "rock exposures": cliff/outcrop material choice. Related: `SurfaceDetails`, `SnowModel`, `TreeMask`,
`TreeCalibration`, `mixin/TreelineMixin`.

Desert ranges: `desertRock` (brown ophiolite or grey-buff limestone by region, close shades in blotches, few thin steep beds) for the ground and the walls. Wadis, fans and desert pavement take gravel/soil/sand in patches from `stony`. Gotcha: beds that follow y in contrasting blocks look like a layer cake, and a random block per column looks like static from afar.

Countries (v22): `redRock` (one red sandstone, streaks down the faces), `paleRock` (alpine wall), `scarRock` (Dales), moor and cobbled burns. See `Countries.md`.

## FastFeatures
Direct one-pass replacements for the costliest decoration features (brute-force blobs/spheres/spread sims): lined
caves, replaced rock layers, sculk patches. `Kind`/`Plan`/`Work` (per-chunk done-state + cave air of the chunk and
one column around it). Sections: rock layers (`layer`), caves (`airColumns` reads whole sections as 16 bits per
column; returns false on global palettes). Budgets: `FeatureBudget`, `PlacementLoop`, `Perf`.

`PlacementLoop` walks a feature's placement steps without streams; repeats, squares, heights, offsets and the scan for a floor or ceiling are its own loops, anything else is asked
as a stream. Same places as vanilla: 1.3 million offsets and scans asked both ways, none different (2026-12-25).
**Gotcha:** `-PblockHash` cannot show it: two runs of the same code differ in 17 % of the sections with the pack (order of the threads), `-Dgeoforge.placementLoop=false` also drops the
cave decoration rule below, and a world folder that already has the chunks compares nothing (new `level-name` in `run/server.properties`).

`PlacementLoop` skips Galosphere's cave decoration within 9 blocks of open ground (v22): cave biomes start 16 blocks under the surface, on a steep hill the
pink salt came out of the slope and covered it.

## ScatterReplay (`ScatterReplay.java`)
Exact replay of random-scatter features (Nature's Spirit cliffs, Meadow limestone boulders: tens of thousands of random tries each).
Draws the same random numbers as the original against a map of the positions that are still open, and stops when none is left.
Same blocks as the original; check with `-PscatterCheck` (runs both, logs the difference), switch off with `-PnoScatterReplay`.
The window is stored as bits, a row per column and block class, so the test answers for 64 heights at once (`holds`, `open`); after a placed
block only the columns the test reads are looked at again (`lookX`, `lookZ`).

## Roads (`Roads.java`)
Links between settlements are cached per grid cell (`LINKS`, `NEAR`); a chunk only tests the road segments within 4 blocks of it.

## Gotchas
Slope, snow, wall and scree rules read `rim` (`ColumnSampler.heights()`: the chunk plus 3 columns around it). Never go back to
`surfaceY` with `x > 0` style guards: the rule then breaks off at the chunk border.
These exist for speed (target hardware is slow, see memory notes): profile before/after any change.
