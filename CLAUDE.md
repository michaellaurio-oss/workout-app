# CLAUDE.md: Workout Log

Michael's personal Android app for his home-gym workouts. He is the only user. It tells him which
body areas are due and, for each, which movements he hasn't done lately, and logs each workout.
Explain build and install steps plainly; he is not a day-to-day Android developer.

## What matters most

- **Next tab answers two questions:** which body areas to work today, and within each, which movements
  he hasn't done recently (never-logged first, then oldest). Keep that front and center.
- Areas (Chest, Back, Shoulders, Arms, Legs, Glutes & Hamstrings, Core, Conditioning, Mobility) each have a
  target "every N days" (`Area.target`) and **credits needed** (`Area.credits`, default 2, 0.5 steps, 0.5–10),
  both set on the **Areas tab** (`ui/AreasScreen.kt`). Catalog upgrades keep his values.
- A movement's `areas` list = main area first, then areas it also works. **Credits** (his rules, 2026-11-07):
  each movement logged on a day gives 1 credit to its main area and 0.5 to each area it also works (same
  movement twice in a day counts once; `MAIN_CREDIT`, `ALSO_CREDIT`, `Stats.creditsFor`). Credits **add up
  across days within the area's every-N-days period**; the day they reach the area's credits needed resets
  its clock. **Extra credits that day roll into the next period** (his call, 2026-12-15; `Walk.carry`), up to the credits
  needed minus 1 so the next period always needs a credit of its own; a missed period loses them. The period list shows
  them as "Extra from <day> +N". **Early finish = fixed rhythm**
  (his call, 2026-12-10; Dec 1–10 it started one day earlier): finishing early starts the next period on the old due date. A period can't be finished before it starts (his call,
  2026-12-16; daily sessions had stacked Mobility 24 days out): credits logged in that gap count toward it, up to the credits
  needed minus 1, so the due date is never more than the end of the next period. On time or late, it starts the day he finished
  (no catch-up). **Missing the due day doesn't move the schedule** (his call, 2026-12-01): the period rolls over on
  its due date (anchor += N), its credits (due day included) don't carry over, a rest day right after the due day rolls it too, and the miss shows red/yellow in the stoplight; the status label
  follows the days left (his call, 2026-12-12): **Due** on the deadline day (or never done), **Soon** the 2 days before,
  **Fresh** otherwise; there's no Overdue (a miss rolls over and shows in the stoplight). The bar follows `ratio`, while picking the Next cards uses `AreaStatus.pickRatio`, which after
  a missed period is the real days since he finished it, so a missed area keeps being suggested. Open credits count
  until the due day (`daysLeft = dueIn + 1`). Before the first finish, credits use a sliding N-day window. `walk` keeps each period's anchor; `AreaStatus.scheduled` (days since the anchor, negative
  after an early finish) drives `ratio` and `dueIn`; `days` stays the real days since he last finished it.
  Insights' on-track % uses the same anchors (`Stats.resetAnchors`). Same in `pwa/logic.js` (every-N-days mode). An old area-only day
  ("upper", `Session.areas`) is a full reset; a Log-tab area entry (`Session.extras`) is 1 credit. `AreaStatus.creditsShort` / `daysLeft` / `dueIn` feed the Next tab's
  "Need 1 more credit · due Thu (1 of 2 so far)" / "Need 2 credits · due tomorrow" (one wording either way, 2026-12-12) (`goalText`, `goalShort`
  in `logic/Format.kt`).
- Recommendation (`Stats.focus`): up to 3 strength areas at/over target and not worked in the last day,
  topped up to 2 with ones at >= 75% of target, plus Conditioning/Mobility when due. The cards (and the All areas
  list) are shown **soonest deadline first** (`Stats.byDeadline`: open credits' `daysLeft`, else `dueIn`; never done
  first; ties by ratio; one scale, 0 = today), his call 2026-11-25. Which areas are picked still goes by ratio, but any area
  whose deadline is today always gets a card too (past the cap, or worked yesterday; his call 2026-12-01). Cardio/mobility
  cards sort together with the strength ones. **At least 3 cards** (`MIN_CARDS`, his call 2026-12-16): when fewer are due,
  the soonest-due areas top it up, so the "everything is fresh" all-areas view only shows with fewer than 3 areas.
  When nothing is due, the Next tab shows every area instead (`Stats.allByRest`), **soonest deadline first** too (his
  call, 2026-12-15; it used to be longest since worked); same deadline: finished longest ago first. Web weekly mode
  has no deadlines, so it stays longest since worked.
