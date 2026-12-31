# The waves of the sea  (`core/model/Waves`, `Sea`, `SeaField`, `CalmGrid`; `mod/sea/*`, `mixin/sea/*`; client `client/sea/*`, `compat/halcyon/GeoWaterSource`)
Design: `docs/superpowers/specs/2026-12-30-water-design.md`. Drawn by Halcyon (its `docs/plans/V2/water.md`); boats, swimmers, items and mobs ride them (step 3).

## What it is
A pure function of the world's seed, place and game time, like the weather: every machine works out the same sea and no wave is sent.
- `Waves`: 64 trains, 300 to 12 blocks from crest to crest, each with a direction, a speed (deep water) and a start from the seed. Added up; points move sideways, too, so crests are sharper than troughs.
  `strengths`: how high each is in a wind (Pierson and Moskowitz 1964), those that run with the wind highest. `OVER_WATER` 1.35: wind over open water against the one the weather gives.
  `surface`: height and slope at a point. `limit(depth)`: no wave is higher than 15 % of the water below 12 blocks of depth, 15 blocks at most (`GeoSettings.highestWaves` lowers that).
- `Sea.strengths`: on places 2,048 blocks apart and moments 60 s apart, from the mean wind of the last ten minutes. `SeaField` keeps and blends them for one level, eased over 4 s as Halcyon does.
- `CalmGrid`: how high waves may get, in cells of 8 blocks, from the planet and the loaded chunks: what stands in the water or on it calms it, a full sea begins 24 blocks farther, changes take 1.5 blocks a second.
  Halcyon draws exactly this grid (`WaterSource.calm`), so nobody floats beside the picture.
  `area` is the picture's question, 64 x 64 cells every frame: 48 goals at most between two moments, every eighth row only while all is at rest, and chunks more than 5 from the middle are looked at again every 20 s, not 5.
  `SeaSurface.look` measures the depth by whole sections of water first, then by blocks.

## What floats (`mod/sea`)
- `SeaSurface`: the sea of a level, one a side. `of(level)` is null while waves do not count: the game is then as it was. `SeaSurface.FLAT` is y of the flat surface.
- `SeaRide.before`, before an entity ticks (`tickNonPassenger`, both sides): works out the surface over it once (`Afloat`, a field of the entity) and moves it by what the surface did since its last tick, less with depth, nothing
  24 blocks down. The game's own physics run in that frame, unchanged. The slope pushes: boats slide and are turned along the wave (`slide`).
- `mixin/sea`: where the game asks the **blocks** for water it gets the wave's answer: fluid height, eyes (air), begin to swim, swim up, a boat's status and level. `SeaFlyingMixin`: nobody is thrown out for flying on a crest.
- Who moves what: a player and their boat: their client; other mobs and boats: the server; items: both. A fishing hook ticks on the flat sea and is put back.
- **Who draws no waves** (no Halcyon, no ray tracing, Waves on Flat) has a flat sea for body and boat, and others are put onto it. Their client says so (`GeoNetwork.Waves`); with nobody who sees waves the server works out nothing.
- Client: `arrives`/`drawn`: others' height comes some ticks late, so it is kept as height over the wave and put onto this client's own wave. `SeaClient.lean`: hull and riders lie along it.
- Clocks: server `gameTime / 20`; client two ticks ahead (`AHEAD`): a frame shows the way to the place of the last tick, and its waves at `gameTime + partial`.

## Numbers
`CalmGrid.area` at rest: 14 us a frame (`WavesTest`), before 300 to 560 in the game.
`WavesTest`, highest wave at one place in 8 hours: wind 2.5: 0.1 blocks, 10: 6.0, 14: 10.2, 18: 12.9. A point: 0.55 us, a place's strengths once a minute: 21 us.
Server with the mod suite, wind 14, waves 6 blocks up and down, a hundred things (40 boats, 20 pigs, 20 cod, 20 items): boats 0.31 to 0.38 blocks in the water, always afloat, also while a pier calms the sea around them.
Cost a tick, dev PC on 2 cores (affinity 0xF, `-Pcpus=4`), 2026-12-31: middle 0.31 ms, 99 % 0.61, most 1.15 (whole tick 2.1); with all cores 0.16. The FX-9370 itself is not measured.
Client: own boat 0.33 to 0.45 below the wave drawn, still or rowed. Another player's boat on this client's waves: 0.27 to 0.49; on a client that draws none: 0.37, steady.

## Tests in the game
- `./gradlew :mod:runServer -PwithMods -PwithPerf -PseaTest=x,z -PseaWind=14,10,0.6`: a hundred things on a storm for a minute, then a pier among them ("SEATEST" lines).
- Two players: the first client with `-Dgeoforge.seaRide.port=n` opens its world, the second has `@localhost:n` as world and `-Dgeoforge.seaRide.watch=true`.
- `-Dgeoforge.seaWind=x,z,rough` holds a wind over every sea, for picture and physics alike. `-Dgeoforge.seaRide=x,z,world,folder` (client): sits in a boat, rows, swims, sinks, takes pictures ("SEARIDE" lines).

## Gotchas
- An item that is thrown in sinks some blocks and comes up slowly: that is the game's own way, not the waves'.
- `seaTest` leaves its pier: a second run at the same place begins calm. Take another place.
- On another machine's server a client has no far land (Farfield), so Halcyon draws no waves there and that player floats on a flat sea.
- The phases come from the game time, not the time of day: sleeping and `/time set` do not make the sea jump.
- `highestWaves` is not the model's: two worlds that differ in nothing else share one planet model. Ask the world's own settings.
- Waves under 12 blocks exist only in Halcyon's pictures. `-Dhalcyon.weather` changes only the picture; for both use `geoforge.seaWind`.
- Building, buckets, pathfinding and spawning know the flat sea. A boat put onto it is set onto the wave in its first tick.
- Halcyon's own waves (worlds that are not Geoforge's) move nothing; they are ripples.
