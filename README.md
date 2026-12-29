# OpenBot Link 0.5 preview

[Install the relay, authorize Visor MCP tools and connect Visor 4.2 agents directly or through the optional Qwen proxy](link/README.md). Current builds use OpenBot Link. The sections below describe older packages.

---

# OpenBot Listener 0.3.0

Current builds monitor tasks submitted through Visor’s OpenBot MCP grant and deliver optional spoken updates. [Setup, timing, privacy and agent instructions](docs/LISTENER.md). No separate host script is required.

---

## Legacy bridge documentation for 0.2.x

# OpenBot Glasses

An Android companion for **Visor + Meta Ray-Ban Display**, routing named voice requests to your OpenBot agents. Independent project; not affiliated with Meta, Visor, or OpenBot.

**Preview 0.2.0.** The app and host service need a real-device acceptance test before everyday use. No changes to Visor or OpenBot are required. This is a task dispatcher, not a replacement conversational model.

## Custom wake phrase

[Set up Echo and your primary OpenBot agent](docs/ECHO.md). The app can answer Visor's custom phrase server on the phone, while “Hey Meta” still handles ordinary requests and named agents. Pick your primary under **Primary assistant**. The phone-only server uses its own key. It forwards only the latest request. Results in later OpenBot turns require a follow-up.

## What it does

- “Hey Meta, ask Home Machine to turn on the car.”
- “Hey Meta, Home Machine please turn on the car.”
- Visor intercepts the registered name without sending the request through its model. The companion answers the original voice request with “Sending to [agent]” and `listen=false`, then dispatches to OpenBot. This replaces the empty reply plus a separate unsolicited acknowledgment that could leave the native request loading.
- Initial requests do not open a processing screen. Phone requests say “Sent to [agent]” after acceptance; native voice requests use only the original “Sending” acknowledgment. Failure/uncertain delivery gets a distinct spoken status.
- A foreground connection checks active deliveries every 0.5 seconds between poll passes. Completed responses automatically open the Display reader in a native message card. Long answers page with up/down navigation; there are no Previous/Next buttons. Multiple results queue while reading. Briefing cards remain as history and the phone retains the full answer. The first paragraph is spoken as a summary; speech can be disabled. No response notifications are sent; only a silent, ongoing, local-only Android service notice remains.
- **Dismiss** (×) is the default-focused action. It closes the view while work continues. The display closes after 20 seconds without input, starting after the first layout acknowledgement. Swipes and clicks reset the timer; background redraws do not.
- Follow up by saying “Hey Meta” and the same agent name again. The bridge has no ordinary Reply button and does not capture microphone transcripts.
- Structured OpenBot questions expose **Answer question** with selectable options. Answers retain the original request and question IDs; expired questions are rejected. Open OpenBot for free-text answers, approvals, or private prompts.
- Approvals, private questions, and browser takeovers are reviewed in OpenBot. This app does not accept approvals.
- Retries retain the same message ID. A timeout means “unconfirmed,” not “failed to run.” Retry is offered for 23 hours, within OpenBot's documented 24-hour deduplication window.

## Install the host service

Run this on the **Linux computer running your OpenBot AppImage**, as the same OS user. Your model server can be on another computer.

1. Install **Node.js 22 or later** and Python 3. No npm dependencies are required.
2. In OpenBot, enable **Local scripts** under each desired agent's **Settings → Permissions**.
3. Download or clone this repository, then run:

```sh
# Use your OpenBot computer's actual LAN or VPN address.
python3 host/install.py --bind 10.10.100.100 --port 8788
```

The installer creates a user systemd service and a random pairing token. Read the token locally:

```sh
cat ~/.config/openbot-glasses/token
systemctl --user status openbot-glasses
```

The phone must be able to reach that address. For use away from home, use your VPN or an HTTPS reverse proxy with a valid certificate. Do not forward an unencrypted port to the public Internet. The Android app allows HTTP only to literal private/LAN/Tailscale IPv4 addresses. It never disables TLS certificate checks or follows redirects with your token.

For a reverse proxy, explicitly select a loopback binding instead:

```sh
python3 host/install.py --bind 127.0.0.1 --port 8787
# Proxy your HTTPS hostname to http://127.0.0.1:8787.
```

