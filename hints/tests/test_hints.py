# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Grzegorz Olędzki
"""The live rules.toml must be valid and draw well; the rest tests the checks and the drawing on made-up rules."""

import json
import os
import re
import sys
import tomllib
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, ".."))
import draw  # noqa: E402
import preview  # noqa: E402
import render  # noqa: E402
import rules as R  # noqa: E402

GOLDEN = os.path.join(HERE, "expected", "hints", "hints.json")


def sample():
    rules = R.load(os.path.join(HERE, "rules.toml"))
    return rules, lambda rule: R.load_snapshot(rule, os.path.join(HERE, "snapshots"))


def flat(items):
    for i in items:
        yield from flat(i["items"]) if "clip" in i else [i]


class LiveRulesTest(unittest.TestCase):
    """What a pull request that touches rules.toml has to pass."""

    def setUp(self):
        self.rules = R.load()
        self.assertEqual([], R.check(self.rules))
        self.hints = render.build(self.rules)["hints"]

    def test_every_drawing_stays_on_its_card(self):
        for h in self.hints:
            for i in h.get("items", []):   # what's clipped can't stick out
                if "text" not in i:
                    continue
                with self.subTest(to=h["to"], title=h["title"], text=i["text"]):
                    half = len(i["text"]) * i["size"] * .3   # a bit wider than Roboto
                    at, end = (i["y"], h["height"]) if i.get("angle") else (i["x"], draw.WIDTH)
                    self.assertGreaterEqual(at - half, -1)
                    self.assertLessEqual(at + half, end + 1)

    def test_a_line_sees_its_own_place_and_only_that(self):
        for h in self.hints:
            if "lines" not in h or "from" in h:
                continue
            with self.subTest(to=h["to"], line=h["lines"]):
                own = [i["text"] for i in h["items"] if i.get("color") == "onRoute" and i.get("bold")]
                self.assertEqual(h["lines"], own)
                self.assertEqual(1, sum(i.get("fill") == "route" for i in h["items"] if "d" in i))

    def test_snapshots_have_no_leftovers(self):
        wanted = {R.key(r) + ".json" for r in R.every(self.rules) if R.needs_snapshot(r)}
        self.assertEqual(wanted, set(os.listdir(os.path.join(R.HERE, "snapshots"))))


class CheckTest(unittest.TestCase):
    """Each mistake one could make in rules.toml is told, in words."""

    def errors(self, toml):
        return "\n".join(R.check(tomllib.loads(toml), sample()[1]))

    def terminus(self, rest, stops='["999901 Pętla 01"]'):
        return self.errors(f"[[terminus]]\nstops = {stops}\n{rest}")

    def lane(self, rest):
        return self.errors(f'[[lane]]\nfrom = "999903 Przed 03"\nto = "999904 Za 04"\n{rest}')

    def test_sample_is_valid(self):
        rules, snapshots = sample()
        self.assertEqual([], R.check(rules, snapshots))

    def test_terminus(self):
        places = 'type = "park-positions"\nlayout = '
        for rest, message in {
            'layuot = "1 | 2"\ntext = "a"': "nieznane pole 'layuot'",
            'text = "a"': "brakuje 'type'",
            'type = "text"': "brakuje 'text'",
            'type = "text"\nlayout = "1 | 2"\ntext = "a"': "wymaga type",
            'type = "circle"\nlayout = "1 | 2"': "'type' to",
            places + '"174 | 193 | 174"': "linia 174 jest w 'layout' dwa razy",
            places + '"174 | Peron"': "pole 'Peron'",
            places + '"174 | | 193"': "pole ''",
            places + '"174, 193"': "pole '174, 193'",
            places + '"""\n1 | 2\n3\n"""': "różną liczbę pól",
            places + '"peron | chodnik"': "nie ma żadnej linii",
            places + '"(1) | (2)"': "nie ma żadnej linii",
            places + '"1 | (1)"': "linia 1 jest w 'layout' dwa razy",
            places + '"1|2|3|4|5|6|7|8|9|10"': "nie zmieści się",
            places + '"1/2/3/4"': "jest za długie",
            places + '"1 | 2"\ntexts = { "3" = "a" }': "linię 3, której nie ma",
            f'text = "{"a" * 81}"': "tekst ma mieć",
            'type = "text"\ntext = 5': "'text' ma zły typ",
        }.items():
            with self.subTest(rest):
                self.assertIn(message, self.terminus(rest))

    def test_stop_must_name_itself(self):
        for stop in ("326771", "326771 Bokserska", "Bokserska 71"):
            self.assertIn("ma być np.", self.terminus('text = "a"', f'["{stop}"]'))
        self.assertIn("numer słupka", self.terminus('text = "a"', '["326771 Bokserska 01"]'))

    def test_lane(self):
        for rest, message in {
            'type = "text"\nlane = [1]': "brakuje 'text'",
            'text = "a"': "brakuje 'type'",
            'text = "a"\ntype = "enter"': "wymaga 'lane'",
            'text = "a"\ntype = "exit"\nlane = [1]': "'type' to",
            'text = "a"\ntype = "text"\nlane = [1]': "nie używa 'lane'",
            'text = "a"\ntype = "enter"\nlane = ["1"]': "lista numerów dróg",
            'text = "a"\ntype = "enter"\nlane = [99]': "drogi 99 nie ma",
            'text = "a"\ntype = "enter"\nlane = [1]\nentries = [2]': "'entries' wymaga",
            'text = "a"\nlines = ["e2"]': "to nie linia",
        }.items():
            with self.subTest(rest):
                self.assertIn(message, self.lane(rest))

    def test_two_rules_for_the_same_thing(self):
        rule = '[[terminus]]\nstops = ["999901 Pętla 01"]\ntype = "text"\ntext = "a"\n'
        self.assertIn("druga reguła", self.errors(rule * 2))

    def test_missing_snapshot(self):
        errors = R.check(tomllib.loads('[[lane]]\nfrom = "999903 Przed 03"\nto = "999904 Za 04"\ntype = "enter"\nlane = [1]\ntext = "a"'), lambda r: None)
        self.assertIn("snapshot.py", errors[0])


