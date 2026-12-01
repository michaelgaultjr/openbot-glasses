# 0.1.5 — Dismiss and native wake-word follow-ups

Version code 6 removes the ordinary Reply action and all bridge microphone/transcript capture. Completed messages retain their card and only a default-focused **Dismiss** × action. Explicit agent questions retain option selection through **Answer question**; free-text answers go through OpenBot. Follow-ups to completed requests use a new “Hey Meta” invocation naming the same agent.

Active delivery checks run at 500 ms rather than 1,500 ms between poll passes; pending-question checks are limited to every 3 seconds per task. This reduces bridge detection latency, not the toolkit's cold-start time. The first acknowledged layout starts a fresh 20-second reading window. Timing-only Android logs distinguish VDK reply acceptance and layout acknowledgement. The agent-refresh label now clears even when the connection is unchanged.

Source review: Visor `ae2ae7810019c08f6a214751d39216050104c32f`, VDK `489d5fc11f480fcfb2c8de5bff8916f33ba6462d` (published dependency remains 0.1.2).

- [VDK Voice](https://github.com/macedonga/visor-kit/blob/489d5fc11f480fcfb2c8de5bff8916f33ba6462d/android/src/main/kotlin/com/macedonga/visor/kit/Voice.kt) provides reply(listen=false), but no public native-assistant start/cancel method. The bridge already returns this reply before sending to the host; repeating it or closing the app's VDK connection is not a supported native-session cancellation mechanism.
- [Visor settings](https://github.com/macedonga/visor/blob/ae2ae7810019c08f6a214751d39216050104c32f/core/settings/src/main/resources/com/macedonga/visor/core/settings/settings_ui.json) exposes **Respond without "Hey Meta"** (`assistant_follow_up_enabled`). Its description explicitly says the microphone stays on briefly after a prompt completes. Turn it off in Meta AI → On glasses; the bridge does not silently change a global preference.
- [ToolkitSession](https://github.com/macedonga/visor/blob/ae2ae7810019c08f6a214751d39216050104c32f/app/src/main/kotlin/com/macedonga/visor/dat/ToolkitSession.kt) opens a trusted app link/session, starts the toolkit, then adds the display capability. Capability retries use 700 ms intervals. The VDK has no invisible display-prewarm API. An input-only session does not preload the display app; opening an empty layout would visibly take over the screen. A proper background preparation capability would require Visor changes.
- [Visor Assistant](https://github.com/macedonga/visor/blob/ae2ae7810019c08f6a214751d39216050104c32f/core/assistant/src/main/kotlin/com/macedonga/visor/core/assistant/Assistant.kt) propagates listen=false to completion on ordinary turns, but session turns follow a different completion path. If disabling follow-ups does not help, Visor logs and the installed version are needed before changing that path. No claim of a confirmed firmware or Visor bug is made here.

Validation: Android build, unit tests and lint run in GitHub Actions. Physical glasses latency and the native assistant dismissal still need the device checks in DEVICE_TESTS.md. Host code and port configuration are unchanged.

---

# Installer — repeatable host upgrades

Rerunning `python3 host/install.py` now preserves existing service files, drop-ins, ports, token paths, and other configuration unless a setting is explicitly supplied. It syntax-checks the new server before changing files, installs it atomically with a previous-code backup, and uses `restart` instead of relying on `enable --now`. Printed connection details come from the running process environment with a systemd-property fallback.

Six new installer regression tests cover a second install on LAN port 8788 with unchanged token/profile, an existing lan.conf over a base-unit 8787 default, custom token paths and EnvironmentFile preservation, explicit setting changes, invalid-code protection, fresh defaults, and reporting from a real process environment. Alongside the existing skill installer test and 17 host tests, 24 tests pass. Systemd commands are simulated in installer tests; no user machine service was changed here. Android and server routing code are unchanged.

---

# Host 0.1.2 — installed-skill lookup and non-blocking fallback

Fixes the reported 200 agent-list response alongside `glassesSkill.ready=false`. Host 0.1.1 looked only at published local bundles and blocked dispatch when Glasses existed elsewhere. Host 0.1.2 reads the target agent workspace/provider from the OpenBot registry in SQLite read-only mode, uses installed skill IDs or verified workspace/home references, and caches independently per agent for 30 seconds. A lookup failure now falls back to asking for Glasses by name and continues delivery. Health reports each agent separately.

17 host tests pass, with real temporary SQLite registries, skill locks, ZIP bundles and workspace/home skill folders. Coverage includes missing-skill delivery, native references, disabled skills, provider-folder filtering, target-agent isolation, and retry IDs. Android remains 0.1.4; no APK or token/port changes are required. No physical phone or user's server test was performed here.

---

# Host 0.1.1 — native OpenBot skill reference

Android remains 0.1.4 (code 5); no APK reinstall is needed. The host resolves the actual local OpenBot skill named Glasses from published bundle metadata and upgrades the APK-owned instruction prefix to a native skill tag. It preserves request text and idempotency keys, caches successful discovery, retries failed discovery, and exposes readiness through authenticated `/health`. Existing plain messages remain unchanged.

11 host tests pass, including exact native serialization, retry identity, no rewriting of user-quoted hints, missing/ambiguous skills, latest published revision, and concurrent lookup sharing. Discovery fixtures use real ZIP bundles in temporary profiles. Physical OpenBot skill rendering/invocation has not been tested on the user's host; the wire format and local library layout were verified against OpenBot source, including the v0.81.3 tag format.

---

# 0.1.4 preview

Version code 5 wraps response text in native cards, removes Previous/Next controls, and reserves a single Done/Reply action row. Up/down changes text pages; the 20-second input-driven timeout remains.

Native voice dispatch now replies to the original request with a short “Sending to [agent]” and listen=false, avoiding the old empty reply plus separate unsolicited speech. Invocation authentication still precedes host actions. Exact native UI close timing requires a glasses test.

All result/attention notifications and the Visor notification scope are removed. Android foreground service status uses a new silent LOW channel, ongoing/local-only/only-alert-once flags, and no notification permission prompt. Existing result notifications are cleared on service creation. Pending questions now open the same reader rather than a banner.

New requests reference the shared, editable Glasses skill. The first prose paragraph is spoken; the complete answer stays visible. The exact outbound text is persisted for safe retries. No relay server change is required. Install the skill once using `python3 host/install_glasses_skill.py` on the OpenBot host.

CI checks APK assembly, unit tests, lint, host integration, and skill installation/preservation. Hardware speech timing, gestures, sizing, and notification suppression remain device acceptance checks.

---

# 0.1.3 preview

Version code 4 removes the initial processing layout, announces accepted dispatch, adds native icon actions with focus-only labels, and handles left/right/Select navigation explicitly. Done releases the display lease before the input lease so Visor can end the toolkit session promptly. Automatic response popups and the 20-second inactivity timer remain.

The optional OpenBot agent image is not available through its Local Scripts API.

---

# 0.1.2 preview

Version code 3 opens completed responses automatically in the Display reader, starts a fresh 20-second inactivity timer, and adds vertical gesture paging while preserving the Done/Reply action row. Results queue during a reply capture or while another result is being read. Briefing cards remain as history.

The build workflow checks APK assembly, unit tests, Android lint, and host integration tests. Physical popup, swipe, and focus behavior still requires the DEVICE_TESTS.md acceptance checks.

---

# 0.1.1 preview

Version code 2 adds default-focused Done/Reply actions, resilient click callbacks, a 10-second input-driven display timeout, immediate native voice handoff, and automatic agent selection/save/reconnect.

The GitHub Actions build runs APK assembly, Android unit tests (routing, selection, display lifecycle and layout), Android lint, and host integration tests. Its artifact includes the APK and test/lint reports. See the [build history](https://github.com/michaelgaultjr/openbot-glasses/actions).

Device-specific acceptance remains necessary: native button focus/gesture delivery and assistant microphone shutdown depend on Visor and glasses firmware. See DEVICE_TESTS.md.

---

# 0.1.0 build report — November 30, 2026 (historical)

- APK: `openbot-glasses-0.1.0-preview.apk`
- Package: `com.thegaultfamily.openbotglasses`
- Version: 0.1.0-preview (code 1)
- Minimum Android: 12 (API 31); target API 36; compile API 37
- Build: `assembleDebug`, `testDebugUnitTest`, `lintDebug` passed
- Android unit tests: 5 passed, 0 failures
- Host HTTP integration tests: 5 passed, 0 failures
- Lint: 0 errors, 16 warnings (style, version recommendations, and icon/SDK compatibility suggestions)
- APK signature: verified with Android SDK apksigner; debug signing
- SHA-256: `06615dd74294dce330755cbb9b44347747b08c0a37409191916ecc856fce690e`

Tests use a local mock OpenBot listener. They do not contact a real agent or execute a home-device command. No emulator or physical phone/glasses test was performed. Follow DEVICE_TESTS.md before relying on the preview.

VDK source reviewed: macedonga/visor-kit commit `489d5fc11f480fcfb2c8de5bff8916f33ba6462d`; compiled dependency: published kit 0.1.2.