A user service runs while the user manager is running. If your OpenBot host must run after logout, configure user lingering according to your server's existing policy. OpenBot itself must remain running.

If OpenBot uses a different profile folder:

```sh
python3 host/install.py --bind YOUR_LAN_IP --automation-dir /path/to/OpenBot/automation
```

## Update an existing host installation

From your repository checkout, as the same Linux user that runs OpenBot (no sudo):

```sh
git pull --ff-only && python3 host/install.py
```

Rerunning the installer preserves the existing systemd service and its drop-ins, including `lan.conf`, bind address, **8788** if that is your current port, pairing token, OpenBot profile, TLS, and agent allowlist settings. It checks the new JavaScript before replacing the installed server atomically, keeps the previous code at `~/.local/share/openbot-glasses/server.mjs.previous`, and explicitly restarts the service so the update is loaded. The URL printed afterward comes from the running service environment, rather than the installer's fresh-install defaults.

Omitted flags preserve settings on updates. To intentionally change a setting, pass `--bind`, `--port`, or `--automation-dir`; only specified settings are written to `zz-openbot-glasses-installer.conf`. Existing drop-ins remain intact. A later, manually managed override can still take precedence; the printed URL reflects the effective configuration. New installations with no flags default to loopback port 8787.

No APK reinstall or re-pairing is needed for host-only updates.

## Install the APK

Install `openbot-glasses-0.2.0-preview.apk` on the Android phone that runs Visor. The preview uses debug signing and requires Android 12 or later.

1. Enter the host URL, such as `http://10.10.100.100:8788`, and its token.
2. Agents load automatically after valid connection details are entered. **Refresh agents** checks again. Check or uncheck agents to choose which are accessible. Voice names default to their agent names; alternate names are comma separated.
3. The first successful setup requests Visor access automatically. Allow voice, Display, and **glasses input**. The bridge no longer requests microphone access. The new input scope lets swipes reset the inactivity timer. Prefer persistent access.
4. First send a harmless request from the phone: “Reply with the word ready.” Then test the same request from the glasses with the agent name.
5. Dismiss the result, then say “Hey Meta, [agent name], what did I just ask?” Confirm the request reaches the same agent. In Visor → Meta AI → On glasses, turn off **Respond without "Hey Meta"** if the assistant stays listening after the receipt. This is a global glasses preference; the bridge does not change it automatically.

Use the **Glasses connection** switch to pause or resume. Valid changes save automatically; agent and alias edits refresh the Visor connection after 800 ms without edits. Unchecked agents stay unchecked across refreshes and retain their custom voice names. An intentionally paused connection stays paused. Android may require allowing background activity for both apps for reliable locked-phone use; verify this on your phone rather than assuming it works.

`Home Machine`, `Information Machine`, and `OpenBot` are declared as cold-launch phrases. Configure those aliases to real agents to use them. Other custom aliases are active while the foreground connection is running. After force-stopping the app, open it and reconnect.

## Native Glasses skill reference (host 0.1.2)

APK **0.1.4 or later** is compatible. The host replaces its old file-path hint with the same native skill tag OpenBot's `$` picker sends. It resolves **Glasses** for the target agent using the agent's installed skill lock and supported workspace folders, then shared home skills. It reads `openbot.db` in SQLite read-only mode only to locate that agent's workspace and provider; it does not change the database or skill files. Published local bundles remain a fallback when agent workspace metadata is unavailable.

Update the host from your repository checkout:

```sh
git pull --ff-only && python3 host/install.py
```

The installer preserves the existing port, token, and service overrides, then restarts the bridge.

Successful skill lookups are cached separately for each agent for 30 seconds. If the skill cannot be resolved, the bridge still delivers the task with the short instruction `Use the Glasses skill for this request.` It never fabricates a native skill ID or rejects a task solely because formatting lookup failed. The authenticated `/health` response lists readiness and the actual reference (or error) separately for each agent. Overall `glassesSkill.ready` is true only when every returned agent has a resolved reference; an agent without a skill no longer blocks anyone's requests.

This fixes host 0.1.1, which only inspected the published local library and incorrectly rejected valid requests when Glasses lived in an agent workspace instead. No APK change or new pairing is necessary. The existing URL and token remain in use.

