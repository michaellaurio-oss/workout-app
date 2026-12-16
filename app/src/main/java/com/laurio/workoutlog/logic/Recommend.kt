package com.laurio.workoutlog.logic

import com.laurio.workoutlog.data.AppData
import com.laurio.workoutlog.data.Area
import com.laurio.workoutlog.data.Exercise
import com.laurio.workoutlog.data.Push
import com.laurio.workoutlog.data.SetGroup
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class Status(val label: String) { FRESH("Fresh"), SOON("Soon"), DUE("Due"), OVERDUE("Overdue") }

data class LastDone(val date: String, val groups: List<SetGroup>, val note: String)

/**
 * How due an area is. Each movement counts 1 credit for its main area and 0.5 for each area it also
 * works; an area-only log ("upper") counts as a full reset. Credits add up across days within the
 * area's every-N-days period ([Area.target]); the day they reach [Area.credits] resets the area, and
 * counting starts over from zero after it (so the same credits never count twice).
 * [days] = days since the last reset (null = never). [partialCredits] = credits collected since then
 * that are still inside the period as of today; [partialDays] = days since the oldest of those.
 * Schedule (his calls, 2026-12-01): finishing before the due day starts the next period the day before it;
 * finishing on the due day starts it that day. Missing the due day doesn't move the schedule: the period rolls
 * over on its due date and its credits don't carry over (the miss shows in Insights' stoplight). [scheduled] = days since that anchor (negative after an early finish);
 * it drives [ratio] and [dueIn], while [days] stays the real days since he last finished the area.
 */
data class AreaStatus(
    val area: Area,
    val days: Int?,
    val partialDays: Int?,
    val partialCredits: Double,
    val ratio: Double,
    val status: Status,
    /** Today is a rest day: it doesn't count, so deadlines move out a day. */
    val restToday: Boolean = false,
    val scheduled: Int? = days,
    /** How due it is for picking the Next cards: [ratio], except after a missed period it's the real days since he
     *  finished it, so a missed area keeps being suggested. The label and bar use [ratio] (the deadline). */
    val pickRatio: Double = ratio,
    /** Days in the current period: the target plus any Move out used in it. */
    val periodLen: Int = area.target.coerceAtLeast(1),
) {
    /** Days the current period was moved out (Move out), 0 = none. */
    val movedOut: Int get() = periodLen - area.target.coerceAtLeast(1)

    /** Credits still missing for the next reset. */
    val creditsShort: Double get() = (area.credits - partialCredits).coerceAtLeast(0.0)

    /** Days left (today included) to add the missing credits before the oldest open credit drops out. */
    val daysLeft: Int? get() = partialDays?.let { periodLen - it }

    /** Days until the area is due (0 = today, negative = overdue); null = never done. */
    val dueIn: Int? get() = scheduled?.let { periodLen - it }
}

data class Movement(val exercise: Exercise, val last: LastDone?)

const val MAIN_CREDIT = 1.0
const val ALSO_CREDIT = 0.5

/** Everything the screens derive from the log: last time per movement and how due each area is. */
enum class PeriodKind { DONE, MISSED, CURRENT }

/** One every-N-days period of an area: [from]..[to] (calendar days), credits got vs [need], and the days that earned them. */
data class AreaPeriod(
    val from: LocalDate, val to: LocalDate, val credits: Double, val need: Double, val kind: PeriodKind, val days: List<Long>,
    /** Extra credits rolled in from the finish on [carriedFrom] (the period before). */
    val carried: Double = 0.0, val carriedFrom: LocalDate? = null,
)

/** Next always opens at least this many area cards (his call, 2026-12-16). */
const val MIN_CARDS = 3

class Stats(val data: AppData, val today: LocalDate = LocalDate.now()) {
    val exById: Map<String, Exercise> = data.exercises.associateBy { it.id }
    val lastEx = HashMap<String, LastDone>()
    val countEx = HashMap<String, Int>()
    val areas: List<AreaStatus>

    private val needed: Map<String, Double> = data.areas.associate { it.id to it.credits }

    /** Rest days (epoch days), sorted. They don't count on the schedule: every area's clock pauses. */
    private val restEpochs: List<Long> = data.restDays.mapNotNull { runCatching { LocalDate.parse(it).toEpochDay() }.getOrNull() }.sorted()

