# The waves of the sea  (`core/model/Waves`, `core/model/Sea`; client `compat/halcyon/GeoWaterSource`)
Design: `docs/superpowers/specs/2026-12-30-water-design.md`. Drawn by Halcyon (its `docs/plans/V2/water.md`); boats, swimmers and the server follow in step 3.

## What it is
A pure function of the world's seed, place and game time, like the weather: every machine works out the same sea and nothing is sent.
- `Waves`: 64 trains, 300 to 12 blocks from crest to crest, each with a direction, a speed (deep water) and a start from the seed. Added up; points move sideways, too, so crests are sharper than troughs.
- `strengths`: how high each train is in a wind (Pierson and Moskowitz 1964), those that run with the wind highest. `OVER_WATER` 1.35: wind over open water against the one the weather gives.
- `Sea.strengths`: on places 2,048 blocks apart and moments 60 s apart, from the mean wind of the last ten minutes. Between them mix evenly.
- `limit(depth)`: no wave is higher than 15 % of the water below 12 blocks of depth, 15 blocks at most (`GeoSettings.highestWaves` lowers that). The full 15 need 112 blocks of water; along the coast the sea is flat.
- `height`: 0.48 us a point.

## Numbers (`WavesTest`, highest wave at one place in 8 hours)
Wind 2.5: 0.1 blocks, 10: 6.0, 14: 10.2, 18: 12.9.

## Gotchas
- The phases come from the game time, not the time of day: sleeping and `/time set` do not make the sea jump.
- `highestWaves` is not the model's: two worlds that differ in nothing else share one planet model. Ask the world's own settings.
- Waves under 12 blocks exist only in Halcyon's pictures.
