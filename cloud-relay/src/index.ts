/**
 * AURALIS Cloud Relay — Blind End-to-End Encrypted WebSocket Relay
 *
 * Security & privacy model:
 * - No accounts, no database, no plaintext metadata ever stored or read.
 * - Clients derive `roomId = sha256("auralis-relay-room-v1:" + secret)` and connect to
 *   `wss://<host>/relay/<roomId>?deviceId=<opaqueDeviceId>`.
 * - All business payloads (playback status, track title, queue, library, commands, cover thumbnails)
 *   are encrypted client-side with AES-256-GCM before crossing the wire.
 * - Uses Cloudflare Durable Objects WebSocket Hibernation API so idle sockets cost zero compute.
 */

export interface Env {
  RELAY_ROOMS: DurableObjectNamespace;
}

interface PeerAttachment {
  deviceId: string;
  connectedAt: number;
}

interface RelayEnvelope {
  type: "hello" | "ping" | "pong" | "rpc_req" | "rpc_res" | "presence" | "status_push";
  from?: string;
  to?: string;
  reqId?: string;
  iv?: string;
  ct?: string;
  peers?: string[];
  ts?: number;
}

const ROOM_ID_RE = /^[a-f0-9]{32,64}$/i;
const DEVICE_ID_RE = /^[a-zA-Z0-9._-]{3,64}$/;
const MAX_FRAME_BYTES = 160 * 1024; // 160 KB cap (plenty for status/queue/library/160px cover)

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);

    // Health check endpoint used by AURALIS Settings "Test Connection" button
    if (url.pathname === "/health" || url.pathname === "/") {
      return new Response(
        JSON.stringify({
          ok: true,
          service: "auralis-cloud-relay",
          protocol: 1,
          ts: Date.now()
        }),
        {
          status: 200,
          headers: {
            "content-type": "application/json; charset=utf-8",
            "cache-control": "no-store"
          }
        }
      );
    }

    // WebSocket room route: /relay/<roomId>?deviceId=<id>
    if (url.pathname.startsWith("/relay/")) {
      if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") {
        return new Response("Expected WebSocket Upgrade", { status: 426 });
      }
      const roomId = url.pathname.slice("/relay/".length).split("/")[0]?.trim() ?? "";
      const deviceId = url.searchParams.get("deviceId")?.trim() ?? "";
      if (!ROOM_ID_RE.test(roomId)) {
        return new Response("Invalid roomId", { status: 400 });
      }
      if (!DEVICE_ID_RE.test(deviceId)) {
        return new Response("Invalid deviceId", { status: 400 });
      }

      const id = env.RELAY_ROOMS.idFromName(roomId.toLowerCase());
      const stub = env.RELAY_ROOMS.get(id);
      return stub.fetch(request);
    }

    return new Response("Not Found", { status: 404 });
  }
};

export class AuralisRelayRoom implements DurableObject {
  private readonly ctx: DurableObjectState;

  constructor(ctx: DurableObjectState, _env: Env) {
    this.ctx = ctx;
  }

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const deviceId = url.searchParams.get("deviceId")?.trim() ?? "";
    if (!DEVICE_ID_RE.test(deviceId)) {
      return new Response("Invalid deviceId", { status: 400 });
    }

    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);

    // Replace any stale socket from the exact same deviceId (e.g. fast network switch)
    for (const existing of this.ctx.getWebSockets(deviceId)) {
      try {
        existing.close(4000, "Replaced by newer session");
      } catch {
        // Ignore already-closed socket
      }
    }

    // Accept via Hibernation API and tag with deviceId for O(1) routing
    this.ctx.acceptWebSocket(server, [deviceId]);
    const attachment: PeerAttachment = { deviceId, connectedAt: Date.now() };
    server.serializeAttachment(attachment);

    // Broadcast updated peer list to everyone in the room
    this.broadcastPresence();

    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    const raw = typeof message === "string"
      ? message
      : new TextDecoder().decode(message);

    if (raw.length > MAX_FRAME_BYTES) {
      return;
    }

    let msg: RelayEnvelope;
    try {
      msg = JSON.parse(raw) as RelayEnvelope;
    } catch {
      return;
    }

    const att = ws.deserializeAttachment() as PeerAttachment | null;
    const senderId = att?.deviceId;
    if (!senderId) return;

    if (msg.type === "ping") {
      this.safeSend(ws, JSON.stringify({ type: "pong", ts: Date.now() }));
      return;
    }

    if (msg.type === "hello") {
      this.broadcastPresence();
      return;
    }

    // Blind-forward encrypted RPC requests / responses / status pushes
    if (msg.type === "rpc_req" || msg.type === "rpc_res" || msg.type === "status_push") {
      if (!msg.iv || !msg.ct) return;
      const out = JSON.stringify({
        type: msg.type,
        from: senderId,
        to: msg.to ?? "",
        reqId: msg.reqId ?? "",
        iv: msg.iv,
        ct: msg.ct,
        ts: Date.now()
      });

      if (msg.to && msg.to.trim().length > 0) {
        const targets = this.ctx.getWebSockets(msg.to.trim());
        for (const target of targets) {
          if (target !== ws) this.safeSend(target, out);
        }
      } else {
        for (const peer of this.ctx.getWebSockets()) {
          if (peer !== ws) this.safeSend(peer, out);
        }
      }
    }
  }

  async webSocketClose(ws: WebSocket, _code: number, _reason: string, _wasClean: boolean): Promise<void> {
    try {
      ws.close();
    } catch {
      // ignore
    }
    this.broadcastPresence();
  }

  async webSocketError(ws: WebSocket, _error: unknown): Promise<void> {
    try {
      ws.close(1011, "Socket error");
    } catch {
      // ignore
    }
    this.broadcastPresence();
  }

  private broadcastPresence(): void {
    const sockets = this.ctx.getWebSockets();
    const ids = new Set<string>();
    for (const s of sockets) {
      const att = s.deserializeAttachment() as PeerAttachment | null;
      if (att?.deviceId) ids.add(att.deviceId);
    }
    const payload = JSON.stringify({
      type: "presence",
      peers: Array.from(ids),
      ts: Date.now()
    });
    for (const s of sockets) {
      this.safeSend(s, payload);
    }
  }

  private safeSend(ws: WebSocket, data: string): void {
    try {
      ws.send(data);
    } catch {
      try {
        ws.close(1011, "Send failed");
      } catch {
        // ignore
      }
    }
  }
}
