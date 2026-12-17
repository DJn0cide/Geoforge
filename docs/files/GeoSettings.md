# GeoSettings  (`core/.../core/GeoSettings.java`)
Immutable record of every world-generation setting; it *is* the world's identity.

## What it does
- Fields: seed, map size (default 5,000,000 x 2,500,000 blocks), land fraction, plate count, mountain height, erosion,
  river/lake density, temperature/humidity offsets, polar extent/layout, biome size, structure spacing, ore and
  geothermal strength, spawn X/Z (`AUTO` = pick), `horizontalScale` (compression), `worldScale`.
- `defaults(seed)`, `withX(...)` copy-builders (every new field must be added to ALL of them and to the codecs).
- `macroHash()` = hash of everything that affects the macro simulation (spawn excluded: it only translates);
  `hash()` = all settings. `ModelCache` keys on `macroHash()`.
- `WORLDGEN_VERSION` (now 16): bump on ANY change that alters generated output. Never reuse a number.
- `effectivePolarLayout()`: 0 south continent + north ocean (Earth), 1 mirrored, 2 both oceans, 3 ...

## Update when
Adding a setting: also `world/GeoCodecs.java`, `GeoCustomizeScreen.java`, `DeterminismTest`, and ask whether the
setting needs a Customize-screen control. Describe the field here.