    fun isRestDay(epochDay: Long): Boolean = restEpochs.binarySearch(epochDay) >= 0

    /** Day number on the schedule: the calendar day minus rest days up to and including it. */
    fun scheduleDay(epochDay: Long): Long {
        val i = restEpochs.binarySearch(epochDay)
        val upTo = if (i >= 0) i + 1 else -i - 1
        return epochDay - upTo
    }

    val restToday: Boolean get() = isRestDay(today.toEpochDay())

    /** Credits per area per day (epoch day), oldest day first. */
    private val byArea = HashMap<String, MutableList<Pair<Long, Double>>>()

    init {
        for (s in data.sessions.sortedBy { it.date }) {
            for (item in s.items) {
                countEx[item.ex] = (countEx[item.ex] ?: 0) + 1
                val prev = lastEx[item.ex]
                if (prev == null || prev.date < s.date) lastEx[item.ex] = LastDone(s.date, item.groups, item.note)
            }
            val day = LocalDate.parse(s.date).toEpochDay()
            // Workouts logged on a rest day are kept in History but give no credits.
            if (isRestDay(day)) continue
            for ((a, credit) in creditsFor(s)) if (credit > 0) byArea.getOrPut(a) { mutableListOf() }.add(day to credit)
        }
        val todayS = scheduleDay(today.toEpochDay())
        val isRest = isRestDay(today.toEpochDay())
        areas = data.areas.map { a ->
            val target = a.target.coerceAtLeast(1)
            val w = walkToToday(a)
            val open = w.open
            val reset: Long? = w.resets.lastOrNull()
            val anchor = w.anchor
            val missed = w.missed
            if (anchor == null) {
                // Never finished yet: credits add up within a sliding every-N-days window.
                // On a rest day, credits whose last chance was the day before can't be completed any more.
                val cutoff = todayS - target + if (isRest) 1 else 0
                while (open.isNotEmpty() && scheduleDay(open.first().first) <= cutoff) open.removeFirst()
            }
            val days = reset?.let { (todayS - scheduleDay(it)).toInt() }
            val scheduled = anchor?.let { (todayS - it).toInt() }
            val partialCredits = open.sumOf { it.second } + w.carry
            // Open credits count until the period's due day (inclusive), so daysLeft = dueIn + 1.
            val partialDays = if (open.isEmpty() && w.carry <= 0) null
                else scheduled?.let { it - 1 } ?: (todayS - scheduleDay(open.first().first)).toInt()
            // After a missed period the area stays as due as the real days since he finished it, so it keeps
            // being suggested; the due date (dueIn) still follows the schedule.
            // The label and bar follow the deadline (his call, 2026-12-07: two areas both due tomorrow show alike).
            val len = if (anchor == null) target else w.len
            val ratio = if (scheduled == null) 9.0 else scheduled.toDouble() / len
            val pickRatio = if (missed && days != null) days.toDouble() / target else ratio
            // Label from the days left (his call, 2026-12-12): Due on the deadline day (or never done), Soon the 2 days
            // before it, else Fresh (the clock just started). No Overdue: a missed period rolls over and shows in
            // Insights' stoplight instead.
            val dl = if (partialDays != null && partialCredits > 0) len - partialDays - 1
                else scheduled?.let { len - it }
            val status = when {
                dl == null || dl <= 0 -> Status.DUE
                dl <= 2 -> Status.SOON
                else -> Status.FRESH
            }
            AreaStatus(a, days, partialDays, partialCredits, ratio, status, isRest, scheduled, pickRatio, len)
        }
    }

    /**
     * Walks an area's credits oldest day first. Returns every day its credits reached the credits
     * needed (its clock reset), oldest first, and the credits still open after the last day.
     */
    /**
     * [anchor] = the schedule day the current period started (after any missed periods); [open] = credits toward it.
     * [closed] = credits each finished or missed period got, oldest first (the first is the one that ended at his
     * first finish), for Insights' stoplight.
     */
    /** A finished ([done]) or missed period: the days that earned its credits, and the day it ended. */
    private class ClosedPeriod(
        val days: List<Long>, val credits: Double, val endDay: Long, val done: Boolean,
        val carried: Double = 0.0, val carriedFrom: Long? = null,
    )

