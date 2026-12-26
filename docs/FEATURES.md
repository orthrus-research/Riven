# Features

One section per generator layer, in pipeline order. Each entry says what the layer does now, the
definition file and keys that tune it, the class that runs it and the check that tests it.
- Ordering, planning boundaries, site lanes and the determinism rules are in
  [ARCHITECTURE.md](ARCHITECTURE.md).
- Standing decisions are in [DECISIONS.md](DECISIONS.md).
- History and before/after measurements are in [CHANGELOG.md](../CHANGELOG.md).
- Licenses are in [THIRD-PARTY.md](../THIRD-PARTY.md).

Definitions are the JSON files under `src/main/resources`. The values quoted here are read from
them; the files are authoritative. Lengths are in blocks, tuned for an 8 km world. Counts marked
"computed" follow from the definitions and code.

The `atlas-golden` gate check pins every layer's sampled output: golden digests of fixed atlas
windows, re-sampled with another thread count and order. The checks named per entry test the
layer's own rules. "Gate" marks one of the 13 checks a push needs (RUNTIME.md). The others run by
hand with `tools/run_check.py <Check> [arguments]`.

## World scale

**Layout scale** (`WorldScale`): a per-world factor of 0.5-8 (4 to 64 km worlds).
- **Reading it:** it comes from the generator options (`scale=4`; `generator-settings` in
  server.properties, `wb play --param scale=4`, `terrain_atlas.py render --scale`) and is saved
  with the world. Unknown options fail rather than default.
- **Scaled with the layout:** the continental layout (lattice, warp, bays, bridges, shelter and
  strait reach), plate cells, volcanic provinces, province cells and spines, coast sites, and
  climate forcing's reach and lattice.
- **Scaled less:** climate wavelengths, raised to `layoutExponent`.
- **Self-similar:** coast detail; larger octaves fade in above scale 1.
- **Physical size kept** (`TerrainScale.HORIZONTAL`): landforms, rivers, mountains, coast bands and
  sites, so a larger world has more of them.
- **Memos:** memos tuned at 8 km grow with the layout squared.

The canonical world is seed 2485331 at scale 4 (32 km), and the atlas golden set includes a 32 km
window.

## Climate

Climate lengths follow the layout raised to `layoutExponent` (0.5, `riven-climate.json`), so a
32 km world holds more climate cycles than an 8 km one.

- **Temperature** (`TemperatureMap`, `temperature`): the mean plus a north-south belt
  (`beltPeriodBlocks`, `beltAmplitudeCelsius`) plus warped noise (`noiseAmplitudeCelsius` ±9 C).
  Five bands split at -5, 5, 15 and 25 C (`riven-biomes.json`).
- **Moisture** (`ClimateMap`, `moisture`): two noise octaves plus an east-west belt, so every
  temperature band spans dry to wet. `temperatureProfile` shifts moisture and its contrast by
  temperature: dry subtropics, a sharp hot band and a wet hottest edge put deserts beside
  rainforests. Dry is below 0.40, wet from 0.62. It is relative wetness, not rainfall.
- **Lapse rate** (`lapse`): at intent, after province offsets, a land column cools 0.2 C per block
  its coarse base height stands more than `startAboveSeaBlocks` (120) above the sea, and is
  reclassified.
- **Coverage** (`ClimateCoverage`, `coverage`): where geography leaves a climate short, the belts'
  phase is redrawn (up to 6 golden-ratio draws). The first draw in which all 15 climates form 3
  patches of 1 km² is kept, else the best for its rarest climate.
- **Climate structure** (`ClimateStructureMap`): land obstruction above the sea datum, from the
  outline and base elevation.
- **Climate forcing** (`ClimateForcingMap`, `riven-climate-forcing.json`): eight upwind samples
  along a fixed wind wet windward ground and dry the lee (`maximumWindwardFactor`,
  `maximumLeeFactor`). Upwind reads interpolate from a 32-block lattice in a bounded memo.
- **Classification:** 15 `ClimateRegion` classes (temperature x moisture) select habitats and
  biomes.

Checks: `ClimateCoverageCheck` requires each of the 15 climates to form at least 3 patches of
1 km² in each of 16 worlds at 32 km, and frozen land to average 15-20% and stay under 30%.
`ClimateForcingCheck` covers forcing, and `ClimateStructureCheck` the climate structure's marine
masking, datum and coastal transition.

## Provinces

`ProvinceMap` (`riven-provinces.json`) is the parent of biomes: provinces `cells.sizeBlocks`
(1,400) across, times the layout. Their points are jittered and read through a broad warp and
three fold-free shear octaves (`shearOctaves`), so borders bend into lobes. Each column belongs to
its nearest province, with an intensity rising from 0 at the border over `edgeBlocks`.

Every province has two faces, a land type and an ocean class (`oceans`: warm or cold, shelf or
deep, frozen), and each column takes the face of its own ground.

**Land types**, chosen once per world from facts no later shaping changes:
1. **Range and rift:** provinces with mean spine weight at least `spine.threshold` (0.15) become
   range, strongest first, up to range's share. Provinces near a divergent plate boundary become
   rift (`tectonic`).
2. **Foreland:** provinces within `foreland.reachCells` of a range, nearest first.
3. **Stable types:** the rest climb `stable.ladder` by a seeded level field: plain (coastal) or
   basin (interior), downs, upland, tableland. One capacitated assignment fills each type's
   `share` range.

A minimum the world cannot meet is logged as a shortfall, never forced; a province no type has
room for is logged as an overrun. The server log prints `Riven provinces:`, and `/riven` reports a
column's province, neighbour, intensity and climates.

**Climate.** Each province offsets climate by physical effects, never height, with one offset for
both faces (`climate`). Continentality dries the interior, and the sea wets the coast and pulls
its temperature toward 14 °C. Offsets blend across edges. `TerrainMap.intent` applies them once,
so later readers see effective climate.

**Ground.** Each type has a band of heights above the sea and a relief recipe (`types[]`):

| Type | Band | Relief | Ridged | Plateau | Benches |
| --- | --- | --- | --- | --- | --- |
| plain | 5-35 | 4 | 0 | 0 | 0 |
| basin | 2-25 | 3 | 0 | 0 | 0 |
| downs | 30-70 | 14 | 0.1 | 0 | 0.15 |
| upland | 60-130 | 30 | 0.25 | 0 | 0.35 |
| tableland | 90-170 | 30 | 0 | 1 | 0.7 |
| range | 50-110 | 60 | 0.5 | 0 | 0 |
| rift | 10-50 | 30 | 0.3 | 0 | 0.3 |
| foreland | 30-90 | 25 | 0.2 | 0 | 0 |

- **Levels:** a stable province's level follows its place on the level field for
  `stable.levelOrder` of it, so neighbours step up together from the coast. Range, rift and
  foreland draw theirs.
- **Blending:** levels, relief and shares blend across edges in `ProvinceGround`, a Catmull-Rom
  raster with exact derivatives.
- **Regional terms** (`regional`): each raster node adds a swell (`relief.swell`), an inland rise
  (`relief.inland` over the coast distance) and a range apron, so they cost a node, not a column.
- **Benches:** `relief.benches` steps the ground through three treads (`riven-base-terrain.json`
  `benches`), with risers placed by a raster-carried driver. Benches yield to spines.

