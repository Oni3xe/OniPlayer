package com.oni3xe.oniplayer.tags

import java.io.File
import java.security.MessageDigest

/**
 * Original-tag backups in app-private storage (filesDir/tag-backups): one JSON sidecar per file,
 * plus its picture when it had one. [saveIfAbsent] keeps the first backup.
 */
class TagBackupStore(private val dir: File) {
    private fun key(uri: String) = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    private fun jsonFile(uri: String) = File(dir, key(uri) + ".json")

    fun has(uri: String): Boolean = jsonFile(uri).isFile

    fun load(uri: String): TagBackup? = jsonFile(uri).takeIf { it.isFile }?.let { TagBackup.fromJson(it.readText()) }?.takeIf { it.uri == uri }

    fun artwork(backup: TagBackup): ByteArray? = backup.artworkFile?.let { File(dir, it) }?.takeIf { it.isFile }?.readBytes()

    /** Saves the backup unless one exists. Returns true when this call wrote it. */
    fun saveIfAbsent(uri: String, fileName: String, fields: TagFields, artMime: String?, art: ByteArray?, now: Long): Boolean {
        if (has(uri)) return false
        dir.mkdirs()
        val k = key(uri)
        val artName = if (art != null) "$k.art" else null
        if (art != null) atomicWrite(File(dir, artName!!), art)
        val backup = TagBackup(uri, fileName, now, fields.normalized(), artName, if (art != null) artMime ?: "image/jpeg" else null)
        atomicWrite(jsonFile(uri), backup.toJson().toByteArray())
        return true
    }

    /** Moves the backup of [old] to [new] (the file moved or was renamed); its picture is copied under the new key. */
    fun rekey(old: String, new: String, fileName: String) {
        if (old == new) return
        val b = load(old) ?: return
        val art = artwork(b)
        val k = key(new)
        dir.mkdirs()
        val artName = if (art != null) "$k.art" else null
        if (art != null) atomicWrite(File(dir, artName!!), art)
        atomicWrite(jsonFile(new), b.copy(uri = new, fileName = fileName, artworkFile = artName).toJson().toByteArray())
        delete(old)
    }

    fun delete(uri: String) {
        val b = load(uri)
        b?.artworkFile?.let { File(dir, it).delete() }
        jsonFile(uri).delete()
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            check(tmp.renameTo(target)) { "could not save " + target.name }
        }
    }
}
