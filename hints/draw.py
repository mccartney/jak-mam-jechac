# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Grzegorz Olędzki
"""Turns rules into cards: a title and a drawing of paths and texts, which is all the app knows how to draw.

So a new type is a new function in DRAWINGS and its checks in rules.py: installed apps draw it too. Coordinates are dp
in a WIDTH-wide box, and colours are names the app maps to its light and dark palette.
  path   {"d": SVG path data, "fill": colour, "stroke": colour, "width": dp, "dash": [on, off]}
  text   {"text": …, "x": centre, "y": baseline, "size": sp, "color": colour, "bold": bool, "angle": degrees}
  group  {"clip": SVG path data, "items": […]}
"""

import math

from rules import alleys, grid, lines_of, stop_id

WIDTH = 336
COLORS = {"route", "onRoute", "lane", "road", "ink", "muted", "paper", "glass"}
FORMAT = 1   # the app skips hints with a higher "min" than it knows


def path(d, **style):
    return {"d": d, **style}


def text(t, x, y, size, color="ink", bold=False, angle=0):
    item = {"text": t, "x": round(x, 1), "y": round(y, 1), "size": size, "color": color}
    return item | ({"bold": True} if bold else {}) | ({"angle": angle} if angle else {})


def rect(x, y, w, h, r):
    """SVG path data of a rounded rectangle."""
    return (f"M{x + r:.1f} {y:.1f}h{w - 2 * r:.1f}a{r} {r} 0 0 1 {r} {r}v{h - 2 * r:.1f}a{r} {r} 0 0 1 {-r} {r}"
            f"h{2 * r - w:.1f}a{r} {r} 0 0 1 {-r} {-r}v{2 * r - h:.1f}a{r} {r} 0 0 1 {r} {-r}Z")


def circle(x, y, r):
    return f"M{x - r:.1f} {y:.1f}a{r} {r} 0 1 0 {2 * r} 0a{r} {r} 0 1 0 {-2 * r} 0Z"


def polyline(pts):
    return "M" + "L".join(f"{x:.1f} {y:.1f}" for x, y in pts)


def stroke(pts, color, width, **more):
    return path(polyline(pts), stroke=color, width=width, **more)


class View:
    """Puts (lat, lon) on the card: [centre] lands on [at], the [heading] points up, at [scale] dp per metre."""

    def __init__(self, centre, heading, scale, at):
        self.centre, self.scale, self.at = centre, scale, at
        self.k = math.cos(math.radians(centre[0])) * 111320
        self.cos, self.sin = math.cos(math.radians(heading)), math.sin(math.radians(heading))

    def __call__(self, p):
        x, y = (p[1] - self.centre[1]) * self.k, (p[0] - self.centre[0]) * 111320
        return (self.at[0] + (x * self.cos - y * self.sin) * self.scale,
                self.at[1] - (x * self.sin + y * self.cos) * self.scale)


def metres(a, b):
    return math.hypot((a[1] - b[1]) * math.cos(math.radians(a[0])) * 111320, (a[0] - b[0]) * 111320)


def split(pts, near, offset):
    """Cuts [pts] at the point [offset] metres along it from its point nearest [near] (clamped to its ends):
    the part before, ending at that point."""
    starts, total, best = [], 0.0, None
    for a, b in zip(pts, pts[1:]):
        starts.append(total)
        (bx, by), (px, py) = View(a, 0, 1, (0, 0))(b), View(a, 0, 1, (0, 0))(near)
        t = max(0, min(1, (px * bx + py * by) / (bx * bx + by * by))) if (bx, by) != (0, 0) else 0
        off, d = math.hypot(px - t * bx, py - t * by), metres(a, b)
        if best is None or off < best[0]:
            best = off, total + t * d
        total += d
    at = max(0, min(total, best[1] + offset))
    i = max(n for n, s in enumerate(starts) if s <= at)
    a, b = pts[i], pts[i + 1]
    t = (at - starts[i]) / (metres(a, b) or 1)
    return pts[:i + 1] + [[a[n] + t * (b[n] - a[n]) for n in (0, 1)]]


