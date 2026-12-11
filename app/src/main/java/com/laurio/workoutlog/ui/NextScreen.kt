package com.laurio.workoutlog.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.laurio.workoutlog.data.AppData
import com.laurio.workoutlog.logic.AreaStatus
import com.laurio.workoutlog.logic.Movement
import com.laurio.workoutlog.logic.Stats
import com.laurio.workoutlog.logic.ago
import com.laurio.workoutlog.logic.formatDetail
import com.laurio.workoutlog.logic.goalShort
import com.laurio.workoutlog.logic.goalText
import com.laurio.workoutlog.logic.prettyDate
import java.time.LocalDate

@Composable
fun NextScreen(data: AppData, vm: AppViewModel) {
    val today = vm.today
    val stats = remember(data, today) { Stats(data, today) }
    val focus = remember(stats) { stats.focus() }
    val allFresh = focus.isEmpty()
    val cards = remember(stats) { if (allFresh) stats.allByRest() else focus }
    val resting = remember(stats) { stats.resting() }
    val routine = remember(stats) { stats.everySession() }
    val expanded = remember { mutableStateListOf<String>() }
    // An area opened from the All areas list that has no card above (not due).
    var openedBelow by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val firstCardIndex = 1 + if (routine.isNotEmpty()) 1 else 0

    /** Tapping an area in the All areas list: jump to its card, or open it right there. */
    fun openArea(id: String) {
        val i = cards.indexOfFirst { it.area.id == id }
        if (i >= 0) {
            if (id !in expanded) expanded.add(id)
            scope.launch { listState.animateScrollToItem(firstCardIndex + i) }
        } else {
            openedBelow = if (openedBelow == id) null else id
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Column {
            ScreenTitle("Next workout", prettyDate(today.toString()))
            Spacer(Modifier.height(8.dp))
            Text(
                if (allFresh) "Everything is fresh. Pick anything, or rest."
                else "Work on: " + focus.joinToString { it.area.label },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                (if (allFresh) "All areas are below, longest since you worked them first; the one you did most recently is last. " else "") +
                    "Movements are listed oldest first, so the ones you haven't done in a while are on top. Tick what you do, then tap Log.",
                style = MaterialTheme.typography.bodySmall, color = Muted,
            )
            RestDayBar(data, vm)
        } }
        if (routine.isNotEmpty()) {
            item(key = "every-session") { RoutineCard(routine, stats, vm) }
        }
        items(cards, key = { it.area.id }) { st ->
            FocusCard(st, stats, vm, open = st.area.id in expanded) {
                if (st.area.id in expanded) expanded.remove(st.area.id) else expanded.add(st.area.id)
            }
        }
        if (resting.isNotEmpty()) {
            item { SectionLabel("Moved down") }
            items(resting, key = { "rest-" + it.area.id }) { st -> RestingCard(st, vm) }
        }
        if (!allFresh) {
            item { SectionLabel("All areas · tap one to see its movements") }
            items(stats.byDeadline(stats.areas), key = { "all-" + it.area.id }) { st ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AreaRow(st, today, open = openedBelow == st.area.id) { openArea(st.area.id) }
                    if (openedBelow == st.area.id) {
                        FocusCard(st, stats, vm, open = st.area.id in expanded) {
                            if (st.area.id in expanded) expanded.remove(st.area.id) else expanded.add(st.area.id)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FocusCard(st: AreaStatus, stats: Stats, vm: AppViewModel, open: Boolean, onToggleOpen: () -> Unit) {
    val list = stats.movements(st.area.id)
    var showHistory by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp)) {
            // Tapping the header shows what he's done this period and the 3 before it.
            Column(Modifier.fillMaxWidth().clickable { showHistory = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        st.area.label.uppercase(), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    )
                    StatusPill(st.status)
                }
                Text(
                    goalText(st, stats.today), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    color = statusColors(st.status).first,
                )
                Text(whyText(st), style = MaterialTheme.typography.bodySmall, color = Muted)
            }
            Spacer(Modifier.height(6.dp))
            if (list.isEmpty()) {
                Text("No movements here yet. Add some on the Exercises tab.", color = Muted)
            }
            (if (open) list else list.take(4)).forEach { m ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                MovementRow(m, stats, checked = vm.isPicked(m.exercise.id)) { vm.togglePick(m.exercise.id) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (list.size > 4) {
                    TextButton(onClick = onToggleOpen) { Text(if (open) "Show fewer" else "Show all ${list.size}") }
                }
                Spacer(Modifier.weight(1f))
                MoveDownButton(st.area.label) { days -> vm.restArea(st.area.id, days) }
            }
        }
    }
    if (showHistory) AreaHistoryDialog(stats, st.area) { showHistory = false }
}

/** "Move down" with a choice of how long, for an area he can't train right now. */
@Composable
private fun MoveDownButton(label: String, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
            Text("Move down")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(1 to "1 day", 2 to "2 days", 3 to "3 days").forEach { (days, text) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { open = false; onPick(days) })
            }
        }
    }
}

