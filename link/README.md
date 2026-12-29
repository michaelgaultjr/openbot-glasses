# Set up OpenBot Link 0.6

Link accepts text requests from apps on the same Android phone and sends them to specific OpenBot main chats. It does not connect to Visor or WCS. You can use Visor as a client.

## 1. Connect OpenBot

1. In OpenBot, create an MCP connection limited to the agents you want to use. Grant Tasks for discovery and Chats for messages. Chats also permits reading chat history. Link uses only `list_agents` and `send_chat_message`. Give this access only to trusted apps.
2. On Android, install the preview APK. Use the full OpenBot MCP URL and MCP key. Prefer HTTPS. HTTP works for private IPv4 addresses on trusted networks. Tap **Find agents**.
3. Select one or more agents. Configure **Custom instructions** independently on each card, then tap **Save and start servers**. A persistent Android service notification indicates that Link is running. No other phone permissions or pairing codes are needed.
4. Copy each card’s URL and API key into the corresponding client. Do not give the client your OpenBot MCP key. Treat each server key as permission to send messages to that one agent.

The first URL is typically `http://127.0.0.1:18788/v1`. Use the URL shown for each agent. Ports and keys stay with the agent ID across refreshes. Changing the connection or removing an agent and rediscovering it creates fresh credentials. **Stop and edit** stops all servers. Uncheck an agent and restart to disable only that agent.

If you update an older installation in place, refresh agents and reselect them. Old proxy addresses and keys no longer work. No change to WCS is necessary. Existing services on other machines are not modified.

## 2. Choose what reaches each agent

| Custom instructions | Text submitted to OpenBot |
| --- | --- |
| Off (default) | Original system and developer text in order, then the latest user message, separated by blank lines. A lone user message is unchanged. |
| On | Your replacement text, one space, then the latest request. Link drops incoming system and developer text. |

To invoke a local glasses skill, paste its full OpenBot mention into the replacement field. Use the actual installed skill ID, in the form `@[glasses](skill:YOUR-SKILL-ID)`. Do not add a request placeholder. An example below the field shows what Link will send. This setting is per agent. An enabled blank override prevents startup.

OpenBot accepts one text field. Neither mode resends prior conversation turns, model settings or tools. Follow-ups use the existing main chat. In replacement mode, Link also strips a complete leading `[Sent from Visor. …]` block followed by a blank line when a client flattens it into the user message. Ordinary bracketed text is preserved.

## 3. Use Visor 4.2

Under **Agents → Other**, paste one server URL and its API key. Set **Name you say** to the matching name. Repeat for additional agents. Visor discovers one model per server.

For a direct path to Echo, turn on **Answer every question** for Echo. When using named agents through another assistant, that assistant can decide whether to delegate and how to phrase the request. Remove any old forwarding prompts or duplicate tool routes if they would submit the same request twice.

Try a harmless request such as “What time is it?” Open Echo’s chat and verify a single message with the intended prefix. Check the same test on a second agent with different instructions. The confirmation **Sent.** means OpenBot returned a message ID. It does not indicate that the task finished. The agent’s own skill or WCS can deliver the final response. Link never calls notification tools or polls for a result.

## API and limits

- Supply `Authorization: Bearer <agent API key>`. Use `GET /v1/models` and send the returned model ID in `POST /v1/chat/completions` with a JSON body and a final user message. Link accepts regular JSON and returns a short receipt in JSON or SSE (`stream: true`). It does not generate model answers.
- Text only, up to 32,000 characters after formatting. Images, audio, tool-result turns, wrong models and known Visor background writing prompts are rejected. Servers bind to IPv4 loopback and reject browser-origin requests.
- Identical consecutive requests to one agent within five seconds reuse the receipt. Link sends no automatic retries. For unconfirmed delivery, check the agent’s main chat before repeating the request.
- Settings and keys are stored using Android Keystore encryption. Link does not persist prompt history. The receiving OpenBot chat stores submitted messages.
