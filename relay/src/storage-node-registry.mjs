import { createHash, randomBytes, randomUUID } from "node:crypto";
import { planStoragePlacement } from "./storage-node-pool.mjs";

export const STORAGE_NODE_LEASE_MS = 90_000;
export const MIN_STORAGE_NODE_BYTES = 1024 ** 3;
const NODE_ID_PATTERN = /^[a-zA-Z0-9_-]{8,128}$/;

export function normalizeStorageRole(value) {
  const role = String(value ?? "USER").toUpperCase();
  return ["USER", "MODERATOR", "ADMIN"].includes(role) ? role : "USER";
}

export function validateNodeRegistration({ nodeId, quotaBytes }, role) {
  if (typeof nodeId !== "string" || !NODE_ID_PATTERN.test(nodeId)) {
    throw Object.assign(new Error("Invalid storage node ID"), { status: 400 });
  }
  if (!Number.isSafeInteger(quotaBytes) || quotaBytes < MIN_STORAGE_NODE_BYTES) {
    throw Object.assign(new Error("Storage quota must be at least one GiB"), { status: 400 });
  }
  if (role === "USER" && quotaBytes !== MIN_STORAGE_NODE_BYTES) {
    throw Object.assign(new Error("Ordinary users may contribute exactly one GiB in this version"), { status: 403 });
  }
  return true;
}

