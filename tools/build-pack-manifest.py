#!/usr/bin/env python3
"""Build an Astra Maps pack manifest (``docs/PACKS.md`` section 2).

Every artifact is content-addressed here: sizes and SHA-256 digests are
computed from the built files, the routing cell's ``read_version`` is read
from the rd5 header (top 16 bits of the first big-endian long, the same
place BRouter's ``PhysicalFile.checkVersionIntegrity`` reads it), the cell
MD5 is computed for the delta scheme, and the lookup versions are parsed
out of ``lookups.dat`` itself — so the manifest can never describe files it
was not built from.

    python3 tools/build-pack-manifest.py \
        --pack-id astra-de-01 --version 1.0.0 --schema-version 1.0.0 \
        --osm-build-date 2026-12-09 \
        --bbox 13.08283,52.33446,13.762245,52.6783 \
        --base-url https://github.com/MrTech59/Astra-Maps/releases/download/astra-de-01-1.0.0 \
        --tiles astra-de-01.pmtiles --poi astra-de-01.poi.db \
        --cell E10_N50:W170_S40.rd5 --lookups lookups.dat \
        --profile trekking.brf --profile quiet.brf \
        --out astra-de-01-1.0.0.manifest.json
"""

import argparse
import hashlib
import json
import re
import struct
import sys


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def md5_of(path):
    digest = hashlib.md5()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def rd5_read_version(path):
    with open(path, "rb") as f:
        header = f.read(8)
    if len(header) != 8:
        sys.exit(f"{path}: too short to carry an rd5 header")
    return struct.unpack(">q", header)[0] >> 48 & 0xFFFF


def lookup_versions(path):
    text = open(path, encoding="utf-8", errors="replace").read()
    version = re.search(r"---lookupversion:?\s*(\d+)", text)
    minor = re.search(r"---minorversion:?\s*(\d+)", text)
    if not version or not minor:
        sys.exit(f"{path}: no ---lookupversion/---minorversion found")
    return int(version.group(1)), int(minor.group(1))


def artifact(entry_id, base_url, name, path):
    return {
        "id": entry_id,
        "url": f"{base_url.rstrip('/')}/{name}",
        "size": __import__("os").path.getsize(path),
        "sha256": sha256_of(path),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--pack-id", required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--schema-version", required=True)
    parser.add_argument("--osm-build-date", required=True)
    parser.add_argument("--bbox", required=True,
                        help="west,south,east,north in degrees")
    parser.add_argument("--base-url", required=True,
                        help="the release's download URL; artifact URLs hang off it")
    parser.add_argument("--tiles", required=True)
    parser.add_argument("--poi", required=True)
    parser.add_argument("--cell", required=True, metavar="NAME:FILE",
                        help="routing cell, e.g. E10_N50:W170_S40.rd5")
    parser.add_argument("--lookups", required=True)
    parser.add_argument("--profile", action="append", default=[],
                        dest="profiles", metavar="FILE",
                        help="a .brf profile; repeatable")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    prefix = f"{args.pack_id}-{args.version}"
    cell_name, cell_file = args.cell.split(":", 1)

    artifacts = [
        artifact("map", args.base_url, f"{prefix}.pmtiles", args.tiles),
        artifact("poi", args.base_url, f"{prefix}.poi.db", args.poi),
    ]

    read_version = rd5_read_version(cell_file)
    cell = artifact("rd5", args.base_url, f"{cell_name}.rd5", cell_file)
    cell["cells"] = [cell_name]
    cell["read_version"] = read_version
    cell["md5"] = md5_of(cell_file)
    artifacts.append(cell)

    lookup_version, minor_version = lookup_versions(args.lookups)
    lookups = artifact("lookups", args.base_url, "lookups.dat", args.lookups)
    lookups["lookup_version"] = lookup_version
    lookups["minor_version"] = minor_version
    artifacts.append(lookups)

    for profile in args.profiles:
        artifacts.append(
            artifact("brf", args.base_url, profile.rsplit("/", 1)[-1], profile))

    manifest = {
        "pack_id": args.pack_id,
        "version": args.version,
        "schema_version": args.schema_version,
        "osm_build_date": args.osm_build_date,
        "bbox": [float(v) for v in args.bbox.split(",")],
        "artifacts": artifacts,
    }

    with open(args.out, "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2)
        f.write("\n")
    print(f"wrote {args.out} ({read_version = }, lookup {lookup_version}/{minor_version})")


if __name__ == "__main__":
    main()
