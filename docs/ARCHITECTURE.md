# Architecture

How Riven generates terrain (`TerrainMap.VERSION`, logged at startup). Feature details are in [FEATURES.md](FEATURES.md);
the runtime stack is in [RUNTIME.md](RUNTIME.md); version history is in
[CHANGELOG.md](../CHANGELOG.md).

## Determinism contract

Generated geometry is a pure function of the world seed, the packaged definitions
(`src/main/resources/riven-*.json`) and the world's layout scale (`WorldScale`, from the
generator options level.dat saves; blank means 1). Final block states and biome colors also use
the world's resolved definitions snapshot. Request order, thread count, cache state and eviction must
not change any result. Memos publish immutable decisions through atomic references; concurrent
misses may duplicate cold work but cannot produce different values. An evicted entry rebuilds as
a new object equal to the old, so a value that refers to another memo's entries compares them by
key, never by reference (`Shore.Segment.is`: a coast form keeps its segment while the segment memo
may rebuild it). Memos with a `SharedBuild`
(every `CellMemo` and hydrology plans, not the deep caves' `SharedPlans`) give concurrent misses on one key
a single build, which publishes its value before it lets go of the key and first looks for the
value again, so a miss that raced a build ending finds the value instead of building it again.
`ContinentalMap` keeps a direct-mapped memo of integer-column samples (`columnMemo`, 65,536
slots, about 13 MB): planners, certificates and final columns read the same columns many times
(24.2 million intent reads of 2.0 million columns in one 32 km arrival on seed 2485331).
A surface cut plan's shore guard reads its protection disk's rim at every column and its inside
on a world-aligned 4-block lattice (a reserved shore is many blocks wide); `tools/checks/CutGuardCheck`
builds the sites of six seed and scale windows both ways and finds every decision equal.
In-build parallelism (drainage scans, network and plan builds) runs through `BuildPool` on the
host's bounded pool (Cubature's build pool in the game, a shared bounded pool in tools) or on the
calling thread, never the JVM's common pool; the caller always works its own loop, so a bounded
pool cannot deadlock on a single build. At world load `RivenWorldType` requests Cubature's pool
before constructing the biome provider and passes it through `WorldGenerationContext` to
`GenerationMaps`, so the climate coverage and the spine tiles it needs already use the host's
pool. The cube provider later adopts the same pool; Cubature owns shutdown. Failed map or biome
provider construction releases its own resources. Riven's failure cleanup abandons a completed
pool request only when no other pending or live construction owns it.
Preview columns build on their own thread alone
(`BuildPool.alone`): a distant preview tile can start regional builds native generation needs
much later, and on the shared pool those would hold the helpers native builds wait for. Cubature also prepares regional plans ahead of the
players through `ICubeGenerator.prepareRegion` ("Preparation within bounds" in DECISIONS.md):
`TerrainMap.prepareRegion` builds one hydrology owner cell's drainage networks and plan, then its
coast forms and sediment. With a regional store (a world on a host that offers one) it bakes: it
writes every network the cell's plan and its neighbours' could read (the cell, 1.5 cells of
neighbours and one owner width of clearance, plus reach) straight to the store, keeps none in the
drainage memo and skips those already stored, so preparation is bounded by disk rather than heap;
the cell's own plan waits for demand while the plan memo has no room. Without a store it declines
once a memo would pass its headroom: a quarter of a set-associative memo, half the drainage memo,
or 10 MB x layout squared of networks. A `CellMemo`
keeps each cell in either of two slots and a miss replaces the older entry, so cells no longer read age out and
two cells sharing a slot do not rebuild each other on every read (with a fixed victim, two
continents' drainage networks did, and a 16 km check on seed 5 ran for hours). Memos of cells
that keep their size in blocks are sized at the 8 km layout and grow with the layout scale
squared (`WorldScale.areaScaled`), so a larger world holds as large a share of what it reads:
hydrology plans, flood cells, the cold, volcanic and cut lanes' decisions (`cacheSets` x
`cacheWays`) and anchors, carver eligibility and sinkhole cells. The whole 32 km world at
128-block spacing then repeats in 1.8 s on 4 threads (`RegionalCacheProbe`, 81,036 columns);
with the site memos at their 8 km size it took 52.8 s, each column rebuilding certificates
another had evicted. A drainage query
takes the continents whose support reaches the column, then builds only those with an own cell of
their network grid within the query's reach plus a bound on how far a channel strays from its
cells (the largest meander offset and three cells). Each continent's own cells come from the same
continental samples its network reads, so a skipped network could not have answered;
`tools/checks/DrainagePruneCheck` compares answers with and without the skip. The terrain
atlas proves this per render: `tools/terrain_atlas.py render --verify` re-samples in reverse
order on a different thread count and requires an identical SHA-256 digest of every layer and
site decision. Samples are reused per thread, so each stage result registers with
`TerrainMap.Sample` where it is declared, by the phase that runs it, and every column clears the
stages it skips in one call; `tools/checks/SampleHistoryCheck` proves a reused sample equals a
fresh one.

