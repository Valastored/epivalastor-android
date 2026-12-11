package com.example.epivalastor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Ce qu'on a choisi dans Zeus : nom affiché et lien ICS correspondant. */
data class ZeusChoice(val name: String, val url: String)

/**
 * Choix d'un emploi du temps comme sur Zeus : classes (arborescence), profs ou salles.
 * Le lien ICS est construit avec le jeton Zeus de l'utilisateur.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZeusPickerDialog(token: String, onPick: (ZeusChoice) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var kind by remember { mutableStateOf(ZeusDirectory.Kind.GROUP) }
    var query by remember { mutableStateOf("") }
    val groups = remember { ZeusDirectory.groups(context) }
    // Dossier ouvert dans l'arborescence (on démarre sur ING1 PARIS, la flèche permet de remonter)
    var parentStack by remember {
        val byId = groups.associateBy { it.id }
        mutableStateOf(listOfNotNull(byId[31], byId[4]))
    }
    val children = remember(groups) { groups.groupBy { it.parentId } }
    val teachers = remember { ZeusDirectory.teacherList(context) }
    val rooms = remember { ZeusDirectory.rooms(context).sortedBy { it.name.lowercase() } }

    fun pick(k: ZeusDirectory.Kind, id: Int, name: String) =
        onPick(ZeusChoice(ZeusDirectory.cleanName(name), ZeusDirectory.icsUrl(k, id, token)))

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text("Choisir un emploi du temps", fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Fermer") } }
                )
                TabRow(selectedTabIndex = kind.ordinal) {
                    ZeusDirectory.Kind.entries.forEach { k ->
                        Tab(selected = kind == k, onClick = { kind = k; query = "" }, text = { Text(k.label) })
                    }
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text("Rechercher") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(12.dp)
                )
                val q = normalizeForSearch(query.trim())

                when (kind) {
                    ZeusDirectory.Kind.GROUP -> {
                        if (q.isNotEmpty()) {
                            // Recherche à plat dans toutes les classes, avec le chemin pour s'y retrouver
                            val byId = groups.associateBy { it.id }
                            fun path(g: ZeusDirectory.Group): String {
                                val names = mutableListOf<String>()
                                var p = g.parentId?.let { byId[it] }
                                while (p != null && p.parentId != null) { names.add(0, p.name); p = p.parentId?.let { byId[it] } }
                                return names.joinToString(" › ")
                            }
                            val found = groups.filter { normalizeForSearch(it.name).contains(q) }
                            LazyColumn(Modifier.fillMaxSize()) {
                                items(found, key = { it.id }) { g ->
                                    ListItem(
                                        headlineContent = { Text(ZeusDirectory.cleanName(g.name)) },
                                        supportingContent = { Text(path(g), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        leadingContent = { Icon(Icons.Default.Groups, null) },
                                        modifier = Modifier.clickable { pick(ZeusDirectory.Kind.GROUP, g.id, g.name) }
                                    )
                                }
                            }
                        } else {
                            val current = parentStack.lastOrNull()
                            val list = if (current == null) children[1].orEmpty() else children[current.id].orEmpty()
                            Column {
                                if (current != null) {
                                    // Fil d'Ariane + choisir le dossier lui-même (ex. toute la promo ING1)
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(onClick = { parentStack = parentStack.dropLast(1) }) {
                                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                                        }
                                        Text(
                                            parentStack.joinToString(" › ") { ZeusDirectory.cleanName(it.name) },
                                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                                            maxLines = 2, overflow = TextOverflow.Ellipsis
                                        )
                                        TextButton(onClick = { pick(ZeusDirectory.Kind.GROUP, current.id, current.name) }) { Text("Choisir") }
                                    }
                                    HorizontalDivider()
                                }
                                LazyColumn(Modifier.fillMaxSize()) {
                                    items(list, key = { it.id }) { g ->
                                        val hasChildren = !children[g.id].isNullOrEmpty()
                                        ListItem(
                                            headlineContent = { Text(ZeusDirectory.cleanName(g.name)) },
                                            leadingContent = { Icon(if (hasChildren) Icons.Default.Folder else Icons.Default.Groups, null) },
                                            trailingContent = {
                                                if (hasChildren) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                                            },
                                            modifier = Modifier.clickable {
                                                if (hasChildren) parentStack = parentStack + g
                                                else pick(ZeusDirectory.Kind.GROUP, g.id, g.name)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    ZeusDirectory.Kind.TEACHER -> {
                        val found = teachers.filter { q.isEmpty() || normalizeForSearch(it.second).contains(q) }
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(found, key = { it.first }) { (id, name) ->
                                ListItem(
                                    headlineContent = { Text(name) },
                                    leadingContent = { Icon(Icons.Default.Person, null) },
                                    modifier = Modifier.clickable { pick(ZeusDirectory.Kind.TEACHER, id, name) }
                                )
                            }
                        }
                    }
                    ZeusDirectory.Kind.ROOM -> {
                        val found = rooms.filter { q.isEmpty() || normalizeForSearch(it.name).contains(q) }
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(found, key = { it.id }) { room ->
                                ListItem(
                                    headlineContent = { Text(room.name) },
                                    supportingContent = {
                                        Text(listOf(if (room.campus == "KB") "Kremlin-Bicêtre" else room.campus, room.typeLabel, "${room.capacity} places")
                                            .joinToString(" · "))
                                    },
                                    leadingContent = { Icon(Icons.Default.MeetingRoom, null) },
                                    modifier = Modifier.clickable { pick(ZeusDirectory.Kind.ROOM, room.id, room.name) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
