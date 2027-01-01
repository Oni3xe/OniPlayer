package com.oni3xe.oniplayer.playback

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment

/** Parsed ReplayGain tag values for one track (gain in dB, peak in linear 0..2+). */
data class ReplayGainInfo(val gainDb: Float = 0f, val peak: Float? = null)

object ReplayGainParser {
    fun parseGainDb(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().removeSuffix("dB").removeSuffix("db").removeSuffix("DB").trim()
        return cleaned.toFloatOrNull()?.takeIf { it.isFinite() && it in -60f..60f }
    }

    fun parsePeak(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        return raw.trim().toFloatOrNull()?.takeIf { it.isFinite() && it > 0f && it <= 16f }
    }

    /** Prefers track ReplayGain; falls back to album ReplayGain when track tags are absent. */
    fun fromPairs(pairs: List<Pair<String, String>>): ReplayGainInfo? {
        var trackGain: Float? = null
        var trackPeak: Float? = null
        var albumGain: Float? = null
        var albumPeak: Float? = null
        for ((k, v) in pairs) {
            when (k.trim().uppercase()) {
                "REPLAYGAIN_TRACK_GAIN" -> if (trackGain == null) trackGain = parseGainDb(v)
                "REPLAYGAIN_TRACK_PEAK" -> if (trackPeak == null) trackPeak = parsePeak(v)
                "REPLAYGAIN_ALBUM_GAIN" -> if (albumGain == null) albumGain = parseGainDb(v)
                "REPLAYGAIN_ALBUM_PEAK" -> if (albumPeak == null) albumPeak = parsePeak(v)
            }
        }
        return when {
            trackGain != null -> ReplayGainInfo(trackGain, trackPeak)
            albumGain != null -> ReplayGainInfo(albumGain, albumPeak)
            else -> null
        }
    }

    @OptIn(UnstableApi::class)
    fun fromMetadata(metadata: Metadata): ReplayGainInfo? {
        val pairs = ArrayList<Pair<String, String>>()
        for (i in 0 until metadata.length()) {
            when (val e = metadata.get(i)) {
                is VorbisComment -> pairs += e.key to e.value
                is TextInformationFrame -> {
                    val desc = e.description
                    val value = e.values.firstOrNull()
                    if (!desc.isNullOrBlank() && !value.isNullOrBlank()) {
                        pairs += desc to value
                    }
                }
                is InternalFrame -> {
                    if (e.description.isNotBlank() && e.text.isNotBlank()) {
                        pairs += e.description to e.text
                    }
                }
                is MdtaMetadataEntry -> {
                    if (e.typeIndicator == MdtaMetadataEntry.TYPE_INDICATOR_STRING) {
                        val key = e.key.substringAfterLast(':').substringAfterLast('/')
                        val value = String(e.value, Charsets.UTF_8)
                        pairs += key to value
                    }
                }
            }
        }
        return fromPairs(pairs)
    }
}