Each definition carries a fingerprint that fresh instances record. Changing a definition, a
composition order, a tie-break or a loop order at a budget limit changes worlds and needs a fresh
instance.

### Rules that keep worlds reproducible

- **Determinism.** Generated content is a pure function of the seed and the world's recorded
  definitions (packaged defaults plus mapping layers, resolved when a world is created into
  `data/riven/definitions.json`). Request order, threads, caches and eviction must not change
  results.
- **Definitions.** Tunable values belong in `src/main/resources/riven-*.json`. Each definition is
  fingerprinted, so editing one, even its notes, is a content change that needs fresh worlds. The
  two gameplay files, `riven-player-effects.json` and `riven-hazards.json`, are the exception: they
  are no part of the terrain identity.
- **Bounded, pure planning.** Region tiles, per-continent drainage and column caches are pure
  functions of seed, definitions and coordinates, held in bounded caches whose eviction cannot
  change results. Riven has no order-dependent state and starts no threads: its in-build
  parallelism runs on an executor Cubature supplies, never the JVM's common pool. Preparing pure
  regional plans ahead of demand is encouraged within the bounds in
  [DECISIONS.md](DECISIONS.md) (Preparation within bounds). Cubature's worker pools
  change timing, never content.
- **One owner per placement.** Riven decides every block in its worlds; no other mod's world
  generator runs there (`useVanillaChunkWorldGenerators=false`). Native cubes and the distant
  preview share one sampler and one set of block rules, so a new fluid, light emitter or
  decoration needs matching preview support before distant parity is claimed.
- **Upstream stays upstream.** Cleanroom is used as an official, unmodified release.

## Derived regional storage

The kept climate draw's `Drainage` checks its bounded memory memo first. On a miss, the existing
single-flight computation rechecks the memo, then tries a verified regional file before the pure
build and a cache write on that builder's thread. The store is bound after climate selection and
before the context is published. Hydrology plans and the other regional services retain their
memory memos. Public tools constructors, the ordinary atlas and no-store goldens are memory-only;
dedicated storage checks opt in explicitly. Stored maps require the standard terrain-height
reference.

`RegionalIdentity` freezes the packaged definition catalogue before use, all but the two gameplay
files. The seed, exact layout bits and terrain version join those fingerprints in the namespace;
each file also verifies its kind, region key, format and codec versions, full identity and body checksum.
Geometry reads the packaged rules; world-resolved block bindings and biome colors are applied
outside this stored graph. Missing, stale, malformed or unreadable files are misses. Cache-write
failures leave the computed value usable, while unexpected codec failures propagate.

The flat drainage layout preserves channel and bin order, nullable arrays, lake fields and raw
floating bits. A read maps the file through a confined FFM arena, reconstructs an immutable heap
graph and closes the arena before publishing it. The graph retains no mapped segment or entry
from another memo. Writers force a temporary file and atomically rename it; concurrent writers
of one key publish identical content. Riven starts no storage threads.

Cubature supplies the cache root beside the save. The `WorldServer` factory uses a separate token
per construction, with its own store handle when the host directory is non-null. A failure
releases only that construction's resources. World unload terminates that world's ownership,
while server stop closes the server epoch's stores. Late results release their detached handles.
The factory and selected pool abandonment run on the server thread; terminal unload cleanup
also accepts the shutdown hook. Store closure and host callbacks run outside ownership locks.
A null host directory leaves generation on its memory-only path.

