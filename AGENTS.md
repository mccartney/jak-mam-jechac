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
