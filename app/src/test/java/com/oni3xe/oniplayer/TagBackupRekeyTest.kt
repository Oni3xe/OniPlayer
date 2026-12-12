package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.tags.TagBackupStore
import com.oni3xe.oniplayer.tags.TagFields
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class TagBackupRekeyTest {
    @Test fun aMovedFileKeepsItsOriginalTagBackup() {
        val dir = Files.createTempDirectory("tb").toFile()
        val store = TagBackupStore(dir)
        store.saveIfAbsent("content://old/a.flac", "a.flac", TagFields(title = "Orig"), "image/png", byteArrayOf(1, 2, 3), 5L)
        store.rekey("content://old/a.flac", "content://new/b.flac", "b.flac")
        assertFalse(store.has("content://old/a.flac"))
        val b = store.load("content://new/b.flac")
        assertNotNull(b)
        assertEquals("Orig", b!!.fields.title)
        assertEquals("b.flac", b.fileName)
        assertTrue(store.artwork(b)!!.contentEquals(byteArrayOf(1, 2, 3)))
        store.rekey("content://none/x.flac", "content://new/y.flac", "y.flac") // nothing to move: no-op
        assertFalse(store.has("content://new/y.flac"))
    }
}
