"""Shortens the jpackage launcher's settings and checks the result.

The launcher reads its settings from a pipe with a single read. A pipe can be as small as 4096
bytes, and a list of every program file is longer than that. One entry for the whole folder is
short; it loads the files in any order, and that is safe while no class is in two of them.

usage: launcher-settings.py <folder>/icebreaker.cfg
"""
import sys
import zipfile
from pathlib import Path

SMALLEST_PIPE = 4096
PREFIX = "app.classpath="
WHOLE_FOLDER = PREFIX + "$APPDIR/*"


def classes_in_two_jars(jars):
    owner, shared = {}, []
    for jar in jars:
        with zipfile.ZipFile(jar) as archive:
            for name in archive.namelist():
                if not name.endswith(".class") or name.endswith("module-info.class"):
                    continue
                if name in owner:
                    shared.append(f"{name}: {owner[name]}, {jar.name}")
                owner[name] = jar.name
    return shared


def main(path):
    settings = Path(path)
    lines = settings.read_text().splitlines()
    listed = {line.rsplit("/", 1)[-1] for line in lines if line.startswith(PREFIX)}
    jars = sorted(settings.parent.glob("*.jar"))
    if listed != {jar.name for jar in jars}:
        sys.exit("the settings and the program folder list different jars")
    shared = classes_in_two_jars(jars)
    if shared:
        sys.exit("classes in two jars:\n" + "\n".join(shared[:10]))

    first = next(i for i, line in enumerate(lines) if line.startswith(PREFIX))
    lines = [WHOLE_FOLDER if i == first else line for i, line in enumerate(lines)
             if i == first or not line.startswith(PREFIX)]
    settings.write_text("\n".join(lines) + "\n")

    size = settings.stat().st_size
    if sum(line.startswith(PREFIX) for line in settings.read_text().splitlines()) != 1:
        sys.exit("expected one class path line")
    if size >= SMALLEST_PIPE:
        sys.exit(f"the settings are {size} bytes, a small pipe holds {SMALLEST_PIPE}")
    print(f"launcher settings: {len(jars)} jars in one entry, {size} bytes")


main(sys.argv[1])
