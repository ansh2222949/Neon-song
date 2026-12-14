package com.neonsong.app.playback

/** Tracks audible wall time separately from media position. Seeking or starting on a DJ cue
 * must not teach the recommender that the skipped part was listened to. Owned by the main ticker. */
internal class ListeningSession {
    private var track: PlayableTrack? = null
    private var lastAt = 0L
    private var audible = false
    private var heardMs = 0L

    fun sample(current: PlayableTrack?, playing: Boolean, now: Long) {
        if (current !== track && (current == null || current.title != track?.title || current.artist != track?.artist)) {
            heardMs = 0L
        } else if (audible) {
            heardMs += (now - lastAt).coerceAtLeast(0L)
        }
        track = current
        audible = current != null && playing
        lastAt = now
    }

    fun finish(current: PlayableTrack?, now: Long): Long {
        sample(current, false, now)
        track = null
        return heardMs.also { heardMs = 0L }
    }
}
