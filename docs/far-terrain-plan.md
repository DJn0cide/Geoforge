# Far terrain: plan with milestones (2026-12-23, approved; T0 to T6 done)
What it is and why: `far-terrain-design.md` (tiers, format, distances). This file: what was measured, how it is drawn, the order of work. Farfield stays a mod
of its own (own repo, made in T0); Halcyon draws; Geoforge answers "what is at this column".

## Measured (`debug/far-terrain/profile.md`; dev PC, 4 threads, default world, two places)
A whole view: full detail to 512 blocks, half the detail each time the distance doubles, out to 65,536 blocks (4096 chunks). 6.55 million columns.
| | Place A | Place B |
|---|---|---|
| Rough (heights only), whole view | 8.3 s | 7.9 s |
| Guessed (trees, villages, structures), whole view | 57.5 s | 37.1 s |
| - nearest 512 blocks | 2.5 s | 0.7 s |
| Faces after merging | 20.0 M | 17.2 M |
| Data, packed | 9.8 MB | 8.4 MB |

What it says:
1. **Triangles as for chunks do not fit at this detail.** 17 to 20 million faces are 34 to 40 million triangles; at the 47 bytes a triangle our chunks need that is 1.6 to 1.9 GB of
   video memory for the tracing structures alone. The data itself is tiny.
2. **Structures are the slow part.** The levels of 8 and 16 blocks a column cost 45 to 190 us a column, all others 2.4 to 12. `LodStructures` builds the real buildings
   there on first sight (its limit is 16 blocks a column); one tile took 6 s. Without them the guessed view is near 10 s.
3. Far levels merge badly (about 5 faces a column): neighbours differ in height nearly everywhere.

## How it is drawn: two ways, chosen by a test (T0)
| | A: triangles | B: columns walked in the shader |
|---|---|---|
| How | every tile a tracing structure, as chunks today | a ray that leaves the loaded chunks steps through the tile's columns, with a coarse height map to skip air |
| Memory | 1.6 to 1.9 GB full detail; about a quarter at half detail | 60 to 100 MB (estimate) |
| Changing a tile | rebuild its structure | write a few bytes |
| Speed | the card's tracing units | plain shader work: unknown, the risk |
Far terrain lies behind the loaded chunks, so B can be a pass of its own for the rays that found nothing near: near pixels pay nothing and the big shaders do not grow (more registers
in them cost everybody: parallax, `plans/M5/pbr.md`). **Decided in T0: B, columns, at full detail everywhere** (`Farfield/docs/drawing-test.md`): 85 to 88 MB and at most 1.10 ms for first hit and sun with every pixel far;
A needs 1.5 to 1.7 GB, at 0.41 ms. One bounce adds about 1 ms: T3 decides.

## Milestones
**T0 done (2026-12-23):** Farfield repo, tile format with tests, three captured views, drawing test, four in-game scenes (`far-open`, `far-high`, `far-village`, `far-cavern` in Halcyon) with
their baseline in `debug/far-terrain/profile.md`. Coast and mountain scenes are chosen in T1, when there is far land to look at.
**T1 done (2026-12-23):** rough land in the game, how: `docs/plans/M7/far-land.md` in Halcyon; numbers: `debug/far-terrain/profile.md`. New scenes `far-coast`, `far-mountain`, `far-night`, `far-flight`.
- **Shadows (user):** traced up to a quarter of the reach, beyond it only the sides' own shade; all other light from a precomputed sky table. (Measured: it saves next to nothing, the curve hides that land.)
- **Missed:** the whole rough view takes 3.4 to 7.3 s, not always 5; right after joining the longest. The first 512 blocks are there in 0.2 to 1.1 s.
- **Dry shafts in the deep ocean are in the real chunks too:** a river that runs on under the sea ends in a lake whose level lies below the world (-575), and `ColumnSampler.column` lets it replace the
  ocean (line 1415 catches this for rivers, not for lakes). 1,582 of 4,096 columns at -26752, 52608. Fixed in worldgen 18 (2026-12-23): `docs/files/L0Sim-and-Hydrology.md`.

