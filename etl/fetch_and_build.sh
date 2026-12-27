#!/usr/bin/env bash
# Downloads the Ministry of Transport timetable and builds the app database.
# Usage: etl/fetch_and_build.sh <output dir>
set -euo pipefail
out=$1
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
python3 -m venv "$work/venv"
"$work/venv/bin/pip" install -q -r "$here/requirements.txt"
"$work/venv/bin/python" "$here/tests/test_build_db.py"
curl -fsS --connect-timeout 30 --retry 10 --retry-delay 30 --retry-all-errors --max-time 600 -A "TransitIL-build/1.0" \
  -o "$work/gtfs.zip" https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip
"$work/venv/bin/python" "$here/build_db.py" "$work/gtfs.zip" "$out"
