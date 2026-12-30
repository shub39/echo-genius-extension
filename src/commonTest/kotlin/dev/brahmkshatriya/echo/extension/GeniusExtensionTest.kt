package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.testing.EchoTestConfig
import dev.brahmkshatriya.echo.testing.jsonResponse
import dev.brahmkshatriya.echo.testing.test
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class GeniusExtensionTest {

    private fun EchoTestConfig.configureGenius() {
        id = "genius_lyrics"
        packageId = "dev.brahmkshatriya.echo.extension.genius_lyrics"
        name = "Genius"
        version = "1.0.0"

        permissions {
            http("api.genius.com")
        }

        http { request ->
            when {
                request.url.contains("/songs/1063") -> jsonResponse(SONG_JSON)
                request.url.contains("page=1") -> jsonResponse(searchJson(20))
                request.url.contains("page=2") -> jsonResponse(searchJson(1))
                request.url.contains("/search") -> jsonResponse(TRACK_SEARCH_JSON)
                else -> jsonResponse("""{"response":{"hits":[]}}""")
            }
        }
    }

    @Test
    fun registersLyricsCapabilitiesAndSettings() = runTest(timeout = 30.seconds) {
        genius.test(start = true, configure = { configureGenius() }) {
            assertTrue(Capability.LyricsForTrack in extension.capabilities)
            assertTrue(Capability.LyricsSearch in extension.capabilities)
            assertTrue(extension.settingsSchema.isNotEmpty())
        }
    }

    @Test
    fun lyricsForTrackCleansDirtyTitleAndIncludesTranslations() = runTest(timeout = 30.seconds) {
        genius.test(start = true, configure = { configureGenius() }) {
            val track = Track(
                id = "track-1",
                title = "Bohemian Rhapsody (Official Video) [Remastered 2011]",
                artists = listOf(Artist("artist-1", "Queen")),
            )

            val page = extension.lyricsForTrack(track)

            assertTrue(page.items.isNotEmpty(), "Expected lyrics candidates")
            assertEquals("1063", page.items.first().id)
            assertEquals("Bohemian Rhapsody", page.items.first().title)
            assertTrue(
                page.items.any { it.title.contains("Romanized", ignoreCase = true) },
                "Expected a Romanized variant",
            )
            assertTrue(
                page.items.any { it.title.contains("Spanish Translation", ignoreCase = true) },
                "Expected a Spanish translation variant",
            )
            assertTrue(
                httpRequests.all { it.url.startsWith("https://api.genius.com/") },
                "Requests should target api.genius.com",
            )
            assertTrue(
                httpRequests.any { it.header("Authorization")?.startsWith("Bearer ") == true },
                "Expected Authorization header",
            )
        }
    }

    @Test
    fun lyricsForTrackSkipsTranslationsWhenDisabled() = runTest(timeout = 30.seconds) {
        genius.test(
            start = true,
            configure = {
                configureGenius()
                setting("include_translations", false)
            },
        ) {
            val track = Track(
                id = "track-2",
                title = "Bohemian Rhapsody",
                artists = listOf(Artist("artist-1", "Queen")),
            )

            val page = extension.lyricsForTrack(track)

            assertTrue(page.items.isNotEmpty())
            assertFalse(
                page.items.any { it.title.contains("Translation", ignoreCase = true) },
                "Translations should be disabled",
            )
        }
    }

    @Test
    fun loadLyricsAppendsStoryAndCredits() = runTest(timeout = 30.seconds) {
        genius.test(start = true, configure = { configureGenius() }) {
            val loaded = extension.loadLyrics(
                Lyrics(id = "1063", title = "Bohemian Rhapsody", subtitle = "Queen")
            )
            val simple = assertIs<Lyrics.Simple>(loaded.content)
            val text = simple.text

            assertContains(text, "Is this the real life?")
            assertContains(text, "About This Song")
            assertContains(text, "A Night at the Opera")
            assertContains(text, "Released: October 31, 1975")
            assertContains(text, "Written by: Freddie Mercury")
            assertContains(text, "Produced by: Roy Thomas Baker")
        }
    }

    @Test
    fun cleanHeadersSettingStripsSectionHeaders() = runTest(timeout = 30.seconds) {
        genius.test(
            start = true,
            configure = {
                configureGenius()
                setting("clean_headers", true)
            },
        ) {
            val loaded = extension.loadLyrics(
                Lyrics(id = "1063", title = "Bohemian Rhapsody", subtitle = "Queen")
            )
            val text = assertIs<Lyrics.Simple>(loaded.content).text

            assertFalse(text.contains("[Intro]"), "Section headers should be stripped")
            assertFalse(text.contains("[Verse 1]"), "Section headers should be stripped")
            assertContains(text, "Is this the real life?")
        }
    }

    @Test
    fun appendBioSettingCanBeDisabled() = runTest(timeout = 30.seconds) {
        genius.test(
            start = true,
            configure = {
                configureGenius()
                setting("append_song_bio", false)
            },
        ) {
            val loaded = extension.loadLyrics(
                Lyrics(id = "1063", title = "Bohemian Rhapsody", subtitle = "Queen")
            )
            val text = assertIs<Lyrics.Simple>(loaded.content).text

            assertContains(text, "Is this the real life?")
            assertFalse(text.contains("About This Song"), "Story should be omitted")
        }
    }

    @Test
    fun searchLyricsPaginatesWithCursor() = runTest(timeout = 30.seconds) {
        genius.test(start = true, configure = { configureGenius() }) {
            val first = extension.searchLyrics("Bohemian")

            assertEquals(20, first.items.size)
            assertNotNull(first.nextCursor)

            val second = extension.searchLyrics("Bohemian", first.nextCursor)
            assertEquals(1, second.items.size)
            assertNull(second.nextCursor)
        }
    }

    private companion object {
        private val SONG_JSON = """
            {
              "response": {
                "song": {
                  "id": 1063,
                  "title": "Bohemian Rhapsody",
                  "artist_names": "Queen",
                  "album": { "name": "A Night at the Opera" },
                  "release_date_for_display": "October 31, 1975",
                  "instrumental": false,
                  "lyrics": {
                    "plain": "[Intro]\nIs this the real life?\nIs this just fantasy?\n[Verse 1]\nCaught in a landslide"
                  },
                  "description": {
                    "plain": "\"Bohemian Rhapsody\" is a song by the British rock band Queen, first released in 1975."
                  },
                  "writer_artists": [ { "name": "Freddie Mercury" } ],
                  "producer_artists": [ { "name": "Roy Thomas Baker" } ],
                  "translation_songs": [
                    { "id": 2001, "title": "Bohemian Rhapsody", "language": "romanization" },
                    { "id": 2002, "title": "Bohemian Rhapsody", "language": "es" }
                  ]
                }
              }
            }
        """.trimIndent()

        private val TRACK_SEARCH_JSON = """
            {
              "response": {
                "hits": [
                  {
                    "result": {
                      "id": 1063,
                      "title": "Bohemian Rhapsody",
                      "artist_names": "Queen",
                      "url": "https://genius.com/Queen-bohemian-rhapsody-lyrics"
                    }
                  },
                  {
                    "result": {
                      "id": 1064,
                      "title": "Bohemian Rhapsody (Live)",
                      "artist_names": "Queen",
                      "url": "https://genius.com/Queen-bohemian-rhapsody-live-lyrics"
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        private fun searchJson(count: Int): String = buildString {
            append("""{"response":{"hits":[""")
            repeat(count) { index ->
                if (index > 0) append(',')
                val id = 5000 + index
                append(
                    """{"result":{"id":$id,"title":"Song ${index + 1}","artist_names":"Artist","url":"https://genius.com/song-${index + 1}"}}"""
                )
            }
            append("]}}")
        }
    }
}
