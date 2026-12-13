const http = require("node:http");
const crypto = require("node:crypto");
const fs = require("node:fs");
const path = require("node:path");
const { WebSocketServer, WebSocket } = require("ws");

const PORT = Number(process.env.PORT || 8080);
const ROOM_TTL_MS = 10 * 60 * 1000;
const MAX_SIGNAL_BYTES = 48 * 1024;
const MAX_CONNECTIONS = 500;
const MAX_ROOMS = 500;
const JOIN_TIMEOUT_MS = 15_000;
const DIRECTORY_CHALLENGE_TTL_MS = 2 * 60 * 1000;
const DIRECTORY_MAX_BODY_BYTES = 48 * 1024;
const DIRECTORY_MAX_PROFILES = 100_000;
const DIRECTORY_RATE_WINDOW_MS = 60_000;
const DIRECTORY_RATE_MAX = 60;
const DATA_FILE = process.env.DIRECTORY_DATA_FILE || path.join(__dirname, "data", "directory.json");
const DIRECTORY_STORAGE_READY = process.env.DIRECTORY_STORAGE_READY === "true";
const rooms = new Map();
const consumedRoomTokens = new Map();
const directoryChallenges = new Map();
const directoryRate = new Map();
const adminLoginRate = new Map();
const ADMIN_LOGIN_WINDOW_MS = 15 * 60 * 1000;
const ADMIN_LOGIN_MAX_ATTEMPTS = 5;

function verifyAdminPassword(password) {
  const configured = process.env.NEXTER_ADMIN_PASSWORD_HASH || "";
  const parts = configured.split("$");
  if (parts.length !== 3 || parts[0] !== "scrypt") return false;
  try {
    const salt = Buffer.from(parts[1], "base64url");
    const expected = Buffer.from(parts[2], "base64url");
    if (salt.length < 16 || expected.length !== 32) return false;
    const actual = crypto.scryptSync(password, salt, 32, { N: 16384, r: 8, p: 1, maxmem: 64 * 1024 * 1024 });
    return crypto.timingSafeEqual(expected, actual);
  } catch { return false; }
}

function issueAdminToken() {
  const secret = process.env.NEXTER_ADMIN_TOKEN_SECRET || "";
  if (Buffer.byteLength(secret) < 32) return null;
  const now = Math.floor(Date.now() / 1000);
  const payload = Buffer.from(JSON.stringify({ sub: "owner", iat: now, exp: now + 8 * 60 * 60 })).toString("base64url");
  const signature = crypto.createHmac("sha256", secret).update(payload).digest("base64url");
  return payload + "." + signature;
}

function allowAdminLogin(request, response) {
  const ip = request.socket.remoteAddress || "unknown";
  const now = Date.now();
  let bucket = adminLoginRate.get(ip);
  if (!bucket || now - bucket.startedAt >= ADMIN_LOGIN_WINDOW_MS) {
    bucket = { startedAt: now, count: 0 };
    adminLoginRate.set(ip, bucket);
  }
  bucket.count += 1;
  if (bucket.count <= ADMIN_LOGIN_MAX_ATTEMPTS) return true;
  sendJson(response, 429, { error: "ADMIN_LOGIN_RATE_LIMITED", message: "Too many attempts. Try again later." });
  return false;
}


function loadDirectory() {
  try {
    const parsed = JSON.parse(fs.readFileSync(DATA_FILE, "utf8"));
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) throw new Error("invalid directory database");
    return new Map(Object.entries(parsed));
  } catch (error) {
    if (error.code === "ENOENT") return new Map();
    throw error;
  }
}
const directory = loadDirectory();

function persistDirectory() {
  fs.mkdirSync(path.dirname(DATA_FILE), { recursive: true });
  const temp = DATA_FILE + ".tmp";
  const data = Object.fromEntries(directory);
  const fd = fs.openSync(temp, "w", 0o600);
  try {
    fs.writeFileSync(fd, JSON.stringify(data), "utf8");
    fs.fsyncSync(fd);
  } finally {
    fs.closeSync(fd);
  }
  fs.renameSync(temp, DATA_FILE);
}

