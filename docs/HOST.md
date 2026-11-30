# Host service

Environment variables:

| Name | Purpose | Default |
| --- | --- | --- |
| `BRIDGE_TOKEN_FILE` | Required path to a private file containing a random token of at least 32 characters | None |
| `OPENBOT_AUTOMATION_DIR` | OpenBot's current profile automation directory | `~/.config/OpenBot/automation` |
| `BRIDGE_BIND` | Network interface to listen on | `127.0.0.1` |
| `BRIDGE_PORT` | Listen port | `8787` |
| `BRIDGE_ALLOWED_AGENTS` | Optional comma separated agent IDs; narrows the agents exposed | All agents with Local scripts enabled |
| `BRIDGE_TLS_CERT`, `BRIDGE_TLS_KEY` | Optional certificate chain and private key paths for direct HTTPS | HTTP |

Without systemd, set these variables and run `node host/server.mjs`. A TLS-terminating reverse proxy can connect to loopback HTTP. Do not add an `Origin` header; browser-origin requests are rejected. Only the native app should hold the pairing token.

The route allowlist deliberately excludes routine execution, context clearing, model settings changes, and approval acceptance. There is no public unauthenticated health endpoint. `GET /health` requires the pairing token and checks OpenBot availability.

For troubleshooting:

```sh
journalctl --user -u openbot-glasses -n 60
systemctl --user restart openbot-glasses
```

Do not put tokens into issue reports. If compromised, stop the service, replace its token with a new random value, restart it, and update the phone.

To uninstall the service:

```sh
systemctl --user disable --now openbot-glasses
```

This stops the service and leaves its files and token available for a later reinstall. It does not change OpenBot settings.
