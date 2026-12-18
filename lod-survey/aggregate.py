"""Tables from LodSurvey JSON: per level for window jobs, whole-view totals for ring jobs.

  python lod-survey/aggregate.py SURVEY_DIR > tables.md

Face counts are the run mesher's main variant (exposure rule on, tops merged, leaves cull leaves,
sides split by material) unless a column says otherwise. "Closed" adds the perimeter skirt.
"""

import json
import statistics
import sys
from pathlib import Path

TOP, BOTTOM = 0, 1
BYTES = 8
COLUMNS = 4096
SAMPLED = 66 * 66


def pct(values, q):
    values = sorted(values)
    if not values:
        return float("nan")
    return values[min(len(values) - 1, int(q * len(values)))]


def total(faces):
    return sum(sum(row) for row in faces)


def run_p95(tiles):
    histogram = [0] * 33
    for t in tiles:
        for i, count in enumerate(t["runHistogram"]):
            histogram[i] += count
    need, seen = 0.95 * sum(histogram), 0
    for i, count in enumerate(histogram):
        seen += count
        if seen >= need:
            return i
    return 32


def level_rows(tiles):
    rows = []
    for level in sorted({t["level"] for t in tiles}):
        mine = [t for t in tiles if t["level"] == level]
        n = len(mine)
        per = [total(t["faces"]) / COLUMNS for t in mine]

        def mean(f):
            return sum(f(t) for t in mine) / n

        def face(category, directions):
            return mean(lambda t: sum(t["faces"][category][d] for d in directions)) / COLUMNS

        row = {
            "level": level,
            "tiles": n,
            "water": mean(lambda t: t["topWater"]) / COLUMNS,
            "canopy": mean(lambda t: t["topLeaves"]) / COLUMNS,
            "meanTop": mean(lambda t: t["meanTop"]),
            "runs": mean(lambda t: t["runs"]) / COLUMNS,
            "runsP95": run_p95(mine),
            "runsMax": max(t["maxRuns"] for t in mine),
            "runBytes": 2 + 4 * mean(lambda t: t["runs"]) / COLUMNS,
            "needed": mean(lambda t: t["neededRuns"]) / COLUMNS,
            "neededBytes": 2 + 4 * mean(lambda t: t["neededRuns"]) / COLUMNS,
            "faces": statistics.fmean(per),
            "facesP50": pct(per, 0.5),
            "facesP95": pct(per, 0.95),
            "facesMax": max(per),
            "opaqueTop": face(0, [TOP]),
            "opaqueBottom": face(0, [BOTTOM]),
            "opaqueSide": face(0, [2, 3, 4, 5]),
            "leafTop": face(1, [TOP]),
            "leafBottom": face(1, [BOTTOM]),
            "leafSide": face(1, [2, 3, 4, 5]),
            "waterTop": face(2, [TOP]),
            "unmerged": mean(
                lambda t: total(t["faces"])
                - sum(t["faces"][c][TOP] for c in range(3))
                + sum(t["topsUnmerged"])
            )
            / COLUMNS,
            "noExposure": mean(lambda t: total(t["facesNoExposure"])) / COLUMNS,
            "hidden": mean(lambda t: t["hiddenIntervals"]),
            "leavesLiteral": mean(
                lambda t: total(t["faces"])
                - sum(t["faces"][1])
                + sum(t["leavesLiteral"])
                - t["leavesLiteral"][TOP]
                + min(t["leavesLiteral"][TOP], t["topsUnmerged"][1])
            )
            / COLUMNS,
            "unsplit": mean(
                lambda t: total(t["faces"]) - sum(t["faces"][0][2:]) + t["sidesUnsplit"]
            )
            / COLUMNS,
            "closed": mean(lambda t: t["closedExtra"]) / COLUMNS,
            "closedSplit": mean(lambda t: t["closedExtraSplit"]) / COLUMNS,
            "tileBytes": mean(lambda t: (total(t["faces"]) + t["closedExtra"]) * BYTES),
            "tileBytesP95": pct([(total(t["faces"]) + t["closedExtra"]) * BYTES for t in mine], 0.95),
            "firstP50": pct([t["sampleCpuNanos"] for t in mine], 0.5) / 1e6,
            "firstP95": pct([t["sampleCpuNanos"] for t in mine], 0.95) / 1e6,
            "firstMax": max(t["sampleCpuNanos"] for t in mine) / 1e6,
            "firstWallMax": max(t["sampleWallNanos"] for t in mine) / 1e6,
            "repeatP50": pct([t["repeatCpuNanos"] for t in mine], 0.5) / 1e6,
            "repeatP95": pct([t["repeatCpuNanos"] for t in mine], 0.95) / 1e6,
            "meshP50": pct([t["repeatMeshNanos"] for t in mine], 0.5) / 1e6,
            "meshP95": pct([t["repeatMeshNanos"] for t in mine], 0.95) / 1e6,
            "minFaceY": min(t["minFaceY"] for t in mine),
            "maxFaceY": max(t["maxFaceY"] for t in mine),
        }
        cell = 1 << level
        row["mibPerKm2"] = (row["faces"] + row["closed"]) * BYTES * (1e6 / cell / cell) / 2**20
        rows.append(row)
    return rows