function sendJson(response, status, value) {
  response.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "x-content-type-options": "nosniff"
  });
  response.end(JSON.stringify(value));
}

function readJson(request) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    request.on("data", chunk => {
      size += chunk.length;
      if (size > DIRECTORY_MAX_BODY_BYTES) {
        reject(Object.assign(new Error("Request body too large"), { status: 413 }));
        request.destroy();
        return;
      }
      chunks.push(chunk);
    });
    request.on("end", () => {
      try { resolve(JSON.parse(Buffer.concat(chunks).toString("utf8"))); }
      catch { reject(Object.assign(new Error("Invalid JSON"), { status: 400 })); }
    });
    request.on("error", reject);
  });
}

function allowDirectoryRequest(request, response) {
  const ip = request.socket.remoteAddress || "unknown";
  const now = Date.now();
  let bucket = directoryRate.get(ip);
  if (!bucket || now - bucket.startedAt >= DIRECTORY_RATE_WINDOW_MS) {
    bucket = { startedAt: now, count: 0 };
    directoryRate.set(ip, bucket);
  }
  bucket.count += 1;
  if (bucket.count <= DIRECTORY_RATE_MAX) return true;
  sendJson(response, 429, { error: "RATE_LIMITED", message: "Too many directory requests. Try again later." });
  return false;
}

function validId(value) {
  return typeof value === "string" && /^[A-Fa-f0-9]{6,32}$/.test(value);
}
function validNickname(value) {
  return typeof value === "string" && value.trim().length >= 1 && value.trim().length <= 24 &&
    !/[\u0000-\u001f\u007f]/.test(value);
}
function validateBundle(encoded, id) {
  if (typeof encoded !== "string" || encoded.length > 32_768) return null;
  try {
    const bundle = JSON.parse(encoded);
    if (bundle.version !== 1 || bundle.nexorId !== id ||
        typeof bundle.encryptionPublicKey !== "string" || bundle.encryptionPublicKey.length < 20 ||
        bundle.encryptionPublicKey.length > 16_384 ||
        typeof bundle.signingPublicKey !== "string" || bundle.signingPublicKey.length < 20 ||
        bundle.signingPublicKey.length > 16_384) return null;
    return bundle;
  } catch { return null; }
}
function verifyOwnerProof(publicKeyBase64, challenge, signatureBase64) {
  try {
    if (typeof publicKeyBase64 !== "string" || publicKeyBase64.length > 2048 ||
        typeof signatureBase64 !== "string" || signatureBase64.length > 2048) return false;
    const key = crypto.createPublicKey({
      key: Buffer.from(publicKeyBase64, "base64"),
      format: "der",
      type: "spki"
    });
    return key.asymmetricKeyType === "ec" &&
      crypto.verify("sha256", Buffer.from(challenge, "utf8"), key, Buffer.from(signatureBase64, "base64"));
  } catch { return false; }
}

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, char => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"
  })[char]);
}

