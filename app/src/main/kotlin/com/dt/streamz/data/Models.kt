package com.dt.streamz.data

enum class MediaKind { Anime, Movie, Series }

data class SearchResult(
    val providerId: String,
    val id: String,
    val title: String,
    val poster: String?,
    val year: Int? = null,
    val kind: MediaKind,
    /** True for an in-progress live broadcast (currently YouTube only). */
    val isLive: Boolean = false,
    /** Optional channel/uploader label for wide video-card metadata. */
    val subtitle: String? = null,
    /** Human-readable upload age for YouTube cards (for example, "2 days ago"). */
    val publishedLabel: String? = null,
    /** Local YouTube resume progress, expressed as 0..1 for the card shelf. */
    val progressFraction: Float? = null,
    /** Wide 16:9 backdrop (TMDb), for the Home hero banner. Null = use poster. */
    val backdrop: String? = null,
    /** Optional catalog status shown before the user opens a title. */
    val availabilityNote: String? = null,
)

data class TitleDetails(
    val providerId: String,
    val id: String,
    val title: String,
    val poster: String?,
    val backdrop: String?,
    val synopsis: String?,
    val year: Int?,
    val kind: MediaKind,
    val episodes: List<Episode>,
    val qualityNote: String? = null,
    /** Optional source-status note shown on the title details screen. */
    val availabilityNote: String? = null,
)

data class Episode(
    val id: String,
    val number: Int,
    val title: String?,
    val thumbnail: String? = null,
    val runtimeSeconds: Int? = null,
    val season: Int = parseSeasonFromId(id),
    val episodeNumber: Int = parseEpisodeNumberFromId(id, number),
    /** Strict filler marker supplied by the provider when the catalog knows it. */
    val isFiller: Boolean = false,
) {
    companion object {
        fun parseSeasonFromId(id: String): Int {
            val lower = id.lowercase()
            if (lower.matches(Regex("s\\d+e\\d+.*"))) {
                val s = lower.substringAfter('s').substringBefore('e').toIntOrNull()
                if (s != null && s in 1..99) return s
            }
            return 1
        }

        fun parseEpisodeNumberFromId(id: String, fallbackNumber: Int): Int {
            val lower = id.lowercase()
            if (lower.matches(Regex("s\\d+e\\d+.*"))) {
                val e = lower.substringAfter('e').toIntOrNull()
                if (e != null && e in 1..999) return e
            }
            return fallbackNumber
        }
    }
}

/** Human-readable position + provider title for every episode surface. */
fun Episode.displayLabel(): String {
    val position = if (season > 1 || episodeNumber != number) {
        "S$season E$episodeNumber"
    } else {
        "Episode $number"
    }
    val name = title?.trim().takeIf { !it.isNullOrBlank() }
    return if (name == null || name.equals(position, ignoreCase = true) ||
        name.equals("Episode $number", ignoreCase = true)
    ) {
        position
    } else {
        "$position · $name"
    }
}

/** Continue-watching entries only store the flat episode number. */
fun WatchEntry.displayEpisodeLabel(): String {
    val name = episodeTitle?.trim().takeIf { !it.isNullOrBlank() }
    return if (name == null || name.equals("Episode $episodeNumber", ignoreCase = true)) {
        "Ep $episodeNumber"
    } else {
        "Ep $episodeNumber · $name"
    }
}


data class StreamSource(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val kind: StreamKind,
    val quality: String? = null,
    val subtitles: List<SubtitleTrack> = emptyList(),
    /** Whether text tracks should start visible for this source. */
    val captionsDefaultOn: Boolean = true,
    val serverLabel: String? = null,
    /**
     * Optional separate audio-only track URL. Modern YouTube only muxes
     * audio+video together at <=360p; for higher quality the video-only and
     * audio-only adaptive streams come separately and must be merged at
     * playback time. When set, [url] is the video-only track and the player
     * merges this audio track alongside it. Null = [url] already carries audio.
     */
    val audioUrl: String? = null,
    /**
     * Pre-built DASH manifest XML for the video track (and [audioDashManifest]
     * for audio). YouTube's adaptive itag URLs, played as a plain progressive
     * GET, make ExoPlayer open ONE long open-ended request that googlevideo
     * throttles below playback bitrate — the stream buffers forever until you
     * seek (a seek opens a fresh ranged request that bursts at full speed).
     * Wrapping each itag URL in a single-segment DASH manifest (NewPipe's
     * YoutubeProgressiveDashManifestCreator) makes ExoPlayer issue short
     * RANGED segment GETs instead, which is what googlevideo expects — killing
     * the start-stall. When set, the player builds a DashMediaSource from this
     * instead of treating [url] as a progressive URI. Null = play [url]/[audioUrl]
     * progressively (non-YouTube, or manifest generation failed → graceful
     * fallback to the old path).
     */
    val dashManifest: String? = null,
    val audioDashManifest: String? = null,
    /**
     * Selectable audio tracks (one best-bitrate track per language) when the
     * source ships multi-language audio — e.g. YouTube auto-dubs. [audioUrl]
     * is the default (English/original) pick; this list lets the player offer
     * an in-player language switch. Empty / single-entry = no choice to offer.
     */
    val audioTracks: List<AudioOption> = emptyList(),
    /**
     * True for a live broadcast (YouTube live, Twitch). The player gives live
     * streams a smaller start buffer + a live target offset so they start a few
     * seconds behind the edge instead of stalling at the live edge waiting for
     * a buffer it can't fill (the "buffers forever until you seek" bug).
     */
    val isLive: Boolean = false,
    /** Explicit HLS audio rendition to select when a source exposes multiple languages. */
    val preferredAudioLanguage: String? = null,
    /** Provider chapter boundary used by the native player for automatic intro skipping. */
    val introStartMs: Long? = null,
    val introEndMs: Long? = null,
    /**
     * Expected on-demand runtime from the title provider, when known. This is
     * metadata, not a claim that the source is playable: the player compares
     * it with the duration reported by the selected embed so a short preview
     * cannot be mistaken for the full title.
     */
    val expectedDurationMs: Long? = null,
)

enum class StreamKind { Hls, Mp4, Dash, DirectEmbed }

/** One selectable audio-only track for the in-player audio-language switch. */
data class AudioOption(
    val url: String,
    /** BCP-47 / ISO language code, e.g. "en", "es". Empty if unknown. */
    val language: String,
    /** Human-readable label shown on the picker chip, e.g. "English". */
    val label: String,
)

data class SubtitleTrack(
    val url: String,
    val language: String,
    val label: String = language,
    /** Explicit MIME type; when null the player infers it from [url]'s suffix. */
    val mimeOverride: String? = null,
)
