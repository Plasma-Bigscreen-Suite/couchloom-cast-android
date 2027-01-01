package io.github.plasmabigscreensuite.couchloomcast.core

/** A move the phone has asked for but the TV has not yet confirmed. */
data class PendingMove(val itemId: String, val before: String?, val baseRevision: Long)

/**
 * The queue as shown on P10: the TV's latest order with at most one optimistic move on top.
 * On `stale_revision` the TV wins: the pending move is dropped and the person is told.
 */
data class QueueView(
    val server: List<QueueItem>,
    val revision: Long,
    val pending: PendingMove? = null,
    val notice: String? = null,
) {
    val items: List<QueueItem> get() = pending?.let { QueueOps.move(server, it.itemId, it.before) } ?: server
    val isPending: Boolean get() = pending != null

    /** Starts a move; returns null if the item cannot move or a move is already in flight. */
    fun beginMove(itemId: String, before: String?): QueueView? {
        if (pending != null) return null
        val item = server.firstOrNull { it.itemId == itemId } ?: return null
        if ("move" !in item.can) return null
        if (before != null && server.none { !it.private && it.itemId == before }) return null
        if (QueueOps.move(server, itemId, before).map { it.itemId } == server.map { it.itemId }) return null
        return copy(pending = PendingMove(itemId, before, revision), notice = null)
    }

    /** The TV refused with stale_revision and sent its current queue. */
    fun conflicted(latest: List<QueueItem>, newRevision: Long): QueueView =
        QueueView(latest, maxOf(newRevision, revision), pending = null,
            notice = "The queue changed on the TV. Showing the latest order.")

    fun failed(message: String): QueueView = copy(pending = null, notice = message)

    /**
     * A snapshot or queue event arrived. A revision newer than the move's base is the TV's answer
     * (the move applied, or another change overtook it): its order wins and the overlay ends. A
     * pending move whose item vanished is moot.
     */
    fun onServer(latest: List<QueueItem>, newRevision: Long): QueueView {
        if (newRevision < revision) return this
        val gone = pending != null && latest.none { it.itemId == pending.itemId }
        val p = pending?.takeIf { !gone && newRevision <= it.baseRevision }
        return copy(server = latest, revision = newRevision, pending = p,
            notice = if (gone) "That item left the queue on the TV." else notice)
    }
}

object QueueOps {
    /**
     * [items] when the TV's queue isn't fully known: shown, but not to be edited. A move names its place by
     * the items around it, and the TV would take it, with a revision that is right, past items nobody here sees.
     */
    fun locked(items: List<QueueItem>): List<QueueItem> = items.map { it.copy(can = emptyList()) }

    /** Moves [itemId] to just before [before] (null = end). */
    fun move(items: List<QueueItem>, itemId: String, before: String?): List<QueueItem> {
        val item = items.firstOrNull { it.itemId == itemId } ?: return items
        val rest = items.filter { it.itemId != itemId }
        if (before == null) return rest + item
        val at = rest.indexOfFirst { it.itemId == before }
        if (at < 0) return items
        return rest.subList(0, at) + item + rest.subList(at, rest.size)
    }

    /** `before` for an accessible "Move up" action, or no-op marker when already first. */
    fun beforeForMoveUp(items: List<QueueItem>, itemId: String): Target? {
        val i = items.indexOfFirst { it.itemId == itemId }
        if (i <= 0) return null
        return Target(items[i - 1].itemId)
    }

    fun beforeForMoveDown(items: List<QueueItem>, itemId: String): Target? {
        val i = items.indexOfFirst { it.itemId == itemId }
        if (i < 0 || i >= items.lastIndex) return null
        return Target(items.getOrNull(i + 2)?.itemId)
    }

    /** `before` for a drag that ends with the item at [toIndex] in the displayed list. */
    fun beforeForIndex(items: List<QueueItem>, itemId: String, toIndex: Int): Target? {
        val from = items.indexOfFirst { it.itemId == itemId }
        if (from < 0 || toIndex == from) return null
        val rest = items.filter { it.itemId != itemId }
        val idx = toIndex.coerceIn(0, rest.size)
        return Target(rest.getOrNull(idx)?.itemId)
    }

    data class Target(val before: String?)
}
