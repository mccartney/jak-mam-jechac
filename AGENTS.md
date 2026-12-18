# Agent instructions

## Pull requests

Body is two one-liners, nothing else (no mechanics, edge cases or test notes — a whole change gets one line, even one with several parts):

```
**What**: The run's line and stops on the map are violet instead of red.
**Why**: Red reads as an alert, and red-vs-green is the pair colour-blind drivers confuse.
```

Title: a short plain sentence describing the change.

### Screenshot (only if the change is visible in the app)

1. Take it from the phone (`adb exec-out screencap -p > shot.png`), after checking the installed debug build is yours.
2. Crop it to the part that shows the change — no status bar, nav bar or unrelated screen area, e.g. `convert shot.png -crop WxH+X+Y +repage out.png`.
3. Open the PR first so its number is known, then commit the image as `pr<N>-<slug>.png` to the `pr-screenshots` branch (use a temporary worktree, don't switch the current checkout) and push it.
4. Append it to the body, pinned to that commit:

```
<img src="https://raw.githubusercontent.com/mccartney/jak-mam-jechac/<sha>/pr<N>-<slug>.png" alt="…" width="500">
```

## Version announcements ("what's new")

The welcome screen in `Welcome.kt` doubles as the announcement. Each install stores the highest `WELCOME_VERSION` it dismissed:
new installs (0) get the full `WelcomeScreen`, installs that saw an older version get only `NewsScreen`, once.

1. Bump `WELCOME_VERSION` and rewrite `NewsScreen`'s badge, title and subtitle (`news_*` strings) for the new feature.
   Ask whether the previous news should stay in `WelcomeScreen`.
2. Show the feature with the app's own composables and real data bundled in `res/raw` (e.g. `welcome_hints.json`, cut from
   `hints/render.py` output), not PNG screenshots: they follow light/dark, stay sharp and match the app.
3. It must fit on one screen with no scrolling, even on the smallest phones in Play Console's installs: Huawei P20 (360×748dp)
   and Galaxy S23 (360×780dp). Pictures shrink to fit (`Shrunk`). Keep the text short: a one-line headline, one-line captions.
4. Polish copy: plain and specific, say what appears and where ("Karta z podpowiedziami w nieoczywistych miejscach – bus-pasy,
   niektóre pętle"). No slogans: "Tam, gdzie sama mapa nie wystarcza…" was rejected. The user approves the wording.
5. To see it on the phone, mark the old version as seen and restart:
   `adb shell "run-as pl.waw.oledzki.jmj.debug sh -c 'echo \"<map><int name=\\\"seenVersion\\\" value=\\\"1\\\" /></map>\" > shared_prefs/welcome.xml'"`
   (use the version before your bump). Delete the file to see the full welcome screen.
6. Other phone sizes: `adb shell wm size 1080x2244 && adb shell wm density 480` (P20; `1080x2340` for the S23). The phone is the
   user's own, so first save `wm size`, `wm density` and `settings get system font_scale` (theirs is 0.85, not the default 1.0)
   and put those exact values back afterwards. "reset" means the system default, not theirs.
7. The version name comes from the latest `vX.Y.Z` tag, so the release number is set by tagging after the merge.
