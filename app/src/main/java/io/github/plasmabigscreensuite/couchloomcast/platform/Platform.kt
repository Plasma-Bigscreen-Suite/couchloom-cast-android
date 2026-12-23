package io.github.plasmabigscreensuite.couchloomcast.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import io.github.plasmabigscreensuite.couchloomcast.MainActivity
import io.github.plasmabigscreensuite.couchloomcast.R
import io.github.plasmabigscreensuite.couchloomcast.core.ShareInput
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.store.PairedTv

/** Turns an ACTION_SEND / ACTION_SEND_MULTIPLE intent into a platform-free [ShareInput]. */
object ShareIntents {
    fun read(intent: Intent): ShareInput? {
        val action = intent.action ?: return null
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
        val uris = LinkedHashSet<Uri>()
        if (action == Intent.ACTION_SEND) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
        } else {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
        }
        // ClipData carries the same streams with their temporary read grants.
        intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it } }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        return ShareInput(
            action = action,
            mimeType = intent.type,
            text = text,
            subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
            items = uris.map { SharedItem(it.toString(), null, null, null) },
            title = intent.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString(),
        )
    }

    /** Fills in each stream's type, name and size from its provider, so intake can refuse what can't be sent. */
    fun withDetails(context: Context, input: ShareInput): ShareInput = input.copy(items = input.items.map { item ->
        val uri = item.uri.toUri()
        val type = item.mimeType ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val (name, size) = if (item.displayName != null && item.size != null) item.displayName to item.size else runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) null else {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getString)
                    val z = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getLong)
                    n to z
                }
            }
        }.getOrNull() ?: (null to null)
        item.copy(mimeType = type, displayName = item.displayName ?: name, size = item.size ?: size)
    })
}

/** Pinned and sharing shortcuts: remote, link sender and the preferred room. */
object Shortcuts {
    const val SHARE_CATEGORY = "io.github.plasmabigscreensuite.couchloomcast.category.SHARE_TARGET"

    fun canPin(context: Context) = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    private fun open(context: Context, action: String, tvId: String? = null) =
        Intent(context, MainActivity::class.java).setAction(action).apply { tvId?.let { putExtra(MainActivity.EXTRA_TV_ID, it) } }

    fun pinRemote(context: Context) = ShortcutManagerCompat.requestPinShortcut(context,
        ShortcutInfoCompat.Builder(context, "pin-remote").setShortLabel("Remote").setLongLabel("Couchloom Cast remote")
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_remote))
            .setIntent(open(context, MainActivity.ACTION_OPEN_REMOTE)).build(), null)

    fun pinLink(context: Context) = ShortcutManagerCompat.requestPinShortcut(context,
        ShortcutInfoCompat.Builder(context, "pin-link").setShortLabel("Send a link").setLongLabel("Send a link to your TV")
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_link))
            .setIntent(open(context, MainActivity.ACTION_SEND_LINK)).build(), null)

    fun pinRoom(context: Context, tv: PairedTv) = ShortcutManagerCompat.requestPinShortcut(context, room(context, tv), null)

    private fun room(context: Context, tv: PairedTv, rank: Int = 0) =
        ShortcutInfoCompat.Builder(context, "room-${tv.tvId}").setRank(rank).setShortLabel(tv.name.take(24)).setLongLabel("Cast to ${tv.name}")
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_tv))
            .setIntent(open(context, MainActivity.ACTION_OPEN_ROOM, tv.tvId))
            .setCategories(setOf(SHARE_CATEGORY))
            .setLongLived(true)
            .build()

    /**
     * Every usable paired TV as a long-lived sharing shortcut, the preferred one first, so each appears
     * as a direct-share target at the top of the Sharesheet. TVs that are gone are taken out of the
     * system's long-lived cache too.
     */
    fun publishShareTargets(context: Context, tvs: List<PairedTv>) {
        val usable = tvs.filter { !it.revoked && !it.identityChanged }.sortedByDescending { it.preferred }
        val shown = usable.take(ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceAtLeast(1))
        runCatching {
            val gone = ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }.filter { id -> shown.none { id == "room-${it.tvId}" } }
            ShortcutManagerCompat.setDynamicShortcuts(context, shown.mapIndexed { i, tv -> room(context, tv, i) })
            if (gone.isNotEmpty()) ShortcutManagerCompat.removeLongLivedShortcuts(context, gone)
        }
    }

    /** The TV a direct-share target stands for. */
    fun tvIdOf(shortcutId: String?): String? = shortcutId?.takeIf { it.startsWith("room-") }?.removePrefix("room-")
}
