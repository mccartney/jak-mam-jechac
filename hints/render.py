#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Grzegorz Olędzki
"""Checks rules.toml and writes out/hints.json for the app and out/preview.html to look at.

  python3 hints/render.py                    check and draw
  python3 hints/render.py --watch            …and again on every save; the open preview reloads itself
  python3 hints/render.py --feed warsaw.zip  also check the stops and lines against the timetable (slower)
"""

import argparse
import json
import os
import sys
import time
import tomllib

import draw
import preview
import rules as R


def build(rules, snapshot_of=R.load_snapshot):
    return {"hints": draw.hints(rules, snapshot_of)}


def run(out, feed=None, watch=False):
    """Checks and writes both files; returns what's wrong, shown on top of the preview too."""
    data = {"hints": []}
    try:
        rules = R.load()
        errors = R.check(rules)
    except tomllib.TOMLDecodeError as e:
        errors = [f"rules.toml: {e}"]
    if not errors and feed:
        from build import Feed  # preprocess/build.py
        errors = R.check_feed(rules, *R.read_feed(Feed(feed), rules))
    if not errors:
        data = build(rules)
    names = {} if errors else {R.stop_id(s): s for r in R.every(rules) for s in R.stops_of(r)}
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, "preview.html"), "w", encoding="utf-8") as fh:
        fh.write(preview.page(data["hints"], errors, names, reload=watch))
    if not errors:
        with open(os.path.join(out, "hints.json"), "w", encoding="utf-8") as fh:
            json.dump(data, fh, ensure_ascii=False, separators=(",", ":"))
    return errors, len(data["hints"])


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", default=os.path.join(R.HERE, "out"))
    ap.add_argument("--feed", help="warsaw.zip or an unpacked directory")
    ap.add_argument("--watch", action="store_true")
    args = ap.parse_args()
    source = os.path.join(R.HERE, "rules.toml")
    while True:
        stamp = os.path.getmtime(source)
        errors, count = run(args.out, args.feed, args.watch)
        for e in errors:
            print("BŁĄD", e, file=sys.stderr)
        if not errors:
            print(f"{count} podpowiedzi, podgląd: file://{os.path.abspath(args.out)}/preview.html")
        if not args.watch:
            sys.exit(bool(errors))
        while os.path.getmtime(source) == stamp:
            time.sleep(.5)


if __name__ == "__main__":
    main()
