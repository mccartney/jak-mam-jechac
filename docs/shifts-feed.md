# Shift feed (zmiany A/B/C) — spec

The app ("Jak mam jechać") wants to split a brigade's day into driver shifts (A/B/C) for the
duty summary and the shift picker. ZTM's GTFS has no shifts; MZA's per-depot RJ files
(scraped into the private repo `mccartney/git-scraping`, `wyprawki/`) do.

Two parts:

1. **git-scraping** (the separate task): turn the RJ files into small JSON files and commit them
   to its own repo. GitHub only — no AWS, no new secrets.
2. **jak-mam-jechac**: a workflow that reads those files and publishes them to the app's S3 bucket
   with the AWS role it already has.

Matching shifts to trips happens in the app, not in either workflow.

## Why not GTFS or `build-data`

Tomorrow's RJ appears around 15:00 local, at irregular times. The GTFS fork builds 23:30 UTC and
`build-data` 03:00 UTC, so going through either would deliver tomorrow's shifts only on the day
itself — too late for checking the duty the evening before.

---

## Part 1 — git-scraping: generate and commit `_shifts/`

Done in git-scraping 631ef34 (`build-shifts.py`, step in `sync-wyprawki.yml`).

A new step in `sync-wyprawki.yml`, after the conversion and before the commit, writes
`wyprawki/_shifts/` (the existing commit step then picks it up). The generator lives in
git-scraping next to `convert-rj.py`, so no RJ excerpts end up in the public repo.

### Input

- **Use the dated RJ files only**, e.g. `Woronicza/RJ-07.12.2026.txt`, `Kleszczowa/07.12-RJ.txt`,
  `Stalowa/7_12_2026RJ.txt`, `Płochocińska/RJ-07.12.2026.R6.txt`, `Ostrobramska/RJ-POWSZEDNI-10.txt`
  (the last is named by type, not date). Take the date and type from the header line
  `Rozkład jazdy na dzień: 07-12-2026, w rozkładzie: Powszedni`, never from the file name.
- **Do not use `_timetables/`**: `R*-Powszedni` is overwritten by the latest weekday RJ, so it
  carries Mon–Thu shifts on a Friday (≈60 mismatches on 04.12.2026) and vice versa.
- The daily wyprawka files aren't needed. Checked 04–07.12.2026, all 5 depots: every daily entry
  matches the same-date RJ. Its "Zmiana B" section lists the *next relief*, which for a spięta B
  is the C start, so it's not a source of B times.
- Depots: Woronicza = R7, Kleszczowa = R11, Ostrobramska = R10, Stalowa = R13, Płochocińska = R14.

### Parsing rules

Row: `107/3A   K   107/3A   04:21-12:21  08:00  111,366 km  | …  [| SŁUŻBA SPIĘTA <id>]`

- Key = `line/brigade` without the shift letter (`107/3`, `107/010`, `209/572`, `N44/1`), as
  printed (`010` stays `010`).
- Shift letter = trailing `A`/`B`/`C`. Some rows have `[` instead of the letter
  (`128/300[`, `525/319[` — a `convert-rj.py` glitch, ideally fixed there). If the letter is
  missing or `[`, assign `A`, `B`, `C` by start time within that key.
- Single-piece brigades (`189/017`: no letter, one row) → one shift `A`.
- `from` is the **departure** time that starts the shift (and ends the previous one), so shifts
  can start mid-trip.
- Times are GTFS-style on the RJ's service day, counting on past midnight:
  - `to` earlier than `from` → add 24 h (`14:22-00:10` → `"to": "24:10"`,
    `N44/1 22:26-05:19` → `"to": "29:19"`).
  - A shift whose `from` is earlier than 03:00 (a night piece starting after midnight) → add 24 h
    to both.
  This matches the app, which appends a night duty's next-morning legs as `28:44` etc.
- Ignore reserves (`REZ/…`), km, hours, places, `całk.`, the vehicle-type column.
- Spięta: the app does not join the two pieces (the driver starts a new session after the gap),
  so the coupling id is not output.
- Multi-line brigades (number ≥ 100, e.g. `331/742`): output them under whatever line the RJ
  prints. The app matches numbers ≥ 100 by number alone, since they are unique per service day.
