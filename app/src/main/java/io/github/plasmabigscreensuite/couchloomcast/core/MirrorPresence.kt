package io.github.plasmabigscreensuite.couchloomcast.core

/**
 * Whether the TV still has mirror [id], read from its state (CONTRACT §6 and §10: the `mirror` block is
 * there while a mirror runs). Only a mirror the same TV has shown before can be gone from it, so a state
 * from before the mirror started, a TV that never sends the block and another TV's state say nothing.
 * While the control connection is down the last state is kept and proves nothing either: the TV may
 * hold the mirror for the phone to come back.
 */
class MirrorPresence(private val id: String) {
    private var tvId: String? = null
    private var interrupted = false

    enum class Gone {
        /** The TV said so over a connection that was up all along. */
        WHILE_CONNECTED,
        /** The phone found out when it was back after a break. */
        WHILE_AWAY,
    }

    /** The phone's latest [state] of the TV and whether it is [online] with it. Null: nothing to conclude. */
    fun update(state: Snapshot?, online: Boolean): Gone? {
        if (!online) interrupted = true
        if (state == null) return null
        if (state.mirror?.mirrorId == id) {
            tvId = state.tv.id
            if (online) interrupted = false
            return null
        }
        if (state.tv.id != tvId) return null
        return if (interrupted) Gone.WHILE_AWAY else Gone.WHILE_CONNECTED
    }
}
