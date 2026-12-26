"""Compile and run the LOD size survey without Gradle, a server or a client.

The survey measures how large distant terrain gets: it samples Riven's terrain preview into run
tiles at each level of detail, meshes them with a copy of the run mesher, and reports faces, bytes
and sampling time per tile and per level. The tiles, the mesher and the rings are the ones
Quadrature's docs/DISTANT.md describes (../Quadrature).

Sources: Riven's src/main/java as it stands, tools/checks/CubePrimerFixture.java, and this
folder's java/. The classpath is the one a past game-diagnostics run recorded in
build/diagnostics/cubature-mapping.json (mapped Minecraft, Cleanroom, the mapped Cubature pin),
without Riven's own build directories. Classes go to .local/lod/build/<hash>; nothing under build/
or .gradle is written.

  python lod-survey/run.py OUT JOB [--seed N] [--scale S] [--threads T] [--heap G]

JOB is window:NAME:CX:CZ:HIGH-LOW, ring:NAME:CX:CZ:B or scout:NAME:CX:CZ:HALF:STEP (LodSurvey).
"""

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
BUILD = ROOT / ".local/lod/build"

sys.path.insert(0, str(ROOT / "tools"))
import jdks  # noqa: E402


def classpath() -> list[str]:
    recorded = json.loads(
        (ROOT / "build/diagnostics/cubature-mapping.json").read_text(encoding="utf-8")
    )["runtimeClasspath"]
    own = (ROOT / "build").resolve()
    jars = [p for p in recorded if own not in Path(p).resolve().parents]
    missing = [p for p in jars if not Path(p).exists()]
    if missing:
        sys.exit("classpath entries missing: " + ", ".join(missing[:5]))
    return jars


def compile_sources(jars: list[str]) -> Path:
    sources = (
        sorted((ROOT / "src/main/java").rglob("*.java"))
        + [ROOT / "tools/checks/CubePrimerFixture.java"]
        + sorted((HERE / "java").rglob("*.java"))
    )
    digest = hashlib.sha256()
    for path in sources:
        digest.update(path.as_posix().encode())
        digest.update(path.read_bytes())
    classes = BUILD / digest.hexdigest()[:16]
    if (classes / ".complete").exists():
        return classes
    staging = classes.with_name(f"{classes.name}.{os.getpid()}.tmp")
    staging.mkdir(parents=True)
    argfile = staging / "sources.txt"
    argfile.write_text("\n".join(f'"{p.as_posix()}"' for p in sources), encoding="utf-8")
    started = time.monotonic()
    result = subprocess.run(
        [str(jdks.javac(26)), "--release", "26", "-nowarn", "-proc:none"]
        + ["-encoding", "UTF-8", "-cp", os.pathsep.join(jars), "-d", str(staging)]
        + ["@" + str(argfile)],
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        shutil.rmtree(staging)
        sys.exit("javac failed:\n" + result.stdout + result.stderr)
    (staging / ".complete").write_text("")
    staging.rename(classes)
    print(f"compiled {len(sources)} sources in {time.monotonic() - started:.1f} s")
    return classes


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("out")
    parser.add_argument("job")
    parser.add_argument("--seed", type=int, default=8675309)
    parser.add_argument("--scale", default="1")
    parser.add_argument("--threads", type=int, default=8)
    parser.add_argument("--heap", type=int, default=8, help="GiB")
    parser.add_argument("--main", default="cc.orthrus.riven.LodSurvey")
    parser.add_argument("--jvm", action="append", default=[], help="extra JVM argument")
    args, extra = parser.parse_known_args()
    java = jdks.java(26)
    jars = classpath()
    classes = compile_sources(jars)
    command = [
        str(java),
        f"-Xmx{args.heap}G",
        "-XX:+UseZGC",
        f"-XX:ActiveProcessorCount={max(args.threads + 4, 8)}",
        "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
        *args.jvm,
        "-cp",
        os.pathsep.join([str(classes), str(ROOT / "src/main/resources"), *jars]),
        args.main,
    ]
    out = str((ROOT / args.out).resolve())
    if args.main.endswith("LodSurvey"):
        command += [out, str(args.seed), args.scale, str(args.threads), args.job]
    else:
        command += [out, args.job, *extra]
    print(" ".join(command[:6]), "...", " ".join(command[-6:]), flush=True)
    # Minecraft's log4j configuration writes logs/latest.log under the working directory.
    work = ROOT / ".local/lod/run" / f"{os.getpid()}"
    work.mkdir(parents=True, exist_ok=True)
    sys.exit(subprocess.run(command, cwd=work).returncode)


if __name__ == "__main__":
    main()