- Merge all depots into one file. Drop identical duplicates; if the same key has conflicting rows
  across depots, keep the first and log a warning.

### Day type

`dayType` ∈ `PcS` / `PtS` / `SbS` / `NdS` (the GTFS service suffixes the app already uses):

| `w rozkładzie:` | weekday | dayType |
|---|---|---|
| Powszedni | Mon–Thu | `PcS` |
| Powszedni | Fri | `PtS` |
| Sobota | any | `SbS` |
| Świąteczny | any | `NdS` |

Any other value: write the dated file with `"dayType": null`, log it, and leave it out of the
likely files.

### Output

- `wyprawki/_shifts/<YYYY-MM-DD>.json`: real shifts for that date, from whichever depots have
  an RJ for it so far (rewritten as more depots appear). Old dates stay; the repo is the archive.
- `wyprawki/_shifts/likely-<dayType>.json`: for each depot, its newest dated file of that
  dayType, merged. The app uses it for dates without a dated file yet, checks the times against
  the GTFS trips, and drops shifts that don't line up.

```json
{
  "date": "2026-12-07",
  "dayType": "PcS",
  "depots": { "R7": "2026-12-07", "R10": "2026-12-07", "R11": "2026-12-07", "R13": "2026-12-07", "R14": "2026-12-07" },
  "brigades": {
    "107/3": [{ "s": "A", "from": "04:21", "to": "12:21" }, { "s": "B", "from": "12:21", "to": "22:20" }],
    "108/4": [{ "s": "A", "from": "04:32", "to": "12:11" }, { "s": "B", "from": "12:11", "to": "16:12" },
              { "s": "C", "from": "16:12", "to": "25:24" }],
    "189/017": [{ "s": "A", "from": "04:03", "to": "10:39" }]
  }
}
```

`depots` maps each depot to the date its data comes from. In a dated file the dates are all the
same. In a likely file they can differ, so the app can say how old the guess is. `date` is absent
in likely files. Plain JSON, keys sorted, stable formatting, so unchanged input gives
byte-identical output and no commit.

### Acceptance

- For 04–07.12.2026 the generated dated files reproduce every RJ row (excluding `REZ`).
- `likely-PtS.json` built on 07.12 holds the 04.12 (Friday) shifts, not Monday's.
- Re-running on unchanged input changes no file.

---

## Part 2 — jak-mam-jechac: publish to S3

- Workflow `.github/workflows/publish-shifts.yml` on `main`. Cron 45 min after each
  git-scraping sync (`45 4,12,16 * * *` UTC), plus `workflow_dispatch`.
- Checks out `mccartney/git-scraping` (sparse: `wyprawki/_shifts/` only) with a read-only
  credential stored here as the secret `GIT_SCRAPING_TOKEN`: a fine-grained token with
  Contents: read on that one repo. Only `_shifts/` is published; git-scraping's
  `_shifts-depots/` is its own state for building the likely files.
- `gzip -n` each file, then `aws s3 sync` to `s3://jak-mam-jechac-data/shifts/` with
  `Content-Type: application/json`, `Content-Encoding: gzip`, `Cache-Control: public, max-age=600`.
  No `--delete`. Unchanged bytes keep S3 ETags stable, and the app revalidates with them.
  Published as `shifts/<YYYY-MM-DD>.json` and `shifts/likely-<dayType>.json`.
- AWS: the existing OIDC role `jak-mam-jechac-ci-deploy` already trusts `main` of this repo, so
  no Terraform change.
- **This repo's Actions logs are public**: the job only copies files and never prints their
  contents.
- `build-data.yml` syncs the bucket with `--delete`: add `--exclude "shifts/*"`, or it wipes the
  prefix every night.

Worst-case delay: the RJ lands in the 16:00 UTC sync and is on S3 at about 16:45 UTC. If that
ever matters, git-scraping can trigger this workflow with `repository_dispatch` (needs a token
there too), so that's left out for now.

## Out of scope

Matching shifts to trips, the shift picker and summary UI, holidays/special days beyond the table
above, depots and operators not in the scrape (the app falls back to "Całość").
