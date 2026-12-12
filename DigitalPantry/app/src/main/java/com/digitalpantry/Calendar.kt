package com.digitalpantry

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A month calendar in the app's sticker style, for picking a use-by date. */
@Composable
fun DatePopup(start: Long, onDismiss: () -> Unit, title: String = "Use by", quick: Boolean = true, onPick: (Long) -> Unit) {
    val p = pal
    val t = today()
    var picked by remember { mutableStateOf(start) }
    var month by remember { mutableStateOf(YearMonth.from(LocalDate.ofEpochDay(start))) }

    Popup(onDismiss, title) {
        if (quick) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Today" to 0L, "+3 days" to 3L, "+1 week" to 7L, "+1 month" to 30L).forEach { (label, d) ->
                Chip(label, picked == t + d, { picked = t + d; month = YearMonth.from(LocalDate.ofEpochDay(t + d)) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(Icons.Rounded.ChevronLeft, "Previous month") { month = month.minusMonths(1) }
            Text(
                month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)),
                fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
            )
            RoundIcon(Icons.Rounded.ChevronRight, "Next month") { month = month.plusMonths(1) }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                Text(it, color = p.muted, fontWeight = FontWeight.Bold, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        // Monday-first grid, padded with blanks before the 1st.
        val lead = month.atDay(1).dayOfWeek.value - 1
        val cells = List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it).toEpochDay() }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            cells.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    week.forEach { day -> DayCell(day, day == picked, day == t, day != null && day < t, Modifier.weight(1f)) { if (day != null) picked = day } }
                    repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Text(
            dayLabel(picked) + " · " + (picked - t).let { d -> if (d < 0) "${-d} days ago" else if (d == 0L) "today" else "in $d days" },
            color = p.muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onDismiss) { Text("Cancel", color = p.muted, fontWeight = FontWeight.Bold) }
            PopButton("Set date", { onPick(picked) })
        }
    }
}

@Composable
private fun DayCell(day: Long?, selected: Boolean, isToday: Boolean, past: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = pal
    Box(modifier.aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
        if (day == null) return@Box
        Box(
            Modifier.fillMaxSize().clip(CircleShape)
                .background(if (selected) p.pop else Color.Transparent)
                .border(2.dp, if (selected) p.ink else if (isToday) p.accent else Color.Transparent, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                LocalDate.ofEpochDay(day).dayOfMonth.toString(),
                fontWeight = if (selected || isToday) FontWeight.ExtraBold else FontWeight.SemiBold,
                color = when { selected -> Color(0xFF15172B); past -> p.muted; else -> p.ink },
                fontSize = 15.sp,
            )
        }
    }
}

@Composable
private fun RoundIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(pal.soft).border(2.dp, pal.ink, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = pal.ink) }
}