/** An area he moved down: dimmed, with when it comes back and a way to bring it back now. */
@Composable
private fun RestingCard(st: AreaStatus, vm: AppViewModel) {
    val until = java.time.LocalDate.parse(st.area.restUntil)
    val back = if (until == vm.today) "Back tomorrow"
    else "Resting through " + until.format(java.time.format.DateTimeFormatter.ofPattern("EEE"))
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f))) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(st.area.label.uppercase(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Muted)
                Text(back, style = MaterialTheme.typography.bodySmall, color = Muted)
            }
            TextButton(onClick = { vm.endRest(st.area.id) }) { Text("Bring back") }
        }
    }
}

/** His every-session routine, always at the top whatever is due. */
@Composable
private fun RoutineCard(list: List<Movement>, stats: Stats, vm: AppViewModel) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp)) {
            Text("FAVORITES", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Always shown here. Mark movements \"Favorite\" on the Exercises tab to add them.",
                style = MaterialTheme.typography.bodySmall, color = Muted,
            )
            Spacer(Modifier.height(6.dp))
            list.forEach { m ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                MovementRow(m, stats, checked = vm.isPicked(m.exercise.id)) { vm.togglePick(m.exercise.id) }
            }
        }
    }
}

@Composable
private fun MovementRow(m: Movement, stats: Stats, checked: Boolean, onToggle: () -> Unit) {
    val last = m.last
    val note = last?.note?.trim().orEmpty()
    Column(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
            Column(Modifier.weight(1f)) {
                Text(m.exercise.name, style = MaterialTheme.typography.bodyLarge)
                if (m.exercise.equip.isNotBlank()) {
                    Text(m.exercise.equip, style = MaterialTheme.typography.bodySmall, color = Muted)
                }
            }
            VideoButton(m.exercise.video, m.exercise.name)
            Spacer(Modifier.width(8.dp))
            // Capped so several weights ("1×12 @ 30 lb, 2×12 @ 35 lb, …") wrap here instead of squeezing the name.
            Column(Modifier.widthIn(max = 150.dp), horizontalAlignment = Alignment.End) {
                if (last == null) {
                    Text("never logged", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                } else {
                    Text(ago(stats.daysAgo(last.date)), style = MaterialTheme.typography.bodySmall, color = Muted)
                    // Sets, reps and weight only; the note gets its own line below so it can't squeeze the name.
                    val detail = formatDetail(last.groups, "")
                    if (detail.isNotEmpty()) {
                        Text(detail, style = MaterialTheme.typography.labelSmall, color = Muted, textAlign = TextAlign.End)
                    }
                }
            }
        }
        if (note.isNotEmpty()) {
            // Lined up with the name (past the checkbox), full width.
            Text(
                note, Modifier.padding(start = 48.dp, end = 4.dp),
                style = MaterialTheme.typography.labelSmall, color = Muted,
            )
        }
    }
}

@Composable
private fun AreaRow(st: AreaStatus, today: LocalDate, open: Boolean, onClick: () -> Unit) {
    val (fg, _) = statusColors(st.status)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            st.area.label, Modifier.width(132.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
            color = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        TargetBar(st.ratio, fg, Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        val resting = st.area.isResting(today)
        Text(
            if (resting) "moved down" else goalShort(st, today), Modifier.width(112.dp),
            style = MaterialTheme.typography.bodySmall, color = if (resting) Muted else fg, textAlign = TextAlign.End,
        )
    }
}

private fun whyText(s: AreaStatus): String {
    val parts = mutableListOf(
        if (s.days == null) "no full session yet" else "full session ${ago(s.days)}",
    )
    parts += "target every ${s.area.target} days"
    return parts.joinToString(" · ")
}

/**
 * Rest day: today doesn't count on the schedule (every area's clock pauses, credits don't run out a
 * day sooner, and anything logged today gives no credits). After it's used, the button hides for
 * three days: the rest day and the next two.
 */
@Composable
private fun RestDayBar(data: AppData, vm: AppViewModel) {
    val today = vm.today
    val restToday = today.toString() in data.restDays
    val recent = (1L..2L).any { today.minusDays(it).toString() in data.restDays }
    if (restToday) {
        Card(
            modifier = Modifier.padding(top = 10.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Rest day today", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Today doesn't count, so everything moves out a day. Anything you log is saved but gives no credits.",
                        style = MaterialTheme.typography.bodySmall, color = Muted,
                    )
                }
                TextButton(onClick = { vm.undoRestToday() }) { Text("Undo") }
            }
        }
    } else if (!recent) {
        OutlinedButton(onClick = { vm.restToday() }, modifier = Modifier.padding(top = 10.dp)) {
            Text("Rest day")
        }
    }
}
