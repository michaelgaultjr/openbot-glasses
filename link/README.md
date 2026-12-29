# Set up OpenBot Link 0.8.2

Link accepts Chat Completions requests from apps on the same Android phone and sends them to specific OpenBot main chats. Visor can request a tool through the normal provider protocol. Link never initiates a Visor or WCS connection. 

## 1. Connect OpenBot

1. In OpenBot, create an MCP connection limited to the agents you want to use. Grant Tasks for discovery and Chats for messages. Chats also permits reading chat history. Link uses only `list_agents` and `send_chat_message`. Give this access only to trusted apps.
2. On Android, install the preview APK. Use the full OpenBot MCP URL and MCP key. Prefer HTTPS. HTTP works for private IPv4 addresses on trusted networks. Tap **Find agents**.
3. Select one or more agents. Configure **Custom instructions** and **Quick response** independently on each card as described below, then tap **Save and start servers**. A persistent Android service notification indicates that Link is running. No other phone permissions or pairing codes are needed.
4. Copy each card’s URL and API key into the corresponding client. Do not give the client your OpenBot MCP key. Treat each server key as permission to send messages to that one agent.

The first URL is typically `http://127.0.0.1:18788/v1`. Use the URL shown for each agent. Ports and keys stay with the agent ID across refreshes. Changing the connection or removing an agent and rediscovering it creates fresh credentials. **Stop and edit** stops all servers. Uncheck an agent and restart to disable only that agent.

Settings, ports and keys carry forward from 0.6 if Android accepts the APK as an update. For versions before 0.6, refresh agents and reselect them. Old proxy addresses and keys no longer work. No change to WCS is necessary. Existing services on other machines are not modified.

## Export and import settings

Use **Export settings** before changing test builds. The backup contains your OpenBot MCP address and key, quick model URL and key, model and vision IDs, reply bridge URL and token, plus every enabled and disabled agent. Link keeps each agent’s port, API key, instructions, toggles, response window and head start. Visor can keep using the same provider URL, model ID and API key. Photos, chat history, diagnostics, WCS and Visor’s own preferences stay outside the backup.

### Save a setup

1. Tap **Export settings** near the top. You can do this while the servers run. While editing, Link exports the current form. If you changed the OpenBot connection, refresh agents first so keys stay tied to the correct account.
2. Enter a unique backup password of at least 12 characters twice. Save the password separately in your password manager. Link cannot recover it.
3. Tap **Choose location** and save the dated `.oblink` file in a private folder you can access after uninstalling Link, such as Documents. Wait for **Encrypted settings exported**. Keep a separate file for each test configuration you want to reuse.

### Restore a setup

1. On a fresh install, tap **Import settings** before finding agents. On a running install, tap **Stop and edit** first.
2. Pick your `.oblink` file, enter its password and tap **Review**. Check the host names and number of selected agents. Only import backups you created and trust.
3. Tap **Replace settings** to replace the entire setup, including unsaved edits. Cancel to keep your current setup. A wrong password or damaged backup fails before replacement.
4. Review the agent cards and tap **Save and start servers**. If all agents are disabled, enable at least one. You can restore without contacting OpenBot. If you revoked a token after exporting, update it before use.

Link uses a password-protected file with a fresh salt and nonce for each export. Version 1 uses PBKDF2-HMAC-SHA256 (600,000 iterations) and AES-256-GCM. Files are limited to 1 MiB. Link re-encrypts imported settings with the current installation’s Android Keystore key.

**Upgrading from 0.8.1 or earlier** — Try installing the new APK over the existing app first. If Android requires an uninstall because the debug signing key changed, record your current setup securely before removing the old build. Those versions have no export button, so you may need to enter credentials and update Visor’s agent key once. Future builds can restore your backup.

## 2. Choose what reaches each agent

| Custom instructions | Text submitted to OpenBot |
| --- | --- |
| Off (default) | Original system and developer text in order, then the latest user message, separated by blank lines. A lone user message is unchanged. |
| On | Your replacement text, one space, then the latest request. Link drops incoming system and developer text. |

