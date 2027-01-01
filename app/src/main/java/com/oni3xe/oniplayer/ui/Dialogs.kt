package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog as ComposeDialog
import com.oni3xe.chromekit.HudBackConfirmDialog
import com.oni3xe.chromekit.HudBackConfirmPanel
import com.oni3xe.chromekit.HudList
import com.oni3xe.chromekit.HudListRow
import com.oni3xe.chromekit.HudRowButton
import com.oni3xe.chromekit.HudTextField
import com.oni3xe.chromekit.HudWindowButtonRow
import com.oni3xe.chromekit.hudPanel
import com.oni3xe.chromekit.rememberHudBackGuard
import com.oni3xe.chromekit.theme.CybrTheme

/**
 * Windows over the page. Their buttons are in-window buttons (launcher style, Segmented default).
 * Back replaces Cancel; the name prompts ask before dropping a typed name (HudBackGuard).
 */
@Composable
fun OniDialogs(dialog: Dialog?, playlists: List<PlaylistView>, a: OniActions) {
    val close = { a.showDialog(null) }
    when (dialog) {
        null -> Unit
        is Dialog.AddTo -> Panel("Add ${dialog.uris.size} to playlist", close, scroll = false) {
            HudList(playlists, Modifier.heightIn(max = if (LocalLandscape.current) 132.dp else 320.dp), key = { it.playlist.id }, scrollbar = true) { p ->
                HudListRow(p.playlist.name, subtitle = "${p.items.size} TRK") { a.addToPlaylist(p.playlist.id, dialog.uris) }
            }
            HudWindowButtonRow(
                listOfNotNull(
                    HudRowButton("New list", onClick = { a.showDialog(Dialog.NewPlaylist(dialog.uris)) }),
                    dialog.uris.singleOrNull()?.let { uri -> HudRowButton("Edit tags", onClick = { a.openTags(uri) }) },
                    HudRowButton("Back", onClick = close),
                ),
            )
        }
        Dialog.ExitConfirm -> ComposeDialog(onDismissRequest = close) { ExitConfirmPanel(onStay = close, onExit = a::exitApp) }
        Dialog.DiscardEdits -> ComposeDialog(onDismissRequest = close) {
            HudBackConfirmPanel(onKeepEditing = close, onDiscard = a::discardAndLeave)
        }
        is Dialog.CropCover -> Unit
        is Dialog.Notice -> Panel("Status", close) {
            val t = CybrTheme.tokens
            Text(dialog.text, style = t.type.data, color = if (dialog.text.startsWith("!!")) t.colors.error else t.colors.cyan)
            HudWindowButtonRow(listOf(HudRowButton("OK", onClick = close)))
        }
        is Dialog.ImportResult -> PlaylistImportDialog(dialog, a)
        is Dialog.NewPlaylist -> NamePrompt("New playlist", "", "Create", close) { a.newPlaylist(it, dialog.uris) }
        is Dialog.Rename -> NamePrompt("Rename playlist", dialog.name, "Rename", close) { a.renamePlaylist(dialog.id, it) }
        is Dialog.PlaylistMenu -> Panel(dialog.name, close) {
            val t = CybrTheme.tokens
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                HudListRow("Edit", subtitle = "REORDER, REMOVE, IMAGE") { a.editPlaylist(dialog.id) }
                HudListRow("Rename") { a.showDialog(Dialog.Rename(dialog.id, dialog.name)) }
                HudListRow("Add to another playlist", subtitle = "APPENDS THIS LIST'S TRACKS") { a.showDialog(Dialog.AppendTo(dialog.id)) }
                HudListRow("Delete", subtitle = "ASKS FIRST") { a.showDialog(Dialog.ConfirmDelete(dialog.id, dialog.name)) }
            }
            HudWindowButtonRow(listOf(HudRowButton("Back", onClick = close)))
        }
        is Dialog.AppendTo -> Panel("Add to another playlist", close, scroll = false) {
            val t = CybrTheme.tokens
            val others = playlists.filter { it.playlist.id != dialog.id }
            Text("Tracks already in the chosen playlist are skipped.", style = t.type.caption, color = t.colors.textMuted)
            if (others.isEmpty()) Text("NO OTHER PLAYLISTS", style = t.type.data, color = t.colors.textMuted)
            HudList(others, Modifier.heightIn(max = if (LocalLandscape.current) 132.dp else 320.dp), key = { it.playlist.id }, scrollbar = true) { pl ->
                HudListRow(pl.playlist.name, subtitle = pl.items.size.toString() + " TRK") { a.appendPlaylistTo(dialog.id, pl.playlist.id) }
            }
            HudWindowButtonRow(listOf(HudRowButton("Back", onClick = close)))
        }
        is Dialog.ConfirmDelete -> Panel("Delete playlist?", close) {
            val t = CybrTheme.tokens
            Text("\"${dialog.name}\" will be deleted. Your music files are not touched.", style = t.type.body, color = t.colors.text)
            HudWindowButtonRow(
                listOf(
                    HudRowButton("Delete", onClick = { a.deletePlaylist(dialog.id) }),
                    HudRowButton("Back", onClick = close),
                ),
            )
        }
    }
}

