# Acceptance tests — real phone and Display required

Not yet executed on physical hardware. Start with harmless echo requests; only then try a real device action.

| Test | Expected result |
| --- | --- |
| Phone send to a selected agent | One clean user message in its OpenBot chat, with no tool schemas or Visor context |
| “Hey Meta, ask Home Machine to reply ready” | No spoken acknowledgment delay; native turn ends with listen=false before waiting on the agent |
| “Hey Meta, Home Machine please reply ready” | Same route and clean text |
| Slow task taking 30–60 seconds | No continuous listening; eventual result appears |
| Reply on completed Display response | One transcript goes to the same agent; no repeated name needed |
| Reply with silence | Stops listening and closes the view after 10 seconds without speech or input |
| Reply then Back or Done | Stops transcription; no request sent |
| Structured question with choices | Exact option label and opaque request ID submitted; no synthetic chat message |
| Two-question prompt | Collects both answers and submits once |
| Answer question elsewhere first | Old choice is rejected as expired |
| Approval or secret question | Directs user to OpenBot; never silently approves |
| Done during a task | View closes; task continues; completion notification/card later |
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
- Leave any view untouched for 10 seconds: it clears; a slow task continues and later posts a card.
- Swipe at 8 seconds: view stays until 10 seconds after that input. Background polling must not extend it.
- Refresh agents, uncheck one, refresh again: it stays unchecked. Recheck: custom names are restored.
- Change multiple checkboxes rapidly: only one reconnection after the last change. Existing tasks continue polling.
- Disable every agent: no registered voice offer, no empty-offer error, no quick-send target.
- The extra glasses-input scope must be granted once when upgrading.

The VDK acknowledges voice.reply before the native assistant finishes its own handoff. Confirm microphone indicators on the actual firmware; no independent force-stop API is exposed by VDK 0.1.2.

## 0.1.2 automatic response reader

- Send a slow echo request, then press Done on the processing view. Completion must open the full reader automatically, without opening a notification or Briefing widget.
- Let the processing screen time out instead: completion still opens the reader with a fresh 10-second inactivity window.
- With a long reply, swipe down/up through all pages. Right must still select Reply; Done stays the default action. Previous/Next remain available.
- Complete another agent's task while dictating a reply: show the queued response after capture ends, without cutting off speech.
- Complete two tasks together: the second reader opens after Done/timeout on the first. Cards keep both results for later.