    private class Walk {
        val resets = mutableListOf<Long>()
        val anchors = mutableListOf<Long>()
        val open = ArrayDeque<Pair<Long, Double>>()
        val closed = mutableListOf<ClosedPeriod>()
        var anchor: Long? = null
        var missed = false
        /** Length of the current period: the target plus any Move out used in it. */
        var len = 0
        /** Moves out after the last credit day, applied by walkToToday. */
        var pending: List<Push> = emptyList()
        /** Extra credits from the finish that started this period ([carryDay]), counted toward it (2026-12-15). */
        var carry = 0.0
        var carryDay: Long? = null
        fun credits() = open.sumOf { it.second } + carry
    }

    /**
     * Missed the due day: the schedule rolls on regardless (his call, 2026-12-01). Each period whose due day is
     * before [dayS] closes with the credits it got (none after the first), which don't carry over. [restOnDue]:
     * [dayS] is a rest day right after the due day, so nothing more can be earned for that period either.
     */
    private fun Walk.rollTo(dayS: Long, target: Int, restOnDue: Boolean = false) {
        var a = anchor ?: return
        while (dayS > a + len || (restOnDue && dayS == a + len)) {
            closed.add(ClosedPeriod(open.map { it.first }, credits(), calendarDay(a + len), done = false, carry, carryDay))
            open.clear()
            carry = 0.0
            carryDay = null
            a += len
            len = target
            missed = true
        }
        anchor = a
    }

    /**
     * Move out (his call, 2026-12-10): pushes the current period's due date out by the push's days, so areas
     * that would all come due together can be spread out. Only once he's finished the area once (before that
     * there's no due date). A missed period rolls over first, so the push goes to the period it was used in.
     */
    private fun Walk.applyPush(p: Push, target: Int) {
        val day = runCatching { LocalDate.parse(p.date).toEpochDay() }.getOrNull() ?: return
        if (anchor == null) return
        rollTo(scheduleDay(day), target)
        len += p.days
    }

    private fun walk(a: Area): Walk {
        val target = a.target.coerceAtLeast(1)
        val need = a.credits - 1e-9
        val w = Walk().apply { len = target }
        val pushes = ArrayDeque(a.pushes.sortedBy { it.date })
        for ((day, credit) in byArea[a.id].orEmpty()) {
            // Moves out used before this day (one used the same day as a finish goes to the next period).
            while (pushes.isNotEmpty() && pushes.first().date < LocalDate.ofEpochDay(day).toString()) w.applyPush(pushes.removeFirst(), target)
            val dayS = scheduleDay(day)
            if (w.anchor == null) {
                // Before the first finish: credits add up within a sliding every-N-days window.
                while (w.open.isNotEmpty() && scheduleDay(w.open.first().first) <= dayS - target) w.open.removeFirst()
            } else {
                w.rollTo(dayS, target)
            }
            w.open.addLast(day to credit)
            val notStarted = w.anchor?.let { dayS < it } ?: false
            if (notStarted) {
                // After an early finish the next period hasn't started yet: credits logged before it count toward it,
                // but can't finish it ahead of time (his call, 2026-12-16; finishing early again and again had stacked
                // Mobility's due date 24 days out). Like the carry, up to the credits needed minus 1.
                val cap = (a.credits - MAIN_CREDIT).coerceAtLeast(0.0)
                val over = w.credits() - cap
                if (over > 0) {
                    val (d, c) = w.open.removeLast()
                    if (c - over > 1e-9) w.open.addLast(d to c - over)
                }
            }
            if (!notStarted && w.credits() >= need) {
                // Finished before the due day: the next period starts on that due day, a fixed rhythm (his call,
                // 2026-12-10; Dec 1-10 it started a day earlier). On the due day, late, or the first time: that day.
                val due = w.anchor?.plus(w.len)
                val anchor = if (due != null && dayS < due) due else dayS
                w.len = target
                w.anchor = anchor
                w.resets.add(day)
                w.anchors.add(anchor)
                // Credits past what the period needed roll into the next one (his call, 2026-12-15), up to the
                // credits needed minus 1, so the next period always needs at least 1 credit of its own.
                val total = w.credits()
                w.closed.add(ClosedPeriod(w.open.map { it.first }, minOf(total, a.credits), day, done = true, w.carry, w.carryDay))
                w.open.clear()
                w.carry = (total - a.credits).coerceIn(0.0, (a.credits - MAIN_CREDIT).coerceAtLeast(0.0))
                w.carryDay = if (w.carry > 0) day else null
                w.missed = false
            }
        }
        w.pending = pushes
        return w
    }

