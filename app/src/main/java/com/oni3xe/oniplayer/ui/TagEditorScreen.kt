package com.oni3xe.oniplayer.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oni3xe.chromekit.HudEmptyState
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.tags.ArtworkChange
import com.oni3xe.oniplayer.tags.TagField

/** Common genres offered as one-tap suggestions (the current genre is left out). */
val GENRE_SUGGESTIONS = listOf("Darksynth", "Synthwave", "Cyberpunk", "Ambient", "Industrial", "Electronic", "Techno", "Rock", "Metal", "Hip-Hop", "Jazz", "Classical")

/** Suggestions for the genre field: prefix matches first, at most [max]. */
fun genreSuggestions(current: String, max: Int = 3): List<String> {
    val c = current.trim()
    val pool = GENRE_SUGGESTIONS.filterNot { it.equals(c, ignoreCase = true) }
    val pre = if (c.isEmpty()) emptyList() else pool.filter { it.startsWith(c.take(2), ignoreCase = true) }
    return (pre + pool).distinct().take(max)
}

/**
 * Tag editor (design 06): artwork with replace / folder image / remove, the file path, framed
 * fields (modified ones turn cyan and show the old value), genre suggestions, a diff summary,
 * backup and album-wide options, then [ REVERT ] / WRITE TAGS. Writes go to the real file.
 */
