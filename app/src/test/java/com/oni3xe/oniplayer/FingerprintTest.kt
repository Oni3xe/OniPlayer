package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.ChunkSource
import com.oni3xe.oniplayer.data.Fingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FingerprintTest {
    private fun source(bytes: ByteArray) = ChunkSource { off, len ->
        if (off + len > bytes.size) null else bytes.copyOfRange(off.toInt(), off.toInt() + len)
    }

    private fun file(size: Int, seed: Int = 1) = ByteArray(size) { ((it * 31 + seed) % 251).toByte() }

    @Test fun tagsAreLowercasedTrimmedAndCollapsed() {
        assertEquals(
            Fingerprint.tagKey("  Hello   WORLD ", "The  Artist", " Al ", 3),
            Fingerprint.tagKey("hello world", "the artist", "al", 3),
        )
        assertNotEquals(Fingerprint.tagKey("a", "b", "c", 1), Fingerprint.tagKey("a", "b", "c", 2))
    }

    @Test fun hashIsStableAndSeesBothChunks() {
        val a = file(300_000)
        val h = Fingerprint.chunkHash(a.size.toLong(), source(a))
        assertNotNull(h)
        assertEquals(h, Fingerprint.chunkHash(a.size.toLong(), source(a.copyOf())))
        val midEdit = a.copyOf().also { it[(a.size - Fingerprint.CHUNK) / 2 + 10] = 99 }
        assertNotEquals(h, Fingerprint.chunkHash(a.size.toLong(), source(midEdit)))
        val headEdit = a.copyOf().also { it[5] = 99 }
        assertNotEquals(h, Fingerprint.chunkHash(a.size.toLong(), source(headEdit)))
    }

    @Test fun smallFilesAreHashedWhole() {
        val a = file(1_000)
        assertNotNull(Fingerprint.chunkHash(1_000, source(a)))
        assertNotEquals(Fingerprint.chunkHash(1_000, source(a)), Fingerprint.chunkHash(1_000, source(file(1_000, seed = 2))))
    }

    @Test fun unreadableOrShortReadsGiveNoHash() {
        assertNull(Fingerprint.chunkHash(0, source(ByteArray(0))))
        assertNull(Fingerprint.chunkHash(200_000, ChunkSource { _, _ -> null }))
        // the provider reports a size the file does not have
        assertNull(Fingerprint.chunkHash(300_000, source(file(100_000))))
        assertNull(Fingerprint.chunkHash(300_000, ChunkSource { off, len -> ByteArray(if (off == 0L) len else len - 1) }))
    }
}