Demand fills the persistent tier and files remain until removal. Memory hits perform no storage
work, so they do not retry failed writes or recreate deleted files. A later memory miss can
rebuild and store the same value.

## Entry points

| Path | Caller | What it samples |
| --- | --- | --- |
| `RivenWorldType.Generator.generateCube` | Cubature, native cubes | One `NativeColumns` entry per chunk column: `TerrainMap.sample` once per column, assembled by the column engine and stored as its runs of blocks and roles, read by every cube between the lowest soil and the reference top (Y 351); cubes wholly under the ground also read each 4x4x4 cell's depth biome from the entry |
| `RivenWorldType.Generator.generateColumn` | Cubature, biome arrays | The same `NativeColumns` entry's habitats |
| `RivenWorldType.Generator.prepareRetainedColumn` | Cubature generation workers, held arrivals | Retains the immutable `NativeColumns` entry until the host installs the destination column or releases the last arrival |
| `RivenWorldType.Generator.cubeClass` / `regenerable` / `surfaceBand` | Optional host capability (`ICubeClassification`) | Loaded bounds and completed memo or retained columns, including required neighbours; missing required facts yield `UNKNOWN` or no surface band |
| `TerrainPreview.createTerrainPreviewSampler` | Cubature's distant terrain (the generator delegates to it) | `TerrainMap.sample` per preview column, assembled by the column engine and emitted as its runs |
| `ClimateBiomeProvider` | Minecraft biome queries | `surfaceHabitat`; spawn biomes exclude ocean, deep ocean, river, swamp and all three beach biomes |
| `RivenSpawn` | Forge `CreateSpawnPosition` | First dry land column, in 64-block rings out to 16,384 blocks, with a 16-block dry margin |
| `CeilingHandler` | Forge server tick and block break | Loaded blocks over and around players below Y-512 ("Falling ceilings") |
| `RivenHazards` | OrthLib's air and heat challenges, once a second per survival player | The subsurface climate at the player's head: air below Y-512, heat from 40 °C |
| `PlayerEffects` | Forge player tick | The subsurface climate at the player's feet; heat effects stop where an answer blocks all of OrthLib's heat |
| `/riven` (`RivenCommand`, report in `ColumnReport`) | Player | All observations at the player's column |

