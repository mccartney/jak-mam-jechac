# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Grzegorz Olędzki
"""Reads rules.toml and finds what's wrong with it: check() on its own, check_feed() against the timetable."""

import json
import os
import re
import sys
import tomllib
from collections import defaultdict
from typing import NamedTuple

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "preprocess"))

STOP = re.compile(r"(\d{6}) (.+) (\d\d)")           # "326771 Bokserska 71"
LINE = re.compile(r"[A-Z]{0,2}-?\d{1,3}")             # 174, E-1, N36
PLACE_NAME = re.compile(r"[a-ząćęłńóśźż ]+")         # peron, chodnik
MAX_COLUMNS, MAX_ROWS, MAX_TEXT = 9, 3, 80

TERMINUS_KEYS = {"stops", "type", "layout", "text", "texts"}
LANE_KEYS = {"from", "to", "type", "lane", "entries", "text", "lines"}


def stop_id(stop):
    return stop.split(" ", 1)[0]


def is_line(cell):
    return bool(LINE.fullmatch(cell))


class Cell(NamedTuple):
    """A field of a layout: "lines" that stand there, "others" drawn just for orientation, a "free" place,
    an "empty" field, or a "label" (a platform, the pavement); None if it's none of these."""
    kind: str | None
    names: list[str]

    @property
    def is_place(self):
        return self.kind in ("lines", "others", "free")


def cell(source):
    source = source.strip()
    bracketed = source.startswith("(") and source.endswith(")")
    names = [n.strip() for n in (source[1:-1] if bracketed else source).split("/")]
    if all(map(is_line, names)):
        return Cell("others" if bracketed else "lines", names)
    kind = {"-": "empty", "wolny": "free"}.get(source) or ("label" if PLACE_NAME.fullmatch(source) else None)
    return Cell(kind, [source])


def grid(rule):
    """The layout as rows of [Cell]s."""
    return [[cell(c) for c in row.split("|")] for row in rule.get("layout", "").splitlines() if row.strip()]


def lines_of(rule, kind="lines"):
    """The lines a terminus layout places (or, as "others", just shows)."""
    return [name for row in grid(rule) for c in row if c.kind == kind for name in c.names]


def alleys(rule):
    """The layout's columns where buses stand, grouped by the platforms and such between them."""
    out = [[]]
    for i, column in enumerate(zip(*grid(rule))):
        if any(c.is_place for c in column):
            out[-1].append(i)
        elif out[-1]:
            out.append([])
    return [a for a in out if a]


def every(rules):
    return rules.get("terminus", []) + rules.get("lane", [])


def stops_of(rule):
    return rule.get("stops") or [rule["from"], rule["to"]]


def key(rule):
    """Names the rule in messages and its snapshot file."""
    return stop_id(rule["stops"][0]) if "stops" in rule else f"{stop_id(rule['from'])}-{stop_id(rule['to'])}"


def needs_snapshot(rule):
    return "lane" in rule


def load(path=os.path.join(HERE, "rules.toml")):
    with open(path, "rb") as fh:
        return tomllib.load(fh)


def load_snapshot(rule, folder=os.path.join(HERE, "snapshots")):
    path = os.path.join(folder, key(rule) + ".json")
    if not os.path.exists(path):
        return None
    with open(path, encoding="utf-8") as fh:
        return json.load(fh)


def _typed(rule, name, kind, errors, required=False):
    """True if [name] is there and of the right type; complains when it isn't."""
    if name not in rule:
        if required:
            errors.append(f"brakuje '{name}'")
        return False
    if not isinstance(rule[name], kind) or not rule[name]:
        errors.append(f"'{name}' ma zły typ albo jest puste")
        return False
    return True


def _check_stop(stop, errors):
    m = STOP.fullmatch(stop) if isinstance(stop, str) else None
    if not m:
        errors.append(f"przystanek {stop!r}: ma być np. \"326771 Bokserska 71\"")
    elif m[1][-2:] != m[3]:
        errors.append(f"przystanek {stop!r}: numer słupka nie zgadza się z końcówką id")
    return bool(m)


