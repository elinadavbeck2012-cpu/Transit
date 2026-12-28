#!/usr/bin/env bash
# Downloads the Ministry of Transport timetable and builds the app database.
# Usage: etl/fetch_and_build.sh <output dir> [--or-published]
# With --or-published, the last timetable published by timetable.yml is used when the Ministry's server does not answer.
set -euo pipefail
out=$1
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
python3 -m venv "$work/venv"
"$work/venv/bin/pip" install -q -r "$here/requirements.txt"
"$work/venv/bin/python" "$here/tests/test_build_db.py"
tries=10
[ "${2:-}" = --or-published ] && tries=3
if curl -fsS --connect-timeout 30 --retry "$tries" --retry-delay 30 --retry-all-errors --max-time 600 -A "TransitIL-build/1.0" \
  -o "$work/gtfs.zip" "${GTFS_URL:-https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip}"; then
  "$work/venv/bin/python" "$here/build_db.py" "$work/gtfs.zip" "$out"
elif [ "${2:-}" = --or-published ]; then
  echo "::notice::The Ministry's server does not answer. Using the last published timetable."
  for file in manifest.json transit.db.z; do
    curl -fsSL --retry 5 --retry-all-errors -o "$work/$file" \
      "https://github.com/elinadavbeck2012-cpu/Transit/releases/download/timetable/$file"
  done
  python3 - "$work" <<'PY'
import datetime, hashlib, json, sys
work = sys.argv[1]
manifest = json.load(open(f"{work}/manifest.json"))
assert hashlib.sha256(open(f"{work}/transit.db.z", "rb").read()).hexdigest() == manifest["sha256"], "damaged download"
left = datetime.datetime.strptime(manifest["valid_to"], "%Y%m%d").date() - datetime.date.today()
assert left.days >= 14, f"the published timetable ends in {left.days} days"
PY
  mkdir -p "$out"
  cp "$work/manifest.json" "$work/transit.db.z" "$out"
else
  exit 1
fi
