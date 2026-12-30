# Weather  (`core/model/Weather`, `WeatherPattern`, `AirPhysics`; `mod/api/GeoWeather`; client `screen/WeatherLayer`, `compat/halcyon/GeoWeatherSource`)
Design: `docs/superpowers/specs/2026-12-25-weather-and-atmosphere-design.md`, built with Halcyon in steps W1 to W6. Since W5 it rains by it (world setting "local weather", default on).

## `Weather.at(x, z, seconds, out, from)`
- 29 numbers for a place (game blocks) and a time: a pure function of the planet and the clock. Server and clients agree without a message; nothing is saved. Any thread, no allocation.
- **Clock:** `Weather.seconds(dayTime)`: real seconds at the world's normal pace. The hour and the date are worked back from it. `GeoWeather.seconds(weather, level)` for a `Level`.
- **Air is regional:** it uses the mean height of nine places 1,000 blocks apart, not the block's own. `TEMPERATURE` is meant for the height `GROUND`; colder by 0.052 degC a block above it.
  With the block's own height rain changed from one side of a cliff to the other.
- **`LOWLAND`** is the height of the low land around (`MacroL0.lowland`: the lower third of the land within 8,000 blocks, on a grid made with the world, smoothed). Halcyon hangs its clouds over it:
  over `GROUND` a range lifted its own clouds, and no mountain ever stood in one. `WeatherTest.mountainsStandAboveTheLowland`.
- **Two winds:** `CARRY_*` moves patterns and changes with the place only; `WIND_*` is what one feels (stronger in a low, sea breeze by day). Moving patterns with the second one tears them.
- **Rain never falls from open sky:** the low deck is closed (`HUMIDITY_LOW` exactly 1) before `RAIN` leaves 0, and the air rises there by at least 0.2. `WeatherTest` holds this.
- **Share of rain:** the wettest share p of the time, `0.02 + 0.45 h^1.5` by the climate's humidity h, more on the windward side. On land: dry climates 4 %, temperate 13 %, humid 41 %.
- **What fog needs** (W4; Halcyon's `FogModel` makes it): `CHILL`, how much colder hollows get on a clear night (up to 6 degC at sunrise, 0 from 11 o'clock on), and `WATER_TEMPERATURE`, which hardly follows the day.
  `WeatherTest.foggyMornings` copies Halcyon's rule, change both: on land that is not frozen fog in hollows on 23 % of temperate and 30 % of humid mornings, none in dry land; steam over 26 % of temperate waters.
  Clear means `HUMIDITY_LOW` under 0.65: Halcyon's low clouds only begin above 0.6.
- **What forests breathe out:** `BREATH`, degrees by which plants lift the dew point under them: up to 5, by plant cover and warmth, most around 6:30 and 20:00 (`AirPhysics.breathed`), less in wind.
  `WeatherTest.foggyForests` prints how often Halcyon's rule then gives fog (share of days at 7 / 12 / 21 o'clock): mild forest 45 / 0 / 8 %, wet forest 83 / 1 / 53, jungle 98 / 1 / 70.
- **What is in the water** (`WaterBody`; `DIRT`, `ALGAE`, `PEAT`, 0 to 1): earth in rivers of dry land, after rain and at shallow windy coasts; small plants in warm low water, marshes and cool coasts; peat in marshes and northern bogs.
  The deep sea is nearly clear. Halcyon makes colour, sight and darkness of it (its `water.glsl`). `WeatherTest.waterByPlace`.
- **Lava** for Halcyon's cave fog: `WeatherSource.lava`, from `Geothermal.lavaY`; not a value of the weather.
- **Heaps belong to the day:** `RISING` follows the warmth of the land (up by day, down by night, nothing over water). `WeatherTest.skyByClimate` prints and bounds how much of the time the sky is clear, scattered, broken and closed: dry 72 / 14 / 6 / 8 %, temperate 43 / 22 / 13 / 22, humid 19 / 14 / 16 / 51. It copies the formula of Halcyon's `CloudModel`: change both.
- Storms need a dew point of 8 degC or more, unstable air, and a cell within a low: 0.4 % of the time in temperate, 2 % in humid climates.
- **Gales at sea** (`GALE`, the user's wish, 2026-12-30): where a deep low blows hardest over open water, its thickest cells thunder without any heat and the wind is up to a fifth stronger (18.8 blocks/s at most). 0.2 % of the time; `WeatherTest.thunderOnlyInTheWorstStormsAtSea`.

## Rain in the game (W5): `core/model/RainCells`, `mod/world/LocalRain`, `client/LocalRainClient`
- `RainCells`: rain and storm per cell of 64 x 64 blocks, asked once in 10 s. `LocalRain`: rain above 0.1 rains for the game, storm above 0.35 (and rain) thunders.
- Mixins answer the game's questions place by place: `Level.isRainingAt`, snow and cauldrons (`tickPrecipitation`), lightning (`tickChunk`), fire, bees and hives.
- The game never starts rain for the whole world (its delays are held at 12,000). `/weather rain|thunder|clear` still does: while it holds (also fading out), the game answers by itself; clients are told (`held_weather`), and `GeoWeatherSource` hands Halcyon the command's weather everywhere (`hold`: a closed wet deck and storms, or none).
- Client: the game's rain and thunder level follows the air over the camera (sounds, splashes, dimming); Halcyon draws its own rain from the weather.
- `/geoforge weather` says whether it rains there for the game.
- Server check: `./gradlew :mod:runServer -Pselftest=1,0,0 -Prain` (`RainCheck`): farmland wet under rain, drying under a dry sky, thunder over a storm, a command takes over, cost per tick.

## `WeatherPattern`
Two tileable noise maps from the seed (systems 160,000 blocks a repeat, cells 24,000), each used twice, carried by the wind; a pattern lives 40 minutes and fades into the next.
`rank` makes "20 % of the time" mean 20 %. The maths are those of the old `WeatherField` (git baa10cd).

## Where it shows
- `/geoforge weather`: all values at your place.
- World map, button "Weather": rain, damp air, temperature, wind, renewed every 10 s.
- Halcyon: `GeoWeatherSource`, a copy of its interface in `mod/src/halcyonApi`. Halcyon asks for 3 x 64 x 64 points every 10 s.

## Gotchas
- Every value must be smooth: under 1 % of its range a block, 2 % a second (`WeatherTest.smoothInPlace`, `smoothInTime`). Narrow `smoothstep` windows and divisions by a small rain share break it.
- Numbers of `Weather` and `WeatherSource` must match by name. New values go at the end, in both.
- Rows of points go through `Weather.row`: a row shares its latitude, clock and river cells (`Weather.Line`), 21 % faster than point by point, bit for bit the same.
- Cost: 0.75 us a point on the dev PC in rows (0.96 before; 1.0 to 1.6 pinned to 2 cores then) (`debug/weather/profile.md`); Halcyon asks for 12,288 points every 10 s on a worker thread.
