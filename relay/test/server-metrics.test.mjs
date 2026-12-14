import test from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { createRelayServer } from "../src/server.mjs";

const tokenHash = token => createHash("sha256").update(token).digest("hex");

test("server metrics are available only to a trusted ADMIN account", async t => {
  const adminToken = "admin-token-".padEnd(48, "a");
  const moderatorToken = "moderator-token-".padEnd(48, "m");
  const users = new Map([
    [tokenHash(adminToken), "admin-user"],
    [tokenHash(moderatorToken), "moderator-user"]
  ]);
  const pool = {
    totalCount: 3,
    idleCount: 2,
    waitingCount: 1,
    query: async () => ({ rows: [], rowCount: 0 }),
    connect: async () => { throw new Error("not used by metrics endpoint"); }
  };
  const app = createRelayServer({
    storage: {},
    pool,
    users,
    roles: new Map([["admin-user", "ADMIN"], ["moderator-user", "MODERATOR"]])
  });

  await new Promise(resolve => app.server.listen(0, "127.0.0.1", resolve));
  t.after(() => new Promise(resolve => app.server.close(resolve)));
  const address = app.server.address();
  const url = `http://127.0.0.1:${address.port}/v1/admin/metrics`;

  const unauthorized = await fetch(url);
  assert.equal(unauthorized.status, 401);

  const moderator = await fetch(url, { headers: { authorization: `Bearer ${moderatorToken}` } });
  assert.equal(moderator.status, 403);

  const response = await fetch(url, { headers: { authorization: `Bearer ${adminToken}` } });
  assert.equal(response.status, 200);
  const metrics = await response.json();
  assert.equal(typeof metrics.uptimeSeconds, "number");
  assert.equal(typeof metrics.process.rssBytes, "number");
  assert.equal(typeof metrics.process.cpuPercent, "number");
  assert.equal(typeof metrics.host.totalMemoryBytes, "number");
  assert.equal(metrics.database.totalConnections, 3);
  assert.equal(metrics.database.idleConnections, 2);
  assert.equal(metrics.database.waitingRequests, 1);
  assert.equal(typeof metrics.traffic.requests, "number");
  assert.equal(typeof metrics.traffic.responseBytes, "number");
});
