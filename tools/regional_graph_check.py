"""The regional-store check's second step: compile the graph, codec, ownership and cleanup checks against the
worldgen sources and run each on a fixture folder.

  python tools/regional_graph_check.py <src/main> <RegionalStoreCheck.java> <fixtures> <check.java> ...

The checks after the fixtures folder are compiled together, in the order project.toml's regional-store check names
them; the codec, ownership and cleanup mains then run, each on its own fixture folder.
"""

import os
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import jdks  # noqa: E402
from atlas import build  # noqa: E402


def main(arguments: list[str]) -> None:
    source, store_check, fixtures, *checks = map(Path, arguments[1:])
    base = build.compile_sampler(source, store_check)
    java = build.java()
    gson = build.gson()
    fixtures.mkdir(parents=True, exist_ok=True)
    output = Path(tempfile.mkdtemp(prefix="helpers-", dir=fixtures))
    subprocess.run(
        [
            str(build.javac()),
            "--release",
            str(jdks.MAJOR),
            "-Xlint:all,-options",
            "-Werror",
            "-implicit:none",
            "-cp",
            os.pathsep.join(map(str, (base, gson))),
            "-d",
            str(output),
            *map(str, checks),
        ],
        check=True,
    )
    classpath = os.pathsep.join(map(str, (output, base, gson)))
    for main_class, fixture, extra in [
        ("cc.orthrus.riven.worldgen.DrainageCodecCheck", "codec", ["fixtures"]),
        ("cc.orthrus.riven.RegionalOwnershipCheck", "ownership", []),
        ("cc.orthrus.riven.RegionalCleanupCheck", "cleanup", []),
    ]:
        subprocess.run(
            [str(java), "-cp", classpath, main_class, str(output / fixture), *extra], check=True
        )


if __name__ == "__main__":
    main(sys.argv)
