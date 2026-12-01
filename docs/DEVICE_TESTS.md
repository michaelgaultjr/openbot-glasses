# 0.1.5 checks on phone and glasses

- Upgrade to version code 6, enable the connection, and refresh agents. The status must leave “Finding agents…” even when the existing Visor connection is reused.
- Ask an enabled agent a harmless question. “Sending to [agent]” must be acknowledged before HTTP dispatch. No initial display or bridge microphone capture should open.
- In Visor → Meta AI → On glasses, turn off **Respond without "Hey Meta"**. Test whether this removes the post-receipt listening window. This is a glasses-wide preference, not changed by this app.
- Completed answers must show a message card and one default-focused **Dismiss** action with an × icon. A tap dismisses; vertical swipes read longer answers. Start a follow-up with “Hey Meta” plus the agent name again.
- Check 20 seconds of reading time after the VDK acknowledges the first layout; swipes reset it, background redraws do not. A cold start should not consume that window.
- Pending agent questions may show **Answer question** with selectable options. Free-text answers, approvals and private prompts are handled in OpenBot; there is no bridge speech-capture screen.
- Compare cold-display startup against 0.1.4. In `adb logcat -s OpenBotGlasses`, inspect `VDK layout acknowledged in … ms` and `VDK voice reply accepted in … ms; listen=false`. These timings exclude actual pixel presentation and TTS playback; they contain no request text or credentials.
- Confirm no result notification appears on glasses and the existing host URL/token/8788 continue to work.

---

## Historical checks (earlier previews)

# Acceptance tests — real phone and Display required

Not yet executed on physical hardware. Start with harmless echo requests; only then try a real device action.

| Test | Expected result |
| --- | --- |
| Phone send to a selected agent | One clean user message in its OpenBot chat, with no tool schemas or Visor context |
| “Hey Meta, ask Home Machine to reply ready” | No spoken acknowledgment delay; native turn ends with listen=false before waiting on the agent |
| “Hey Meta, Home Machine please reply ready” | Same route and clean text |
| Slow task taking 30–60 seconds | No continuous listening; eventual result appears |
| Reply on completed Display response | One transcript goes to the same agent; no repeated name needed |
| Reply with silence | Stops listening and closes the view after 20 seconds without speech or input |
| Reply then Back or Done | Stops transcription; no request sent |
| Structured question with choices | Exact option label and opaque request ID submitted; no synthetic chat message |
| Two-question prompt | Collects both answers and submits once |
| Answer question elsewhere first | Old choice is rejected as expired |
| Approval or secret question | Directs user to OpenBot; never silently approves |
| Done during a task | View closes; task continues; completion reader/card later |
| Drop network after message accepted | Unconfirmed request can retry with the original ID, without a second execution |
| Restart OpenBot | New local port and token are read; existing delivery resumes polling |
| Restart companion | Stored delivery IDs resume; ambiguous POST is offered for explicit retry |
| Phone locked for 15+ minutes | Named commands, result delivery, and display Reply still work; note any battery restrictions |
| Visor restarts or scopes revoked | App reports loss of access; Turning the connection switch on requests missing access and restores service |
| Another application starts VoiceActivity with invented request | Visor rejects voice.reply; no host request is sent |
| Change alias | Saves and reconnects after 800 ms without further edits; no Stop / Connect needed |

Record Android version, Visor version, glasses firmware, first-acknowledgment time, OpenBot completion time, and display arrival time. No latency numbers should be advertised until measured on hardware.

## 0.1.1 feedback regression checks

- Open a completed response: Done is initially focused; one right swipe focuses Reply. Tap both controls on separate visits.
- Tap while a status redraw is arriving: the button must still work; repeated tap delivery must not submit a duplicate.
- Leave any view untouched for 20 seconds: it clears; a slow task continues and later posts a card.
- Swipe at 8 seconds: view stays until 20 seconds after that input. Background polling must not extend it.
- Refresh agents, uncheck one, refresh again: it stays unchecked. Recheck: custom names are restored.
- Change multiple checkboxes rapidly: only one reconnection after the last change. Existing tasks continue polling.
- Disable every agent: no registered voice offer, no empty-offer error, no quick-send target.
- The extra glasses-input scope must be granted once when upgrading.

