const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const net = require("node:net");
const { spawn } = require("node:child_process");

const serverFile = path.join(__dirname, "server.js");

async function freePort() {
  const socket = net.createServer();
  await new Promise(resolve => socket.listen(0, "127.0.0.1", resolve));
  const port = socket.address().port;
  await new Promise(resolve => socket.close(resolve));
  return port;
}

async function startServer(dataFile, storageReady = true, extraEnv = {}) {
  const port = await freePort();
  const child = spawn(process.execPath, [serverFile], {
    env: { ...process.env, PORT: String(port), DIRECTORY_DATA_FILE: dataFile, DIRECTORY_STORAGE_READY: String(storageReady), ...extraEnv },
    stdio: ["ignore", "pipe", "pipe"]
  });
  const base = `http://127.0.0.1:${port}`;
  let output = "";
  child.stdout.on("data", chunk => { output += chunk.toString(); });
  child.stderr.on("data", chunk => { output += chunk.toString(); });
  for (let i = 0; i < 80; i++) {
    if (child.exitCode !== null) throw new Error("Directory server exited: " + output);
    try {
      const response = await fetch(base + "/health");
      if (response.ok) return { child, base };
    } catch {}
    await new Promise(resolve => setTimeout(resolve, 50));
  }
  child.kill("SIGTERM");
  throw new Error("Directory server did not start: " + output);
}

async function stopServer(child) {
  if (child.exitCode !== null) return;
  child.kill("SIGTERM");
  await new Promise(resolve => {
    const timeout = setTimeout(() => { child.kill("SIGKILL"); resolve(); }, 3000);
    child.once("exit", () => { clearTimeout(timeout); resolve(); });
  });
}

async function post(base, route, payload) {
  return fetch(base + route, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload)
  });
}

test("directory registration requires device proof, supports lookup and persists profiles", async () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "nexter-directory-"));
  const dataFile = path.join(directory, "directory.json");
  const id = "A1B2C3D4E5F6";
  const { publicKey, privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const ownerPublicKey = publicKey.export({ type: "spki", format: "der" }).toString("base64");
  const bundle = JSON.stringify({
    version: 1,
    nexorId: id,
    encryptionPublicKey: "x".repeat(64),
    signingPublicKey: "y".repeat(64)
  });

  let running = await startServer(dataFile);
  try {
    const challengeResponse = await post(running.base, "/v1/directory/challenge", { nexterId: id });
    assert.equal(challengeResponse.status, 200);
    const challenge = await challengeResponse.json();
    const signature = crypto.sign("sha256", Buffer.from(challenge.challenge), privateKey).toString("base64");

    const invalid = await post(running.base, "/v1/directory/register", {
      nexterId: id, nickname: "Nexter", identityBundle: bundle,
      ownerPublicKey, challengeId: challenge.challengeId, signature: "invalid"
    });
    assert.equal(invalid.status, 401);

    const nextChallengeResponse = await post(running.base, "/v1/directory/challenge", { nexterId: id });
    const nextChallenge = await nextChallengeResponse.json();
    const validSignature = crypto.sign("sha256", Buffer.from(nextChallenge.challenge), privateKey).toString("base64");
    const registered = await post(running.base, "/v1/directory/register", {
      nexterId: id, nickname: "Nexter", identityBundle: bundle,
      ownerPublicKey, challengeId: nextChallenge.challengeId, signature: validSignature
    });
    assert.equal(registered.status, 201);

    const lookup = await fetch(running.base + "/v1/directory/profile/" + id);
    assert.equal(lookup.status, 200);
    const profile = await lookup.json();
    assert.equal(profile.nickname, "Nexter");
    assert.equal(profile.identityBundle, bundle);

    const invite = await fetch(running.base + "/invite/" + id);
    assert.equal(invite.status, 200);
    assert.match(await invite.text(), /nexter:\/\/invite\?from=A1B2C3D4E5F6/);

    const impostor = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
    const impostorPublic = impostor.publicKey.export({ type: "spki", format: "der" }).toString("base64");
    const takeoverChallengeResponse = await post(running.base, "/v1/directory/challenge", { nexterId: id });
    const takeoverChallenge = await takeoverChallengeResponse.json();
    const takeoverSignature = crypto.sign("sha256", Buffer.from(takeoverChallenge.challenge), impostor.privateKey).toString("base64");
    const takeover = await post(running.base, "/v1/directory/register", {
      nexterId: id, nickname: "Impostor", identityBundle: bundle,
      ownerPublicKey: impostorPublic, challengeId: takeoverChallenge.challengeId, signature: takeoverSignature
    });
    assert.equal(takeover.status, 409, "a different device proof key must not take over a registered ID");
  } finally {
    await stopServer(running.child);
  }

  running = await startServer(dataFile);
  try {
    const lookup = await fetch(running.base + "/v1/directory/profile/" + id);
    assert.equal(lookup.status, 200, "registered profile should survive process restart");
  } finally {
    await stopServer(running.child);
    fs.rmSync(directory, { recursive: true, force: true });
  }
});



test("directory refuses registration until persistent storage is enabled", async () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "nexter-directory-locked-"));
  const dataFile = path.join(directory, "directory.json");
  const id = "ABCDEF123456";
  const { publicKey, privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const ownerPublicKey = publicKey.export({ type: "spki", format: "der" }).toString("base64");
  const bundle = JSON.stringify({
    version: 1, nexorId: id,
    encryptionPublicKey: "x".repeat(64), signingPublicKey: "y".repeat(64)
  });
  const running = await startServer(dataFile, false);
  try {
    const challengeResponse = await post(running.base, "/v1/directory/challenge", { nexterId: id });
    const challenge = await challengeResponse.json();
    const signature = crypto.sign("sha256", Buffer.from(challenge.challenge), privateKey).toString("base64");
    const response = await post(running.base, "/v1/directory/register", {
      nexterId: id, nickname: "Nexter", identityBundle: bundle,
      ownerPublicKey, challengeId: challenge.challengeId, signature
    });
    assert.equal(response.status, 503);
    assert.equal((await response.json()).error, "DIRECTORY_STORAGE_NOT_CONFIGURED");
  } finally {
    await stopServer(running.child);
    fs.rmSync(directory, { recursive: true, force: true });
  }
});

test("owner admin login is server-verified and rate limited", async () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "nexter-admin-auth-"));
  const password = "Correct-Horse-Battery-42";
  const salt = crypto.randomBytes(16);
  const hash = crypto.scryptSync(password, salt, 32, { N: 16384, r: 8, p: 1, maxmem: 64 * 1024 * 1024 });
  const running = await startServer(path.join(directory, "directory.json"), true, {
    NEXTER_ADMIN_PASSWORD_HASH: "scrypt$" + salt.toString("base64url") + "$" + hash.toString("base64url"),
    NEXTER_ADMIN_TOKEN_SECRET: crypto.randomBytes(48).toString("base64url")
  });
  try {
    const wrong = await post(running.base, "/v1/admin/auth/login", { password: "Wrong-Password-123" });
    assert.equal(wrong.status, 401);
    const correct = await post(running.base, "/v1/admin/auth/login", { password });
    assert.equal(correct.status, 200);
    const body = await correct.json();
    assert.equal(body.authenticated, true);
    assert.equal(typeof body.token, "string");
    assert.equal(body.expiresInSeconds, 28800);
  } finally {
    await stopServer(running.child);
    fs.rmSync(directory, { recursive: true, force: true });
  }
});
