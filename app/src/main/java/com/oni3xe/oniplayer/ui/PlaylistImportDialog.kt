package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.HudRowButton
import com.oni3xe.chromekit.HudTextField
import com.oni3xe.chromekit.HudWindowButtonRow
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Track
import com.oni3xe.oniplayer.export.ImportConfidence
import com.oni3xe.oniplayer.export.ImportDecision
import com.oni3xe.oniplayer.export.ImportEntry
import com.oni3xe.oniplayer.export.ImportMatchKind
import com.oni3xe.oniplayer.export.PlaylistImporter

@Composable
internal fun PlaylistImportDialog(dialog: Dialog.ImportResult, a: OniActions) {
    val t = CybrTheme.tokens
    val selected = remember(dialog.session) {
        mutableStateMapOf<Int, Int>().apply {
            dialog.decisions.forEachIndexed { i, d ->
                if (d.confidence == ImportConfidence.High && d.candidates.isNotEmpty()) put(i, d.candidates.first().index)
            }
        }
    }
    var searching by remember(dialog.session) { mutableStateOf<Int?>(null) }
    var saving by remember(dialog.session) { mutableStateOf(false) }
    var confirmDiscard by remember(dialog.session) { mutableStateOf(false) }
    val back = {
        if (!saving) {
            if (dialog.saved) a.showDialog(null)
            else confirmDiscard = !confirmDiscard
        }
    }

    val high = dialog.decisions.count { it.confidence == ImportConfidence.High }
    val review = dialog.decisions.count { it.confidence == ImportConfidence.Medium }
    val none = dialog.decisions.count { it.confidence == ImportConfidence.None }

    // Back asks for confirmation before discarding an unsaved import.
    PanelBodyImport(onDismiss = back) {
        Text(dialog.name.uppercase(), style = t.type.data, color = t.colors.text)
        Text(high.toString() + " matched, " + review + " to review, " + none + " not found", style = t.type.data, color = t.colors.cyan)

        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(t.spacing.s),
        ) {
            items(dialog.entries.size, key = { it }) { i ->
                val e = dialog.entries[i]
                val d = dialog.decisions[i]
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(e.position.toString() + ". " + e.label, style = t.type.data, color = t.colors.text)
                    if (e.path.isNotBlank() && e.path != e.label) {
                        Text(e.path, style = t.type.data, color = t.colors.cyanDim)
                    }
                    val status = when (d.confidence) {
                        ImportConfidence.High -> "MATCHED"
                        ImportConfidence.Medium -> "REVIEW"
                        ImportConfidence.None -> "NOT FOUND"
                    }
                    val best = d.candidates.firstOrNull()
                    Text(
                        status + if (best != null) " · " + best.score + "% · " + kindLabel(best.kind) else "",
                        style = t.type.data,
                        color = if (d.confidence == ImportConfidence.None) t.colors.error else t.colors.cyan,
                    )
                    if (!dialog.saved) {
                        if (d.confidence == ImportConfidence.Medium) {
                            d.candidates.take(3).forEach { c ->
                                val tr = dialog.library.getOrNull(c.index)
                                if (tr != null) {
                                    CandidateRow(tr, c.score.toString() + "% · " + kindLabel(c.kind), selected[i] == c.index) {
                                        selected[i] = c.index
                                        searching = null
                                    }
                                }
                            }
                        } else if (d.confidence == ImportConfidence.High) {
                            val idx = selected[i]
                            val tr = idx?.let { dialog.library.getOrNull(it) }
                            if (tr != null) Text("→ " + trackPath(tr), style = t.type.data, color = t.colors.text)
                        }
                        selected[i]?.let { idx ->
                            if (d.confidence != ImportConfidence.High && d.candidates.none { it.index == idx }) {
                                dialog.library.getOrNull(idx)?.let { Text("SELECTED → " + trackPath(it), style = t.type.data, color = t.colors.cyan) }
                            }
                        }
                        CutButton(
                            if (searching == i) "Close search" else "Search library",
                            Modifier.fillMaxWidth(), height = 36.dp,
                        ) { searching = if (searching == i) null else i }
                        if (searching == i) {
                            ImportSearch(dialog.library, selected[i]) { idx ->
                                selected[i] = idx
                                searching = null
                            }
                        }
                        if (selected[i] != null) {
                            CutButton("Skip this entry", Modifier.fillMaxWidth(), height = 36.dp) {
                                selected.remove(i)
                            }
                        }
                    } else {
                        d.candidates.firstOrNull()?.let { c ->
                            dialog.library.getOrNull(c.index)?.let { Text("→ " + trackPath(it), style = t.type.data, color = t.colors.text) }
                        }
                    }
                }
            }
        }

        if (dialog.saved) {
            HudWindowButtonRow(listOf(HudRowButton("OK", onClick = { a.showDialog(null) })))
        } else {
            val omitted = dialog.entries.size - selected.size
            Text(
                selected.size.toString() + " SELECTED" + if (omitted > 0) " · " + omitted + " WILL NOT BE ADDED" else "",
                style = t.type.data, color = t.colors.text,
            )
            if (confirmDiscard) {
                Text("DISCARD THIS IMPORT?", style = t.type.data, color = t.colors.error)
                HudWindowButtonRow(listOf(
                    HudRowButton("Keep editing", onClick = { confirmDiscard = false }),
                    HudRowButton("Discard import", onClick = { a.showDialog(null) }),
                ))
            } else HudWindowButtonRow(
                listOf(
                    HudRowButton("Save playlist", enabled = !saving, onClick = {
                        saving = true
                        val uris = dialog.entries.indices.mapNotNull { i -> selected[i]?.let { dialog.library.getOrNull(it)?.uri } }
                        a.finishPlaylistImport(dialog.name, uris)
                    }),
                    HudRowButton("Back", enabled = !saving, onClick = back),
                ),
            )
        }
    }
}