def along(pts, near, offset):
    """The point [offset] metres along [pts] from its point nearest [near]."""
    return split(pts, near, offset)[-1]


def heading(a, b):
    return math.degrees(math.atan2((b[1] - a[1]) * math.cos(math.radians(a[0])), b[0] - a[0]))


def roads(ways, view, width, box):
    """The ways that reach into [box] (x, y, w, h), cased in the background colour so crossings read."""
    x0, y0, w, h = box
    shown = []
    for way in ways:
        pts = [view(p) for p in way["pts"]]
        inside = (max(x for x, _ in pts) > x0 - 20 and min(x for x, _ in pts) < x0 + w + 20
                  and max(y for _, y in pts) > y0 - 20 and min(y for _, y in pts) < y0 + h + 20)
        if inside and way["kind"] != "tram":
            shown.append((pts, width if way["kind"] == "road" else width * .75))
    return [stroke(p, "paper", round(w + 3, 1)) for p, w in shown] + [stroke(p, "road", round(w, 1)) for p, w in shown]


# ---- type "park-positions": who stands where at a terminus, seen from the cab ----

PLACES_H = {1: 136, 2: 184, 3: 216}
NARROW, GAP = 20, 6


def park_positions(rule, line):
    rows = grid(rule)
    h = PLACES_H[len(rows)]
    cols = list(zip(*rows))
    # A column of nothing but platforms or pavement is narrow; the rest share what's left.
    narrow = [not any(c.is_place for c in col) for col in cols]
    wide = min(84, (WIDTH - NARROW * sum(narrow) - GAP * (len(cols) - 1)) / (len(cols) - sum(narrow)))
    row_h = (h - GAP * (len(rows) - 1)) / len(rows)
    total = sum(NARROW if n else wide for n in narrow) + GAP * (len(cols) - 1)
    items, x = [], (WIDTH - total) / 2
    size = round(min(30, wide * .42), 1)
    for col, thin in zip(cols, narrow):
        w = NARROW if thin else wide
        if thin and len(set(map(str, col))) == 1:   # one platform along all the rows
            items += label(col[0].names[0], x, 0, w, h)
        else:
            for r, c in enumerate(col):
                items += place(c, line, x, r * (row_h + GAP), w, row_h, size)
        x += w + GAP
    return items, h


def label(name, x, y, w, h):
    return [path(rect(x, y + 1, w, h - 2, 4), fill="road"), text(name, x + w / 2 + 4, y + h / 2, 12, angle=-90)]


def place(c, line, x, y, w, h, size):
    """One field of the layout; the line's own place is filled."""
    if c.kind == "empty":
        return []
    if c.kind == "label":
        return label(c.names[0], x, y, w, h)
    mid = x + w / 2
    if c.kind == "free":
        return [path(rect(x, y + 1, w, h - 2, 9), stroke="muted", width=1, dash=[4, 4]),
                text(c.names[0], mid + 4, y + h / 2, 12, "muted", angle=-90)]
    mine = line in c.names
    items = [path(rect(x + 1, y + 1, w - 2, h - 2, 9),
                  **({"fill": "route"} if mine else {"fill": "paper", "stroke": "muted", "width": 1.5})),
             path(rect(x + 6, y + 7, w - 12, 8, 3), fill="glass")]   # the windscreen: this end is the front
    size = round(min(size, (h - 20) / len(c.names) / 1.25), 1)   # all the names fit below the windscreen
    for n, name in enumerate(c.names):
        at = y + h * .58 + (n - (len(c.names) - 1) / 2) * size * 1.25 + size * .2
        items.append(text(name, mid, at, size, "onRoute" if mine else "muted", bold=name == line or not mine))
    return items


