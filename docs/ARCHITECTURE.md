# Architecture

## Current v0.1.0

- Static PWA frontend: dashboard and policy configuration.
- Core module: deterministic byte accounting, quota decisions, domain normalization.
- Browser persistence: localStorage, scoped to the current browser profile.
- Tests: Node.js built-in test runner.
- CI: syntax check and unit tests.

The UI starts with clearly marked demo fixtures. It does not probe a LAN or operate an access point.

## Planned native agents

### Windows Agent

A separately packaged, user-approved Windows service or desktop helper will be required to manage a hotspot and enforce per-device traffic policies. It must verify adapter capability, elevation, and OS support before enabling controls. Filtering should use documented OS networking facilities, with narrow rules scoped to the lab interface and explicit rollback on stop or failure.

### Android Agent

A separate Android application will be required. Android's LocalOnlyHotspot API can create a local-only network, but that is not equivalent to internet tethering. The agent must request runtime permissions, handle onStopped/onFailed callbacks, and never claim the hotspot is active until the OS confirms it.

### Device and traffic policy

The management API will distinguish:
- deny-wifi: reject / remove a device from the lab access point where the platform supports it.
- block-internet: keep local lab connectivity but block WAN forwarding for that device.
- quota: sum RX + TX byte counters per device; evaluate against the configured limit; issue block-internet only after the enforcement agent acknowledges it.

A policy has desired state and applied state. The UI must show both. Failed enforcement must not be shown as success.

### Site metadata

Allowed record fields: device identifier, observed domain, observation time, and observation method. Do not store full URL paths, query strings, page content, passwords, cookies, or tokens. A missing observation must be represented as unknown rather than inferred.

## Reliability rules

- No privileged operation from the browser page.
- Agent communication must authenticate and use TLS.
- Validate every agent message and enforce size limits.
- Keep a durable audit trail of policy changes.
- Make start / stop and policy application idempotent.
- Provide a safe rollback if an agent disconnects.
- Do not enable controls until a real agent capability handshake succeeds.
- Test reconnects, permission denial, OS stop events, adapter changes, and counter rollover.
