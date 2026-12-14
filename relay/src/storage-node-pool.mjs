export const MIN_NODE_QUOTA_BYTES = 1 * 1024 * 1024 * 1024;
export const MAX_NODE_QUOTA_BYTES = Number.MAX_SAFE_INTEGER;
export const DEFAULT_NODE_LEASE_MS = 90_000;

/**
 * Plans placement across explicitly opted-in Nexor storage nodes.
 * Nodes are eligible only while their heartbeat lease is fresh and their
 * ordinary users advertise exactly 1 GiB; admins/moderators may advertise more.\n * Elevated roles must come from trusted coordinator records, not client-supplied claims. This function is pure: callers
 * must persist reservations transactionally before accepting an upload.
 */
export function planStoragePlacement(nodes, requiredBytes, now = Date.now(), leaseMs = DEFAULT_NODE_LEASE_MS) {
  if (!Array.isArray(nodes)) throw new TypeError("Storage nodes must be an array");
  if (!Number.isSafeInteger(requiredBytes) || requiredBytes <= 0) {
    throw new RangeError("Required storage size must be a positive safe integer");
  }
  if (!Number.isFinite(now) || !Number.isFinite(leaseMs) || leaseMs <= 0) {
    throw new RangeError("Invalid placement clock or lease");
  }

  const eligible = nodes.flatMap((node) => {
    if (!node || typeof node.nodeId !== "string" || node.nodeId.length < 8 ||
        node.enabled !== true || node.status !== "online") return [];
    const role = String(node.role ?? "USER").toUpperCase();
    if (!["USER", "MODERATOR", "ADMIN"].includes(role)) return [];
    const quotaBytes = Number(node.quotaBytes);
    if (role === "USER" && quotaBytes !== MIN_NODE_QUOTA_BYTES) return [];
    if ((role === "MODERATOR" || role === "ADMIN") && quotaBytes < MIN_NODE_QUOTA_BYTES) return [];
    const usedBytes = Number(node.usedBytes);
    const heartbeatAt = Number(node.heartbeatAt);
    if (!Number.isSafeInteger(quotaBytes) || quotaBytes < MIN_NODE_QUOTA_BYTES ||
        quotaBytes > MAX_NODE_QUOTA_BYTES || !Number.isSafeInteger(usedBytes) ||
        usedBytes < 0 || usedBytes > quotaBytes || !Number.isFinite(heartbeatAt) ||
        heartbeatAt > now || now - heartbeatAt > leaseMs) return [];
    const availableBytes = quotaBytes - usedBytes;
    return availableBytes > 0 ? [{
      nodeId: node.nodeId,
      role,
      quotaBytes,
      usedBytes,
      availableBytes,
      utilization: usedBytes / quotaBytes
    }] : [];
  });

  // Prefer the least-utilized nodes; break ties by most free bytes and stable ID.
  eligible.sort((a, b) =>
    a.utilization - b.utilization ||
    b.availableBytes - a.availableBytes ||
    a.nodeId.localeCompare(b.nodeId)
  );

  let remaining = requiredBytes;
  const allocations = [];
  for (const node of eligible) {
    if (remaining === 0) break;
    const bytes = Math.min(remaining, node.availableBytes);
    allocations.push({ nodeId: node.nodeId, role: node.role, bytes });
    remaining -= bytes;
  }

  // Never return a partial plan: callers must not accept data unless all
  // ciphertext bytes can be placed within the advertised community capacity.
  if (remaining > 0) return null;
  return { requiredBytes, allocations };
}