def position(rule, line):
    """The line's (row, column) in the layout."""
    return next((r, i) for r, row in enumerate(grid(rule)) for i, c in enumerate(row) if c.kind == "lines" and line in c.names)


def place_title(rule, line):
    """ "193 staje pośrodku", or where there's more than one alley "715: prawa alejka, po lewej"."""
    r, column = position(rule, line)
    all_alleys = alleys(rule)
    a = next(n for n, alley in enumerate(all_alleys) if column in alley)

    def side(n, count, names):
        return names[{1: (1,), 2: (0, 2), 3: (0, 1, 2)}[count][n]] if count <= 3 else f"{n + 1}. od lewej"

    depth = {1: [""], 2: ["z przodu", "z tyłu"], 3: ["z przodu", "w środku", "z tyłu"]}[len(grid(rule))][r]
    alley = all_alleys[a]
    where = side(alley.index(column), len(alley), ("po lewej", "pośrodku", "po prawej")) if len(alley) > 1 else ""
    where = " ".join(filter(None, [depth, where]))
    if len(all_alleys) == 1:
        return f"{line} staje {where or 'przy przystanku'}"
    name = side(a, len(all_alleys), ("lewa alejka", "środkowa alejka", "prawa alejka"))
    return f"{line}: " + ", ".join(filter(None, [name, where]))


# ---- types "enter" and "leave": where a bus lane starts or ends ----

LANE_H = 146


def lane_card(rule, snapshot, entering):
    box = (0, 0, WIDTH, LANE_H)
    by_id = {w["id"]: w["pts"] for w in snapshot["ways"]}
    lane = lane_points(rule, snapshot)
    track = snapshot["path"]
    if entering:    # the approach points up; the turn and the lane are above it
        focus = lane[0]
        view = View(focus, heading(along(track, focus, -70), along(track, focus, -10)), 1.95, (WIDTH * .37, LANE_H * .68))
    else:           # the lane points up; above the point where the bus leaves it there's room to see it draw away
        focus = leaving_tracks(lane, snapshot)
        track = lane + split(track[::-1], lane[-1], 0)[::-1]   # the timetable's path may leave the lane too early
        view = View(focus, heading(along(lane, focus, -60), focus), 1.5, (WIDTH * .45, LANE_H * .88))
    items = [path(rect(*box, 9), fill="paper")] + roads(snapshot["ways"], view, 13 if entering else 10, box)
    items += [stroke([view(p) for p in lane], "paper", 18), stroke([view(p) for p in lane], "lane", 15)]
    for w in snapshot["ways"]:   # tram tracks, over the lane they share: a rail with sleepers across
        if w["kind"] == "tram":
            items.append(stroke([view(p) for p in w["pts"]], "ink", 1.6))
            for pts in (w["pts"], w["pts"][::-1]):   # both ways out from the focus: parallel tracks' sleepers are level
                items.append(stroke([view(p) for p in split(pts, focus, -2.5 / view.scale)[::-1]], "ink", 7, dash=[1.6, 5]))
    # The bus's way, up to an arrowhead past where the lane starts or ends, but still on the card.
    ahead = next((m for m in range(66, 0, -2) if view(along(track, focus, m + 10))[1] > 10), 0)
    driven = split(track, focus, ahead)
    items.append(stroke([view(p) for p in driven], "route", 5.5))
    items.append(arrowhead(view(driven[-1]), view(along(track, focus, ahead + 10))))
    for n, way in enumerate(rule.get("entries", []), 1):
        right = way == rule["lane"][0]
        x, y = view(entry_point(by_id[way], track, focus, 18 + 8 * n))
        items.append(path(circle(x, y, 9.5), fill="route" if right else "paper", stroke="paper" if right else "muted", width=1.5))
        items.append(text(str(n), x, y + 4.5, 13, "onRoute" if right else "ink", bold=True))
    return [{"clip": rect(*box, 9), "items": items}], LANE_H