**Landform classes** (`Terrain.Landform`, `riven-terrain.json` `landforms`). Every land column
carries one class and a strength:
- MOUNTAIN where the smoothed spine weight passes one half (spine 0.4, between
  `mountainSpineFrom` and `mountainSpineFull`);
- PLATEAU on a cap, SCARP on its edge;
- else its type's class (`provinceTypes`), with a tableland off its cap reading HILLS and a range
  off its spine FOOTHILLS.

The selector's character follows the class (DUNES where hot and dry). Land stages raise and cut
within one block above the sea up to the soft ceiling.

**Spines** (`SpineMap`, `spines`). Mountain ranges follow each landmass's medial axis: the ridge
of the distance to the coast, where its smoothed slope falls below `flatSlope`. A range is the
band around the axis, `widthShare` of the land's half width there. Its strength grows from none
at `halfWidthFromBlocks` to full at `halfWidthFullBlocks` (both times the layout). So broad
continents carry long, high ranges, and narrow land low ridges or none. The weight lifts the
ground by up to `spine.liftBlocks` (170) and pulls its relief toward a range's.
The plan is a pure raster in tiles with halos wide enough that every distance is exact: a
Euclidean distance transform of the sea, blurs, the slope and a feature transform.

`BaseTerrainMap` builds the ground from the level (`riven-base-terrain.json`):
- a slow `character` field makes most of a province calm and patches rugged;
- rolling relief carries the unridged share;
- `ridges` carry the ridged share, rotated and warped so crests curve with no lattice axis;
- `terraces` step the terraced share;
- a soft ceiling eases the top `ceilingSoftBlocks` below the highest legal surface.

**Plateaus and palettes.** A `relief.plateau` share makes the level a cap. Where the share, warped
by an edge field, passes one half the ground stands on the cap, joined by a terraced scarp
(`plateau`). The edge field leaves outlying mesas and notches canyons into the rim. Each type also
carries a landform palette (`types[].palette`): rounded hills, spurs, broad swells and hollows.

**Contour jitter** (`ContourJitter`, `contourJitter`). A short-wave warp through which a column
reads its ground and noise, so contour lines wander instead of running long and evenly spaced.
- **Fade:** it fades out as the broad slope climbs from 0.3 to 0.9.
- **Exact:** it is a true warp, so derivatives stay exact by the chain rule.
- **Shape only:** classification, erosion steering and every planner read the unjittered ground,
  so plans and reservations stand where they were.

Every term carries its exact derivative. Elevation classes read the ground's landform position
(`BaseElevationMap.position`).

Checks: `ProvinceCheck` (budgets, smooth offsets, reverse-order equality); `RegionalReliefCheck`
(gradients, a fold-free jitter); `ContourRunCheck` (unbroken contour runs on soil, by term).

## Continents and oceans

**Outline** (`ContinentalOutlineMap`, MIT kernels; `riven-continents.json`).
- **Draws:** every continent draws a family (`familyWeights`: harmonic, spine, potential), a
  log-scaled size (`sizeMin`-`sizeMax`), an area-preserving axis ratio and a coast roughness.
- **Lattice:** cells of the `tuning.spacing` lattice (times the layout) are occupied by chance,
  thinned where a cluster field is low, so continents cluster with archipelagos between.
- **Marine:** exact zero land weight is marine. The outline owns only the coast.

**Coast character.** A coast style field (`style*`) runs stretches from calm to rugged and scales
the large coast octaves. The warp is fold-free shear pairs.
- **Fjords and peninsulas:** each built continent plans them once, mostly on rugged coast
  (`fjord*`, `peninsula*`). Fjords wander inland, fork and sometimes continue as finger lakes. They
  are carved as a distance to a rough tube, so the score stays a coast distance.
- **Islands:** each cell draws up to `islandSlots` islands, scattered or in a chain.

**Outline traits** (`ContinentalMap.Sample`). Each column carries its owner continent's family,
size, axis ratio, roughness and interior depth, and these coast traits:
- `shelter`: coast concavity within `shelterReach`, positive in bays, blended across seams between
  continents;
- `cape`: the convex side on land;
- `shoaling`: a field splitting the coast into dissipative and reflective stretches.

Where continents meet at sea, a smooth union (`straitBlend`) rounds strait floors. Bays are a
per-continent draw, off by default (`bayProbability` 0).

**Ocean water and floors.**
- **Water** (`ContinentalMap`): every marine column holds water to Y62, and marine areas enclosed
  by land are inland seas at that datum, so no column is a dry basin. Coast distance is the outline
  score.
- **Floors** (`OceanBed`, MIT `OceanFloors`; `riven-ocean-floors.json`): shelf, slope, ridges,
  trenches and banks. The profile stretches with the coast style (`riven-continents.json` `shelf`),
  so shelves are broad off calm coast and narrow off rugged coast. Nearshore the bed rises toward
  the shoal floor (Y47) over a reach set by `shoaling`, never lowered.

**Coast plan** (`Shore`, `riven-coasts.json`). The coast comes in segments.
- **Sites** on a jittered grid (`segments.cellBlocks`, times the layout) are moved onto the shore.
  Each column near the coast belongs to its nearest site, so segment edges cross the coast.
- **Choice:** a segment's type, band and foot are chosen once, as the most suitable type
  (`types[].suitability`, shaken by `choiceJitter`). The facts are read 64 blocks inland: level,
  ruggedness, cape, shelter, shoaling, coast style (`craggy`), grade, moisture and warmth.

| Type | Kind | Band | Profile from the waterline |
| --- | --- | --- | --- |
| cliff | cliff | 30-60 | a low foot, then up within a quarter of the band |
| headland | cliff | 60-120 | as cliff, on capes |
| bluff | rock | 80-150 | rises over the whole band |
| platform | rock | 60-120 | a bench a block above the sea over 40% |
| beach | beach | 60-200 | a berm two blocks above the sea over a quarter |
| marsh | marsh | 150-350 | a block above the sea over 70% |

- **Blending:** segments blend over `blendBlocks`. Past its band the ground keeps its own height
  exactly.
- **Envelope:** inside a band a raising feature may rise no higher than the sea plus the land
  weight times the highest surface (`envelope`).
- **Forms** (`forms`): slots along a segment's shore hold its type's forms.
  - Joint coves, stepped headlands and cliff platforms are MIT rocky kernels (`contrib.rocky`)
    that only lower land.
  - Stacks and arches are Riven's own bodies, built from each column's own ground in exposed,
    supplied sea.
  - Sea caves are vaults opening through a notch at the waterline, never into an aquifer.
  - Forms leave protected, wet and banked water alone.
- **Sediment** (`sediment`, MIT `contrib.coast`): beaches place benches, spits from ends beside
  rock and tombolos to stacks or islets, only where their line is unreserved.
- **Marsh** (`sediment.creek`, `sediment.mud`): tidal creeks branch inland across the flat and
  hold the sea's water. Their columns stay land and are wet as a stream is. Mud covers creek beds
  and patches of the flat without changing height.

