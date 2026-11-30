# Acceptance tests — real phone and Display required

Not yet executed on physical hardware. Start with harmless echo requests; only then try a real device action.

| Test | Expected result |
| --- | --- |
| Phone send to a selected agent | One clean user message in its OpenBot chat, with no tool schemas or Visor context |
| “Hey Meta, ask Home Machine to reply ready” | Immediate dispatch acknowledgment; microphone closes before processing finishes |
| “Hey Meta, Home Machine please reply ready” | Same route and clean text |
| Slow task taking 30–60 seconds | No continuous listening; eventual result appears |
| Reply on completed Display response | One transcript goes to the same agent; no repeated name needed |
| Reply with silence | Stops listening after 12 seconds and returns to the response |
| Reply then Back or Cancel | Stops transcription; no request sent |
| Structured question with choices | Exact option label and opaque request ID submitted; no synthetic chat message |
| Two-question prompt | Collects both answers and submits once |
| Answer question elsewhere first | Old choice is rejected as expired |
| Approval or secret question | Directs user to OpenBot; never silently approves |
| Done during a task | View closes; task continues; completion notification/card later |
| Drop network after message accepted | Unconfirmed request can retry with the original ID, without a second execution |
| Restart OpenBot | New local port and token are read; existing delivery resumes polling |
| Restart companion | Stored delivery IDs resume; ambiguous POST is offered for explicit retry |
| Phone locked for 15+ minutes | Named commands, result delivery, and display Reply still work; note any battery restrictions |
| Visor restarts or scopes revoked | App reports loss of access; Stop / grant access / Connect restores service |
| Another application starts VoiceActivity with invented request | Visor rejects voice.reply; no host request is sent |
| Change alias | After Stop / Connect, new alias routes correctly |

Record Android version, Visor version, glasses firmware, first-acknowledgment time, OpenBot completion time, and display arrival time. No latency numbers should be advertised until measured on hardware.
