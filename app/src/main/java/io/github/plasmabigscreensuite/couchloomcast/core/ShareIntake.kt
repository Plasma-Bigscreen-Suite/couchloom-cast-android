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
    /** The attached content. */
    val items: List<SharedItem>,
    /** EXTRA_TITLE: some apps put the link only here. */
    val title: String? = null,
    /** EXTRA_HTML_TEXT, or the HTML of the ClipData. */
    val html: String? = null,
    /** Pictures that come only as the preview of a text share (ClipData, no EXTRA_STREAM): never content. */
    val previews: List<SharedItem> = emptyList(),
    /** The package of the sharing app when Android names it. A hint only: an app can claim any. */
    val source: String? = null,
)

/** One stream. [uri] is a content:// URI with a temporary read grant; never persisted. */
data class SharedItem(val uri: String, val mimeType: String?, val displayName: String?, val size: Long?) {
    val authority: String get() = uri.substringAfter("://", "").substringBefore('/')
}

sealed interface PendingShare {
    data class Links(val links: List<SharedLink>, val selected: Int = 0) : PendingShare {
        val chosen: SharedLink get() = links[selected.coerceIn(0, links.lastIndex)]
    }
    data class Files(val items: List<SharedItem>) : PendingShare
}

sealed interface ShareOutcome {
    data class Accepted(val share: PendingShare) : ShareOutcome
    /** The share may mean its link or its files, and only the person knows which. */
    data class Choose(val links: PendingShare.Links, val files: PendingShare.Files) : ShareOutcome
    /** [app] shares links, but this time gave only a picture: it is sent only when the person asks for that. */
    data class PictureOnly(val app: MediaApp, val files: PendingShare.Files) : ShareOutcome
    data class Rejected(val reason: Reason) : ShareOutcome

    enum class Reason { EMPTY, NO_LINK, UNSUPPORTED_TYPE, NOT_CONTENT_URI, TOO_MANY, TOO_LARGE }
}

/**
 * The one classification of every share: does the person mean the link, the files, or is it unclear?
 *
 * - A link that names something on a known service ([MediaLinks.namesMedia]) with one picture that can
 *   be its artwork ([isArtwork]) is the link: posters, logos, thumbnails and album art are how media apps
 *   decorate a link.
 * - The same link with anything else (several pictures, a video, a recording, a photo from the gallery)
 *   is unclear: the person chooses.
 * - Any other link next to files is a caption, and the files are what is shared; unless the app calls the
 *   share text, or the link is of a media service without naming anything, which is unclear again.
 * - Files that can't be sent never stand in the way of a link.
 *
 * Nothing is read from the files for this: only what their provider says about type, name and size.
 */
object ShareIntake {
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"
    const val MAX_ITEMS = 50
    const val MAX_FILE_BYTES = 8L * 1024 * 1024 * 1024 // the receiver enforces its own, smaller cap
    /** Artwork apps attach is well below this; a camera photo is usually above. */
    const val MAX_ARTWORK_BYTES = 3L * 1024 * 1024

    private val mediaPrefixes = listOf("image/", "video/", "audio/")
    /** Providers of the person's own pictures: what comes from here was picked, not added by an app. */
    private val libraries = listOf("com.google.android.apps.photos", "com.android.providers.media", "com.android.externalstorage",
        "com.android.providers.downloads", "app.grapheneos.camera", "com.google.android.apps.docs")
    private const val MEDIA_STORE = "media"
    private val cameraName = Regex("""^(IMG|PXL|DSC|DCIM|MVIMG|Screenshot)[-_ ]?\d.*""", RegexOption.IGNORE_CASE)

    fun isMedia(mime: String?): Boolean = mime != null && mediaPrefixes.any { mime.lowercase().startsWith(it) }

    private fun isText(mime: String?) = mime == null || mime.startsWith("text/", ignoreCase = true)

    fun evaluate(input: ShareInput): ShareOutcome {
        if (input.action != ACTION_SEND && input.action != ACTION_SEND_MULTIPLE) {
            return ShareOutcome.Rejected(ShareOutcome.Reason.EMPTY)
        }
        val text = listOfNotNull(input.text, input.subject, input.title).joinToString("\n")
        // HTML repeats the text with more links around it, so it counts only when the plain fields have none.
        val links = LinkValidator.extract(text).ifEmpty { LinkValidator.extractHtml(input.html) }
        if (input.items.isEmpty()) return when {
            links.isNotEmpty() -> ShareOutcome.Accepted(PendingShare.Links(links))
            text.isBlank() && input.html.isNullOrBlank() && input.previews.isEmpty() -> ShareOutcome.Rejected(ShareOutcome.Reason.EMPTY)
            else -> ShareOutcome.Rejected(ShareOutcome.Reason.NO_LINK)
        }
        val files = files(input)
        if (links.isEmpty()) {
            val app = MediaApp.of(input.source) ?: input.items.firstNotNullOfOrNull { MediaApp.of(it.authority) }
            val single = (files as? ShareOutcome.Accepted)?.share as? PendingShare.Files
            return if (app != null && single != null && isArtwork(input)) ShareOutcome.PictureOnly(app, single) else files
        }
        val asLinks = PendingShare.Links(links)
        val names = links.any(MediaLinks::namesMedia)
        if (files !is ShareOutcome.Accepted || (names && isArtwork(input))) return ShareOutcome.Accepted(asLinks)
        val unclear = names || isText(input.mimeType) || (input.items.size == 1 && links.any { MediaLinks.match(it) != null })
        return if (unclear) ShareOutcome.Choose(asLinks, files.share as PendingShare.Files) else files
    }

    /** One picture that an app may have added to a link: not from the person's library, nor as large or named like a photo. */
    private fun isArtwork(input: ShareInput): Boolean {
        val item = input.items.singleOrNull() ?: return false
        val type = item.mimeType ?: input.mimeType
        return (isText(type) || type!!.startsWith("image/", ignoreCase = true)) &&
            item.authority != MEDIA_STORE && libraries.none { item.authority == it || item.authority.startsWith("$it.") } &&
            (item.size ?: 0) <= MAX_ARTWORK_BYTES && !cameraName.matches(item.displayName ?: "")
    }

    /** The attached files alone: a share to send, or why they can't be sent. */
    private fun files(input: ShareInput): ShareOutcome {
        if (input.items.size > MAX_ITEMS) return ShareOutcome.Rejected(ShareOutcome.Reason.TOO_MANY)
        if (input.items.any { !it.uri.startsWith("content://") }) return ShareOutcome.Rejected(ShareOutcome.Reason.NOT_CONTENT_URI)
        val typed = input.items.map { it.copy(mimeType = it.mimeType ?: input.mimeType) }
        if (typed.any { !isMedia(it.mimeType) }) return ShareOutcome.Rejected(ShareOutcome.Reason.UNSUPPORTED_TYPE)
        if (typed.any { (it.size ?: 0) > MAX_FILE_BYTES }) return ShareOutcome.Rejected(ShareOutcome.Reason.TOO_LARGE)
        return ShareOutcome.Accepted(PendingShare.Files(typed))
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
