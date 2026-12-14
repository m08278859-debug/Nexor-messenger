/**
 * P2P-first delivery policy. The P2P transport is always attempted first.
 * B2 is used only when the caller confirms that direct delivery is unavailable.
 * This module is a policy adapter, not an internet-facing authenticated relay API.
 */
export function createP2PFirstFallback({ fallbackStorage }) {
  if (!fallbackStorage) throw new TypeError("Fallback storage is required");

  return {
    async deliver({ envelope, tryP2P }) {
      if (typeof tryP2P !== "function") throw new TypeError("tryP2P callback is required");
      const direct = await tryP2P(envelope);
      if (direct?.delivered === true) {
        return { delivered: true, route: "p2p" };
      }
      const stored = await fallbackStorage.putEnvelope(envelope);
      return { delivered: false, queued: true, route: "fallback-storage", storage: stored };
    },

    async retrieveWhenP2PUnavailable(messageId, now) {
      const queued = await fallbackStorage.getEnvelope(messageId, now);
      return queued ? { ...queued, route: "fallback-storage" } : null;
    },

    async acknowledgeAfterRecipientPersists(messageId, verifySignedReceipt) {
      if (typeof verifySignedReceipt !== "function") {
        throw new TypeError("Signed receipt verifier is required");
      }
      const verified = await verifySignedReceipt(messageId);
      if (verified !== true) throw new Error("Unverified recipient receipt; keep fallback copy");
      await fallbackStorage.deleteEnvelope(messageId);
      return { deleted: true };
    }
  };
}