/** The exit prompt (system Back on the home pane): [onStay] keeps the app open, [onExit] closes it. */
@Composable
fun ExitConfirmPanel(onStay: () -> Unit, onExit: () -> Unit) {
    val t = CybrTheme.tokens
    PanelBody("Exit?") {
        Text("Close the app?", style = t.type.body, color = t.colors.text)
        HudWindowButtonRow(
            listOf(
                HudRowButton("Exit", onClick = onExit),
                HudRowButton("Stay", onClick = onStay),
            ),
        )
    }
}

@Composable
private fun NamePrompt(title: String, initial: String, ok: String, close: () -> Unit, onOk: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    // The dialog's own dismiss (system back, tap outside) goes through the same guard as Back.
    val guard = rememberHudBackGuard(dirty = name != initial, onBack = close, systemBack = false)
    ComposeDialog(onDismissRequest = guard::request) {
        NamePromptPanel(title, name, { name = it }, ok, { onOk(name) }, guard::request)
    }
    HudBackConfirmDialog(guard)
}

/** Body of the name prompt window: the name field, then `[ OK ] [ BACK ]` in-window buttons. */
@Composable
fun NamePromptPanel(title: String, name: String, onName: (String) -> Unit, ok: String, onOk: () -> Unit, onBack: () -> Unit) {
    PanelBody(title) {
        HudTextField(value = name, onValueChange = onName, label = "Name", placeholder = "playlist name", modifier = Modifier.fillMaxWidth())
        HudWindowButtonRow(
            listOf(
                HudRowButton(ok, enabled = name.isNotBlank(), onClick = onOk),
                HudRowButton("Back", onClick = onBack),
            ),
        )
    }
}

@Composable
private fun Panel(title: String, onDismiss: () -> Unit, scroll: Boolean = true, content: @Composable () -> Unit) {
    ComposeDialog(onDismissRequest = onDismiss) { PanelBody(title, scroll, content) }
}

@Composable
internal fun PanelBody(title: String, scroll: Boolean = true, content: @Composable () -> Unit) {
    val t = CybrTheme.tokens
    // A window taller than a sideways screen scrolls inside its frame (windows that hold a list cap it instead).
    Column(
        Modifier.fillMaxWidth().hudPanel().hudSolidPanel().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(t.spacing.l),
        verticalArrangement = Arrangement.spacedBy(t.spacing.m),
    ) {
        Text("// ${title.uppercase()}", style = t.type.header, color = t.colors.red)
        content()
    }
}

@Composable
internal fun PanelBodyImport(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ComposeDialog(onDismissRequest = onDismiss) { PanelBody("Playlist import", scroll = false, content = content) }
}