`TerrainPreview` is the one preview sampler. It holds the seed maps, tree sites and ground cover
and nothing of a world. Its `identity` hashes the regional identity (terrain version, seed, layout
scale bits, every packaged terrain definition's fingerprint), the recorded definitions'
fingerprint and the block each recorded role and catalogue entry resolved to, so two sides with equal identities
emit equal columns. The server's generator builds it on its own maps and, through Cubature's
`IClientTerrainPreviewOffer`, offers each joining client what it needs to build the same one: the
factory name `riven`, the identity, the seed, the generator options (the layout scale) and the
recorded definitions as bytes, 4.9 KB in all for the packaged defaults. On the client
`TerrainPreview.fromServer`, the factory Riven registers at mod construction, parses those,
compares the identity before building any map and declines unless it is the server's (another
Riven build, or an optional mod's block resolved differently); it uses no world, no save
directory and no live biome provider. A single-player client samples the integrated server's
generator instead (Cubature `docs/CUBE-SOURCE.md`, section 8). `PreviewParityCheck` with sources
`generator,join` requires equal identities and equal digests between the generator and a preview
built from the bytes of the join message alone: at seed 8675309 the forest and mountain windows
agree at levels 0 to 5 (1,392 tiles each), as do a 32 km world's levels 7 and 6.

Cubes entirely below the lowest possible soil are filled with stone directly unless an aquifer
intersects them; cubes above the highest possible surface are air. `NativeColumns` holds
resolved chunk columns in a set-associative cache (`nativeColumnCache` in `riven-terrain.json`,
1,024 entries, about 8 MB) of immutable entries, so a column is sampled once rather than once per
cube. Held arrivals use the optional `IRetainedColumnPreparation` contract: a worker reserves one
immutable column independently of ordinary memo eviction, and every column lookup checks those
reservations first. Overlapping reservations share their value and release it after the last owner
closes. Cubature bounds the held keys and owns release after installation, replacement, departure or
shutdown, including a worker finishing an abandoned request. Builds run outside reservation-map
locks; an ordinary same-key build in flight cannot block a lookup of a prepared reservation.

Completed entries also record their highest native non-air top, conservative raw geometry bounds
and logical ground kinds. `ICubeClassification` combines these with loaded boulder, tree and
ground-cover limits and completed neighbouring entries. Queries use only already-held memo or
retained values and never build, load, prepare or wait for missing data. `EMPTY` certifies that
ordinary generation into a fresh primer produces only air and no 3D biome entries. Missing
required summaries or unsupported feature reach yields `UNKNOWN`; `DETAILED` and `UNKNOWN`
require ordinary generation. The optional inclusive cube-Y `surfaceBand` covers generated
surface ground, fluids and decorations, or is absent when its bounds cannot be proved.
`regenerable` holds for an `EMPTY` cube over an `EMPTY` cube: population spawns animals only from
the cube holding their feet, on the raw surface every `EMPTY` cube lies above, so populating such a
cube creates nothing, and Cubature leaves it unsaved until something changes it. Population that
places blocks would have to narrow this.

Surface and water queries (`NativeColumns.surface` for tree sites' clearance,
`NativeColumns.water` for reeds beside water) read a held chunk column or resolve just their one
column, with a small per-thread cache, so distant previews do not build whole chunk columns for
them. Clearance only asks whether a column rises above a height (`NativeColumns.surfaceAbove`):
carving never raises a column's top, so the uncarved runs settle most answers and only the rest is
carved. Population asks the same way whether a cube holds its anchor column's surface, so a sky
cube beside cubes loaded from disk (a pregenerated world) does not build a cold chunk column on
the server thread. `tools/checks/SurfaceQueryCheck` proves the queries equal the chunk column's and the bound
holds. Blocks come from the catalogue (`riven-catalogue.json`): every block the generator places
is one `TerrainBlock` entry, its id prefixed by its kind
(`rock.gabbro`), with tags and candidate states of which the first registered wins, so later
candidates are the stand-ins. Definitions name entries by id; the generator's code names the
vanilla, soil, decoration and formation entries it needs as `TerrainBlock` constants.
`TerrainColumn` resolves each entry to its Minecraft state and logs which entries resolved to a
stand-in; the catalogue is the only block table. Population (FEATURES.md, "Population") spawns a chunk's first animals and writes no block, so no
content depends on the order cubes populate in.

## Map graph

`GenerationMaps` (one per seed, owned by `WorldGenerationContext`) builds every service once:

```mermaid
flowchart TD
  T[TemperatureMap] --> C[ClimateMap]
  P[PlateMap] --> BE[BaseElevationMap]
  O[ContinentalOutlineMap] --> CS[ClimateStructureMap]
  BE --> CS
  CS --> CF[ClimateForcingMap]
  CF --> C
  O --> CM[ContinentalMap]
  P --> PR[ProvinceMap]
  CM --> SP[SpineMap]
  SP --> PR
  CM --> PR
  C --> PR
  PR --> TM
  PR --> BT
  RP[RegionalProfileMap] --> BT[BaseTerrainMap]
  BE --> BT
  S[SubstrateMap] --> TM
  C --> TM
  CM --> TM
  BT --> TM
  P --> TM
  SR[SurfaceRules]
```

Dependencies run one way. Earlier services never read later ones; no service reads final
terrain to make a selection.

## Planning boundaries

`TerrainMap` exposes five boundaries. Planners read only the boundary their contract names;
they never call `surfaceHabitat` or final `sample`.

| Boundary | Available facts | Excluded |
| --- | --- | --- |
| `intent` | Outline, marine ownership and ocean water, climate and the province (effective climate), base terrain, shore intent | Local hydrology, all shaping |
| `habitat` | Intent plus local surface-water and lens plans | Final terrain, coastal emergence |
| `sampleBeforeMajorFeatures` | Habitat, erosion, regional passes; constrained ocean bed on marine columns | Major forms, carvers, drylands, coastal formations |
| `sampleBeforeRocky` | Complete earlier surface with shore/water constraints and roof seal | Coast forms |
| `sampleBeforeSediment` | The above plus the coast's forms and roof seal | Coast sediment |

Major-form certificates read `sampleBeforeMajorFeatures` on the shared site-certificate lattice
(every 8 blocks, world-aligned, since v56) over their support plus an anchor and halo, so a site
decision costs the same whatever resolution a native cube or a preview tile requests; the coast's forms read their facts from `sampleBeforeRocky` and its
sediment from `sampleBeforeSediment`. `surfaceHabitat` is for final biome consumers and runs
final shaping where a native coastal plan exists.

```mermaid
flowchart TD
  O[Outline] --> M[Marine ownership]
  O --> CS[Climate structure] --> CF[Climate classification]
  M --> I[Intent]
  CF --> I
  I --> H[Hydro plans]
  I --> B[Ocean-bed geometry]
  B --> H
  H --> L[Land: erosion, regional passes]
  H --> Q[Marine: ocean bed, water constraint, roof seal]
  L --> A[Major forms, landmarks, carvers, cuts]
  A --> D[Drylands]
  D --> W[Shore shaping, water constraint, roof seal]
  W --> R[Coast forms, roof seal]
  Q --> R
  R --> S[Coast sediment, roof seal]
  S --> F[Final biome and block resolution]
```

## Composition order

Land columns run, in order: erosion, regional passes, volcanic, cold,
mountains, regional landmarks, surface carvers, general surface cuts, drylands, shore
shaping, hydrology constraint, coast forms, coast sediment. Marine columns run ocean bed,
hydrology constraint and roof seal, then the coastal stages. This order is part of the generator
definition:

- `Sites` prevents major supports from stacking. Each winner is decided from seeded raw
  neighbors with a coordinate tie-break; rejected winners leave empty space.
- Dryland alternatives read one common parent within their stage; ocean ridge, trench and bank
  alternatives read the same shelf parent. These are compositions, not erosion simulations.
- Drylands read the applied major and cut results to attenuate their detail.
- Shore shaping precedes the hydrology constraint. Later coastal plans certify their parents and
  preserve water reservations; reapplying all constraints afterwards would change them.
- Roof sealing clips a lake (lens) interval conservatively; a later raised surface does not
  recreate removed water.
- After the geology column, each sample reads its flood cell (`FloodMap`), then its cave
  entrances. A flood cell's level comes from its center's sample up to the geology column, which
  reads neither flood cells nor caves, so no sample depends on itself.

Within `Hydro`, construction runs network and lake, supplemental basins, expanded coastal
decisions, lens, then river decisions, so rivers see completed coastal reservations. Sampling
applies the lens, network/lake/river, then basins; later bodies keep existing wet ownership.

## The column engine

`worldgen.engine` assembles each column's crust once, as runs of `bottom`, catalogue entry, role
and zone (`AssembledColumn`), for native cubes, the distant preview, the one-column queries and
`/riven` alike. It is Minecraft-free; `TerrainColumn` maps entries to states. Definitions are read
once (`Assembly`): the zone tree in `riven-zones.json` and the setting thresholds and tables in
`riven-surface.json`. The crust runs from the reference top to the crust floor, with one cavity,
the sky, whose roof band (8 blocks, 16 where the column is wet) no carve but an entrance cuts. Its
sub-zones, the first that holds winning, are the root at and below geology's deep surface, the
surface band (the 8 blocks from the ground down), the skin (to 40 blocks down) and the body
between; runs split at their bands and carry the sub-zone as their zone. A zone's boundaries are
fixed Ys, depths below the ground or horizons the shape publishes (the ground and the ground
under deposits, the water, an aquifer's pocket, geology's deep surface, lava level and
unconformity, a flood cell's band).

An `Assembler` runs fixed passes, each writing half-open intervals by splitting runs, so cost
follows a column's transitions:

1. **Shape** (`CrustShape` over the terrain sample): raise the ground to the sky's floor (for a
   coast form with a volume, the ground before it); lay sediment over it; build a stack's or
   arch's solid and carve an arch's tunnel or a sea cave; open the aquifer as a pocket; then
   the caves. `CaveMap` walks a native column bottom-up, each block taking the first of the carve
   forms its sub-zone allows that opens it (`CaveMap.FORMS`: chamber rooms in magma alone,
   fissures, lava tubes, the root's geodes, lava rivers, pillar halls and tunnels, the basement's
   caverns, joint mazes, vein galleries and tunnels, the layered rock's caverns, tunnels, karst,
   bedding planes, domes and salt halls). Its voids, linings, pools and decorations enter the shape
   as caves under the roof band, entrances whole.
2. **Materials:** the classifier (`CrustSettings`) says which settings hold at the floor, the
   cavity's table picks the first in its order, and its top, soil and subsoil layers are written
   over raised rock, counted down from the floor. A row without a subsoil takes the next holding
   row's.
3. **Bed:** bed runs take their rock from the zone's bed source (`CrustStrata`: geology and its
   tint bands).
