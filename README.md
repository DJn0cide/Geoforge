# Geoforge

![A castle on a snowy slope above a misty valley, on a Geoforge planet, drawn by Halcyon](docs/images/castle.webp)

A world generator for whole planets: continents from moving plates, rivers that carve their valleys, climate that decides the biomes, and seasons.

## Needs
- Minecraft 1.21.1, Fabric Loader 0.16 or newer, Java 21, Fabric API
- Advised: C2ME, ScalableLux, Lithium. All tested mods and versions: [MODS.txt](MODS.txt)

## Play
Create New World > More > World Type: **Geoforge Planet**. "Customize" shows the map and lets you pick the spawn. New worlds only.
On a server it goes on the server and on every player's side.

## Build
`./gradlew build` with Java 21. The jar lands in `mod/build/libs`. How it works: [DESIGN.md](DESIGN.md).

## Licence
[MIT](LICENSE). You may use, read, change and share it, also in modpacks, as long as you keep the credit to DJn0cide.