- Each movement has `measures` (from `Measure.ALL`: sets, reps, weight, time, band, resistance, speed,
  incline); the Log tab shows only those fields. A logged movement has one or more lines (`SetGroup`;
  weight in lb, time stored in seconds) plus a free note. Time is typed in **minutes with decimals for
  Conditioning** movements and **whole seconds for everything else** (`Exercise.timeInMinutes` = main area Conditioning;
  his call, 2026-12-16; it used to include anything with speed/incline/resistance). Minutes show as "1.5", not "1:30"
  (`timeForField`); a pasted "1:30" still parses. Number pads only: digits for sets, reps and seconds; decimal pad for
  weight, speed, incline, resistance and minutes. Both apps.
  New picks are pre-filled with what he did last time.
- **Favorites** card at the top of Next (renamed from "Every session", his call 2026-12-06; the data field is still
  `Exercise.everySession`, so backups keep working): his routine; Asian squats is his warmup. Always shown whatever is due, and left out of the area cards. Set per movement on the Exercises
  tab ("Favorite"), or column F in the LIST tab.
  Catalog upgrades keep it on if either the list or his own setting has it on.
- `Exercise.pinned`: always first in its area's list (slam balls, his main cardio). `Exercise.months`: months it's
  offered (paddleboarding Jun–Sep); out of season it's left off Next and the Log search but stays in History and
  the Exercises tab. Both editable in the movement dialog, or columns G and H in the LIST tab.
- `Exercise.video`: instruction-video link; a ▶ button (`VideoButton` in `ui/Components.kt`) opens it on Next,
  in the Log card and on the Exercises tab. Editable in the movement dialog; kept from his data on upgrade if the
  list has none.
- **Move out** on each Next area card (`MoveOutButton`; his call, 2026-12-10, replacing Move down, which only hid an
  area): pick 1 / 2 / 3 days and that area's **current due date moves out that many days**, so areas that would all come
  due together can be spread out. Stored as `Area.pushes` (`Push(date, days)`); in `walk`, a push grows the period it
  was used in (`Walk.len`, `applyPush`; a missed period rolls over first; one used on a finish day goes to the next
  period; ignored before the first finish, when there's no due date and the button is hidden). Credits keep counting
  until the new date; after that period the normal every-N-days rhythm resumes. `AreaStatus.periodLen` / `movedOut`
  drive `dueIn`, `daysLeft` and `ratio`; the card shows "Moved out N days" + Undo (`undoMoveOut` drops the last push).
  `Area.restUntil` (old Move down) is kept in the file but ignored. Web: weekly mode has no Move out; the N-day port in
  logic.js handles `pushes` the same.
- Tapping an area card's **header** on Next (name, goal line) opens `AreaHistoryDialog` (`ui/PeriodDialog.kt`; his
  request, 2026-12-06, moved there from Insights the same day): this period and the 3 before it (`areaHistory` in
  Insights.kt, from `Stats.periods`, his real periods), each with dates, Done / Missed / So far and credits, and per
  day the movements that counted (+1 / +½) or an area-only log.
- Next tab's **All areas** list: tapping an area jumps to its card above (and expands it), or opens its card
  right under the row if it isn't one of the cards (`openArea` in `NextScreen`).
- Exercises tab has a **search** box (name or equipment); areas with no match are hidden while searching.
- **Rest day** button at the top of Next (`RestDayBar`): adds today to `AppData.restDays`. Rest days don't count
  on the schedule: `Stats.scheduleDay` (calendar day minus rest days up to it) drives days-since, the credit
  window and deadlines, so every clock pauses a day without losing a day. Anything logged on a rest day stays in
  History but gives no credits (and isn't a workout in Insights). After use the button hides for 3 days (the rest
  day + 2); on the rest day it shows "Rest day today" with Undo.
- **Area-only entries** (his call, 2026-12-10): the Log tab's area buttons are for a movement that isn't in his list
  (he doesn't want to add it): each tap adds the area to `Session.extras` = **1 credit** (like a main-area movement;
  repeats allowed, `logArea`). Old days from his spreadsheet ("upper"/"lower") stay in `Session.areas` = the area's
  full credits, so past periods don't change. History shows each as its own row ("Area only (1 credit)" / "Area only,
  whole workout (full credit)") with an ✕ (`deleteExtra` / `deleteArea`). `CatalogUpgrade` keeps extras on refreshed
  starter days. Web logic counts extras the same (from Android backups; the web app has no area buttons).
- **Log tab date** (`AppViewModel.logDate`): back to today after Save workout, after an area-only log, and whenever the
  day changes (`refreshToday`), even if he'd set an earlier day (2026-12-10: a Conditioning tap landed on Dec 7). The
  area-only buttons say which date they log to, in red when it isn't today.
- Deleting a movement only ever hides it (`Exercise.hidden`; 2026-11-27, both apps): old workouts keep its name, and
  **Deleted movements** at the bottom of the Exercises tab lists them with **Bring back** (`restoreExercise`; web
  `deletedCard`, hidden while searching). `CatalogUpgrade` keeps a movement he deleted hidden (`hidden = list || his`).

