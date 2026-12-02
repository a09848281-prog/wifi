# Android Agent — implementation notes

Status: design only; no APK is included yet.

## Local-only hotspot

The first Android prototype can use WifiManager.startLocalOnlyHotspot. This creates a local-only Wi-Fi network for nearby devices to communicate with the host; Android's API documentation explicitly states that this network does not provide Internet access.

For apps targeting Android 13 / API 33 or later, the documented permissions include CHANGE_WIFI_STATE and NEARBY_WIFI_DEVICES. The implementation must handle onStarted, onStopped, and onFailed, and close LocalOnlyHotspotReservation when stopping. The user may stop the hotspot in system settings, and the app must reflect that callback rather than assuming it stays active.

Reference:
- https://developer.android.com/reference/android/net/wifi/WifiManager#startLocalOnlyHotspot(android.net.wifi.WifiManager.LocalOnlyHotspotCallback,android.os.Handler)

## Internet tethering

LocalOnlyHotspot is not a replacement for Android Internet tethering. A separate investigation and device test is required before claiming that a normal app can start and manage Internet tethering on the target device. The Android app must not pretend that a local-only hotspot has Internet access.

## Required tests before release

- Galaxy A22 5G / Android 13 permission flow
- Permission denied / permission revoked
- Wi-Fi disabled or incompatible radio mode
- OS settings stops the hotspot
- Background / foreground lifecycle
- Host restart and reservation cleanup
- Multiple clients and local-only connectivity
- Verify no Internet routing is claimed when the OS provides local-only mode