class FeedTest(unittest.TestCase):
    class Feed:
        def rows(self, table):
            stop_times = {"a": ("999903", "999904", "999901"), "b": ("999904", "999905", "999901"), "c": ("999902",)}
            return {
                "stops": [{"stop_id": f"99990{n}", "stop_name": name, "stop_code": f"0{n}"}
                          for n, name in enumerate(("Pętla", "Kościół", "Przed", "Za", "Dalej"), 1)],
                "trips": [{"trip_id": t, "route_id": r} for t, r in (("a", "10"), ("b", "20"), ("c", "30"))],
                "stop_times": [{"trip_id": t, "stop_id": s} for t, stops in stop_times.items() for s in stops],
            }[table]

    def errors(self, rules):
        return "\n".join(R.check_feed(rules, *R.read_feed(self.Feed(), rules)))

    def test_rules_are_held_against_the_timetable(self):
        rules = sample()[0]
        self.assertEqual("999901: linia E-1 nie kończy na żadnym z tych przystanków", self.errors(rules))
        rules["terminus"][0]["layout"] = "10 | 20 | (30)"
        self.assertEqual("999901: linia (30) nie kończy na tej pętli", self.errors(rules))
        rules["terminus"][1]["stops"] = ["999905 Kościół 05"]
        rules["lane"][0]["lines"] = ["20"]
        rules["lane"][1]["to"] = "999902 Kościół 02"
        errors = self.errors(rules)
        self.assertIn("przystanek 999905 to w rozkładzie 'Dalej 05', a nie 'Kościół 05'", errors)
        self.assertIn("na 999905 Kościół 05 nie kończy", errors)
        self.assertIn("linia 20 nie jedzie między", errors)
        self.assertIn("żadna linia nie jedzie bezpośrednio", errors)


