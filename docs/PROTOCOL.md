# Local Management Protocol (planned)

## Goal

A Windows host or Android host may run the lab access point. Either platform may also act as a manager client. Only one host owns the active lab network at a time; multiple authenticated managers may view and administer it.

No cloud database or public relay is required for the planned local-only mode. The host is the source of truth and stores the lab state locally. Other manager clients receive a read-only snapshot and submit authorized policy changes to the host.

## Connection lifecycle

1. The host agent starts and binds only to the lab interface.
2. The administrator displays a short-lived pairing code or QR code.
3. A manager client pairs after explicit approval on the host.
4. The host issues a random, revocable manager token. Tokens are stored in the platform's secure storage where available.
5. The manager opens an authenticated TLS connection and receives a versioned snapshot.
6. The host broadcasts state changes to connected managers.
7. Revocation, host stop, or an authentication failure closes the session.

Pairing codes must expire quickly and be single-use. The management API must never bind to the public/WAN interface.

## Transport

- HTTPS for commands and snapshots.
- WSS for live events.
- JSON messages with a protocol version.
- Request ID and idempotency key on every write request.
- Monotonic revision number for state changes.
- Host validates every message, device identifier, range, and permission.
- No arbitrary command execution or shell command fields.

## Planned message types

| Type | Direction | Purpose |
|---|---|---|
| hello | manager to host | Authenticate and negotiate protocol version |
| snapshot.request | manager to host | Request current network state |
| snapshot | host to manager | Devices, counters, policies, and observed domains |
| device.policy.set | manager to host | Request a device ban / unblock |
| quota.policy.set | manager to host | Set per-device byte limit |
| policy.applied | host to managers | Confirm actual OS / AP enforcement result |
| device.connected | host to managers | Notify of an observed device association |
| device.disconnected | host to managers | Notify of a device leaving |
| domain.observed | host to managers | Report a domain-only observation |
| agent.capabilities | host to managers | Report features supported by the OS and adapter |

## Desired state vs applied state

Every policy stores:
- desired state: what the administrator requested;
- applied state: what the host agent confirmed;
- error state: why it could not be applied.

A web client must never infer that an operation succeeded because the request was sent. It waits for an explicit policy.applied acknowledgement. If the host disconnects during a change, the UI shows the result as unknown and refreshes the snapshot before retrying.

## Data minimization

Allowed site-activity fields are device ID, domain, observation time, and source method. Do not put full URLs, URL paths, query strings, page content, form values, passwords, cookies, or session tokens in protocol messages or logs.

## Quota semantics

- A quota belongs to one device and one configured period.
- Usage is RX + TX bytes from a platform counter source.
- The default is 1 MB (1,000,000 bytes).
- A counter reset, overflow, or device-identity change must be detected and surfaced.
- When the quota is reached, the host requests WAN blocking for that device and reports whether the operating system actually applied it.
- A browser-side calculation is informational only and is not an enforcement mechanism.