    /** [walk], then rolled on to today (a rest day right after a due day can't earn that period anything). */
    private fun walkToToday(a: Area): Walk = walk(a).apply {
        val target = a.target.coerceAtLeast(1)
        val todayStr = today.toString()
        for (p in pending) if (p.date <= todayStr) applyPush(p, target)
        rollTo(scheduleDay(today.toEpochDay()), target, restOnDue = isRestDay(today.toEpochDay()))
    }

    /**
     * For Insights' stoplight: credits each of [a]'s real periods got, oldest first, the last being the current
     * one (as of today). A period ends when he finishes it (early or on time) or on its due day if he missed it.
     */
    fun periodCredits(a: Area): List<Double> = periods(a).map { it.credits }

    /**
     * [a]'s real periods, oldest first, the last being the current one: dates, credits, and the days that earned
     * them. Periods before his first finish of the area aren't included (the first ends at that finish).
     */
    fun periods(a: Area): List<AreaPeriod> {
        val w = walkToToday(a)
        val todayDay = today.toEpochDay()
        val out = mutableListOf<AreaPeriod>()
        var prevEnd: Long? = null
        for (c in w.closed) {
            val from = prevEnd?.plus(1) ?: c.days.firstOrNull() ?: c.endDay
            out.add(AreaPeriod(LocalDate.ofEpochDay(from), LocalDate.ofEpochDay(c.endDay), c.credits, a.credits,
                if (c.done) PeriodKind.DONE else PeriodKind.MISSED, c.days, c.carried, c.carriedFrom?.let { LocalDate.ofEpochDay(it) }))
            prevEnd = c.endDay
        }
        val status = areas.firstOrNull { it.area.id == a.id }
        // The current period's credits as the Next tab counts them (before a first finish: the sliding window).
        val cur = w.open.map { it.first }.let { days ->
            if (w.anchor != null) days else days.filter { scheduleDay(it) > scheduleDay(todayDay) - a.target.coerceAtLeast(1) }
        }
        val from = prevEnd?.plus(1) ?: cur.firstOrNull() ?: todayDay
        out.add(AreaPeriod(LocalDate.ofEpochDay(minOf(from, todayDay)), today, status?.partialCredits ?: 0.0, a.credits, PeriodKind.CURRENT, cur,
            w.carry, w.carryDay?.let { LocalDate.ofEpochDay(it) }))
        return out
    }

    /** The calendar day of schedule day [s]: the first day that isn't a rest day with that schedule day. */
    private fun calendarDay(s: Long): Long {
        var e = s
        while (scheduleDay(e) < s || isRestDay(e)) e++
        return e
    }

    /** Every day [a] counted as worked (its clock reset), as epoch days, oldest first. */
    fun resetDays(a: Area): List<Long> = walk(a).resets

    /**
     * For Insights: each reset (epoch day) with the schedule day its next period counts from (fixed rhythm),
     * so a day is on track while it's no more than the target past that anchor.
     */
    fun resetAnchors(a: Area): List<Pair<Long, Long>> = walk(a).let { w -> w.resets.zip(w.anchors) }

    /** Credits per area for one day. The same movement logged twice that day counts once. */
    fun creditsFor(s: com.laurio.workoutlog.data.Session): Map<String, Double> {
        val credits = HashMap<String, Double>()
        for (id in s.items.map { it.ex }.distinct()) {
            val e = exById[id] ?: continue
            e.areas.distinct().forEachIndexed { i, a ->
                credits[a] = (credits[a] ?: 0.0) + if (i == 0) MAIN_CREDIT else ALSO_CREDIT
            }
        }
        // An unlisted movement logged as just its area: 1 credit each, like a movement whose main area it is.
        for (a in s.extras) credits[a] = (credits[a] ?: 0.0) + MAIN_CREDIT
        // Old days logged as just an area ("upper"): the area's full credits.
        for (a in s.areas) credits[a] = maxOf(credits[a] ?: 0.0, needed[a] ?: Area.DEFAULT_CREDITS)
        return credits
    }