@Composable
fun TagEditorScreen(e: EditorUi?, lib: Library, a: OniActions) {
    val t = CybrTheme.tokens
    val track = e?.let { lib.byUri[it.uri] }
    val album = track?.let { lib.album(Library.albumKey(it)) }
    Page(
        "Edit tags",
        dock = {},
        status = {
            if (track != null && track.trackNo > 0) Text("TRK " + "%02d".format(track.trackNo) + (album?.let { "/" + "%02d".format(it.tracks.size) } ?: ""), style = t.type.data, color = t.colors.cyan)
            CutButton("Esc", height = 30.dp, contentDescription = "Close tag editor", onClick = a::back)
        },
    ) {
        if (e == null || track == null) { HudEmptyState("FILE GONE", Modifier.fillMaxSize()); return@Page }
        if (e.loading) { HudEmptyState("READING TAGS", Modifier.fillMaxSize()); return@Page }
        if (e.error != null) { HudEmptyState(e.error, Modifier.fillMaxSize()); return@Page }
        val changes = e.changes
        val changed = changes.map { it.field }.toSet()
        val bad = e.invalid.toSet()
        val land = LocalLandscape.current
        val artImage: @Composable () -> Unit = {
                Box(Modifier.size(if (land) 128.dp else 176.dp)) {
                    val bytes = e.art.bytes
                    val img = remember(bytes) { bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
                    when {
                        img != null -> Image(img, contentDescription = "Artwork", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(t.shapes.panel))
                        e.art.change == ArtworkChange.Remove -> HudEmptyState("NO ARTWORK", Modifier.fillMaxSize())
                        else -> AlbumArt(track.uri, Modifier.fillMaxSize(), maxPx = 512)
                    }
                    if (img != null) Text("" + img.width + "×" + img.height + " " + (e.art.mime?.substringAfter('/')?.uppercase() ?: ""), style = t.type.data.copy(fontSize = 8.sp), color = t.colors.cyanDim, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
                }
        }
        val artInfo: @Composable ColumnScope.() -> Unit = {
                    Text("ARTWORK", style = t.type.label, color = t.colors.textMuted)
                    val kb = e.art.bytes?.size?.div(1024)
                    val src = when (e.art.change) {
                        ArtworkChange.Keep -> if (kb != null) "EMBEDDED · $kb KB" else "NONE"
                        ArtworkChange.Remove -> "WILL BE REMOVED"
                        is ArtworkChange.Replace -> e.art.source + " · " + (kb ?: 0) + " KB · PENDING"
                    }
                    Text(src, style = t.type.data.copy(fontSize = 10.sp), color = if (e.art.change == ArtworkChange.Keep) t.colors.cyanDim else t.colors.cyan)
                    CutButton("Replace · file", Modifier.fillMaxWidth(), height = 34.dp, contentDescription = "Replace artwork from a file", onClick = a::replaceArtFromFile)
                    CutButton("Use folder.jpg", Modifier.fillMaxWidth(), height = 34.dp, contentDescription = "Use the folder image", onClick = a::useFolderArt)
                    CutButton("! Remove", Modifier.fillMaxWidth(), height = 34.dp, enabled = e.art.bytes != null || e.art.change != ArtworkChange.Remove, contentDescription = "Remove artwork", onClick = a::removeArt)
        }
        val fieldsBlock: @Composable ColumnScope.() -> Unit = {
            val path = OniViewModel.pathOf(track)
            Text("FILE › " + path, style = t.type.data.copy(fontSize = 9.5.sp), color = t.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = t.spacing.l))
            Column(Modifier.padding(horizontal = t.spacing.l), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) {
                for (f in listOf(TagField.Title, TagField.Artist, TagField.Album, TagField.AlbumArtist)) {
                    TagBox(f, e, f in changed, f in bad, a, Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
                    PairBox("Track #", TagField.Track, TagField.TrackTotal, e, changed, bad, a, Modifier.weight(1f))
                    PairBox("Disc", TagField.Disc, TagField.DiscTotal, e, changed, bad, a, Modifier.weight(1f))
                    TagBox(TagField.Year, e, TagField.Year in changed, TagField.Year in bad, a, Modifier.weight(0.9f))
                }
                TagBox(TagField.Genre, e, TagField.Genre in changed, false, a, Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
                    Text("SUGGEST ›", style = t.type.data.copy(fontSize = 9.sp), color = t.colors.disabled)
                    genreSuggestions(e.edited.genre).forEach { g -> CutChip(g, false, Modifier.weight(chipWeight(g)), contentDescription = "Genre $g") { a.editTag(TagField.Genre, g) } }
                }
                if (changes.isNotEmpty() || e.art.change != ArtworkChange.Keep) {
                    Column(Modifier.fillMaxWidth().cutFrame(6.dp, t.colors.redDeep, t.colors.surface1.copy(alpha = 0.7f)).padding(t.spacing.l), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        changes.forEach { c ->
                            Row {
                                Text("~ " + c.field.label.uppercase() + " ", style = t.type.log, color = t.colors.cyan)
                                Text(c.from.ifEmpty { "∅" }, style = t.type.log, color = t.colors.disabled, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                Text(" → ", style = t.type.log, color = t.colors.textMuted)
                                Text(c.to.ifEmpty { "∅" }, style = t.type.log, color = t.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            }
                        }
                        if (e.art.change != ArtworkChange.Keep) Text("~ ARTWORK → " + if (e.art.change == ArtworkChange.Remove) "REMOVED" else e.art.source, style = t.type.log, color = t.colors.cyan)
                    }
                }
                HudCheck("Keep backup of original tags", e.keepBackup) { a.editorOption(keepBackup = it) }
                val albumWide = changes.any { it.field.albumWide }
                HudCheck("Apply album fields to all " + e.albumTracks + " tracks", e.applyAlbum && e.albumTracks > 1, enabled = e.albumTracks > 1) { a.editorOption(applyAlbum = it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val n = changes.size + if (e.art.change != ArtworkChange.Keep) 1 else 0
                    Text(
                        if (bad.isNotEmpty()) "!! NUMBERS ONLY IN " + bad.joinToString { it.label.uppercase() } else "" + n + (if (n == 1) " FIELD MODIFIED" else " FIELDS MODIFIED") + (if (albumWide && e.applyAlbum) " · ALBUM-WIDE" else ""),
                        style = t.type.label, color = if (bad.isNotEmpty()) t.colors.error else if (n > 0) t.colors.cyan else t.colors.textMuted, modifier = Modifier.weight(1f),
                    )
                    Text(listOf(e.tagKind, e.format).filter { it.isNotEmpty() }.joinToString(" · "), style = t.type.data.copy(fontSize = 9.sp), color = t.colors.disabled)
                }
                if (e.hasBackup) Text("ORIGINAL TAGS BACKED UP · REVERT RESTORES THEM", style = t.type.data.copy(fontSize = 9.sp), color = t.colors.cyanDim)
            }
        }
        if (land) {
            // Sideways: the artwork and its buttons on the left, the fields on the right.
            Row(Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.weight(0.36f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = t.spacing.l, vertical = t.spacing.m), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                    artImage()
                    artInfo()
                }
                Column(Modifier.weight(0.64f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = t.spacing.m, bottom = t.spacing.l), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) { fieldsBlock() }
            }
        } else {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = t.spacing.l), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) {
                Row(Modifier.fillMaxWidth().padding(top = t.spacing.l), horizontalArrangement = Arrangement.spacedBy(t.spacing.xl)) {
                    artImage()
                    Column(Modifier.weight(1f).padding(end = t.spacing.l), verticalArrangement = Arrangement.spacedBy(t.spacing.s), content = artInfo)
                }
                fieldsBlock()
            }
        }
        ActionBar {
            val revertLabel = if (e.dirty) "Revert" else "Restore original"
            CutButton(revertLabel, Modifier.weight(1f), height = 48.dp, enabled = !e.writing && (e.dirty || e.hasBackup), contentDescription = if (e.dirty) "Revert edits" else "Restore original tags", onClick = a::revertTags)
            CutButton(if (e.writing) "Writing…" else "Write tags", Modifier.weight(1.5f), filled = true, height = 48.dp, enabled = !e.writing && e.dirty && bad.isEmpty(), contentDescription = "Write tags", onClick = a::writeTags)
        }
    }
}

/** One framed field: label inside the frame, cyan + "WAS ..." when modified. */
@Composable
private fun TagBox(f: TagField, e: EditorUi, modified: Boolean, invalid: Boolean, a: OniActions, modifier: Modifier, label: String = f.label) {
    val t = CybrTheme.tokens
    var focused by remember { mutableStateOf(false) }
    val frame = when {
        invalid -> t.colors.error
        focused || modified -> t.colors.cyan
        else -> t.colors.redDim
    }
    Column(
        modifier.cutFrame(8.dp, frame, if (modified) t.colors.cyanDeep.copy(alpha = 0.6f) else t.colors.scrim.copy(alpha = 0.4f)).padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label.uppercase() + if (modified) " · MOD" else "", style = t.type.data.copy(fontSize = 9.sp, letterSpacing = 1.sp), color = if (modified || focused) t.colors.cyan else t.colors.textMuted, maxLines = 1)
        BasicTextField(
            value = e.edited[f],
            onValueChange = { a.editTag(f, it) },
            singleLine = true,
            textStyle = t.type.body.copy(color = t.colors.text, fontSize = 17.sp),
            cursorBrush = SolidColor(t.colors.cyan),
            keyboardOptions = if (f.numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
            modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = f.label },
        )
        if (modified && f != TagField.TrackTotal && f != TagField.DiscTotal) {
            Text("WAS " + e.original[f].ifEmpty { "∅ empty" }, style = t.type.data.copy(fontSize = 9.sp, textDecoration = TextDecoration.LineThrough), color = t.colors.disabled, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "03 / 11" pair (track or disc number and total) in one frame. */
@Composable
private fun PairBox(label: String, a1: TagField, a2: TagField, e: EditorUi, changed: Set<TagField>, bad: Set<TagField>, a: OniActions, modifier: Modifier) {
    val t = CybrTheme.tokens
    val mod = a1 in changed || a2 in changed
    val inv = a1 in bad || a2 in bad
    Column(modifier.cutFrame(8.dp, if (inv) t.colors.error else if (mod) t.colors.cyan else t.colors.redDim, if (mod) t.colors.cyanDeep.copy(alpha = 0.6f) else t.colors.scrim.copy(alpha = 0.4f)).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(label.uppercase() + if (mod) " · MOD" else "", style = t.type.data.copy(fontSize = 9.sp, letterSpacing = 1.sp), color = if (mod) t.colors.cyan else t.colors.textMuted, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            for ((i, f) in listOf(a1, a2).withIndex()) {
                if (i == 1) Text(" / ", style = t.type.body.copy(fontSize = 17.sp), color = t.colors.textMuted)
                BasicTextField(
                    value = e.edited[f], onValueChange = { v -> a.editTag(f, v.filter(Char::isDigit).take(4)) }, singleLine = true,
                    textStyle = t.type.body.copy(color = t.colors.text, fontSize = 17.sp), cursorBrush = SolidColor(t.colors.cyan),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).heightIn(min = 28.dp).semantics { contentDescription = if (i == 0) label else "$label total" },
                )
            }
        }
    }
}
