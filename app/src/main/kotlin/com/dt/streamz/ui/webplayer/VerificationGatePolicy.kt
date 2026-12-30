package com.dt.streamz.ui.webplayer

/**
 * Text policy for pages that loaded with HTTP 200 but are not playable media.
 *
 * YouTube's anti-bot page is intentionally handled as a failed source. The
 * app must not attempt to solve CAPTCHA or silently collect account
 * credentials; it should stop the wall and keep the user inside the player
 * recovery path instead.
 */
internal object VerificationGatePolicy {
    private val genericMarkers = listOf(
        "enjoy ad-free access",
        "generate your unlock code",
        "unlockr",
        "free 2-day trial",
        "i want to continue with ads",
        "continue with google",
        "disable your ad blocker",
        "adblock detected",
    )

    private val youtubeMarkers = listOf(
        "not a bot",
        "sign in to confirm",
        "confirm you're not a bot",
        "confirm you are not a bot",
        "verify you are human",
        "verify you are a human",
        "unusual traffic",
        "robot check",
        "captcha",
    )

    fun matches(host: String, text: String): Boolean {
        val normalizedText = text.lowercase()
        if (genericMarkers.any(normalizedText::contains)) return true
        if (!isYouTubeHost(host)) return false
        return youtubeMarkers.any(normalizedText::contains)
    }

    fun isYouTubeHost(host: String): Boolean {
        val normalized = host.lowercase().substringBefore(':')
        return normalized == "youtube.com" ||
            normalized.endsWith(".youtube.com") ||
            normalized == "youtube-nocookie.com" ||
            normalized.endsWith(".youtube-nocookie.com")
    }

    fun genericMarkersJavaScript(): String = genericMarkers.toJavaScriptArray()

    fun youtubeMarkersJavaScript(): String = youtubeMarkers.toJavaScriptArray()

    private fun List<String>.toJavaScriptArray(): String = joinToString(", ") { value ->
        "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""
    }
}
