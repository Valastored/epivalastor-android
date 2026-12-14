package com.example.epivalastor

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val GREEN = Color(0xFF2E9E5B)
private val RED = Color(0xFFE0453A)
private val GREY = Color(0xFF8A8A8A)
private val HOUR = DateTimeFormatter.ofPattern("HH:mm")
private val DAY = DateTimeFormatter.ofPattern("EEEE d MMM", Locale.FRANCE)
private val SHORT_DAY = DateTimeFormatter.ofPattern("EEE d", Locale.FRANCE)

private fun hhmm(epoch: Long) = Instant.ofEpochSecond(epoch).atZone(PARIS_ZONE).format(HOUR)
private fun dateOf(epoch: Long): LocalDate = Instant.ofEpochSecond(epoch).atZone(PARIS_ZONE).toLocalDate()
private fun cleanRoom(loc: String) = if (loc.isBlank() || loc == "Non spécifié") "" else loc

/** Écran « Mes potes » : où ils sont maintenant + créneaux libres en commun. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(
    myCourses: List<CourseEntity>,
    myLinks: List<IcsLinkEntity>,
    accentColor: Color,
    nowEpoch: Long,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val friends by FriendsStore.friends
    val events by FriendsStore.events
    val refreshing by FriendsStore.refreshing
    var tab by remember { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var showMyQr by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Friend?>(null) }

    BackHandler { onClose() }
    LaunchedEffect(Unit) {
        FriendsStore.load(context)
        ZeusDirectory.load(context)
        if (FriendsStore.friends.value.isNotEmpty()) FriendsStore.refresh(context)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Mes potes", fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") } },
                    actions = {
                        IconButton(onClick = { showMyQr = true }) { Icon(Icons.Default.QrCode, contentDescription = "Mon QR code") }
                        IconButton(onClick = { scope.launch { FriendsStore.refresh(context) } }, enabled = !refreshing) {
                            Icon(Icons.Default.Refresh, contentDescription = "Actualiser")
                        }
                    }
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { showAdd = true },
                    containerColor = accentColor,
                    contentColor = onAccentColor(),
                    icon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
                    text = { Text("Ajouter") }
                )
            }
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth(), color = accentColor)
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Maintenant") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Créneaux communs") })
                }
                if (friends.isEmpty()) {
                    EmptyFriends(Modifier.weight(1f))
                } else if (tab == 0) {
                    NowTab(friends, nowEpoch, events) { opened = it }
                } else {
                    CommonSlotsTab(friends, myCourses, nowEpoch, accentColor, events)
                }
            }
        }
    }

    if (showAdd) {
        AddFriendDialog(
            token = remember(myLinks) { ZeusDirectory.savedToken(context, myLinks.map { it.url }) },
            onAdd = { name, cls, url ->
                showAdd = false
                val f = FriendsStore.add(context, name, cls, url)
                scope.launch { FriendsStore.refresh(context, f) }
            },
            onDismiss = { showAdd = false }
        )
    }
    if (showMyQr) MyQrDialog(myLinks) { showMyQr = false }
    opened?.let { f ->
        FriendTimetableDialog(f, events[f.id].orEmpty(), nowEpoch,
            onRemove = { FriendsStore.remove(context, f.id); opened = null },
            onDismiss = { opened = null })
    }
}

@Composable
private fun EmptyFriends(modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Default.Group, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("Aucun pote pour l'instant", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("Ajoute un pote avec son prénom et sa classe, ou scanne son QR code depuis son appli.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------- Onglet Maintenant ----------------

@Composable
private fun NowTab(friends: List<Friend>, now: Long, @Suppress("UNUSED_PARAMETER") version: Any, onOpen: (Friend) -> Unit) {
    val statuses = friends.map { it to FriendsStore.status(it, now) }
    val groups = listOf(
        Triple(FriendsStore.State.IN_CLASS, "En cours", RED),
        Triple(FriendsStore.State.FREE, "Libres", GREEN),
        Triple(FriendsStore.State.NO_CLASS, "Pas cours", GREY)
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        groups.forEach { (state, label, color) ->
            val list = statuses.filter { it.second.state == state }
            if (list.isEmpty()) return@forEach
            item {
                Row(Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(8.dp))
                    Text("$label · ${list.size}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = color)
                }
            }
            items(list, key = { it.first.id }) { (f, st) -> FriendRow(f, st, color) { onOpen(f) } }
        }
    }
}

@Composable
private fun FriendRow(friend: Friend, st: FriendsStore.Status, color: Color, onClick: () -> Unit) {
    val (line, icon, badge) = when (st.state) {
        FriendsStore.State.IN_CLASS -> {
            val c = st.current!!
            Triple(listOf(c.title, cleanRoom(c.location)).filter { it.isNotEmpty() }.joinToString(" · "),
                Icons.Outlined.MeetingRoom, "jusqu'à ${hhmm(c.endEpoch)}")
        }
        FriendsStore.State.FREE -> {
            val n = st.next!!
            Triple("Libre jusqu'à ${hhmm(n.startEpoch)}", Icons.Default.Schedule, "puis ${n.title}")
        }
        FriendsStore.State.NO_CLASS -> {
            val n = st.next
            Triple(if (n == null) "Rien de prévu" else "Prochain cours ${dateOf(n.startEpoch).format(SHORT_DAY)} à ${hhmm(n.startEpoch)}",
                Icons.Default.EventAvailable, null)
        }
    }
    ListItem(
        modifier = Modifier.clickable { onClick() },
        leadingContent = {
            Box(Modifier.size(42.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Text(friend.name.take(2).uppercase(), fontWeight = FontWeight.Bold, color = color)
            }
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(friend.name, fontWeight = FontWeight.SemiBold)
                if (friend.className.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(friend.className, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        },
        supportingContent = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                    Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (badge != null) Text(badge, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) }
    )
}

// ---------------- Onglet Créneaux communs ----------------

@Composable
private fun CommonSlotsTab(friends: List<Friend>, myCourses: List<CourseEntity>, now: Long, accent: Color, version: Any) {
    val context = LocalContext.current
    var selected by remember(friends) { mutableStateOf(friends.map { it.id }.toSet()) }
    val prefs = remember { context.getSharedPreferences(AppSettings.PREFS_NAME, android.content.Context.MODE_PRIVATE) }
    val zones = remember { prefs.getStringSet("free_rooms_zones", setOf("Voltaire"))?.toSet() ?: setOf("Voltaire") }
    val zeusVersion = ZeusDirectory.version
    // On recalcule à la minute près, pas à chaque seconde
    val minute = now / 60

    val slots = remember(selected, myCourses, version, minute) {
        val busy = myCourses.map { it.startTimeEpoch to it.endTimeEpoch } +
            selected.flatMap { id -> FriendsStore.events.value[id].orEmpty().map { it.startEpoch to it.endEpoch } }
        FriendsStore.commonSlots(busy, now)
    }
    val rooms = remember(slots, zeusVersion, zones) {
        slots.associateWith { s ->
            val mins = ((s.end - s.start) / 60).toInt().coerceAtMost(120)
            ZeusDirectory.freeRooms(context, zones, s.start, mins).firstOrNull()?.room?.name
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = true, onClick = {}, label = { Text("Moi") }, leadingIcon = { Icon(Icons.Outlined.Person, null, Modifier.size(16.dp)) })
            friends.forEach { f ->
                val on = f.id in selected
                FilterChip(selected = on, onClick = { selected = if (on) selected - f.id else selected + f.id }, label = { Text(f.name) })
            }
        }
        if (slots.isEmpty()) {
            Text("Aucun créneau d'au moins une heure en commun cette semaine.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            slots.groupBy { dateOf(it.start) }.forEach { (day, list) ->
                item {
                    Text(day.format(DAY).replaceFirstChar { it.uppercase() }, Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = accent)
                }
                items(list) { s ->
                    val hours = (s.end - s.start) / 3600.0
                    ListItem(
                        leadingContent = { Icon(Icons.Default.Schedule, contentDescription = null, tint = GREEN) },
                        headlineContent = { Text("${hhmm(s.start)} – ${hhmm(s.end)}", fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (hours >= 2) "${"%.0f".format(hours)} h libres" else "${((s.end - s.start) / 60)} min libres")
                                rooms[s]?.let { r ->
                                    Text("  ·  ")
                                    Icon(Icons.Outlined.MeetingRoom, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text(r, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

// ---------------- Ajouter un pote ----------------

@Composable
private fun AddFriendDialog(token: String?, onAdd: (String, String, String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var choice by remember { mutableStateOf<ZeusChoice?>(null) }
    var picking by remember { mutableStateOf(false) }
    var qrError by remember { mutableStateOf(false) }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        val parsed = result.contents?.let { FriendsStore.parseQr(it) }
        if (parsed != null) onAdd(parsed.first, parsed.second, parsed.third)
        else if (result.contents != null) qrError = true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
        title = { Text("Ajouter un pote") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Prénom") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { picking = true }, enabled = token != null, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.School, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(choice?.name ?: "Choisir sa classe", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (token == null) Text("Ajoute d'abord ton emploi du temps Zeus pour pouvoir choisir une classe.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                TextButton(onClick = {
                    scan.launch(ScanOptions().setPrompt("Scanne le QR code de ton pote").setBeepEnabled(false).setOrientationLocked(false)
                        .setDesiredBarcodeFormats(ScanOptions.QR_CODE))
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Scanner son QR code")
                }
                if (qrError) Text("Ce QR code ne vient pas d'EpiValastor.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { choice?.let { onAdd(name, it.name, it.url) } }, enabled = name.isNotBlank() && choice != null) { Text("Ajouter") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )

    if (picking && token != null) {
        ZeusPickerDialog(token = token, onPick = { choice = it; picking = false }, onDismiss = { picking = false })
    }
}

// ---------------- Mon QR code ----------------

@Composable
private fun MyQrDialog(myLinks: List<IcsLinkEntity>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(FriendsStore.myName(context)) }
    val link = myLinks.firstOrNull()
    val bitmap: Bitmap? = remember(name, link) {
        if (link == null || name.isBlank()) null else try {
            BarcodeEncoder().encodeBitmap(FriendsStore.qrPayload(name.trim(), link.name, link.url), BarcodeFormat.QR_CODE, 640, 640)
        } catch (e: Exception) { null }
    }
    AlertDialog(
        onDismissRequest = { FriendsStore.setMyName(context, name); onDismiss() },
        title = { Text("Mon QR code") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Ton prénom") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                when {
                    link == null -> Text("Ajoute d'abord ton emploi du temps.")
                    bitmap == null -> Text("Entre ton prénom pour afficher le QR code.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> {
                        Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp)) {
                            Image(bitmap.asImageBitmap(), contentDescription = "QR code", modifier = Modifier.size(220.dp))
                        }
                        Text("Ton pote le scanne depuis Mes potes > Ajouter.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { FriendsStore.setMyName(context, name); onDismiss() }) { Text("Fermer") } }
    )
}

// ---------------- Emploi du temps d'un pote ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FriendTimetableDialog(friend: Friend, events: List<CourseEvent>, now: Long, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    val today = dateOf(now)
    val week = remember(events, today) {
        events.filter { val d = dateOf(it.startEpoch); !d.isBefore(today) && d.isBefore(today.plusDays(7)) }
            .sortedBy { it.startEpoch }.groupBy { dateOf(it.startEpoch) }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(friend.name, fontWeight = FontWeight.Bold)
                            if (friend.className.isNotBlank()) Text(friend.className, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") } },
                    actions = { IconButton(onClick = { confirm = true }) { Icon(Icons.Default.PersonRemove, contentDescription = "Retirer") } }
                )
                if (week.isEmpty()) Text("Pas de cours dans les 7 prochains jours.", Modifier.padding(24.dp))
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    week.forEach { (day, list) ->
                        item {
                            Text(day.format(DAY).replaceFirstChar { it.uppercase() }, Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
                                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        items(list, key = { it.eventKey + it.startEpoch }) { e ->
                            val live = now >= e.startEpoch && now < e.endEpoch
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (live) RED.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                .height(IntrinsicSize.Min)) {
                                Box(Modifier.width(5.dp).fillMaxHeight().background(if (live) RED else MaterialTheme.colorScheme.primary))
                                Column(Modifier.padding(10.dp)) {
                                    Text("${hhmm(e.startEpoch)} – ${hhmm(e.endEpoch)}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    Text(e.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val room = cleanRoom(e.location)
                                    if (room.isNotEmpty()) InfoRow(Icons.Outlined.MeetingRoom, room)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Retirer ${friend.name} ?") },
            text = { Text("Tu pourras le rajouter plus tard.") },
            confirmButton = { TextButton(onClick = onRemove) { Text("Retirer") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } }
        )
    }
}

@Composable
private fun InfoRow(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
