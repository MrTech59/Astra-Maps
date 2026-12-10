#!/usr/bin/env bash
#
# Downloads the Phase 4 routing fixture: the E10_N50 graph cell plus the
# lookup table and the trekking profile it pairs with, and derives the quiet
# profile the offline matrix's row 6 routes with.
#
# The cell is the same one the first pack ships (119.3 MB), and it is far too
# large to commit, so CI fetches it (cached by actions/cache) and pushes it to
# the device before the offline gate takes the radios down. Developers can run
# the same script before running the instrumented suite locally.
#
# Integrity model: PMTiles carries checksums, .rd5 does not — but BRouter
# refuses to open a cell whose lookup version differs from lookups.dat's, and
# RouteSmokeTest asserts the pairing on the device. brouter.de serves the
# current cell and lookup table together, so the two files this script fetches
# are a consistent pair by construction; what cannot be assumed is which
# version that pair is at, and the test fails loudly if it drifts from what
# PHASES.md records.
set -euo pipefail

DEST="${1:-fixtures/routing}"
SEGMENTS_BASE="https://brouter.de/brouter/segments4"
# lookups.dat is NOT served from segments4 — it ships with the profiles, in
# the upstream repo's misc/profiles2. Pin to the v1.7.10 tag, the same
# version as the vendored runtime: its lookup table is version 11 / minor 2,
# exactly what PHASES.md records for the first pack, and its trekking.brf is
# written against that table. Mixing a current lookup table with an older
# cell would be refused at cell-open time.
UPSTREAM="https://raw.githubusercontent.com/abrensch/brouter/v1.7.10/misc/profiles2"

# The cell on disk must be named the way BRouter 1.7.10 derives it at
# runtime: NodesCache.fileForSegment anchors the 5-degree grid at -180/-90,
# so the cell covering 10-15E / 50-55N ("E10_N50" in the pack manifest and
# on the download service) is looked up as W170_S40.rd5. The segments4
# server stores cells under their server names, so the download is renamed
# to the derived disk name — the content is the cell's 25 tiles either way,
# the name is only the lookup key.
#
# $2 is the cell's *server* name (default E10_N50, the Berlin cell the
# instrumented suite routes with); the disk name is derived with exactly
# the formula the app's RoutingCellNames pins (lonBase >= 0 → base-180,
# else base+5-180; same +5 correction for southern latitudes).
SERVER_CELL="${2:-E10_N50}"
CELL_NAME="$(python3 -c "
import sys
lon, lat = sys.argv[1].split('_')
lon_base = int(lon[1:]) * (1 if lon[0] in 'EN' else -1)
lat_base = int(lat[1:]) * (1 if lat[0] in 'EN' else -1)
disk_lon = lon_base - 180 if lon_base >= 0 else lon_base + 5 - 180
disk_lat = lat_base - 90 if lat_base >= 0 else lat_base + 5 - 90
print(('E' if disk_lon >= 0 else 'W') + str(abs(disk_lon)) + '_' +
      ('N' if disk_lat >= 0 else 'S') + str(abs(disk_lat)))
" "$SERVER_CELL")"

check_fixture() {
    [ "$(stat -c %s "$DEST/segments/$CELL_NAME.rd5" 2>/dev/null || echo 0)" -ge 100000000 ] || return 1
    grep -q '^---lookupversion:' "$DEST/profiles/lookups.dat" 2>/dev/null || return 1
    grep -q -- '---context' "$DEST/profiles/trekking.brf" 2>/dev/null || return 1
    grep -q 'if isunpaved then 4.0 else 1.1' "$DEST/profiles/quiet.brf" 2>/dev/null || return 1
}

mkdir -p "$DEST/segments" "$DEST/profiles"

if check_fixture; then
    echo "Routing fixture already present and complete in $DEST"
    exit 0
fi

echo "Downloading $SERVER_CELL.rd5 as $CELL_NAME.rd5 (this is the slow part)..."
curl -fSL --retry 3 -o "$DEST/segments/$CELL_NAME.rd5" "$SEGMENTS_BASE/$SERVER_CELL.rd5"

echo "Downloading lookups.dat..."
curl -fSL --retry 3 -o "$DEST/profiles/lookups.dat" "$UPSTREAM/lookups.dat"

echo "Downloading trekking.brf..."
curl -fSL --retry 3 -o "$DEST/profiles/trekking.brf" "$UPSTREAM/trekking.brf"

# The offline matrix's row 6 wants a profile that avoids unpaved roads. No
# such profile exists in upstream's profiles2, so it is derived from the
# trekking profile just downloaded: same expressions, same lookup-table
# pairing, with the unpaved cost factors of residential/service ways raised
# from 1.5/1.6 to 4.0 so the router strongly prefers a paved alternative
# when one exists. Deriving instead of hand-maintaining a copy keeps the
# profile and its lookup table at exactly the same version.
echo "Deriving quiet.brf from trekking.brf..."
sed \
    -e 's/if isunpaved then 1.5 else 1.1/if isunpaved then 4.0 else 1.1/' \
    -e 's/if isunpaved then 1.6 else 1.3/if isunpaved then 4.0 else 1.3/' \
    "$DEST/profiles/trekking.brf" > "$DEST/profiles/quiet.brf"

# Sanity checks: a truncated or HTML-error-page download must fail here, on
# the host, not as a confusing failure inside the emulator.
if ! check_fixture; then
    echo "::error title=routing fixture::downloaded fixture failed validation in $DEST"
    exit 1
fi

echo "Fixture ready. Checksums (pin these if the files ever need to be frozen):"
sha256sum "$DEST/segments/$CELL_NAME.rd5" "$DEST/profiles/lookups.dat" \
    "$DEST/profiles/trekking.brf" "$DEST/profiles/quiet.brf"
grep -m1 -- '---lookupversion' "$DEST/profiles/lookups.dat"
du -h "$DEST/segments/$CELL_NAME.rd5"
