# OpenBot Glasses

An Android companion for **Visor + Meta Ray-Ban Display**, routing named voice requests to your OpenBot agents. Independent project; not affiliated with Meta, Visor, or OpenBot.

**Preview 0.1.4.** The app and host service need a real-device acceptance test before everyday use. No changes to Visor or OpenBot are required. This is a task dispatcher, not a replacement conversational model.

## What it does

- “Hey Meta, ask Home Machine to turn on the car.”
- “Hey Meta, Home Machine please turn on the car.”
- Visor intercepts the registered name without sending the request through its model. The companion answers the original voice request with “Sending to [agent]” and `listen=false`, then dispatches to OpenBot. This replaces the empty reply plus a separate unsolicited acknowledgment that could leave the native request loading.
- Initial requests do not open a processing screen. Phone and Reply-button requests say “Sent to [agent]” after acceptance; native voice requests use only the original “Sending” acknowledgment. Failure/uncertain delivery gets a distinct spoken status.
- A foreground connection checks accepted deliveries every 1.5 seconds. Completed responses automatically open the Display reader, in a native message card. Long answers page with up/down navigation; there are no Previous/Next buttons. Right selects Reply. Each response starts a fresh 20-second reading window. Multiple results queue while reading a result or speaking a reply. Briefing cards remain as history, and the phone retains the full answer. The first response paragraph is spoken as a summary; the entire answer remains on the display. Speech can be disabled. No response notifications are sent; only a silent, ongoing, local-only Android service notice remains.
- **Done** (checkmark) is focused first in the native icon action bar; **Reply** (return arrow) is one swipe right. Only the focused icon shows its text. Left/right and Select are handled explicitly when Visor streams navigation events. Reply listens for one completed utterance. The display and capture close after 20 seconds without input; swipes, clicks and recognized speech reset the timer. Background polling does not. The microphone subscription closes before the network request. **Done** closes the view; work continues.
- Reply is available on the most recent task for that agent. Older cards stay readable but cannot silently redirect a follow-up into a newer conversation.
- Structured OpenBot questions show choices or a Reply control. Answers retain the original request and question IDs. Expired questions are rejected.
- Approvals, private questions, and browser takeovers are reviewed in OpenBot. This app does not accept approvals.
- Retries retain the same message ID. A timeout means “unconfirmed,” not “failed to run.” Retry is offered for 23 hours, within OpenBot's documented 24-hour deduplication window.

## Install the host service

Run this on the **Linux computer running your OpenBot AppImage**, as the same OS user. Your model server can be on another computer.

1. Install **Node.js 22 or later** and Python 3. No npm dependencies are required.
2. In OpenBot, enable **Local scripts** under each desired agent's **Settings → Permissions**.
3. Download or clone this repository, then run:

```sh
# Use your OpenBot computer's actual LAN or VPN address.
python3 host/install.py --bind 10.10.100.100
```

The installer creates a user systemd service and a random pairing token. Read the token locally:

```sh
cat ~/.config/openbot-glasses/token
systemctl --user status openbot-glasses
```

The phone must be able to reach that address. For use away from home, use your VPN or an HTTPS reverse proxy with a valid certificate. Do not forward an unencrypted port to the public Internet. The Android app allows HTTP only to literal private/LAN/Tailscale IPv4 addresses. It never disables TLS certificate checks or follows redirects with your token.

For a reverse proxy, use the installer's default loopback binding instead:

```sh
python3 host/install.py
# Proxy your HTTPS hostname to http://127.0.0.1:8787.
```

A user service runs while the user manager is running. If your OpenBot host must run after logout, configure user lingering according to your server's existing policy. OpenBot itself must remain running.

If OpenBot uses a different profile folder:

```sh
python3 host/install.py --bind YOUR_LAN_IP --automation-dir /path/to/OpenBot/automation
```

## Install the APK

Install `openbot-glasses-0.1.4-preview.apk` on the Android phone that runs Visor. The preview uses debug signing and requires Android 12 or later.

1. Enter the host URL, such as `http://10.10.100.100:8787`, and its token.
2. Agents load automatically after valid connection details are entered. **Refresh agents** checks again. Check or uncheck agents to choose which are accessible. Voice names default to their agent names; alternate names are comma separated.
3. The first successful setup requests Visor access automatically. Allow voice, Display, microphone, and **glasses input**. The new input scope lets swipes reset the inactivity timer. Prefer persistent access.
4. First send a harmless request from the phone: “Reply with the word ready.” Then test the same request from the glasses with the agent name.
5. Open the result on Display, tap **Reply**, and say “What did I just ask?” Confirm that the microphone closes after the utterance.

