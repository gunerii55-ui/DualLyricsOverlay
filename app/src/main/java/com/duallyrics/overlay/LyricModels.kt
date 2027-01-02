package com.duallyrics.overlay

data class LyricLine(
    val timeMs: Long,
    val original: String,
    val turkish: String? = null
)

data class TrackInfo(
    val title: String,
    val artist: String,
    val durationMs: Long,
    val mediaId: String? = null
) {
    val cacheKey: String
        get() = TrackMetadataCleaner.cacheKey(artist, title)
}

data class PlaybackSnapshot(
    val track: TrackInfo? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val updatedAtElapsedMs: Long = 0L,
    val sourcePackage: String? = null
)
