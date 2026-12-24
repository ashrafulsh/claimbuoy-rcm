#!/usr/bin/env python3
import json
import subprocess
import sys
from pathlib import Path

FOLDER = "contracts/events"
LIMITS = ("pattern", "minimum", "maximum", "minLength", "maxLength", "minItems", "maxItems")


def git(*words):
    return subprocess.run(["git", *words], check=True, capture_output=True, text=True).stdout


def before(base):
    names = git("ls-tree", "-r", "--name-only", base, "--", FOLDER).split()
    return {name: json.loads(git("show", f"{base}:{name}")) for name in names}


def differences(old, new, place):
    if old.get("type") != new.get("type") or old.get("format") != new.get("format"):
        yield f"{place}: the type changed"
        return
    for word in LIMITS:
        if word in new and new[word] != old.get(word):
            yield f"{place}: {word} changed"
    if set(old.get("enum", [])) != set(new.get("enum", [])):
        yield f"{place}: the values changed"
    fields, now = old.get("properties", {}), new.get("properties", {})
    promised, demanded = set(old.get("required", [])), set(new.get("required", []))
    for name in sorted(fields.keys() - now.keys()):
        yield f"{place}/{name}: removed"
    for name in sorted(demanded - promised):
        yield f"{place}/{name}: is required now"
    for name in sorted(promised - demanded):
        yield f"{place}/{name}: is not promised any more"
    for name in sorted(fields.keys() & now.keys()):
        yield from differences(fields[name], now[name], f"{place}/{name}")
    if "items" in old:
        yield from differences(old["items"], new.get("items", {}), f"{place}[]")


def main():
    if len(sys.argv) != 2:
        sys.exit("usage: scripts/check-event-compat.py <commit to compare with>")
    found = []
    for name, old in before(sys.argv[1]).items():
        if not Path(name).exists():
            found.append(f"{name}: the schema is gone")
            continue
        found += [f"{name} {fault}" for fault in differences(old, json.loads(Path(name).read_text()), "")]
    for fault in found:
        print(fault)
    if found:
        sys.exit("A reader of the old form would break. Add a new topic with the next version instead.")


if __name__ == "__main__":
    main()