class DrawTest(unittest.TestCase):
    def test_golden(self):
        """The app's HintsTest parses the same file. UPDATE=1 python3 … rewrites it after a wanted change."""
        out = json.loads(json.dumps(render.build(*sample())))
        if os.environ.get("UPDATE"):
            with open(GOLDEN, "w", encoding="utf-8") as fh:
                json.dump(out, fh, ensure_ascii=False, indent=1)
        with open(GOLDEN, encoding="utf-8") as fh:
            self.assertEqual(json.load(fh), out)

    def test_only_colours_the_app_knows(self):
        for h in render.build(R.load())["hints"] + render.build(*sample())["hints"]:
            for i in flat(h.get("items", [])):
                for name in ("fill", "stroke", "color"):
                    if name in i:
                        self.assertIn(i[name], draw.COLORS)
        self.assertEqual(draw.COLORS, set(preview.LIGHT))
        self.assertEqual(draw.COLORS, set(preview.DARK))

    def test_preview_has_the_apps_colours(self):
        with open(os.path.join(R.HERE, "../app/src/main/java/pl/waw/oledzki/jmj/Hints.kt"), encoding="utf-8") as fh:
            kotlin = fh.read()
        for palette in (preview.LIGHT, preview.DARK):
            for name, color in palette.items():
                argb = color[1:] if len(color) == 9 else "FF" + color[1:]
                self.assertRegex(kotlin, re.compile(f'"{name}" to Color\\(0x{argb}\\)', re.I))

    def test_titles(self):
        def title(layout, line):
            return draw.place_title({"layout": layout}, line)
        self.assertEqual("193 staje pośrodku", title("wysepka | 174 | 193 | 138 | chodnik", "193"))
        self.assertEqual("138 staje po prawej", title("338 | 138 | peron", "138"))
        self.assertEqual("1 staje z przodu", title("1\n2", "1"))
        goclaw = "117 | 411 | 111 | peron | E-1 | 507 | peron | wolny | 509"
        self.assertEqual("509: prawa alejka, po prawej", title(goclaw, "509"))
        self.assertEqual("411: lewa alejka, pośrodku", title(goclaw, "411"))
        self.assertEqual("E-1: środkowa alejka, po lewej", title(goclaw, "E-1"))
        self.assertEqual("715: prawa alejka, po lewej", title("(193) | peron | 715/737 | 179 | peron", "715"))
        self.assertEqual("189: prawa alejka", title("172 | 131 | peron | 189", "189"))
        self.assertEqual("124: prawa alejka, z tyłu po prawej", title("(7) | peron | 220 | -\n(8) | peron | - | 124", "124"))

    def test_bracketed_lines_are_drawn_but_get_no_hint(self):
        rules = {"terminus": [{"stops": ["999901 Pętla 01"], "type": "park-positions", "layout": "(5/6) | peron | 7"}]}
        hint, = draw.hints(rules, lambda r: None)
        self.assertEqual(["7"], hint["lines"])
        self.assertTrue({"5", "6", "7"} <= {i.get("text") for i in hint["items"]})

    def test_along_goes_past_vertices_both_ways(self):
        pts = [[52.0, 21.0], [52.001, 21.0], [52.003, 21.0]]
        self.assertAlmostEqual(52.002, draw.along(pts, [52.0005, 21.0], 166.98)[0], 6)
        self.assertAlmostEqual(52.0, draw.along(pts, [52.0005, 21.0], -500)[0], 6)

    def test_lane_ways_join_whichever_way_they_are_mapped(self):
        ways = [{"id": 1, "pts": [[2, 0], [1, 0]]}, {"id": 2, "pts": [[3, 0], [2, 0]]}]
        self.assertEqual([[1, 0], [2, 0], [3, 0]], draw.lane_points({"lane": [1, 2]}, {"ways": ways}))

    def test_the_arrow_keeps_to_the_lane_when_the_timetables_path_leaves_it_early(self):
        lane = [[52.0, 21.0], [52.0018, 21.0], [52.002, 21.0002]]
        snapshot = {"ways": [{"id": 1, "kind": "road", "pts": lane}], "path": [[52.0, 21.0], [52.0005, 21.0002], [52.003, 21.0002]]}
        items = draw.lane_card({"lane": [1]}, snapshot, entering=False)[0][0]["items"]
        band, driven = (next(i["d"] for i in items if i.get("stroke") == c) for c in ("lane", "route"))
        self.assertTrue(driven.startswith(band), f"{driven} / {band}")

    def test_where_a_lane_leaves_the_tracks(self):
        track = {"id": 9, "kind": "tram", "pts": [[52.0, 21.0], [52.01, 21.0]]}
        lane = [[52.0, 21.0], [52.001, 21.0], [52.0015, 21.0002]]   # 111 m along the track, then off it
        at = draw.leaving_tracks(lane, {"ways": [track]})
        self.assertAlmostEqual(52.001, at[0], 3)
        self.assertLess(draw.metres(at, lane[1]), 12)
        self.assertEqual(lane[-1], draw.leaving_tracks(lane, {"ways": []}))


if __name__ == "__main__":
    unittest.main()
