import test from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { splitCiphertextForPlacement } from "../src/storage-node-transfer.mjs";

const hash = (bytes) => createHash("sha256").update(bytes).digest("hex");

test("splits ciphertext across unrelated nodes without changing byte order", () => {
  const ciphertext = Buffer.from(Array.from({ length: 2_500_000 }, (_, i) => i % 251));
  const chunks = splitCiphertextForPlacement(ciphertext, [
    { nodeId: "community-node-0001", bytes: 1_300_000 },
    { nodeId: "community-node-0002", bytes: 1_200_000 }
  ]);
  assert.deepEqual(chunks.map((chunk) => chunk.nodeId), [
    "community-node-0001", "community-node-0001", "community-node-0002", "community-node-0002"
  ]);
  assert.ok(chunks.every((chunk) => chunk.bytes.length > 0 && chunk.bytes.length <= 1024 * 1024));
  assert.ok(chunks.every((chunk) => hash(chunk.bytes) === chunk.chunkId));
  assert.deepEqual(Buffer.concat(chunks.map((chunk) => chunk.bytes)), ciphertext);
});

test("rejects allocation totals that do not exactly cover ciphertext", () => {
  assert.throws(
    () => splitCiphertextForPlacement(Buffer.from("ciphertext"), [{ nodeId: "community-node-0001", bytes: 2 }]),
    RangeError
  );
});

test("rejects malformed placement entries", () => {
  assert.throws(
    () => splitCiphertextForPlacement(Buffer.from("ciphertext"), [{ nodeId: "", bytes: 10 }]),
    TypeError
  );
});
