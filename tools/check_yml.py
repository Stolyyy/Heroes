#!/usr/bin/env python3
"""Syntax check for every resource YML: parse errors, duplicate keys, tab indentation and keys
that YAML does not read as written.

Usage: python tools/check_yml.py [src/main/resources]

Runs in CI before the Gradle build. The plugin only loads these files when the server starts,
so without this a typo in a hand-edited hero YML is first seen as a broken hero in game.
A duplicate key is reported because YAML silently keeps the last one, which hides an edit.
An unquoted key such as off, yes or 010 is reported because YAML reads it as a boolean or a
number, and the server then stores it under another name ("false", "true", "8"), so the plugin
cannot find it by the name in the file. Quote the key ("off": ...) to keep it as text.
A resources folder named like one the server fills itself (maps, player-stats, match-log,
backups) is reported too: copying the resources over a live plugins/Heroes folder would replace
the server's own files with it.

Needs PyYAML (pip install pyyaml). Exits 1 when any file has a problem.
"""
import sys
from pathlib import Path

import yaml


# Folders the server fills in plugins/Heroes and the repo must never ship (see the docstring).
SERVER_ONLY_FOLDERS = ("maps", "player-stats", "match-log", "backups")


class StrictLoader(yaml.SafeLoader):
    """SafeLoader that rejects a mapping with the same key twice or a key that is not read as written."""


def stored_name(key):
    """The name the server stores a non-text key under, or None when it has no fixed text form."""
    if isinstance(key, bool):
        return "true" if key else "false"
    if key is None:
        return "null"
    if isinstance(key, int):
        return str(key)
    if isinstance(key, float):
        return repr(key)
    return None


def construct_mapping(loader, node, deep=False):
    seen = set()
    for key_node, _ in node.value:
        key = loader.construct_object(key_node, deep=True)
        plain = isinstance(key_node, yaml.ScalarNode) and key_node.style is None
        if plain and not isinstance(key, str) and stored_name(key) != key_node.value:
            kind = "null" if key is None else type(key).__name__
            raise yaml.constructor.ConstructorError(
                None, None,
                f"key '{key_node.value}' is read as {kind}, not as text; quote it (\"{key_node.value}\")",
                key_node.start_mark)
        if key in seen:
            raise yaml.constructor.ConstructorError(
                None, None, f"duplicate key '{key}'", key_node.start_mark)
        seen.add(key)
    return yaml.SafeLoader.construct_mapping(loader, node, deep=deep)


StrictLoader.add_constructor(yaml.resolver.BaseResolver.DEFAULT_MAPPING_TAG, construct_mapping)


def check(path):
    text = path.read_text(encoding="utf-8")
    for number, line in enumerate(text.splitlines(), 1):
        indent = line[:len(line) - len(line.lstrip())]
        if "\t" in indent:
            return f"line {number}: tab used for indentation"
    try:
        yaml.load(text, Loader=StrictLoader)
    except yaml.YAMLError as error:
        return " ".join(str(error).split())
    return None


def main():
    root = Path(sys.argv[1] if len(sys.argv) > 1 else "src/main/resources")
    files = sorted(root.rglob("*.yml"))
    if not files:
        sys.exit(f"No .yml files under {root}")
    failures = 0
    for folder in SERVER_ONLY_FOLDERS:
        if (root / folder).exists():
            failures += 1
            print(f"FAIL {folder}/: this folder holds server data in plugins/Heroes; a folder of the "
                  "same name here replaces it when the resources are copied over a live data folder")
    for path in files:
        problem = check(path)
        if problem:
            failures += 1
            print(f"FAIL {path.relative_to(root)}: {problem}")
    print(f"{len(files)} file(s) checked, {failures} with problems")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
