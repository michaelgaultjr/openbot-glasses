# Set up OpenBot Link 0.7

Link accepts Chat Completions requests from apps on the same Android phone and sends them to specific OpenBot main chats. Visor can request a tool through the normal provider protocol. Link never initiates a Visor or WCS connection. 

## 1. Connect OpenBot

1. In OpenBot, create an MCP connection limited to the agents you want to use. Grant Tasks for discovery and Chats for messages. Chats also permits reading chat history. Link uses only `list_agents` and `send_chat_message`. Give this access only to trusted apps.
2. On Android, install the preview APK. Use the full OpenBot MCP URL and MCP key. Prefer HTTPS. HTTP works for private IPv4 addresses on trusted networks. Tap **Find agents**.
3. Select one or more agents. Configure **Custom instructions** and **Quick response** independently on each card as described below, then tap **Save and start servers**. A persistent Android service notification indicates that Link is running. No other phone permissions or pairing codes are needed.
4. Copy each card’s URL and API key into the corresponding client. Do not give the client your OpenBot MCP key. Treat each server key as permission to send messages to that one agent.

The first URL is typically `http://127.0.0.1:18788/v1`. Use the URL shown for each agent. Ports and keys stay with the agent ID across refreshes. Changing the connection or removing an agent and rediscovering it creates fresh credentials. **Stop and edit** stops all servers. Uncheck an agent and restart to disable only that agent.

Settings, ports and keys carry forward from 0.6 if Android accepts the APK as an update. For versions before 0.6, refresh agents and reselect them. Old proxy addresses and keys no longer work. No change to WCS is necessary. Existing services on other machines are not modified.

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
| “I just spoke with Hal” or “What did we decide?” | Echo receives the original request. Link speaks a brief acknowledgment once accepted. |
| “Look at this label and identify the part” | The vision model extracts visible details. Echo receives those observations with the original question. |

Link recognizes common English commands for calls, message and notification checks, recent calls, photo and recording controls, finding the phone, opening apps, media and volume. The quick model can request only a matching built-in tool advertised by Visor. No agent calls or arbitrary MCP tools are offered. A local command is limited to one action. The model cannot take further actions based on content returned from a tool. Visor handles permissions. Disable unwanted tools in Visor.

For visual questions, Visor may attach the JPEG to the first request. If offered, Link can request the current view with `look_at_view`. Saving a photo with `take_photo` does not return a picture. Link sends the image to your vision endpoint, then sends only text observations to OpenBot. If there is no usable photo or vision result, Link reports the problem. It does not invent a description.

## 4. Connect Visor 4.2

Use **Meta AI → Custom wake phrase → Server for your phrase** for Hey Echo. Paste the URL and key copied from Echo's Link card, select the listed model and allow the service. Keep **Send voice audio** off for transcribed requests. Under **How it answers**, enable **Use the camera** for visual questions. Allow Voice photos for saved images. Enable phone tool access only where you want it. You can also use the regular OpenAI-compatible provider. Leave the existing Hey Meta provider in place if you only want the custom phrase.

The **Agents → Other** option does not supply the phone tool loop. Avoid using **Answer every question** as the connection for this setup. Remove duplicate agent forwarding prompts and tool routes. Visor may resolve camera keywords before they reach Link.

After an accepted handoff Link calls `end_conversation` if offered and gives a brief acknowledgment. Echo can take as long as needed in its main chat. Configure Echo’s glasses skill or WCS separately for a later spoken result. Link does not wait for the final answer. With **Quick response** off the behavior remains “Sent.” for text requests.

## 5. Verify on the phone

1. Try “I just spoke with Hal.” Confirm one OpenBot message and one quick acknowledgment. Check that the glasses skill handles the later answer.
2. Try a camera command, then check that no OpenBot message was created.
3. Say “Look at this label and identify the part.” Verify that the original question and visual observations arrive together in the same chat.
4. Try a simple message check and verify that it remains in Visor. A compound request can send up to 5,000 characters from the tool result to OpenBot, so use a trusted model and agent.

## API and limits

- Use the chosen agent's bearer key with `GET /v1/models` and `POST /v1/chat/completions`. Regular JSON and SSE replies are supported. The quick provider supports text and an inline JPEG or PNG. Tools require Visor's follow-up requests.
- Maximum accepted body is 8 MiB. The formatted OpenBot message can contain up to 32,000 characters. Keep the custom prefix short. Background writing jobs are rejected.
- Link suppresses repeated consecutive requests for five seconds. Tool results are matched by call ID. It never automatically retries the OpenBot send. Check chat before repeating an unconfirmed request.
- Keys and configuration are encrypted with Android Keystore. The app does not persist transcripts or images. OpenBot and your chosen model server may retain data according to their settings.
