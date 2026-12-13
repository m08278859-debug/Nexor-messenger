const ROOM_TTL_MS = 10 * 60 * 1000;
const MAX_SIGNAL_BYTES = 48 * 1024;
const MAX_PEERS = 2;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.headers.get("Upgrade")?.toLowerCase() === "websocket") {
      const room = url.searchParams.get("room") || "";
      const peerId = url.searchParams.get("peerId") || "";
      if (!/^[a-fA-F0-9]{32,64}$/.test(room) || !/^[A-Za-z0-9_-]{6,64}$/.test(peerId)) {
        return new Response("Invalid room or peer ID", { status: 400 });
      }
      const id = env.SIGNALING_ROOMS.idFromName(room.toLowerCase());
      return env.SIGNALING_ROOMS.get(id).fetch(request);
    }
    const id = env.DIRECTORY_STORE.idFromName("nexter-public-directory-v1");
    return env.DIRECTORY_STORE.get(id).fetch(request);
  }
};

export class SignalingRoom {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
  }

  async fetch(request) {
    if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") {
      return new Response("WebSocket required", { status: 426 });
    }
    const url = new URL(request.url);
    const room = (url.searchParams.get("room") || "").toLowerCase();
    const peerId = url.searchParams.get("peerId") || "";
    if (!/^[a-f0-9]{32,64}$/.test(room) || !/^[A-Za-z0-9_-]{6,64}$/.test(peerId)) {
      return new Response("Invalid join", { status: 400 });
    }

    const now = Date.now();
    const sockets = this.ctx.getWebSockets();
    const expiresAt = await this.ctx.storage.get("expiresAt");
    const consumedUntil = await this.ctx.storage.get("consumedUntil");
    if (sockets.length === 0 && consumedUntil && consumedUntil > now) {
      return new Response(JSON.stringify({ error: "INVITATION_ALREADY_USED" }), {
        status: 409, headers: { "content-type": "application/json" }
      });
    }
    if (expiresAt && expiresAt < now) {
      for (const socket of sockets) {
        try { socket.send(JSON.stringify({ type: "error", code: "ROOM_EXPIRED" })); socket.close(1000, "room expired"); } catch {}
      }
      return new Response("Room expired", { status: 410 });
    }
    if (sockets.length >= MAX_PEERS || sockets.some(s => s.deserializeAttachment()?.peerId === peerId)) {
      return new Response("Room full", { status: 409 });
    }

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment({ peerId, joinedAt: now, windowStartedAt: now, signalCount: 0 });

    if (sockets.length === 0) {
      const end = now + ROOM_TTL_MS;
      await this.ctx.storage.put({ expiresAt: end, consumedUntil: end });
      await this.ctx.storage.setAlarm(end);
      server.send(JSON.stringify({ type: "waiting-for-peer" }));
    } else {
      for (const peer of sockets) {
        try { peer.send(JSON.stringify({ type: "peer-ready" })); } catch {}
      }
      server.send(JSON.stringify({ type: "peer-ready" }));
    }
    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(socket, raw) {
    let message;
    try {
      const text = typeof raw === "string" ? raw : new TextDecoder().decode(raw);
      if (new TextEncoder().encode(text).byteLength > MAX_SIGNAL_BYTES) throw new Error("too large");
      message = JSON.parse(text);
    } catch {
      try { socket.send(JSON.stringify({ type: "error", code: "INVALID_JSON" })); } catch {}
      return;
    }

    const attachment = socket.deserializeAttachment() || {};
    const now = Date.now();
    if (!attachment.windowStartedAt || now - attachment.windowStartedAt >= 10_000) {
      attachment.windowStartedAt = now;
      attachment.signalCount = 0;
    }
    attachment.signalCount = (attachment.signalCount || 0) + 1;
    socket.serializeAttachment(attachment);
    if (attachment.signalCount > 80) {
      try { socket.send(JSON.stringify({ type: "error", code: "RATE_LIMITED" })); socket.close(1008, "rate limited"); } catch {}
      return;
    }

    let forwarded;
    if (message?.type === "offer" || message?.type === "answer") {
      if (typeof message.sdp !== "string" || message.sdp.length > MAX_SIGNAL_BYTES / 2) return;
      forwarded = { type: message.type, sdp: message.sdp };
    } else if (message?.type === "candidate") {
      if (typeof message.candidate !== "string" || message.candidate.length > 4096 ||
          (message.sdpMid != null && typeof message.sdpMid !== "string") ||
          !Number.isInteger(message.sdpMLineIndex)) return;
      forwarded = {
        type: "candidate",
        sdpMid: message.sdpMid || "",
        sdpMLineIndex: message.sdpMLineIndex,
        candidate: message.candidate
      };
    } else {
      try { socket.send(JSON.stringify({ type: "error", code: "UNSUPPORTED_SIGNAL" })); } catch {}
      return;
    }

    for (const peer of this.ctx.getWebSockets()) {
      if (peer !== socket) {
        try { peer.send(JSON.stringify(forwarded)); } catch {}
      }
    }
  }

  async webSocketClose(socket, code, reason) {
    await this.closeRoom(socket, reason || "peer-left");
  }

  async webSocketError(socket) {
    await this.closeRoom(socket, "peer-error");
  }

  async closeRoom(socket, reason) {
    for (const peer of this.ctx.getWebSockets()) {
      try {
        peer.send(JSON.stringify({ type: "peer-left", reason }));
        peer.close(1000, "peer-left");
      } catch {}
    }
    const expiresAt = await this.ctx.storage.get("expiresAt");
    if (expiresAt && expiresAt < Date.now()) {
      await this.ctx.storage.deleteAll();
    }
  }

  async alarm() {
    for (const socket of this.ctx.getWebSockets()) {
      try {
        socket.send(JSON.stringify({ type: "error", code: "ROOM_EXPIRED" }));
        socket.close(1000, "room expired");
      } catch {}
    }
    // Keep the one-time token marker until the original ten-minute expiry.
    const expiresAt = await this.ctx.storage.get("expiresAt");
    if (!expiresAt || expiresAt <= Date.now()) await this.ctx.storage.deleteAll();
  }
}

