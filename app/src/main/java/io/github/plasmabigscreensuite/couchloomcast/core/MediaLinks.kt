package io.github.plasmabigscreensuite.couchloomcast.core

/**
 * What the phone knows about the services whose links the TV opens in an app (couchloom-cast
 * `adapters/…/resolvers`, `protocol/fixtures/share/payloads.json`). It is used only to tell a link that
 * names something to play from any other address, and to see that two addresses name the same thing;
 * what a link opens is always the TV's decision.
 */
object MediaLinks {
    /** A link of a known service. [item] identifies what it names, or is null (a profile, a search, the front page). */
    data class Match(val service: String, val item: String?)

    private class Service(val name: String, val hosts: Set<String>, val item: (List<String>, Map<String, String>) -> String?)

    private val imdbId = Regex("""tt\d{5,10}""")

    /** The first of [kinds] in the path together with the segment after it: `movie/603-the-matrix`. */
    private fun after(path: List<String>, vararg kinds: String): String? {
        val i = path.indexOfFirst { it in kinds }
        return path.getOrNull(i + 1)?.takeIf { i >= 0 }?.let { "${path[i]}/$it" }
    }

    /** Any address below the front page of a service that names one thing per page. */
    private fun page(path: List<String>): String? = path.takeIf { it.isNotEmpty() }?.joinToString("/")

    private fun youtube(path: List<String>, q: Map<String, String>): String? = when (path.firstOrNull()) {
        "watch" -> q["v"]
        "shorts", "live", "embed", "v", "e" -> path.getOrNull(1)
        "playlist" -> q["list"]?.let { "list/$it" }
        else -> null
    }

    private val music = arrayOf("track", "album", "playlist", "artist", "song", "episode", "show")
    private val streaming: (List<String>, Map<String, String>) -> String? = { p, _ -> page(p).takeIf { p.size >= 2 } }

    private val services = listOf(
        // A picture from a title's gallery is that picture, not the title.
        Service("IMDb", setOf("imdb.com")) { p, _ ->
            p.getOrNull(p.indexOf("title") + 1)?.takeIf { "title" in p && imdbId.matches(it) && p.none { s -> s.startsWith("mediaviewer") } }
        },
        Service("IMDb", setOf("imdb.to")) { p, _ -> page(p)?.let { "short/$it" } },
        Service("TMDB", setOf("themoviedb.org")) { p, _ -> after(p, "movie", "tv") },
        Service("Trakt", setOf("trakt.tv", "app.trakt.tv")) { p, _ -> page(p).takeIf { p.size >= 2 && p[0] in setOf("movies", "shows") } },
        Service("Letterboxd", setOf("letterboxd.com")) { p, _ -> after(p, "film") },
        Service("Letterboxd", setOf("boxd.it")) { p, _ -> page(p) },
        Service("Netflix", setOf("netflix.com")) { p, _ -> after(p, "title", "watch")?.substringAfter('/') },
        Service("Disney+", setOf("disneyplus.com"), streaming),
        Service("Prime Video", setOf("primevideo.com"), streaming),
        Service("Prime Video", setOf("amazon.com", "amazon.co.uk", "amazon.de", "amazon.ca", "amazon.fr")) { p, _ ->
            page(p).takeIf { p.size >= 3 && p[0] == "gp" && p[1] == "video" }
        },
        Service("Apple TV", setOf("tv.apple.com"), streaming),
        Service("Max", setOf("max.com", "play.max.com", "hbomax.com", "play.hbomax.com"), streaming),
        Service("Hulu", setOf("hulu.com"), streaming),
        Service("JustWatch", setOf("justwatch.com"), streaming),
        Service("Rotten Tomatoes", setOf("rottentomatoes.com"), streaming),
        Service("YouTube Music", setOf("music.youtube.com")) { p, q ->
            when (p.firstOrNull()) { "browse", "channel" -> page(p).takeIf { p.size >= 2 }; else -> youtube(p, q) }
        },
        Service("YouTube", setOf("youtube.com", "youtube-nocookie.com"), ::youtube),
        Service("YouTube", setOf("youtu.be")) { p, _ -> p.firstOrNull() },
        Service("Spotify", setOf("open.spotify.com")) { p, _ -> after(p, *music) },
        Service("Spotify", setOf("spotify.link", "spotify.app.link")) { p, _ -> page(p)?.let { "short/$it" } },
        Service("Apple Music", setOf("music.apple.com")) { p, q -> q["i"]?.let { "song/$it" } ?: after(p, *music)?.let { page(p) } },
        Service("TIDAL", setOf("tidal.com", "listen.tidal.com")) { p, _ -> after(p, *music) },
        Service("Deezer", setOf("deezer.com")) { p, _ -> after(p, *music) },
        Service("Deezer", setOf("link.deezer.com", "deezer.page.link", "dzr.page.link")) { p, _ -> page(p)?.let { "short/$it" } },
        Service("Apple Podcasts", setOf("podcasts.apple.com")) { p, q -> after(p, "podcast")?.let { page(p) + "?" + q["i"] } },
        Service("Pocket Casts", setOf("pca.st", "pocketcasts.com", "play.pocketcasts.com")) { p, _ -> page(p) },
        Service("Overcast", setOf("overcast.fm")) { p, _ -> page(p) },
        Service("Twitch", setOf("twitch.tv", "clips.twitch.tv")) { p, _ -> page(p) },
        Service("Vimeo", setOf("vimeo.com", "player.vimeo.com")) { p, _ -> p.firstOrNull { it.all(Char::isDigit) } },
    )
    private val byHost = services.flatMap { s -> s.hosts.map { it to s } }.toMap()

