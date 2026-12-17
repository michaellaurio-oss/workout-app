package com.laurio.workoutlog.logic

import com.laurio.workoutlog.data.SetGroup
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val dayFmt = DateTimeFormatter.ofPattern("EEE, MMM d")
private val dayYearFmt = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")

fun prettyDate(date: String): String {
    val d = LocalDate.parse(date)
    return d.format(if (d.year == LocalDate.now().year) dayFmt else dayYearFmt)
}

/** "Sat, Mar 14" with no year; for lists that show the year in a header. */
fun shortDate(date: String): String = LocalDate.parse(date).format(dayFmt)

fun ago(days: Int): String = when {
    days <= 0 -> "today"
    days == 1 -> "yesterday"
    else -> "$days days ago"
}

/** 40.0 -> "40", 12.5 -> "12.5" */
fun formatWeight(w: Double): String = if (w % 1.0 == 0.0) w.toLong().toString() else w.toString()

/** 45 -> "45s", 90 -> "1:30", 1800 -> "30 min" */
fun formatTime(sec: Int): String = when {
    sec < 60 -> "${sec}s"
    sec % 60 == 0 -> "${sec / 60} min"
    else -> "%d:%02d".format(sec / 60, sec % 60)
}

/** Seconds as typed into a time box: "1:30" is minutes:seconds; a plain number is minutes or seconds. */
fun parseTime(text: String, minutes: Boolean): Int? {
    val t = text.trim().replace(',', '.')
    if (t.isEmpty()) return null
    if (':' in t) {
        val (m, s) = t.split(':', limit = 2)
        val mm = m.toIntOrNull() ?: 0
        val ss = s.toIntOrNull() ?: return null
        return mm * 60 + ss
    }
    val n = t.toDoubleOrNull() ?: return null
    return if (minutes) Math.round(n * 60).toInt() else Math.round(n).toInt()
}

/** Seconds back into the box: minutes as "30" or "1:30", seconds as "45". */
/** Minutes as a decimal for the field (90 s -> "1.5"), seconds as a whole number. */
fun timeForField(sec: Int, minutes: Boolean): String =
    if (!minutes) sec.toString() else formatWeight(Math.round(sec / 60.0 * 100) / 100.0)

private fun num(d: Double) = formatWeight(d)

/** 2.0 -> "2", 1.5 -> "1.5" */
fun formatCredits(c: Double): String = formatWeight(c)

val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** [6,7,8,9] -> "Jun–Sep", [12,1,2] -> "Dec–Feb", [1,3] -> "Jan, Mar"; empty -> "" */
fun formatMonths(months: List<Int>): String {
    val set = months.filter { it in 1..12 }.toSet()
    if (set.isEmpty() || set.size == 12) return ""
    // Start a run at a month whose previous month isn't included, so Dec-Feb wraps correctly.
    val starts = (1..12).filter { it in set && ((it + 10) % 12 + 1) !in set }
    return starts.joinToString(", ") { start ->
        var end = start
        while ((end % 12 + 1) in set && (end % 12 + 1) != start) end = end % 12 + 1
        if (end == start) MONTHS[start - 1] else "${MONTHS[start - 1]}–${MONTHS[end - 1]}"
    }
}

/** "4×12 @ 40 lb", "4 sets · 45s", "30 min · level 6", "3.5 mph · 4% incline · 30 min" */
fun formatGroup(g: SetGroup): String {
    val sr = when {
        g.sets != null && g.reps != null -> "${g.sets}×${g.reps}"
        g.sets != null -> "${g.sets} sets"
        g.reps != null -> "${g.reps} reps"
        else -> ""
    }
    val head = listOf(sr, g.weight?.let { "@ ${num(it)} lb" } ?: "").filter { it.isNotEmpty() }.joinToString(" ")
    return listOfNotNull(
        head.ifEmpty { null },
        g.speed?.let { "${num(it)} mph" },
        g.incline?.let { "${num(it)}% incline" },
        g.time?.let { formatTime(it) },
        g.resistance?.let { "level ${num(it)}" },
        g.band?.takeIf { it.isNotBlank() }?.let { "band: $it" },
    ).joinToString(" · ")
}

/** All lines plus the note: "2×10 @ 25 lb, 2×10 @ 35 lb · on Bosu" */
fun formatDetail(groups: List<SetGroup>, note: String): String =
    listOf(groups.filter { !it.isEmpty }.joinToString(", ") { formatGroup(it) }, note.trim())
        .filter { it.isNotEmpty() }.joinToString(" · ")

private fun creditWord(c: Double) = "${formatWeight(c)} credit${if (c == 1.0) "" else "s"}"

/**
 * What it takes to finish an area, e.g. "Need 1 more credit · due Thu (1 of 2 so far)" or
 * "Need 2 credits · due tomorrow". [today] is the day the screen is showing.
 */
fun goalText(s: AreaStatus, today: LocalDate = LocalDate.now()): String {
    // One wording with or without credits so far (his call, 2026-12-12):
    // "Need 2 credits · due tomorrow" / "Need 2 more credits · due Thu (0.5 of 2.5 so far)".
    val dl = deadlineIn(s) ?: return "Need ${creditWord(s.area.credits)} · never done"
    if (s.partialCredits > 0) {
        return "Need ${creditWord(s.creditsShort).replaceFirst(" credit", " more credit")} · due ${dayWord(dl, today)} " +
            "(${formatWeight(s.partialCredits)} of ${formatWeight(s.area.credits)} so far)"
    }
    return "Need ${creditWord(s.area.credits)} · due ${dayWord(dl, today)}"
}

/** Days until the area's deadline, 0 = today: open credits' last day, else the due date. Null = never done. */
fun deadlineIn(s: AreaStatus): Int? =
    if (s.daysLeft != null && s.partialCredits > 0) s.daysLeft!! - 1 else s.dueIn

/** "today", "tomorrow", a weekday within the week ("Thu"), else "in 9 days". */
private fun dayWord(dl: Int, today: LocalDate): String = when {
    dl <= 0 -> "today"
    dl == 1 -> "tomorrow"
    dl < 7 -> today.plusDays(dl.toLong()).format(DateTimeFormatter.ofPattern("EEE"))
    else -> "in $dl days"
}

/** Short form for the All areas list: "1 short · today", "2 short · tomorrow", "2 short · Thu". */
fun goalShort(s: AreaStatus, today: LocalDate = LocalDate.now()): String {
    val short = if (s.partialCredits > 0) s.creditsShort else s.area.credits
    val dl = deadlineIn(s) ?: return "${formatWeight(short)} short · never"
    return "${formatWeight(short)} short · ${dayWord(dl, today)}"
}
