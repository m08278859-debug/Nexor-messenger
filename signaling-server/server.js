const http = require("node:http");
const { WebSocketServer, WebSocket } = require("ws");

const PORT = Number(process.env.PORT || 8080);
const ROOM_TTL_MS = 10 * 60 * 1000;
const MAX_SIGNAL_BYTES = 48 * 1024;
const MAX_CONNECTIONS = 500;
const MAX_ROOMS = 500;
const JOIN_TIMEOUT_MS = 15_000;
const rooms = new Map();
const consumedRoomTokens = new Map();

const server = http.createServer((request, response) => {
  if (request.method === "GET" && request.url === "/health") {
    response.writeHead(200, { "content-type": "application/json", "cache-control": "no-store" });
    response.end(JSON.stringify({ status: "ok", service: "nexor-signaling" }));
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
  // A room is one-shot: once either participant leaves, the remaining peer is
  // disconnected and the bearer invitation cannot be reused.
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

      if (room.expiresAt < Date.now() || room.peers.size >= 2 ||
          room.peers.has(message.peerId)) {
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
      forwarded = {
        type: "candidate",
        sdpMid: message.sdpMid || "",
        sdpMLineIndex: message.sdpMLineIndex,
        candidate: message.candidate
      };
    }

    for (const [id, peer] of socket.room.peers) {
      if (id !== socket.peerId) send(peer, forwarded);
    }
  });

  socket.on("close", () => {
    clearTimeout(socket.joinTimer);
    leave(socket);
  });
  socket.on("error", () => {
    clearTimeout(socket.joinTimer);
    leave(socket);
  });
});

const heartbeat = setInterval(() => {
  for (const socket of wss.clients) {
    if (socket.isAlive === false) {
      socket.terminate();
      continue;
    }
    socket.isAlive = false;
    socket.ping();
  }
}, 30_000);

const cleanup = setInterval(() => {
  const now = Date.now();
  for (const [token, room] of rooms) {
    if (room.expiresAt < now) endRoom(room, "room-expired");
  }
  for (const [token, expiresAt] of consumedRoomTokens) {
    if (expiresAt < now) consumedRoomTokens.delete(token);
  }
}, 60_000);

function shutdown() {
  clearInterval(heartbeat);
  clearInterval(cleanup);
  for (const room of rooms.values()) endRoom(room, "server-shutdown");
  wss.close(() => server.close(() => process.exit(0)));
}
process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);

server.listen(PORT, "0.0.0.0", () => console.log(`Nexor signaling listening on port ${PORT}`));