To invoke a local glasses skill, paste its full OpenBot mention into the replacement field. Use the actual installed skill ID, in the form `@[glasses](skill:YOUR-SKILL-ID)`. Do not add a request placeholder. An example below the field shows what Link will send. This setting is per agent. An enabled blank override prevents startup.

OpenBot accepts one text field. Neither mode resends prior conversation turns, model settings or tools. Follow-ups use the existing main chat. In replacement mode, Link also strips a complete leading `[Sent from Visor. …]` block followed by a blank line when a client flattens it into the user message. Ordinary bracketed text is preserved.

## 3. Configure Quick response

Enable **Quick response** on Echo. Scroll below the agent cards. Enter the base URL of a trusted OpenAI-compatible model provider such as your oMLX server, ending in `/v1`, and the exact model ID. Enter the model API key if required. The optional vision ID selects a different model at the same endpoint for pictures. Use a model that accepts JPEG inputs. Never use Link's local URL as its own upstream.

The quick model receives the current request, context from requested tools, and photos where applicable. It does not receive the OpenBot credentials, custom prefix or conversation history. Link asks the model to disable thinking with `reasoning_effort: "none"` and `chat_template_kwargs.enable_thinking: false`. Model support varies. This does not change Echo’s model or reasoning.

| Example | Expected handling |
| --- | --- |
| “Call Hal” | Visor’s call tool. A failed or ambiguous call stays on the phone. |
| “Take a picture” or “Start recording” | Visor’s own shortcuts or camera tools. No Echo submission. |
| “Check my messages” | The model briefly reports Visor's result. |
| “Check my messages and draft a response” | Link adds the message result to the request for Echo. |
| “I just spoke with Hal” or “What did we decide?” | Echo receives the original request. Link returns the winning reply or a brief acknowledgment. |
| “Look at this label and identify the part” | The vision model extracts visible details. Echo receives those observations with the original question. |

Link recognizes common English commands for calls, message and notification checks, recent calls, photo and recording controls, finding the phone, opening apps, media and volume. The quick model can request only a matching built-in tool advertised by Visor. No agent calls or arbitrary MCP tools are offered. A local command is limited to one action. The model cannot take further actions based on content returned from a tool. Visor handles permissions. Disable unwanted tools in Visor.

For visual questions, Visor may attach the JPEG to the first request. If offered, Link can request the current view with `look_at_view`. Saving a photo with `take_photo` does not return a picture. Link sends the image to your vision endpoint, then sends only text observations to OpenBot. If there is no usable photo or vision result, Link reports the problem. It does not invent a description.

## 4. Connect Visor 4.2

Use **Meta AI → Custom wake phrase → Server for your phrase** for Hey Echo. Paste the URL and key copied from Echo's Link card, select the listed model and allow the service. Keep **Send voice audio** off for transcribed requests. Under **How it answers**, enable **Use the camera** for visual questions. Allow Voice photos for saved images. Enable phone tool access only where you want it. You can also use the regular OpenAI-compatible provider. Leave the existing Hey Meta provider in place if you only want the custom phrase.

The **Agents → Other** option does not supply the phone tool loop. Avoid using **Answer every question** as the connection for this setup. Remove duplicate agent forwarding prompts and tool routes. Visor may resolve camera keywords before they reach Link.

After an accepted handoff Link calls `end_conversation` if offered. Configure Echo’s glasses skill or WCS separately for later spoken results. With the window off you get the original 0.7 behavior.

### Check a missing photo

1. On the running agent card, tap **Test vision**. Link draws four random digits in a JPEG and asks the configured vision model to read them. The digits appear only in the image. The test skips Visor, your camera and Echo. A pass confirms that the model read this sample. An incorrect reading is inconclusive. Check the model ID, vision support and server settings.
2. With **Use the camera** enabled and **Send voice audio** off, ask “Hey Echo, what am I looking at?” while facing a harmless object. Check **Last camera request** on that agent's card. Match the timestamp with the question in Visor. The status stays in memory and includes no image or transcript.
3. If the still photo is missing and Live view is available, open it and ask the same question once. Visor can use an active live frame instead of waiting for a separate still. Close Live view after the test.

