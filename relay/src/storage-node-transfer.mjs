import { createHash, randomUUID } from "node:crypto";
import { validateDeliveryWindow } from "./queue-policy.mjs";

const MAX_CHUNK_BYTES = 1024 * 1024;
const MAX_OBJECT_BYTES = 24 * 1024 * 1024;
const OBJECT_ID = /^[A-Za-z0-9_-]{16,128}$/;
const CHUNK_ID = /^[a-f0-9]{64}$/;

function decodeBase64(value) {
  if (typeof value !== "string" || !value || !/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(value)) {
    throw Object.assign(new Error("Invalid canonical base64 ciphertext"), { status: 400 });
  }
  return Buffer.from(value, "base64");
}
const sha256 = (bytes) => createHash("sha256").update(bytes).digest("hex");
export function splitCiphertextForPlacement(ciphertext, allocations) {
  if (!(ciphertext instanceof Uint8Array) || ciphertext.length === 0 || !Array.isArray(allocations)) {
    throw new TypeError("Ciphertext and placement allocations are required");
  }
  const total = allocations.reduce((sum, item) => {
    if (!item || typeof item.nodeId !== "string" || item.nodeId.trim().length === 0 || item.nodeId.length > 128 || !Number.isSafeInteger(item.bytes) || item.bytes <= 0) {
      throw new TypeError("Invalid storage placement allocation");
    }
    return sum + item.bytes;
  }, 0);
  if (total !== ciphertext.length) throw new RangeError("Placement size does not match ciphertext length");
  const chunks = [];
  let offset = 0;
  for (const allocation of allocations) {
    let remaining = allocation.bytes;
    while (remaining > 0) {
      const size = Math.min(MAX_CHUNK_BYTES, remaining);
      const bytes = Buffer.from(ciphertext.subarray(offset, offset + size));
      chunks.push({ nodeId: allocation.nodeId, bytes, chunkId: sha256(bytes) });
      offset += size;
      remaining -= size;
    }
  }
  return chunks;
}


