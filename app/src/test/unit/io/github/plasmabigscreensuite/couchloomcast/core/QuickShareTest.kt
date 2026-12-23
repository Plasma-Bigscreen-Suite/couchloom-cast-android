package io.github.plasmabigscreensuite.couchloomcast.core

import io.github.plasmabigscreensuite.couchloomcast.core.QuickShare.Decision
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShare.Reason
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShare.Target
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShare.TvRef
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.Assert.assertEquals
import org.junit.Test

/** The quick-share decision: which TV, and whether the TV's answer may be sent without asking. */
class QuickShareTest {
    private fun resolved(name: String): ResolveResponse = WireJson.decodeFromJsonElement(Fixtures.response(name))
    private val device = You(role = "device", permissions = Permissions(interrupt = "play_now"))
    private val asking = You(role = "device", permissions = Permissions(interrupt = "ask"))

    private val living = TvRef("living", usable = true)
    private val bedroom = TvRef("bedroom", usable = true)
    private val removed = TvRef("removed", usable = false)

    private fun target(tvs: List<TvRef>, enabled: Boolean = true, default: String? = null, shortcut: String? = null, links: Int = 1) =
        QuickShare.target(tvs, enabled, default, shortcut, links)

    @Test fun theOnlyTvIsTheTarget() = assertEquals(Target.Tv("living"), target(listOf(living)))

    @Test fun severalTvsNeedADefaultOrADirectShareTarget() {
        assertEquals(Target.Review(Reason.CHOOSE_TV), target(listOf(living, bedroom)))
        assertEquals(Target.Review(Reason.CHOOSE_TV), target(listOf(living, bedroom), default = "forgotten"))
        assertEquals(Target.Tv("bedroom"), target(listOf(living, bedroom), default = "bedroom"))
        // The TV picked in the share sheet wins over the default.
        assertEquals(Target.Tv("living"), target(listOf(living, bedroom), default = "bedroom", shortcut = "living"))
        // A direct-share target for a TV that is gone falls back to the usual rule.
        assertEquals(Target.Tv("bedroom"), target(listOf(living, bedroom), default = "bedroom", shortcut = "gone"))
    }

    @Test fun nothingIsSentWhenThereIsAChoiceBeforeResolving() {
        assertEquals(Target.Review(Reason.OFF), target(listOf(living), enabled = false))
        assertEquals(Target.Review(Reason.SEVERAL_LINKS), target(listOf(living), links = 2))
        assertEquals(Target.Review(Reason.NO_TV), target(emptyList()))
        assertEquals(Target.Review(Reason.TV_UNUSABLE), target(listOf(removed)))
        assertEquals(Target.Review(Reason.TV_UNUSABLE), target(listOf(living, removed), shortcut = "removed"))
    }

    @Test fun anExactStremioMatchIsSentWithItsDefaultPlayer() =
        assertEquals(Decision.Send("play_now", "stremio"), QuickShare.decide(resolved("resolve-matched.json"), device))

    @Test fun askingIsStillSent() = assertEquals(Decision.Send("ask", "vacuumtube"), QuickShare.decide(resolved("resolve.json"), asking))

    @Test fun aMatchToConfirmIsNeverSentSilently() {
        assertEquals(Decision.Review(Reason.AMBIGUOUS), QuickShare.decide(resolved("resolve-unconfirmed.json"), device))
        assertEquals(Decision.Review(Reason.PROBLEM), QuickShare.decide(resolved("resolve-choices.json"), device))
    }

    @Test fun everyOtherChoiceGoesToThePreview() {
        val one = resolved("resolve-matched.json")
        val c = one.candidates.single()
        assertEquals(Decision.Review(Reason.NOTHING_FOUND), QuickShare.decide(one.copy(candidates = emptyList()), device))
        assertEquals(Decision.Review(Reason.CHOICES), QuickShare.decide(one.copy(candidates = listOf(c, c)), device))
        assertEquals(Decision.Review(Reason.NO_PLAYER), QuickShare.decide(one.copy(candidates = listOf(c.copy(players = c.players.map { it.copy(default = false) }))), device))
        assertEquals(Decision.Review(Reason.GUEST), QuickShare.decide(one, You(role = "guest", permissions = Permissions(interrupt = "play_now"))))
        // A phone at "ask" can't play this one now, and the TV offers no ask for it.
        assertEquals(Decision.Review(Reason.NO_PERMISSION), QuickShare.decide(one, asking))
        assertEquals(Decision.Review(Reason.NO_PERMISSION), QuickShare.decide(one, null))
        assertEquals(Decision.Review(Reason.NO_PERMISSION), QuickShare.decide(resolved("resolve.json"), You(permissions = Permissions(interrupt = "block"))))
    }

    @Test fun titlesCarryTheYearForFilmsAndSeries() {
        assertEquals("Alpine Light (2025)", QuickShareText.title(resolved("resolve-matched.json").candidates.single().media))
        assertEquals("Alpine Light", QuickShareText.title(resolved("resolve.json").candidates.single().media))
        assertEquals("Alpine Light", QuickShareText.title(Media("movie", title = "Alpine Light")))
        assertEquals("Alpine Light", QuickShareText.title(Media("music_track", title = "Alpine Light", subtitle = "2025 · Single")))
    }

    @Test fun theLineFollowsTheTvsStatus() {
        fun line(status: String?, action: String = "play_now", detail: String? = null) =
            QuickShareText.line(status, action, "Alpine Light (2025)", "Stremio TV", "Living Room TV", detail)
        assertEquals("Opening Alpine Light (2025) in Stremio TV", line(null))
        assertEquals("Asking Living Room TV to play Alpine Light (2025)", line(null, "ask"))
        assertEquals("Living Room TV is asking whether to play Alpine Light (2025)", line(Status.AWAITING))
        assertEquals("Opening Alpine Light (2025) in Stremio TV", line(Status.OPENING))
        assertEquals("Alpine Light (2025) is ready in Stremio TV", line(Status.READY))
        assertEquals("Playing Alpine Light (2025) in Stremio TV", line(Status.PLAYING))
        assertEquals("Alpine Light (2025) is paused in Stremio TV", line(Status.PAUSED))
        assertEquals("Added Alpine Light (2025) to the queue on Living Room TV", line(Status.QUEUED))
        assertEquals("Living Room TV declined Alpine Light (2025)", line(Status.DECLINED))
        assertEquals("Nobody answered on Living Room TV in time", line(Status.EXPIRED))
        assertEquals("Canceled. Nothing plays from this share.", line(Status.CANCELED))
        assertEquals("Alpine Light (2025) has ended", line(Status.ENDED))
        assertEquals("Stremio TV couldn’t open Alpine Light (2025)", line(Status.FAILED))
        assertEquals("Not available in your region", line(Status.FAILED, detail = "Not available in your region"))
        assertEquals("rewinding", line("rewinding"))
    }
}