export class DirectoryStore {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
  }

  async fetch(request) {
    const url = new URL(request.url);
    const path = url.pathname;
    const ip = request.headers.get("CF-Connecting-IP") || "unknown";
    const rateKey = "rate:" + ip;
    const rate = await this.ctx.storage.get(rateKey);
    const now = Date.now();
    const bucket = !rate || now - rate.startedAt >= 60_000
      ? { startedAt: now, count: 1 }
      : { startedAt: rate.startedAt, count: rate.count + 1 };
    await this.ctx.storage.put(rateKey, bucket, { expirationTtl: 120 });
    if (bucket.count > 60) {
      return json({ error: "RATE_LIMITED", message: "Too many directory requests. Try again later." }, 429);
    }
    if (request.method === "POST" && path === "/v1/directory/challenge") {
      try {
        const body = await readJson(request);
        if (!validId(body.nexterId)) return json({ error: "INVALID_ID" }, 400);
        const challengeId = randomHex(16);
        const challenge = randomBase64Url(32);
        await this.ctx.storage.put("challenge:" + challengeId, {
          nexterId: body.nexterId.toUpperCase(), challenge
        }, { expirationTtl: 120 });
        return json({ challengeId, challenge, expiresInSeconds: 120 });
      } catch (error) {
        return json({ error: "INVALID_REQUEST", message: error.message }, error.status || 400);
      }
    }

    if (request.method === "POST" && path === "/v1/directory/register") {
      try {
        const body = await readJson(request);
        const id = typeof body.nexterId === "string" ? body.nexterId.toUpperCase() : "";
        const nickname = typeof body.nickname === "string" ? body.nickname.trim() : "";
        if (!validId(id) || !validNickname(nickname) || !validateBundle(body.identityBundle, id) ||
            typeof body.ownerPublicKey !== "string" || typeof body.challengeId !== "string" ||
            typeof body.signature !== "string") return json({ error: "INVALID_PROFILE" }, 400);

        const challengeKey = "challenge:" + body.challengeId;
        const pending = await this.ctx.storage.get(challengeKey);
        await this.ctx.storage.delete(challengeKey);
        if (!pending || pending.nexterId !== id ||
            !await verifyOwnerProof(body.ownerPublicKey, pending.challenge, body.signature)) {
          return json({ error: "INVALID_PROOF", message: "Profile ownership proof failed or expired." }, 401);
        }

        const profileKey = "profile:" + id;
        const existing = await this.ctx.storage.get(profileKey);
        if (existing && existing.ownerPublicKey !== body.ownerPublicKey) {
          return json({ error: "ID_ALREADY_CLAIMED", message: "This Nexter ID is already registered to another device identity." }, 409);
        }
        const now = new Date().toISOString();
        const record = {
          nexterId: id,
          nickname,
          identityBundle: body.identityBundle,
          ownerPublicKey: body.ownerPublicKey,
          createdAt: existing?.createdAt || now,
          updatedAt: now
        };
        await this.ctx.storage.put(profileKey, record);
        return json({
          registered: true,
          updated: Boolean(existing),
          nexterId: id,
          nickname,
          inviteUrl: new URL("/invite/" + id, request.url).toString()
        }, existing ? 200 : 201);
      } catch (error) {
        return json({ error: "INVALID_REQUEST", message: error.message }, error.status || 400);
      }
    }

    const profileMatch = path.match(/^\/v1\/directory\/profile\/([A-Fa-f0-9]{6,32})$/);
    if (request.method === "GET" && profileMatch) {
      const record = await this.ctx.storage.get("profile:" + profileMatch[1].toUpperCase());
      if (!record) return json({ error: "PROFILE_NOT_FOUND" }, 404);
      return json({
        nexterId: record.nexterId,
        nickname: record.nickname,
        identityBundle: record.identityBundle,
        createdAt: record.createdAt,
        updatedAt: record.updatedAt
      });
    }

    const inviteMatch = path.match(/^\/invite\/([A-Fa-f0-9]{6,32})$/);
    if (request.method === "GET" && inviteMatch) {
      const record = await this.ctx.storage.get("profile:" + inviteMatch[1].toUpperCase());
      if (!record) return new Response("<!doctype html><meta charset=\"utf-8\"><title>Nexter Messenger</title><h2>Профиль не найден</h2><p>Попроси отправителя сначала зарегистрировать Nexter ID.</p>", {
        status: 404, headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store" }
      });
      const id = encodeURIComponent(record.nexterId);
      const deepLink = "nexter://invite?from=" + id;
      const html = `<!doctype html><html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Приглашение в Nexter Messenger</title><body style="font:16px system-ui;background:#101416;color:#eef6f4;display:grid;place-items:center;min-height:90vh"><main style="max-width:420px;padding:28px;background:#1a2225;border-radius:20px"><h1>Nexter Messenger</h1><p><b>${escapeHtml(record.nickname)}</b> приглашает тебя в контакты.</p><p>Nexter ID: <b>${escapeHtml(record.nexterId)}</b></p><a href="${deepLink}" style="display:block;text-align:center;padding:14px;background:#75e0c1;color:#10201c;border-radius:12px;text-decoration:none;font-weight:700">Открыть Nexter Messenger</a><p style="font-size:12px;opacity:.7">После открытия проверь ID и отпечаток ключа отправителя. Приглашение само по себе не подтверждает личность.</p></main></body></html>`;
      return new Response(html, {
        headers: {
          "content-type": "text/html; charset=utf-8",
          "cache-control": "no-store",
          "x-content-type-options": "nosniff",
          "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'"
        }
      });
    }
    return json({ error: "NOT_FOUND" }, 404);
  }
}

