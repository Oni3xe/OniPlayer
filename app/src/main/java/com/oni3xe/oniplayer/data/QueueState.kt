package com.oni3xe.oniplayer.data

import java.io.File

/** What survives a restart or force-stop: the queue, where we were, shuffle and repeat. */
data class QueueState(
    val uris: List<String>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeat: Int,
) {
    companion object {
        val EMPTY = QueueState(emptyList(), 0, 0, false, 0)
    }
}

object QueueCodec {
    private const val MAGIC = "ndq1"

    fun encode(s: QueueState): String = buildString {
        append(MAGIC).append('\n')
        append(s.index).append('\n')
        append(s.positionMs).append('\n')
        append(if (s.shuffle) 1 else 0).append('\n')
        append(s.repeat).append('\n')
        s.uris.forEach { append(it).append('\n') }
    }

    fun decode(text: String?): QueueState? {
        val lines = text?.split('\n') ?: return null
        if (lines.size < 5 || lines[0] != MAGIC) return null
        val uris = lines.drop(5).filter { it.isNotBlank() }
        val index = lines[1].toIntOrNull() ?: return null
        return QueueState(
            uris = uris,
            index = if (uris.isEmpty()) 0 else index.coerceIn(0, uris.lastIndex),
            positionMs = (lines[2].toLongOrNull() ?: 0).coerceAtLeast(0),
            shuffle = lines[3] == "1",
            repeat = (lines[4].toIntOrNull() ?: 0).coerceIn(0, 2),
        )
    }
}

/** Atomic file store (write to a temp file, then rename) so a kill mid-write keeps the last state. */
class QueueStore(private val file: File) {
    fun load(): QueueState? = runCatching { if (file.isFile) QueueCodec.decode(file.readText()) else null }.getOrNull()

    @Synchronized
    fun save(state: QueueState) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(QueueCodec.encode(state))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
