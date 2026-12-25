#!/usr/bin/env bash
set -euo pipefail

seeds="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/seed-patients.py"

facts=$(PYTHONDONTWRITEBYTECODE=1 python3 - "$seeds" <<'EOF'
import importlib.util
import sys

spec = importlib.util.spec_from_file_location("seeds", sys.argv[1])
seeds = importlib.util.module_from_spec(spec)
spec.loader.exec_module(seeds)
people = list(seeds.patients())
persons = {(details["lastName"], details["birthDate"]) for _, details, _ in people}
places = [sorted(coverage["order"] for coverage in coverages) for *_, coverages in people]
print(people == list(seeds.patients()), len(people), len(persons), sum(map(len, places)), all(place == [1, 2][: len(place)] for place in places))
EOF
)
[ "$facts" = "True 400 400 520 True" ] || { echo "FAIL the demo patients changed: $facts"; exit 1; }
echo "PASS 400 different demo patients with 520 coverages, the same in every run"
