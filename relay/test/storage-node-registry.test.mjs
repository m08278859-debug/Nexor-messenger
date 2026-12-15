import test from "node:test";
import assert from "node:assert/strict";
import {
  MIN_STORAGE_NODE_BYTES,
  normalizeStorageRole,
  validateNodeRegistration
} from "../src/storage-node-registry.mjs";

test("ordinary users can register exactly one GiB", () => {
  assert.equal(validateNodeRegistration({
    nodeId: "node-ordinary-01",
    quotaBytes: MIN_STORAGE_NODE_BYTES
  }, "USER"), true);
});

test("ordinary users cannot claim more than one GiB", () => {
  assert.throws(() => validateNodeRegistration({
    nodeId: "node-ordinary-02",
    quotaBytes: MIN_STORAGE_NODE_BYTES + 1
  }, "USER"), { status: 403 });
});

test("trusted moderators and admins may register larger quotas", () => {
  assert.equal(validateNodeRegistration({
    nodeId: "node-moderator",
    quotaBytes: 8 * MIN_STORAGE_NODE_BYTES
  }, "MODERATOR"), true);
  assert.equal(validateNodeRegistration({
    nodeId: "node-admin-001",
    quotaBytes: 16 * MIN_STORAGE_NODE_BYTES
  }, "ADMIN"), true);
});

test("untrusted or malformed roles never become elevated", () => {
  assert.equal(normalizeStorageRole("OWNER"), "USER");
  assert.equal(normalizeStorageRole("moderator"), "MODERATOR");
});

test("rejects malformed IDs and unsafe quotas", () => {
  assert.throws(() => validateNodeRegistration({ nodeId: "short", quotaBytes: MIN_STORAGE_NODE_BYTES }, "ADMIN"), { status: 400 });
  assert.throws(() => validateNodeRegistration({ nodeId: "node-invalid-01", quotaBytes: MIN_STORAGE_NODE_BYTES - 1 }, "ADMIN"), { status: 400 });
  assert.throws(() => validateNodeRegistration({ nodeId: "node-invalid-02", quotaBytes: Number.MAX_SAFE_INTEGER + 1 }, "ADMIN"), { status: 400 });
});
