package pl.sp8mb.owrx.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import pl.sp8mb.owrx.cell.CellTech
import pl.sp8mb.owrx.tetra.LogColor
import pl.sp8mb.owrx.tetra.TetraRepository
import pl.sp8mb.owrx.ui.vm.CellViewModel

@Composable
fun CellScreen(vm: CellViewModel = hiltViewModel()) {
    val currentMod by vm.currentMod.collectAsState()
    val modes by vm.modes.collectAsState()
    val message by vm.message.collectAsState()
    // otwórz od razu panel trybu, który właśnie działa
    var tech by rememberSaveable { mutableStateOf(CellTech.entries.firstOrNull { it.mod == currentMod } ?: CellTech.LTE) }
    val s by vm.repo.state(tech).collectAsState()
    val active = currentMod == tech.mod

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CellTech.entries.forEach { t ->
                    FilterChip(selected = tech == t, onClick = { tech = t }, label = { Text(t.name) })
                }
                if (!active && modes.any { it.modulation == tech.mod }) {
                    Button(onClick = { vm.enable(tech) }) { Text("Włącz tryb ${tech.name}") }
                }
            }
            when {
                active -> Text(s.status, style = MaterialTheme.typography.bodySmall, color = logColor(s.statusColor))
                modes.isEmpty() -> Hint("Brak połączenia z serwerem")
                modes.none { it.modulation == tech.mod } ->
                    Hint("Ten serwer nie ma trybu ${tech.name} (wymaga wtyczki OpenWebRX-Tetra-Plugin)")
                else -> Hint("Tryb ${tech.name} jest wyłączony")
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = logColor(LogColor.YELLOW)) }
        }

        if (s.rows.isNotEmpty()) item {
            Card(modifier = Modifier.fillMaxWidth().alpha(if (s.stale) 0.5f else 1f)) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    s.rows.forEach { r ->
                        Row {
                            Text(
                                r.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF88AABB),
                                modifier = Modifier.width(104.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                r.lines.forEach {
                                    Text(
                                        it.text,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = logColor(it.color),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (s.history.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Znalezione komórki (${s.history.size}) — dotknij, by dostroić", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.repo.clearHistory(tech) }) { Text("Wyczyść") }
                }
            }
            items(s.history, key = { it.key }) { h ->
                Column(modifier = Modifier.fillMaxWidth().clickable { vm.tune(tech, h.freqHz) }) {
                    Text(
                        (if (h.warns > 0) "⚠ " else "") +
                            listOfNotNull("%.1f MHz".format(h.freqHz / 1e6), h.operator, h.text.ifEmpty { null }).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = logColor(if (h.warns >= 2) LogColor.RED else if (h.warns == 1) LogColor.YELLOW else LogColor.NORMAL),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        TetraRepository.fmtTime(h.at),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
