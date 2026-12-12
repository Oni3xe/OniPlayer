package com.oni3xe.oniplayer.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.oni3xe.oniplayer.data.Track

/** mediaId is the SAF URI, so the session can rebuild the playable URI from what a controller sends. */
fun Track.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(uri)
    .setUri(uri)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setAlbumArtist(albumArtist.ifBlank { null })
            .setTrackNumber(trackNo.takeIf { it > 0 })
            .setDiscNumber(discNo.takeIf { it > 0 })
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build(),
    )
    .build()

fun MediaItem.withPlayableUri(): MediaItem =
    if (localConfiguration != null) this else buildUpon().setUri(Uri.parse(mediaId)).build()
