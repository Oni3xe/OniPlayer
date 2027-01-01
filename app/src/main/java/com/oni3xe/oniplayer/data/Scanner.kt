package com.oni3xe.oniplayer.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.oni3xe.oniplayer.tags.TagBackupStore
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Formats Media3/ExoPlayer plays natively: FLAC, ALAC/M4A, MP3, AAC, OGG/Opus, WAV, AIFF. */
object AudioFormats {
    val extensions = setOf("flac", "alac", "mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "aif", "aiff")
    private val mimes = setOf(
        "audio/flac", "audio/x-flac", "audio/alac", "audio/x-alac", "audio/mpeg", "audio/mp3", "audio/mp4", "audio/x-m4a", "audio/aac",
        "audio/aacp", "audio/ogg", "application/ogg", "audio/opus", "audio/wav", "audio/x-wav", "audio/wave", "audio/aiff", "audio/x-aiff",
    )

    fun isAudio(name: String, mime: String?): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in extensions) return true
        return ext.isEmpty() && mime?.lowercase() in mimes
    }
}

data class FileStamp(val uri: String, val size: Long, val modified: Long)

data class RescanPlan(val add: List<String>, val update: List<String>, val remove: List<String>)

object Rescan {
    /** New files are added, missing ones removed, and files whose size or mtime changed re-read. */
    fun plan(existing: Collection<FileStamp>, found: Collection<FileStamp>): RescanPlan {
        val old = existing.associateBy { it.uri }
        val now = found.associateBy { it.uri }
        val add = now.keys.filter { it !in old }
        val update = now.values.filter { f -> old[f.uri]?.let { it.size != f.size || it.modified != f.modified } == true }.map { it.uri }
        val remove = old.keys.filter { it !in now }
        return RescanPlan(add, update, remove)
    }
}

data class ScanResult(val total: Int, val added: Int, val updated: Int, val removed: Int, val moved: Int = 0, val merged: Int = 0)

/** Reads two 64 KB chunks of a SAF document; null on any failure (never a partial read). */
class SafChunkHasher(private val context: Context) : (String, Long) -> String? {
    override fun invoke(uri: String, size: Long): String? = runCatching {
        context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).use { input ->
                val channel = input.channel
                Fingerprint.chunkHash(size) { offset, length ->
                    val buf = ByteBuffer.allocate(length)
                    channel.position(offset)
                    while (buf.hasRemaining()) if (channel.read(buf) < 0) return@chunkHash null
                    buf.array()
                }
            }
        }
    }.getOrNull()
}

/** Walks a SAF tree (ACTION_OPEN_DOCUMENT_TREE, persisted read permission) and syncs Room. */
class Scanner(private val context: Context, private val db: OniDb) {
    private data class Found(val stamp: FileStamp, val name: String, val folder: String)

    private val hasher = SafChunkHasher(context)
    private val backups = TagBackupStore(File(context.filesDir, "tag-backups"))
    private val flag = object : DedupeFlag {
        private val prefs = Prefs(context).raw
        override var version: Int
            get() = prefs.getInt("dedupe_version", 0)
            set(value) { prefs.edit().putInt("dedupe_version", value).apply() }
    }

