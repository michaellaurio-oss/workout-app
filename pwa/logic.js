/*
 * Workout Log for the web: the rules. A straight port of the Android app's logic
 * (app/src/main/java/com/laurio/workoutlog/logic/Recommend.kt and Format.kt); keep the two in step.
 * Data has the same shape as the Android app's AppData, so backups move between the two.
 */
(function (root) {
  "use strict";

  const MAIN_CREDIT = 1.0;
  const ALSO_CREDIT = 0.5;
  const DEFAULT_CREDITS = 2.0;
  const MEASURES = ["sets", "reps", "weight", "time", "band", "resistance", "speed", "incline"];
  const DEFAULT_MEASURES = ["sets", "reps", "weight"];
  const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
  const WEEKDAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
  const STATUS = { FRESH: "Fresh", SOON: "Soon", DUE: "Due", OVERDUE: "Overdue" };
  /** Labels when goals are per calendar week (Sun-Sat). */
  const WEEK_STATUS = { FRESH: "Done", SOON: "On track", DUE: "To do", OVERDUE: "Behind" };

  // ---------- dates (always local calendar days, as "yyyy-mm-dd") ----------

  function pad(n) { return (n < 10 ? "0" : "") + n; }
  function todayStr(d) { d = d || new Date(); return d.getFullYear() + "-" + pad(d.getMonth() + 1) + "-" + pad(d.getDate()); }
  function epochDay(s) { const [y, m, d] = s.split("-").map(Number); return Math.round(Date.UTC(y, m - 1, d) / 86400000); }
  function fromEpoch(n) { const d = new Date(n * 86400000); return d.getUTCFullYear() + "-" + pad(d.getUTCMonth() + 1) + "-" + pad(d.getUTCDate()); }
  function addDays(s, n) { return fromEpoch(epochDay(s) + n); }
  function weekday(s) { return WEEKDAYS[new Date(epochDay(s) * 86400000).getUTCDay()]; }
  function monthOf(s) { return Number(s.split("-")[1]); }

  // ---------- data shape (same as the Android app; missing fields get defaults) ----------

  function normArea(a) {
    const credits = Number(a.credits);
    return {
      id: String(a.id), label: a.label || String(a.id), target: Number(a.target) || 4, kind: a.kind || "strength",
      credits: credits > 0 ? credits : DEFAULT_CREDITS, restUntil: a.restUntil || "",
      pushes: Array.isArray(a.pushes) ? a.pushes.filter((p) => p && p.date).map((p) => ({ date: String(p.date), days: Number(p.days) || 1 })) : [],
      perWeek: Number(a.perWeek) > 0 ? Number(a.perWeek) : defaultPerWeek(credits > 0 ? credits : DEFAULT_CREDITS, Number(a.target) || 4),
    };
  }
  /** Credits per week matching "N credits every T days" (2 every 4 days -> 4 a week). Web app only. */
  function defaultPerWeek(credits, target) { return Math.max(1, Math.round((credits * 7) / Math.max(1, target))); }
  function normExercise(e) {
    const measures = (e.measures || []).filter((m) => MEASURES.includes(m));
    return {
      id: String(e.id), name: e.name || String(e.id), areas: (e.areas || []).map(String), equip: e.equip || "",
      hidden: !!e.hidden, measures: measures.length ? measures : DEFAULT_MEASURES.slice(),
      everySession: !!e.everySession, pinned: !!e.pinned,
      months: (e.months || []).map(Number).filter((m) => m >= 1 && m <= 12), video: (e.video || "").trim(),
      edited: !!e.edited, // web app: they changed this built-in movement, so list updates leave its details alone
    };
  }
  function normGroup(g) {
    const out = {};
    for (const k of ["sets", "reps", "time"]) if (g[k] != null && g[k] !== "") out[k] = Math.round(Number(g[k]));
    for (const k of ["weight", "resistance", "speed", "incline"]) if (g[k] != null && g[k] !== "") out[k] = Number(g[k]);
    if (g.band) out.band = String(g.band);
    return out;
  }
  function normItem(i) { return { ex: String(i.ex), groups: (i.groups || []).map(normGroup), note: i.note || i.detail || "" }; }
  function normSession(s) {
    return { date: s.date, items: (s.items || []).map(normItem), areas: (s.areas || []).map(String), extras: (s.extras || []).map(String), raw: s.raw || "", tag: s.tag || "", note: s.note || "" };
  }
  /** Reads saved data or a backup (Android or web). Throws if it isn't Workout Log data. */
  function normData(o) {
    if (!o || !Array.isArray(o.areas) || !o.areas.length) throw new Error("No body areas in this file");
    // The web app's gym list has its own version number, separate from the Android app's home-gym list
    // (catalogVersion). 0 = a log from the Android app: the gym list is never merged into it. Web logs saved
    // before the split have no webCatalogVersion and are recognised by perWeek on their areas.
    const webVersion = o.webCatalogVersion != null ? Number(o.webCatalogVersion) || 0
      : o.areas.some((a) => a && a.perWeek != null) ? Number(o.catalogVersion) || 1 : 0;
    return {
      version: 1,
      catalogVersion: Number(o.catalogVersion) || 1,
      webCatalogVersion: webVersion,
      restDays: Array.from(new Set(o.restDays || [])).sort(),
      areas: o.areas.map(normArea),
      exercises: (o.exercises || []).map(normExercise),
      sessions: (o.sessions || []).map(normSession).sort((a, b) => (a.date < b.date ? 1 : -1)),
    };
  }

  function groupEmpty(g) {
    return g.sets == null && g.reps == null && g.weight == null && g.time == null && !g.band && g.resistance == null && g.speed == null && g.incline == null;
  }
  function inSeason(e, month) { return !e.months.length || e.months.includes(month); }
  function isResting(a, today) { return !!a.restUntil && a.restUntil >= today; }
  /** Cardio-type time is typed in minutes; holds and hangs in seconds. */
  function timeInMinutes(e) {
    return e.areas[0] === "conditioning" || e.measures.some((m) => m === "speed" || m === "incline" || m === "resistance");
  }

  // ---------- Stats: how due each area is, and what was done last ----------

  /**
   * [opts.weekly]: goals are "X credits per week" (Area.perWeek), counted Sunday through Saturday, instead of
   * the Android app's "credits every N days". The web app uses weekly; the N-day rules stay a port of Recommend.kt.
   */
  function Stats(data, today, opts) {
    this.data = data;
    this.weekly = !!(opts && opts.weekly);
    this.today = today || todayStr();
    this.exById = {};
    for (const e of data.exercises) this.exById[e.id] = e;
    this.lastEx = {};
    this.countEx = {};
    this.restEpochs = data.restDays.map(epochDay).filter((n) => !isNaN(n)).sort((a, b) => a - b);
    this.needed = {};
    // An area-only log ("upper") counts as a full set: the period's credits, or the whole week's goal.
    for (const a of data.areas) this.needed[a.id] = this.weekly ? a.perWeek : a.credits;
    this.byArea = {};

    const sessions = data.sessions.slice().sort((a, b) => (a.date < b.date ? -1 : 1));
    for (const s of sessions) {
      for (const item of s.items) {
        this.countEx[item.ex] = (this.countEx[item.ex] || 0) + 1;
        const prev = this.lastEx[item.ex];
        if (!prev || prev.date < s.date) this.lastEx[item.ex] = { date: s.date, groups: item.groups, note: item.note };
      }
      const day = epochDay(s.date);
      // Workouts logged on a rest day are kept in History but give no credits. Weekly goals have no rest
      // days (the web app has no Rest day button; ones from an Android backup are kept but ignored).
      if (!this.weekly && this.isRestDay(day)) continue;
      const credits = this.creditsFor(s);
      for (const a in credits) if (credits[a] > 0) (this.byArea[a] = this.byArea[a] || []).push([day, credits[a]]);
    }

    const todayE = epochDay(this.today);
    if (this.weekly) { this.weekAreas(todayE); return; }
    const todayS = this.scheduleDay(todayE);
    const isRest = this.isRestDay(todayE);
    this.restToday = isRest;
    this.areas = data.areas.map((a) => {
      const target = Math.max(1, a.target);
      const w = this.walk(a);
      // Moves out used after the last credit day (Android's Move out), then roll on to today (as walkToToday).
      for (const p of w.pending) if (p.date <= this.today) w.push(p);
      w.rollTo(todayS, isRest);
      const reset = w.resets.length ? w.resets[w.resets.length - 1] : null;
      let open = w.open;
      const anchor = w.anchor;
      const missed = w.missed;
      const len = anchor == null ? target : w.len;
      if (anchor == null) {
        // Never finished yet: a sliding every-N-days window.
        // On a rest day, credits whose last chance was the day before can't be completed any more.
        const cutoff = todayS - target + (isRest ? 1 : 0);
        while (open.length && this.scheduleDay(open[0][0]) <= cutoff) open.shift();
      }
      const days = reset == null ? null : todayS - this.scheduleDay(reset);
      const scheduled = anchor == null ? null : todayS - anchor;
      const partialCredits = open.reduce((t, x) => t + x[1], 0) + (w.carry || 0);
      // Open credits count until the period's due day (inclusive), so daysLeft = dueIn + 1.
      const partialDays = !open.length && !(w.carry > 0) ? null : scheduled != null ? scheduled - 1 : todayS - this.scheduleDay(open[0][0]);
      // After a missed period, status follows the real days since he finished it; the due date follows the schedule.
      // The label follows the deadline; after a miss, picking still uses the real days since he finished (as Recommend.kt).
      const ratio = scheduled == null ? 9 : scheduled / len;
      const pickRatio = missed && days != null ? days / target : ratio;
      // Label from the days left (as Recommend.kt, 2026-12-12): Due on the deadline day or never done, Soon the 2 days before.
      const dl = partialDays != null && partialCredits > 0 ? len - partialDays - 1 : scheduled == null ? null : len - scheduled;
      const status = dl == null || dl <= 0 ? "DUE" : dl <= 2 ? "SOON" : "FRESH";
      return {
        area: a, days, partialDays, partialCredits, ratio, pickRatio, status, restToday: isRest,
        creditsShort: Math.max(0, a.credits - partialCredits),
        daysLeft: partialDays == null ? null : len - partialDays,
        dueIn: scheduled == null ? null : len - scheduled, scheduled, periodLen: len, movedOut: len - target,
      };
    });
  }

  /** Per-week goals: credits since Sunday against Area.perWeek; days = days since the area last got a credit. */
  Stats.prototype.weekAreas = function (todayE) {
    const dow = new Date(todayE * 86400000).getUTCDay(); // 0 = Sunday
    const weekStart = todayE - dow;
    const daysLeft = 7 - dow; // today included; Saturday = 1
    this.restToday = this.isRestDay(todayE);
    this.weekEnd = fromEpoch(weekStart + 6);
    this.areas = this.data.areas.map((a) => {
      const list = (this.byArea[a.id] || []).filter((x) => x[0] <= todayE);
      const have = list.filter((x) => x[0] >= weekStart).reduce((t, x) => t + x[1], 0);
      const last = list.length ? list[list.length - 1][0] : null;
      const need = a.perWeek;
      const short = Math.max(0, need - have);
      // How hard the rest of the week is compared with an even pace: 1 = keeping pace from zero, 2 = twice that.
      const ratio = short <= 1e-9 ? 0 : (short / daysLeft) / (need / 7);
      const status = short <= 1e-9 ? "FRESH" : ratio >= 2 ? "OVERDUE" : ratio >= 1 ? "DUE" : "SOON";
      return { area: a, weekly: true, days: last == null ? null : todayE - last, have, need, short, daysLeft, ratio, status,
        partialCredits: have, creditsShort: short, partialDays: null, dueIn: null, restToday: this.restToday };
    });
  };

  Stats.prototype.isRestDay = function (e) { return bsearch(this.restEpochs, e) >= 0; };
  /** Day number on the schedule: the calendar day minus rest days up to and including it. */
  Stats.prototype.scheduleDay = function (e) {
    const i = bsearch(this.restEpochs, e);
    const upTo = i >= 0 ? i + 1 : -i - 1;
    return e - upTo;
  };
  /** Every day the area's credits reached its credits needed, and the credits still open after the last day. */
  Stats.prototype.walk = function (a) {
    const target = Math.max(1, a.target);
    const need = a.credits - 1e-9;
    const self = this;
    const w = { resets: [], anchors: [], open: [], anchor: null, missed: false, len: target, pending: [], carry: 0 };
    w.credits = () => w.open.reduce((t, x) => t + x[1], 0) + w.carry;
    // Missed the due day: the schedule rolls on; the missed period's credits (due day included) don't carry over.
    w.rollTo = function (dayS, restOnDue) {
      if (w.anchor == null) return;
      while (dayS > w.anchor + w.len || (restOnDue && dayS === w.anchor + w.len)) {
        w.anchor += w.len; w.len = target; w.open = []; w.carry = 0; w.missed = true;
      }
    };
    // Move out (as Recommend.kt): pushes the current period's due date out; ignored before the first finish.
    w.push = function (p) {
      if (w.anchor == null) return;
      w.rollTo(self.scheduleDay(epochDay(p.date)));
      w.len += p.days;
    };
    const pushes = (a.pushes || []).slice().sort((x, y) => (x.date < y.date ? -1 : x.date > y.date ? 1 : 0));
    for (const [day, credit] of this.byArea[a.id] || []) {
      const dayStr = fromEpoch(day);
      while (pushes.length && pushes[0].date < dayStr) w.push(pushes.shift());
      const dayS = this.scheduleDay(day);
      if (w.anchor == null) {
        // Before the first finish: credits add up within a sliding every-N-days window.
        while (w.open.length && this.scheduleDay(w.open[0][0]) <= dayS - target) w.open.shift();
      } else {
        w.rollTo(dayS);
      }
      w.open.push([day, credit]);
      // After an early finish the next period hasn't started: credits count toward it but can't finish it ahead of
      // time (as Recommend.kt, 2026-12-16), up to the credits needed minus 1.
      const notStarted = w.anchor != null && dayS < w.anchor;
      if (notStarted) {
        const over = w.credits() - Math.max(0, a.credits - MAIN_CREDIT);
        if (over > 0) { const last = w.open.pop(); if (last[1] - over > 1e-9) w.open.push([last[0], last[1] - over]); }
      }
      if (!notStarted && w.credits() >= need) {
        const total = w.credits();
        // Finished early: the next period starts on the old due date, a fixed rhythm (as Recommend.kt). On time or late: today.
        const due = w.anchor == null ? null : w.anchor + w.len;
        w.anchor = due != null && dayS < due ? due : dayS;
        w.len = target;
        w.resets.push(day); w.anchors.push(w.anchor); w.open = []; w.missed = false;
        // Extra credits roll into the next period, up to the credits needed minus 1 (as Recommend.kt, 2026-12-15).
        w.carry = Math.min(Math.max(0, total - a.credits), Math.max(0, a.credits - MAIN_CREDIT));
      }
    }
    w.pending = pushes;
    return w;
  };
  /** Credits per area for one day. The same movement logged twice that day counts once. */
  Stats.prototype.creditsFor = function (s) {
    const credits = {};
    for (const id of Array.from(new Set(s.items.map((i) => i.ex)))) {
      const e = this.exById[id];
      if (!e) continue;
      Array.from(new Set(e.areas)).forEach((a, i) => { credits[a] = (credits[a] || 0) + (i === 0 ? MAIN_CREDIT : ALSO_CREDIT); });
    }
    // Unlisted movement logged as just its area (Android, 2026-12-10): 1 credit each. Old "upper" days: full credits.
    for (const a of s.extras || []) credits[a] = (credits[a] || 0) + MAIN_CREDIT;
    for (const a of s.areas) credits[a] = Math.max(credits[a] || 0, this.needed[a] != null ? this.needed[a] : DEFAULT_CREDITS);
    return credits;
  };
  Stats.prototype.daysAgo = function (date) { return epochDay(this.today) - epochDay(date); };
  // The web app (weekly goals) has no Move down (his call, 2026-12-10), so an area moved down earlier isn't held back there.
  Stats.prototype.active = function () { return this.weekly ? this.areas : this.areas.filter((s) => !isResting(s.area, this.today)); };
  Stats.prototype.resting = function () {
    return this.weekly ? [] : this.areas.filter((s) => isResting(s.area, this.today)).sort((a, b) => (a.area.restUntil < b.area.restUntil ? -1 : 1));
  };
  /** Up to 3 strength areas due (not worked yesterday/today), topped up to 2 with ones coming due, plus cardio/mobility when due. */
  Stats.prototype.focus = function () {
    const rested = (s) => (s.days == null ? 99 : s.days) >= 2;
    const pr = (s) => (s.pickRatio != null ? s.pickRatio : s.ratio); // weekly mode has no pickRatio
    const longest = (a, b) => (b.days == null ? 1e9 : b.days) - (a.days == null ? 1e9 : a.days);
    const strength = this.active().filter((s) => s.area.kind === "strength")
      .sort((a, b) => pr(b) - pr(a) || (this.weekly ? longest(a, b) : 0));
    const picked = strength.filter((s) => pr(s) >= 1 && rested(s)).slice(0, 3);
    for (const s of strength) if (picked.length < 2 && !picked.includes(s) && pr(s) >= 0.75 && rested(s)) picked.push(s);
    const extras = this.active().filter((s) => s.area.kind !== "strength" && pr(s) >= 1)
      .sort((a, b) => pr(b) - pr(a) || (this.weekly ? longest(a, b) : 0));
    // Every N days (as Recommend.kt): the cards are shown soonest deadline first. Weekly goals all end Saturday,
    // so there the order stays most behind first.
    if (!this.weekly) {
      // Anything whose deadline is today always gets a card, even past the cap or worked yesterday.
      const today = this.active().filter((s) => deadlineDays(s) === 0 && !picked.includes(s) && !extras.includes(s));
      const chosen = picked.concat(extras, today);
      // At least 3 cards: top up with the ones coming due soonest (as Recommend.kt, 2026-12-16).
      const topUp = this.byDeadline(this.active().filter((s) => !chosen.includes(s))).slice(0, Math.max(0, 3 - chosen.length));
      return this.byDeadline(chosen.concat(topUp));
    }
    return picked.concat(extras);
  };
  /** Soonest deadline first (the day open credits run out, else days until due; never done first), then most overdue. */
  Stats.prototype.byDeadline = function (list) {
    return list.slice().sort((a, b) => deadlineDays(a) - deadlineDays(b) || b.ratio - a.ratio);
  };
  /** Days to the deadline a card shows: open credits' last day, else days until due; never done = most urgent. */
  function deadlineDays(s) {
    if (s.partialCredits > 0 && s.daysLeft != null) return s.daysLeft - 1; // 0 = today, same scale as dueIn
    return s.dueIn == null ? -Infinity : s.dueIn;
  }
  /** When nothing is due: every area, longest since worked first. */
  Stats.prototype.allByRest = function () {
    return this.active().sort((a, b) => {
      // Soonest deadline first, like the cards (as Recommend.kt, 2026-12-15); same deadline: finished longest ago first.
      const da = a.days == null ? Infinity : a.days, db = b.days == null ? Infinity : b.days;
      return deadlineDays(a) - deadlineDays(b) || db - da || b.ratio - a.ratio;
    });
  };
  Stats.prototype.everySession = function () {
    const m = monthOf(this.today);
    return this.data.exercises.filter((e) => !e.hidden && e.everySession && inSeason(e, m)).map((e) => ({ exercise: e, last: this.lastEx[e.id] || null }));
  };
  /** Movements whose main area is [areaId]: pinned first, then never-logged, then longest ago. */
  Stats.prototype.movements = function (areaId) {
    const m = monthOf(this.today);
    return this.data.exercises
      .filter((e) => !e.hidden && !e.everySession && e.areas[0] === areaId && inSeason(e, m))
      .map((e) => ({ exercise: e, last: this.lastEx[e.id] || null }))
      .sort((a, b) =>
        (b.exercise.pinned - a.exercise.pinned) ||
        ((a.last != null) - (b.last != null)) ||
        cmp(a.last ? a.last.date : "", b.last ? b.last.date : "") ||
        cmp(a.exercise.name.toLowerCase(), b.exercise.name.toLowerCase()));
  };

  function cmp(a, b) { return a < b ? -1 : a > b ? 1 : 0; }
  function bsearch(arr, x) {
    let lo = 0, hi = arr.length - 1;
    while (lo <= hi) {
      const mid = (lo + hi) >> 1;
      if (arr[mid] === x) return mid;
      if (arr[mid] < x) lo = mid + 1; else hi = mid - 1;
    }
    return -(lo + 1);
  }

  // ---------- Insights (web app: weeks run Sunday to Saturday, like the weekly goals) ----------

  const STREAK_MIN = 3;
  const STALE_DAYS = 30;
  function sundayOf(day) { return addDays(day, -new Date(epochDay(day) * 86400000).getUTCDay()); }

  /** The Insights tab, modeled on the Android app's (logic/Insights.kt) but in Sunday–Saturday weeks. */
  function Insights(data, today, stats) {
    this.data = data;
    this.today = today;
    this.stats = stats || new Stats(data, today, { weekly: true });
    this.byDate = {};
    for (const s of data.sessions) this.byDate[s.date] = s;
    this.firstDay = data.sessions.length ? data.sessions.reduce((m, s) => (s.date < m ? s.date : m), data.sessions[0].date) : null;
    this.thisSunday = sundayOf(today);
  }
  /** A day counts as a workout if it has movements or areas, or an old "workout" tag. */
  Insights.prototype.isWorkout = function (s) { return !!s && (s.items.length > 0 || s.areas.length > 0 || (s.extras || []).length > 0 || s.tag === "workout"); };
  Insights.prototype.isInjury = function (s) { return !!s && s.tag === "injury"; };
  /** One heatmap cell: kind workout / injury / rest / future, and level 1–3 by how many movements. */
  Insights.prototype.cell = function (date) {
    if (date > this.today) return { date, kind: "future", level: 0 };
    const s = this.byDate[date];
    if (this.isWorkout(s)) {
      const n = new Set(s.items.map((i) => i.ex)).size;
      return { date, kind: "workout", level: n === 0 ? 2 : n <= 2 ? 1 : n <= 5 ? 2 : 3 };
    }
    return { date, kind: this.isInjury(s) ? "injury" : "rest", level: 0 };
  };
  /** The last [count] weeks, oldest first, each Sunday to Saturday, ending with this week. */
  Insights.prototype.weeks = function (count) {
    const out = [];
    for (let w = count - 1; w >= 0; w--) {
      const sun = addDays(this.thisSunday, -7 * w);
      out.push([0, 1, 2, 3, 4, 5, 6].map((d) => this.cell(addDays(sun, d))));
    }
    return out;
  };
  Insights.prototype.workoutsInWeek = function (sun) {
    let n = 0;
    for (let d = 0; d < 7; d++) if (this.isWorkout(this.byDate[addDays(sun, d)])) n++;
    return n;
  };
  Insights.prototype.injuryInWeek = function (sun) {
    for (let d = 0; d < 7; d++) if (this.isInjury(this.byDate[addDays(sun, d)])) return true;
    return false;
  };
  Insights.prototype.thisWeek = function () { return this.workoutsInWeek(this.thisSunday); };
  /** Average workouts per full week over the last [weeks] weeks (not this one), or null if none yet. */
  Insights.prototype.avgPerWeek = function (weeks) {
    weeks = weeks || 8;
    if (!this.firstDay) return null;
    const first = sundayOf(this.firstDay);
    const suns = [];
    for (let w = 1; w <= weeks; w++) { const sun = addDays(this.thisSunday, -7 * w); if (sun >= first) suns.push(sun); }
    if (!suns.length) return null;
    return suns.reduce((t, sun) => t + this.workoutsInWeek(sun), 0) / suns.length;
  };
  /** Weeks in a row with [min]+ workouts. This week counts once it gets there; injury weeks are skipped. */
  Insights.prototype.streak = function (min) {
    min = min || STREAK_MIN;
    if (!this.firstDay) return 0;
    const first = sundayOf(this.firstDay);
    let n = this.workoutsInWeek(this.thisSunday) >= min ? 1 : 0;
    for (let sun = addDays(this.thisSunday, -7); sun >= first; sun = addDays(sun, -7)) {
      if (this.workoutsInWeek(sun) >= min) n++;
      else if (!this.injuryInWeek(sun)) break;
    }
    return n;
  };
  /**
   * Stoplight: each area's last [count] weeks plus this week. fraction = credits that week ÷ the area's weekly
   * goal (null = the week ended before the log starts). Same credits as the Next tab.
   */
  Insights.prototype.stoplight = function (count) {
    count = count || 10;
    const firstSun = this.firstDay ? epochDay(sundayOf(this.firstDay)) : epochDay(this.thisSunday);
    const thisSun = epochDay(this.thisSunday);
    return this.data.areas.map((a) => {
      const credits = this.stats.byArea[a.id] || [];
      const need = Math.max(0.5, a.perWeek);
      const periods = [];
      for (let k = count; k >= 0; k--) {
        const from = thisSun - 7 * k;
        const earned = credits.filter((x) => x[0] >= from && x[0] < from + 7).reduce((t, x) => t + x[1], 0);
        periods.push({ fraction: from < firstSun ? null : earned / need, current: k === 0, week: fromEpoch(from) });
      }
      return { area: a, periods };
    });
  };
  /** First day of a window of [days] days ending today (null days = since the first log). */
  Insights.prototype.windowStart = function (days) {
    if (!this.firstDay) return null;
    if (days == null) return this.firstDay;
    const start = addDays(this.today, -(days - 1));
    return start < this.firstDay ? this.firstDay : start;
  };
  /** Movements done on the most days in the window (every-session routine left out). */
  Insights.prototype.mostDone = function (days, limit) {
    const start = this.windowStart(days);
    if (!start) return [];
    const counts = {};
    for (const s of this.data.sessions) {
      if (s.date < start || s.date > this.today) continue;
      for (const id of new Set(s.items.map((i) => i.ex))) counts[id] = (counts[id] || 0) + 1;
    }
    return Object.keys(counts).map((id) => ({ exercise: this.stats.exById[id], days: counts[id] }))
      .filter((m) => m.exercise && !m.exercise.everySession)
      .sort((a, b) => b.days - a.days || cmp(a.exercise.name.toLowerCase(), b.exercise.name.toLowerCase()))
      .slice(0, limit || 8);
  };
  Insights.prototype.offered = function (e) { return !e.hidden && !e.everySession && inSeason(e, monthOf(this.today)); };
  /** Movements done before but not in the last [days] days, most recent first. */
  Insights.prototype.stale = function (days) {
    days = days || STALE_DAYS;
    return this.data.exercises.filter((e) => this.offered(e) && this.stats.lastEx[e.id])
      .map((e) => ({ exercise: e, daysAgo: this.stats.daysAgo(this.stats.lastEx[e.id].date) }))
      .filter((m) => m.daysAgo >= days).sort((a, b) => a.daysAgo - b.daysAgo);
  };
  /** Movements on the list never logged, by area then name. */
  Insights.prototype.neverDone = function () {
    const order = {};
    this.data.areas.forEach((a, i) => (order[a.id] = i));
    return this.data.exercises.filter((e) => this.offered(e) && !this.stats.lastEx[e.id])
      .sort((a, b) => ((order[a.areas[0]] ?? 99) - (order[b.areas[0]] ?? 99)) || cmp(a.name.toLowerCase(), b.name.toLowerCase()));
  };

  // ---------- formatting ----------

  function num(d) { return Number.isInteger(d) ? String(d) : String(Math.round(d * 100) / 100); }
  function prettyDate(s, today) {
    const [y, m, d] = s.split("-").map(Number);
    const base = weekday(s) + ", " + MONTHS[m - 1] + " " + d;
    return y === Number((today || todayStr()).slice(0, 4)) ? base : base + ", " + y;
  }
  function ago(days) { return days <= 0 ? "today" : days === 1 ? "yesterday" : days + " days ago"; }
  function formatTime(sec) {
    if (sec < 60) return sec + "s";
    if (sec % 60 === 0) return sec / 60 + " min";
    return Math.floor(sec / 60) + ":" + pad(sec % 60);
  }
  function parseTime(text, minutes) {
    const t = String(text).trim().replace(",", ".");
    if (!t) return null;
    if (t.includes(":")) {
      const [m, s] = t.split(":");
      const mm = parseInt(m, 10) || 0, ss = parseInt(s, 10);
      return isNaN(ss) ? null : mm * 60 + ss;
    }
    const n = Number(t);
    if (isNaN(n)) return null;
    return minutes ? Math.round(n * 60) : Math.round(n);
  }
  function timeForField(sec, minutes) {
    if (!minutes) return String(sec);
    return sec % 60 === 0 ? String(sec / 60) : Math.floor(sec / 60) + ":" + pad(sec % 60);
  }
  function formatMonths(months) {
    const set = new Set(months.filter((m) => m >= 1 && m <= 12));
    if (!set.size || set.size === 12) return "";
    const starts = [];
    for (let m = 1; m <= 12; m++) if (set.has(m) && !set.has(((m + 10) % 12) + 1)) starts.push(m);
    return starts.map((start) => {
      let end = start;
      while (set.has((end % 12) + 1) && (end % 12) + 1 !== start) end = (end % 12) + 1;
      return end === start ? MONTHS[start - 1] : MONTHS[start - 1] + "–" + MONTHS[end - 1];
    }).join(", ");
  }
  function formatGroup(g) {
    const sr = g.sets != null && g.reps != null ? g.sets + "×" + g.reps : g.sets != null ? g.sets + " sets" : g.reps != null ? g.reps + " reps" : "";
    const head = [sr, g.weight != null ? "@ " + num(g.weight) + " lb" : ""].filter(Boolean).join(" ");
    return [
      head || null,
      g.speed != null ? num(g.speed) + " mph" : null,
      g.incline != null ? num(g.incline) + "% incline" : null,
      g.time != null ? formatTime(g.time) : null,
      g.resistance != null ? "level " + num(g.resistance) : null,
      g.band ? "band: " + g.band : null,
    ].filter(Boolean).join(" · ");
  }
  function formatDetail(groups, note) {
    return [groups.filter((g) => !groupEmpty(g)).map(formatGroup).join(", "), (note || "").trim()].filter(Boolean).join(" · ");
  }
  function deadline(left, today) {
    const offset = left - 1;
    if (offset === 0) return "today";
    if (offset === 1) return "tomorrow";
    return "by " + weekday(addDays(today, offset));
  }
  function creditWord(c) { return num(c) + " credit" + (c === 1 ? "" : "s"); }
  function weekBy(left) { return left <= 1 ? "today" : left === 2 ? "tomorrow" : "by Sat"; }
  function goalText(s, today) {
    if (s.weekly) {
      if (s.short <= 1e-9) return "Done for the week (" + num(s.have) + " of " + num(s.need) + " credits)";
      return "Need " + creditWord(s.short).replace(" credit", s.have > 0 ? " more credit" : " credit") + " " + weekBy(s.daysLeft) +
        " (" + num(s.have) + " of " + num(s.need) + " this week)";
    }
    // One wording with or without credits so far (as Format.kt, 2026-12-12).
    const dl = deadlineIn(s);
    if (dl == null) return "Need " + creditWord(s.area.credits) + " · never done";
    if (s.partialCredits > 0) {
      return "Need " + creditWord(s.creditsShort).replace(" credit", " more credit") + " · due " + dayWord(dl, today) +
        " (" + num(s.partialCredits) + " of " + num(s.area.credits) + " so far)";
    }
    return "Need " + creditWord(s.area.credits) + " · due " + dayWord(dl, today);
  }
  function deadlineIn(s) { return s.daysLeft != null && s.partialCredits > 0 ? s.daysLeft - 1 : s.dueIn; }
  function dayWord(dl, today) {
    if (dl <= 0) return "today";
    if (dl === 1) return "tomorrow";
    if (dl < 7) return ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"][new Date((epochDay(today) + dl) * 86400000).getUTCDay()];
    return "in " + dl + " days";
  }
  function goalShort(s, today) {
    if (s.weekly) return s.short <= 1e-9 ? "done" : num(s.short) + " short · " + (s.daysLeft <= 1 ? "today" : s.daysLeft + " d left");
    const short = s.partialCredits > 0 ? s.creditsShort : s.area.credits;
    const dl = deadlineIn(s);
    return num(short) + " short · " + (dl == null ? "never" : dayWord(dl, today));
  }
  function whyText(s) {
    if (s.weekly) return [s.days == null ? "not worked yet" : "last worked " + ago(s.days), "goal " + creditWord(s.need) + " a week, Sun–Sat"].join(" · ");
    return [s.days == null ? "no full session yet" : "full session " + ago(s.days), "target every " + s.area.target + " days"].join(" · ");
  }
  function measureLabel(m, minutes) {
    return { sets: "Sets", reps: "Reps", weight: "Weight (lb)", time: minutes ? "Min" : "Sec", band: "Band", resistance: "Level", speed: "Speed (mph)", incline: "Incline (%)" }[m] || m;
  }
  function measureName(m) {
    return { sets: "Sets", reps: "Reps", weight: "Weight", time: "Time", band: "Band", resistance: "Resistance", speed: "Speed", incline: "Incline" }[m] || m;
  }

  const api = {
    MAIN_CREDIT, ALSO_CREDIT, DEFAULT_CREDITS, MEASURES, DEFAULT_MEASURES, MONTHS, STATUS, WEEK_STATUS, defaultPerWeek,
    todayStr, epochDay, addDays, weekday, monthOf, normData, normExercise, groupEmpty, inSeason, isResting, timeInMinutes,
    Stats, Insights, STREAK_MIN, STALE_DAYS, sundayOf, prettyDate, ago, formatTime, parseTime, timeForField, formatMonths, formatGroup, formatDetail, goalText, goalShort, whyText,
    measureLabel, measureName, num,
  };
  root.WL = api;
  if (typeof module !== "undefined" && module.exports) module.exports = api;
})(typeof window !== "undefined" ? window : globalThis);
