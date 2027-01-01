# Geoforge

![A castle on a snowy slope above a misty valley, on a Geoforge planet, drawn by Halcyon](docs/images/castle.webp)

A world generator for whole planets: continents from moving plates, rivers that carve their valleys, climate that decides the biomes, and seasons.

## Needs
- Minecraft 1.21.1, Fabric Loader 0.16 or newer, Java 21, Fabric API
- Advised: C2ME, ScalableLux, Lithium. All tested mods and versions: [MODS.txt](MODS.txt)

## Play
Create New World > More > World Type: **Geoforge Planet**. "Customize" shows the map and lets you pick the spawn. New worlds only.
On a server it goes on the server and on every player's side.

In the game, press **0** (in the number row; you can change it under Controls > Key Binds > Geoforge) to open the map of your planet: drag to move, scroll to zoom, click to pick a point. Operators can teleport there.

## Recommended mods
The biome and generation mods Geoforge is built and tested with. All are optional. When several add the same kind of structure, each site picks one of them.

- **Biomes and plants:** [Nature's Spirit](https://modrinth.com/mod/natures-spirit), [Galosphere](https://modrinth.com/mod/galosphere), [\[Let's Do\] BloomingNature](https://modrinth.com/mod/lets-do-bloomingnature), [\[Let's Do\] Meadow](https://modrinth.com/mod/lets-do-meadow), [\[Let's Do\] Alpine Whispers](https://modrinth.com/mod/lets-do-alpine-whispers)
- **Dungeons, strongholds and mines:** [Dungeons and Taverns](https://modrinth.com/mod/dungeons-and-taverns), [its Ancient City](https://modrinth.com/mod/dungeons-and-taverns-ancient-city-overhaul), [Nether Fortress](https://modrinth.com/mod/dungeons-and-taverns-nether-fortress-overhaul), [Pillager Outpost](https://modrinth.com/mod/dungeons-and-taverns-pillager-outpost-overhaul), [Stronghold](https://modrinth.com/mod/dungeons-and-taverns-stronghold-overhaul), [Swamp Hut overhauls](https://modrinth.com/mod/dungeons-and-taverns-swamp-hut-overhaul), [YUNG's Better Dungeons](https://modrinth.com/mod/yungs-better-dungeons), [Better Mineshafts](https://modrinth.com/mod/yungs-better-mineshafts), [Better Nether Fortresses](https://modrinth.com/mod/yungs-better-nether-fortresses), [Better Ocean Monuments](https://modrinth.com/mod/yungs-better-ocean-monuments), [Better Strongholds](https://modrinth.com/mod/yungs-better-strongholds), [When Dungeons Arise](https://modrinth.com/mod/when-dungeons-arise), [Seven Seas](https://modrinth.com/mod/when-dungeons-arise-seven-seas), [Epic Structures: Dungeons](https://modrinth.com/mod/epic-structures-dungeons)
- **Villages, towns and castles:** [Luki's Grand Capitals](https://modrinth.com/mod/lukis-grand-capitals), [Medieval Buildings](https://modrinth.com/mod/medieval-buildings), [Villages&Pillages](https://modrinth.com/mod/villages-and-pillages), [Epic Structures: Villages](https://modrinth.com/mod/epic-structures-villages-standalone-edition), [Ancient Structures: Edo Japan](https://modrinth.com/mod/ancient-structures-edo-japan), [Japanese Castle](https://modrinth.com/mod/japanese-castle), [Japanese Temple](https://modrinth.com/mod/japanese-temple), [Grim Kingdoms](https://modrinth.com/mod/grim-kingdoms-lost-structures-ruins)
- **Ruins:** [Better Archeology](https://modrinth.com/mod/better-archeology), [Philip's Ruins](https://modrinth.com/mod/philips-ruins), [Forest Ruins](https://modrinth.com/mod/forest-ruins), [Moss Ruins](https://modrinth.com/mod/moss-ruins), [Abu Simbel](https://modrinth.com/mod/abusimbel), [Ancient Jungle Ring](https://modrinth.com/mod/ancient-jungle-ring), [Aztec Ruins](https://modrinth.com/mod/aztec-ruins), [Delfos](https://modrinth.com/mod/delfos), [Mycenae](https://modrinth.com/mod/mycenae), [Newgrange](https://modrinth.com/mod/newgrange), [Petra](https://modrinth.com/mod/petra), [Stonehenge](https://modrinth.com/mod/stonehenge)
- **Other structures:** [Moog's Voyager Structures](https://modrinth.com/mod/moogs-voyager-structures), [Structory](https://modrinth.com/mod/structory), [Yggdrasil](https://modrinth.com/mod/yggdrasil-structure), [ATi Structures](https://modrinth.com/mod/ati-structures-vanilla-edition), [Discoveria](https://modrinth.com/mod/discoveria), [Katters Structures](https://modrinth.com/mod/katters-structures), [Little Structures](https://modrinth.com/mod/little-structures), [Red's More Structures](https://modrinth.com/mod/reds-more-structures), [Friends&Foes](https://modrinth.com/mod/friends-and-foes), [its Beekeeper Hut](https://modrinth.com/mod/friends-and-foes-beekeeper-hut-fabric), [Epic Structures: Igloo](https://modrinth.com/mod/epic-structures-igloo), [Jungle Temples](https://modrinth.com/mod/epic-structures-jungle-temples), [Witch Huts](https://modrinth.com/mod/epic-structures-witch-huts), [YUNG's Bridges](https://modrinth.com/mod/yungs-bridges), [YUNG's Extras](https://modrinth.com/mod/yungs-extras)

Some need library mods, which their pages name. The tested versions are in [MODS.txt](MODS.txt).
Do not add YUNG's Better Caves: it removes the normal caves, and its own do not work on a Geoforge planet.

## Build
`./gradlew build` with Java 21. The jar lands in `mod/build/libs`. How it works: [DESIGN.md](DESIGN.md).

## Licence
[MIT](LICENSE). You may use, read, change and share it, also in modpacks, as long as you keep the credit to DJn0cide.