const server = http.createServer(async (request, response) => {
  const url = new URL(request.url, "http://localhost");

  if (request.method === "GET" && url.pathname === "/health") {
    sendJson(response, 200, { status: "ok", service: "nexor-signaling", directoryProfiles: directory.size });
    return;
  }

  if (request.method === "POST" && url.pathname === "/v1/admin/auth/login") {
    if (!allowAdminLogin(request, response)) return;
    try {
      const body = await readJson(request);
      const password = typeof body.password === "string" ? body.password : "";
      if (password.length < 12 || password.length > 256) {
        return sendJson(response, 401, { error: "INVALID_ADMIN_CREDENTIALS" });
      }
      if (!process.env.NEXTER_ADMIN_PASSWORD_HASH || !process.env.NEXTER_ADMIN_TOKEN_SECRET) {
        return sendJson(response, 503, { error: "ADMIN_AUTH_NOT_CONFIGURED", message: "Owner authentication is not configured on the server." });
      }
      if (!verifyAdminPassword(password)) {
        return sendJson(response, 401, { error: "INVALID_ADMIN_CREDENTIALS" });
      }
      const token = issueAdminToken();
      if (!token) return sendJson(response, 503, { error: "ADMIN_AUTH_NOT_CONFIGURED" });
      adminLoginRate.delete(request.socket.remoteAddress || "unknown");
      return sendJson(response, 200, { authenticated: true, token, expiresInSeconds: 28800 });
    } catch (error) {
      return sendJson(response, error.status || 400, { error: "INVALID_REQUEST", message: error.message });
    }
  }

  if (url.pathname.startsWith("/v1/directory/")) {
    if (!allowDirectoryRequest(request, response)) return;

    if (request.method === "POST" && url.pathname === "/v1/directory/challenge") {
      try {
        const body = await readJson(request);
        if (!validId(body.nexterId)) return sendJson(response, 400, { error: "INVALID_ID" });
        const challenge = crypto.randomBytes(32).toString("base64url");
        const challengeId = crypto.randomBytes(16).toString("hex");
        directoryChallenges.set(challengeId, {
          nexterId: body.nexterId.toUpperCase(),
          challenge,
          expiresAt: Date.now() + DIRECTORY_CHALLENGE_TTL_MS
        });
        sendJson(response, 200, { challengeId, challenge, expiresInSeconds: 120 });
      } catch (error) {
        sendJson(response, error.status || 400, { error: "INVALID_REQUEST", message: error.message });
      }
      return;
    }

    if (request.method === "POST" && url.pathname === "/v1/directory/register") {
      try {
        const body = await readJson(request);
        const id = typeof body.nexterId === "string" ? body.nexterId.toUpperCase() : "";
        const nickname = typeof body.nickname === "string" ? body.nickname.trim() : "";
        const bundle = validateBundle(body.identityBundle, id);
        if (!validId(id) || !validNickname(nickname) || !bundle ||
            typeof body.ownerPublicKey !== "string" ||
            typeof body.challengeId !== "string" || typeof body.signature !== "string") {
          return sendJson(response, 400, { error: "INVALID_PROFILE" });
        }
        const pending = directoryChallenges.get(body.challengeId);
        directoryChallenges.delete(body.challengeId);
        if (!pending || pending.expiresAt < Date.now() || pending.nexterId !== id ||
            !verifyOwnerProof(body.ownerPublicKey, pending.challenge, body.signature)) {
          return sendJson(response, 401, { error: "INVALID_PROOF", message: "Profile ownership proof failed or expired." });
        }

        if (!DIRECTORY_STORAGE_READY) {
          return sendJson(response, 503, {
            error: "DIRECTORY_STORAGE_NOT_CONFIGURED",
            message: "Persistent directory storage has not been enabled for this service yet."
          });
        }
        const existing = directory.get(id);
        if (existing && existing.ownerPublicKey !== body.ownerPublicKey) {
          return sendJson(response, 409, { error: "ID_ALREADY_CLAIMED", message: "This Nexter ID is already registered to another device identity." });
        }
        if (!existing && directory.size >= DIRECTORY_MAX_PROFILES) {
          return sendJson(response, 503, { error: "DIRECTORY_FULL" });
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
        directory.set(id, record);
        try { persistDirectory(); }
        catch (error) {
          if (existing) directory.set(id, existing); else directory.delete(id);
          return sendJson(response, 507, { error: "DIRECTORY_STORAGE_UNAVAILABLE", message: "Persistent directory storage is not configured." });
        }
        sendJson(response, existing ? 200 : 201, {
          registered: true,
          updated: Boolean(existing),
          nexterId: id,
          nickname,
          inviteUrl: "https://" + request.headers.host + "/invite/" + id
        });
      } catch (error) {
        sendJson(response, error.status || 400, { error: "INVALID_REQUEST", message: error.message });
      }
      return;
    }

    const match = url.pathname.match(/^\/v1\/directory\/profile\/([A-Fa-f0-9]{6,32})$/);
    if (request.method === "GET" && match) {
      const record = directory.get(match[1].toUpperCase());
      if (!record) return sendJson(response, 404, { error: "PROFILE_NOT_FOUND" });
      sendJson(response, 200, {
        nexterId: record.nexterId,
        nickname: record.nickname,
        identityBundle: record.identityBundle,
        createdAt: record.createdAt,
        updatedAt: record.updatedAt
      });
      return;
    }

    sendJson(response, 404, { error: "NOT_FOUND" });
    return;
  }

  const inviteMatch = url.pathname.match(/^\/invite\/([A-Fa-f0-9]{6,32})$/);
  if (request.method === "GET" && inviteMatch) {
    const record = directory.get(inviteMatch[1].toUpperCase());
    if (!record) {
      response.writeHead(404, { "content-type": "text/html; charset=utf-8", "cache-control": "no-store" });
      response.end("<!doctype html><meta charset=\"utf-8\"><title>Nexter Messenger</title><h2>Профиль не найден</h2><p>Попроси отправителя сначала зарегистрировать Nexter ID в приложении.</p>");
      return;
    }
    const id = encodeURIComponent(record.nexterId);
    const deepLink = "nexter://invite?from=" + id;
    response.writeHead(200, {
      "content-type": "text/html; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
      "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'"
    });
    response.end(`<!doctype html><html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Приглашение в Nexter Messenger</title><body style="font:16px system-ui;background:#101416;color:#eef6f4;display:grid;place-items:center;min-height:90vh"><main style="max-width:420px;padding:28px;background:#1a2225;border-radius:20px"><h1>Nexter Messenger</h1><p><b>${escapeHtml(record.nickname)}</b> приглашает тебя в контакты.</p><p>Nexter ID: <b>${escapeHtml(record.nexterId)}</b></p><a href="${deepLink}" style="display:block;text-align:center;padding:14px;background:#75e0c1;color:#10201c;border-radius:12px;text-decoration:none;font-weight:700">Открыть Nexter Messenger</a><p style="font-size:12px;opacity:.7">После открытия проверь ID и отпечаток ключа отправителя. Приглашение само по себе не подтверждает личность.</p></main></body></html>`);
    return;
  }

  response.writeHead(404, { "content-type": "text/plain" });
  response.end("Not found");
});

const wss = new WebSocketServer({ server, maxPayload: MAX_SIGNAL_BYTES });

function send(socket, value) {
  if (socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify(value));
}

function endRoom(room, reason) {
  if (!room) return;
  rooms.delete(room.token);
  for (const peer of room.peers.values()) {
    send(peer, { type: "peer-left", reason });
    peer.close(1000, reason);
  }
  room.peers.clear();
}

function leave(socket) {
  const room = socket.room;
  if (!room) return;
  socket.room = null;
  endRoom(room, "peer-left");
}

wss.on("connection", (socket) => {
  if (wss.clients.size > MAX_CONNECTIONS) {
    socket.close(1013, "server busy");
    return;
  }
  socket.isAlive = true;
  socket.joinedAt = Date.now();
  socket.signalCount = 0;
  socket.signalWindow = Date.now();
  socket.joinTimer = setTimeout(() => {
    if (!socket.room) socket.close(1008, "join timeout");
  }, JOIN_TIMEOUT_MS);
  socket.on("pong", () => { socket.isAlive = true; });
  socket.on("message", (raw) => {
    let message;
    try { message = JSON.parse(raw.toString("utf8")); }
    catch { send(socket, { type: "error", code: "INVALID_JSON" }); return; }

    if (!socket.room) {
      if (message.type !== "join" ||
          typeof message.room !== "string" ||
          !/^[a-fA-F0-9]{32,64}$/.test(message.room) ||
          typeof message.peerId !== "string" ||
          !/^[A-Za-z0-9_-]{6,64}$/.test(message.peerId)) {
        send(socket, { type: "error", code: "INVALID_JOIN" });
        socket.close(1008, "invalid join");
        return;
      }
      let room = rooms.get(message.room);
      if (!room) {
        const usedUntil = consumedRoomTokens.get(message.room);
        if (usedUntil && usedUntil > Date.now()) {
          send(socket, { type: "error", code: "INVITATION_ALREADY_USED" });
          socket.close(1008, "invitation already used");
          return;
        }
        if (rooms.size >= MAX_ROOMS) {
          send(socket, { type: "error", code: "SERVER_BUSY" });
          socket.close(1013, "server busy");
          return;
        }
        const expiresAt = Date.now() + ROOM_TTL_MS;
        room = { token: message.room, peers: new Map(), expiresAt };
        rooms.set(message.room, room);
        consumedRoomTokens.set(message.room, expiresAt);
      }
      if (room.expiresAt < Date.now() || room.peers.size >= 2 || room.peers.has(message.peerId)) {
        send(socket, { type: "error", code: "ROOM_FULL_OR_EXPIRED" });
        socket.close(1008, "room unavailable");
        return;
      }
      clearTimeout(socket.joinTimer);
      socket.room = room;
      socket.peerId = message.peerId;
      room.peers.set(message.peerId, socket);
      if (room.peers.size === 2) {
        for (const peer of room.peers.values()) send(peer, { type: "peer-ready" });
      } else {
        send(socket, { type: "waiting-for-peer" });
      }
      return;
    }

    const now = Date.now();
    if (now - socket.signalWindow >= 10_000) {
      socket.signalWindow = now;
      socket.signalCount = 0;
    }
    socket.signalCount += 1;
    if (socket.signalCount > 80) {
      send(socket, { type: "error", code: "RATE_LIMITED" });
      socket.close(1008, "rate limited");
      return;
    }
    if (!["offer", "answer", "candidate"].includes(message.type)) {
      send(socket, { type: "error", code: "UNSUPPORTED_SIGNAL" });
      return;
    }
    let forwarded;
    if (message.type === "offer" || message.type === "answer") {
      if (typeof message.sdp !== "string" || message.sdp.length > MAX_SIGNAL_BYTES / 2) return;
      forwarded = { type: message.type, sdp: message.sdp };
    } else {
      if (typeof message.candidate !== "string" || message.candidate.length > 4096 ||
          (message.sdpMid != null && typeof message.sdpMid !== "string") ||
          !Number.isInteger(message.sdpMLineIndex)) return;
      forwarded = { type: "candidate", sdpMid: message.sdpMid || "", sdpMLineIndex: message.sdpMLineIndex, candidate: message.candidate };
    }
    for (const [id, peer] of socket.room.peers) {
      if (id !== socket.peerId) send(peer, forwarded);
    }
  });
  socket.on("close", () => { clearTimeout(socket.joinTimer); leave(socket); });
  socket.on("error", () => { clearTimeout(socket.joinTimer); leave(socket); });
});

const heartbeat = setInterval(() => {
  for (const socket of wss.clients) {
    if (socket.isAlive === false) { socket.terminate(); continue; }
    socket.isAlive = false;
    socket.ping();
  }
}, 30_000);

const cleanup = setInterval(() => {
  const now = Date.now();
  for (const [token, room] of rooms) if (room.expiresAt < now) endRoom(room, "room-expired");
  for (const [token, expiresAt] of consumedRoomTokens) if (expiresAt < now) consumedRoomTokens.delete(token);
  for (const [id, challenge] of directoryChallenges) if (challenge.expiresAt < now) directoryChallenges.delete(id);
  for (const [ip, bucket] of directoryRate) if (now - bucket.startedAt > DIRECTORY_RATE_WINDOW_MS * 2) directoryRate.delete(ip);
}, 60_000);

function shutdown() {
  clearInterval(heartbeat);
  clearInterval(cleanup);
  for (const room of rooms.values()) endRoom(room, "server-shutdown");
  wss.close(() => server.close(() => process.exit(0)));
}
process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);

server.listen(PORT, "0.0.0.0", () => console.log(`Nexor signaling and directory listening on port ${PORT}; ${directory.size} profiles loaded`));
