package com.laurio.workoutlog.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.laurio.workoutlog.data.Area
import com.laurio.workoutlog.logic.PeriodHistory
import com.laurio.workoutlog.logic.PeriodKind
import com.laurio.workoutlog.logic.Stats
import com.laurio.workoutlog.logic.areaHistory
import com.laurio.workoutlog.logic.formatCredits
import com.laurio.workoutlog.logic.shortDate
import java.time.format.DateTimeFormatter

// Same stoplight colors as Insights' Last 10 periods.
private val DoneGreen = Color(0xFF34C759)
private val HalfYellow = Color(0xFFFFD60A)
private val LowRed = Color(0xFFFF3B30)
private val rangeFmt = DateTimeFormatter.ofPattern("MMM d")

/** What he did in one area this period and the 3 before it (tap an area card's header on Next). */
@Composable
fun AreaHistoryDialog(stats: Stats, area: Area, onDismiss: () -> Unit) {
    val history = remember(stats, area) { areaHistory(stats, area) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(area.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "This period and the ${history.size - 1} before it. Every ${area.target} days, " +
                        "${formatCredits(area.credits)} credits.",
                    style = MaterialTheme.typography.bodySmall, color = Muted,
                )
                history.forEachIndexed { i, h ->
                    if (i > 0) HorizontalDivider()
                    PeriodBlock(h)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun PeriodBlock(h: PeriodHistory) {
    val p = h.period
    val f = if (p.need > 0) p.credits / p.need else 1.0
    val got = "${formatCredits(p.credits)} of ${formatCredits(p.need)}"
    val (label, color) = when (p.kind) {
        PeriodKind.DONE -> "Done · $got" to DoneGreen
        PeriodKind.MISSED -> "Missed · $got" to if (f >= 0.5) HalfYellow else LowRed
        PeriodKind.CURRENT -> "So far · $got" to MaterialTheme.colorScheme.primary
    }
    val range = if (p.from == p.to) p.to.format(rangeFmt) else "${p.from.format(rangeFmt)} – ${p.to.format(rangeFmt)}"
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (p.kind == PeriodKind.CURRENT) "This period ($range)" else range,
                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
            )
            Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = color)
        }
        if (p.carried > 0) Row {
            Text(
                "Extra from " + (p.carriedFrom?.let { shortDate(it.toString()) } ?: "last period"),
                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            )
            Text("+" + formatCredits(p.carried), style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        if (h.days.isEmpty() && p.carried <= 0) Text("Nothing logged", style = MaterialTheme.typography.bodySmall, color = Muted)
        h.days.forEach { d ->
            Text(shortDate(d.date), style = MaterialTheme.typography.bodySmall, color = Muted)
            if (d.areaOnly) Text("Logged as the whole area (full credit)", style = MaterialTheme.typography.bodyMedium)
            d.moves.forEach { (name, credit) ->
                Row {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(if (credit >= 1.0) "+1" else "+½", style = MaterialTheme.typography.bodySmall, color = Muted)
                }
            }
        }
    }
}
