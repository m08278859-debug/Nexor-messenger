# Nexor relay abuse and DDoS protections

This document describes application-layer protections in the relay prototype. They reduce avoidable load; they do **not** make a public server immune to DDoS.

## Implemented in the relay code

- Per-source-address fixed-window limit: 300 requests per minute.
- Per-authenticated-user fixed-window limit: 120 requests per minute.
- Both in-memory limiter maps have explicit key caps, preventing unbounded growth from arbitrary identifiers.
- Limits are applied before routing, including health checks and node heartbeat routes.
- HTTP header size is capped at 16 KiB.
- Header parsing timeout is 10 seconds, full request timeout is 60 seconds, and keep-alive timeout is 5 seconds.
- JSON request bodies already have a strict maximum size; encrypted envelope payloads have their own smaller policy limit.
- Relay requests require bearer authentication, and ciphertext is stored/forwarded without server-side decryption.

## Important deployment requirements

- These limits are per process and are not shared across multiple relay instances. A distributed attack can exceed them by using many source addresses.
- When deployed behind a reverse proxy, the application sees the proxy's socket address. Do not blindly trust `X-Forwarded-For`; configure trusted-proxy handling only when the proxy strips and rewrites that header. Apply per-client rate limits at the edge.
- Put the public relay behind a reputable hosting provider's network-level DDoS protection and a CDN/WAF where appropriate. Restrict direct access to the origin so attackers cannot bypass the edge.
- Configure connection limits, request-body limits, TLS, firewall rules, database connection-pool ceilings, backups, monitoring, and alerting at the hosting layer.
- Keep secrets out of source control and rotate relay tokens if they are exposed.

## What this does not guarantee

No application code can guarantee uninterrupted availability during a sufficiently large distributed attack. Rate limiting can also block legitimate users sharing one network. The production relay is not yet considered deployed or independently security-audited.
