package io.github.plasmabigscreensuite.couchloomcast.core

/**
 * Platform-free description of an incoming share, built from ACTION_SEND / ACTION_SEND_MULTIPLE
 * extras and ClipData by [io.github.plasmabigscreensuite.couchloomcast.platform.ShareIntents].
 */
data class ShareInput(
    val action: String,
    val mimeType: String?,
    val text: String?,
    val subject: String?,
    val items: List<SharedItem>,
    /** EXTRA_TITLE: some apps put the link only here. */
    val title: String? = null,
)

/** One stream. [uri] is a content:// URI with a temporary read grant; never persisted. */
data class SharedItem(val uri: String, val mimeType: String?, val displayName: String?, val size: Long?)

sealed interface PendingShare {
    data class Links(val links: List<SharedLink>, val selected: Int = 0) : PendingShare {
        val chosen: SharedLink get() = links[selected.coerceIn(0, links.lastIndex)]
    }
    data class Files(val items: List<SharedItem>) : PendingShare
}

sealed interface ShareOutcome {
    data class Accepted(val share: PendingShare) : ShareOutcome
    data class Rejected(val reason: Reason) : ShareOutcome

    enum class Reason { EMPTY, NO_LINK, UNSUPPORTED_TYPE, NOT_CONTENT_URI, TOO_MANY, TOO_LARGE }
}

object ShareIntake {
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"
    const val MAX_ITEMS = 50
    const val MAX_FILE_BYTES = 8L * 1024 * 1024 * 1024 // the receiver enforces its own, smaller cap

    private val mediaPrefixes = listOf("image/", "video/", "audio/")

    fun isMedia(mime: String?): Boolean = mime != null && mediaPrefixes.any { mime.lowercase().startsWith(it) }

    fun evaluate(input: ShareInput): ShareOutcome {
        if (input.action != ACTION_SEND && input.action != ACTION_SEND_MULTIPLE) {
            return ShareOutcome.Rejected(ShareOutcome.Reason.EMPTY)
        }
        val streams = input.items
        if (streams.isNotEmpty()) {
            if (streams.size > MAX_ITEMS) return ShareOutcome.Rejected(ShareOutcome.Reason.TOO_MANY)
            if (streams.any { !it.uri.startsWith("content://") }) {
                return ShareOutcome.Rejected(ShareOutcome.Reason.NOT_CONTENT_URI)
            }
            val typed = streams.map { it.copy(mimeType = it.mimeType ?: input.mimeType) }
            if (typed.any { !isMedia(it.mimeType) }) return ShareOutcome.Rejected(ShareOutcome.Reason.UNSUPPORTED_TYPE)
            if (typed.any { (it.size ?: 0) > MAX_FILE_BYTES }) return ShareOutcome.Rejected(ShareOutcome.Reason.TOO_LARGE)
            return ShareOutcome.Accepted(PendingShare.Files(typed))
        }
        val text = listOfNotNull(input.text, input.subject, input.title).joinToString("\n")
        if (text.isBlank()) return ShareOutcome.Rejected(ShareOutcome.Reason.EMPTY)
        val links = LinkValidator.extract(text)
        if (links.isEmpty()) return ShareOutcome.Rejected(ShareOutcome.Reason.NO_LINK)
        return ShareOutcome.Accepted(PendingShare.Links(links))
    }
}

/** What the person reads when a share is refused. */
fun ShareOutcome.Reason.message(): String = when (this) {
    ShareOutcome.Reason.NO_LINK -> "There’s no web link in what you shared."
    ShareOutcome.Reason.UNSUPPORTED_TYPE -> "Couchloom Cast can send photos, videos, music and links."
    ShareOutcome.Reason.TOO_MANY -> "That’s too many items at once. Share up to ${ShareIntake.MAX_ITEMS}."
    ShareOutcome.Reason.TOO_LARGE -> "That file is too large to send."
    ShareOutcome.Reason.NOT_CONTENT_URI -> "That app shared a file Couchloom Cast isn’t allowed to read."
    ShareOutcome.Reason.EMPTY -> "Nothing was shared."
}
