# SurfaceBuilder + FastFeatures  (`mod/.../world/`)
## SurfaceBuilder
Surface materials per biome: table override (`geoforge/biomes/*.json`) -> built-in defaults by biome id/tags, plus
climate and slope rules. `Spec.cover`: 0 open, 1 conifer, 2 broadleaf, 3 dry country (ground-cover patches).
Section "rock exposures": cliff/outcrop material choice. Related: `SurfaceDetails`, `SnowModel`, `TreeMask`,
`TreeCalibration`, `mixin/TreelineMixin`.

## FastFeatures
Direct one-pass replacements for the costliest decoration features (brute-force blobs/spheres/spread sims): lined
caves, replaced rock layers, sculk patches. `Kind`/`Plan`/`Work` (per-chunk done-state + cave air of the chunk and
one column around it). Sections: rock layers (`layer`), caves (`airColumns` reads whole sections as 16 bits per
column; returns false on global palettes). Budgets: `FeatureBudget`, `PlacementLoop`, `Perf`.

## Gotchas
These exist for speed (target hardware is slow, see memory notes): profile before/after any change.
