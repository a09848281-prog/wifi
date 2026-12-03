# Implementation status — v0.1.0

## Implemented
- WPF dashboard with device list, inspector, map cards, tree, log, and history tabs.
- Automatic private IPv4 range selection capped at /24; manual IPv4/CIDR selection capped at 4,096 addresses.
- Bounded concurrent ICMP and TCP connect checks.
- Reverse DNS lookup and Windows SendARP MAC retrieval.
- Best-effort IPv4 SSDP, mDNS, and WS-Discovery multicast queries.
- Best-effort link-local IPv6 mDNS and SSDP multicast probes scoped per active IPv6 interface.
- Conservative TTL/port-based OS and device-type candidate labels.
- SQLite scan history and JSON/CSV export.
- Maximum scan budgets of 30 seconds, 2 minutes, or 10 minutes.
- Partial results retained when the user cancels or the time budget expires.
- CI build, smoke checks, and self-contained Windows x64 publish workflow.

## Not implemented yet
- Full IEEE OUI manufacturer database.
- IPv6 NDP neighbor-cache enumeration and IPv6 subnet scanning.
- SNMP sysDescr, NetBIOS node status, and full UPnP device-description XML parsing.
- TCP SYN fingerprinting, raw packet inspection, service version detection, and reliable OS version identification.
- Physical topology inference, background tray service, and live incremental row updates.
- Real Windows PC / home-router / printer / camera / IPv6 network tests.

## Accuracy model
- A TTL-based guess is heuristic only. Intermediate routers reduce TTL, devices customize TTL, and ICMP may be filtered.
- The displayed confidence value is a product-specific evidence score, not a measured probability.
- A closed or unresponsive device is not proof that the device is offline.
- A MAC address may be unavailable across routed networks, and randomized MAC addresses limit vendor inference.