    private fun bareHost(host: String) = host.removePrefix("www.").removePrefix("m.")

    /** The known service [link] belongs to, or null for any other address. */
    fun match(link: SharedLink): Match? {
        val service = byHost[bareHost(link.host)] ?: return null
        val path = link.url.substringAfter("://").substringBefore('#').substringBefore('?').split('/').drop(1).filter { it.isNotEmpty() }
        return Match(service.name, service.item(path, StartTime.parseParams(link.url.substringAfter('?', "").substringBefore('#'))))
    }

    /** True when [link] names one thing on a known service: a film, a song, a video … */
    fun namesMedia(link: SharedLink): Boolean = match(link)?.item != null

    /**
     * Links that name the same thing once, in order: the mobile and desktop address, `youtu.be` and
     * `watch?v=`, `http` and `https`, with and without a final slash. A start time in any of them is kept.
     */
    fun distinct(links: List<SharedLink>): List<SharedLink> = links.groupBy(::identity).values
        .map { same -> same.firstOrNull { it.startTime != null } ?: same.first() }

    private fun identity(link: SharedLink): String = match(link)?.let { m -> m.item?.let { "${m.service} $it" } }
        ?: (bareHost(link.host) + link.url.substringAfter("://").dropWhile { it !in "/?#" }.removeSuffix("/"))
}

/** Phone apps whose shares carry a link to what is on screen; [name] is what the person reads. */
enum class MediaApp(val title: String, vararg val packages: String) {
    IMDB("IMDb", "com.imdb.mobile"),
    SPOTIFY("Spotify", "com.spotify.music"),
    YOUTUBE_MUSIC("YouTube Music", "com.google.android.apps.youtube.music"),
    YOUTUBE("YouTube", "com.google.android.youtube"),
    NETFLIX("Netflix", "com.netflix.mediaclient"),
    DISNEY("Disney+", "com.disney.disneyplus"),
    PRIME_VIDEO("Prime Video", "com.amazon.avod.thirdpartyclient"),
    APPLE_MUSIC("Apple Music", "com.apple.android.music"),
    TIDAL("TIDAL", "com.aspiro.tidal"),
    DEEZER("Deezer", "deezer.android.app"),
    LETTERBOXD("Letterboxd", "com.letterboxd.letterboxd"),
    TWITCH("Twitch", "tv.twitch.android.app"),
    VIMEO("Vimeo", "com.vimeo.android.videoapp");

    companion object {
        /** The app a package name or a content provider's authority belongs to. */
        fun of(name: String?): MediaApp? = name?.let { n -> entries.firstOrNull { app -> app.packages.any { n == it || n.startsWith("$it.") } } }
    }
}
