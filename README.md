# Vireo

Vireo is an Android terminal for local shells, project workspaces, and SSH. It runs Bash or Android's own shell with ordinary app permissions and adapts to phones, tablets, and foldables.

**Pre-alpha** · ARM64 · Android 12 or newer

<img src="docs/images/vireo-phone.png" alt="Vireo on a phone with its rounded terminal, dark lavender theme, and shortcut row" width="300">

## What you can do

- **Run local shells.** Open multiple tabs or keep shells running in the background with a notification. Wide screens start with one pane. Open a second pane when you need it, then resize, stack, or maximize it.
- **Use the keyboard you prefer.** Choose Android's keyboard or Vireo's custom keyboard. Pick the shortcut keys you want above it, use a physical keyboard, or long-press terminal output to select and copy it.
- **Work in projects.** Give a workspace a starting folder, browse it from Files, and open a terminal in any folder Vireo can access. Vireo saves tabs, starting folders, and pane layouts.
- **Add tools.** Install Git, Neovim, curl, the OpenSSH client, less and Fastfetch from Settings › Tools. They download only when you ask, and Android confirms each install.
- **Connect over SSH.** Save hosts and sign in with a password or a private key. Vireo asks you to verify the server fingerprint and can restore disconnected SSH tabs for reconnection.
- **Set up your terminal.** Choose dark lavender, light, system, OLED, or AMOLED. Adjust the terminal palette, font, size, and cursor independently.

Vireo stores settings and connection profiles on the device and has no accounts or telemetry. SSH credentials are entered for each connection. Restoring a layout starts fresh local shells and restores SSH tabs for manual reconnection.

## Build and try it

1. Set up the Android SDK, NDK, JDK, Rust, and Zig using [the build guide](BUILDING.md).
2. Run `./gradlew :app:assembleDebug` from the repository root. Find the ARM64 APK under `app/build/outputs/apk/debug/`.
3. Install the APK on an ARM64 Android device. Tap the terminal to open the keyboard. Open the navigation menu or wide-screen rail for Workspaces, Files, Connections, and Settings.

The [build guide](BUILDING.md) also covers release builds, the emulator test suite, and keyboard shortcuts.

## How it works

Kotlin and Jetpack Compose handle the Android interface. A Rust PTY manager connects the shell to the app through JNI, libghostty-vt tracks terminal state, and an Android Canvas renders the terminal grid.

Local sessions run Bash 5.3, shipped and kept linked by [Loam](https://github.com/Blacklarch/loam), with Android's shell one `sh` away. Optional tools such as Git, Neovim and OpenSSH install through Settings › Tools as feature splits of Vireo. More tools, and optional Debian and Alpine environments, are future work.

## License

Vireo's original code is licensed under the [GNU General Public License v3.0 only](LICENSE). See [Licensing in the build guide](BUILDING.md#licensing) for upstream components and notices.
