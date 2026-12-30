package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.Extension
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.extension.lyrics_response.LyricsResponse
import dev.brahmkshatriya.echo.extension.lyrics_response.Song
import dev.brahmkshatriya.echo.extension.search_response.GeniusEntity
import dev.brahmkshatriya.echo.extension.search_response.SearchResponse
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.toFeedPage
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Genius lyrics extension for Echo.
 *
 * The `@Extension` identifier must match the `extension("genius_lyrics")` entry in `build.gradle.kts`.
 */
@Extension("genius_lyrics")
val genius = extension {
    val appendBio by settings.switch(
        key = SETTING_APPEND_BIO,
        title = "Append Song Story & Credits",
        default = SETTING_APPEND_BIO_DEFAULT,
        summary = "Appends Genius song meaning, background, and credits below the lyrics.",
    )
    val includeTranslations by settings.switch(
        key = SETTING_INCLUDE_TRANSLATIONS,
        title = "Include Romanized & Translations",
        default = SETTING_INCLUDE_TRANSLATIONS_DEFAULT,
        summary = "Adds Romanized and translated versions to search results when available.",
    )
    val cleanHeaders by settings.switch(
        key = SETTING_CLEAN_HEADERS,
        title = "Clean Section Headers",
        default = SETTING_CLEAN_HEADERS_DEFAULT,
        summary = "Removes section headers like [Verse], [Chorus] for clean lyrics.",
    )
    val customToken by settings.text(
        key = SETTING_CUSTOM_TOKEN,
        title = "Custom Genius API Token",
        default = "",
        hint = "Genius Client Access Token",
        secret = true,
        summary = "Use your own Genius Client Access Token (leave empty for default).",
    )

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    suspend fun httpGet(
        url: String,
        params: List<Pair<String, String>> = emptyList(),
    ): String {
        val token = customToken.value.trim().ifBlank { DEFAULT_GENIUS_API_TOKEN }
        val response = http.get(url) {
            header(AUTH_HEADER, "Bearer $token")
            header("User-Agent", USER_AGENT)
            params.forEach { (name, value) -> parameter(name, value) }
        }
        val body = response.bodyAsText()
        if (response.status.value !in 200..299) {
            throw IllegalStateException(
                "Genius API error: HTTP ${response.status.value} ${response.status.description}"
            )
        }
        return body
    }

    suspend fun fetchSongDetails(songId: Long): Song {
        val responseBody = httpGet(
            url = "${BASE_URL}songs/$songId",
            params = listOf("text_format" to "plain"),
        )
        val parsed: LyricsResponse = json.decodeFromString(responseBody)
        return parsed.response.song
    }

    suspend fun searchHits(query: String): List<GeniusEntity> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        return try {
            val responseBody = httpGet(
                url = "${BASE_URL}search",
                params = listOf("q" to trimmed),
            )
            val parsed: SearchResponse = json.decodeFromString(responseBody)
            parsed.response.hits
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun fetchSearchPage(
        query: String,
        page: Int,
    ): Pair<List<Lyrics>, Boolean> {
        return try {
            val responseBody = httpGet(
                url = "${BASE_URL}search",
                params = listOf(
                    "q" to query,
                    "page" to page.toString(),
                    "per_page" to PAGE_SIZE.toString(),
                ),
            )
            val parsed: SearchResponse = json.decodeFromString(responseBody)
            val hits = parsed.response.hits
            val items = hits.distinctBy { it.result.id }.map {
                Lyrics(
                    id = it.result.id.toString(),
                    title = it.result.title,
                    subtitle = it.result.artists,
                )
            }
            items to (hits.size >= PAGE_SIZE)
        } catch (_: Exception) {
            emptyList<Lyrics>() to false
        }
    }

    suspend fun findTrackLyrics(track: Track): List<Lyrics> {
        val rawTitle = track.title.trim()
        val artistName = track.artists.firstOrNull()?.name?.trim().orEmpty()
        val cleanTitle = cleanTrackTitle(rawTitle)

        // Stage 1: Cleaned Title + Artist
        val primaryQuery = if (artistName.isNotBlank()) "$cleanTitle $artistName" else cleanTitle
        var hits = searchHits(primaryQuery)

        // Stage 2: Fallback to original Title + Artist if cleaned produced nothing
        if (hits.isEmpty() && cleanTitle != rawTitle) {
            val fallbackQuery = if (artistName.isNotBlank()) "$rawTitle $artistName" else rawTitle
            hits = searchHits(fallbackQuery)
        }

        // Stage 3: Fallback to cleaned Title alone (if artist was included initially)
        if (hits.isEmpty() && artistName.isNotBlank() && cleanTitle.isNotBlank()) {
            hits = searchHits(cleanTitle)
        }

        val lyricsList = mutableListOf<Lyrics>()
        if (hits.isNotEmpty()) {
            val topHit = hits.first().result
            lyricsList.add(
                Lyrics(
                    id = topHit.id.toString(),
                    title = topHit.title,
                    subtitle = topHit.artists,
                )
            )

            // Look up translated and Romanized variants for the top match
            if (includeTranslations.value) {
                try {
                    val songDetails = fetchSongDetails(topHit.id)
                    songDetails.translationSongs.forEach { trans ->
                        val langLabel = formatLanguageLabel(trans.language)
                        lyricsList.add(
                            Lyrics(
                                id = trans.id.toString(),
                                title = "[$langLabel] ${trans.title}",
                                subtitle = "Genius Translation",
                            )
                        )
                    }
                } catch (_: Exception) {
                }
            }

            // Append remaining search hits
            hits.drop(1).forEach { hit ->
                lyricsList.add(
                    Lyrics(
                        id = hit.result.id.toString(),
                        title = hit.result.title,
                        subtitle = hit.result.artists,
                    )
                )
            }
        }
        return lyricsList.distinctBy { it.id }
    }

    fun formatLyricsWithStoryAndCredits(
        lyricsText: String,
        song: Song,
    ): String {
        val story = song.description?.plain?.trim()
        val hasStory = !story.isNullOrBlank() && story != "?" && story.length > 15

        val credits = buildList {
            song.album?.name?.takeIf { it.isNotBlank() }?.let { add("Album: $it") }
            song.releaseDate?.takeIf { it.isNotBlank() }?.let { add("Released: $it") }
            val writers = song.writerArtists.mapNotNull { it.name }.filter { it.isNotBlank() }
            if (writers.isNotEmpty()) add("Written by: ${writers.joinToString(", ")}")
            val producers = song.producerArtists.mapNotNull { it.name }.filter { it.isNotBlank() }
            if (producers.isNotEmpty()) add("Produced by: ${producers.joinToString(", ")}")
        }

        if (!hasStory && credits.isEmpty()) {
            return lyricsText
        }

        return buildString {
            append(lyricsText)
            append("\n\n--- About This Song ---\n")
            if (hasStory) {
                append(story)
                append("\n")
            }
            if (credits.isNotEmpty()) {
                if (hasStory) append("\n")
                append(credits.joinToString("\n"))
            }
        }.trim()
    }

    fun extractFromDom(element: JsonElement?): String {
        if (element == null) return ""
        val sb = StringBuilder()

        fun traverse(node: JsonElement) {
            when (node) {
                is JsonPrimitive -> {
                    if (node.isString) sb.append(node.content)
                }

                is JsonArray -> {
                    node.forEach { traverse(it) }
                }

                is JsonObject -> {
                    val tag = node["tag"]?.jsonPrimitive?.contentOrNull
                    if (tag == "br") {
                        sb.append("\n")
                    } else if (tag == "p") {
                        sb.append("\n\n")
                    }
                    node["children"]?.let { traverse(it) }
                }
            }
        }

        traverse(element)
        return sb.toString().trim()
    }

    lyrics {
        forTrack { track, _ ->
            findTrackLyrics(track).toFeedPage()
        }

        search { query, cursor ->
            val trimmedQuery = query.trim()
            if (trimmedQuery.isEmpty()) {
                return@search emptyList<Lyrics>().toFeedPage()
            }
            val page = cursor?.toIntOrNull() ?: 1
            val (items, hasNext) = fetchSearchPage(trimmedQuery, page)
            items.toFeedPage(nextCursor = if (hasNext) (page + 1).toString() else null)
        }

        load { lyrics ->
            val songId = lyrics.id.toLongOrNull()
                ?: return@load lyrics
            val song = fetchSongDetails(songId)

            var rawLyrics = song.lyrics?.plain?.trim()

            if (rawLyrics.isNullOrBlank() && song.lyrics?.dom != null) {
                rawLyrics = extractFromDom(song.lyrics.dom).trim()
            }

            if (rawLyrics.isNullOrBlank()) {
                rawLyrics = if (song.instrumental == true) "[Instrumental]" else ""
            }

            if (cleanHeaders.value && rawLyrics.isNotBlank()) {
                rawLyrics = HEADER_REGEX.replace(rawLyrics, "").trim()
            }

            val finalText = if (appendBio.value && rawLyrics.isNotBlank()) {
                formatLyricsWithStoryAndCredits(rawLyrics, song)
            } else {
                rawLyrics
            }

            lyrics.copy(content = Lyrics.Simple(finalText))
        }
    }
}

private fun cleanTrackTitle(title: String): String {
    var cleaned = title
    cleaned = VIDEO_AUDIO_ANNOTATION_REGEX.replace(cleaned, "")
    cleaned = BRACKETED_REMASTER_REGEX.replace(cleaned, "")
    cleaned = TRAILING_REMASTER_REGEX.replace(cleaned, "")
    cleaned = TRAILING_LIVE_REGEX.replace(cleaned, "")
    cleaned = FEATURING_REGEX.replace(cleaned, "")
    return MULTI_SPACE_REGEX.replace(cleaned, " ").trim()
}

private fun formatLanguageLabel(lang: String?): String {
    if (lang.isNullOrBlank()) return "Translation"
    if (lang.equals("romanization", ignoreCase = true)) return "Romanized"
    val key = lang.substringBefore('-').lowercase()
    val display = LANGUAGE_NAMES[key]
    return if (display != null) "$display Translation"
    else "${lang.replaceFirstChar { it.uppercase() }} Translation"
}

private const val BASE_URL = "https://api.genius.com/"
private const val AUTH_HEADER = "Authorization"
private const val PAGE_SIZE = 20
private const val DEFAULT_GENIUS_API_TOKEN =
    "ZTejoT_ojOEasIkT9WrMBhBQOz6eYKK5QULCMECmOhvwqjRZ6WbpamFe3geHnvp3"
private const val USER_AGENT = "Genius/2.15.0 (Android 14; Mobile)"

private const val SETTING_APPEND_BIO = "append_song_bio"
private const val SETTING_APPEND_BIO_DEFAULT = true

private const val SETTING_CLEAN_HEADERS = "clean_headers"
private const val SETTING_CLEAN_HEADERS_DEFAULT = false

private const val SETTING_INCLUDE_TRANSLATIONS = "include_translations"
private const val SETTING_INCLUDE_TRANSLATIONS_DEFAULT = true

private const val SETTING_CUSTOM_TOKEN = "custom_token"

private val LANGUAGE_NAMES = mapOf(
    "en" to "English",
    "es" to "Spanish",
    "fr" to "French",
    "de" to "German",
    "it" to "Italian",
    "pt" to "Portuguese",
    "nl" to "Dutch",
    "pl" to "Polish",
    "ru" to "Russian",
    "uk" to "Ukrainian",
    "ja" to "Japanese",
    "ko" to "Korean",
    "zh" to "Chinese",
    "ar" to "Arabic",
    "he" to "Hebrew",
    "tr" to "Turkish",
    "hi" to "Hindi",
    "id" to "Indonesian",
    "vi" to "Vietnamese",
    "th" to "Thai",
    "sv" to "Swedish",
    "no" to "Norwegian",
    "da" to "Danish",
    "fi" to "Finnish",
    "cs" to "Czech",
    "el" to "Greek",
    "hu" to "Hungarian",
    "ro" to "Romanian",
    "ca" to "Catalan",
    "tl" to "Tagalog",
)

private val HEADER_REGEX = Regex("""(?m)^\[.*?\]\s*$\n?""")
private val VIDEO_AUDIO_ANNOTATION_REGEX =
    Regex("""(?i)\s*[\[(](official\s*(music\s*)?video|video|audio|lyric\s*video|lyrics|visualizer|mv|hd|hq|4k|extended|bonus\s*track|live(\s*at\s*[^\])]+)?)[\])]""")
private val BRACKETED_REMASTER_REGEX = Regex("""(?i)\s*[\[(]remaster(ed)?(\s*\d+)?[\])]""")
private val TRAILING_REMASTER_REGEX = Regex("""(?i)\s*-\s*remaster(ed)?(\s*\d+)?.*$""")
private val TRAILING_LIVE_REGEX = Regex("""(?i)\s*-\s*live(\s*at\s*.*)?$""")
private val FEATURING_REGEX = Regex("""(?i)\s*[\[(](feat\.?|ft\.?)\s*[^\])]+[\])]""")
private val MULTI_SPACE_REGEX = Regex("""\s+""")