4. **Fills:** open space takes its cavity's fluid up to its level (water to the water horizon), a
   pocket its own level, and air above. Carved caves take theirs by a fixed precedence
   (`CaveFills`, D15): lava up to the lava horizon, then an aquifer's water to its level, then a
   cave pool, then a flood cell's band, then air; water freezes where the void's (or pool's) depth
   biome is frozen. Cave dressing (pools, seeps, decorations) reads the same precedence before
   assembly.

What a pass may write over is the engine's rule (`Shape.Pass`): built rock is never carved, caves
never cut a coast form's void, a pocket only opens raised or laid ground, and materials touch
raised rock only. `tools/checks/AssembledColumnCheck` proves runs cover the crust, `at` and `role`
agree with them, columns are equal cold, from reused buffers and in reverse order, soil roles lie
only in their layer and every role is legal for its pass, that every carved block's family comes
from a form its sub-zone allows, the roof band holds but at entrances and carved space is filled
by the precedence, and that native chunk columns store exactly the assembled runs. The native cube writer then swaps rock for content where the column
says so: an ore body's ore first (only below the top of the column's highest bed run), else the
host rock's unstable stone on an unstable floor; the distant preview keeps the rock. Realms keep
their own cube path below the crust floor: the realm's rock, then `DeepCaves` cut out of it, with the unstable stone of what is left.

