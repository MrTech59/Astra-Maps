#!/usr/bin/env bash
#
# Downloads the Phase 4 routing fixture: the E10_N50 graph cell plus the
# lookup table and trekking profile it pairs with.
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
PROFILE_URL="https://raw.githubusercontent.com/abrensch/brouter-profiles/main/trekking/trekking.brf"

mkdir -p "$DEST/segments" "$DEST/profiles"

echo "Downloading E10_N50.rd5 (119 MB, this is the slow part)..."
curl -fSL --retry 3 -o "$DEST/segments/E10_N50.rd5" "$SEGMENTS_BASE/E10_N50.rd5"

echo "Downloading lookups.dat..."
curl -fSL --retry 3 -o "$DEST/profiles/lookups.dat" "$SEGMENTS_BASE/lookups.dat"

echo "Downloading trekking.brf..."
curl -fSL --retry 3 -o "$DEST/profiles/trekking.brf" "$PROFILE_URL"

# Sanity checks: a truncated or HTML-error-page download must fail here, on
# the host, not as a confusing failure inside the emulator.
SIZE="$(stat -c %s "$DEST/segments/E10_N50.rd5")"
if [ "$SIZE" -lt 100000000 ]; then
    echo "::error title=routing fixture::E10_N50.rd5 is only $SIZE bytes; expected ~119 MB"
    exit 1
fi

if ! grep -q '^---lookupversion:' "$DEST/profiles/lookups.dat"; then
    echo "::error title=routing fixture::lookups.dat does not start with a lookupversion tag"
    exit 1
fi

if ! grep -q '---context' "$DEST/profiles/trekking.brf"; then
    echo "::error title=routing fixture::trekking.brf does not look like a BRouter profile"
    exit 1
fi

echo "Fixture ready. Checksums (pin these if the files ever need to be frozen):"
sha256sum "$DEST/segments/E10_N50.rd5" "$DEST/profiles/lookups.dat" "$DEST/profiles/trekking.brf"
grep -m1 -- '---lookupversion' "$DEST/profiles/lookups.dat"
du -h "$DEST/segments/E10_N50.rd5"