def table(header, rows, cells):
    print("| " + " | ".join(header) + " |")
    print("|" + "---|" * len(header))
    for row in rows:
        print("| " + " | ".join(cell(row) for cell in cells) + " |")
    print()


def window_report(name, data):
    rows = level_rows(data["tiles"])
    print(f"### Window `{name}` ({data['job']}, seed {data['seed']}, layout {data['layoutScale']})\n")
    print(
        f"{data['threads']} sampling threads, {data['seconds']:.0f} s in all, "
        f"{len(data['materials'])} materials seen.\n"
    )
    print("Terrain and runs:\n")
    table(
        ["Level", "Cell", "Tiles", "Water top", "Canopy top", "Mean top Y", "Runs/col mean",
         "p95", "max", "Run bytes/col", "Needed runs/col", "Needed bytes/col"],
        rows,
        [
            lambda r: str(r["level"]),
            lambda r: str(1 << r["level"]),
            lambda r: str(r["tiles"]),
            lambda r: f"{r['water']:.0%}",
            lambda r: f"{r['canopy']:.0%}",
            lambda r: f"{r['meanTop']:.0f}",
            lambda r: f"{r['runs']:.1f}",
            lambda r: str(r["runsP95"]),
            lambda r: str(r["runsMax"]),
            lambda r: f"{r['runBytes']:.0f}",
            lambda r: f"{r['needed']:.1f}",
            lambda r: f"{r['neededBytes']:.0f}",
        ],
    )
    print("Faces per column (main variant; mean, p50 and p95 are across tiles):\n")
    table(
        ["Level", "Mean", "p50", "p95", "max", "Opaque top", "Opaque bottom", "Opaque sides",
         "Leaf top", "Leaf bottom", "Leaf sides", "Water top"],
        rows,
        [
            lambda r: str(r["level"]),
            lambda r: f"{r['faces']:.2f}",
            lambda r: f"{r['facesP50']:.2f}",
            lambda r: f"{r['facesP95']:.2f}",
            lambda r: f"{r['facesMax']:.2f}",
            lambda r: f"{r['opaqueTop']:.2f}",
            lambda r: f"{r['opaqueBottom']:.3f}",
            lambda r: f"{r['opaqueSide']:.2f}",
            lambda r: f"{r['leafTop']:.2f}",
            lambda r: f"{r['leafBottom']:.2f}",
            lambda r: f"{r['leafSide']:.2f}",
            lambda r: f"{r['waterTop']:.3f}",
        ],
    )
    print("Variants (mean faces per column) and size:\n")
    table(
        ["Level", "Main", "Tops unmerged", "No exposure rule", "Hidden intervals/tile",
         "Leaves do not cull leaves", "Sides not split by material", "Closed skirt extra",
         "Skirt split by material", "Bytes/tile mean", "p95", "MiB/km2"],
        rows,
        [
            lambda r: str(r["level"]),
            lambda r: f"{r['faces']:.2f}",
            lambda r: f"{r['unmerged']:.2f}",
            lambda r: f"{r['noExposure']:.2f}",
            lambda r: f"{r['hidden']:.1f}",
            lambda r: f"{r['leavesLiteral']:.2f}",
            lambda r: f"{r['unsplit']:.2f}",
            lambda r: f"{r['closed']:.3f}",
            lambda r: f"{r['closedSplit']:.2f}",
            lambda r: f"{r['tileBytes'] / 1024:.0f} KiB",
            lambda r: f"{r['tileBytesP95'] / 1024:.0f} KiB",
            lambda r: f"{r['mibPerKm2']:.2f}",
        ],
    )
    print("Time per tile (66 x 66 columns sampled; thread CPU ms, mesh wall ms):\n")
    table(
        ["Level", "First touch p50", "p95", "max", "Longest wall", "Repeat p50", "p95",
         "Repeat us/col", "Mesh p50", "p95"],
        rows,
        [
            lambda r: str(r["level"]),
            lambda r: f"{r['firstP50']:.0f}",
            lambda r: f"{r['firstP95']:.0f}",
            lambda r: f"{r['firstMax']:.0f}",
            lambda r: f"{r['firstWallMax']:.0f}",
            lambda r: f"{r['repeatP50']:.0f}",
            lambda r: f"{r['repeatP95']:.0f}",
            lambda r: f"{r['repeatP50'] * 1000 / SAMPLED:.0f}",
            lambda r: f"{r['meshP50']:.2f}",
            lambda r: f"{r['meshP95']:.2f}",
        ],
    )
    return rows


