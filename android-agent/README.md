# Android Agent

Target test device: **Samsung Galaxy A22 5G / Android 13**.

## v0.2.3 included in this repository

- Kotlin Android app project under `android-agent/`.
- Runtime permission request for Android 13 Nearby Wi-Fi Devices.
- Start / stop using the public `WifiManager.startLocalOnlyHotspot` API.
- Display the SSID and passphrase returned by Android.
- Handle `onStarted`, `onStopped`, and `onFailed` callbacks.
- Do not write Wi-Fi credentials to logs or persistent storage.
- Unit-tested 1 MB = 1,000,000 byte quota calculation.
- Permission diagnostics for Nearby Wi-Fi Devices, Usage Access, and Device Owner state.
- Optional Usage Access settings shortcut and today's device-wide Wi-Fi byte summary.
- Bounded IPv4 discovery on the Wi-Fi network to which the phone is currently connected (ICMP reachability only; no port scanning).
- Saved per-device traffic quota target in local app preferences (configuration only; does not block other clients).
- Saved per-device quota value in app preferences (policy configuration only; not active enforcement).

## Important Android platform limits

The app uses `WifiManager.startLocalOnlyHotspot`. Android documents that this creates a local-only Wi-Fi network and **does not provide Internet access**. Therefore this app cannot claim to replace normal Android tethering.

A regular third-party Android app cannot start and control the system's Internet tethering as if it were a privileged Settings application. Client association lists, per-client byte counters, and reliable per-client WAN firewall enforcement are not exposed by the LocalOnlyHotspot public API.

Android `NetworkStatsManager` device-wide statistics require the special Usage Access app-op. The app now provides a shortcut to Android's Usage Access settings and can display today's total Wi-Fi bytes for the Galaxy itself when the OS allows the query. This is the host phone's aggregate usage, not a per-hotspot-client counter. It does not identify or enforce quotas for each connected client.

This app therefore does not claim to:
- see every device joined to the hotspot;
- enforce a 1 MB quota for each connected client;
- ban devices from the OS hotspot;
- share mobile data / internet through LocalOnlyHotspot;
- monitor other devices' browsing URLs or passwords.

Those functions require supported OS / OEM privileged APIs or a separate network gateway architecture. They remain unimplemented until proven on the target device.

## LAN discovery

The current scanner runs only while this phone is connected as a Wi-Fi client to a private IPv4 network with a /24 to /30 prefix. It uses ICMP reachability checks, does not scan ports, and may miss devices that ignore ping or are isolated by the access point. It does not list clients of the LocalOnlyHotspot created by this app.

## Build

From this directory:

    gradle :app:assembleDebug
    gradle :app:testDebugUnitTest

The workflow `.github/workflows/android-agent.yml` builds and uploads a debug APK artifact named `wifi-lab-android-debug-apk`.

## Install and test on the Galaxy A22 5G

1. Download `wifi-lab-android-debug-apk` from the successful GitHub Actions run.
2. Install `app-debug.apk` on the Galaxy A22 5G.
3. Open **WiFi Lab Host**.
4. Tap **Wi-Fiを開始** and allow **付近のデバイス**.
5. Confirm Android reports the hotspot as started and displays the SSID/password.
6. Connect a second device and verify it joins the local-only network. It will not have Internet access through this hotspot.
7. Tap **停止** and confirm the hotspot closes.

Do not test on a production network. Do not assume that a successful build means the app has been tested on the physical phone.
