package io.github.plasmabigscreensuite.couchloomcast

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi
import io.github.plasmabigscreensuite.couchloomcast.core.CastStage
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.ShareIntake
import io.github.plasmabigscreensuite.couchloomcast.core.ShareOutcome
import io.github.plasmabigscreensuite.couchloomcast.core.message
import io.github.plasmabigscreensuite.couchloomcast.platform.ShareIntents
import io.github.plasmabigscreensuite.couchloomcast.platform.Shortcuts
import io.github.plasmabigscreensuite.couchloomcast.ui.components.LocalArtworkLoader
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QuickShareActions
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.QuickShareSheet
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.quickShareModel
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import java.lang.ref.WeakReference

/**
 * The share target for everything ("Cast to TV" and each TV's direct-share target). It draws only a sheet
 * over the app the share came from: a link with nothing to choose is sent at once and the sheet follows it
 * until the TV has it open; the full app opens only for files, for a choice, or when the person taps Change.
 */
open class ShareActivity : ComponentActivity() {
    private val app get() = application as CouchloomApplication
    private val controller get() = app.controller
    private val handler = Handler(Looper.getMainLooper())
    private val autoClose = Runnable { close() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(0), navigationBarStyle = SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        // Every sheet shows the one share the controller has. An earlier one, left open with Home, would stay
        // as an empty window over the sharing app and take the taps meant for it.
        shown.get()?.takeIf { it !== this }?.replaced()
        shown = WeakReference(this)
        if (savedInstanceState == null) take(intent)
        // Brought back after Android ended the app: what was sent is sent, and the share is not taken twice.
        else if (controller.ui.value.quick == null) return finish()
        onBackPressedDispatcher.addCallback(this) { close() }
        controller.ui.map { it.quick?.phase to it.quickStage }.distinctUntilChanged().onEach { (phase, stage) -> onStep(phase, stage) }
            .launchIn(lifecycleScope)
        setContent {
            CouchloomTheme {
                CompositionLocalProvider(LocalArtworkLoader provides app.artworkLoader) {
                    val ui by controller.ui.collectAsStateWithLifecycle()
                    ui.quick?.let { q ->
                        QuickShareSheet(quickShareModel(q, ui.command(q.commandId)), QuickShareActions(
                            onUndo = controller::quickUndo, onChange = controller::quickChange, onRemote = ::openRemote,
                            onRetry = controller::quickRetry, onShow = { q.commandId?.let(controller::showOnTv) },
                            onLink = controller::quickOpenLink, onFiles = { q.files?.let { sendFiles(it, q.shortcutTvId) } }, onClose = ::close))
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    override fun onStart() { super.onStart(); controller.acquire(this) }
    override fun onStop() { controller.release(this); super.onStop() }

    override fun onDestroy() {
        handler.removeCallbacks(autoClose)
        super.onDestroy()
    }

    private fun take(i: Intent) {
        val from = referrer?.takeIf { it.scheme == "android-app" }?.host
        val input = ShareIntents.read(i, from)?.let { ShareIntents.withDetails(this, it) } ?: return close()
        val tvId = Shortcuts.tvIdOf(i.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID))
        when (val out = ShareIntake.evaluate(input)) {
            is ShareOutcome.Accepted -> when (val share = out.share) {
                is PendingShare.Links -> controller.quickShare(share, tvId)
                is PendingShare.Files -> sendFiles(share, tvId)
            }
            is ShareOutcome.Choose -> controller.quickShareChoice(out.links, out.files, tvId)
            is ShareOutcome.PictureOnly -> controller.quickSharePicture(out.app, out.files, tvId)
            is ShareOutcome.Rejected -> controller.quickShareRefused(out.reason.message())
        }
    }

    /** Leaves to a newer sheet: the share is that one's now, so it is not cleared. */
    private fun replaced() {
        handler.removeCallbacks(autoClose)
        finish()
    }

    private fun onStep(phase: QuickShareUi.Phase?, stage: CastStage?) {
        if (isFinishing) return
        handler.removeCallbacks(autoClose)
        when {
            phase == QuickShareUi.Phase.REVIEW ->
                handOff(Intent(if (controller.ui.value.quick?.opensPreview == true) MainActivity.ACTION_OPEN_PREVIEW else MainActivity.ACTION_OPEN_SHARE))
            // Only what the TV confirmed leaves by itself: a failure can still follow an accepted command.
            phase == QuickShareUi.Phase.UNDONE || phase == QuickShareUi.Phase.STOPPED ||
                (phase == QuickShareUi.Phase.SENT && stage?.success == true) -> handler.postDelayed(autoClose, AUTO_CLOSE_MS)
        }
    }

    /** Files keep their flow in the app: the source picker and the transfer. */
    private fun sendFiles(files: PendingShare.Files, tvId: String?) {
        try {
            startActivity(ShareIntents.forward(files.items).setAction(MainActivity.ACTION_OPEN_SHARE).setClass(this, MainActivity::class.java))
        } catch (e: SecurityException) {
            // The sharing app gave an address without the right to read it, or took it back.
            return controller.quickShareRefused(ShareOutcome.Reason.NOT_CONTENT_URI.message())
        }
        controller.shareFiles(files, tvId)
        finish()
    }

    /** The full app takes over: the share, or the preview that is already open. */
    private fun handOff(i: Intent) {
        startActivity(i.setClass(this, MainActivity::class.java))
        controller.handOverQuickShare()
        finish()
    }

    private fun openRemote() {
        startActivity(Intent(MainActivity.ACTION_OPEN_REMOTE).setClass(this, MainActivity::class.java))
        close()
    }

    /** Leaves the sheet. A share still being checked is dropped; one already sent stays sent. */
    private fun close() {
        controller.clearQuickShare()
        finish()
    }

    companion object {
        private var shown = WeakReference<ShareActivity>(null)

        /** How long the confirmation stays before the sheet leaves by itself. */
        const val AUTO_CLOSE_MS = 8_000L
    }
}
