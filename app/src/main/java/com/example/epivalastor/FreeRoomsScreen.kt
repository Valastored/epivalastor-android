package com.example.epivalastor

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Lieux de Paris (en haut du menu) et campus en région (repliés plus bas). */
private val PARIS_ZONES = listOf("Voltaire", "Pasteur", "Paritalie", "Villejuif", "La Défense")
private val REGION_ZONES = listOf("Lyon", "Rennes", "Strasbourg", "Toulouse")
private val KB_ZONES = setOf("Voltaire", "Pasteur", "Paritalie")

/** Trouver une salle libre (d'après les réservations Zeus), rangées par lieu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FreeRoomsScreen(accentColor: Color, onClose: () -> Unit) {
    BackHandler { onClose() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(AppSettings.PREFS_NAME, android.content.Context.MODE_PRIVATE) }

    // Lieux cochés (Voltaire seul par défaut), mémorisés
    var zones by remember { mutableStateOf(prefs.getStringSet("free_rooms_zones", setOf("Voltaire"))?.toSet() ?: setOf("Voltaire")) }
    fun saveZones(z: Set<String>) { zones = z; prefs.edit().putStringSet("free_rooms_zones", z).apply() }
    // Groupes repliés et groupes « tout afficher »
    var collapsed by remember { mutableStateOf(prefs.getStringSet("free_rooms_collapsed", emptySet())?.toSet() ?: emptySet()) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var showSheet by remember { mutableStateOf(false) }

    var minMinutes by remember { mutableIntStateOf(60) }
    var chosen by remember { mutableStateOf<LocalDateTime?>(null) } // null = maintenant
    val syncing by ZeusDirectory.syncing.collectAsState()
    val progress by ZeusDirectory.progress.collectAsState()
    val version = ZeusDirectory.version

    var nowEpoch by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        ZeusDirectory.load(context)
        while (true) { nowEpoch = System.currentTimeMillis() / 1000; kotlinx.coroutines.delay(60_000) }
    }
    val from = chosen?.atZone(PARIS_ZONE)?.toEpochSecond() ?: nowEpoch
    // Toutes les salles libres de tous les lieux : sert aux compteurs du menu et à la liste
    val allFree = remember(minMinutes, from, version) {
        ZeusDirectory.freeRooms(context, ZeusDirectory.ZONES.toSet(), from, minMinutes)
            .groupBy { ZeusDirectory.zoneOf(it.room) }
    }
    val shownZones = ZeusDirectory.ZONES.filter { it in zones }
    val total = shownZones.sumOf { allFree[it]?.size ?: 0 }

    val hhmm = DateTimeFormatter.ofPattern("HH:mm")
    val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM 'à' HH:mm", Locale.FRANCE)
    val hasZeus = remember { ZeusDirectory.lastSync(context) > 0 || ZeusDirectory.isReady() }

    fun pickDateTime() {
        val base = chosen ?: LocalDateTime.now(PARIS_ZONE)
        DatePickerDialog(context, { _, y, m, d ->
            TimePickerDialog(context, { _, h, min ->
                chosen = LocalDateTime.of(y, m + 1, d, h, min)
            }, base.hour, base.minute, true).show()
        }, base.year, base.monthValue - 1, base.dayOfMonth).show()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Salles libres", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") }
                },
                actions = {
                    IconButton(onClick = { scope.launch { ZeusDirectory.sync(context, force = true) } }, enabled = !syncing) {
                        Icon(Icons.Default.Refresh, contentDescription = "Mettre à jour les salles")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                // Bouton « Lieu » : ouvre le menu du bas
                OutlinedCard(onClick = { showSheet = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Place, null, tint = accentColor)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Lieu", style = MaterialTheme.typography.labelSmall, color = accentColor)
                            Text(
                                if (shownZones.isEmpty()) "Aucun lieu choisi" else shownZones.joinToString(", "),
                                style = MaterialTheme.typography.bodyLarge, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                        Icon(Icons.Default.KeyboardArrowDown, null)
                    }
                }
                Row(
                    Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = { pickDateTime() },
                        label = { Text(chosen?.format(dayFmt) ?: "Maintenant") },
                        leadingIcon = { Icon(Icons.Default.Schedule, null, Modifier.size(18.dp)) }
                    )
                    if (chosen != null) TextButton(onClick = { chosen = null }) { Text("Maintenant") }
                }
                Text("Libre pendant au moins :", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30, 60, 120, 180).forEach { m ->
                        FilterChip(minMinutes == m, { minMinutes = m }, label = { Text(formatMinutes(m.toLong())) })
                    }
                }
                if (syncing) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Text("Mise à jour des salles et des profs… ${(progress * 100).toInt()} %", style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp), color = accentColor)
                    }
                }
            }

            if (!ZeusDirectory.isReady()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (hasZeus || syncing) "Les salles sont en cours de téléchargement."
                            else "Il faut un lien ICS de Zeus dans tes agendas pour connaître les salles libres.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (!syncing) {
                            Button(onClick = { scope.launch { ZeusDirectory.sync(context, force = true) } }, modifier = Modifier.padding(top = 12.dp)) {
                                Text("Télécharger les salles")
                            }
                        }
                    }
                }
            } else if (shownZones.isEmpty()) {
                item {
                    Text("Choisis au moins un lieu avec le bouton « Lieu ».", modifier = Modifier.padding(top = 24.dp))
                }
            } else {
                item {
                    Text(
                        "$total salle${if (total > 1) "s" else ""} libre${if (total > 1) "s" else ""}",
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)
                    )
                }
                shownZones.forEach { zone ->
                    val list = allFree[zone].orEmpty()
                    val isCollapsed = zone in collapsed
                    // En-tête du groupe : nom, nombre de libres, flèche pour replier
                    item(key = "h_$zone") {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                collapsed = if (isCollapsed) collapsed - zone else collapsed + zone
                                prefs.edit().putStringSet("free_rooms_collapsed", collapsed).apply()
                            }.padding(top = 10.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(zone, fontWeight = FontWeight.Bold, color = accentColor)
                            Spacer(Modifier.width(8.dp))
                            Text("${list.size} libre${if (list.size > 1) "s" else ""}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.weight(1f))
                            Icon(if (isCollapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp, null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (!isCollapsed) {
                        val showAll = zone in expanded
                        val visible = if (showAll) list else list.take(3)
                        if (list.isEmpty()) item(key = "e_$zone") {
                            Text("Aucune salle libre ici.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(visible, key = { "r_${zone}_${it.room.id}" }) { r -> FreeRoomCard(r, accentColor, hhmm) }
                        if (list.size > 3) item(key = "m_$zone") {
                            TextButton(onClick = { expanded = if (showAll) expanded - zone else expanded + zone }) {
                                Text(if (showAll) "Voir moins" else "Voir les ${list.size - 3} autres")
                            }
                        }
                    }
                }
                item {
                    val last = ZeusDirectory.lastSync(context)
                    Text(
                        "D'après les réservations Zeus" + if (last > 0) " · mis à jour le " +
                            Instant.ofEpochSecond(last).atZone(PARIS_ZONE).format(DateTimeFormatter.ofPattern("dd/MM 'à' HH:mm")) else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }
    }

    if (showSheet) {
        PlaceSheet(
            zones = zones,
            counts = allFree.mapValues { it.value.size },
            accentColor = accentColor,
            onChange = { saveZones(it) },
            onDismiss = { showSheet = false }
        )
    }
}

/** Menu du bas « Où chercher ? » : Paris en haut (5 choix), régions repliées plus bas. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaceSheet(
    zones: Set<String>,
    counts: Map<String, Int>,
    accentColor: Color,
    onChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var regionsOpen by remember { mutableStateOf(zones.any { it in REGION_ZONES }) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Où chercher ?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("OK", fontWeight = FontWeight.Bold) }
            }

            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("PARIS", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = accentColor, modifier = Modifier.weight(1f))
                val allParis = PARIS_ZONES.all { it in zones }
                TextButton(onClick = { onChange(if (allParis) zones - PARIS_ZONES.toSet() else zones + PARIS_ZONES) }) {
                    Text(if (allParis) "Tout décocher" else "Tout cocher")
                }
            }
            PARIS_ZONES.forEach { z ->
                PlaceOption(z, if (z in KB_ZONES) "Kremlin-Bicêtre" else null, counts[z] ?: 0, z in zones, accentColor, indent = false) {
                    onChange(if (z in zones) zones - z else zones + z)
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            // Ligne « Autres campus » qui se déplie
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { regionsOpen = !regionsOpen }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Map, null, tint = accentColor)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Autres campus (régions)", style = MaterialTheme.typography.bodyLarge)
                    Text(REGION_ZONES.joinToString(", "), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(if (regionsOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
            }
            if (regionsOpen) {
                REGION_ZONES.forEach { z ->
                    PlaceOption(z, null, counts[z] ?: 0, z in zones, accentColor, indent = true) {
                        onChange(if (z in zones) zones - z else zones + z)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceOption(name: String, sub: String?, count: Int, checked: Boolean, accentColor: Color, indent: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (checked) accentColor.copy(alpha = 0.14f) else Color.Transparent)
            .clickable { onToggle() }
            .padding(start = if (indent) 24.dp else 4.dp, end = 12.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked, { onToggle() })
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("$count libre${if (count > 1) "s" else ""}", style = MaterialTheme.typography.labelLarge,
            color = if (count > 0) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FreeRoomCard(r: ZeusDirectory.FreeRoom, accentColor: Color, hhmm: DateTimeFormatter) {
    Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = accentColor.copy(alpha = 0.10f))) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (r.room.type) { 2 -> Icons.Default.Groups; 3 -> Icons.Default.Computer; else -> Icons.Default.MeetingRoom },
                null, tint = accentColor
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.room.name, fontWeight = FontWeight.Bold)
                Text(
                    listOf(r.room.typeLabel, if (r.room.capacity > 0) "${r.room.capacity} places" else "")
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (r.freeUntil != null && r.nextTitle != null) {
                    Text("Ensuite : ${r.nextTitle}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("libre", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    r.freeUntil?.let { "jusqu'à " + Instant.ofEpochSecond(it).atZone(PARIS_ZONE).format(hhmm) } ?: "toute la soirée",
                    fontWeight = FontWeight.Bold, color = accentColor
                )
            }
        }
    }
}