**T2 done (2026-12-23):** structures, rivers, ice, glowing blocks. Whole view after a jump 11 to 15 s, the first one after starting the game 15 to 16 s (land complete after 10 s). A level change
alters 0.0 to 0.2 % of the picture. Coasts, rivers and lakes lie exactly on the real ones; trees match in kind and number but not one by one (real chunks: T4).
**T3 done (2026-12-24):** mountains shade the loaded land, water and glass show and mirror far land, lamps light what stands around them, slopes no longer shimmer. Numbers and
traps: Halcyon's `docs/plans/M7/far-light.md`.
**Speed round (2026-12-24):** whole view 1.3 to 1.6 times faster, far pass 7 to 19 % cheaper, hitches in flight gone (Java's garbage collector): `debug/far-fast/profile.md` here and in Halcyon.
**T4 done (2026-12-24):** where a chunk was once generated, far land shows it as it is: trees one by one, builds, changes within about two seconds, also after a restart. 1.0 KB a chunk (goal 3), nothing on the
server's thread while playing, whole view 7 to 12 s, 0.2 s where one was before. How: Farfield's `docs/real-chunks.md`. Singleplayer only; no setting yet (T6).
**T5 done (2026-12-24):** below ground the big caverns go on for 2048 blocks beyond the loaded chunks, lit only by their own berries, lava and magma. 0.0 to 0.4 ms a frame, about 100 to 130 MB more video memory, both
only down there. Dug tunnels and small caves are not shown. How: Farfield's `docs/caves.md`, Halcyon's `docs/plans/M7/far-caves.md`. No setting yet (T6).
**T6 done (2026-12-24):** Halcyon settings, category Far land: distance (off to 8192 chunks, 4096 by default), detail (Low, High, Ultra, or by the card's memory), caverns, threads. Frame time, memory and loading of each: Halcyon's `docs/plans/M7/far-settings.md`. Not measured: loading on 2 pinned cores (FX-9370).
`docs/plans/M7/far-settings.md`.
Data and drawing take turns, so every milestone from T1 on is something to look at. (Until now the roadmap had all of the data first, M6, and drawing after, M7. The format depends
on how it is drawn, and mistakes in far land are seen in the game, not in exported images.)

| | Work | Must reach |
|---|---|---|
| **T0** Foundation and drawing test | Farfield repo; tile format; one captured view drawn as A and as B, timed; test scenes (mountain view, coast, forest edge, high flight, cavern) and the baseline | one way chosen: at most 1.5 ms a frame at 1440p FSR Quality, 500 MB. If neither gets there: lower default detail, then ask the user |
| **T1** Rough land in the game | tile queue around the player, rough tier out to 4096 chunks, detail levels, planet curve, haze, no gap or overlap at the edge of the real chunks | first 512 blocks in 1 s, whole view in 5 s; no frame over 2 ms of processor work; heights match generated chunks within a block at full detail (the sampler's own limit) |
| **T2** Real-looking land | guessed tier: biome colours, layers, rivers, trees, roads, villages, structures (built last, on their own queue); water, ice and glowing blocks as materials | whole view in 15 s, nothing waits for a structure; trees, rivers and villages line up with generated chunks; no visible jump when a better tier or level arrives |
| **T3** Light and stability | sun shadows of mountains on the land near you and far, reflections of far land in water, far lamps by night, denoiser and upscaler in motion | flicker as low as near terrain (`breathe.py`), no trails in flight; within 2 ms all together |
| **T4** Real chunks and your builds | exact tier from generated chunks, edits (about once a second), saved to disk per world, thrown away on a new `WORLDGEN_VERSION` | a tower survives a restart and shows from afar; no added server tick time; at most 3 KB per changed chunk |
| **T5** Caves | big caverns beyond the loaded chunks, no sky light leaking in from below | a large cavern goes on past chunk distance, dark where it should be |
| **T6** Settings and close | settings below, weaker cards, FX-9370 limits, full test run, docs, merge question | off costs nothing; High inside 8.3 ms in every scene |

After version 1, as decided: other players' builds, client uploads. Generation on the graphics card: only if T1 or T2 miss their times; the sampler is 3,000 lines of exact maths and
would exist twice.

## Settings (asked again at T6)
Far terrain distance (off to 4096 chunks), far detail (how soon it halves), generation threads. "Generate exact data ahead" stays off and out of the first version.

## Risks
- **B too slow at flat angles** (a ray along the ground crosses thousands of columns): the coarse height map must skip most; measured first of all.
- **Shimmer:** a far column is about a pixel. Detail levels are chosen so that it never gets smaller; colours are averaged when levels are made.
- **Edge of the real chunks:** guessed land differs from real chunks by single blocks and trees. The exact tier (T4) heals it where you have been.
- **Noise:** far pixels get sun, sky and one cheap bounce at most; their light changes slowly.
- **Weak processors:** the FX-9370 has about a fifth of the dev PC: the same view takes minutes there. In singleplayer only for now; threads run at the lowest priority.
- **Not testable here:** NVIDIA and older Radeon cards.

## Every milestone
Own branch in each repo, scenes and numbers before and after, docs and code map in the same commit, validation 0, one question to the user about merging.
