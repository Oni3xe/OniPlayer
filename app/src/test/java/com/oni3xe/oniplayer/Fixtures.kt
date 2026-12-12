package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.Track

fun track(title: String, artist: String, album: String, no: Int = 0, disc: Int = 0, folder: String = "", albumArtist: String = "", ms: Long = 200_000) =
    Track(
        uri = "content://t/${folder}/${title}.flac",
        title = title, artist = artist, album = album, albumArtist = albumArtist,
        trackNo = no, discNo = disc, durationMs = ms, folder = folder, fileName = "$title.flac", size = 1, modified = 1,
    )

/** Seeded fake library for screenshots and library tests. */
val FAKE_TRACKS = listOf(
    track("Chippin' In", "Samurai", "Never Fade Away", 1, folder = "Samurai/Never Fade Away", ms = 211_000),
    track("Black Dog", "Samurai", "Never Fade Away", 2, folder = "Samurai/Never Fade Away", ms = 246_000),
    track("The Ballad of Buck Ravers", "Samurai", "Never Fade Away", 3, folder = "Samurai/Never Fade Away", ms = 189_000),
    track("Resist and Disorder", "Rezodrone", "Night City Radio", 1, folder = "Radio", albumArtist = "Various", ms = 252_000),
    track("Hole in the Sun", "COS MOS", "Night City Radio", 2, folder = "Radio", albumArtist = "Various", ms = 233_000),
    track("Major Crimes", "HEALTH", "Night City Radio", 3, folder = "Radio", albumArtist = "Various", ms = 241_000),
    track("Kill Kill", "Kerry Eurodyne", "Us Cracks", 1, 1, folder = "Kerry", ms = 178_000),
    track("Bait", "Kerry Eurodyne", "Us Cracks", 1, 2, folder = "Kerry", ms = 201_000),
    track("untitled-take-4", "Unknown", "Unknown", folder = "", ms = 64_000),
)
