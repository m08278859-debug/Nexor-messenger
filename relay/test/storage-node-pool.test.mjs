import test from "node:test";
import assert from "node:assert/strict";
import {
  planStoragePlacement,
  MIN_NODE_QUOTA_BYTES,
  MAX_NODE_QUOTA_BYTES
} from "../src/storage-node-pool.mjs";

const now = 1_800_000_000_000;
const node = (nodeId, usedBytes = 0, quotaBytes = MIN_NODE_QUOTA_BYTES, overrides = {}) => ({
  nodeId, enabled: true, status: "online", quotaBytes, usedBytes, heartbeatAt: now, ...overrides
});

test("places a payload on one opted-in node when capacity is sufficient", () => {
  const plan = planStoragePlacement([node("node00001")], 4096, now);
  assert.deepEqual(plan, {
    requiredBytes: 4096,
    allocations: [{ nodeId: "node00001", bytes: 4096 }]
  });
});

test("splits a payload across multiple nodes and never exceeds their free capacity", () => {
  const plan = planStoragePlacement([
    node("node00001", MIN_NODE_QUOTA_BYTES - 1024),
    node("node00002", MIN_NODE_QUOTA_BYTES - 2048)
  ], 3072, now);
  assert.deepEqual(plan.allocations, [
    { nodeId: "node00002", bytes: 2048 },
    { nodeId: "node00001", bytes: 1024 }
  ]);
});

test("returns no partial plan when the community pool is too small", () => {
  assert.equal(planStoragePlacement([node("node00001", MIN_NODE_QUOTA_BYTES - 10)], 11, now), null);
});

test("ignores opted-out, offline, stale, future-heartbeat and invalid-quota nodes", () => {
  const nodes = [
    node("node00001", 0, MIN_NODE_QUOTA_BYTES, { enabled: false }),
    node("node00002", 0, MIN_NODE_QUOTA_BYTES, { status: "offline" }),
    node("node00003", 0, MIN_NODE_QUOTA_BYTES, { heartbeatAt: now - 90_001 }),
    node("node00004", 0, MIN_NODE_QUOTA_BYTES, { heartbeatAt: now + 1 }),
    node("node00005", 0, MIN_NODE_QUOTA_BYTES - 1),
    node("node00006", 0, MAX_NODE_QUOTA_BYTES + 1)
  ];
  assert.equal(planStoragePlacement(nodes, 1, now), null);
});

test("prefers lower utilization and enforces the one-to-five GiB node quota", () => {
  const plan = planStoragePlacement([
    node("node00001", MIN_NODE_QUOTA_BYTES / 2),
    node("node00002", 0)
  ], 100, now);
  assert.equal(plan.allocations[0].nodeId, "node00002");
  assert.equal(MIN_NODE_QUOTA_BYTES, 1024 ** 3);
  assert.equal(MAX_NODE_QUOTA_BYTES, 5 * 1024 ** 3);
});

test("rejects invalid payload sizes", () => {
  assert.throws(() => planStoragePlacement([], 0, now), RangeError);
  assert.throws(() => planStoragePlacement([], Number.MAX_SAFE_INTEGER + 1, now), RangeError);
});