def _check_text(text, errors):
    if not isinstance(text, str) or not 0 < len(text.strip()) <= MAX_TEXT:
        errors.append(f"tekst ma mieć 1–{MAX_TEXT} znaków: {text!r}")


def _check_terminus(rule, errors):
    if _typed(rule, "stops", list, errors, required=True):
        for s in rule["stops"]:
            _check_stop(s, errors)
    if not _typed(rule, "type", str, errors, required=True):
        return
    if rule["type"] == "text":
        _typed(rule, "text", str, errors, required=True)
        errors += [f"'{k}' wymaga type = \"park-positions\"" for k in ("layout", "texts") if k in rule]
        return
    if rule["type"] != "park-positions":
        errors.append("'type' to \"park-positions\" albo \"text\"")
        return
    if not _typed(rule, "layout", str, errors, required=True):
        return
    rows = grid(rule)
    if len({len(r) for r in rows}) != 1:
        errors.append("wiersze 'layout' mają różną liczbę pól")
    if len(rows) > MAX_ROWS or max(map(len, rows), default=0) > MAX_COLUMNS:
        errors.append("za duży 'layout', nie zmieści się na ekranie")
    for c in (c for r in rows for c in r):
        if not c.kind:
            errors.append(f"pole {c.names[0]!r} to ani linia, ani opis małymi literami, ani '-'")
        elif len(c.names) > 3 or len(c.names[0]) > 18 // len(rows):
            errors.append(f"pole {'/'.join(c.names)!r} jest za długie")
    lines = lines_of(rule)
    if not lines:
        errors.append("w 'layout' nie ma żadnej linii")
    shown = lines + lines_of(rule, "others")
    for line in sorted({l for l in shown if shown.count(l) > 1}):
        errors.append(f"linia {line} jest w 'layout' dwa razy")
    if _typed(rule, "texts", dict, errors):
        for line, text in rule["texts"].items():
            _check_text(text, errors)
            if line not in lines:
                errors.append(f"'texts' ma linię {line}, której nie ma w 'layout'")


def _check_lane(rule, errors):
    ok = [_typed(rule, n, str, errors, required=True) and _check_stop(rule[n], errors) for n in ("from", "to")]
    if all(ok) and stop_id(rule["from"]) == stop_id(rule["to"]):
        errors.append("'from' i 'to' to ten sam przystanek")
    _typed(rule, "text", str, errors, required=True)
    if _typed(rule, "type", str, errors, required=True):
        if rule["type"] not in ("enter", "leave", "text"):
            errors.append("'type' to \"enter\", \"leave\" albo \"text\"")
        elif (rule["type"] != "text") != ("lane" in rule):
            errors.append(f"type = \"{rule['type']}\" {'nie używa' if rule['type'] == 'text' else 'wymaga'} 'lane'")
    for name in ("lane", "entries"):
        if _typed(rule, name, list, errors) and not all(type(w) is int for w in rule[name]):
            errors.append(f"'{name}' to lista numerów dróg (way) z OSM")
    if "entries" in rule and (rule.get("type") != "enter" or rule.get("lane", [None])[0] not in rule["entries"]):
        errors.append("'entries' wymaga type = \"enter\" i musi zawierać pierwszą drogę z 'lane'")
    if _typed(rule, "lines", list, errors):
        for line in rule["lines"]:
            if not isinstance(line, str) or not is_line(line):
                errors.append(f"{line!r} to nie linia")


def _check_snapshot(rule, snapshot, errors):
    if not needs_snapshot(rule):
        return
    if snapshot is None:
        errors.append("brakuje kształtu dróg: uruchom python3 hints/snapshot.py")
        return
    have = {w["id"] for w in snapshot["ways"]}
    for way in rule.get("lane", []) + rule.get("entries", []):
        if way not in have:
            errors.append(f"drogi {way} nie ma w kształcie z OSM: uruchom python3 hints/snapshot.py")