export function createStorageNodeRegistry({ pool, roles = new Map(), now = () => Date.now(), tokenFactory = () => randomBytes(32).toString("base64url") }) {
  if (!pool || typeof pool.query !== "function") throw new TypeError("PostgreSQL pool is required");

  async function migrate() {
    await pool.query(`
      CREATE TABLE IF NOT EXISTS storage_nodes (
        node_id VARCHAR(128) PRIMARY KEY,
        owner_id VARCHAR(64) NOT NULL,
        role VARCHAR(16) NOT NULL CHECK (role IN ('USER','MODERATOR','ADMIN')),
        quota_bytes BIGINT NOT NULL CHECK (quota_bytes >= 1073741824),
        used_bytes BIGINT NOT NULL DEFAULT 0 CHECK (used_bytes >= 0),
        enabled BOOLEAN NOT NULL DEFAULT TRUE,
        node_token_hash CHAR(64) NOT NULL UNIQUE,
        last_heartbeat_at TIMESTAMPTZ,
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
        updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
      );
      CREATE INDEX IF NOT EXISTS storage_nodes_heartbeat_idx
        ON storage_nodes(enabled, last_heartbeat_at);
      CREATE INDEX IF NOT EXISTS storage_nodes_owner_idx
        ON storage_nodes(owner_id);
      CREATE TABLE IF NOT EXISTS storage_reservations (
        reservation_id VARCHAR(64) NOT NULL,
        node_id VARCHAR(128) NOT NULL REFERENCES storage_nodes(node_id),
        owner_id VARCHAR(64) NOT NULL,
        bytes BIGINT NOT NULL CHECK (bytes > 0),
        status VARCHAR(16) NOT NULL CHECK (status IN ('reserved','stored','released')),
        expires_at TIMESTAMPTZ NOT NULL,
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
        PRIMARY KEY(reservation_id,node_id)
      );
      CREATE INDEX IF NOT EXISTS storage_reservations_active_idx
        ON storage_reservations(node_id,status,expires_at);
    `);
  }

  async function register(ownerId, input) {
    const role = normalizeStorageRole(roles.get(ownerId));
    validateNodeRegistration(input, role);
    const token = tokenFactory();
    if (typeof token !== "string" || Buffer.byteLength(token) < 32) throw new Error("Node token factory returned a weak token");
    const tokenHash = createHash("sha256").update(token).digest("hex");
    const result = await pool.query(
      `INSERT INTO storage_nodes(node_id,owner_id,role,quota_bytes,used_bytes,enabled,node_token_hash,last_heartbeat_at,updated_at)
       VALUES($1,$2,$3,$4,0,TRUE,$5,to_timestamp($6 / 1000.0),NOW())
       ON CONFLICT(node_id) DO UPDATE SET role=EXCLUDED.role,quota_bytes=EXCLUDED.quota_bytes,
         enabled=TRUE,node_token_hash=EXCLUDED.node_token_hash,last_heartbeat_at=EXCLUDED.last_heartbeat_at,updated_at=NOW()
       WHERE storage_nodes.owner_id=EXCLUDED.owner_id
         AND storage_nodes.used_bytes + COALESCE((SELECT SUM(bytes) FROM storage_reservations
           WHERE storage_reservations.node_id=storage_nodes.node_id AND status='reserved' AND expires_at > NOW()),0)
           <= EXCLUDED.quota_bytes
       RETURNING node_id,role,quota_bytes,used_bytes,enabled,last_heartbeat_at`,
      [input.nodeId, ownerId, role, quotaBytes, tokenHash, now()]
    );
    if (!result.rowCount) throw Object.assign(new Error("Node ID is already registered to another account"), { status: 409 });
    return { node: result.rows[0], nodeToken: token };
  }

  async function heartbeat(token, { nodeId, usedBytes, enabled = true }) {
    if (typeof nodeId !== "string" || !NODE_ID_PATTERN.test(nodeId) ||
        !Number.isSafeInteger(usedBytes) || usedBytes < 0 || typeof enabled !== "boolean") {
      throw Object.assign(new Error("Invalid storage heartbeat"), { status: 400 });
    }
    const tokenHash = createHash("sha256").update(token).digest("hex");
    const result = await pool.query(
      `UPDATE storage_nodes SET used_bytes=$3,enabled=$4,last_heartbeat_at=to_timestamp($5 / 1000.0),updated_at=NOW()
       WHERE node_id=$1 AND node_token_hash=$2 AND $3 <= quota_bytes
       RETURNING node_id,role,quota_bytes,used_bytes,enabled,last_heartbeat_at`,
      [nodeId, tokenHash, usedBytes, enabled, now()]
    );
    if (!result.rowCount) throw Object.assign(new Error("Unknown node token or usage exceeds quota"), { status: 401 });
    return result.rows[0];
  }

  async function reservePlacement(ownerId, requiredBytes) {
    if (!Number.isSafeInteger(requiredBytes) || requiredBytes <= 0) {
      throw Object.assign(new Error("Invalid encrypted payload size"), { status: 400 });
    }
    const client = await pool.connect();
    const reservationId = randomUUID();
    try {
      await client.query("BEGIN");
      await client.query("SELECT pg_advisory_xact_lock(781923105)");
      const nodeResult = await client.query(
        `SELECT node_id,role,quota_bytes,used_bytes,enabled,last_heartbeat_at
         FROM storage_nodes
         WHERE enabled=TRUE AND last_heartbeat_at >= to_timestamp($1 / 1000.0) - INTERVAL '90 seconds'
         ORDER BY node_id FOR UPDATE`,
        [now()]
      );
      const reservationResult = await client.query(
        `SELECT node_id,COALESCE(SUM(bytes),0)::bigint AS reserved_bytes
         FROM storage_reservations
         WHERE status='reserved' AND expires_at > NOW()
         GROUP BY node_id`
      );
      const reservedByNode = new Map(reservationResult.rows.map((row) => [row.node_id, Number(row.reserved_bytes)]));
      const candidates = nodeResult.rows.map((row) => ({
        nodeId: row.node_id,
        role: row.role,
        enabled: row.enabled,
        status: "online",
        quotaBytes: Number(row.quota_bytes),
        usedBytes: Number(row.used_bytes) + (reservedByNode.get(row.node_id) ?? 0),
        heartbeatAt: new Date(row.last_heartbeat_at).getTime()
      }));
      const plan = planStoragePlacement(candidates, requiredBytes, now());
      if (!plan) {
        await client.query("ROLLBACK");
        return null;
      }
      for (const allocation of plan.allocations) {
        await client.query(
          `INSERT INTO storage_reservations(reservation_id,node_id,owner_id,bytes,status,expires_at)
           VALUES($1,$2,$3,$4,'reserved',NOW() + INTERVAL '10 minutes')`,
          [reservationId, allocation.nodeId, ownerId, allocation.bytes]
        );
      }
      await client.query("COMMIT");
      return { reservationId, requiredBytes, allocations: plan.allocations, expiresInSeconds: 600 };
    } catch (error) {
      await client.query("ROLLBACK").catch(() => {});
      throw error;
    } finally {
      client.release();
    }
  }

  async function releaseReservation(ownerId, reservationId) {
    const result = await pool.query(
      "UPDATE storage_reservations SET status='released' WHERE reservation_id=$1 AND owner_id=$2 AND status='reserved' RETURNING reservation_id",
      [reservationId, ownerId]
    );
    return result.rowCount > 0;
  }

  async function authenticateNode(token, nodeId) {
    const tokenHash = createHash("sha256").update(token).digest("hex");
    const result = await pool.query(
      "SELECT node_id,owner_id,role,quota_bytes,used_bytes,enabled FROM storage_nodes WHERE node_id=$1 AND node_token_hash=$2",
      [nodeId, tokenHash]
    );
    return result.rows[0] ?? null;
  }

  async function stats() {
    const result = await pool.query(
      `SELECT COUNT(*)::bigint AS total_nodes,
        COUNT(*) FILTER (WHERE enabled AND last_heartbeat_at >= to_timestamp($1 / 1000.0) - INTERVAL '90 seconds')::bigint AS online_nodes,
        COUNT(*) FILTER (WHERE NOT enabled OR last_heartbeat_at IS NULL OR last_heartbeat_at < to_timestamp($1 / 1000.0) - INTERVAL '90 seconds')::bigint AS offline_nodes,
        COALESCE(SUM(quota_bytes),0)::bigint AS total_quota_bytes,
        COALESCE(SUM(used_bytes),0)::bigint AS used_bytes,
        (SELECT COALESCE(SUM(bytes),0)::bigint FROM storage_reservations WHERE status='reserved' AND expires_at > NOW()) AS reserved_bytes
       FROM storage_nodes`,
      [now()]
    );
    const row = result.rows[0];
    return {
      totalNodes: Number(row.total_nodes),
      onlineNodes: Number(row.online_nodes),
      offlineNodes: Number(row.offline_nodes),
      totalQuotaBytes: Number(row.total_quota_bytes),
      usedBytes: Number(row.used_bytes),
      reservedBytes: Number(row.reserved_bytes)
    };
  }

  async function listNodes() {
    const result = await pool.query(
      `SELECT node_id,role,quota_bytes,used_bytes,enabled,last_heartbeat_at,
        (enabled AND last_heartbeat_at >= to_timestamp($1 / 1000.0) - INTERVAL '90 seconds') AS online
       FROM storage_nodes ORDER BY created_at DESC LIMIT 500`,
      [now()]
    );
    return result.rows.map((row) => ({
      nodeId: row.node_id,
      role: row.role,
      quotaBytes: Number(row.quota_bytes),
      usedBytes: Number(row.used_bytes),
      enabled: row.enabled,
      online: row.online,
      lastHeartbeatAt: row.last_heartbeat_at ? new Date(row.last_heartbeat_at).getTime() : null
    }));
  }

  async function revoke(ownerId, nodeId) {
    const result = await pool.query(
      "UPDATE storage_nodes SET enabled=FALSE,updated_at=NOW() WHERE owner_id=$1 AND node_id=$2 RETURNING node_id",
      [ownerId, nodeId]
    );
    return result.rowCount > 0;
  }

  return { migrate, register, heartbeat, authenticateNode, reservePlacement, releaseReservation, stats, listNodes, revoke };
}
