# Offline delivery status

Status: local durable outbox and P2P retry path are implemented in the prototype; unattended background delivery is not complete.

## Existing implementation

- `EncryptedMessageHistoryStore` writes each message to the app-private files directory.
- Every record is encrypted at rest with AES-256-GCM; the key is held by Android Keystore.
- Outgoing records in `PENDING` and `SENT_TO_TRANSPORT` remain eligible for retry until a verified delivery receipt changes their state to `DELIVERED`.
- `P2PMessageSession.retryPending()` retransmits eligible outgoing records over the existing WebRTC data channel.
- Retry is triggered when the data channel opens and after the remote Olm session is initialized.
- The recipient persists its local message copy before sending a signed delivery receipt. The sender verifies the receipt signature and routing identity before marking the message delivered.
- Message content is not placed in the DHT signaling records. The DHT is used for peer discovery/signaling metadata; chat payloads travel through the encrypted P2P session.

## What happens when a phone is offline

If the recipient is offline, the sender's encrypted-at-rest local history keeps the outgoing message. When a P2P session is established again, pending and previously accepted-but-unacknowledged messages are retried. The recipient's replay guard prevents duplicate messages from being stored as new messages, and a valid receipt can acknowledge a retransmission.

If the sender app is stopped, Android has terminated its process, or no P2P session can be established, the message cannot be transmitted at that moment. The local record remains available for a later retry.

## Remaining release limitations

- There is no push service or always-on Android foreground connection service.
- There is no WorkManager-based reconnect scheduler in this branch.
- Android may suspend background networking; therefore this prototype cannot promise delivery immediately when the recipient phone turns on.
- A DHT lookup and a new WebRTC session still require both peers to be reachable and the networking stack to complete discovery/signaling. DHT bootstrap and NAT traversal limitations remain.
- The code has not been validated in an end-to-end test on two physical Android devices with one device powered off and later restored.
- Do not display `DELIVERED` merely because WebRTC accepted bytes. Only the verified recipient receipt is delivery confirmation.

## Release gate

Before claiming automatic offline delivery is finished:
1. Add an explicit, user-visible background-availability mode with Android's required foreground-service notification and lifecycle handling, if the product chooses to keep the peer online.
2. Add bounded reconnect/backoff and app-restart recovery for the P2P session and DHT node.
3. Test sender/recipient offline and restart scenarios on two physical Android devices.
4. Verify that a message becomes `DELIVERED` only after a valid signed receipt, and that retries do not create duplicate chat entries.