def leaving_tracks(lane, snapshot):
    """Where the lane parts from the tram tracks, which may be a while before it ends; its end if it has none."""
    trams = [w["pts"] for w in snapshot["ways"] if w["kind"] == "tram"]
    points = (along(lane, lane[-1], -m) for m in range(0, 200, 5))
    return next((p for p in points if any(metres(p, along(t, p, 0)) < 2 for t in trams)), lane[-1])


def arrowhead(a, b):
    """A triangle from [a] to its tip at [b]."""
    dx, dy = b[0] - a[0], b[1] - a[1]
    n = math.hypot(dx, dy) or 1
    ux, uy = dx / n * 20, dy / n * 20
    return path(polyline([(a[0] + ux, a[1] + uy), (a[0] - uy * .5, a[1] + ux * .5), (a[0] + uy * .5, a[1] - ux * .5)]) + "Z", fill="route")


def entry_point(way, track, focus, ahead):
    """Where [way] passes beside the point [ahead] metres past [focus] on the bus's path."""
    p, q = along(track, focus, ahead), along(track, focus, ahead + 10)
    view = View(p, heading(p, q), 1, (0, 0))   # the path runs up, so "beside" is y = 0
    best = None
    for a, b in zip(way, way[1:]):
        (ax, ay), (bx, by) = view(a), view(b)
        if ay != by and min(ay, by) <= 0 <= max(ay, by):
            t = ay / (ay - by)
            if best is None or abs(ax + t * (bx - ax)) < best[0]:
                best = abs(ax + t * (bx - ax)), [a[n] + t * (b[n] - a[n]) for n in (0, 1)]
    return best[1] if best else min(way, key=lambda v: metres(v, p))


def lane_points(rule, snapshot):
    """The lane's ways joined up, each turned to follow on from the one before (a way may be mapped either way)."""
    by_id = {w["id"]: w["pts"] for w in snapshot["ways"]}
    out = []
    for n, way in enumerate(rule["lane"]):
        pts = by_id[way]
        if n == 0 and len(rule["lane"]) > 1:
            after = by_id[rule["lane"][1]]
            if min(metres(pts[0], after[0]), metres(pts[0], after[-1])) < min(metres(pts[-1], after[0]), metres(pts[-1], after[-1])):
                pts = pts[::-1]
        elif out and metres(out[-1], pts[-1]) < metres(out[-1], pts[0]):
            pts = pts[::-1]
        out += pts[1:] if out and out[-1] == pts[0] else pts
    return out


# Every type with a drawing: rule, snapshot and line (None in a lane rule) to the drawing's items and height.
DRAWINGS = {
    "park-positions": lambda rule, snapshot, line: park_positions(rule, line),
    "enter": lambda rule, snapshot, line: lane_card(rule, snapshot, entering=True),
    "leave": lambda rule, snapshot, line: lane_card(rule, snapshot, entering=False),
}


def hints(rules, snapshot_of):
    """All the hints, as the app reads them: when to show ("to", and "from" or the trip's end; "lines"), and the card."""
    out = []
    for rule in rules.get("lane", []) + rules.get("terminus", []):
        snapshot = snapshot_of(rule)
        for line in (lines_of(rule) or [None]) if "stops" in rule else [None]:
            hint = {"min": FORMAT, "title": rule.get("text") or ""}
            if line:
                hint["title"] = rule.get("texts", {}).get(line) or rule.get("text") or place_title(rule, line)
            if rule["type"] in DRAWINGS:
                hint["items"], hint["height"] = DRAWINGS[rule["type"]](rule, snapshot, line)
            if "stops" in rule:
                out += [hint | {"to": stop_id(s)} | ({"lines": [line]} if line else {}) for s in rule["stops"]]
                continue
            out.append(hint | {"from": stop_id(rule["from"]), "to": stop_id(rule["to"])} | ({"lines": rule["lines"]} if "lines" in rule else {}))
    return out
