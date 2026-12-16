#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Grzegorz Olędzki
"""Saves the roads around a rule's lane (from OpenStreetMap) and the buses' path there (from the
timetable) to snapshots/, so a card is drawn the same until this is run again. By default only the rules
that miss something; --refresh KEY ("304302-304206") redoes one."""

import argparse
import json
import math
import os
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import defaultdict

import rules as R
from build import Feed  # preprocess/build.py

OVERPASS = "https://overpass-api.de/api/interpreter"
RADIUS = 150        # metres of roads kept around the lane's end
PATH_RADIUS = 400   # …and of the buses' path
MAJOR = "motorway|trunk|primary|secondary|tertiary|residential|unclassified|living_street|busway"


def metres(a, b):
    k = math.cos(math.radians(a[0])) * 111320
    return math.hypot((a[1] - b[1]) * k, (a[0] - b[0]) * 111320)


def overpass(query):
    req = urllib.request.Request(OVERPASS, urllib.parse.urlencode({"data": query}).encode(),
                                 {"User-Agent": "osm-road-snapshot"})
    for attempt in range(5):   # the public server is often busy for a moment
        try:
            with urllib.request.urlopen(req, timeout=90) as r:
                return json.load(r)["elements"]
        except urllib.error.HTTPError as e:
            if e.code not in (429, 502, 503, 504) or attempt == 4:
                raise
            time.sleep(10 * (attempt + 1))


def roads(rule):
    """The roads and tram tracks around the rule's place, and every road it names."""
    way, node = (rule["lane"][-1], -1) if rule["type"] == "leave" else (rule["lane"][0], 1)
    around = f"(around.c:{RADIUS})"
    ids = ",".join(map(str, rule["lane"] + rule.get("entries", [])))
    found = overpass(
        f'[out:json][timeout:60];way({way});node(w:{node})->.c;(way(id:{ids});way{around}[highway~"^({MAJOR})(_link)?$"];'
        f'way{around}[highway=service][~"^(bus|psv)$"~"yes|designated"];way{around}[railway=tram];);out body geom;')
    out = []
    for w in found:
        tags = w["tags"]
        kind = "tram" if "railway" in tags else "minor" if tags["highway"].endswith("_link") else "road"
        out.append({"id": w["id"], "kind": kind, "pts": [[round(p["lat"], 6), round(p["lon"], 6)] for p in w["geometry"]]})
    return sorted(out, key=lambda w: w["id"])


def bus_paths(feed, todo):
    """For each rule, the path of a bus it applies to: the most common shape."""
    wanted = {(R.stop_id(s), R.stop_id(r["to"])): R.key(r) for r in todo for s in R.origins(r)}
    shape_of = {t["trip_id"]: t["shape_id"] for t in feed.rows("trips")}
    votes = defaultdict(lambda: defaultdict(int))
    trip = prev = None
    for st in feed.rows("stop_times"):
        if st["trip_id"] != trip:
            trip = st["trip_id"]
        elif (prev, st["stop_id"]) in wanted:
            votes[wanted[prev, st["stop_id"]]][shape_of[trip]] += 1
        prev = st["stop_id"]
    best = {k: max((s for s in v if s), key=v.get) for k, v in votes.items()}
    points = defaultdict(list)
    for p in feed.rows("shapes"):
        if p["shape_id"] in best.values():
            points[p["shape_id"]].append((int(p["shape_pt_sequence"]), float(p["shape_pt_lat"]), float(p["shape_pt_lon"])))
    return {k: [[round(lat, 6), round(lon, 6)] for _, lat, lon in sorted(points[s])] for k, s in best.items()}


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--feed", required=True, help="the timetable: https://436.pl/gtfs/warsaw.zip, downloaded")
    ap.add_argument("--refresh", nargs="*", default=[], metavar="KEY")
    args = ap.parse_args()

    rules = R.load()
    todo = []
    for r in R.every(rules):
        missing = []
        R._check_snapshot(r, R.load_snapshot(r), missing)
        if missing or R.key(r) in args.refresh:
            todo.append(r)
    if not todo:
        return print("nic do zrobienia")
    feed = Feed(args.feed)
    paths = bus_paths(feed, todo)
    for r in todo:
        ways = roads(r)
        ids = {w["id"]: w["pts"] for w in ways}
        centre = ids[r["lane"][-1]][-1] if r["type"] == "leave" else ids[r["lane"][0]][0]
        path = [p for p in paths[R.key(r)] if metres(p, centre) < PATH_RADIUS]
        out = {"path": path, "ways": ways}
        with open(os.path.join(R.HERE, "snapshots", R.key(r) + ".json"), "w", encoding="utf-8") as fh:
            fh.write(json.dumps(out, separators=(",", ":")).replace('{"id"', '\n{"id"') + "\n")
        print(f"{R.key(r)}: {len(ways)} dróg, {len(path)} punktów trasy")


if __name__ == "__main__":
    main()