The VDK acknowledges voice.reply before the native assistant finishes its own handoff. Confirm microphone indicators on the actual firmware; no independent force-stop API is exposed by VDK 0.1.2.

## 0.1.2 automatic response reader

- Send a slow echo request, then press Done on the processing view. Completion must open the full reader automatically, without opening a notification or Briefing widget.
- Let the processing screen time out instead: completion still opens the reader with a fresh 20-second inactivity window.
- With a long reply, swipe down/up through all pages. Right must still select Reply; Done stays the default action. Previous/Next remain available.
- Complete another agent's task while dictating a reply: show the queued response after capture ends, without cutting off speech.
- Complete two tasks together: the second reader opens after Done/timeout on the first. Cards keep both results for later.

## 0.1.3 input and acknowledgment checks

- Send a named request: no processing layout opens. “Sent to [agent]” is spoken only after the host returns a delivery ID.
- Fail the send / disconnect after a POST: no false success acknowledgment and no processing screen.
- On the response, Done has a checkmark; Reply has a return arrow. Only the selected action's label is visible.
- Swipe right once: Reply expands and highlights. Select/tap starts capture exactly once. Swipe left returns to Done.
- Select Done: the layout closes, followed by the input subscription, releasing the toolkit session without its 5-second blank-screen grace period.
- A Select plus native-click report from one tap must not activate the next screen's Done button.
- Up/down still pages response text; question choices remain reachable by navigation.
- A captured follow-up closes the listening view, acknowledges accepted dispatch, and opens only the eventual response.


## 0.1.4 cards, handoff, notifications, and shared skill

- Say an agent-name request: hear one “Sending to [agent]” reply, no initial display layout. Time the native AI prompt closing; aim for 2–3 seconds, not the previous ~10 seconds. Confirm work still starts. Failed delivery must still speak an error.
- A completed answer opens in a native card. Done is initially selected; one right swipe selects Reply. Up/down reads all pages without Previous/Next buttons; each input resets the 20-second timeout.
- With Android notifications enabled for the app from an older build, complete multiple requests: no response banner, sound, or mirrored notification. Repeat with notification permission absent on a fresh install. The ongoing connection notice may appear on Android, silently.
- Trigger a normal OpenBot question and an approval: reader opens without a banner. Normal questions support Reply/choices; approvals/private questions direct the user to OpenBot.
- Install the shared skill, ask for a detailed comparison: no tables; short opening summary spoken, full detail readable. Modify the installed skill's wording preference, then ask a new request and verify the change is picked up. No APK rebuild required.
- Test an agent without skill access: plain-text fallback remains readable and the first short paragraph is spoken. A legacy table/code response should use the generic announcement instead of reading syntax aloud.
- Simulate an unconfirmed delivery and retry: same clientMessageId and byte-identical outbound text. Repeat with a persisted task created by 0.1.3: no skill prefix should be retroactively added to its retry.


## Host 0.1.1 native skill tag

- Keep APK 0.1.4 and update/restart only the host bridge. Keep the current URL, port and token.
- With a local OpenBot skill named Glasses published and installed for the target agent, send a harmless request. OpenBot chat should show the native Glasses tag and the request, with no old file-path prefix. The agent should follow the skill's current formatting instructions.
- Check authenticated `/health`: `glassesSkill.ready` should be true and the ID should match the local skill.
- Refine/publish the skill using OpenBot, update the agent's installed copy as needed, and send another request. Its ID stays the same; no APK change is required.
- Retry an unconfirmed request from before the host update: it must keep its original idempotency key and must not repeat accepted work.


## Host 0.1.2 regression

- Update only server.mjs and restart the existing user service; preserve port 8788 and its LAN binding if previously configured.
- Send a harmless task with Glasses installed only in the agent workspace and no local library bundle. It must deliver with a native skill tag.
- Check authenticated /health: version 0.1.2; agent-specific Glasses readiness and ID are listed.
- Test an agent with no Glasses skill: delivery must still succeed using the short name-based instruction. No fake native tag is emitted.
- If modifying/installing skills, allow 30 seconds for the successful-lookup cache to refresh, or restart the bridge.