- **Insights tab** (`ui/InsightsScreen.kt`): this week / avg per week (last 8 full weeks; a day counts if it has movements or areas, or tag "workout" = old log day with no details) / streak (weeks in a
  row with 3+ workouts; injury weeks skipped), 17-week heatmap, a **Last 10 periods** stoplight (his request,
  2026-11-27; `Insights.stoplight`, `StoplightRow`): per area, 10 every-N-days periods plus the current one (outlined),
  green = all credits needed, yellow = half or more, red = less, gray = before his first finish of the area; squares are
  his real periods (`Stats.periodCredits`, 2026-12-06 code review): a period ends when he finishes it (early or on time)
  or on its due day if missed (`Walk.rollTo`), so every miss gets its own square,
  then for a 4 wk / 8 wk / All window: each area's
  % of days on track with its every-N-days target, best first (same credit rules as Next; injury days left out), most-done
  movements, and movements not done in 30+ days, most recent first (plus never-done). Tapping a movement there or in History opens
  `ProgressDialog`: heaviest weight per day (else most reps, else longest time) with the best marked, plus every day logged.

## Architecture

Single-activity Jetpack Compose app, no DI, no database library (same pattern as Slam Log).

- `MainActivity.kt`: bottom tabs (Next, Log, History, Insights, Exercises, Areas), snackbar, back goes to Next.
- `ui/AppViewModel.kt`: holds `AppData`, the workout being logged (`picked`, `logDate`, `logNote`),
  all edits, backup export/import.
- `data/Models.kt`: `Area`, `Exercise`, `SetGroup`, `Item`, `Session`, `AppData` with org.json (de)serialization.
  New fields need defaults and fallbacks so older files and backups keep loading.
- `data/Store.kt`: `workouts.json` in app storage; first launch starts from `assets/catalog.json` + `assets/history.json`.
- `data/CatalogUpgrade.kt`: applies a newer built-in exercise list to existing data, once per catalogVersion.
- `logic/Recommend.kt` (`Stats`; `resetDays` = every day an area counted as worked), `logic/Insights.kt`
  (Insights tab: weekly consistency + streak, heatmap, area on-schedule %, most done, not done in 30+ days,
  `progressFor` = per-movement chart data), `logic/Format.kt` (dates, "4×12 @ 40 lb").
- `ui/`: one file per tab plus `Components.kt`, `Theme.kt`.

## Starter data

- The exercise list's source is the **LIST tab of `exercise catalog.xlsx`** (his spreadsheet, on his PC,
  git-ignored), grouped by area in the app's order. Columns: A main area, B exercise, C tool, D also works,
  E measures, F every session (x), G always first (x), H season ("Jun-Sep", blank = all year), and a
  "Video" column (found by header) with an instruction-video link.
  Never write the spreadsheet while he has it open in Excel; stage it fresh, write via a uniquely named
  output file with `expectedMtimeMs`, and check the md5 on his PC afterwards (a stale copy once overwrote it).
- `app/src/main/assets/catalog.json` (committed): body areas and the exercise list, with `catalogVersion`
  `retired` and `merged` (old id -> the movement it was folded into; history moves over on upgrade).
  Movements he dropped that history uses are kept with `hidden: true`.
- `app/src/main/assets/history.json` (git-ignored, on his PC only): his past workouts. The repo is
  public, so his history, spreadsheets and the web data files (`web/sessions.json`, `web/seed.py`) never
  get committed. Builds made without history.json start with an empty log (`Store.starterJson`).
- Regenerate both with `python web/to_seed.py "exercise catalog.xlsx" app/src/main/assets` (needs openpyxl;
  also reads `web/catalog.json` for existing ids and `web/sessions.json`). **Bump `CATALOG_VERSION` in
  to_seed.py whenever the list changes**: on the next launch `CatalogUpgrade` updates phones that already
  have the app (list wins for names/areas/measures; his targets and in-app additions stay; untouched
  starter-history days are refreshed). A copy of the old data is saved as `workouts-before-catalog-N.json`. Data decisions about his history are in `CLAUDE.local.md` (not committed).
## iPhone web app (`pwa/`)

- For a friend on iPhone with **their own log**: a home-screen web app published by GitHub Pages
  (`.github/workflows/pages.yml`, deploys `pwa/` on every push to main) at michaellaurio-oss.github.io/workout-app.
