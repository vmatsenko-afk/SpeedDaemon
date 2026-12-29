"""Build a SpeedDaemon offline map. Requires Python 3.10+ and osmium.
Data derived from OpenStreetMap is distributed under ODbL 1.0.
"""
import argparse
import collections
import math
from pathlib import Path
import re
import struct
import tempfile
import urllib.request
import zlib

import osmium

HIGHWAYS = set(("motorway trunk primary secondary tertiary unclassified residential "
                "living_street road service motorway_link trunk_link primary_link "
                "secondary_link tertiary_link").split())
CREDIT = ("© OpenStreetMap contributors | https://www.openstreetmap.org/copyright | "
          "ODbL 1.0 https://opendatacommons.org/licenses/odbl/1-0/").encode()
HEADER = struct.Struct("<4sII32s196s")
RECORD = struct.Struct("<hhhhBB")
CELL = 10_000


def speed(value):
    match = re.fullmatch(r"([0-9]{1,3}(?:[.][0-9])?)\s*(mph|km/h|kmh|kph)?", value.lower().strip())
    if not match:
        return 0
    mph = float(match[1]) * (1.0 if match[2] == "mph" else 1/1.609344)
    return int(mph + .5) if 1 <= mph <= 150 else 0


def limits(tags):
    # Unknown geometry is retained near known roads to prevent snapping to the wrong road.
    if any(k.startswith("maxspeed") and ("conditional" in k or "variable" in k or
           "school" in k or "lanes" in k) for k in tags):
        return (0, 0)
    if (tags.get("zone:traffic") == "school" or tags.get("maxspeed:type") == "variable"
            or tags.get("variable_speed_limit") == "yes" or tags.get("construction")):
        return (0, 0)
    default = tags.get("maxspeed", "")
    forward = speed(tags.get("maxspeed:forward", default))
    backward = speed(tags.get("maxspeed:backward", default))
    one = tags.get("oneway", "yes" if tags.get("highway") == "motorway" or
                   tags.get("junction") == "roundabout" else "no")
    if one in ("yes", "1", "true"):
        backward = 255
    elif one == "-1":
        forward = 255
    return forward, backward


def segments(points):
    for (x, y), (u, v) in zip(points, points[1:]):
        n = max(1, math.ceil(max(abs(x-u), abs(y-v)) / 4000))
        if n > 1000:  # malformed or crossing the date line
            continue
        a, b = x, y
        for i in range(1, n+1):
            c, d = x + (u-x)*i//n, y + (v-y)*i//n
            if (c, d) != (a, b):
                yield a, b, c, d
            a, b = c, d


def build(source, dest, name):
    reader = osmium.io.Reader(str(source))
    stamp = reader.header().get("osmosis_replication_timestamp")
    reader.close()
    date = int(stamp[:10].replace("-", "")) if stamp else 0
    tiles, known = collections.defaultdict(bytearray), set()
    counts = collections.Counter()
    ways = (osmium.FileProcessor(str(source)).with_locations()
            .with_filter(osmium.filter.EntityFilter(osmium.osm.WAY))
            .with_filter(osmium.filter.KeyFilter("highway")))
    for way in ways:
        if way.tags.get("highway") not in HIGHWAYS or way.tags.get("area") == "yes":
            continue
        pair = limits(dict(way.tags))
        has_limit = any(0 < n < 255 for n in pair)
        counts["roads"] += 1
        counts["with_limit"] += has_limit
        try:
            pts = [(round(p.lat*1e6), round(p.lon*1e6)) for p in way.nodes]
        except osmium.InvalidLocationError:
            continue
        for a,b,c,d in segments(pts):
            i,j = (a+c)//(CELL*2), (b+d)//(CELL*2)
            key = (i+9000)*36000 + (j+18000)
            if has_limit:
                known.add(key)
            tiles[key].extend(RECORD.pack(a-i*CELL, b-j*CELL, c-i*CELL, d-j*CELL, *pair))
    if not known:
        raise ValueError("No supported speed limits found in extract")
    keep = {k+36000*i+j for i in (-1,0,1) for j in (-1,0,1) for k in known}
    keys = sorted(keep.intersection(tiles))
    dest = Path(dest)
    # One directory (key, offset, length), followed by per-tile zlib blocks.
    # 10-byte records hold microdegree deltas and both travel directions.
    with dest.open("wb") as f:
        f.write(HEADER.pack(b"SDR1", date, len(keys), name.encode("ascii")[:31], CREDIT))
        f.seek(HEADER.size + 12*len(keys))
        directory = bytearray()
        for k in keys:
            raw = tiles[k]
            assert len(raw) <= 2_000_000
            counts["segments"] += len(raw)//10
            data = zlib.compress(raw, 6)
            directory.extend(struct.pack("<III", k, f.tell(), len(data)))
            f.write(data)
        f.seek(HEADER.size)
        f.write(directory)
    print(name, date, counts, len(keys), "tiles", dest.stat().st_size, "bytes", flush=True)


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    src = p.add_mutually_exclusive_group(required=True)
    src.add_argument("--pbf", type=Path, help="local .osm.pbf file")
    src.add_argument("--state", help="US state name, e.g. Utah or New-Mexico")
    p.add_argument("--name", help="map label for local PBF")
    p.add_argument("--out", type=Path, help="output .swr file")
    args = p.parse_args()
    name = args.name or (args.state and args.state.replace("-", " ").title()) or args.pbf.name.split(".")[0]
    if not re.fullmatch("[a-zA-Z0-9 ._-]{1,31}",name):
        p.error("Use a simple name of up to 31 characters")
    out = args.out or Path(name+".swr")
    if args.pbf:
        build(args.pbf, out, name)
    else:
        state = args.state.lower().replace(" ", "-")
        if not re.fullmatch("[a-z-]+",state):
            p.error("Supply a state such as utah")
        with tempfile.TemporaryDirectory() as td:
            path = Path(td)/"data.osm.pbf"
            url = "https://download.geofabrik.de/north-america/us/"+state+"/"+state+"-latest.osm.pbf"
            print("Downloading",url,flush=True)
            urllib.request.urlretrieve(url, path)
            print("Preparing road segments…",flush=True)
            build(path, out, name)
