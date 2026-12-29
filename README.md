# OpenBot Link · 0.8.2 preview

Run a local OpenAI-compatible Chat Completions server for each OpenBot agent you choose on Android 12 or later. Every server has its own loopback port, model ID, API key and optional instructions.

[Connect agents and configure instructions](link/README.md)

Choose **Quick response** to let an OpenAI-compatible model prepare a brief acknowledgment or use Visor’s offered device tools. Questions and statements go to the selected agent’s main chat. A direct phone command can finish in Visor without contacting OpenBot. Enable a **Response window** to return a fast OpenBot answer in place of the acknowledgment. With Quick response enabled the two race after a configurable head start. Start at 3 seconds and 350 ms.

There is no Visor login or SDK, phone tool server, Linux relay or WCS connection in Link. The optional response window looks up the exact delivery through the Linux OpenBot Glasses bridge. Configure late spoken replies separately on the OpenBot side.

For a camera question, check **Last camera request** on the agent card. **Test vision** sends a generated JPEG to the configured model without using the glasses or contacting OpenBot. [Troubleshoot a missing photo](link/README.md#check-a-missing-photo).

Use **Export settings** before switching test builds. [Import a password-protected backup](link/README.md#export-and-import-settings) to restore all server URLs, credentials and agent settings, including the local keys Visor already uses.

## Build and test

Use JDK 21 and the Android SDK specified in [the build workflow](.github/workflows/build.yml). Run `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. GitHub Actions publishes an APK zip and separate test and lint reports. A preview APK may use a different debug signing key on each build. Save any needed settings before uninstalling an older build.

## Earlier versions

Older relay, notification and skill files remain in the repository for reference. They are outside the 0.8 Android build and setup. The last 0.5 preview is [available here](https://github.com/michaelgaultjr/openbot-glasses/tree/57443527b9544fdc446054cf9aa9e09c6b256c7d).
