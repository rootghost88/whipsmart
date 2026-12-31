package net.derekmacdonald.whipsmart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import java.util.Calendar

fun fmtListen(ms: Long): String {
    val m = ms / 60_000
    return when {
        m >= 60 -> "${m / 60} h ${m % 60} m"
        m >= 1 -> "$m m"
        ms > 0 -> "< 1 m"
        else -> "0 m"
    }
}

/** The last 7 days, oldest first: (store key, one-letter label). */
private fun lastWeek(): List<Pair<String, String>> {
    val c = Calendar.getInstance()
    c.add(Calendar.DAY_OF_YEAR, -6)
    return List(7) {
        val key = Store.dayKey(c.timeInMillis)
        val label = "SMTWTFS"[c.get(Calendar.DAY_OF_WEEK) - 1].toString()
        c.add(Calendar.DAY_OF_YEAR, 1)
        key to label
    }
}

@Composable
private fun WeekBars(modifier: Modifier, values: List<Long>, labels: List<String>?) {
    val accent = LocalAccent.current
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
            val slot = size.width / values.size
            val w = slot * 0.56f
            for ((i, v) in values.withIndex()) {
                val h = (v / max * size.height).coerceAtLeast(if (v > 0) 3f else 0f)
                val x = i * slot + (slot - w) / 2
                drawRoundRect(W.Surface2, Offset(x, 0f), Size(w, size.height), CornerRadius(w / 3))
                if (h > 0) drawRoundRect(if (i == values.lastIndex) accent else accent.copy(alpha = 0.55f), Offset(x, size.height - h), Size(w, h), CornerRadius(w / 3))
            }
        }
        if (labels != null) Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            for ((i, l) in labels.withIndex()) Text(l, style = if (i == labels.lastIndex) Type.Tiny.copy(color = W.Text) else Type.Tiny, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
        }
    }
}

/** Small "this week" strip for Home; opens the stats sheet. */
@Composable
fun WeekCard(modifier: Modifier = Modifier) {
    @Suppress("UNUSED_VARIABLE") val v = Store.version
    val week = lastWeek()
    val values = week.map { Store.dayMs(it.first) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(W.Surface).clickable { Ui.statsOpen = true }.padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Insights, null, tint = LocalAccent.current)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("This week", style = Type.Sub)
            Text(fmtListen(values.sum()), style = Type.Body)
        }
        WeekBars(Modifier.width(110.dp).height(34.dp), values, null)
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = W.Faint)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsSheet() {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    @Suppress("UNUSED_VARIABLE") val v = Store.version
    val lib = NowState.lib
    val week = remember(v) { lastWeek() }
    val values = week.map { Store.dayMs(it.first) }
    val top = remember(v, lib) { Store.topPlayed(lib, 5) }
    val artists = remember(v, lib) { Store.topArtists(lib, 5) }
    ModalBottomSheet({ Ui.statsOpen = false }, sheetState = state, containerColor = W.Surface, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Llama(Modifier.size(30.dp), trot = NowState.playing)
                Spacer(Modifier.width(12.dp))
                Text("Your listening", style = Type.Title)
            }
            Row(Modifier.padding(horizontal = 24.dp).padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("This week", fmtListen(values.sum()), Modifier.weight(1f))
                StatTile("All time", fmtListen(Store.totalListenedMs), Modifier.weight(1f))
                StatTile("Plays", "${Store.totalPlays}", Modifier.weight(1f))
            }
            Text("LAST 7 DAYS", style = Type.Tiny, modifier = Modifier.padding(start = 24.dp, top = 22.dp, bottom = 10.dp))
            WeekBars(Modifier.padding(horizontal = 24.dp).fillMaxWidth().height(130.dp), values, week.map { it.second })
            Text("TODAY ${fmtListen(values.last()).uppercase()}", style = Type.Tiny.copy(color = LocalAccent.current), modifier = Modifier.padding(start = 24.dp, top = 8.dp))

            if (top.isNotEmpty()) {
                Text("TOP SONGS", style = Type.Tiny, modifier = Modifier.padding(start = 24.dp, top = 22.dp, bottom = 4.dp))
                val tracks = top.map { it.first }
                for ((i, p) in top.withIndex()) {
                    TrackRow(p.first, { P.play(tracks, i); Ui.statsOpen = false }, number = i + 1, showArt = true,
                        subtitle = plural(p.second, "play") + " · " + p.first.artist.ifBlank { "Unknown artist" })
                }
            }
            if (artists.isNotEmpty()) {
                Text("TOP ARTISTS", style = Type.Tiny, modifier = Modifier.padding(start = 24.dp, top = 18.dp, bottom = 4.dp))
                for ((i, a) in artists.withIndex()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { Ui.statsOpen = false; Ui.goTo(Route.ArtistR(a.first)) }.padding(horizontal = 24.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}", style = Type.Sub, modifier = Modifier.width(28.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.first, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(plural(a.second, "play") + if (a.third > 0) " · " + fmtListen(a.third) else "", style = Type.Sub)
                        }
                    }
                }
            }
            if (top.isEmpty() && Store.totalListenedMs == 0L) {
                Text("Play some music and your stats show up here.", style = Type.Sub, modifier = Modifier.padding(24.dp))
            }
            Text(
                "Listening time is counted from Whipsmart 0.6 on; play counts go back further.",
                style = Type.Tiny, modifier = Modifier.padding(horizontal = 24.dp).padding(top = 18.dp),
            )
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(W.Surface2).padding(14.dp)) {
        Text(value, style = Type.Body.copy(color = Color.White), maxLines = 1)
        Text(label, style = Type.Sub)
    }
}
