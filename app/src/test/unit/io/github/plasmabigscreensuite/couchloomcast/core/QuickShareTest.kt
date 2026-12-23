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
    }

    @Test fun aNamedTvIsNeverReplacedByAnother() {
        // Gone or in need of pairing, picked in the share sheet or set as the default: the person chooses again.
        assertEquals(Target.Review(Reason.CHOOSE_TV), target(listOf(living, bedroom), default = "bedroom", shortcut = "gone"))
        assertEquals(Target.Review(Reason.CHOOSE_TV), target(listOf(living), shortcut = "gone"))
        assertEquals(Target.Review(Reason.CHOOSE_TV), target(listOf(living), default = "gone"))
        assertEquals(Target.Review(Reason.TV_UNUSABLE), target(listOf(living, removed), default = "removed"))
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

    @Test fun aTvThatCantOpenItSaysWhyAtOnce() {
        val one = resolved("resolve-matched.json")
        assertEquals(Decision.Blocked("This TV can’t open that link."), QuickShare.decide(one.copy(candidates = emptyList()), device))
        assertEquals(Decision.Blocked("Music Assistant is not connected."),
            QuickShare.decide(ResolveResponse("", problem = ProblemInfo("provider_unavailable", "Music Assistant is not connected.")), device))
        assertEquals(Decision.Blocked("This TV can’t open that link."), QuickShare.decide(ResolveResponse("", problem = ProblemInfo("no_match")), device))
    }

    @Test fun aPlayerThatCantBeUsedIsNoSilentDefault() {
        val one = resolved("resolve-matched.json")
        val c = one.candidates.single()
        fun decide(vararg players: PlayerOption) = QuickShare.decide(one.copy(candidates = listOf(c.copy(players = players.toList()))), device)
        val stremio = PlayerOption("stremio", "Stremio TV", availability = "uncontrollable")
        assertEquals(Decision.Blocked("Stremio TV is installed but cannot be controlled."), decide(stremio))
        assertEquals("even if the TV called it the default", Decision.Blocked("Stremio TV is installed but cannot be controlled."), decide(stremio.copy(default = true)))
        assertEquals(Decision.Blocked("Stremio TV is installed but cannot be controlled."), decide(PlayerOption("kodi", "Kodi", availability = "missing"), stremio))
        assertEquals(Decision.Blocked("Kodi isn’t installed on this TV."), decide(PlayerOption("kodi", "Kodi", availability = "missing")))
        // Another one can: that is a choice.
        assertEquals(Decision.Review(Reason.NO_PLAYER), decide(stremio, PlayerOption("browser", "Web browser", availability = "ready")))
        assertEquals(Decision.Review(Reason.NO_PLAYER), decide())
        assertEquals(Decision.Send("play_now", "stremio"), decide(stremio.copy(availability = "launchable", default = true)))
    }

    @Test fun anAppThatCantBeControlledIsExplainedInTheTvsWords() {
        val r: ResolveResponse = WireJson.decodeFromJsonElement(Fixtures.response("resolve-uncontrollable.json"))
        assertEquals(Decision.Blocked("Stremio TV is installed but cannot be controlled; its control hook is missing"), QuickShare.decide(r, device))
        assertEquals(Decision.Blocked("Stremio TV is installed but cannot be controlled."), QuickShare.decide(r.copy(problem = ProblemInfo("player_unreachable")), device))
        assertEquals("several, none of which opens", Decision.Blocked(r.problem!!.message), QuickShare.decide(r.copy(candidates = r.candidates + r.candidates), device))
        // One of them can be opened: that is a choice.
        val open = resolved("resolve-matched.json").candidates.single()
        assertEquals(Decision.Review(Reason.PROBLEM), QuickShare.decide(r.copy(candidates = r.candidates + open), device))
    }

    @Test fun aMusicSearchIsSentLikeAnyItem() {
        val one = resolved("resolve-matched.json")
        val search = one.candidates.single().copy(media = Media("music_search", title = "Get Lucky"), players = listOf(PlayerOption("couchside", "Couchside", default = true)))
        assertEquals(Decision.Send("play_now", "couchside"), QuickShare.decide(one.copy(candidates = listOf(search)), device))
    }

    private val searchFirst: ResolveResponse = WireJson.decodeFromJsonElement(Fixtures.response("resolve-music-search.json"))

    @Test fun aSearchInFrontOfOtherMatchesIsSent() {
        assertEquals(2, searchFirst.candidates.size)
        assertEquals(Decision.Send("play_now", "couchside"), QuickShare.decide(searchFirst, device))
        // In doubt, behind a match that would play, or with a problem, the person still chooses.
        assertEquals(Decision.Review(Reason.AMBIGUOUS), QuickShare.decide(searchFirst.copy(ambiguous = true), device))
        assertEquals(Decision.Review(Reason.CHOICES), QuickShare.decide(searchFirst.copy(candidates = searchFirst.candidates.reversed()), device))
        assertEquals(Decision.Review(Reason.PROBLEM), QuickShare.decide(searchFirst.copy(problem = ProblemInfo("drm")), device))
        assertEquals(Decision.Review(Reason.GUEST), QuickShare.decide(searchFirst, You(role = "guest", permissions = Permissions(interrupt = "play_now"))))
    }

    @Test fun aSearchIsNamedAsOne() {
        val (search, track) = searchFirst.candidates.map { it.media }
        assertEquals("June Vale Violet Hour", QuickShareText.title(search))
        assertEquals("Search in Couchside  ·  Spotify", QuickShareText.source(search, "Couchside"))
        assertEquals("Search", QuickShareText.source(search.copy(source = null), null))
        assertEquals("Violet Hour", QuickShareText.title(track))
        assertEquals("Apple Music", QuickShareText.source(track, "Couchside"))
        // Without usable words the title stands in.
        for (ref in listOf("{}", """{"query":" "}""", """{"query":null}""", """{"query":[]}""")) {
            assertEquals(ref, "Violet Hour", QuickShareText.title(search.copy(ref = WireJson.decodeFromString(ref))))
        }
    }
}
