package io.github.plasmabigscreensuite.couchloomcast.core

/**
 * Quick share: a shared link goes straight to the TV when there is nothing to choose. Whenever there
 * is a choice (which TV, which match, which player, whether this phone may play it) the person gets
 * the full preview instead, and nothing is sent until they decide.
 */
object QuickShare {
    /** Why a share opens the full app instead of being sent at once. */
    enum class Reason {
        /** Quick share is off in More. */
        OFF,
        /** The share holds several links: the person picks one. */
        SEVERAL_LINKS,
        /** No TV is paired yet. */
        NO_TV,
        /** Several TVs are paired and none is the default for sharing. */
        CHOOSE_TV,
        /** The TV was removed or its identity changed: it needs pairing again. */
        TV_UNUSABLE,
        /** The TV reported a problem (no match, sign-in, DRM …) and offers choices. */
        PROBLEM,
        /** The match needs confirming (several matches, or matched by title only). */
        AMBIGUOUS,
        /** Several candidates. */
        CHOICES,
        /** No default player for the match on this TV. */
        NO_PLAYER,
        /** A guest's cast needs approval on the TV. */
        GUEST,
        /** This phone may not play or ask for this item. */
        NO_PERMISSION,
    }

    /** A paired TV as quick share sees it: usable unless removed or its identity changed. */
    data class TvRef(val tvId: String, val usable: Boolean)

    sealed interface Target {
        data class Tv(val tvId: String) : Target
        data class Review(val reason: Reason) : Target
    }

    /**
     * Which TV a share goes to: the one a direct-share target names, else the default TV for sharing,
     * else the only paired TV. A TV that was named but is gone or needs pairing again is never replaced
     * by another one, and there is no guess between several: the person chooses.
     */
    fun target(tvs: List<TvRef>, enabled: Boolean, defaultTvId: String?, shortcutTvId: String?, links: Int): Target {
        if (!enabled) return Target.Review(Reason.OFF)
        if (links > 1) return Target.Review(Reason.SEVERAL_LINKS)
        if (tvs.isEmpty()) return Target.Review(Reason.NO_TV)
        val named = shortcutTvId ?: defaultTvId
        val tv = (if (named != null) tvs.firstOrNull { it.tvId == named } else tvs.singleOrNull()) ?: return Target.Review(Reason.CHOOSE_TV)
        return if (tv.usable) Target.Tv(tv.tvId) else Target.Review(Reason.TV_UNUSABLE)
    }

    sealed interface Decision {
        /** Send candidate 0 with [action] (the preview's primary action) and the default [player]. */
        data class Send(val action: String, val player: String) : Decision
        data class Review(val reason: Reason) : Decision
        /** The TV can't open this and offers no choice: [message] says why, and nothing is sent. */
        data class Blocked(val message: String) : Decision
    }

    /**
     * Sends only one unambiguous candidate with a default player and an action this phone may use. A search
     * the TV puts first counts as that one, whatever follows it: it plays nothing, and Change shows the rest.
     */
    fun decide(r: ResolveResponse, you: You?): Decision {
        if (r.candidates.isEmpty() || r.previewId == null) return Decision.Blocked(r.problem?.message?.ifBlank { null } ?: NOTHING_FOUND)
        // Nothing on the TV can open any of them now: the TV's own words say why, and Change still offers the queue.
        val unusable = r.candidates.map { blocked(it.players) }
        if (unusable.all { it != null }) return Decision.Blocked(r.problem?.message?.ifBlank { null } ?: unusable.first()!!)
        if (r.problem != null) return Decision.Review(Reason.PROBLEM)
        if (r.ambiguous) return Decision.Review(Reason.AMBIGUOUS)
        val c = r.candidates.first()
        if (r.candidates.size > 1 && !c.media.isSearch) return Decision.Review(Reason.CHOICES)
        val player = c.players.firstOrNull { it.default && it.problem == null } ?: return Decision.Review(Reason.NO_PLAYER)
        if (you?.role == "guest") return Decision.Review(Reason.GUEST)
        val primary = ActionLabels.primary(c.actions, you?.permissions?.interrupt ?: "ask") ?: return Decision.Review(Reason.NO_PERMISSION)
        return Decision.Send(primary.action, player.id)
    }

    /** When none of [players] can be used: what is wrong, of an installed one if there is one. */
    private fun blocked(players: List<PlayerOption>): String? =
        if (players.any { it.problem == null }) null else (players.firstOrNull { it.availability != "missing" } ?: players.firstOrNull())?.problem

    const val NOTHING_FOUND = "This TV can’t open that link."

    /** Statuses a cast can still be taken back from with the cancel call. */
    val cancellable = setOf(Status.AWAITING, Status.QUEUED, Status.OPENING)
}

/** How the quick-share sheet names what was shared; how far it got is [CastProgress]. */
object QuickShareText {
    private val year = Regex("""^(\d{4})\b""")

    /** "Alpine Light (2025)" for films and series whose subtitle starts with the year, a search's words; otherwise the title. */
    fun title(media: Media): String {
        val y = media.subtitle?.let { year.find(it)?.groupValues?.get(1) }
        return if (y != null && media.type in setOf("movie", "series", "episode")) "${media.title} ($y)" else media.label
    }

    /** Where it comes from. A search says that it is one and in which app ([player]): "Search in Couchside  ·  Spotify". */
    fun source(media: Media, player: String?): String? =
        if (media.isSearch) listOfNotNull("Search" + player?.let { " in $it" }.orEmpty(), media.source).joinToString("  ·  ") else media.source
}
