# Countries (worldgen 22)

`core/model/Countries` (shapes), `Geology.isles` / `F_DALE F_GLEN F_ALP F_RED F_CANYON` (where), `ColumnSampler.countries / lochs / tidalFlats`
(blending and water), `BiomeClassifier.country` (climate), `SurfaceBuilder` (materials).

| Country | After | Where | Share of land (seed 12345) |
|---|---|---|---|
| dales | Yorkshire, Wales | 2 to 17 °C, wet, milder half of its regions | 2.4 % |
| glens | Scottish Highlands | the colder half of the same regions | 1.6 % |
| alp | Appenzell, Alpstein | 9 to 19 °C, wet, other regions (colder, and the meadows lie under snow) | 2.3 % |
| red, canyon | Monument Valley, Glen Canyon | over 8 °C, humidity under 0.4, outside the desert ranges | 2.1 % + 1.6 % |

- `room(mx, mz)`: blocks to the nearest L1 river or lake (straight lines between its nodes, cached per cell), so the big valleys follow the real rivers.
  It works without gathered river segments (erosion tiles, site probes). Callers bend the position first, else the straight lines show.
- **Dales**: broad green hills 60 to 115 high, a limestone scar, groves in open pasture (SP_FIELD). No walls or lanes: tried, the user does not want them.
- **Glens**: U-shaped, side glens along the zero lines of `side`, crags in beds, moraine hummocks. **Lochs** (`lochSite`): long lakes on side glens
  only, never within 230 blocks of an L1 river (a river would stand over the lake); the slopes within `LOCH_BANK` blocks run down to the shore. Few sites pass; most fail on that or on the slope of the floor.
- **Alp**: rolling meadows, a wooded slope, a sheer wall, fins of rock on top.
- **Red desert**: `buttes` (mesas, buttes, spires on rubble cones, one per 760 blocks at most) over the older `mesaShape` tables. **Canyons**:
  `canyonRise` lifts the plateau 105 blocks, `upland` gets the same lift and `ardeche` lets the river cut a bending gorge with one sheer wall. No lift near lakes.
- **Estuaries**: `tidalFlats` in sheltered bays of the dales and glens.
- `oCalm` holds back drainage carving and erosion, `oWoods` caps the trees (fields are open, groves full), `oLand2` is the surface (SP_FIELD ... SP_RED_ROCK).
- `Result.green`: in the dales, glens and alp `BiomePicker` leaves out biomes in autumn colours (golden, maple, aspen); no climate avoids them all.
- Real mountains keep their own shape: the countries fade out between 330 and 520 blocks of base height.
- **Gotcha:** these conditions ask for the macro climate; the polar deserts are dry too, so anything "desert" needs a temperature limit.
- **Gotcha:** `ColumnSampler.slope` does not include these shapes; ask the heights when the real slope matters.
