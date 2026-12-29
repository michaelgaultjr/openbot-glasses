# OpenBot Link · 0.6 preview

Run a local OpenAI-compatible Chat Completions server for each OpenBot agent you choose on Android 12 or later. Every server has its own loopback port, model ID, API key and optional instructions.

[Connect agents and configure instructions](link/README.md)

Link submits the current text request to the selected agent’s main OpenBot chat and acknowledges delivery. The agent handles the work. If you want a spoken result, configure it separately in your agent. The app needs no Visor login, Visor SDK, phone tools, Linux relay, WCS connection or intermediary model.

## Build and test

Use JDK 21 and the Android SDK specified in [the build workflow](.github/workflows/build.yml). Run `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. GitHub Actions publishes an APK zip and separate test and lint reports. A preview APK may use a different debug signing key on each build. Save any needed settings before uninstalling an older build.

## Earlier versions

Older host, relay, notification and skill files remain in the repository for reference. They are outside the 0.6 Android build and setup. The last 0.5 preview is [available here](https://github.com/michaelgaultjr/openbot-glasses/tree/57443527b9544fdc446054cf9aa9e09c6b256c7d).
