![](genius.png)
# Genius Lyrics plugin for [Echo](https://github.com/brahmkshatriya/echo)
Accurate but not synced..

# Thanks to
- [teccheck/fastlyrics](https://github.com/teccheck/fastlyrics) for genius API key

# Development
This extension is built with the [Echo extension template](https://github.com/brahmkshatriya/echo-extension-template)
as a sandboxed Kotlin/Wasm package (`.ewasm`). Locally, only JDK 21 is required.

- Extension id: `genius_lyrics`
- Package: `dev.brahmkshatriya.echo.extension.genius_lyrics`
- Outbound network: `api.genius.com` (declared in `permissions { http(...) }`)
- Metadata (version, author, icon, permissions) lives in `build.gradle.kts` inside `echoExtensionRepo { ... }`
- Implementation lives in `src/commonMain/kotlin/dev/brahmkshatriya/echo/extension/GeniusExtension.kt`

## Tasks

```bash
# Run Wasmtime unit tests
./gradlew wasmWasiWasmtimeTest

# Validate @Extension id, assets, manifest.json and offline Wasm instantiation
./gradlew echoCheck

# Headless host smoke checks (add -PechoTestLive=true to allow live HTTP)
./gradlew echoTest

# Build the package -> build/echo/genius_lyrics-<version>.ewasm
./gradlew echoPackage

# Regenerate the offline DSL reference -> build/echo/echo-dsl-reference.md
./gradlew echoDocs
```
