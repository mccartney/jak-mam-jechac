# hints

Cards shown on the map near certain stops: where each line stands at a terminus, where to enter or leave a bus lane.
Rules are in `rules.toml`. Merged to `main`, they reach installed apps within about an hour, with no app release.

1. Edit `rules.toml`. Stops are written with their name (`"326771 Bokserska 71"`) so a wrong id gets caught.
2. `python3 hints/render.py --watch` and open the printed preview: it shows every card as the app draws it, and any mistakes.
3. With `lane`: `python3 hints/snapshot.py --feed warsaw.zip` saves the roads from OSM (way ids: openstreetmap.org → "?" tool).
4. Open a PR. CI runs `python3 -m unittest discover hints/tests` and checks the stops and lines against the current timetable.

**Terminus** (`stops`): for trips that end there, in the last 500 m. `type = "park-positions"` draws `layout`, seen from the cab, top row in front:
line numbers (`715/737` share a place, `(193)` is only drawn, with no hint), `wolny`, `-` for nothing, or a lowercase label (`peron`).
Labels between places split them into alleys, which the text names: "715: prawa alejka, po lewej". `type = "text"`: just `text`.
**Lane** (`from`, `to`): between two consecutive stops, for all lines or only `lines`. `type = "enter"` or `"leave"` draws where the `lane` (OSM ways)
starts or ends, `"text"` is just `text`.

A new type is a function in `draw.py` (`DRAWINGS`) and its checks in `rules.py`: the app only knows paths and texts, so installed versions draw it too.
