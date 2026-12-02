# Roadmap

## v0.1.0 — committed foundation

- Responsive dashboard and PWA shell
- Demo devices and domain-only history
- Persistent local settings
- Per-device RX + TX quota calculation
- BAN policy configuration
- Safe training exercises without credential entry
- Unit tests and GitHub Actions

## v0.2 — Windows agent discovery

- Read-only adapter and OS capability report
- Hotspot state discovery
- No privileged changes until capability tests pass
- Installer, logs, and uninstall / rollback plan

## v0.3 — Android agent discovery

- Permission and API capability report
- Local-only hotspot prototype
- Lifecycle, background limits, and system stop handling
- No assumption that local-only hotspot provides internet sharing

## v0.4 — enforcement in an isolated lab

- Device association deny and WAN-only block where supported
- Per-device byte-counter source and counter reset handling
- 1 MB default quota, configurable by administrator
- Acknowledged desired/applied policy state
- Hardware test matrix

## v0.5 — domain metadata

- Explicitly scoped DNS metadata collection in an authorized lab
- Domain-only history with retention controls
- No HTTPS decryption or credential inspection

## Release gate

A capability is not marked complete until automated tests pass and the feature has been tested on real Windows and Android hardware. Unsupported combinations remain visibly unavailable.