**Land fraction** (`LandShare`, `land`). A world's land share is the part of its square (8 km times
the layout) whose land weight is above zero, measured at world creation on 64 x 64 cell centres.
- **Band:** a share outside `land.band` (35-65%) redraws the outline from its next seeded attempt,
  which salts only the outline's seed. The first attempt inside the band is kept; after
  `attempts`, the closest.
- **Log:** the startup log prints `Riven land:`.
- **Mean:** it comes from the draw, `tuning.radius` and occupancy, as a target the atlas measures.

Checks: `LandShareCheck` (the band over a seed set at 8 and 32 km); `ShapeCheck` (masses,
solidity, coast dimension); `ContinentalOutlineCheck`; `OceanFloorCheck`. `CoastCheck` checks that
past-band heights are exact, that segments have no seams, and that forms, sediment and creeks hold.
`CoastStretchCheck` runs in the `sample-history` gate check.

## Inland base

- **Plates** (`PlateMap`, `riven-plates.json`): a warped power diagram of weighted sites per
  `cells.sizeBlocks` cell (times the layout), so plates vary in size with curving boundaries.
  - **Boundaries** are convergent, divergent or shear by relative motion (`boundaries`).
  - **Belts:** convergent boundaries carry mountain belts whose strength and width vary along
    them (`belts`), so ranges swell, narrow and break.
  - **Uplift** is signed: tanh(compression / `uplift.scale`) of the blended velocities.
  - **Extension** (`PlateMap.extension`) is their divergence, read by geology.
- **Base elevation** (`BaseElevationMap`, `riven-base-elevation.json`): mean elevation, legal bands
  and analytic gradients. The state is `stateOffset` + `upliftWeight` x uplift + `regionalWeight`
  x regional + `beltWeight` x belt. The belt term saturates softly at `beltCap` (0.45), so belt
  cores form a dome.
- **Regional relief** (`RegionalProfileMap`; `riven-terrain-regions.json`): bounded amplitude and
  spectral profiles (QUIET, DISSECTED, TABULAR, RUGGED) under the province ground.
- **Broad intent** (`Terrain`, `riven-terrain.json`): level, ruggedness and landform class, read by
  every selector.
- **Erosion** (`ErosionFilter`, MPL-2.0): three directional octaves (64, 32, 16 blocks). A gully is
  shallowed where it and the ground would climb more than a block per block, except on ranges.
- **Substrate** (`SubstrateMap`, `riven-substrate.json`): material permissions read by drylands.

Checks: `PlateCheck` requires at least 70% of high ground (100+ above the sea) in belts, uplift
nonzero on 85% of land, and exact belt gradients. `BaseElevationCheck` covers base elevation, and
`SubstrateBoundaryCheck` the substrate's permissions, invalid inputs and concurrent reads.

## Land stages

| Stage | Families | Definition |
| --- | --- | --- |
| Regional passes (`RegionalTerrainPasses`) | hummocks, knolls, ridges, benches, dunes | `riven-terrain-passes.json` |
| Volcanic (`VolcanicTerrain`) | cone, caldera, fissure, lobe plateau | `riven-volcanic.json` |
| Cold regions (`ColdTerrain`) | cirque, trough, drumlins, moraines | `riven-cold-regions.json` |
| Mountains (`MountainTerrain`) | ridge tree, folded belts, summit graph, warped ridges; massif | `riven-mountains.json` |
| Landmarks (`RegionalLandmarks`) | capped hill, curved ridge, rimmed basin, fan apron, branching ravine, sculpted dune | `riven-landmarks.json` |
| Surface carvers (`SurfaceCarvers`) | 24 profiles in general, cold, dry, humid and structural groups | `riven-surface-carvers.json` |
| General cuts (`GeneralSurfaceCuts`) | ribbon ravine, branch gully, pinched slot, breach saddle | `riven-general-surface-cuts.json` |
| Drylands (`DrylandTerrain`) | crescents, crossing ridges, deflation pavement, yardangs | `riven-drylands.json` |

