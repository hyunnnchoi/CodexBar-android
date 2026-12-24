# CodexBar for Android

> Android port of [**CodexBar**](https://github.com/steipete/CodexBar) by [@steipete](https://github.com/steipete), the macOS menu bar app that shows how much of your AI plans is left.

See what is left of Claude, Codex, Copilot and other AI plans on your phone: in the app, a home screen widget, a Quick Settings tile and a notification.

<p align="center">
  <img src="docs/screenshots/dashboard.png" width="240" alt="Dashboard" />
  <img src="docs/screenshots/dashboard-dark.png" width="240" alt="Dashboard in dark mode" />
  <img src="docs/screenshots/settings-desktop.png" width="240" alt="Connecting a computer" />
</p>
<p align="center">
  <img src="docs/screenshots/widget.png" width="280" alt="Home screen widget" />
</p>

## Two ways to get your usage

Choose one in **Settings › Get usage from**. The app never mixes the two and never switches by itself.

| | **My computer** (recommended) | **This phone** |
|---|---|---|
| Who asks the services | CodexBar on your Mac or Linux computer | The app |
| Logins on the phone | None, only a token for your computer | One per service, encrypted |
| Services | Everything CodexBar supports | The 16 listed below |
| Needs | CodexBar and Tailscale running on the computer | Nothing else |
| Claude | Keeps working | An access token lasts a few hours, [see below](#why-claude-and-codex-logins-expire) |

### My computer, over Tailscale

The app reads the usage snapshot of CodexBar's own HTTP server. Nothing else has to be installed on the computer.

1. Install [Tailscale](https://tailscale.com/download) on the computer and the phone, signed in to the same tailnet.
2. On a Mac, update CodexBar to **0.77 or later** and open **Settings › Advanced › HTTP server**:
   - bind address: the Tailscale IP of the Mac, `100.x.y.z`
   - port: `8080`
   - server token: generate one and copy it
   - turn on "Allow unencrypted HTTP outside this Mac" and the server, then press Apply
3. In the app, open **Settings › Get usage from › My computer**, enter the address and the token, and tap **Check and connect**.

Start Tailscale before CodexBar: the server cannot use the address while Tailscale is off. If the status under **HTTP server** is not "Running" after a restart, press Apply again.

On Linux, or without the Mac app, start the server from a terminal (CLI 0.48.1 or later):

```bash
export CODEXBAR_DASHBOARD_TOKEN="$(openssl rand -hex 32)"; echo "$CODEXBAR_DASHBOARD_TOKEN"
codexbar serve --host "$(tailscale ip -4)" --port 8080 --allow-plain-http
```

The connection is plain HTTP inside Tailscale's encrypted tunnel. The app sends the token without TLS only over a connection that goes from the phone's Tailscale address to another one. HTTPS addresses, for example through `tailscale serve`, work as well.

### This phone

Open a service in **Settings › Services on this phone**, paste its key and tap **Check and save**. A login that the service refuses is not stored.

| Service | Login | Shows |
|---|---|---|
| Claude | Claude Code access token or credentials JSON | session, weekly and per-model limits, extra usage |
| Codex | `~/.codex/auth.json` | session, weekly and Spark limits, credits |
| Gemini | `~/.gemini/oauth_creds.json` and OAuth client | daily limits; Code Assist Standard, Enterprise and Workspace accounts only |
| GitHub Copilot | GitHub token (`gh auth token`) | premium requests, chat |
| OpenRouter | API key | balance, key limit, spending |
| z.ai | API key | session, weekly, MCP tools |
| Kimi Code | Kimi Code key | session, weekly, monthly |
| MiniMax | coding or token plan key | session, weekly |
| OpenCode Go | API key | session, weekly, monthly |
| Ollama Cloud | API key | session, weekly or monthly allowance |
| Synthetic | API key | weekly, search |
| ElevenLabs | API key with `user_read` | credits |
| DeepSeek, Moonshot, Poe, Venice | API key | balance |

Google ended Gemini CLI quota for personal, AI Pro and AI Ultra accounts on 18 June 2026. The app says so instead of asking for a new login.

<details>
<summary>Where to find the Claude, Codex and Gemini logins</summary>

**Claude**, from the macOS keychain. On Linux it is `~/.claude/.credentials.json`.

```bash
security find-generic-password -s "Claude Code-credentials" -w | pbcopy
```

**Codex**

```bash
pbcopy < ~/.codex/auth.json
```

**Gemini**: the contents of `~/.gemini/oauth_creds.json`, plus `OAUTH_CLIENT_ID` and `OAUTH_CLIENT_SECRET` from the source of the installed Gemini CLI (`code_assist/oauth2.js`).

</details>

#### Why Claude and Codex logins expire

Claude and Codex use refresh tokens that work exactly once. A login copied from your computer is still in use there: when both sides renew it, one of them is signed out. The app therefore uses a copied access token until it expires and does not renew it. It then keeps showing the last reading, with its age.

For Codex you can give the phone a login of its own. Sign in to a separate folder, paste the resulting `~/.codex-phone/auth.json` and turn on **Only this phone uses this login**. The app then renews it.

```bash
mkdir -p ~/.codex-phone && CODEX_HOME=~/.codex-phone codex login
```

For Claude, use **My computer**.

## Refreshing

- In the background every 15, 30, 60 or 120 minutes, or only by hand. Android decides the exact moment; exempting the app from battery optimization makes it more punctual.
- When you open the app, shortly after a limit resets, and whenever you pull down or tap refresh.
- A service that fails keeps its last reading, shows its age and says what went wrong. A service that asks for a pause gets it.

The mark on a bar is the time left until the reset. A bar that reaches past the mark lasts at your current pace.

## Download

Pre-built APKs are available on the [Releases](https://github.com/hyunnnchoi/codexbar-android/releases) page.

I do **system software** for a living — I'm not smart enough to sneak viruses into an Android app.

## Privacy

There is no backend. Logins are stored encrypted on the phone, are never backed up and go only to the service they belong to. The debug build logs addresses and status codes, never tokens.

## Build

Needs JDK 17 and the Android SDK (API 35).

```bash
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # unit, screen and whole-app tests; no device needed
./gradlew recordRoborazziDebug # the same, and writes pictures to app/build/outputs/roborazzi
```

How it fits together: `QuotaRefresher` is the only place that updates usage. It asks either `PhoneReader` (one `UsageFetcher` per service) or `DesktopReader`, stores one `UsageSnapshot`, and publishes it. Dashboard, widget, tile and notifications only read that snapshot.

To add a service, add an entry to `AiService`, write its `UsageFetcher`, and list it in `NetworkModule`.

## Acknowledgments

Based on [CodexBar](https://github.com/steipete/CodexBar) by Peter Steinberger. The provider icons are converted from it ([MIT license](licenses/CodexBar-MIT.txt)). Names and logos belong to their owners, who are not affiliated with this app.

The idea of reading usage from a computer over Tailscale comes from [codexbar-android-tailnet](https://github.com/simonsteiner/codexbar-android-tailnet), a fork of this app.

## License

[MIT](LICENSE)
