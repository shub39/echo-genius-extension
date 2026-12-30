plugins { id("dev.brahmkshatriya.echo.wasm") version "1.0.0" }

echoExtensionRepo {
    packageId = "dev.brahmkshatriya.echo.extension.genius_lyrics"
    version = "1.0.0"
    versionCode = 1
    minEchoVersion = "0.1.0"

    author("shub39", "https://github.com/shub39")
    repoUrl = "https://github.com/shub39/echo-genius-extension"
    license = "GPL-3.0"

    extension("genius_lyrics") {
        name = "Genius"
        description = "Genius lyrics for Echo"
        icon = "icon.png"
        tags("lyrics", "genius")

        permissions {
            http("api.genius.com")
        }
    }
}
