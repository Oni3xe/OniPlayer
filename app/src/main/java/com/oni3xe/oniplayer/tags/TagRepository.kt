package com.oni3xe.oniplayer.tags

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.oni3xe.oniplayer.data.OniDb
import com.oni3xe.oniplayer.data.RawTags
import com.oni3xe.oniplayer.data.TagRules
import com.oni3xe.oniplayer.data.Track
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Where each write goes. [direct]: the folder grant allows writing the document. [consent]: API 30+,
 * written through its MediaStore uri after one MediaStore.createWriteRequest prompt ([sender]).
 * [readOnly]: no way to write (the folder was granted read-only; re-pick it to allow edits).
 */
class WriteTargets(val direct: Map<String, Uri>, val consent: Map<String, Uri>, val sender: IntentSender?, val readOnly: List<String>)

/**
 * Reads and writes tags of SAF documents: copy to a temp file, edit with [TagFileIo], verify, copy
 * back, then refresh the library row. Original tags are backed up (once) before the first write.
 */
class TagRepository(private val context: Context, private val db: OniDb) {
    val backups = TagBackupStore(File(context.filesDir, "tag-backups"))
    private val tmpDir get() = File(context.cacheDir, "tag-edit").apply { mkdirs() }

    suspend fun read(uri: String, fileName: String): FileTags = withContext(Dispatchers.IO) {
        val tmp = copyIn(Uri.parse(uri), fileName)
        try { TagFileIo.read(tmp) } finally { tmp.delete() }
    }

    fun targets(uris: List<String>): WriteTargets {
        val direct = LinkedHashMap<String, Uri>()
        val consent = LinkedHashMap<String, Uri>()
        val readOnly = ArrayList<String>()
        for (uri in uris) {
            val u = Uri.parse(uri)
            val granted = context.checkUriPermission(u, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
            if (granted) { direct[uri] = u; continue }
            val media = if (Build.VERSION.SDK_INT >= 30) runCatching { MediaStore.getMediaUri(context, u) }.getOrNull() else null
            if (media != null) consent[uri] = media else readOnly += uri
        }
        val sender: IntentSender? = if (consent.isNotEmpty() && readOnly.isEmpty() && Build.VERSION.SDK_INT >= 30) {
            runCatching { MediaStore.createWriteRequest(context.contentResolver, consent.values.toList()).intentSender }.getOrNull()
        } else null
        if (consent.isNotEmpty() && sender == null) { readOnly += consent.keys; consent.clear() }
        return WriteTargets(direct, consent, sender, readOnly)
    }

    /**
     * Writes [fields] and [artwork] to [track]'s file through [writeUri]. With [keepBackup] the file's
     * current tags are saved first (only if no backup exists yet).
     */
    suspend fun write(track: Track, writeUri: Uri, fields: TagFields, artwork: ArtworkChange, keepBackup: Boolean) = withContext(Dispatchers.IO) {
        val src = Uri.parse(track.uri)
        val tmp = copyIn(src, track.fileName)
        try {
            if (keepBackup && !backups.has(track.uri)) {
                val before = TagFileIo.read(tmp)
                backups.saveIfAbsent(track.uri, track.fileName, before.fields, before.artMime, before.art, System.currentTimeMillis())
            }
            TagFileIo.write(tmp, fields, artwork)
            TagFileIo.read(tmp) // the edited copy must still parse before it replaces the original
            context.contentResolver.openOutputStream(writeUri, "wt")!!.use { out -> tmp.inputStream().use { it.copyTo(out) } }
        } finally {
            tmp.delete()
        }
        refresh(track, fields)
    }

    /** Puts the backed-up tags (and picture) back, then drops the backup. */
    suspend fun restore(track: Track, writeUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val b = backups.load(track.uri) ?: return@withContext false
        val art = backups.artwork(b)
        val change = if (art != null) ArtworkChange.Replace(b.artworkMime ?: "image/jpeg", art) else ArtworkChange.Remove
        write(track, writeUri, b.fields, change, keepBackup = false)
        backups.delete(track.uri)
        true
    }

    /** Pictures next to the file: folder.jpg / cover.jpg / front.jpg (and .png), first match. */
    suspend fun folderImage(treeUri: Uri, track: Track): Pair<String, ByteArray>? = withContext(Dispatchers.IO) {
        runCatching {
            val docId = DocumentsContract.getDocumentId(Uri.parse(track.uri))
            val parentId = docId.substringBeforeLast('/', DocumentsContract.getTreeDocumentId(treeUri))
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            val names = listOf("folder", "cover", "front", "album")
            var best: Pair<String, String>? = null
            context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1)?.lowercase() ?: continue
                    val base = name.substringBeforeLast('.')
                    val ext = name.substringAfterLast('.', "")
                    if (base in names && ext in setOf("jpg", "jpeg", "png")) {
                        if (best == null || names.indexOf(base) < names.indexOf(best!!.second.substringBeforeLast('.'))) best = c.getString(0) to name
                    }
                }
            }
            best?.let { (id, name) ->
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                val bytes = context.contentResolver.openInputStream(uri)?.use { com.oni3xe.oniplayer.ui.readCapped(it, MAX_ART) } ?: return@let null
                (if (name.endsWith("png")) "image/png" else "image/jpeg") to bytes
            }
        }.getOrNull()
    }

    private fun copyIn(uri: Uri, fileName: String): File {
        val ext = fileName.substringAfterLast('.', "").lowercase().ifEmpty { "bin" }
        val tmp = File(tmpDir, UUID.randomUUID().toString() + "." + ext)
        context.contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        return tmp
    }

    private suspend fun refresh(track: Track, fields: TagFields) {
        val u = Uri.parse(track.uri)
        var size = track.size
        var modified = track.modified
        runCatching {
            context.contentResolver.query(u, arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) size = c.getLong(0)
                    if (!c.isNull(1)) modified = c.getLong(1)
                }
            }
        }
        val f = fields.normalized()
        val raw = RawTags(f.title, f.artist, f.album, f.albumArtist, f.track, f.disc, track.durationMs, f.genre, f.year, track.composer)
        // The file's bytes changed, so the stored chunk hash is stale: "" until the next scan recomputes it. The id stays.
        db.tracks().upsert(listOf(TagRules.toTrack(raw, track.uri, track.fileName, track.folder, size, modified).copy(trackId = track.trackId)))
    }

    companion object {
        const val MAX_ART = 8 * 1024 * 1024
    }
}
