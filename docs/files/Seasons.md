# Seasons  (`core/model/Calendar`, `core/model/PlantSeason`, `mod/api/GeoCalendar`, `mod/season/`, client `season/`, `mixin/vinery/`)
Design: `docs/superpowers/specs/2026-12-24-seasons-and-weather-design.md` (five steps; this is step 1). Setting: `GeoSettings.seasons`.

## Date
- `Calendar`: pure functions of the level's day time. 60 days a year, 15 a season, day 0 = first day of spring in the north, the south half a year apart. Nothing is saved or sent.
- `GeoCalendar`: the same for a `Level`, on server and client, plus `season(level, z)`, `text(level, z)`, `seasonsOn(level)` (temperature: overworld only), `worldHasSeasons(level)` (the date:
  every dimension). `GeoCalendar.server` / `client` are the settings each side knows, set by the entry points.
- `GeoCalendar.dayLength(level)`: game ticks a day takes (minutes * 1200). `GeoClimate.at(..., dayTime)`: the climate on another date. Both for Equilibrium's crops.
- `/geoforge date`, `/geoforge date set <day>` (days since day 0, keeps the hour). **Gotcha:** `/time set day` sends the world back to day 0; `/time add` is safe.
- Halcyon2 has a year of 60 days of its own (`rt/Astronomy.YEAR`), from the same day 0. Change both or neither.

## Temperature
- `MacroL0.temperature(x, z, height, dayTime)` = yearly mean + `seasonalSwing` * `Calendar.wave`: warmest day 20, coldest day 50 (north). Swing 4 degC at 40 degrees on a coast, 16 deep inland, 0 at the equator.
- Only `GeoClimate.Sample.temperature` has it. Worldgen, biomes and trees use the yearly mean: no version bump when this changes.
- `-PseasonDay=<0-59>` (`-Dgeoforge.seasonDay`): climate and plants of that day, whatever the clock says (Equilibrium's scenes always set the clock to day 0: run them with day 5, the yearly mean).

## Wine (Vinery 1.5.6)
- `WineYearsMixin`: its day and year become the calendar's. `WineYearComponentMixin`: every bottle reads as 60 days a year, one year a level, and a year's effect is what a level's was (6 x 200 ticks).
  `VineryPlatformMixin`: the same numbers for new bottles, or they would not stack with old ones. **Two places for the same numbers**; a saved bottle has years per level 1, so nothing is applied twice.
- All `defaultRequire 0`: after a Vinery update run the self-test, a lost hook is silent.

## Plant colours
- `PlantSeason.of(mean, swing, ...)`: yellow, orange, grey from the **temperature of the place**, not the date; `mix` moves a plant's own tint towards them and keeps its brightness, so kinds and biomes stay different.
- `PlantKinds` + `geoforge_plant_kinds.json`: which plant is `autumn` (with its colour), `evergreen` or `grass`. **A new tree mod needs its line there**, or its leaves turn russet.
- `SeasonTint` wraps every `BlockColor` in `BlockColors.register` (`BlockColorsMixin`): vanilla, Fabric mods, Sodium and Halcyon2 all take their colours from there. Sodium replaces some; `SodiumColorsMixin` keeps ours.
  **Gotcha:** Sodium notes the colour at the head of `register`, so our mixin has priority 500 (first); at 1000 nothing changed under Sodium.
  Items, blocks drawn in screens and other dimensions keep plain colours. Halcyon2's far land asks through a world of air and also gets the plain colour, on purpose: its shader turns it.
- **Far land:** `GeoClimate.plants` (a grid of `PlantSeason`, any thread) and `plant` (how a block turns) go through Farfield's `FarWorld` to Halcyon2 (`docs/plans/M7/far-seasons.md` there, branches `season-colours`).
  Its shader has the numbers of `PlantSeason.mix` again, and its test 1,000 answers of ours: change both.
- `SeasonRefresh`: the colour is part of the built chunk. Eight steps a day (`GeoCalendar.plantTime`, far land too); sections with plants whose colour moved by a 32nd are built again, nearest first, 4 a tick (32 after a jump of the date).
  `core/model/SectionColours` keeps what each section was built with: after an interrupted pass unseen sections are always built again, and one seen for the first time is marked twice (Sodium ignores a mark while its first build runs).
- Leaves without a tint in their model cannot change: Meadow, Alpine Whispers, Vinery's fruit trees.

## Checks
`CalendarTest`, `PlantSeasonTest`, `SectionColoursTest`; in game `./gradlew :mod:runServer -PwithMods -PwithPerf -Pselftest=1,0,0 -Pseasons` (`world/SeasonCheck`): date, temperature, cost, wine. Numbers: `debug/seasons-calendar/profile.md`.