- **Rule changes go in both apps**: `pwa/logic.js` is a straight port of `Recommend.kt` + `Format.kt` (credits,
  windows, rest days, move down, focus, goal text), plus the web-only weekly mode below. Screens: `pwa/app.js` (Next, Log, History, Insights, Exercises,
  Areas). Web Insights (`WL.Insights` in logic.js, `renderInsights`, 2026-11-27) is the Android tab in Sunday–Saturday
  weeks: this week / avg / streak, 17-week heatmap, a Last 10 weeks stoplight against `perWeek`, most done
  (4 wk / 8 wk / All), not done in 30+ days and never done; no on-schedule % (an every-N-days idea). Data in localStorage in the same JSON shape as `AppData`, so backups open in either app.
- **Goals are per week in the web app** (his call, 2026-11-16; the friend found "every N days" confusing):
  `Area.perWeek` credits per calendar week, **Sunday–Saturday** (`Stats(data, today, {weekly:true})` →
  `weekAreas`). Same credit rules (1 main, ½ also-works). Status labels Done / On track / To do / Behind
  (`WEEK_STATUS`); ratio = credits still needed per day left ÷ an even pace. No Rest day button in the web app.
  `perWeek` defaults from the N-day settings (2 every 4 days → 4), so Android backups load. The N-day code in
  `logic.js` stays the port of Recommend.kt. Weekly mode ignores `restDays` (kept in the data for Android) and
  counts an area-only log as the whole week's goal.
- Starting list: commercial-gym movements from `gym exercise list.xlsx` (git-ignored), built with
  `python pwa/build_catalog.py "gym exercise list.xlsx"` -> `pwa/catalog.json`. Bump its `CATALOG_VERSION` when the
  list changes. The web app's list version is **`webCatalogVersion`**, separate from the Android app's
  `catalogVersion` (2026-11-22 code review): 0 = a log restored from the Android app, which never gets the gym list;
  the Android app never applies its home list to data with `webCatalogVersion` > 0 (`AppData.webCatalogVersion`,
  `Store.upgrade`) and keeps the field. A list update (`upgrade` in `app.js`) adds new movements and refreshes
  built-in ones, except those marked `Exercise.edited` (any movement the user saved in the movement sheet, and their
  own new ones). Deleting a built-in movement only hides it, so an update can't bring it back.
- Unreadable saved data is kept as `workoutlog.data.unreadable-<time>` before starting fresh (with a notice).
  Video links must be http(s). The service worker is network-first but serves the saved copy after 3 s (and for
  the next 20 s, so a slow gym signal costs 3 s once).
- Includes 15 TRX (suspension strap) movements, equipment "TRX straps" (list version 3).
- Every gym movement has a YouTube form video (Video column of the gym list). Dead links: about once a week the app
  loads each video's thumbnail (`checkVideos` in `app.js`); a 120px-wide placeholder means the video is gone, and
  the ▶ button then opens a YouTube search for "<movement> proper form" instead.
- **Keep the friend's guide in sync (his standing request, 2026-11-20):** whenever the web app's behavior, screens or
  starting list change, update the claude.ai doc "Workout Log for iPhone: Getting Started"
  (claude.ai/artifact/7hNpqJUVWjdDW3BqgK3Jta) AND regenerate `Workout Log for iPhone Getting Started.docx` in the repo
  root on his PC (same text; built with pandoc from markdown). Same commit as the app change.
- Bump `VERSION` in `pwa/sw.js` when files change so phones pick up the new copy offline.

- `web/workout-app.html` is the earlier web version (published as a claude.ai artifact); the phone app replaces it.

## Build and install

Same portable toolchain as Slam Log (no Android Studio). Paths: `D:\Users\<username>\Android\jdk-17` and
`...\Android\sdk`; `local.properties` (not committed) points at the SDK.
- Double-click `install.bat` (builds `assembleDebug`, installs with `adb install -r`, keeps data).
- Signing: `app/debug.keystore` is the same key as Slam Log's. Never replace it, or updates need an
  uninstall, which deletes his log.
- Versions match Slam Log / Range Log so cached dependencies are reused: AGP 8.7.3, Kotlin 2.0.21,
  Compose BOM 2024.12.01, core-ktx 1.15.0, Gradle 8.11.1.

## Conventions

- **Today** comes from `AppViewModel.today`, never `LocalDate.now()` in screens: it's refreshed on resume and
  every minute (`refreshToday`), so an app left in memory overnight doesn't show or log yesterday. Screens key
  `Stats`/`Insights` on `(data, today)`.
- `Store.load`: only a file that can't be parsed is set aside; if applying a newer exercise list fails, his data is
  kept as is. Restore applies on the main thread. Backups open "wt", falling back to "w" for storage apps that
  don't support truncate.

- Data lives only on the phone; the Backup card on the Exercises tab saves/restores a JSON file.
- Don't uninstall the app to fix install problems: that deletes his history. Use `install -r`.
- Plain wording in the UI. Weights are pounds. Free-text fields (names, equipment, band, notes) start with a capital
  (`KeyboardCapitalization.Sentences`; web `autocapitalize`), search and link fields don't.