def ring_report(name, data):
    tiles = data["tiles"]
    print(f"### Ring `{name}` ({data['job']}, seed {data['seed']}, layout {data['layoutScale']})\n")
    rows = []
    for level in range(8):
        mine = [t for t in tiles if t["level"] == level]
        if not mine:
            continue
        faces = sum(total(t["faces"]) for t in mine)
        closed = sum(t["closedExtra"] for t in mine)
        rows.append(
            {
                "level": level,
                "tiles": len(mine),
                "faces": faces,
                "closed": closed,
                "perColumn": (faces + closed) / (len(mine) * COLUMNS),
                "water": sum(t["topWater"] for t in mine) / (len(mine) * COLUMNS),
                "canopy": sum(t["topLeaves"] for t in mine) / (len(mine) * COLUMNS),
                "gpu": (faces + closed) * BYTES,
                "runs": sum(2 * COLUMNS + 4 * t["runs"] for t in mine),
                "needed": sum(2 * COLUMNS + 4 * t["neededRuns"] for t in mine),
                "first": sum(t["sampleCpuNanos"] for t in mine) / 1e9,
                "repeat": sum(t.get("repeatCpuNanos", 0) for t in mine) / 1e9,
                "mesh": sum(t.get("repeatMeshNanos", t["meshNanos"]) for t in mine) / 1e9,
            }
        )
    sums = {k: sum(r[k] for r in rows) for k in rows[0] if k not in ("level", "perColumn", "water", "canopy")}
    sums["level"] = "all"
    sums["perColumn"] = (sums["faces"] + sums["closed"]) / (sums["tiles"] * COLUMNS)
    sums["water"] = sum(r["water"] * r["tiles"] for r in rows) / sums["tiles"]
    sums["canopy"] = sum(r["canopy"] * r["tiles"] for r in rows) / sums["tiles"]
    table(
        ["Level", "Tiles", "Water top", "Canopy top", "Faces", "of which skirt", "Faces/col",
         "GPU MiB", "Run MiB", "Needed run MiB", "Sample CPU s first", "repeat", "Mesh s"],
        rows + [sums],
        [
            lambda r: str(r["level"]),
            lambda r: str(r["tiles"]),
            lambda r: f"{r['water']:.0%}",
            lambda r: f"{r['canopy']:.0%}",
            lambda r: f"{r['faces'] + r['closed']:,}",
            lambda r: f"{r['closed']:,}",
            lambda r: f"{r['perColumn']:.2f}",
            lambda r: f"{r['gpu'] / 2**20:.1f}",
            lambda r: f"{r['runs'] / 2**20:.1f}",
            lambda r: f"{r['needed'] / 2**20:.1f}",
            lambda r: f"{r['first']:.0f}",
            lambda r: f"{r['repeat']:.0f}",
            lambda r: f"{r['mesh']:.2f}",
        ],
    )
    return rows, sums


def main():
    directory = Path(sys.argv[1])
    windows, rings = {}, {}
    for path in sorted(directory.glob("*.json")):
        data = json.loads(path.read_text(encoding="utf-8"))
        kind = data.get("job", "").split(":")[0]
        failed = [t for t in data.get("tiles", []) if "error" in t]
        if failed:
            data["tiles"] = [t for t in data["tiles"] if "error" not in t]
            print(f"`{path.stem}`: {len(failed)} tiles failed in the generator and are left out:")
            print()
            for t in failed:
                print(f"- level {t['level']} tile ({t['tx']}, {t['tz']}) at column ({t['atX']}, {t['atZ']}): {t['error']} at {t['where']}")
            print()
        if kind == "window":
            windows[path.stem] = window_report(path.stem, data)
        elif kind == "ring":
            rings[path.stem] = ring_report(path.stem, data)
    # Whole-view totals from each window's per-level means, for the three ring sizes.
    if windows:
        print("### Whole view from window means (estimate: every ring tile has that window's mix)\n")
        out = []
        for name, rows in windows.items():
            by = {r["level"]: r for r in rows}
            if set(by) != set(range(8)):
                continue
            for reach in (256, 384, 512):
                n = 2 * reach // 64
                counts = [n * n] + [n * n * 3 // 4] * 7
                faces = sum((by[k]["faces"] + by[k]["closed"]) * COLUMNS * counts[k] for k in range(8))
                runs = sum(by[k]["runBytes"] * COLUMNS * counts[k] for k in range(8))
                needed = sum(by[k]["neededBytes"] * COLUMNS * counts[k] for k in range(8))
                warm = sum(by[k]["repeatP50"] / 1e3 * counts[k] for k in range(8))
                out.append((name, reach, sum(counts), faces, faces * BYTES, runs, warm, needed))
        table(
            ["Window", "B", "Tiles", "Faces", "GPU MiB", "Run MiB", "Needed run MiB", "Repeat sample CPU s"],
            out,
            [
                lambda r: r[0],
                lambda r: str(r[1]),
                lambda r: str(r[2]),
                lambda r: f"{r[3]:,.0f}",
                lambda r: f"{r[4] / 2**20:.0f}",
                lambda r: f"{r[5] / 2**20:.0f}",
                lambda r: f"{r[7] / 2**20:.0f}",
                lambda r: f"{r[6]:.0f}",
            ],
        )
    (directory / "summary.json").write_text(
        json.dumps({"windows": windows, "rings": {k: {"levels": v[0], "total": v[1]} for k, v in rings.items()}}, indent=1),
        encoding="utf-8",
    )


if __name__ == "__main__":
    main()