export function createStorageNodeTransfer({ pool, registry, users, authenticate, readJson, send, allowRequest = () => true, now = () => Date.now() }) {
  async function migrate() {
    await pool.query(`
      CREATE TABLE IF NOT EXISTS storage_objects (
        object_id VARCHAR(128) PRIMARY KEY,
        sender_id VARCHAR(64) NOT NULL,
        recipient_id VARCHAR(64) NOT NULL,
        reservation_id VARCHAR(64) NOT NULL,
        sha256 CHAR(64) NOT NULL,
        total_bytes BIGINT NOT NULL CHECK (total_bytes > 0),
        chunk_count INTEGER NOT NULL CHECK (chunk_count > 0),
        status VARCHAR(16) NOT NULL CHECK (status IN ('uploading','ready','downloading','downloaded','deleting','deleted','failed')),
        expires_at TIMESTAMPTZ NOT NULL,
        deliver_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
      );
      ALTER TABLE storage_objects ADD COLUMN IF NOT EXISTS deliver_at TIMESTAMPTZ NOT NULL DEFAULT NOW();
      CREATE TABLE IF NOT EXISTS storage_chunks (
        object_id VARCHAR(128) NOT NULL REFERENCES storage_objects(object_id) ON DELETE CASCADE,
        chunk_index INTEGER NOT NULL,
        chunk_id CHAR(64) NOT NULL,
        node_id VARCHAR(128) NOT NULL REFERENCES storage_nodes(node_id),
        size_bytes BIGINT NOT NULL CHECK (size_bytes > 0),
        sha256 CHAR(64) NOT NULL,
        status VARCHAR(16) NOT NULL CHECK (status IN ('queued','stored','downloaded','delete_queued','deleted','failed')),
        download_base64 TEXT,
        PRIMARY KEY(object_id,chunk_index)
      );
      CREATE TABLE IF NOT EXISTS storage_node_tasks (
        task_id VARCHAR(36) PRIMARY KEY,
        node_id VARCHAR(128) NOT NULL REFERENCES storage_nodes(node_id),
        object_id VARCHAR(128) NOT NULL REFERENCES storage_objects(object_id) ON DELETE CASCADE,
        chunk_index INTEGER NOT NULL,
        operation VARCHAR(8) NOT NULL CHECK (operation IN ('put','get','delete')),
        payload_base64 TEXT,
        status VARCHAR(12) NOT NULL CHECK (status IN ('queued','leased','done','failed')),
        lease_until TIMESTAMPTZ,
        attempts INTEGER NOT NULL DEFAULT 0,
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
        UNIQUE(object_id,chunk_index,operation)
      );
      CREATE INDEX IF NOT EXISTS storage_node_tasks_poll_idx
        ON storage_node_tasks(node_id,status,lease_until,created_at);
      CREATE INDEX IF NOT EXISTS storage_objects_mailbox_idx
        ON storage_objects(recipient_id,status,expires_at);
    `);
  }

  function nodeAuth(request, body) {
    const match = /^Node ([A-Za-z0-9._~-]{32,512})$/.exec(request.headers.authorization ?? "");
    const token = match?.[1];
    if (!token || typeof body?.nodeId !== "string") return null;
    return { token, nodeId: body.nodeId };
  }

  async function handle(request, response) {
    const url = new URL(request.url ?? "/", "http://localhost");
    const path = url.pathname;

    if (request.method === "POST" && path === "/v1/storage/nodes/tasks/claim") {
      const body = await readJson(request);
      const auth = nodeAuth(request, body);
      if (!auth) return send(response, 401, { error: "Unauthorized node" }), true;
      const node = await registry.authenticateNode(auth.token, auth.nodeId);
      if (!node || !node.enabled) return send(response, 401, { error: "Disabled or unknown node" }), true;
      const client = await pool.connect();
      try {
        await client.query("BEGIN");
        const selected = await client.query(
          `SELECT task_id,object_id,chunk_index,operation,payload_base64
           FROM storage_node_tasks
           WHERE node_id=$1 AND attempts < 1000 AND
             (status='queued' OR (status='leased' AND lease_until < NOW()))
           ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED`,
          [auth.nodeId]
        );
        if (!selected.rowCount) {
          await client.query("COMMIT");
          send(response, 200, { task: null });
          return true;
        }
        const task = selected.rows[0];
        await client.query(
          "UPDATE storage_node_tasks SET status='leased',lease_until=NOW()+INTERVAL '90 seconds',attempts=attempts+1 WHERE task_id=$1",
          [task.task_id]
        );
        const chunk = await client.query(
          "SELECT chunk_id FROM storage_chunks WHERE object_id=$1 AND chunk_index=$2",
          [task.object_id, task.chunk_index]
        );
        await client.query("COMMIT");
        send(response, 200, { task: {
          taskId: task.task_id, objectId: task.object_id, chunkIndex: task.chunk_index,
          operation: task.operation, chunkId: chunk.rows[0]?.chunk_id,
          dataBase64: task.payload_base64 ?? undefined
        }});
        return true;
      } catch (error) {
        await client.query("ROLLBACK").catch(() => {});
        throw error;
      } finally { client.release(); }
    }

    const completeMatch = /^\/v1\/storage\/nodes\/tasks\/([a-f0-9-]{36})\/complete$/.exec(path);
    if (request.method === "POST" && completeMatch) {
      const body = await readJson(request);
      const auth = nodeAuth(request, body);
      if (!auth) return send(response, 401, { error: "Unauthorized node" }), true;
      const node = await registry.authenticateNode(auth.token, auth.nodeId);
      if (!node || !node.enabled) return send(response, 401, { error: "Disabled or unknown node" }), true;
      const client = await pool.connect();
      try {
        await client.query("BEGIN");
        const found = await client.query(
          `SELECT t.*,c.chunk_id,c.sha256 AS chunk_sha
           FROM storage_node_tasks t JOIN storage_chunks c
             ON c.object_id=t.object_id AND c.chunk_index=t.chunk_index
           WHERE t.task_id=$1 AND t.node_id=$2 AND t.status='leased' AND t.lease_until>NOW()
           FOR UPDATE OF t,c`,
          [completeMatch[1], auth.nodeId]
        );
        if (!found.rowCount) {
          await client.query("ROLLBACK");
          send(response, 404, { error: "Task lease not found or expired" });
          return true;
        }
        const task = found.rows[0];
        if (body.success !== true) {
          await client.query("UPDATE storage_node_tasks SET status='queued',lease_until=NULL WHERE task_id=$1", [task.task_id]);
          await client.query("COMMIT");
          send(response, 200, { accepted: true, retry: true });
          return true;
        }
        if (task.operation === "get") {
          const bytes = decodeBase64(body.dataBase64);
          if (sha256(bytes) !== task.chunk_sha || bytes.length > MAX_CHUNK_BYTES) {
            throw Object.assign(new Error("Returned chunk failed integrity validation"), { status: 409 });
          }
          await client.query(
            "UPDATE storage_chunks SET status='downloaded',download_base64=$3 WHERE object_id=$1 AND chunk_index=$2",
            [task.object_id, task.chunk_index, body.dataBase64]
          );
        } else if (task.operation === "put") {
          if (body.sha256 !== task.chunk_id) throw Object.assign(new Error("Stored chunk acknowledgement hash mismatch"), { status: 409 });
          await client.query(
            "UPDATE storage_chunks SET status='stored' WHERE object_id=$1 AND chunk_index=$2",
            [task.object_id, task.chunk_index]
          );
        } else if (task.operation === "delete") {
          await client.query(
            "UPDATE storage_chunks SET status='deleted',download_base64=NULL WHERE object_id=$1 AND chunk_index=$2",
            [task.object_id, task.chunk_index]
          );
        }
        await client.query("UPDATE storage_node_tasks SET status='done',payload_base64=NULL,lease_until=NULL WHERE task_id=$1", [task.task_id]);
        if (task.operation === "put") {
          await client.query(
            "UPDATE storage_objects SET status='ready' WHERE object_id=$1 AND NOT EXISTS (SELECT 1 FROM storage_chunks WHERE object_id=$1 AND status<>'stored')",
            [task.object_id]
          );
        } else if (task.operation === "get") {
          await client.query(
            "UPDATE storage_objects SET status='downloaded' WHERE object_id=$1 AND NOT EXISTS (SELECT 1 FROM storage_chunks WHERE object_id=$1 AND status<>'downloaded')",
            [task.object_id]
          );
        } else if (task.operation === "delete") {
          const object = await client.query("SELECT sender_id,reservation_id FROM storage_objects WHERE object_id=$1", [task.object_id]);
          const remaining = await client.query("SELECT 1 FROM storage_chunks WHERE object_id=$1 AND status<>'deleted' LIMIT 1", [task.object_id]);
          if (!remaining.rowCount) {
            await client.query("UPDATE storage_objects SET status='deleted' WHERE object_id=$1", [task.object_id]);
            await client.query("COMMIT");
            await registry.releaseReservation(object.rows[0].sender_id, object.rows[0].reservation_id);
            send(response, 200, { accepted: true, complete: true });
            return true;
          }
        }
        await client.query("COMMIT");
        send(response, 200, { accepted: true });
        return true;
      } catch (error) {
        await client.query("ROLLBACK").catch(() => {});
        throw error;
      } finally { client.release(); }
    }

    const userId = authenticate(request, new Map([...users].map(([hash, id]) => [hash, id])));
    if (!userId) {
      if (path.startsWith("/v1/storage/objects") || path === "/v1/storage/mailbox") {
        send(response, 401, { error: "Unauthorized" });
        return true;
      }
      return false;
    }

    if (!allowRequest(userId)) {
      send(response, 429, { error: "Rate limit exceeded" });
      return true;
    }

    if (request.method === "POST" && path === "/v1/storage/objects") {
      const body = await readJson(request);
      if (typeof body?.id !== "string" || !OBJECT_ID.test(body.id) ||
          typeof body?.recipientId !== "string" || !/^[A-Za-z0-9_-]{1,64}$/.test(body.recipientId)) {
        send(response, 400, { error: "Invalid object or recipient ID" }); return true;
      }
      if (![...users.values()].includes(body.recipientId)) {
        send(response, 404, { error: "Recipient is not provisioned" }); return true;
      }
      const ciphertext = decodeBase64(body.ciphertextBase64);
      if (!ciphertext.length || ciphertext.length > MAX_OBJECT_BYTES) {
        send(response, 413, { error: "Encrypted message exceeds storage pool limit" }); return true;
      }
      const digest = sha256(ciphertext);
      const scheduledAt = Number(body?.scheduledAt ?? now());
      const expiresAt = now() + 7 * 24 * 60 * 60 * 1000;
      try { validateDeliveryWindow({ scheduledAt, expiresAt }, now()); }
      catch (error) { send(response, 400, { error: error.message }); return true; }
      if (body.sha256 && body.sha256 !== digest) {
        send(response, 409, { error: "Ciphertext hash mismatch" }); return true;
      }
      const duplicate = await pool.query("SELECT sender_id,recipient_id,sha256,status,deliver_at FROM storage_objects WHERE object_id=$1", [body.id]);
      if (duplicate.rowCount) {
        const row = duplicate.rows[0];
        if (row.sender_id !== userId || row.recipient_id !== body.recipientId || row.sha256 !== digest || new Date(row.deliver_at).getTime() !== scheduledAt) {
          send(response, 409, { error: "Message ID collision" }); return true;
        }
        send(response, 200, { id: body.id, status: row.status, duplicate: true }); return true;
      }
      const placement = await registry.reservePlacement(userId, ciphertext.length);
      if (!placement) { send(response, 507, { error: "Insufficient online community storage capacity" }); return true; }
      const chunks = splitCiphertextForPlacement(ciphertext, placement.allocations);
      const client = await pool.connect();
      try {
        await client.query("BEGIN");
        await client.query(
          `INSERT INTO storage_objects(object_id,sender_id,recipient_id,reservation_id,sha256,total_bytes,chunk_count,status,expires_at)
           VALUES($1,$2,$3,$4,$5,$6,$7,'uploading',to_timestamp($8 / 1000.0),to_timestamp($9 / 1000.0))`,
          [body.id,userId,body.recipientId,placement.reservationId,digest,ciphertext.length,chunks.length,expiresAt,scheduledAt]
        );
        for (let i=0;i<chunks.length;i++) {
          const chunk=chunks[i], taskId=randomUUID();
          await client.query(
            `INSERT INTO storage_chunks(object_id,chunk_index,chunk_id,node_id,size_bytes,sha256,status)
             VALUES($1,$2,$3,$4,$5,$3,'queued')`,
            [body.id,i,chunk.chunkId,chunk.nodeId,chunk.bytes.length]
          );
          await client.query(
            `INSERT INTO storage_node_tasks(task_id,node_id,object_id,chunk_index,operation,payload_base64,status)
             VALUES($1,$2,$3,$4,'put',$5,'queued')`,
            [taskId,chunk.nodeId,body.id,i,chunk.bytes.toString("base64")]
          );
        }
        await client.query("COMMIT");
      } catch (error) {
        await client.query("ROLLBACK").catch(()=>{});
        await registry.releaseReservation(userId, placement.reservationId).catch(()=>{});
        throw error;
      } finally { client.release(); }
      send(response, 202, { id: body.id, status: "uploading", chunks: chunks.length, scheduledAt, placement: placement.allocations });
      return true;
    }

    if (request.method === "GET" && path === "/v1/storage/mailbox") {
      const result = await pool.query(
        "SELECT object_id AS id,sha256,total_bytes FROM storage_objects WHERE recipient_id=$1 AND status IN ('ready','downloading','downloaded') AND deliver_at<=NOW() AND expires_at>NOW() ORDER BY deliver_at,created_at LIMIT 20",
        [userId]
      );
      send(response, 200, { objects: result.rows.map(row => ({ id: row.id, sha256: row.sha256, bytes: Number(row.total_bytes) })) });
      return true;
    }

    const downloadMatch = /^\/v1\/storage\/objects\/([A-Za-z0-9_-]{16,128})\/download$/.exec(path);
    if (request.method === "GET" && downloadMatch) {
      const id=downloadMatch[1];
      const object=await pool.query("SELECT * FROM storage_objects WHERE object_id=$1 AND recipient_id=$2", [id,userId]);
      if (!object.rowCount) { send(response,404,{error:"Not found"}); return true; }
      const row=object.rows[0];
      if (row.status !== "downloaded") { send(response,202,{status:row.status}); return true; }
      const parts=await pool.query("SELECT chunk_index,download_base64 FROM storage_chunks WHERE object_id=$1 ORDER BY chunk_index", [id]);
      const bytes=Buffer.concat(parts.rows.map(part=>decodeBase64(part.download_base64)));
      if (sha256(bytes)!==row.sha256 || bytes.length!==Number(row.total_bytes)) {
        throw Object.assign(new Error("Reassembled ciphertext integrity check failed"),{status:502});
      }
      send(response,200,{id,ciphertextBase64:bytes.toString("base64"),sha256:row.sha256});
      return true;
    }

    const objectMatch = /^\/v1\/storage\/objects\/([A-Za-z0-9_-]{16,128})$/.exec(path);
    if (request.method === "GET" && objectMatch) {
      const id=objectMatch[1];
      const object=await pool.query("SELECT status,recipient_id,deliver_at FROM storage_objects WHERE object_id=$1", [id]);
      if (!object.rowCount || object.rows[0].recipient_id!==userId) { send(response,404,{error:"Not found"}); return true; }
      if (new Date(object.rows[0].deliver_at).getTime() > now()) { send(response,202,{id,status:"scheduled",deliverAt:new Date(object.rows[0].deliver_at).getTime()}); return true; }
      if (object.rows[0].status === "ready") {
        const client = await pool.connect();
        try {
          await client.query("BEGIN");
          await client.query("UPDATE storage_objects SET status='downloading' WHERE object_id=$1 AND status='ready'",[id]);
          await client.query(
            `INSERT INTO storage_node_tasks(task_id,node_id,object_id,chunk_index,operation,status)
             SELECT gen_random_uuid()::text,c.node_id,c.object_id,c.chunk_index,'get','queued'
             FROM storage_chunks c WHERE c.object_id=$1 AND c.status='stored'
             ON CONFLICT(object_id,chunk_index,operation) DO NOTHING`,[id]
          );
          await client.query("UPDATE storage_chunks SET status='queued' WHERE object_id=$1 AND status='stored'",[id]);
          await client.query("COMMIT");
        } catch (error) {
          await client.query("ROLLBACK").catch(()=>{});
          throw error;
        } finally { client.release(); }
      }
      const refreshed=await pool.query("SELECT status FROM storage_objects WHERE object_id=$1",[id]);
      send(response,202,{id,status:refreshed.rows[0].status});
      return true;
    }

    const ackMatch = /^\/v1\/storage\/objects\/([A-Za-z0-9_-]{16,128})\/ack$/.exec(path);
    if (request.method === "POST" && ackMatch) {
      const body=await readJson(request), id=ackMatch[1];
      const object=await pool.query("SELECT sender_id,reservation_id,sha256,status FROM storage_objects WHERE object_id=$1 AND recipient_id=$2",[id,userId]);
      if (!object.rowCount) { send(response,404,{error:"Not found"}); return true; }
      if (body?.persisted!==true || body?.sha256!==object.rows[0].sha256 || object.rows[0].status!=="downloaded") {
        send(response,409,{error:"Persisted recipient acknowledgement required"}); return true;
      }
      await pool.query("UPDATE storage_objects SET status='deleting' WHERE object_id=$1",[id]);
      await pool.query(
        `INSERT INTO storage_node_tasks(task_id,node_id,object_id,chunk_index,operation,status)
         SELECT gen_random_uuid()::text,c.node_id,c.object_id,c.chunk_index,'delete','queued'
         FROM storage_chunks c WHERE c.object_id=$1 AND c.status='downloaded'
         ON CONFLICT(object_id,chunk_index,operation) DO NOTHING`,[id]
      );
      await pool.query("UPDATE storage_chunks SET status='delete_queued' WHERE object_id=$1 AND status='downloaded'",[id]);
      send(response,202,{accepted:true,status:"deleting"});
      return true;
    }
    return false;
  }

  return { migrate, handle };
}
