# AURALIS Cloud Relay (Cloudflare Workers)

Zero-knowledge, end-to-end encrypted WebSocket relay for **AURALIS Connect** cross-network remote control.

- **Free Tier Friendly**: Uses Cloudflare Durable Objects with the **WebSocket Hibernation API** (idle connections consume zero wall-clock compute).
- **End-to-End Encrypted**: All playback status, track titles, queues, libraries, commands, and cover thumbnails are encrypted on-device with **AES-256-GCM** using a key derived from your private Relay Secret. The relay only sees opaque ciphertext and a hashed `roomId`.

## Option A: 1-Click Deploy (No CLI, No Node.js — 30 Seconds)

[![Deploy to Cloudflare Workers](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/Rueded/AURALIS/tree/main/cloud-relay)

1. Click the button above and sign into your free [Cloudflare](https://dash.cloudflare.com/) account.
2. Cloudflare will deploy your own private `auralis-cloud-relay` Worker automatically.
3. Copy your `https://auralis-cloud-relay.<your-subdomain>.workers.dev` URL into AURALIS (**Settings → Connectivity & Sync → AURALIS Cloud Relay**).

## Option B: CLI Deploy (Developers)

1. Install [Node.js 18+](https://nodejs.org/) and create a free [Cloudflare](https://dash.cloudflare.com/) account.
2. Open a terminal in `cloud-relay/` and run:
   ```bash
   npm install
   npx wrangler login
   npx wrangler deploy
   ```
3. Copy the deployed `https://auralis-cloud-relay.<your-subdomain>.workers.dev` URL.
4. On AURALIS (**Settings → Connectivity & Sync → AURALIS Cloud Relay**):
   - Paste your Worker URL
   - Tap **Generate Secret** (or enter your own passphrase)
   - Turn on **Enable Cloud Relay** and tap **Test Connection**
   - On your other device, sign in with the same Google Drive backup (auto-syncs encrypted config) or paste the same Worker URL + Secret.