- **Sites:** volcanic, cold, landmark, carver and cut features are owned by site lanes
  (`riven-terrain.json` `sites.laneDensity`), described in
  [ARCHITECTURE.md](ARCHITECTURE.md#feature-sites).
  - Passes and drylands are continuous fields with no site.
  - A major form certifies its site on a world-aligned lattice (`certificateLatticeBlocks`) shared
    by native cubes and the preview. A failed certificate leaves the site empty.
- **Mountains** (`riven-mountains.json`): one MIT mountain kernel per spine node, the nodes
  `nodeSpacingInHalfLengths` apart where the range weight reaches `spines.nodeWeight`.
  - Each plan is aligned with the ridge, and a column takes the largest raise nearby.
  - A `massif` term adds warped ridged noise under the mountain ceiling (Y288), joined to the kernel
    peaks by maximum.
  - The kernel's own fades and per-column water preservation keep ranges continuous, so mountains
    have no site lane. The stage fades on plateau caps.
- **Volcanoes** (`VolcanicTerrain.potential`, `volcanism`): they follow tectonics in any climate
  (the decision is in DECISIONS.md, Volcanoes).
  - The potential is the strongest of rift weight, arc weight along ranges and a sparse hotspot
    field. Climate changes what grows on a volcano, never whether it stands.
  - Only the core (`waterCoreShare`) must stand clear of water, and cones may overhang the sea.
- **Coast envelopes:** `TerrainMap` caps hill raises with `Shore.envelope` and major raises with
  `Shore.majorEnvelope`.
- **Cuts beside water:** carver and cut lowering eases to nothing within `cutWaterSkirtBlocks` of
  surface water, so no bank stands as a fin. Cuts and drylands keep the shore reservation.
- **Drylands and passes:** drylands and dunes need hot, dry climate, and benches dry warm or hot
  climate. No pass makes a ledge a walker cannot climb: dune slip faces, bench risers and ridge
  flanks are held under a block per block, reading the unjittered slope.
- **Micro-relief** (`riven-terrain-passes.json` `microRelief`): short relief that crosses whole-block
  heights, breaking a gentle soil slope's one-block contours into notches and broken treads. It is
  gated to gentle slopes and kept off ranges, risers, banks and drainage banks. Classification,
  planners and water never see it.
- **Surface rules** (`SurfaceRules`, `riven-surface-rules.json`): soil before rock.
  - **Rocky coasts:** rock shows only near the water (`rockyShore`) and on cliff faces.
  - **Treeline** (`treeline`): high ground shows rock above it, 4 blocks higher per degree warmer
    than 5 C. It reads the climate before the lapse rate.
  - **Snowline:** a dry floor below -5 C at its own height takes snow, over stone where rock would
    show and over soil elsewhere.
  - **Cuts** (`cutCover`): rock shows when deeper than the soil where nothing grows back, and only
    in gorges where plants return.
  - Native blocks and the preview decide alike; see also
    [Materials follow form](#biomes-and-blocks).

Checks: `CutGuardCheck`; `TraversalCheck` (steps and walls a walker meets, credited to the stage
that made them); `ContourRunCheck`; `ColdDomainCheck candidate <out.csv>` (cold regions leave
warm, protected and non-finite columns at their parent height; its `boundary` phase is the record
from before that guard and no longer passes).

## Water

**Network rivers** (`Hydro`, `riven-hydrology.json`). Each `cellBlocks` (2,048) owner cell plans up
to `networksPerCell` finite coastal networks (lake, outlet, a river that never rises to the sea),
plus supplemental `Basin` bodies and one underground `Lens`.
- **Sources:** tried in upland order (`sourceAttempts`, `riverHeads`). Each takes its first route
  that keeps clear of networks already taken and whose lake takes a natural `LakeShape`.
- **Level:** the running minimum of the ground less one block. It never fills and cuts rises as
  gorges within `maximumCutBlocks`.
- **Routes** end one segment past the first supplied sea; on a shoaling coast the mouth is a funnel
  estuary. They meander by a bulge that is zero at every node (`meander`).
- **Mouth:** the first sea-level node marks a mouth weight within `mouthRadiusBlocks`.
- **Inputs:** plans read only intent, earlier groundwater, moisture and reference dimensions, in a
  bounded memo.

**Drainage networks** (`Drainage`, `drainage`). Every built continent drains its own land on a grid
of `cellBlocks` (32) cells over its intent height plus a routing relief. A priority flood routes
each cell to the sea or a receiving network, so hollows fill and spill.
- **Channels:** rain-weighted area (`runoff`) accumulates downstream. A channel begins at
  `channelAreaCells` and continues the upstream channel bringing the most water.
- **Size:** width grows with the square root of the area (`widthBlocks`), and depth too
  (`depthBlocks`).
- **Level** (`grade`): the running minimum of the ground less one block, never below the water it
  joins. Upstream it rises at most 2% on a river and 12% on a stream, cutting at most
  `incisionBlocks`, except where a fall holds.
- **Rivers and streams:** channels at least `riverWidthBlocks` wide are rivers. They reserve bed,
  bank and valley and mark mouth weights. Narrower streams reserve nothing and keep the land's
  biome.
- **Valleys** are cut from each column's own height, widening by `valleyInCutDepths` per block
  above the water up to `streamValleyMaximumBlocks`, with over-steep sides eased into ramps.
- **Mouths** flare into funnel estuaries (`estuary`), and on reflective coasts by
  `reflectiveFlareShare` of that.
- **Build:** a continent's network builds once, its rows in parallel; every cell is a pure function
  in its own slot. `terrain_atlas.py render --verify` proves the order and thread independence.

Channel form:
- **Meanders** (`meanders`): a wave in channel widths, full on flat ground and none on steep, leaning
  bends downstream.
- **Pools and riffles** (`pools`): the water holds flat, then falls in gravel riffles.
- **Braided reaches** (`braids`): wide channels on frozen or dry ground spread into gravel beds of
  weaving channels.
- **Beds** (`bars`, `beds`): gravel on steep channels and sand with patches on gentle ones, clay in
  deep pools, and point bars inside strong bends.
- **Flush banks:** columns within 1.5 blocks of a bed stand level with the water beside them, as do
  network lakes and routes.
- **Steps:** where water steps down, the lower column carries the flowing water a world update would
  pour, so nothing pours later.

**Drainage lakes** (`drainage.lakes`). A second priority flood of each continent's ground fills
hollows to their spill. The outlet cuts the rim by `outletCutBlocks`, so only a hollow's deeper
part stays wet. Channels cross a lake at its level, a short bank eases the ground to the water,
and landforms keep clear of the nearest wet cell.

**Falls and cascades** (`drainage.falls`, since terrain-v151). Falls are knickpoints, never placed
features (DECISIONS.md). A reach holds a fall where it falls at least `dropBlocks` more than its
grade allows and its steepest eighth carries `knickpointShare` of the ground's fall. The lip test
asks what holds it, in order:

| Cause | Holds where |
| --- | --- |
| FAULT | a fault near the lip with throw at least half the drop |
| CAPROCK | strong rock over weaker rock halfway down the face |
| SCARP | a scarp or plateau edge |
| TROUGH | a hanging tributary over a cold trough wall |
| COAST | a narrow channel near its mouth on a reflective coast |
| LAKE | a lake outlet over a strong rim |
| ROCK | strong rock, with no cause above |

Thresholds are in `falls.rock` and `falls.landform`, and rock is read from the geology at the lip.
- **Drop:** above a held lip the water runs still and drops in one step; elsewhere grading spreads
  the drop upstream as a cut.
- **Cascades:** mountain streams step instead of riffling (MOUNTAIN).
- **Lip and pool:** each step is kept as two points at its lip, so the face stands vertical and the
  spill state writes the curtain. The lip is a recessed horseshoe (`falls.lip`), and a plunge pool
  deepens with the drop (`falls.pool`), so the curtain lands in water.
- **Icefalls:** below `icefallBelowCelsius` the curtain is ice.

Checks:
- `surface-water` (gate), `SurfaceWaterCheck` on seeds 8675309 and 101: fails above one spill per
  10,000 wet columns, a cave entrance beside surface water, or a curtain over anything but water.
- `falls` (gate), `FallsCheck`: fails a step under a block, and reports falls per 100 km of channel
  and the causes at seed 2485331 at 32 km.
- `drainage-prune` (gate) and `DrainageCodecCheck` cover how networks are kept, and
  `DrainageFootprint` their size.

| Layer | Families | Definition | Notes |
| --- | --- | --- | --- |
| Lakes and ponds (`LakeShape`) | harmonic, lobes, swept, cellular; islands, deep profile | `riven-lakes.json` | Ponds stay closed and groundwater-fed |
| Rivers (`RiverShape`) | bend, split, pocket, junction | `riven-rivers.json` | Shapes supplied segments |
| Lagoons and estuaries (`CoastShape`) | lobed and crescent lagoons, branching and funnel estuaries | `riven-estuaries.json` | At supplied coastal sites |
| Basins | wetland, oasis, pond, lagoon | `riven-hydrology.json` `layers` | Wetlands need storage or groundwater; oases hot, dry climate and groundwater |
| Underground lake (`Lens`) | water chamber with an air dome | `layers.lakes` | One per owner cell at most; see Caves |

## Biomes and blocks

**Logical biomes** (`Biomes`, `riven-biomes.json`).
- **Axes:** temperature has 5 cores, moisture 3, and elevation 4: LOW, MID, UPLAND and HIGH, split
  at 43, 66 and 100 blocks above the sea (`boundariesAboveSea`, since terrain-v145).
- **Transitions:** each core boundary adds a transition position.
- **Counts (computed in `Biomes`):** 9 x 5 x 7 = 315 inland biomes, 27 coastal (beach, rocky shore,
  marsh at 9 temperature positions), 8 water and 8 river mouths: 358.
- **Locking:** positions lock at the end of `intent`, and later stages read `BaseSample.biome`.
- **Overrides:** `Biomes.resolve` applies only water, shore and height overrides.

**River mouths** (`mouths`). Near a mouth (`mouthFavour`, `mouthCoastBandBlocks`) the first rule by
climate selects FROZEN_DELTA, FJORD_MOUTH, SALT_MARSH, TIDAL_FLAT, DELTA_WETLAND, MANGROVE, SABKHA or
ESTUARY, before shore and shallow overrides but not deep ocean.

**Vanilla mapping.** Inland biomes use the `riven-habitats.json` palette of their core region and
elevation, the second entry on rugged columns. Coastal and water biomes use `riven-biomes.json`
`vanilla`. Native biomes, queries and the preview all resolve through `Habitats.at` via
`NativeColumns`.
- **Crust floor:** Y-512, 400 blocks under the lowest surface (`riven-terrain-height-reference.json`).
- **Sea level:** Y63, with still water through Y62.

**Riven biomes** (`riven-biome-registry.json`, `RivenBiomeTable`, `RivenBiomes`). Every column
reports a `riven:` biome chosen from its habitat key.
- **Counts (computed from the registry):** 76 at the surface: 45 inland by climate region and calm
  elevation, 10 rugged (hills or peaks by temperature band), 13 coast and water, 8 river mouths.
  Underground add 12 realm and depth biomes, 88 in all.
- **Classes:** each extends the vanilla class of its kind, which mods test with `instanceof`, and
  names avoid substrings shader packs misread (`unsafeNameParts`).
- **Weather and decoration:** temperature, rainfall and precipitation drive vanilla weather.
  Decorators are empty, since Riven places every block.
- **Spawns:** every surface biome names a spawn table (`spawnTables`), whose listed kinds replace
  the parent's. Spawn search uses the 55 biomes inland keys select.

`/riven biomes` lists them. `BiomeTableCheck` proves every habitat key selects a biome and every
name is shader-safe.

**Population** (`riven-population.json`, `FirstAnimals`). A chunk column's first animals, added
once its cubes exist; no block is written.
- **Groups:** drawn while a draw falls under `groupChance`, at most `maxGroups`. Species come from
  the creature list of the biome at the chunk's centre, and members walk onto the column surfaces,
  never water.
- **Spawning:** the cube holding a member's feet spawns it where the ground carries it. So
  population reads only that cube and its neighbours above and below, independent of cube order.
- **Determinism:** every random choice comes from the member's own draw, so two worlds of one seed
  hold the same animals. Each carries its origin (`riven:origin`) in its Forge data.
- **Commands:** `/riven animals` compares plan and world, and `/riven digest` writes animals by
  origin.
- **Instances:** they keep animals off for captures; `--param spawn_animals=true` shows them.

**Biome variants** (`riven-variants.json`, `Variants`; DECISIONS.md, Biome variants). Named country
inside parent biomes that changes only what is decided after the biome.
- **Patches** about `patchBlocks` across, warped Voronoi cells, each take a variant whose `when`
  admits the patch's intent, or none on a draw under `plainShare`.
- **Columns:** a column has the variant where its biome is a parent. Edges dither over
  `edgeBlocks`.
- **Readers:** tree stands, ground cover and boulders keep data under `variants` and fall back to
  the parent's.
- **Client:** it never learns the variant, so colour, weather and spawns stay the parent's.

| Variant | Parents | Climate | Provinces | Landforms |
| --- | --- | --- | --- | --- |
| Lichen Woodland | boreal forest, snow taiga | -6 to 3 C, 0.40-0.62 | plain, basin, downs, upland | PLAIN, BASIN, HILLS, PLATEAU |
| Tallgrass Prairie | grassland | 5-15 C, 0.27-0.42 | plain, basin, downs, foreland, upland | PLAIN, BASIN, FOOTHILLS, HILLS |
| Pine Barrens | temperate and warm woodland | 8-22 C, 0.35-0.50 | plain, basin, downs, foreland | PLAIN, BASIN, FOOTHILLS |

`/riven find variant:<id>` finds one, and the atlas writes `variants.png`. Check:
`variant-coverage` (gate), `VariantCoverageCheck`, requires each variant to have several patches
in a parent's climate in each of 8 worlds at 32 km.

**Resource mappings** (`riven-mappings.json`, `Mappings`, `RivenNetwork`). Roles name materials
(`wood.oak.log`), each an ordered list of block states whose first loaded entry wins.
- **Layers:** Riven's defaults, integration layers for loaded mods, then pack layers in
  `config/riven/mappings/*.json`.
- **Snapshot:** a world resolves them once into `data/riven/definitions.json` with a SHA-256
  fingerprint, and clients receive the fingerprint and biome colours.
- **Command:** `/riven mappings` compares the snapshot with the current layers.

**Boulders** (`riven-boulders.json`, `Boulders`). Rock lying on the land, made of the hardest unit
under each site's soil.
- **Sites:** one candidate per `cellBlocks` cell, spaced by `spacingBlocks`, so footprints never
  overlap.
- **Kinds:** the biome gives the chance and the kinds: domes, tors and outcrops.
- **Shape:** every kind is a heightfield, so nothing overhangs, on dry, level ground.
- **Command:** `/riven boulders` compares world and sites.

**Tree sites** (`riven-trees.json`, `TreeSites`, `TreeShapes`). Riven places and draws every tree, so
the preview shows exactly the trees that load.
- **Layers** (`layers`): emergent, canopy and understory cells are visited in order. A candidate
  stands down near a higher-priority candidate or an earlier layer's site, so understory stands
  under crowns, never against trunks.
- **Stands:** a biome lists stands, the first whose climate holds deciding, each with layer chances
  and species weights. 51 of the 76 surface biomes list stands.
- **Validity:** a site needs its species' ground, a level trunk, and open sky over every column the
  tree reaches, so no tree grows into a cliff or water.
- **Species:** 34 over the 28 woods, in broadleaf, conifer, palm and umbrella families. Leaves stay
  within four steps of a log and decay once felled.
- **Writing:** each cube writes the blocks inside itself. The preview draws them over fine cells and
  a leaf run over coarse ones (`coarseFootprintBlocks`, `coverThreshold`).
- **Commands:** `/riven trees` compares preview and world, and `/riven find <biome>` finds a biome.

**Forest signatures.** A stand's layer gives a band of visible heights (`heightBlocks`), so forests
differ by stature. A species never leaves its own `limitBlocks`, and crowns scale with the stem.

**Growth forms.** A broadleaf names a growth form (`crown`): DOME, VETERAN, OVOID, WEEPING, EMERGENT
or MULTISTEM. After the skeleton, twigs fill the crown envelope with leaf clusters. Conifers give
a crown width: spires, tiers, columns, flat tops or bushes.

**Stand structure** (`structure`).
- **Groves and clearings:** two noise octaves raise or clear the canopy, and the understory
  thickens in gaps.
- **Ecotones:** a candidate's stand is read from a jittered point, so neighbouring stands feather.
- **Treeline:** chance and stems fall over the last blocks below the treeline.

**Species niches.** Each species gives `niche` trapezoids for temperature and moisture. A candidate
chooses by stand weight times suitability, and no tree stands where none suits. So species turn
over along climate gradients.

`TreeCensus` and `tools/tree_census.py` measure heights, densities and crowns, and `TreeGallery`
renders every species (RUNTIME.md).

**Ground cover** (`riven-ground-cover.json`, `GroundCover`). Riven places plants and decals itself,
on land and in and under water.
- **Choice:** a column's cover is a pure function of seed, biome or variant and the block below.
  The biome's palettes list entries in order, and the first whose ground fits and whose draw
  passes decides.
- **Drifts:** patch noise gathers entries into drifts at the same mean density.
- **Placement:** cover stands where terrain, boulders and trees leave air.
- **Common reed and cactus:** the Common Reed (`riven:cane_common_reed`, the `reed_margin` palette)
  stands only beside water and drops sugar cane. Cactus never stands side by side.
- **Water:** `shallows` puts reeds and floating pads on still water. `waterweeds`, `kelp_bed` and
  `reef` stand submerged plants on beds at least two blocks down.
- **Preview:** it draws the same blocks; wide cells draw no reed, and submerged plants show as
  water.
- **Commands:** `/riven cover` compares preview and world, and `/riven column x z` prints one
  column through both paths.

**Geology** (`riven-geology.json`, `GeologyMap`). Every block below the soil, and all exposed rock,
comes from a geological history evaluated per column. The stack is 2D surfaces and plan-view
objects, so its runs are exact.
- **Units** (`units`): 18, from gneiss to magma, each with solubility, permeability, strength and
  ore hosts.
- **Lower sequence:** nine formations over a gneiss basement with schist belts and granite bodies
  (`lowerSequence`, `basement`). Erosion depth (`datum`) grows with compression and height, so
  uplifted cores reach the basement. Folds grow with compression, and beds continue under the sea.
- **Structure:** faults denser near plate boundaries (`faults`), thrusts (`thrusts`), and plutons
  with dolerite dikes (`plutons`). An erosion surface truncates them, under a flat upper sequence
  (`upperSequence`, `upper`).
- **Deep** (`deep`, `volcanics`): gabbro and anorthosite below a deep surface near Y-300, and a lava
  level near Y-470, both lifted under rifts. Magma chambers send basalt necks up, and kimberlite
  pipes flare to the surface. The preview shows lava as stone.
- **Rock faces** (`tint`): within `depthBlocks` of the top, arid palettes colour each sedimentary
  bed by a hash of the bed. Units have weathered and stained states. Face blocks read as their
  unit's rock (`GeologyMap.host`), so they hold its ores.
- **Water table:** the column's groundwater head.
- **Terrane inputs** (`inputs`; content-neutral, read by nothing yet): province shares
  (`ProvinceMap.memberships`), spine weight, volcanic potential and craton weight. The atlas writes
  them as `geo_*` rasters and `terranes.png`.

Checks: `GeologySection` (slices, outcrop maps, column probes, costs); `StrataFaceCheck` (what faces
show).

**Caves** (`riven-caves.json`, `CaveMap`). Voids rooted in the geology. Each block belongs to a realm
by its rock:
- **Skin** (top 40 blocks): fewer caverns and narrower tunnels (`realms`).
- **Layered deep:** caverns by solubility and strength, karst levels around the water table, bedding
  planes, collapse domes and salt halls.
- **Broken basement:** sparse caverns, joint mazes (`jointMazes`: slots along two joint sets in
  levels, opening where they cross) and vein galleries.
- **Molten root:** pillar halls, lava rivers, geodes and air rooms over magma chambers.
- **Everywhere:** fissures along faults, rift chasms and lava tubes.

How caves are carved and filled:
- **Carving:** each kind is a carve form (`CaveMap.FORMS`), allowed per crust sub-zone by
  `riven-zones.json`. Caves are carved into native columns from noise on a 4-block lattice. The
  column engine fills them by its precedence (ARCHITECTURE.md).
- **Water bodies** (`fill`, `FloodMap`): flood cells take one level each, their water table, and
  flood where the rock is permeable, with sumps and dams so flooded caves step pool to pool. Below
  the lava level voids hold lava.
- **Underground lakes** (`Lens`, `layers.lakes`): a chamber of still water under an air dome,
  sealed by rock below its waterline.
- **Entrances** (`entrances`): sinkholes and chasm openings are the only places caves reach the sky,
  never beside surface water, and the preview shows them.

Check: `WaterCheck` builds 32-column windows and requires no water beside or over air, no air below
a lake's waterline, and the same blocks in reverse order.

**Cave decoration** (`riven-cave-decor.json`, `CaveDecor`). Runs on each native column's cave floors
and ceilings, by the depth biome of the cave space. Voids touching an entrance stay bare.
- **Formations** (`dripstone`): stalactites and stalagmites that merge into columns, in calcite,
  ice, salt or basalt by setting.
- **Floors:** litter, sand, salt sand, ice, gravel, ash or magma. Gravel pockets fall when a cave
  opens under them.
- **Ceilings:** roots and cobwebs.
- **Life:** fungi, stonebells and biofilm where the depth biome holds life.
- **Pools** (`pools`): small still pools on humid floors with rims.
- **Seeps** (`seeps`): flowstone, mud or ice bands at water tables.
- **Unstable floors** (`unstable`): thin rock over an open drop becomes unstable stone, keeping
  `keepLethal` and `keepSevere` of the lethal and severe falls.

Every block cave decoration places is Riven content or vanilla's. Check: `DescentCheck` proves
depth biomes, decoration, frozen pools, unstable floors and order independence, and counts the
falls.

**Ores** (`riven-ores.json`, `OreMap`). 54 deposits, with mineral sets from Supersymmetry's veins,
GTCEu's veins or Riven's own compositions. Each is placed by origin: organic, marine, continental,
hydrothermal, magmatic or metamorphic.
- **Bodies:** lenses follow their bed, sheets are planar veins, contacts are bands and pluton rims,
  and pipes fill kimberlite.
- **Fills:** seams, evaporites, placers and rock bodies fill solid with Riven blocks.
- **Nodes** (`nodes`, `richness`, `layering`): other deposits grow single-mineral nodes, richer with
  depth, by GTCEu's layered roles.
- **Blocks:** a mineral is its Riven ore in Riven's host stones, else its GTCEu ore, else a vanilla
  stand-in.
- **Cover:** cubes replace only a bed's own rock, never surface cover.

`GeologySection ores`, `orebands` and `orespots` measure ore by realm.

**Realms and depth biomes** (`riven-realms.json`, `RealmMap`). Every crust block lies in a realm and
takes the depth biome of its realm's first rule that holds (`crust.rules`):

| Realm | Depth biome | Where | Its caves |
| --- | --- | --- | --- |
| Skin | Salt Halls | evaporite | salt floors, pointed salt; lifeless |
| Skin | Frost Hollows | under FROZEN land | ice; lifeless |
| Skin | Dust Hollows | under DRY land | sand, cobwebs; lifeless |
| Skin | Root Hollows | other land | roots, litter, mud, fungi |
| Layered deep | Drowned Galleries | a flooded cell's band | water, biofilm, mud |
| Layered deep | Salt Halls | evaporite | as in the skin |
| Layered deep | Karst Galleries | soluble rock | dripstone, mud, mushrooms |
| Layered deep | The Layered Deep | other sediment | mud, litter, mushrooms |
| Basement | The Broken Basement | crystalline rock | gravel, cobwebs, calcite at faults |
| Root | Lava Shores | magma chambers and the lava level | magma, lava, pointed basalt |
| Root | The Molten Root | the rest of the root | ash; lifeless |

- **Reporting:** a cube wholly below its chunk column's ground reports a depth biome per 4x4x4
  cell. Cubes that hold ground keep column biomes, so surfaces and weather are unchanged.
- **Mobs and lookup:** depth biomes spawn only their spawn table's vanilla mobs.
  `/riven find riven:<depth biome>` finds one.
- **Below the crust:** under Y-512 the world continues to Y-1664 through the Beneath
  (`riven:beneath`) and, from Y-1088, the Infernal Deep (`riven:nether`, no Nether mobs). Each is
  built of its own rocks (`riven-content.json` `rocks`) in warped bodies crossed by seams, with
  open, dithered boundaries (`transition`). Bedrock lies on the world floor.
- **Deep caves** (`DeepCaves`, one `CaveType` each), by levels of 288 blocks: joint cracks
  (`FractureNetwork`) through the Beneath, breccia pipes in its upper level, gas cells
  (`PackedCells`) in the Beneath and the upper Infernal Deep, melt channels in the upper Infernal
  Deep, crushed seams from the lower Beneath down, and collapse chambers, some of them huge halls,
  at every level. Hall walls and roofs break along beds and joints (`HallBeds`):
  thin steps in the upper Beneath, massive blocks and overhangs in the lower, smoother walls beside
  the melt channels, slabs and now and then a columnar flow in the lowest level. Breccia pipes are
  choked by uneven jams of rubble blocks of mixed size, each placed so that a way leads past it. Regions of about 750 blocks choose the forms each type takes. In the Infernal Deep open
  space below a 144-block layer's one lava height is lava, so nothing flows. Rare great shafts,
  their walls cut into beds with ledges and scars, are the only planned way between the Beneath and
  the Infernal Deep.
  In the upper Beneath one cluster of domes in twelve is a crystal room instead, crossed by beams
  of selenite (`riven:selenite`); its walls stay the realm's rock, and no beam is unstable.
  A crystal room (`PackedCells`) that no cave touches gets a crack (`RoomCracks`) when the search
  finds a way of at most 16 blocks through the rock to a cave floor with at least 40 blocks to stand
  on: one block wide with some stone fallen out beside it, at least three high, along the joints,
  from the cave's floor to the room's. The search does not try every way, so it can miss one and leave
  a room sealed that has such a floor close by. About a sixth of the sealed rooms have a crack.
  Rubble is the realm's rock, never gravel. The distant preview draws the deep realms solid.
- **Unstable stone in the deep caves** (`UnstableStone`, `riven-realms.json` `unstable`): the four
  deep rocks' unstable stone in place of the rock, only where it has open space against it. The
  caves keep their shape, and the cracks on the stone are the warning.
  - **Floors:** 1-2 blocks thick over a drop of 4-80 blocks, on every level, some of them crusts
    that a cave type marks as weak. Over lava only in the lowest level (below Y-1376), and only
    where a hole at most 3 blocks away shows the lava and a player can see it from firm ground
    beside the patch.
  - **Ceilings:** patches one block thick over rooms at least 4 high, with solid rock for 2 blocks
    along the walls as the way round; about 1% to 5% of the ceiling over such rooms.
  - **By level:** both shares grow from the upper Beneath to the lowest level, on average over
    many seeds, and each level has patches of its own form (`spots`, `veins`, `blots`).

Checks: `DescentCheck`; `RealmCheck` (the realms' rock, bedrock only on the floor, order
independence); `DeepCaveBench` and `DeepCaveCubesCheck` (deep caves); `SharedCavePlansCheck` (gate:
threads that share the caves' plans carve what one thread does; `DeepCaveBench shifted`: boxes off
the cube grid hold what the cubes hold); `RoomCracksCheck` (gate: the cracks into crystal rooms);
`UnstableStoneCheck` (gate: the rules for the deep caves' unstable stone).
`tools/tours/descent-8675309.json` visits one cave per depth biome.

**Subsurface climate** (`riven-subsurface-climate.json`, `SubsurfaceClimate`). Every block below the
ground has a temperature (warming with depth, near lava, chambers and rift faults), a humidity (by
water table, permeability, faults and heat) and an air freshness. Its states are frozen and steam.
Biome rules may test it, though no packaged rule does yet. `ClimateSurvey` measures and draws it.

**Player effects** (`riven-player-effects.json`, `PlayerEffects`, `RivenClimate`). Every
`intervalTicks`, survival players underground take each effect whose conditions hold at their feet.
- **Packaged set:** heat, scorching and frostbite. Foul air is the deep air below, not a
  player effect; a server copy made earlier keeps its own foul air entry (Weakness at air 0.1)
  until it is removed from that file.
- **Server copy:** the first start writes `config/riven/player-effects.json`, and the server reads
  it at start and on `/riven effects reload`.
- **Refusals:** invalid entries are refused with the reason, and the effects in force stay.
- **Switch and API:** `config/riven.cfg` `playerEffects` turns the router off.
  `RivenClimate.at(world, pos)` gives server code the climate, realm and depth biome at a block.

**Deep air** (`riven-hazards.json`, `AirRules`, `RivenHazards`). From Y-512 down, foul air at a
survival player's head drains a reserve of breath, kept and shown by OrthLib's air challenge
(Riven requires OrthLib). Good air refills it.
- **Rate:** the air freshness at the head, read from a table and interpolated between its rows,
  times a strength that is 30% at Y-512 and full from Y-800. Air of 0.25 and up never drains, so
  the good air near a moved fault stays good at any depth.
- **Gas pockets:** carbon dioxide lies in an Upper Infernal foam pocket with lava in its own
  floor, whose round shape reaches 2 blocks or more under that lava's level, up to 16 blocks above
  it (heads at about Y-1360 to -1344 and Y-1216 to -1200). The air there is a tenth of what it
  would be; a dry pocket is clean, and so are a few blocks at a pocket's rough edge. Lava in the
  floor of a small round pocket is a warning that the air may be bad. Lava is not in sight from
  every gassed place, so stepping into gas is also heard: a quiet hiss, once, to a survival player
  whom that air can harm, and again only after 10 seconds out of the gas.
- **Great shafts:** in a shaft and its foot hall the air is at least the air at the shaft's top,
  without the good air of a fault: fully within 60 blocks of the axis, fading to none at 120. It
  slows the loss and never refills. Gas wins over a shaft. These two places are part of the
  subsurface climate (`air.shaft` and `air.pocket` in `riven-subsurface-climate.json`).
- **Time from a full reserve to harm,** in the air typical of each depth: about 16 minutes at Y-512,
  3 minutes at Y-800, 90 seconds at Y-1088 and 60 seconds at Y-1664, and about 25 seconds in a
  gas pocket. Good air refills an empty reserve in 20 seconds.
- **Warnings:** a message when the air is thin, then heavier and faster breathing, Weakness and
  Mining Fatigue at 30, Slowness and darkened edges at 10, and at an empty reserve 2 health
  every 4 seconds. The harm never comes in peaceful, while the warnings do.
- **No help** from water breathing or Respiration. With the head under water the reserve is held,
  and at an empty reserve the harm goes on there too.
- **No gear:** Riven ships nothing against it. The Infernal Deep is beyond a player without
  another mod's gear.
- **Server copy:** the first start writes `config/riven/hazards.json`, and the server reads it at
  start. A file with unknown keys or bad values is refused with the reason, and Riven's shipped
  numbers apply.
- **Command:** `/riven air [player]`, for operators, prints the player's Y, the air at their
  head, the drain rate, the local place (`shaft`, `gas pocket` or `none`), the load (1 is an empty
  reserve) and the uncovered share (1 means
  nothing answered the challenge), with the cost of the climate lookup.

**Deep heat** (`riven-hazards.json` `heat`, `HeatRules`, `RivenHazards`). From Y-1376 down the heat of
the lowest level slowly kills a survival player without fire resistance, through OrthLib's heat
challenge.
- **Mild heat:** from 40 °C at any height the temperature at the head is reported without harm, so
  another mod's cooling gear is asked. Where it blocks all of the heat, the heat and scorching
  player effects (food cost and Slowness) stop too.
- **Lethal heat:** only at Y-1376 and below, and only at 100 °C or more. A full load builds in 3
  minutes at Y-1376, 2 at Y-1520 and 1 at Y-1664, interpolated between them; it then takes 2 health
  every 4 seconds, never in peaceful. Otherwise a full load is gone in a minute.
- **Warnings:** "The heat here will kill you." as the load starts, a heartbeat (a stand-in game
  sound) at 40%, and a red shimmer at the screen's edges at 70%.
- **Fire resistance** stops the heat: the load falls and no answer is asked. It is the `unless` line
  of the section, and a pack can remove it.
- **Air kills first:** the lowest level's air harms after about a minute, sooner than its heat.
  Where neither is answered the air is what kills. Riven ships nothing against either.
- **Server copy and command:** the section lies in `config/riven/hazards.json`. A copy without it,
  such as one an earlier version wrote, is refused and Riven's shipped numbers apply until the
  section is added or the file deleted, which also resets the air numbers. `/riven heat [player]` prints the player's Y, the
  temperature at their head, the rate, load and uncovered share, and the cost of the lookup.

**Crust settings** (`riven-surface.json`, the column engine's crust table). Each column's ground
takes the first of 34 rows that holds, naming top, soil and subsoil.
- **Beds and shores:** deposits, marsh mud, marine and river beds, bars, wetland mud, green
  margins, bare stone, sandy shores, dryland sand, climate sand and snow.
- **Soils:** elsewhere the climate at the floor's height chooses the soil under the grass: peat,
  podzol, silt, sandy loam, loam or dirt.
- **Rock:** it comes from the geology.

**Materials follow form** (`GroundForm`, `riven-surface-rules.json` `form`). Every dry land column
reads its 8 neighbours at its own spacing, so native cubes and preview cells share one threshold.
- **Steps:** a fall of 2 blocks or more puts the top on rock.
- **Rock faces:** a steep Sobel slope makes a dithered rock face (`rock-face`, ahead of the snow).
- **Soil depth:** from climate, less slope, plus curvature, times the rock's factor (`soil`). Thin
  soil is bare stone, and grus on granite.
- **Snow** (`snow`): north faces are snowier, and steep snowy ground sheds to rock.
- **Facts:** later stages read the same facts (`GroundForm.facts`). Neighbours come through
  `TerrainMap.sampleSurface`, and the preview keeps rows (`PreviewRows`) so no cell is sampled
  twice.

Check: `AssembledColumnCheck` requires border and sampled chunk columns to equal columns assembled
alone, the height-only surface to equal the full sample, and kept preview rows to equal fresh
samples.

## Riven content

Riven's own blocks and items (`riven-content.json`, `cc.orthrus.riven.content`). Each declares an
id, kind, name, tab, hardness, resistance, tool, behaviour values and textures.
`tools/content/build_content.py` writes the assets; textures are painted by
`tools/content/painters.py` or Riven Resources art copied unchanged. Its `--check` runs in the
`quality` gate check.

- **Host stones** (`ores.hosts`, 13: gabbro, gneiss, graphite schist, limestone, mica schist,
  phyllite, quartzite, shale, slate, soapstone, kimberlite, anorthosite, leucobasalt). Geology places
  them for its units, each with main and alternate faces.
- **Deposit blocks:** seams, evaporites, potash, laterites, phosphorite, sulfur, native copper and
  placers. They drop themselves.
- **Mud, salt sand, volcanic ash and soils** (kinds `soil`, `sediment`): mud slows walkers
  (`sinkBlocks`, `slowdown`). Salt sand and ash fall like sand. Loam, silt, sandy loam and peat are
  the crust table's soils. Their faces are placeholders until the art pack fills them.
- **Ore blocks** (`ores`): 86 minerals over the 13 hosts, each naming a GTCEu material: GTCEu's own,
  or one of the 15 `riven:` materials. With GTCEu a registered material drops its GTCEu ore.
- **Riven's GTCEu materials** (`GregTechMaterials`): Riven builds its 15 materials in GTCEu's
  `riven` registry, with ids that never change. No other mod may define them, since GTCEu names ores
  by bare name.
- **Ore dictionary** (`oreDictionary`): ore blocks register `ore` plus their material
  (`oreCopper`), host stones `stone`, and deposits what they hold, so GTCEu: Reloaded and recipes
  recognise them.
- **Pointed dripstone, ice, salt and basalt** (kind `pointed_dripstone`, backported): pieces shaped
  by their neighbours of the same block. A stalactite without its anchor falls and hurts what it
  lands on, and a tip drips the fluid above it.
- **Woods** (`woods`): 28 species from Riven Resources (`tools/content/riven-resources/*/PROVENANCE.md`),
  each with log, leaves, sapling, leaf litter and planks, under the ore dictionary's wood names. Art
  orders are in Riven Resources' `requisitions/`.
- **Decorations** (`decorations.subjects`, 175):
  - 152 ground decorations from Riven Resources, the Common Reed among them;
  - 7 floating pads and reeds;
  - 10 underwater plants;
  - the cave decorations: ink cap, pale cave mushroom, glowing mushroom, stonebell, hanging roots,
    green biofilm.

  Each stands only on its grounds, and submerged ones are of water's material.
- **Unstable stone** (`unstable`): 23 blocks, one per host rock. Four are deep rocks
  (granulite, peridotite, Sulfurous Scoria and Clinker): each shows its rock's main or alternate
  face by position, and keeps that rock's pickaxe level. The other 19 lie in the crust's caves, these
  four in the deep caves (see Unstable stone in the deep caves).
  - **Trigger:** a player stepping on one without sneaking sets it off, and the joined stone falls
    ring by ring (`behaviour`).
  - **Falling:** pieces shatter and hurt what they land on.
  - **Safe cases:** sneaking, spectators, mobs and neighbour changes never set off a floor.
  - **Ceilings** (the four deep rocks only, `ceiling`): below Y-512, unstable deep rock up to 6
    blocks above a player's head, over 3x3, creaks and drops dust unless the player sneaks; only
    stone with open space all the way under it counts (torches, vines, plants and anything else that
    does not block movement are open space). Mining within 3 blocks of one overhead does the same,
    sneaking or not. After 40 ticks what is left of the joined piece falls, even if the warned stone
    or others that split the piece were mined out, if the player is still under it and within 3
    blocks. One collapse takes at most 64 blocks within reach 3 and sets off no other; a player sets
    off one every 5 seconds; the server starts at most 256 ceiling blocks a second and the rest wait
    (floor falls are not counted); unloaded ground is skipped. Creative and spectator players
    trigger none.
  - **Mining:** it drops its host's drops; silk touch keeps it.
