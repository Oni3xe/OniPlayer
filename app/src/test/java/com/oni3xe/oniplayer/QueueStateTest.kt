package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.QueueCodec
import com.oni3xe.oniplayer.data.QueueState
import com.oni3xe.oniplayer.data.QueueStore
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueStateTest {
    private val state = QueueState(
        uris = listOf("content://tree/a%2F1.flac", "content://tree/b.mp3", "content://tree/a%2F1.flac"),
        index = 2,
        positionMs = 61_500,
        shuffle = true,
        repeat = 1,
    )

    @Test
    fun codecRoundTrip() {
        assertEquals(state, QueueCodec.decode(QueueCodec.encode(state)))
        assertEquals(QueueState.EMPTY, QueueCodec.decode(QueueCodec.encode(QueueState.EMPTY)))
    }

    @Test
    fun garbageAndOutOfRangeAreSafe() {
        assertNull(QueueCodec.decode(null))
        assertNull(QueueCodec.decode("hello"))
        assertNull(QueueCodec.decode("ndq1\nx\n0\n0\n0\n"))
        val clamped = QueueCodec.decode("ndq1\n9\n-5\n1\n7\nu1\nu2\n")!!
        assertEquals(1, clamped.index)
        assertEquals(0L, clamped.positionMs)
        assertEquals(2, clamped.repeat)
    }

    @Test
    fun storeSurvivesANewInstance() {
        val dir = Files.createTempDirectory("ndq").toFile()
        val file = File(dir, "queue.txt")
        QueueStore(file).save(state)
        assertEquals(state, QueueStore(file).load())
        QueueStore(file).save(state.copy(index = 0, shuffle = false, repeat = 2))
        assertEquals(state.copy(index = 0, shuffle = false, repeat = 2), QueueStore(file).load())
        assertNull(QueueStore(File(dir, "missing.txt")).load())
        dir.deleteRecursively()
    }
}
