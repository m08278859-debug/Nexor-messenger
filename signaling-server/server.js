const { WebSocketServer, WebSocket } = require("ws");

const PORT = Number(process.env.PORT || 8080);
const ROOM_TTL_MS = 10 * 60 * 1000;
const MAX_SIGNAL_BYTES = 48 * 1024;
const rooms = new Map();

const wss = new WebSocketServer({ port: PORT, maxPayload: MAX_SIGNAL_BYTES });

function send(socket, value) {
  if (socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify(value));
}

function leave(socket) {
  const room = socket.room;
  if (!room) return;
  room.peers.delete(socket.peerId);
  for (const peer of room.peers.values()) send(peer, { type: "peer-left" });
  if (room.peers.size === 0) rooms.delete(room.token);
  socket.room = null;
}

wss.on("connection", (socket) => {
  socket.joinedAt = Date.now();
  socket.signalCount = 0;
  socket.signalWindow = Date.now();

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
      if (!room || room.expiresAt < Date.now()) {
        room = { token: message.room, peers: new Map(), expiresAt: Date.now() + ROOM_TTL_MS };
        rooms.set(message.room, room);
      }
      if (room.peers.size >= 2 || room.peers.has(message.peerId)) {
        send(socket, { type: "error", code: "ROOM_FULL" });
        socket.close(1008, "room full");
        return;
      }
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

  socket.on("close", () => leave(socket));
  socket.on("error", () => leave(socket));
});

const cleanup = setInterval(() => {
  const now = Date.now();
  for (const [token, room] of rooms) {
    if (room.expiresAt < now) {
      for (const peer of room.peers.values()) {
        send(peer, { type: "error", code: "ROOM_EXPIRED" });
        peer.close(1000, "room expired");
      }
      rooms.delete(token);
    }
  }
}, 60_000);

wss.on("close", () => clearInterval(cleanup));
process.on("SIGTERM", () => {
  clearInterval(cleanup);
  for (const room of rooms.values()) for (const peer of room.peers.values()) peer.close();
  wss.close(() => process.exit(0));
});

console.log(`Nexor signaling listening on port ${PORT}`);
