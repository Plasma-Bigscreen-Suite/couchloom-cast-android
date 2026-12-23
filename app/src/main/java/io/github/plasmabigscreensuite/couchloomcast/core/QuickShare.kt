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
        /** The TV didn't answer in time. */
        OFFLINE,
        /** The TV reported a problem (no match, sign-in, DRM …), possibly with choices. */
        PROBLEM,
        /** The match needs confirming (several matches, or matched by title only). */
        AMBIGUOUS,
        /** Several candidates. */
        CHOICES,
        /** Nothing the TV can open. */
        NOTHING_FOUND,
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
     * Which TV a share goes to. A direct-share target names its TV; otherwise the only paired TV, or
     * the default TV for sharing. Never a guess between several.
     */
    fun target(tvs: List<TvRef>, enabled: Boolean, defaultTvId: String?, shortcutTvId: String?, links: Int): Target {
        if (!enabled) return Target.Review(Reason.OFF)
        if (links > 1) return Target.Review(Reason.SEVERAL_LINKS)
        if (tvs.isEmpty()) return Target.Review(Reason.NO_TV)
        val tv = tvs.firstOrNull { it.tvId == shortcutTvId } ?: tvs.singleOrNull() ?: tvs.firstOrNull { it.tvId == defaultTvId }
            ?: return Target.Review(Reason.CHOOSE_TV)
        return if (tv.usable) Target.Tv(tv.tvId) else Target.Review(Reason.TV_UNUSABLE)
    }

    sealed interface Decision {
        /** Send candidate 0 with [action] (the preview's primary action) and the default [player]. */
        data class Send(val action: String, val player: String) : Decision
        data class Review(val reason: Reason) : Decision
    }

    /** Sends only one unambiguous candidate with a default player and an action this phone may use. */
    fun decide(r: ResolveResponse, you: You?): Decision {
        if (r.problem != null) return Decision.Review(Reason.PROBLEM)
        if (r.ambiguous) return Decision.Review(Reason.AMBIGUOUS)
        val c = r.candidates.singleOrNull() ?: return Decision.Review(if (r.candidates.isEmpty()) Reason.NOTHING_FOUND else Reason.CHOICES)
        val player = c.players.firstOrNull { it.default } ?: return Decision.Review(Reason.NO_PLAYER)
        if (you?.role == "guest") return Decision.Review(Reason.GUEST)
        val primary = ActionLabels.primary(c.actions, you?.permissions?.interrupt ?: "ask") ?: return Decision.Review(Reason.NO_PERMISSION)
        return Decision.Send(primary.action, player.id)
    }

    /** Statuses a cast can still be taken back from with the cancel call. */
    val cancellable = setOf(Status.AWAITING, Status.QUEUED, Status.OPENING)
}

/** The words on the quick-share confirmation. */
object QuickShareText {
    private val year = Regex("""^(\d{4})\b""")

    /** "Alpine Light (2025)" for films and series whose subtitle starts with the year; otherwise the title. */
    fun title(media: Media): String {
        val y = media.subtitle?.let { year.find(it)?.groupValues?.get(1) }
        return if (y != null && media.type in setOf("movie", "series", "episode")) "${media.title} ($y)" else media.title
    }

    /** One line for where the cast stands, from the TV's latest status ([status] null: just sent). */
    fun line(status: String?, action: String, title: String, player: String, tvName: String, detail: String? = null): String = when (status) {
        null -> if (action == "ask") "Asking $tvName to play $title" else "Opening $title in $player"
        Status.AWAITING -> "$tvName is asking whether to play $title"
        Status.OPENING -> "Opening $title in $player"
        Status.READY -> "$title is ready in $player"
        Status.PLAYING -> "Playing $title in $player"
        Status.PAUSED -> "$title is paused in $player"
        Status.QUEUED -> "Added $title to the queue on $tvName"
        Status.DECLINED -> "$tvName declined $title"
        Status.EXPIRED -> "Nobody answered on $tvName in time"
        Status.CANCELED -> "Canceled. Nothing plays from this share."
        Status.ENDED -> "$title has ended"
        Status.FAILED -> detail ?: "$player couldn’t open $title"
        else -> status
    }
}