| Last camera request | What to check |
| --- | --- |
| No current image or camera tool, missing photo, or only a past photo | Check that this exact question has a photo in Visor. If it is missing, check Visor’s event log for “Got the photo” or “No photo arrived”. A shutter sound alone cannot confirm transfer. Link won’t substitute an earlier picture. |
| Camera requested, then no image | Visor received a request to look. Check whether Visor got the photo from the glasses and included it in the tool reply. |
| JPEG or PNG, byte count, model ID and reply time | Link forwarded the photo to the selected model and received text. If the answer ignores the picture, run **Test vision** and verify that the server loaded a model with image support. |
| Byte count and an error | Check the model endpoint, credentials, timeout or reported HTTP status. If the model returns no usable text, check its Chat Completions response. |

A missing photo or failed vision request stops before Echo. The response window starts only after the photo has been read. For an example of a timing problem on one Ray-Ban Display, see [Visor issue 231](https://github.com/macedonga/visor/issues/231).

## Response window and Echo head start

1. Enable Local scripts for the selected agent in OpenBot. Use the existing Linux OpenBot Glasses bridge from [host/server.mjs](../host/server.mjs) on that same machine. If absent, run `python3 host/install.py --bind YOUR_PRIVATE_VPN_IP --port 8787` from your checkout as the Linux user running OpenBot. Keep the bridge private. Prefer HTTPS or an encrypted VPN. The bridge token can also authorize actions outside Link. Do not use the local automation token, MCP key or old Link relay pairing code.
2. In Link tap **Stop and edit**. On Echo's card enable **Quick response** and move **Response window** to 3 seconds. Leave **Echo head start** at 350 ms. Below the agent cards enter the bridge origin (scheme, host and port without /v1) and the token from the file printed by the installer. Save and start. Existing local agent URLs and keys stay the same on an in-place upgrade.
3. After any necessary camera or phone data is collected, Link sends one main-chat request to OpenBot. The timer starts at submission, after MCP initialization. Link reads only the delivery for the selected agent and exact delivery ID. If the answer arrives during the head start, the local acknowledgment model need not run. Otherwise it starts after the head start. The first observed answer wins. The loser’s generation or lookup is cancelled, never the OpenBot job.
4. The agent card shows the winner and elapsed time. Increase the head start if you hear too many acknowledgments. A 3-second window is a ceiling, not a minimum wait. If the quick model takes 400 ms after a 350 ms lead, it can win at about 750 ms. With **Quick response** off, Link waits for the full window or a final answer, whichever comes first.
5. The window is adjustable from 0 to 10 seconds in 250 ms steps. Zero disables lookup, the default for existing agents. The lead is adjustable from 0 to 1,000 ms in 50 ms steps. If it reaches the window length, no draft is started. Missing answers, timeouts or bridge errors fall back to an acknowledgment after acceptance. The timer never cuts off the original send. An unconfirmed send produces a warning.

Visor receives one response from Link. A separately configured WCS announcement can still repeat an early answer. Link cannot suppress an independent notification from Echo. No settings in WCS are changed.

## 5. Verify on the phone

1. Try “I just spoke with Hal.” Confirm one OpenBot message and one spoken response. Check that the glasses skill handles the later answer.
2. Try a camera command, then check that no OpenBot message was created.
3. Say “Look at this label and identify the part.” Verify that the original question and visual observations arrive together in the same chat.
4. Try a simple message check and verify that it remains in Visor. A compound request can send up to 5,000 characters from the tool result to OpenBot, so use a trusted model and agent.

## API and limits

- Use the chosen agent's bearer key with `GET /v1/models` and `POST /v1/chat/completions`. Regular JSON and SSE replies are supported. The quick provider supports text and an inline JPEG or PNG. Tools require Visor's follow-up requests.
- Maximum accepted body is 8 MiB. The formatted OpenBot message can contain up to 32,000 characters. Keep the custom prefix short. Background writing jobs are rejected.
- Link suppresses repeated consecutive requests for five seconds. Tool results are matched by call ID. It never automatically retries the OpenBot send. Check chat before repeating an unconfirmed request.
- Keys and configuration are encrypted with Android Keystore. The app does not persist transcripts or images. OpenBot and your chosen model server may retain data according to their settings.