@Composable
private fun ImportSearch(library: List<Track>, selected: Int?, pick: (Int) -> Unit) {
    val t = CybrTheme.tokens
    var query by remember { mutableStateOf("") }
    val results = remember(query, library) {
        val q = PlaylistImporter.normalizeMeta(query)
        if (q.isEmpty()) emptyList() else {
            val terms = q.split(' ').filter { it.isNotEmpty() }
            library.indices.asSequence().filter { i ->
                val tr = library[i]
                val hay = PlaylistImporter.normalizeMeta(tr.artist + " " + tr.title + " " + tr.album + " " + trackPath(tr))
                terms.all { hay.contains(it) }
            }.take(30).toList()
        }
    }
    HudTextField(
        value = query, onValueChange = { query = it },
        label = "Find a track", placeholder = "title, artist, album or file",
        modifier = Modifier.fillMaxWidth(),
    )
    if (query.isNotBlank() && results.isEmpty()) {
        Text("NO MATCH IN LIBRARY", style = t.type.data, color = t.colors.error)
    }
    results.forEach { i -> CandidateRow(library[i], if (i == selected) "SELECTED" else "SELECT", i == selected) { pick(i) } }
}

@Composable
private fun CandidateRow(track: Track, detail: String, selected: Boolean, onClick: () -> Unit) {
    val t = CybrTheme.tokens
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(track.artist + " - " + track.title, style = t.type.data, color = t.colors.text)
        Text(trackPath(track) + " · " + detail, style = t.type.data, color = t.colors.cyanDim)
        CutButton(if (selected) "Selected" else "Use this track", Modifier.fillMaxWidth(), selected = selected, height = 36.dp, onClick = onClick)
    }
}

private fun trackPath(t: Track) = if (t.folder.isEmpty()) t.fileName else t.folder + "/" + t.fileName

private fun kindLabel(k: ImportMatchKind): String = when (k) {
    ImportMatchKind.Path -> "PATH"
    ImportMatchKind.RelativePath -> "RELATIVE PATH"
    ImportMatchKind.StrongId -> "MUSIC ID"
    ImportMatchKind.Filename -> "FILENAME"
    ImportMatchKind.Metadata -> "TAGS"
    ImportMatchKind.Fuzzy -> "SIMILAR"
    ImportMatchKind.Manual -> "MANUAL"
}