    /**
     * New files are added and changed ones re-read (saved as they are read, so an interrupted scan keeps its
     * progress). Then every library row gets a verdict (present / absent / unreadable) and [LibraryReconciler]
     * folds gone rows into the file they moved to, by fingerprint, and prunes the rest.
     */
    suspend fun scan(tree: Uri, onProgress: (String) -> Unit = {}): ScanResult = withContext(Dispatchers.IO) {
        val walked = walk(tree, onProgress)
        val files = walked.files
        val dao = db.tracks()
        val existing = dao.all()
        val oldByUri = existing.associateBy { it.uri }
        val byUri = files.associateBy { it.stamp.uri }
        val plan = Rescan.plan(existing.map { FileStamp(it.uri, it.size, it.modified) }, files.map { it.stamp })
        val scanPrefs = Prefs(context).raw
        val needsMetaBackfill = scanPrefs.getInt("meta_version", 0) < 1
        val backfill = if (needsMetaBackfill) {
            existing.filter { it.uri in byUri && it.genre.isEmpty() && it.year.isEmpty() && it.composer.isEmpty() }.map { it.uri }
        } else emptyList()
        val toRead = (plan.add + plan.update + backfill).distinct()
        val addedAt = if (existing.isEmpty()) 0L else System.currentTimeMillis()
        val stats = db.stats()
        val batch = ArrayList<Track>()
        val fresh = HashSet<String>()
        suspend fun flush() {
            if (batch.isEmpty()) return
            dao.upsert(batch.toList())
            batch.filter { it.uri in fresh }.forEach { stats.markAdded(it.uri, addedAt) }
            batch.clear()
        }
        toRead.forEachIndexed { i, uri ->
            val f = byUri.getValue(uri)
            val t = TagRules.toTrack(readTags(Uri.parse(uri)), uri, f.name, f.folder, f.stamp.size, f.stamp.modified)
            val old = oldByUri[uri]
            if (old != null) batch += t.copy(trackId = old.trackId) else { batch += t; fresh += uri }
            if (batch.size >= 100) { flush(); onProgress("TAGS " + (i + 1) + "/" + toRead.size) }
        }
        flush()
        val prefix = RowClassifier.rootPrefix(tree.toString())
        val states = RowClassifier.classify(existing, byUri.keys, prefix, walked.unreadableFolders, ::probe)
        val reconciler = LibraryReconciler(db, hasher, flag) { old, new, name -> backups.rekey(old, new, name) }
        val report = reconciler.reconcile(states, fresh, complete = walked.complete)
        reconciler.backfillHashes(byUri.keys)
        if (needsMetaBackfill && walked.complete) scanPrefs.edit().putInt("meta_version", 1).apply()
        ScanLog.info("scan files=" + files.size + " added=" + fresh.size + " updated=" + plan.update.size + " walkComplete=" + walked.complete)
        ScanResult(files.size, fresh.size, plan.update.size, report.pruned, report.moved, report.merged)
    }

    /** Asks the provider whether a document outside the walked tree still exists; every failure is classified, none thrown. */
    private fun probe(uri: String): RowClassifier.Probe = try {
        val cursor = context.contentResolver.query(Uri.parse(uri), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
        if (cursor == null) RowClassifier.Probe.NOT_FOUND else cursor.use { if (it.moveToFirst()) RowClassifier.Probe.EXISTS else RowClassifier.Probe.NOT_FOUND }
    } catch (_: SecurityException) {
        RowClassifier.Probe.DENIED
    } catch (_: IllegalArgumentException) {
        RowClassifier.Probe.BAD_URI
    } catch (_: java.io.FileNotFoundException) {
        RowClassifier.Probe.NOT_FOUND
    } catch (_: Exception) {
        RowClassifier.Probe.IO_ERROR
    }

    /** [unreadableFolders]: folder paths ("" = the root) whose listing failed; rows under them are neither pruned nor matched. */
    private class Walked(val files: List<Found>, val unreadableFolders: Set<String>) {
        val complete: Boolean get() = unreadableFolders.isEmpty()
    }

    private fun walk(tree: Uri, onProgress: (String) -> Unit): Walked {
        val out = ArrayList<Found>()
        val unreadable = LinkedHashSet<String>()
        val pending = ArrayDeque<Pair<String, String>>()
        pending += DocumentsContract.getTreeDocumentId(tree) to ""
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        while (pending.isNotEmpty()) {
            val (docId, path) = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            // A folder that cannot be listed is not an empty folder: its rows must be kept, not pruned.
            val listed = try {
                context.contentResolver.query(children, cols, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (!name.startsWith(".")) pending += id to (if (path.isEmpty()) name else "$path/$name")
                        } else if (AudioFormats.isAudio(name, mime)) {
                            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()
                            out += Found(FileStamp(uri, if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4)), name, path)
                        }
                    }
                    true
                } ?: false
            } catch (_: Exception) {
                false
            }
            if (!listed) unreadable += path
            onProgress("FOUND " + out.size)
        }
        return Walked(out, unreadable)
    }

    private fun readTags(uri: Uri): RawTags {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            RawTags(
                title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                albumArtist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                track = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                disc = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
                durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
                genre = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE),
                year = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                    ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE),
                composer = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER),
            )
        } catch (_: Exception) {
            RawTags()
        } finally {
            runCatching { r.release() }
        }
    }
}
