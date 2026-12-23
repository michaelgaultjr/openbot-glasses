# Echo setup for OpenBot Glasses 0.2.0

Use Echo with an existing Assistant agent or create a dedicated coordinator. You can switch agents later without changing your wake phrase. Keep the existing Linux bridge on port 8788.

## Phone and glasses

1. Before uninstalling an earlier preview, save the host URL, token and aliases. Android debug signatures can differ. Uninstalling clears phone history and settings.
2. Install the APK. Enter the original host URL and token, refresh agents and turn on Glasses connection. Grant Visor access for voice, display and glasses input.
3. Check your preferred agent and select it under **Primary assistant**. For a new agent, enable Local scripts and install your Glasses skill in OpenBot first. If your primary is unchecked or removed, routing switches off.
4. Keep Echo or enter another wake phrase like Oswin. In Visor → Meta AI, use a US English glasses voice and enroll the same custom wake phrase with three recordings. Keep your normal Visor model configured.
5. In Visor's custom wake phrase server settings, paste **Copy phrase server address** from the app (`http://127.0.0.1:18788/v1`). Paste **Copy private phrase key** as the API key. Allow access and choose **openbot-primary**. This key belongs to the phone and is separate from the Linux bridge token. Only the custom phrase server should use these values.
6. Say “Echo, reply with the word ready.” Verify one request in the selected agent’s chat and an answer on the glasses. Try “Hey Meta, Home Machine, reply with the word ready” to check direct routing. If custom enrollment is unavailable, “Hey Meta, Echo, reply with the word ready” works through the connected VDK route.

If model discovery fails, keep Glasses connection on, select an enabled primary agent and copy the current phone key again. Reinstalling from scratch changes that key. To disable, clear the custom server in Visor and choose Off in OpenBot Glasses.

## Suggested coordinator instructions

> You are Echo, my personal assistant. Answer simple requests yourself. For specialist work, check the available OpenBot teammates, choose the right one and send one clear task. Home Machine handles home automation and Money Machine handles personal finance. Use actual configured capabilities. For scheduling, use OpenBot routines, confirm the target, local time and recurrence and verify the saved schedule before saying it is scheduled. Ask if an essential detail is missing. Never repeat a device action because a response is delayed.
>
> For glasses requests, use the Glasses skill. Lead with a short spoken summary, followed by plain text if needed. Report verified outcomes. If a teammate is still working, say what is pending and report the result in OpenBot when it arrives. Never describe acceptance as successful completion.

## Behavior to verify

- Visor handles recognition. The companion accepts text on phone loopback only, ignores history and tool definitions except for requesting end_conversation when available, and forwards the current request with the Glasses reference. Photos and audio attachments are unsupported.
- Visor may intercept registered agent names anywhere in a sentence before contacting the custom server. Use “Echo, check the garage” for delegation and “Hey Meta, Home Machine, check the garage” for direct access. Named VDK requests require a leading address.
- Only the original Local Scripts delivery is tracked. Later teammate results and scheduled runs stay in OpenBot. Ask Echo for an update to read them on the glasses.
- If the native listening window persists, try disabling Respond without “Hey Meta” in Visor. Check timing, recognition, Dismiss and direct routing on paired glasses.
