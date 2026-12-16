# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Grzegorz Olędzki
"""The cards as a web page: the same drawings the app gets, in its light and dark colours (HintColors in Hints.kt)."""

from html import escape
from itertools import count

from draw import WIDTH

LIGHT = {"route": "#6A1B9A", "onRoute": "#FFFFFF", "lane": "#F2A900", "road": "#C1C7CE",
         "ink": "#191C1E", "muted": "#71787E", "paper": "#F8F9FB", "glass": "#66C1C7CE"}
DARK = {"route": "#C27CFF", "onRoute": "#191C1E", "lane": "#F2A900", "road": "#41484F",
        "ink": "#E1E2E4", "muted": "#8B9198", "paper": "#111416", "glass": "#66C1C7CE"}


clip_ids = count()


def css(color, palette):
    c = palette.get(color, color)
    return f"#{c[3:]}{c[1:3]}" if len(c) == 9 else c   # Android's #AARRGGBB


def svg(items, palette):
    out = ""
    for i in items:
        if "clip" in i:
            clip = f"clip{next(clip_ids)}"
            out += f'<clipPath id="{clip}"><path d="{i["clip"]}"/></clipPath><g clip-path="url(#{clip})">{svg(i["items"], palette)}</g>'
        elif "text" in i:
            out += (f'<text x="{i["x"]}" y="{i["y"]}" font-size="{i["size"]}" fill="{css(i["color"], palette)}" text-anchor="middle"'
                    f' font-weight="{700 if i.get("bold") else 400}" transform="rotate({i.get("angle", 0)} {i["x"]} {i["y"]})">'
                    f'{escape(i["text"])}</text>')
        else:
            dash = f' stroke-dasharray="{" ".join(map(str, i["dash"]))}"' if "dash" in i else ""
            out += (f'<path d="{i["d"]}" fill="{css(i["fill"], palette) if "fill" in i else "none"}"'
                    f' stroke="{css(i["stroke"], palette) if "stroke" in i else "none"}" stroke-width="{i.get("width", 0)}"'
                    f' stroke-linecap="{"butt" if dash else "round"}" stroke-linejoin="round"{dash}/>')
    return out


def card(hint, palette, background):
    drawing = (f'<svg width="{WIDTH}" height="{hint["height"]}" viewBox="0 0 {WIDTH} {hint["height"]}">{svg(hint["items"], palette)}</svg>'
               if "items" in hint else "")
    return (f'<div class="card" style="background:{background};color:{palette["ink"]}">'
            f'<b>{escape(hint["title"])}</b>{drawing}</div>')


def page(hints, errors, names, reload=False):
    """[names] are the stops as the rules write them, by id."""
    rows = "".join(f"<li>{escape(e)}</li>" for e in errors)
    body = f'<ul class="errors">{rows}</ul>' if errors else ""
    shown = set()
    for h in hints:
        same = (h["title"], str(h.get("items")))   # one card at several stops
        if same in shown:
            continue
        shown.add(same)
        where = " → ".join(names[s] for s in (h.get("from"), h["to"]) if s)
        body += (f'<section><p>{escape(where)}{" · " + ", ".join(h["lines"]) if "lines" in h else ""}</p>'
                 f'{card(h, LIGHT, "#E6E8EA")}{card(h, DARK, "#272A2C")}</section>')
    return f"""<!doctype html><html lang="pl"><meta charset="utf-8"><title>Podpowiedzi</title>
{'<meta http-equiv="refresh" content="2">' if reload else ""}<style>
body{{font:14px Roboto,system-ui,sans-serif;margin:16px;background:#fff;color:#191C1E;display:flex;flex-wrap:wrap;gap:16px 24px}}
p{{margin:0 0 4px;color:#71787E}}.card{{display:inline-block;vertical-align:top;width:{WIDTH}px;padding:8px 12px 12px;margin-right:8px}}
.card b{{display:block;font-size:22px;line-height:28px;font-weight:700}}.card svg{{display:block;margin-top:8px;font-family:Roboto,system-ui,sans-serif}}
.errors{{width:100%;color:#BA1A1A;font-weight:600}}</style>{body}</html>"""
