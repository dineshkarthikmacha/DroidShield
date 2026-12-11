# iQOO Neo 6 & Funtouch OS 13 Compatibility Guide

Target Device: **iQOO Neo 6** (Qualcomm Snapdragon 870, vivo/iQOO)  
Target OS: **Android 13 / Funtouch OS 13**

## 1. Background Execution & Battery Restrictions

Funtouch OS 13 applies multi-layer background app termination beyond stock AOSP Doze. DroidShield's `FuntouchCompatibilityInspector` detects vivo/iQOO devices (`Build.MANUFACTURER` matching `vivo` or `iqoo`) and guides the owner through all required settings:

| Layer | Funtouch OS 13 Path | Purpose |
|---|---|---|
| Standard Battery Exemption | Settings > Apps > DroidShield > Battery > **Unrestricted** | Prevents Android 13 App Standby / Doze killing |
| Autostart | Settings > Apps > **Autostart** (or **iManager > App Manager > Autostart Manager**) | Allows `BOOT_COMPLETED` and FCM wakeups after reboot |
| High Background Power | Settings > Battery > **High background power consumption** > DroidShield **ON** | Prevents Funtouch OS background power killer from stopping `AntiTheftMonitorService` |
| Recent Apps Lock | Open Recents > Swipe down / tap menu on DroidShield > **Lock** | Keeps service alive when "Clear All" is tapped |
| Unused App Hibernation | App Info > **Pause app activity if unused** > **OFF** | Prevents Android 13 from revoking runtime permissions after inactivity |

## 2. Capability Matrix on iQOO Neo 6 (Non-Root / Non-Device-Owner)

| Feature | Status on Standard Install | Mechanism & Constraint |
|---|---|---|
| Owner auth & device registration | Supported | Firebase Auth + Firestore |
| Audible anti-theft alarm | Supported | Foreground service + `AudioAttributes.USAGE_ALARM` |
| Movement / motion alert | Supported while armed | `SensorManager` accelerometer + foreground service |
| Charger unplug / SIM change alert | Supported | Broadcast / Telephony state listeners |
| Failed lock-screen PIN attempts | Supported (with Device Admin) | `DeviceAdminReceiver` (`<watch-login />`) |
| Remote Lock (`LOCK_DEVICE`) | Supported (with Device Admin) | `DevicePolicyManager.lockNow()` |
| Location & history | Supported | `ACCESS_FINE_LOCATION` + `ACCESS_BACKGROUND_LOCATION` |
| Authorized camera evidence | Conditional | Requires `CAMERA` + foreground eligibility (Android 13 shows green camera dot; background FGS camera start is blocked by OS) |
| Shutdown menu blocking | **Unsupported without Device Owner / OEM integration** | `ACTION_SHUTDOWN` logs best-effort timestamp only; cannot cancel hardware power-off |
| Persistent survival across factory reset | **Unsupported without FRP / Device Owner** | System Factory Reset Protection (FRP) handles Google account lock |

## 3. Windows 11 ADB Setup for iQOO Neo 6

If `adb devices` shows an empty list on Windows 11 even when File Explorer sees internal storage:

1. On the iQOO Neo 6: **Settings > About phone > Software information** > tap **Build number** 7 times.
2. Open **Settings > System > Developer options** (or **System management > Developer options**).
3. Enable **USB debugging** (and optionally **USB debugging (Security settings)** for ADB permission grants).
4. Plug in via a data-capable USB cable and change USB preference from **Charging only** to **File Transfer / Android Auto**.
5. Accept the **Allow USB debugging?** RSA fingerprint prompt on the phone screen.
6. If Windows Device Manager shows an unknown `Android` / `ADB Interface` device with a yellow warning icon, install the official Google USB Driver or vivo USB Driver and run `adb kill-server` followed by `adb start-server` and `adb devices`.