def check(rules, snapshot_of=load_snapshot):
    """Everything wrong with the rules that can be told without the timetable, as messages."""
    out = [f"nieznana sekcja [[{k}]]" for k in rules if k not in ("terminus", "lane")]
    seen = defaultdict(int)
    for kind, keys, check_one in (("terminus", TERMINUS_KEYS, _check_terminus), ("lane", LANE_KEYS, _check_lane)):
        for n, rule in enumerate(rules.get(kind, []), 1):
            errors = [f"nieznane pole '{k}'" for k in rule if k not in keys]
            check_one(rule, errors)
            if "text" in rule:
                _check_text(rule["text"], errors)
            if not errors:
                _check_snapshot(rule, snapshot_of(rule) if needs_snapshot(rule) else None, errors)
                for target in targets(rule):
                    seen[target] += 1
                    if seen[target] == 2:
                        errors.append(f"druga reguła dla tego samego: {' '.join(t for t in target if t)}")
            name = (rule.get("stops") or [None])[0] if kind == "terminus" else f"{rule.get('from')} → {rule.get('to')}"
            out += [f"{kind} {n} ({name}): {e}" for e in errors]
    return out


def targets(rule):
    """What the rule applies to: (from, to, line), with None for any."""
    if "stops" in rule:
        return [(None, stop_id(s), l) for s in rule["stops"] for l in lines_of(rule) or [None]]
    return [(stop_id(rule["from"]), stop_id(rule["to"]), l) for l in rule.get("lines", [None])]


def read_feed(feed, rules):
    """What the rules need from the timetable: stop names, lines by final stop, and by pair of stops."""
    pairs = {(stop_id(r["from"]), stop_id(r["to"])) for r in rules.get("lane", [])}
    names = {s["stop_id"]: f"{s['stop_name']} {s['stop_code']}" for s in feed.rows("stops")}
    line_of = {t["trip_id"]: t["route_id"] for t in feed.rows("trips")}
    ends, by_pair = defaultdict(set), defaultdict(set)
    trip = prev = None
    for st in feed.rows("stop_times"):   # in trip and stop order, as the feed has them
        if st["trip_id"] != trip:
            if trip:
                ends[prev].add(line_of[trip])
            trip = st["trip_id"]
        elif (prev, st["stop_id"]) in pairs:
            by_pair[prev, st["stop_id"]].add(line_of[trip])
        prev = st["stop_id"]
    if trip:
        ends[prev].add(line_of[trip])
    return names, ends, by_pair


def check_feed(rules, names, ends, by_pair):
    """Rules that don't match the timetable: they'd never show, or show at the wrong stop."""
    out = []
    for rule in every(rules):
        errors = []
        for stop in stops_of(rule):
            sid, name = stop.split(" ", 1)
            if names.get(sid) != name:
                errors.append(f"przystanek {sid} to w rozkładzie {names.get(sid)!r}, a nie {name!r}")
        if "stops" in rule:
            served = {s: ends.get(stop_id(s), set()) for s in rule["stops"]}
            for line in lines_of(rule):
                if not any(line in lines for lines in served.values()):
                    errors.append(f"linia {line} nie kończy na żadnym z tych przystanków")
            here = {sid for sid, name in names.items() if name[:-3] == rule["stops"][0][7:-3]}   # any post of the terminus
            for line in lines_of(rule, "others"):
                if not any(line in ends.get(sid, ()) for sid in here):
                    errors.append(f"linia ({line}) nie kończy na tej pętli")
            for stop, lines in served.items():
                if not (lines & set(lines_of(rule)) if "layout" in rule else lines):
                    errors.append(f"na {stop} nie kończy żadna z tych linii")
        else:
            lines = by_pair.get((stop_id(rule["from"]), stop_id(rule["to"])), set())
            if not lines:
                errors.append("żadna linia nie jedzie bezpośrednio między tymi przystankami")
            for line in set(rule.get("lines", [])) - lines if lines else ():
                errors.append(f"linia {line} nie jedzie między tymi przystankami")
        out += [f"{key(rule)}: {e}" for e in errors]
    return out
