# Android TV Remote (Wi-Fi + Bluetooth HID)

A native Kotlin + Jetpack Compose Android TV remote app supporting:
1. **Wi-Fi (Android TV Remote Protocol v2)** — mDNS auto-discovery (`_androidtvremote2._tcp.`), manual IP entry, 6-digit TLS pairing, D-pad/media/volume keys, and text keyboard input.
2. **Bluetooth HID Remote** — Uses Android's `BluetoothHidDevice` API (Android 9+) to act as a standard Bluetooth keyboard & media remote with no companion app required on the TV.

## Build the APK automatically on GitHub (no Android Studio required)
1. Create a new repository on [GitHub](https://github.com/new).
2. Upload all files from this folder to the repository (or push via Git).
3. Open the **Actions** tab in your GitHub repository.
4. Click **Build Android APK** → **Run workflow** (or it runs automatically on push).
5. Once finished, download **AndroidTVRemote-debug-apk** from the **Artifacts** section and install `app-debug.apk` on your phone.

## Build locally in Android Studio
Open this folder in **Android Studio**, let Gradle sync, and click **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
