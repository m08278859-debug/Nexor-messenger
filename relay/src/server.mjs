import { createServer } from "node:http";
import { createHash, timingSafeEqual } from "node:crypto";
import os from "node:os";
import { createStorageNodeRegistry, normalizeStorageRole } from "./storage-node-registry.mjs";
import { createStorageNodeTransfer } from "./storage-node-transfer.mjs";
import { createB2ClientFromEnv, createB2Storage } from "./b2-storage.mjs";
import { validateEnvelope, validateDeliveryWindow, createFixedWindowRateLimiter, DEFAULT_TTL_SECONDS, FREE_TIER_STORAGE_BYTES, MAX_ENVELOPE_BYTES } from "./queue-policy.mjs";
import { Pool } from "pg";

const MAX_BODY_BYTES = MAX_ENVELOPE_BYTES * 4 / 3 + 64 * 1024;
const MAX_BATCH = 20;
const ID_PATTERN = /^[a-zA-Z0-9_-]{16,128}$/;
const USER_PATTERN = /^[a-zA-Z0-9_-]{1,64}$/;

function loadUsers(raw = process.env.NEXOR_RELAY_USERS_JSON ?? "") {
  if (!raw) throw new Error("NEXOR_RELAY_USERS_JSON is required");
  const parsed = JSON.parse(raw);
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("NEXOR_RELAY_USERS_JSON must be an object of user IDs to bearer tokens");
  }
  const users = new Map();
  for (const [userId, token] of Object.entries(parsed)) {
    if (!USER_PATTERN.test(userId) || typeof token !== "string" || Buffer.byteLength(token) < 32) {
      throw new Error("Invalid relay user or token configuration");
    }
    users.set(createHash("sha256").update(token).digest("hex"), userId);
  }
  return users;
}

function loadRoles(raw = process.env.NEXOR_RELAY_ROLES_JSON ?? "") {
  if (!raw) return new Map();
  const parsed = JSON.parse(raw);
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("NEXOR_RELAY_ROLES_JSON must map user IDs to ADMIN or MODERATOR");
  }
  const roles = new Map();
  for (const [userId, roleValue] of Object.entries(parsed)) {
    const role = normalizeStorageRole(roleValue);
    if (!USER_PATTERN.test(userId) || !["ADMIN", "MODERATOR"].includes(role)) {
      throw new Error("Invalid elevated relay role configuration");
    }
    roles.set(userId, role);
  }
  return roles;
}

function readBearer(request) {
  const header = request.headers.authorization ?? "";
  const match = /^Bearer ([A-Za-z0-9._~-]{32,512})$/.exec(header);
  return match?.[1] ?? null;
}

function readNodeBearer(request) {
  const header = request.headers.authorization ?? "";
  const match = /^Node ([A-Za-z0-9._~-]{32,512})$/.exec(header);
  return match?.[1] ?? null;
}

function authenticate(request, users) {
  const token = readBearer(request);
  if (!token) return null;
  const digest = createHash("sha256").update(token).digest("hex");
  for (const [storedDigest, userId] of users) {
    const a = Buffer.from(digest, "hex");
    const b = Buffer.from(storedDigest, "hex");
    if (a.length === b.length && timingSafeEqual(a, b)) return userId;
  }
  return null;
}

async function readJson(request) {
  const chunks = [];
  let size = 0;
  for await (const chunk of request) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) throw Object.assign(new Error("Request body too large"), { status: 413 });
    chunks.push(chunk);
  }
  try { return JSON.parse(Buffer.concat(chunks).toString("utf8")); }
  catch { throw Object.assign(new Error("Invalid JSON body"), { status: 400 }); }
}

function send(response, status, payload) {
  response.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "x-content-type-options": "nosniff"
  });
  response.end(JSON.stringify(payload));
}

async function streamToBuffer(body) {
  if (body instanceof Uint8Array) return Buffer.from(body);
  const chunks = [];
  for await (const chunk of body) chunks.push(Buffer.from(chunk));
  return Buffer.concat(chunks);
}

function decodeBase64(value) {
  if (typeof value !== "string" || value.length === 0 || !/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(value)) {
    throw Object.assign(new Error("ciphertextBase64 must be canonical base64"), { status: 400 });
  }
  return Buffer.from(value, "base64");
}