Refine your installed OpenBot **Glasses** skill normally. Keep the response contract: a short first paragraph is spoken (up to 380 characters), a blank line separates longer display detail, and the full answer is shown. Avoid tables and JSON wrappers. No extra model call is made. Install/update the skill for each agent through OpenBot as usual. Disabled installed skills are not silently re-enabled through a home/workspace copy.

The Android app still sends its old prefix for compatibility with older hosts; host 0.1.2 removes it before forwarding. Only the exact app-owned prefix is changed. Plain messages and existing native references pass through unchanged, and request IDs are preserved for OpenBot's existing deduplication.

## Why there is a small host service

OpenBot's Local scripts API deliberately listens on loopback and rotates its port and token when OpenBot restarts. The host service rereads those files for each request and exposes only agent discovery, messages, delivery status, pending questions, and question answers behind a separate random token. It never exposes the OpenBot token to the phone.

This does **not** forward an OpenAI-compatible chat envelope. No Visor system prompt, history, tools, acknowledgment-generation request, or diary summary enters the OpenBot chat. OpenBot uses its own tools normally. Host 0.1.2 attaches a native Glasses skill reference when found, or a brief name-based request if lookup is unavailable. The companion makes no additional model calls and does not clear agent history.

The preview uses the **Local scripts API, not the Team API**. Each agent's main conversation receives the request. Follow-ups return to that same agent; they are not isolated side threads. One active task per agent is permitted by the companion. Avoid simultaneously sending unrelated work to that same main conversation while answering a follow-up. Pending questions are agent-wide; the display identifies the agent and shows the actual question before accepting an answer.

Model processing time is unchanged. The app removes the extra model and prompt-translation path and decouples microphone lifetime from processing time. It cannot guarantee an immediate agent result.

## Build and test

Use JDK 21, Android SDK platform 37.0 and build tools 37.0.0. Gradle is pinned by the wrapper; Android Gradle plugin 9.4.1, Kotlin 2.4.20, and Visor kit 0.1.3 are pinned in the build.

```sh
node --test host/server.test.mjs
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

The GitHub Actions workflow runs these checks and uploads the preview APK and host archive as workflow artifacts. Debug keys generated on different build machines differ; Android requires uninstalling the earlier APK if the signatures do not match. Uninstalling clears settings and history. Preserve your signing key for later updates, or use your own release signing configuration; never commit a private signing key.

See [device acceptance tests](docs/DEVICE_TESTS.md) and [host configuration](docs/HOST.md).

## Current limits

- Hardware wake-word handoff, Display speech, firmware compatibility, and locked-phone/background behavior are **not verified by a compiler or mock tests**. Test on your glasses and Visor version.
- Results arrive when OpenBot finishes the turn; this API does not stream tokens. Display text is paginated; Briefing previews are shortened.
- An active Visor connection is needed for result delivery to glasses. The phone keeps full completed responses, and active delivery IDs survive app restarts. Response popups missed during a disconnect are not guaranteed to replay automatically; use the phone history to reopen them.
- No image attachments, camera capture, direct MCP tool exposure, isolated Team API threads, or remote task cancellation. Closing a display view does not cancel the OpenBot task.
- The supported input is a named-agent command, or an explicit question-choice interaction. There is no ambient continuous listening or automatic guessing of which task a later “yes” belongs to.
- Requests are limited to 4,000 characters. OpenBot defaults to 30 Local scripts messages/runs per agent per hour; adjust its server setting if appropriate. Polling does not consume that quota.
- Phone settings and recent request history stay in app-private storage with backup disabled. The bridge token is encrypted using Android Keystore. The service does not log request bodies or tokens.

## Upstream references

- [Visor kit](https://github.com/macedonga/visor-kit), Apache 2.0.
- [Visor](https://github.com/macedonga/visor).
- [OpenBot Local scripts API](https://github.com/nightly-labs/openbot/blob/main/docs/automation.md).

Original companion and host code is MIT licensed. Upstream libraries retain their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Agent photos: OpenBot's Local Scripts agent listing exposes only ID, name and routines, with no avatar field or avatar endpoint. This preview shows the agent name; adding its image needs a separate supported source.
