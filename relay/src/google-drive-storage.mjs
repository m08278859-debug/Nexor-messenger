import { createHash } from "node:crypto";
import { validateEnvelope, isExpired } from "./queue-policy.mjs";

function requiredEnv(name) {
  const value = process.env[name];
  if (!value) throw new Error(`Missing required environment variable: ${name}`);
  return value;
}

async function createAccessToken(fetchImpl = fetch, env = process.env) {
  const response = await fetchImpl("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      client_id: requiredEnvFrom(env, "GOOGLE_CLIENT_ID"),
      client_secret: requiredEnvFrom(env, "GOOGLE_CLIENT_SECRET"),
      refresh_token: requiredEnvFrom(env, "GOOGLE_REFRESH_TOKEN"),
      grant_type: "refresh_token"
    })
  });
  if (!response.ok) throw new Error(`Google OAuth token refresh failed (${response.status})`);
  const data = await response.json();
  if (typeof data.access_token !== "string") throw new Error("Google OAuth response omitted access_token");
  return data.access_token;
}

function requiredEnvFrom(env, name) {
  const value = env[name];
  if (!value) throw new Error(`Missing required environment variable: ${name}`);
  return value;
}

function safeId(id) {
  if (typeof id !== "string" || !/^[a-zA-Z0-9_-]{16,128}$/.test(id)) {
    throw new TypeError("Invalid opaque envelope id");
  }
  return id;
}

export function createGoogleDriveStorage({ fetchImpl = fetch, env = process.env, tokenProvider } = {}) {
  const folderId = requiredEnvFrom(env, "GOOGLE_DRIVE_FOLDER_ID");
  const token = tokenProvider ?? (() => createAccessToken(fetchImpl, env));

  async function request(url, options = {}) {
    const accessToken = await token();
    const response = await fetchImpl(url, {
      ...options,
      headers: { ...(options.headers ?? {}), authorization: `Bearer ${accessToken}` }
    });
    if (!response.ok) throw new Error(`Google Drive request failed (${response.status})`);
    return response;
  }

  async function findFile(id) {
    const q = encodeURIComponent(`name = '${safeId(id)}' and '${folderId}' in parents and trashed = false`);
    const url = `https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id,name,appProperties)&pageSize=2`;
    const data = await (await request(url)).json();
    if ((data.files ?? []).length > 1) throw new Error("Duplicate mailbox object IDs in Google Drive");
    return data.files?.[0] ?? null;
  }

  return {
    async putEnvelope({ id, ciphertext, expiresAt }) {
      safeId(id);
      validateEnvelope({ id, ciphertext, expiresAt });
      const digest = createHash("sha256").update(ciphertext).digest("hex");
      const metadata = {
        name: id,
        parents: [folderId],
        mimeType: "application/octet-stream",
        appProperties: { expiresAt: String(expiresAt), sha256: digest, schema: "nexor-ciphertext-v1" }
      };
      const boundary = `nexor_${createHash("sha256").update(id).digest("hex").slice(0,24)}`;
      const body = Buffer.concat([
        Buffer.from(`--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(metadata)}\r\n`),
        Buffer.from(`--${boundary}\r\nContent-Type: application/octet-stream\r\n\r\n`),
        Buffer.from(ciphertext),
        Buffer.from(`\r\n--${boundary}--`)
      ]);
      const existing = await findFile(id);
      const endpoint = existing
        ? `https://www.googleapis.com/upload/drive/v3/files/${existing.id}?uploadType=multipart`
        : "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart";
      const response = await request(endpoint, {
        method: existing ? "PATCH" : "POST",
        headers: { "content-type": `multipart/related; boundary=${boundary}` },
        body
      });
      const saved = await response.json();
      return { id, sha256: digest, expiresAt, providerId: saved.id };
    },

    async getEnvelope(id, now = Date.now()) {
      safeId(id);
      const file = await findFile(id);
      if (!file) return null;
      const expiresAt = Number(file.appProperties?.expiresAt);
      if (isExpired(expiresAt, now)) {
        await request(`https://www.googleapis.com/drive/v3/files/${file.id}`, { method: "DELETE" });
        return null;
      }
      const response = await request(`https://www.googleapis.com/drive/v3/files/${file.id}?alt=media`);
      const body = new Uint8Array(await response.arrayBuffer());
      const digest = createHash("sha256").update(body).digest("hex");
      if (digest !== file.appProperties?.sha256) throw new Error("Google Drive ciphertext integrity check failed");
      return { body, sha256: digest, expiresAt };
    },

    async deleteEnvelope(id) {
      safeId(id);
      const file = await findFile(id);
      if (file) await request(`https://www.googleapis.com/drive/v3/files/${file.id}`, { method: "DELETE" });
    }
  };
}
