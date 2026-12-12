package com.oni3xe.oniplayer.data

import android.util.Log

enum class RowState { PRESENT, ABSENT, UNREADABLE }

/** [reason] is a short code for the log: listed, probe-exists, not-listed, not-found, denied, bad-uri, folder-unreadable, io-error. */
data class RowClass(val state: RowState, val reason: String)

/** Lean scan log. Tag OniScan: counts at info, per-row reason codes at debug, file names only (never a full path). */
object ScanLog {
    const val TAG = "OniScan"

    fun info(msg: String) { runCatching { Log.i(TAG, msg) } }

    fun row(fileName: String, msg: String) { runCatching { Log.d(TAG, "row=" + fileName.take(60) + " " + msg) } }
}

/**
 * Says for every library row whether its file is there, gone for sure, or just unreadable right now.
 * PRESENT: listed by the walk, or a document that still answers. ABSENT (confirmed): not listed under the root
 * that was walked, not found, or its tree is no longer granted / gone (SecurityException, bad uri).
 * UNREADABLE (kept, never pruned, never blocks the others): under a folder the walk could not list, or an IO
 * error while asking a still-granted provider.
 */
object RowClassifier {
    enum class Probe { EXISTS, NOT_FOUND, DENIED, BAD_URI, IO_ERROR }

    /** The prefix every document of the tree [tree] has: "<tree>/document/". */
    fun rootPrefix(tree: String): String = tree.trimEnd('/') + "/document/"

    private fun treeKey(uri: String) = uri.substringBefore("/document/")

    fun classify(
        rows: List<Track>,
        listed: Set<String>,
        rootPrefix: String?,
        unreadableFolders: Set<String>,
        probe: (String) -> Probe,
    ): Map<String, RowClass> {
        val out = HashMap<String, RowClass>(rows.size * 2)
        val treeVerdict = HashMap<String, Probe>() // DENIED / BAD_URI hold for the whole tree
        for (r in rows) {
            out[r.uri] = when {
                r.uri in listed -> RowClass(RowState.PRESENT, "listed")
                rootPrefix != null && r.uri.startsWith(rootPrefix) ->
                    if (unreadableFolders.any { f -> f.isEmpty() || r.folder == f || r.folder.startsWith("$f/") }) {
                        RowClass(RowState.UNREADABLE, "folder-unreadable")
                    } else {
                        RowClass(RowState.ABSENT, "not-listed")
                    }
                else -> {
                    val tk = treeKey(r.uri)
                    val p = treeVerdict[tk] ?: probe(r.uri).also { if (it == Probe.DENIED || it == Probe.BAD_URI) treeVerdict[tk] = it }
                    when (p) {
                        Probe.EXISTS -> RowClass(RowState.PRESENT, "probe-exists")
                        Probe.NOT_FOUND -> RowClass(RowState.ABSENT, "not-found")
                        Probe.DENIED -> RowClass(RowState.ABSENT, "denied")
                        Probe.BAD_URI -> RowClass(RowState.ABSENT, "bad-uri")
                        Probe.IO_ERROR -> RowClass(RowState.UNREADABLE, "io-error")
                    }
                }
            }
        }
        return out
    }
}