export function createRelayServer({ storage, pool, users, roles = new Map(), storageNodes = null, now = () => Date.now() }) {
  if (!storage || !pool || !users) throw new TypeError("storage, PostgreSQL pool, and user token map are required");
  const nodeRegistry = storageNodes ?? createStorageNodeRegistry({ pool, roles, now });
  // Rate-limit unauthenticated traffic before routing, including health checks and node endpoints.
  // Use the socket peer address; never trust caller-supplied X-Forwarded-For headers here.
  const allowIpRequest = createFixedWindowRateLimiter({ limit: 300, windowMs: 60_000, maxKeys: 20_000, now });
  const allowUserRequest = createFixedWindowRateLimiter({ limit: 120, windowMs: 60_000, maxKeys: 10_000, now });
  const nodeTransfer = createStorageNodeTransfer({ pool, registry: nodeRegistry, users, authenticate, readJson, send, allowRequest: allowUserRequest, now });

  const metricsStartedAt = Date.now();
  const metricsCpuStarted = process.cpuUsage();
  const metrics = { requests: 0, requestBytes: 0, responseBytes: 0, errors5xx: 0 };
  function sendTracked(response, status, payload) {
    const body = JSON.stringify(payload);
    metrics.responseBytes += Buffer.byteLength(body);
    if (status >= 500) metrics.errors5xx += 1;
    response.writeHead(status, {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff"
    });
    response.end(body);
  }
  function serverMetrics() {
    const elapsedMs = Math.max(1, Date.now() - metricsStartedAt);
    const cpu = process.cpuUsage(metricsCpuStarted);
    const cpuPercent = ((cpu.user + cpu.system) / 1000 / elapsedMs) * 100;
    const totalMemory = os.totalmem();
    const freeMemory = os.freemem();
    return {
      sampledAt: new Date().toISOString(),
      uptimeSeconds: Math.floor(process.uptime()),
      process: {
        pid: process.pid,
        cpuPercent: Number(cpuPercent.toFixed(2)),
        rssBytes: process.memoryUsage().rss,
        heapUsedBytes: process.memoryUsage().heapUsed,
        heapTotalBytes: process.memoryUsage().heapTotal,
        externalBytes: process.memoryUsage().external
      },
      host: {
        platform: process.platform,
        architecture: process.arch,
        cpuCores: os.cpus().length,
        loadAverage: os.loadavg().map(value => Number(value.toFixed(2))),
        totalMemoryBytes: totalMemory,
        freeMemoryBytes: freeMemory,
        usedMemoryBytes: totalMemory - freeMemory
      },
      database: {
        totalConnections: Number.isFinite(pool.totalCount) ? pool.totalCount : null,
        idleConnections: Number.isFinite(pool.idleCount) ? pool.idleCount : null,
        waitingRequests: Number.isFinite(pool.waitingCount) ? pool.waitingCount : null
      },
      traffic: {
        requests: metrics.requests,
        requestBytesFromContentLength: metrics.requestBytes,
        responseBytes: metrics.responseBytes,
        serverErrors5xx: metrics.errors5xx
      }
    };
  }

  async function migrate() {
    await pool.query(`
      CREATE TABLE IF NOT EXISTS relay_envelopes (
        id VARCHAR(128) PRIMARY KEY,
        sender_id VARCHAR(64) NOT NULL,
        recipient_id VARCHAR(64) NOT NULL,
        size_bytes BIGINT NOT NULL CHECK (size_bytes > 0),
        sha256 CHAR(64) NOT NULL,
        expires_at TIMESTAMPTZ NOT NULL,
        deliver_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
        status VARCHAR(16) NOT NULL CHECK (status IN ('uploading','ready')),
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
      );
      ALTER TABLE relay_envelopes ADD COLUMN IF NOT EXISTS deliver_at TIMESTAMPTZ NOT NULL DEFAULT NOW();
      CREATE INDEX IF NOT EXISTS relay_mailbox_idx
        ON relay_envelopes(recipient_id, status, deliver_at, expires_at);
      CREATE INDEX IF NOT EXISTS relay_expiry_idx
        ON relay_envelopes(expires_at);
    `);
    await nodeRegistry.migrate();
    await nodeTransfer.migrate();
  }

  async function enqueue(senderId, body) {
    const id = body?.id;
    const recipientId = body?.recipientId;
    if (typeof recipientId !== "string" || !USER_PATTERN.test(recipientId)) {
      throw Object.assign(new Error("Invalid recipient ID"), { status: 400 });
    }
    if (!usersHasUser(users, recipientId)) {
      throw Object.assign(new Error("Recipient is not provisioned for fallback delivery"), { status: 404 });
    }
    const ciphertext = decodeBase64(body?.ciphertextBase64);
    const currentTime = now();
    const expiresAt = Number(body?.expiresAt ?? (currentTime + DEFAULT_TTL_SECONDS * 1000));
    const scheduledAt = Number(body?.scheduledAt ?? currentTime);
    if (expiresAt > currentTime + DEFAULT_TTL_SECONDS * 1000) {
      throw Object.assign(new Error("Expiry exceeds the configured seven-day TTL"), { status: 400 });
    }
    try {
      validateEnvelope({ id, ciphertext, expiresAt }, currentTime);
      validateDeliveryWindow({ scheduledAt, expiresAt }, currentTime);
    } catch (error) {
      error.status = 400;
      throw error;
    }
    const sha256 = createHash("sha256").update(ciphertext).digest("hex");
    const client = await pool.connect();
    let reserved = false;
    try {
      await client.query("BEGIN");
      await client.query("SELECT pg_advisory_xact_lock(781923104)");
      const prior = await client.query("SELECT sender_id, recipient_id, sha256, status, deliver_at FROM relay_envelopes WHERE id=$1", [id]);
      if (prior.rowCount) {
        const row = prior.rows[0];
        if (row.sender_id !== senderId || row.recipient_id !== recipientId || row.sha256 !== sha256 ||
            new Date(row.deliver_at).getTime() !== scheduledAt) {
          throw Object.assign(new Error("Message ID collision"), { status: 409 });
        }
        await client.query("COMMIT");
        return { id, queued: row.status === "ready", duplicate: true };
      }
      const used = await client.query("SELECT COALESCE(SUM(size_bytes),0)::bigint AS total FROM relay_envelopes WHERE expires_at > NOW()");
      const currentBytes = Number(used.rows[0].total);
      const configuredLimit = Math.min(
        FREE_TIER_STORAGE_BYTES,
        Number(process.env.NEXOR_RELAY_MAX_BYTES || FREE_TIER_STORAGE_BYTES)
      );
      if (!Number.isSafeInteger(configuredLimit) || configuredLimit <= 0 || currentBytes + ciphertext.byteLength > configuredLimit) {
        throw Object.assign(new Error("Temporary fallback storage is full; keep the local pending message"), { status: 507 });
      }
      await client.query(
        "INSERT INTO relay_envelopes(id,sender_id,recipient_id,size_bytes,sha256,expires_at,deliver_at,status) VALUES($1,$2,$3,$4,$5,to_timestamp($6 / 1000.0),to_timestamp($7 / 1000.0),'uploading')",
        [id, senderId, recipientId, ciphertext.byteLength, sha256, expiresAt, scheduledAt]
      );
      await client.query("COMMIT");
      reserved = true;
    } catch (error) {
      await client.query("ROLLBACK").catch(() => {});
      throw error;
    } finally {
      client.release();
    }

    if (reserved) {
      try {
        await storage.putEnvelope({ id, ciphertext, expiresAt });
        await pool.query("UPDATE relay_envelopes SET status='ready' WHERE id=$1", [id]);
      } catch (error) {
        await storage.deleteEnvelope(id).catch(() => {});
        await pool.query("DELETE FROM relay_envelopes WHERE id=$1 AND status='uploading'", [id]).catch(() => {});
        throw error;
      }
    }
    return { id, queued: true, duplicate: false, sha256, scheduledAt };
  }

  async function fetchEnvelope(recipientId, id) {
    const row = await pool.query(
      "SELECT id,sha256,expires_at,deliver_at FROM relay_envelopes WHERE id=$1 AND recipient_id=$2 AND status='ready'",
      [id, recipientId]
    );
    if (!row.rowCount) return null;
    const item = row.rows[0];
    if (new Date(item.deliver_at).getTime() > now()) return null;
    if (new Date(item.expires_at).getTime() <= now()) {
      await storage.deleteEnvelope(id);
      await pool.query("DELETE FROM relay_envelopes WHERE id=$1", [id]);
      return null;
    }
    const stored = await storage.getEnvelope(id, now());
    if (!stored) return null;
    const bytes = await streamToBuffer(stored.body);
    const digest = createHash("sha256").update(bytes).digest("hex");
    if (digest !== item.sha256 || (stored.sha256 && stored.sha256 !== digest)) {
      throw Object.assign(new Error("Stored ciphertext integrity check failed"), { status: 502 });
    }
    return { id, ciphertextBase64: bytes.toString("base64"), sha256: digest, expiresAt: new Date(item.expires_at).getTime() };
  }

  async function acknowledge(recipientId, id, body) {
    if (body?.messageId !== id || body?.persisted !== true || typeof body?.sha256 !== "string") {
      throw Object.assign(new Error("A recipient persistence acknowledgement is required"), { status: 400 });
    }
    const result = await pool.query(
      "SELECT sha256 FROM relay_envelopes WHERE id=$1 AND recipient_id=$2 AND status='ready'",
      [id, recipientId]
    );
    if (!result.rowCount) return false;
    if (result.rows[0].sha256 !== body.sha256) {
      throw Object.assign(new Error("Acknowledgement hash mismatch"), { status: 409 });
    }
    await storage.deleteEnvelope(id);
    await pool.query("DELETE FROM relay_envelopes WHERE id=$1 AND recipient_id=$2", [id, recipientId]);
    return true;
  }

  async function cleanupExpired() {
    const expired = await pool.query(
      "SELECT id FROM relay_envelopes WHERE expires_at <= NOW() OR (status='uploading' AND created_at < NOW() - INTERVAL '10 minutes') LIMIT 100"
    );
    for (const row of expired.rows) {
      try {
        await storage.deleteEnvelope(row.id);
        await pool.query("DELETE FROM relay_envelopes WHERE id=$1", [row.id]);
      } catch {
        // Keep metadata so the next cleanup pass can retry deletion.
      }
    }
    return expired.rowCount;
  }

  const server = createServer({ headersTimeout: 10_000, requestTimeout: 60_000, keepAliveTimeout: 5_000, maxHeaderSize: 16 * 1024 }, async (request, response) => {
    try {
      const clientAddress = request.socket.remoteAddress ?? "unknown";
      if (!allowIpRequest(clientAddress)) return sendTracked(response, 429, { error: "Rate limit exceeded" });
      const url = new URL(request.url ?? "/", "http://localhost");
      if (await nodeTransfer.handle(request, response)) return;
      if (request.method === "GET" && url.pathname === "/health") {
        return sendTracked(response, 200, { ok: true, service: "nexor-p2p-fallback" });
      }
      if (request.method === "POST" && url.pathname === "/v1/storage/nodes/heartbeat") {
        const nodeToken = readNodeBearer(request);
        if (!nodeToken) return sendTracked(response, 401, { error: "Unauthorized node" });
        const heartbeat = await nodeRegistry.heartbeat(nodeToken, await readJson(request));
        return sendTracked(response, 200, { node: heartbeat });
      }

      const userId = authenticate(request, users);
      if (!userId) return sendTracked(response, 401, { error: "Unauthorized" });
      if (!allowUserRequest(userId)) return sendTracked(response, 429, { error: "Rate limit exceeded" });
      if (request.method === "GET" && url.pathname === "/v1/admin/metrics") {
        if (normalizeStorageRole(roles.get(userId)) !== "ADMIN") {
          return sendTracked(response, 403, { error: "Administrator access required" });
        }
        return sendTracked(response, 200, serverMetrics());
      }
      if (request.method === "POST" && url.pathname === "/v1/storage/nodes/register") {
        const result = await nodeRegistry.register(userId, await readJson(request));
        return sendTracked(response, 201, result);
      }
      if (request.method === "POST" && url.pathname === "/v1/storage/placements") {
        const body = await readJson(request);
        if (!Number.isSafeInteger(body?.requiredBytes) || body.requiredBytes <= 0 || body.requiredBytes > MAX_ENVELOPE_BYTES) {
          return sendTracked(response, 400, { error: "requiredBytes is outside the supported encrypted-message size limit" });
        }
        const placement = await nodeRegistry.reservePlacement(userId, body.requiredBytes);
        return placement
          ? sendTracked(response, 201, placement)
          : sendTracked(response, 507, { error: "Insufficient online community storage capacity" });
      }
      const placementMatch = /^\/v1\/storage\/placements\/([a-f0-9-]{36})$/.exec(url.pathname);
      if (request.method === "DELETE" && placementMatch) {
        const released = await nodeRegistry.releaseReservation(userId, placementMatch[1]);
        return sendTracked(response, released ? 200 : 404, { released });
      }
      if (request.method === "GET" && (url.pathname === "/v1/storage/stats" || url.pathname === "/v1/storage/nodes")) {
        const role = normalizeStorageRole(roles.get(userId));
        if (role !== "ADMIN" && role !== "MODERATOR") return sendTracked(response, 403, { error: "Moderator or administrator access required" });
        if (url.pathname === "/v1/storage/stats") return sendTracked(response, 200, await nodeRegistry.stats());
        return sendTracked(response, 200, { nodes: await nodeRegistry.listNodes() });
      }
      const revokeMatch = /^\/v1\/storage\/nodes\/([a-zA-Z0-9_-]{8,128})$/.exec(url.pathname);
      if (request.method === "DELETE" && revokeMatch) {
        const revoked = await nodeRegistry.revoke(userId, revokeMatch[1]);
        return sendTracked(response, revoked ? 200 : 404, { revoked });
      }

      if (request.method === "POST" && url.pathname === "/v1/envelopes") {
        const result = await enqueue(userId, await readJson(request));
        return sendTracked(response, result.duplicate ? 200 : 202, result);
      }
      if (request.method === "GET" && url.pathname === "/v1/mailbox") {
        const rows = await pool.query(
          "SELECT id FROM relay_envelopes WHERE recipient_id=$1 AND status='ready' AND deliver_at<=NOW() AND expires_at>NOW() ORDER BY deliver_at ASC, created_at ASC LIMIT $2",
          [userId, MAX_BATCH]
        );
        const envelopes = [];
        for (const row of rows.rows) {
          const item = await fetchEnvelope(userId, row.id);
          if (item) envelopes.push(item);
        }
        return sendTracked(response, 200, { envelopes });
      }
      const itemMatch = /^\/v1\/envelopes\/([a-zA-Z0-9_-]{16,128})$/.exec(url.pathname);
      if (request.method === "GET" && itemMatch) {
        const item = await fetchEnvelope(userId, itemMatch[1]);
        return item ? sendTracked(response, 200, item) : sendTracked(response, 404, { error: "Not found" });
      }
      const ackMatch = /^\/v1\/envelopes\/([a-zA-Z0-9_-]{16,128})\/ack$/.exec(url.pathname);
      if (request.method === "POST" && ackMatch) {
        const deleted = await acknowledge(userId, ackMatch[1], await readJson(request));
        return sendTracked(response, deleted ? 200 : 404, { deleted });
      }
      return sendTracked(response, 404, { error: "Not found" });
    } catch (error) {
      const status = Number.isInteger(error?.status) ? error.status : 500;
      if (status >= 500) process.stderr.write(`relay_error status=${status}\n`);
      return sendTracked(response, status, { error: status >= 500 ? "Relay temporarily unavailable" : error.message });
    }
  });

  return { server, migrate, cleanupExpired };
}

function usersHasUser(users, userId) {
  for (const id of users.values()) if (id === userId) return true;
  return false;
}

if (process.argv[1] && new URL(import.meta.url).pathname === process.argv[1]) {
  const pool = new Pool({ connectionString: process.env.DATABASE_URL, ssl: process.env.PGSSLMODE === "disable" ? false : { rejectUnauthorized: true } });
  const storage = createB2Storage({
    client: createB2ClientFromEnv(),
    bucket: process.env.B2_BUCKET
  });
  const users = loadUsers();
  const roles = loadRoles();
  const storageNodes = createStorageNodeRegistry({ pool, roles });
  const app = createRelayServer({ storage, pool, users, roles, storageNodes });
  await app.migrate();
  const interval = setInterval(() => app.cleanupExpired().catch(() => {}), 60_000);
  app.server.listen(Number(process.env.PORT || 8080), process.env.HOST || "0.0.0.0");
  const shutdown = () => {
    clearInterval(interval);
    app.server.close(() => pool.end().finally(() => process.exit(0)));
  };
  process.on("SIGTERM", shutdown);
  process.on("SIGINT", shutdown);
}
