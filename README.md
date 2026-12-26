<p align="center"><img src=".github/assets/banner.svg" alt="Riven by Orthrus Research" width="100%"></p>

<p align="center">
<a href="#status"><img alt="Status: research preview" src="https://img.shields.io/badge/status-research%20preview-000000?style=flat-square&labelColor=000000"></a>
<a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-000000?style=flat-square&labelColor=000000"></a>
<a href="https://discord.gg/qCVqhXtSzR"><img alt="Discord" src="https://img.shields.io/badge/discord-join-000000?style=flat-square&labelColor=000000"></a>
</p>

Riven is a deterministic terrain generator for Minecraft 1.12.2 cubic worlds. From one seed it
builds continents and oceans, climate, relief, drainage, coasts, geology, caves, biomes and
vegetation, and the same terrain model supplies both the world and its distant view. It runs on
official [Cleanroom](https://github.com/CleanroomMC/Cleanroom) with
[Cubature](https://github.com/orthrus-research/Cubature), the Orthrus Research fork of
CubicChunks.

## Status

Research preview: public for study and testing. Every terrain version changes generated content
and needs fresh worlds; no version yet promises compatibility with existing worlds. The current
version is terrain-v158, the terrain model's own number ([CHANGELOG.md](CHANGELOG.md)). Worlds made
before v158 need a fresh world, those made before the deep caves (v153) among them: an old one
would get caves, or other caves, in deep cubes nobody has visited, cut off flat against the saved
ones. Nothing protects such a world, and there is no compatibility code. Pre-releases, when there
are any, are on the [releases page](https://github.com/orthrus-research/Riven/releases); otherwise build from source.

## What Riven generates

| Layer | Contents |
| --- | --- |
| World | Y-1664 to Y383: the surface and crust down to Y-512, then the Beneath and the Infernal Deep, with gradual boundaries. Layout tuned for 8 km worlds and scalable from 4 to 64 km. |
| Continents and climate | Seeded continents and oceans; temperature and moisture with an upwind moisture correction. |
| Land | Base relief with erosion and regional passes, and fifteen contributed landform families, from continental outlines and ocean floors to mountains, coasts and rivers ([THIRD-PARTY.md](THIRD-PARTY.md)). |
| Water | Drainage networks per continent, from headwater streams to rivers; lakes, wetlands and lagoons; underground lakes and flooded caves. |
| Underground | Geology with 13 host stones and their deposits, and 21 rocks of the deep realms' own; ores from a mineral catalog (GTCEu: Reloaded's overworld veins when it is installed, vanilla ores otherwise); caves through ten depth biomes, and six kinds of deep cave in the Beneath and the Infernal Deep, joined by rare great shafts. |
| Surface life | 76 `riven:` biomes chosen from climate and terrain; trees from 34 species; boulders and ground cover. |
| Distant view | The distant preview samples the same model as native cubes. |

Every layer and its definition file: [docs/FEATURES.md](docs/FEATURES.md).

Riven ships no gear against its deep dangers, and the deepest level may be out of reach in
survival unless another mod supplies it.

## For players and pack makers

| Component | Version | |
| --- | --- | --- |
| Minecraft | 1.12.2 | |
| Cleanroom | 0.7.14-alpha, official | Required |
| Java | 26 | The tested runtime |
| Cubature | 0.2.1.1 | Required |
| Quadrature | 0.1.0-dev.1 | Required on the client: draws cubic worlds and the distant view |
| GTCEu: Reloaded | The tested profile's | Optional: the ore catalog |
| OrthLib | 0.7.1-dev or later | Required: the deep air runs on its challenge API |
| Fugue, Scalar Legacy | 0.25.5, 1.0.1 | In the tested profile |

The tested profile is the launch in [project.toml](project.toml) (`[launch.default]`): every file by SHA-256 as
a revision of [orthrus-set](https://github.com/orthrus-research/orthrus-set) names it.

Before creating a world, set `defaultMinHeight=-1664` and `defaultMaxHeight=384` in the server's
`config/cubicchunks.cfg`, then choose the **Riven** world type (`level-type=riven`). Cubature
fixes a world's height when the world is created. In game, `/riven` reports climate, terrain,
biome and feature diagnostics at your position, and F3 shows the biome.

## For addon and mod developers

Riven decides every block in its worlds: no other mod's world generator runs there
(`useVanillaChunkWorldGenerators=false`). Its biomes are registered as `riven:` biomes that extend
the vanilla class of their kind. Packs bind Riven's materials to their own blocks through mapping
layers in `config/riven/mappings/`, which resolve once when a world is created into
`data/riven/definitions.json`. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Building from source

You need JDK 26 (Gradle itself runs on it; the project builds with Temurin 26) and Python 3.10 or newer for
the build's checks. The Gradle wrapper fetches Gradle, and the build fetches the Java 8 that CleanroomGradle's renamer
needs and the Cubature and GTCEu: Reloaded files Riven compiles against. The platform and those files come from
[orthrus-set](https://github.com/orthrus-research/orthrus-set), the shared build settings of Orthrus Research's mods.
`set.pin` names the revision, and a plain clone builds with nothing beside it:

```sh
./gradlew build
```

Use `gradlew.bat` on Windows. To build against a local clone of the Set instead, pass `-Pset.dir=<clone>`.

`./gradlew build` compiles the mod for Cleanroom, compiles the diagnostic helpers and runs three of Riven's offline
checks (`checkDefinitions`, `checkSampleHistory` with `checkCoastStretch`, and `checkFalls`), which build the terrain
generator without Minecraft and verify its definitions and sampling. Pass `-PrivenPython=<python>` when `python3` is
not the interpreter to use. It writes:

| File | Contents |
| --- | --- |
| `build/libs/riven-<version>.jar` | The mod as the game loads it, with the license texts |
| `build/libs/riven-<version>-sources.jar` | Its sources, with the same license texts |
| `build/libs/riven-<version>-mcp.jar` | The same classes with development (MCP) names, to compile other mods against; not for a game |

The version is `mod_version` in `gradle.properties`.

The tool tests are Python; CI runs them on 3.14:

```sh
python -m venv .local/atlas-venv
.local/atlas-venv/bin/python -m pip install -r tools/requirements-atlas.txt -r tools/observability/requirements.txt
.local/atlas-venv/bin/python -B -m unittest discover -s tools -p 'test_*.py'
```

Tests that need Cubature's lab tools are skipped unless a Cubature checkout sits beside this one. The build and the
tool tests are the checks a change must pass; [build.yml](.github/workflows/build.yml) runs both when someone
starts it. Maintainers land changes with Workbench, which runs heavier checks, such as
the golden atlas, listed in [project.toml](project.toml), and launches the game from the same set
([docs/RUNTIME.md](docs/RUNTIME.md), Launching).

[docs/TERRAIN-ATLAS.md](docs/TERRAIN-ATLAS.md) shows what the generator selects without starting the game, and
[docs/RUNTIME.md](docs/RUNTIME.md) covers instances, launching and the checks a change must pass (Building and CI,
Checks for a change).

## Documentation

| Document | Contents |
| --- | --- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Pipeline, determinism contract, planning boundaries, measured limits |
| [docs/FEATURES.md](docs/FEATURES.md) | Every generator layer, its families and definition file |
| [docs/RUNTIME.md](docs/RUNTIME.md) | Runtime profile, pins, launching, building |
| [docs/TERRAIN-ATLAS.md](docs/TERRAIN-ATLAS.md) | Offline seed maps, comparisons, sweeps and sections |
| [docs/OBSERVABILITY.md](docs/OBSERVABILITY.md) | Instrumented native captures and comparisons |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Standing and adopted decisions, the project commitments among them |
| [CHANGELOG.md](CHANGELOG.md) | Terrain versions and other changes |
| [THIRD-PARTY.md](THIRD-PARTY.md), [NOTICE.md](NOTICE.md) | Contributed sources and licenses |

- One reviewed change per commit. The message says what was run and what it showed.
- Documentation describes the current system: update the owning document rather than adding a
  new one. History is one line in `CHANGELOG.md`; decisions go in `docs/DECISIONS.md`.
- Run output and evidence stay under `.local`, which git ignores. Editor and tool
  configuration stays local as well (see `.gitignore`).

## Community

Questions and discussion: [Discord](https://discord.gg/qCVqhXtSzR). Bugs and requests: this
repository's issues. Security and private matters: admin@orthrus.cc. Pull requests are welcome;
see [CONTRIBUTING.md](CONTRIBUTING.md). For a change to generated terrain, open an issue first or
ask on Discord: such changes need fresh worlds and new golden digests. More about Riven:
[orthrus.cc/projects/riven](https://orthrus.cc/projects/riven).

## License

Original Riven material is offered under the [MIT License](LICENSE). The adapted erosion file remains MPL-2.0 and the
contributed kernels remain MIT; see [NOTICE.md](NOTICE.md) and [THIRD-PARTY.md](THIRD-PARTY.md). Binary and sources
JARs include every license and scope notice. Keep the MIT, MPL-2.0 and LGPL notices intact (`NOTICE.md`,
`THIRD-PARTY.md`, `src/main/resources/META-INF/licenses`). Code from FT's Geology, SeedGen or Supersymmetry is not
imported. Adapted material states its source, its license and what changed.

## Credits

The adapted [erosion filter](src/main/java/cc/orthrus/riven/worldgen/ErosionFilter.java) credits
[Rune Skovbo Johansen](https://blog.runevision.com/2026/03/fast-and-gorgeous-erosion-filter.html)
and [Luke Mitchell's CPU reference](https://github.com/lpmitchell/AdvancedTerrainErosion), and is
provided under MPL-2.0. Base terrain, plate blending and regional passes are independently
implemented. Regional shape research drew on
[libnoise's terrain composition](https://libnoise.sourceforge.net/tutorials/tutorial5.html),
[Red Blob Games' terracing discussion](https://www.redblobgames.com/maps/terrain-from-noise/#terraces)
and [Inigo Quilez's explanation of fBM and detail bands](https://iquilezles.org/articles/fbm/).

Water-layer concepts were checked against the
[USGS study of depressional-wetland groundwater connectivity](https://www.usgs.gov/publications/a-hydrologic-landscapes-perspective-groundwater-connectivity-depressional-wetlands)
and [NOAA's lagoon definition](https://oceanservice.noaa.gov/facts/lagoon.html). Riven's bounded
constructions are independent algorithms; these sources do not establish physical discharge,
salinity, permeability or ecosystem simulation.

The broader direction draws conceptual inspiration from
[FT's Geology](https://github.com/Jelada-Studios/fts-geology) by
[Jelada Studios](https://github.com/Jelada-Studios). Riven contains none of its implementation or
assets. Riven targets 1.12.2; players on newer versions should explore FT's Geology.

---

<sub>Riven is an [Orthrus Research](https://orthrus.cc) project ·
[All projects](https://orthrus.cc/projects) · [Texts](https://orthrus.cc/texts) ·
[Discord](https://discord.gg/qCVqhXtSzR)</sub>
