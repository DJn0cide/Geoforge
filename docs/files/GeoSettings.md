# GeoSettings  (`core/.../core/GeoSettings.java`)
Immutable record of every world-generation setting; it *is* the world's identity.

## What it does
- Fields: seed, map size (default 5,000,000 x 2,500,000 blocks), land fraction, plate count, mountain height, erosion,
  river/lake density, temperature/humidity offsets, polar extent/layout, biome size, structure spacing, ore and
  geothermal strength, spawn X/Z (`AUTO` = pick), `horizontalScale` (compression), `worldScale`, `dayMinutes`, `seasons`, `localWeather`, `highestWaves`.
- `dayMinutes` (24-60, default 24; vanilla is 20): how long a day lasts. In no hash and no reason to bump the version. A day keeps 24000 steps;
  `dayTicks(gameTime, minutes)` says in which game ticks the clock moves. `DayLengthMixin` (server) and `ClientDayLengthMixin` both ask it, so they
  agree without extra packets. Worlds saved without the field get 24. Game time is untouched: crops, phantoms and Commonwealth's village days (their own
  24000 ticks) keep the 20-minute day.
- `seasons` (default on, also for worlds saved without it): the temperature follows the year, wine and plant colours with it (`Seasons.md`). In no hash.
- `highestWaves` (0, 5, 10, 15 blocks; default 15, also for worlds saved without it): the sea's highest waves (`Sea.md`), 0 a flat sea. In no hash and not in what Farfield compares, or stored far land would be thrown away.
- `defaults(seed)`, `withX(...)` copy-builders (every new field must be added to ALL of them and to the codecs).
- `macroHash()` = hash of everything that affects the macro simulation (spawn excluded: it only translates);
  `hash()` = all settings. `ModelCache` keys on `macroHash()`.
- `WORLDGEN_VERSION` (now 23): bump on ANY change that alters generated output. Never reuse a number.
- `effectivePolarLayout()`: 0 south continent + north ocean (Earth), 1 mirrored, 2 both oceans, 3 ...

## Update when
Adding a setting: also `world/GeoCodecs.java` (the main group is at the codec's 16-field limit: use a nested one), `GeoNetwork`, `GeoCustomizeScreen.java`, `DeterminismTest`, and ask whether the
setting needs a Customize-screen control. Describe the field here.