async function readJson(request) {
  const text = await request.text();
  if (new TextEncoder().encode(text).byteLength > MAX_SIGNAL_BYTES) {
    throw Object.assign(new Error("Request body too large"), { status: 413 });
  }
  try { return JSON.parse(text); }
  catch { throw Object.assign(new Error("Invalid JSON"), { status: 400 }); }
}

function json(value, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff"
    }
  });
}

function validId(value) {
  return typeof value === "string" && /^[A-Fa-f0-9]{6,32}$/.test(value);
}
function validNickname(value) {
  return typeof value === "string" && value.length >= 1 && value.length <= 24 &&
    !/[\u0000-\u001f\u007f]/.test(value);
}
function validateBundle(encoded, id) {
  if (typeof encoded !== "string" || encoded.length > 32768) return false;
  try {
    const bundle = JSON.parse(encoded);
    return bundle.version === 1 && bundle.nexorId === id &&
      typeof bundle.encryptionPublicKey === "string" && bundle.encryptionPublicKey.length >= 20 &&
      bundle.encryptionPublicKey.length <= 16384 &&
      typeof bundle.signingPublicKey === "string" && bundle.signingPublicKey.length >= 20 &&
      bundle.signingPublicKey.length <= 16384;
  } catch { return false; }
}

async function verifyOwnerProof(publicKeyBase64, challenge, signatureBase64) {
  try {
    const keyBytes = Uint8Array.from(atob(publicKeyBase64), c => c.charCodeAt(0));
    const der = Uint8Array.from(atob(signatureBase64), c => c.charCodeAt(0));
    const signature = derEcdsaToRaw(der);
    const key = await crypto.subtle.importKey(
      "spki", keyBytes, { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]
    );
    return await crypto.subtle.verify(
      { name: "ECDSA", hash: "SHA-256" }, key, signature, new TextEncoder().encode(challenge)
    );
  } catch { return false; }
}

function derEcdsaToRaw(der) {
  let offset = 0;
  if (der[offset++] !== 0x30) throw new Error("bad signature");
  let sequenceLength = der[offset++];
  if (sequenceLength & 0x80) {
    const count = sequenceLength & 0x7f;
    sequenceLength = 0;
    for (let i = 0; i < count; i++) sequenceLength = (sequenceLength << 8) | der[offset++];
  }
  if (der[offset++] !== 0x02) throw new Error("bad r");
  const rLength = der[offset++];
  let r = der.slice(offset, offset + rLength); offset += rLength;
  if (der[offset++] !== 0x02) throw new Error("bad s");
  const sLength = der[offset++];
  let s = der.slice(offset, offset + sLength);
  while (r.length > 32 && r[0] === 0) r = r.slice(1);
  while (s.length > 32 && s[0] === 0) s = s.slice(1);
  if (r.length > 32 || s.length > 32) throw new Error("bad signature length");
  const raw = new Uint8Array(64);
  raw.set(r, 32 - r.length);
  raw.set(s, 64 - s.length);
  return raw;
}

function randomHex(bytes) {
  const data = crypto.getRandomValues(new Uint8Array(bytes));
  return Array.from(data, b => b.toString(16).padStart(2, "0")).join("");
}
function randomBase64Url(bytes) {
  const data = crypto.getRandomValues(new Uint8Array(bytes));
  let binary = "";
  for (const byte of data) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}
function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, char => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"
  })[char]);
}