What the deep caves remember lies in one `CavePlans` a world, shared by every thread that makes
cubes: the finished plans of each cave type and the columns drawn from them, in stores of fixed
size (`SharedPlans`). A plan depends on the seed and its cell
alone and never changes once it is kept. Nobody waits for one: a thread that misses plans for
itself, outside any lock, and the first to finish is kept, so a plan may ask for other plans while
it is made. A full store drops its oldest plan of that place, which is only planned again. The
keys do not name the seed, so a store is never shared between worlds; the generator makes its own
and lets go of it with the world. Each cube being made also takes a `DeepCaves` from a pool, which
is scratch space only. `tools/checks/SharedCavePlansCheck` carves the same cubes from 12 threads
in shuffled orders, two worlds at once and with stores too small to hold a neighbourhood, and
finds every cell equal to one thread's.

`UnstableStone` then says which of the remaining rock is unstable, from `unstable` in
riven-realms.json. A block's answer reads the caves' cells round it: up to 3 to the sides and as far
down as the deepest fall allowed. A weak floor over lava is judged as a whole patch, which all its
blocks share, with the blocks beside it that a player can stand on: no more than a cube's width to
the sides, and a wider patch stays rock. Cells outside the cube come from carving the neighbour cubes, whose
cells `CavePlans` remembers too, never from the world, so the answer is the same whatever cube is
made first. A pattern is noise with a threshold read off its own distribution, so a definition names
the share of space it covers. `tools/checks/UnstableStoneCheck` (`wb check unstable-stone`) holds the
rules over eight seeds.

## Falling ceilings

