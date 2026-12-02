# Windows Agent — implementation notes

Status: design only; no executable agent is included yet.

## Hotspot capability

The planned Windows implementation will evaluate the current connection profile and Wi-Fi adapter before showing controls. Windows exposes NetworkOperatorTetheringManager for tethering operations. The app manifest must declare the wiFiControl device capability; the agent must also query the runtime tethering capability and handle failures even when the capability check succeeds.

The agent should use the OS tethering manager rather than legacy hosted-network commands. It must read the tethering client list from the OS, report the actual start/stop result, and distinguish an unavailable adapter from a permission/capability failure.

References:
- https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperators.networkoperatortetheringmanager
- https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperatortetheringmanager.createfromconnectionprofile

## Per-device restrictions

The Windows enforcement adapter must first establish a stable device identity and verify that the client is connected to this lab hotspot. It must not create broad firewall rules that could block the host's own traffic or other interfaces.

A device policy is not applied until the agent confirms the resulting filter / tethering state. All filters must be scoped to the lab network, logged, removable, and rolled back when the lab stops. Windows Filtering Platform supports permit/block decisions at network layers, but a safe implementation still requires a carefully scoped native component and integration tests.

Reference:
- https://learn.microsoft.com/en-us/windows/win32/fwp/about-windows-filtering-platform

## Required tests before release

- Windows version and adapter capability matrix
- Start / stop / restart / sleep-resume
- Two or more connected test clients
- Client identity changes and MAC randomization
- WAN-only block versus Wi-Fi association denial
- RX + TX byte counter accuracy and quota boundary
- Agent crash, disconnect, rollback, and uninstall
