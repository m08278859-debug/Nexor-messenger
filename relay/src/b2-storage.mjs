import { createHash } from "node:crypto";
import {
  S3Client,
  PutObjectCommand,
  GetObjectCommand,
  DeleteObjectCommand
} from "@aws-sdk/client-s3";
import { validateEnvelope, isExpired } from "./queue-policy.mjs";

function requiredEnv(name) {
  const value = process.env[name];
  if (!value) throw new Error(`Missing required environment variable: ${name}`);
  return value;
}

export function createB2ClientFromEnv() {
  const endpoint = requiredEnv("B2_S3_ENDPOINT");
  const region = requiredEnv("B2_REGION");
  return new S3Client({
    endpoint,
    region,
    forcePathStyle: true,
    credentials: {
      accessKeyId: requiredEnv("B2_KEY_ID"),
      secretAccessKey: requiredEnv("B2_APPLICATION_KEY")
    }
  });
}

export function createB2Storage({ client, bucket }) {
  if (!client) throw new TypeError("An S3-compatible client is required");
  if (!bucket) throw new TypeError("A bucket name is required");

  return {
    async putEnvelope({ id, ciphertext, expiresAt }) {
      validateEnvelope({ id, ciphertext, expiresAt });
      const digest = createHash("sha256").update(ciphertext).digest("hex");
      await client.send(new PutObjectCommand({
        Bucket: bucket,
        Key: `pending/${id}`,
        Body: ciphertext,
        ContentType: "application/octet-stream",
        Metadata: {
          "ciphertext-sha256": digest,
          "expires-at": String(expiresAt)
        }
      }));
      return { id, sha256: digest, expiresAt };
    },

    async getEnvelope(id, now = Date.now()) {
      if (typeof id !== "string" || !/^[a-zA-Z0-9_-]{16,128}$/.test(id)) {
        throw new TypeError("Invalid opaque envelope id");
      }
      const result = await client.send(new GetObjectCommand({
        Bucket: bucket,
        Key: `pending/${id}`
      }));
      const expiresAt = Number(result.Metadata?.["expires-at"]);
      if (isExpired(expiresAt, now)) {
        await client.send(new DeleteObjectCommand({
          Bucket: bucket,
          Key: `pending/${id}`
        }));
        return null;
      }
      return {
        body: result.Body,
        sha256: result.Metadata?.["ciphertext-sha256"] ?? null,
        expiresAt
      };
    },

    async deleteEnvelope(id) {
      if (typeof id !== "string" || !/^[a-zA-Z0-9_-]{16,128}$/.test(id)) {
        throw new TypeError("Invalid opaque envelope id");
      }
      await client.send(new DeleteObjectCommand({
        Bucket: bucket,
        Key: `pending/${id}`
      }));
    }
  };
}