Unstable stone falls as a floor from its own walk hooks (`BlockUnstableStone`). The four deep rocks'
also falls as a ceiling, and that is a server rule rather than a block's: `Ceilings` holds who sets
one off, the warning, the piece that falls (the floors' join), each player's pause and the server's
budget for ceiling falls, over a `Site` interface with no game type; `CeilingHandler` gives it the
server's survival players, their mining and the world. Every ten ticks a player below Y-512 who is
not sneaking has each of the 3x3 columns walked up to its first block that is not open (one that
blocks movement): at most 62 positions, each column's blocker read a second time to see whether it
is an unstable stone, spread over the ticks by player. Every read asks first whether the block is
loaded, so nothing is ever generated or loaded for it. Numbers are `unstable.ceiling` and
`unstable.behaviour` in riven-content.json. Warnings and stones waiting for the budget live in
memory only: a server stop drops them and leaves the stones in place. `tools/checks/CeilingCheck`
(`wb check ceiling`) holds the rules.

## Feature sites

`Sites` (configured in `riven-terrain.json`) places sparse major features on a 288-block cell
grid (terrain-v130: one mode). Each lane (landmark, carver, general cut, cold, volcanic) draws its
own anchor in every cell from a lane-salted key with its `laneDensity`; the salts are stable, so a
lane leaving changes no other lane's anchors. An anchor is admitted only if no higher-priority
anchor of its own lane, whose own anchor-local admission passes (earlier facts, memoized per
cell), lies within twice that lane's radius; supports of different lanes may overlap and compose
in stage order. Per-lane maximum radii: carver, cut, landmark 259; volcanic 288; cold 816 blocks.

Each family's terrain adapter then certifies its admitted site against the earlier parent and
rejects it when the footprint fails, without rerolling. Mountains stand on no site: since
terrain-v130 their plans sit at nodes along the continents' spines (`SpineMap.nodes`), and the
retired continent crests and the shared-competition mode are gone.

Raising features do not exclude the shore: the major features (volcanic, cold, mountains) keep the
coast through the band envelope in `Shore`, capped only inside a coast segment's band, and only
water, marine anchors and marine footprints exclude them. Cuts and drylands keep the shore
reservation (`shoreReservationInCoastalPlainWidths`), since lowering near the sea could open dry
basins.

## Scratch and fractional queries

Callers own scratch `Sample` objects; never share one between simultaneous calls. `intent` and
`habitat` refresh only `BaseSample` facts. Fractional coordinates deliberately omit some
native-only formations, and alternate erosion-octave queries are diagnostic variants; neither
substitutes for the integer, canonical native and preview path when checking parity.

## Definitions

| File | Owner |
| --- | --- |
| `riven-terrain-height-reference.json` | Adopted height reference (`TerrainHeightReference`): datum, crust floor Y-512 and world floor Y-1664 (allocation to Y384), cloud base Y256 (`WorldType.getCloudHeight`), feature widths and elevations |
| `riven-realms.json` | The descent (`RealmMap`): the crust realms' depth biomes and what their caves hold; realms below the crust: bands, biomes, geology (zones, rock bodies, inclusions, seams) and open transitions with boundary rocks; the deep caves' unstable stone |
| `riven-subsurface-climate.json` | Temperature, humidity and air below the ground (`SubsurfaceClimate`); biome rules may test them |
| `riven-player-effects.json` | Player effects from the subsurface climate (`PlayerEffects`); gameplay, not generated content. Shipped defaults for the server option `config/riven/player-effects.json`, which the server reads instead |
| `riven-hazards.json` | The deep air and heat (`AirRules`, `HeatRules`, `RivenHazards`): where each starts, how fast it harms and recovers, warnings and harm, handed to OrthLib's air and heat challenges; gameplay, not generated content. Shipped defaults for the server option `config/riven/hazards.json`, which the server reads instead |
| `riven-terrain.json` | Broad intent blends and `Sites` |
| `riven-continents.json` | Outline family, tuning, shelf and native water admission |
| `riven-base-elevation.json`, `riven-base-terrain.json`, `riven-terrain-regions.json` | Inland elevation, relief composition and regional profiles |
| `riven-climate-forcing.json`, `riven-substrate.json` | Earlier regional axis, moisture forcing, material permissions |
| `riven-terrain-passes.json`, `riven-landmarks.json`, `riven-surface-carvers.json` | Regional passes, landmarks, legacy carvers |
| `riven-mountains.json`, `riven-drylands.json`, `riven-cold-regions.json`, `riven-volcanic.json`, `riven-general-surface-cuts.json` | Contributed land families |
| `riven-coasts.json`, `riven-ocean-floors.json`, `riven-estuaries.json` | Coast and seabed |
| `riven-hydrology.json`, `riven-lakes.json`, `riven-rivers.json` | Water |
| `riven-habitats.json`, `riven-surface-rules.json` | Biome palettes; why a column's ground shows rock |
| `riven-zones.json`, `riven-surface.json` | The column engine's zones, setting thresholds and setting tables |
| `riven-catalogue.json` | Every block the generator places (`TerrainBlock` entries): kind, tags, candidate block states; definitions name entries by id |