    fun daysAgo(date: String): Int = ChronoUnit.DAYS.between(LocalDate.parse(date), today).toInt()

    /**
     * What to work on: up to 3 strength areas at or past their target (skipping any worked
     * yesterday or today), topped up to 2 with ones coming due, plus conditioning/mobility when due.
     */
    fun focus(): List<AreaStatus> {
        val rested = { s: AreaStatus -> (s.days ?: 99) >= 2 }
        val strength = active().filter { it.area.kind == "strength" }.sortedByDescending { it.pickRatio }
        val picked = strength.filter { it.pickRatio >= 1 && rested(it) }.take(3).toMutableList()
        for (s in strength) if (picked.size < 2 && s !in picked && s.pickRatio >= 0.75 && rested(s)) picked.add(s)
        val extras = active().filter { it.area.kind != "strength" && it.pickRatio >= 1 }.sortedByDescending { it.pickRatio }
        // Which areas is decided by how due they are; all the cards (cardio/mobility too) go soonest deadline first.
        // Anything whose deadline is today always gets a card, even past the cap or worked yesterday (his call, 2026-12-01).
        val dueToday = active().filter { deadlineDays(it) == 0 && it !in picked && it !in extras }
        val chosen = picked + extras + dueToday
        // At least 3 cards: when few areas are due, top up with the ones coming due soonest (his call, 2026-12-16).
        val topUp = byDeadline(active().filter { it !in chosen }).take((MIN_CARDS - chosen.size).coerceAtLeast(0))
        return byDeadline(chosen + topUp)
    }

    /**
     * Soonest deadline first, the one each card shows: the day open credits run out (daysLeft), else days until
     * due (dueIn; negative = overdue); never-done areas first. Ties: the more overdue (ratio) first.
     */
    fun byDeadline(list: List<AreaStatus>): List<AreaStatus> =
        list.sortedWith(compareBy<AreaStatus> { deadlineDays(it) }.thenByDescending { it.ratio })

    private fun deadlineDays(s: AreaStatus): Int {
        val left = s.daysLeft
        // Days until the deadline, 0 = today: open credits last through daysLeft - 1, same scale as dueIn.
        if (left != null && s.partialCredits > 0) return left - 1
        return s.dueIn ?: Int.MIN_VALUE
    }

    /** Areas he isn't resting today. */
    fun active(): List<AreaStatus> = areas


    /**
     * When nothing is due, every area is offered, soonest deadline first like the cards (his call, 2026-12-15:
     * Back due tomorrow sat under Glutes due Sat); same deadline: the one finished longest ago first.
     */
    fun allByRest(): List<AreaStatus> = active().sortedWith(
        compareBy<AreaStatus> { deadlineDays(it) }
            .thenByDescending { it.days ?: Int.MAX_VALUE }
            .thenByDescending { it.ratio },
    )

    /** His every-session routine (warmup etc.), in list order. Shown on Next whatever is due. */
    fun everySession(): List<Movement> = data.exercises
        .filter { !it.hidden && it.everySession && it.inSeason(today.monthValue) }
        .map { Movement(it, lastEx[it.id]) }

    /**
     * Movements whose main area is [areaId]: never-logged first, then the longest ago.
     * Pinned ones (slam balls) always come first. Every-session movements are left out because they
     * have their own card, and out-of-season ones (paddleboarding outside Jun-Sep) aren't offered.
     */
    fun movements(areaId: String): List<Movement> = data.exercises
        .filter { !it.hidden && !it.everySession && it.mainArea == areaId && it.inSeason(today.monthValue) }
        .map { Movement(it, lastEx[it.id]) }
        .sortedWith(
            compareBy<Movement>(
                { !it.exercise.pinned }, { it.last != null }, { it.last?.date ?: "" }, { it.exercise.name.lowercase() },
            ),
        )
}