Use the **Glasses connection** switch to pause or resume. Valid changes save automatically; agent and alias edits refresh the Visor connection after 800 ms without edits. Unchecked agents stay unchecked across refreshes and retain their custom voice names. An intentionally paused connection stays paused. Android may require allowing background activity for both apps for reliable locked-phone use; verify this on your phone rather than assuming it works.

`Home Machine`, `Information Machine`, and `OpenBot` are declared as cold-launch phrases. Configure those aliases to real agents to use them. Other custom aliases are active while the foreground connection is running. After force-stopping the app, open it and reconnect.

## Shared Glasses skill

On the OpenBot Linux host, as the user who runs OpenBot, run this from the updated repository (or extracted host bundle):

```sh
python3 host/install_glasses_skill.py
```

This installs `skills/glasses/SKILL.md` to `~/.agents/skills/glasses/SKILL.md`. Edit that one installed file to refine the style for all agents on this host. The installer preserves an existing skill rather than overwriting your edits. No host relay update or restart is needed for this release.

Every new request explicitly asks the agent to read that path for the current turn. OpenBot documents this home skill folder as shared across its providers, although individual model compliance still needs a real request check. It may not appear in the desktop Skills panel. If a provider cannot read the file, the short request reference includes a plain-text fallback.

Keep the simple response contract when editing: the first paragraph is the spoken summary (up to 380 characters), a blank line separates any longer display detail, and the full natural-text answer is shown. No JSON or transport tags enter the chat. No tables; longer display answers are fine. The app doesn't summarize with a second model call. Legacy answers that begin with code/tables or have no short complete sentence get a generic “response on your display” announcement instead.

The saved outbound request includes the exact skill reference so retries keep both their original message ID and payload. Existing tasks from older APKs keep their original payload. New task text is limited to the bridge's 4,000-character limit minus the small reference; overlong text is rejected before sending.

## Why there is a small host service

OpenBot's Local scripts API deliberately listens on loopback and rotates its port and token when OpenBot restarts. The host service rereads those files for each request and exposes only agent discovery, messages, delivery status, pending questions, and question answers behind a separate random token. It never exposes the OpenBot token to the phone.

This does **not** forward an OpenAI-compatible chat envelope. No Visor system prompt, history, tools, acknowledgment-generation request, or diary summary enters the OpenBot chat. OpenBot uses its own tools normally. The only added context is a short, per-turn reference to the editable Glasses skill. The companion makes no additional model calls and does not clear agent history.

The preview uses the **Local scripts API, not the Team API**. Each agent's main conversation receives the request. Follow-ups return to that same agent; they are not isolated side threads. One active task per agent is permitted by the companion. Avoid simultaneously sending unrelated work to that same main conversation while answering a follow-up. Pending questions are agent-wide; the display identifies the agent and shows the actual question before accepting an answer.

Model processing time is unchanged. The app removes the extra model and prompt-translation path and decouples microphone lifetime from processing time. It cannot guarantee an immediate agent result.

## Build and test

Use JDK 21, Android SDK platform 37.0 and build tools 37.0.0. Gradle is pinned by the wrapper; Android Gradle plugin 9.4.1, Kotlin 2.4.20, and Visor kit 0.1.2 are pinned in the build.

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
- The supported input is a named-agent command, or an explicit Reply/choice interaction. There is no ambient continuous listening or automatic guessing of which task a later “yes” belongs to.
- Requests are limited to 4,000 characters. OpenBot defaults to 30 Local scripts messages/runs per agent per hour; adjust its server setting if appropriate. Polling does not consume that quota.
- Phone settings and recent request history stay in app-private storage with backup disabled. The bridge token is encrypted using Android Keystore. The service does not log request bodies or tokens.

## Upstream references

- [Visor kit](https://github.com/macedonga/visor-kit), Apache 2.0.
- [Visor](https://github.com/macedonga/visor).
- [OpenBot Local scripts API](https://github.com/nightly-labs/openbot/blob/main/docs/automation.md).

Original companion and host code is MIT licensed. Upstream libraries retain their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Agent photos: OpenBot's Local Scripts agent listing exposes only ID, name and routines, with no avatar field or avatar endpoint. This preview shows the agent name; adding its image needs a separate supported source.
