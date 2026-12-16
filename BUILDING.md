# Build and test Vireo

Vireo runs on ARM64 Android 12 and newer and targets Android 16 (API 36). Tap a terminal to show the keyboard. By default this is Android's own keyboard with a row of terminal keys above it. Vireo's keyboard is an alternative, with Shift, symbols, long-press alternates, and one-shot Ctrl and Alt. Switch between them with **Use Vireo keyboard** and **Use system keyboard** in terminal options, or set the default in **Settings › Keyboard**. **Accessory keys** lets you choose which shortcuts appear. Vireo remembers the keyboard choice and shortcuts. Swipe down over the terminal to read earlier output. Enter `exit` to close the shell, then tap **Restart** to open a fresh one. The local shell runs as the ordinary app UID and starts in Vireo's private files directory. Local sessions start Bash 5.3, which Vireo ships through Loam. Enter `sh` for Android's own shell and `exit` to return, or `bash` to start Bash from Android's shell. **Settings › Terminal › Shell** chooses which one new sessions start. Bash keeps history in `~/.config/vireo/bash_history` and Android's shell in `~/.config/vireo/history`. Both read Vireo's managed startup files in `~/.config/vireo` and then your own `~/.bashrc` or `~/.shrc`. Sessions run with `LANG=C.UTF-8`, `TMPDIR` set to the app's cache directory and `SSL_CERT_FILE` set to Loam's certificate bundle.

On first launch, an optional welcome dialog asks which keyboard to use and whether to keep sessions running in the background. **Skip** keeps the defaults. Both choices can be changed later in Settings.

## Toolchain

- macOS or x86-64 Linux with JDK 17 and Android command-line tools
- Android SDK platform 37.0, Build Tools 36.0.0 and NDK 29.0.14206865
- Rust 1.100.1 with the `aarch64-linux-android` target
- Zig 0.17.1 on `PATH`, or set `ZIG` to the executable
- The Gradle wrapper downloads and verifies Gradle 9.5.0

With the Android SDK configured in `ANDROID_HOME`, run from the repository root.

```sh
sdkmanager "platforms;android-37.0" "build-tools;36.0.0" "ndk;29.0.14206865"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/29.0.14206865"
rustup toolchain install 1.100.1 --profile minimal --target aarch64-linux-android
export RUSTUP_TOOLCHAIN=1.100.1
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
```

To include Bash and the optional tools, build Loam's tools from a [Loam](https://github.com/Blacklarch/loam) checkout and point `LOAM_TOOLS` (or the Gradle property `vireo.loamTools`) at the staged directory. Loam's README lists the source archives to download into `../loam-package-sources`. Without `LOAM_TOOLS`, the build works, but local sessions use Android's shell, the Shell setting is unavailable and Settings › Tools offers nothing.

```sh
(cd ../loam && sh tools/build-android-extra-tools.sh ../loam-package-sources \
    && sh tools/build-android-terminal-tools.sh ../loam-package-sources \
    && sh tools/stage-vireo-tools.sh target/vireo-tools ../loam-package-sources)
export LOAM_TOOLS="$PWD/../loam/target/vireo-tools"
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
```

Gradle copies the staged `libloam_*.so` files into the APK as native libraries and packages them uncompressed, so Android extracts them as executables at install time. On first use, Vireo runs Loam to link them into `no_backup/loam/bin`. Android moves the app's files on every update, so Vireo relinks the tools in each new process.

The app APK is at `app/build/outputs/apk/debug/vireo-arm64-debug-<commit>.apk`, named after the short commit hash, with `-dirty` added when the working tree has uncommitted changes. The native build verifies the official libghostty-vt source and dependency archives, builds the ARM64 Android target, and links its static library into `libvireo.so`. The pin is [vt-1.0.2 at 573c4a2](https://github.com/ghostty-org/ghostty/commit/573c4a21e02311ae87844af26b6a7a179f82858e). For an offline build, point `GHOSTTY_DOWNLOADS` at a directory containing both official archives under their original names. Gradle and Cargo also need their cached dependencies.

## Optional tools

**Settings › Tools** installs these tools into Vireo: curl 8.23.0, Fastfetch 2.54.0, Git 2.54.0 (with HTTPS remotes), less 710, Neovim 0.11.6 and the OpenSSH 10.6p2 client (ssh, scp, sftp, ssh-keygen, ssh-agent and ssh-add). Each tool is a feature split of Vireo itself, so Android extracts its executables next to Bash, and Loam links them into the same `bin` directory. Installed tools work at once in sessions that are already open. A split can also carry data files under `share/`, which Vireo unpacks into its private storage, and environment variables pointing at them: Neovim's split carries its runtime and sets `VIMRUNTIME`, and Git's carries its templates for new repositories and sets `GIT_TEMPLATE_DIR`. Those variables reach sessions opened after the install, so the Tools page tells you to use a new tab for those tools. Android runs no code from app data, so Neovim's tree-sitter parsers ship next to the executables, and Vireo links them into the unpacked runtime on every start.

For each directory under `LOAM_TOOLS/splits`, Gradle builds `app/build/outputs/loam-splits/<variant>/vireo-arm64-<version>-<name>.apk`. It gives the split the app's package name and versionCode and signs it with the app's own key (the debug key, or the release key described below), because Android installs only splits that match. Gradle then writes a catalog into the APK's assets: each split's download URL, size and SHA-256, plus its license notices, which **About Vireo** also lists. Vireo downloads a split only when the user taps **Install**. It checks the size and SHA-256 against the catalog before handing the file to Android's package installer.

Downloads come from the GitHub release for the app's version, `https://github.com/Blacklarch/vireo/releases/download/v<version>/`. Every release that ships the APK must also publish its signed split APKs there under the same names. A split only fits the build it was made with. To test against another server, set `LOAM_SPLITS_URL` (or `vireo.loamSplitsUrl`) to a URL ending in `/`. Debug builds allow plain HTTP to `10.0.2.2` and `localhost` only, so an emulator can fetch from a server on the build machine:

```sh
LOAM_SPLITS_URL=http://10.0.2.2:8765/ ./gradlew :app:assembleDebug
(cd app/build/outputs/loam-splits/debug && python3 -m http.server 8765 --bind 127.0.0.1)
```

How it behaves:

- Android asks the user to let Vireo install apps once, and to confirm every install and removal.
- On Android 14 and newer, installing a tool keeps Vireo and its sessions running. Removing a tool, and every change on Android 12 and 13, restarts Vireo.
- Installing a Vireo update with only the base APK drops installed tools. Vireo remembers what the user installed and asks them to install it again.
- If Google Play Protect stops an install, Vireo shows that and does not work around it.

Verified on ARM64 Android 12 and 16 emulators: granting the permission, installing less and OpenSSH, running them in an open Bash session (less paging and quitting, `ssh -V`, `ssh-keygen`, `scp`), cancelling and confirming removal, and the notice after a base-only update. Play Protect was off for most of these runs. On Android 12 with Play Protect's original settings, the first install showed Play Protect's "App scan recommended" dialog. Choosing **Don't install app** reached Vireo as a cancelled install. Vireo now reports that as a Play Protect stop, but that message has not been seen on a device yet. A second attempt installed with no Play Protect dialog. Behaviour on a phone signed in to Google is not tested.

All six tools were then verified on the same emulators, with Play Protect off for the run and restored afterwards: Neovim and Git installed from Settings › Tools (on Android 12 that restarts Vireo, which unpacked Neovim's runtime and linked its parsers on the next start), the others with adb. In a Bash session, curl fetched `https://github.com`, Git cloned a public repository over HTTPS and created a repository and a commit without template warnings, Fastfetch identified Android, `ssh -V` and less ran, and Neovim opened, edited and saved a Lua file, loaded the Lua tree-sitter parser and showed help with tree-sitter highlighting.

Known issue: on Android, Neovim crashed (SIGSEGV in `msg_puts_len`, from `do_dialog`) when a command was typed at the "-- More --" prompt of its swap-file warning, the dialog shown after an earlier Neovim session was killed. Answering the dialog, or pressing space first, works. The same keys did not crash Neovim 0.11.6 on macOS. The cause is not known yet.

## Release builds

```sh
./gradlew :app:assembleRelease
```

The release build is minified and resource-shrunk with R8, using the rules in `app/proguard-rules.pro`. Without signing settings, Gradle writes an unsigned APK to `app/build/outputs/apk/release/vireo-arm64-<version>-unsigned.apk`, which is what CI builds.

To sign releases, create a key once and keep it outside the repository, with a backup. Every future update must be signed with the same key.

```sh
keytool -genkeypair -keystore ~/vireo-release.jks -alias vireo -keyalg RSA -keysize 4096 -validity 10000
```

Gradle reads the signing settings from the `VIREO_SIGNING_STORE_FILE`, `VIREO_SIGNING_STORE_PASSWORD`, `VIREO_SIGNING_KEY_ALIAS` and `VIREO_SIGNING_KEY_PASSWORD` environment variables, or from the matching `vireo.signing.storeFile`, `storePassword`, `keyAlias` and `keyPassword` Gradle properties. Keep the passwords out of plain-text files. On macOS, store them once in the login Keychain and read them for each build:

```sh
security add-generic-password -a "$USER" -s vireo-signing -w
export VIREO_SIGNING_STORE_FILE=~/vireo-release.jks
export VIREO_SIGNING_KEY_ALIAS=vireo
export VIREO_SIGNING_STORE_PASSWORD="$(security find-generic-password -a "$USER" -s vireo-signing -w)"
export VIREO_SIGNING_KEY_PASSWORD="$VIREO_SIGNING_STORE_PASSWORD"
./gradlew :app:assembleRelease
```

Gradle signs the optional tool splits with the same key. With these set, `assembleRelease` writes a signed `app/build/outputs/apk/release/vireo-arm64-<version>.apk`, for example `vireo-arm64-0.1.0.apk`. Key files (`*.jks`, `*.keystore`) are ignored by git. Debug builds add `-dev` to the version name.

## Device smoke tests

Connect an ARM64 Android phone with USB debugging, or boot an ARM64 emulator, and run:

```sh
./gradlew :app:connectedDebugAndroidTest
```

The tests mark the welcome dialog as seen before launching the app. The smoke suite checks the round trip through both Android's shell and Bash (when the build includes it), the shell UID, PTY resize, VT color and graphemes, a VT reply round trip, Ctrl+C, process cleanup, Android input delivery and a Canvas pixel from shell output. CI assembles the debug, instrumentation and unsigned release APKs, runs lint, and checks 16 KB zip alignment. The device suite requires an Android target.

## Sessions and panes

On a phone, tap the session pill to switch between running shells or manage them. The **New session** button opens a new shell in the focused pane. Wider windows show session tabs and a navigation rail. The rail starts icon-only and can show labels when enough space is available.

Every new window opens with one pane. On wide windows, **Split pane** opens a second shell. Choose **Stack panes** or **Place panes side by side** from terminal options when both arrangements fit. Drag the handle to resize the panes, or focus it and use the arrow keys. **Maximize pane** temporarily shows the focused shell, and **Restore split** brings back the saved divider position. **Single pane** removes the split and keeps both sessions available as tabs.

Tap a pane or select its tab to direct keyboard and accessory input to it. Shrinking the window shows the focused pane. Widening restores an open split. On a separating fold, the hinge sets the divider position so both shells stay within their panels.

The smoke suite covers live phone sessions, keyboard switching, terminal input, and hinge geometry. On a dedicated ARM64 emulator, the opt-in adaptive UI test also checks both divider directions, maximize and restore, vertical and horizontal hinges, and a wide-to-compact resize. It restores the emulator's prior display overrides.

```sh
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.verifyAdaptiveResize=true
```

Navigation, Settings pages, and folder changes use short transitions. The in-app keyboard and pane changes animate the rendered layer while the terminal receives the final viewport size immediately. Android’s animator scale controls the motion.

Current rendering covers the visible grid, resolved colors, common text attributes and cursor shape. Advanced decorations are future work.

## Accessibility

With TalkBack on, each terminal row is a separate line that you can reach by swiping or touch exploration. The pane itself keeps its "Terminal screen" label. When output settles in the focused pane, the new lines are announced politely. The line being typed and the prompt are left out because the keyboard already speaks them. Settings, menus and dialogs follow the system font size. The keyboards follow it up to 130%, because larger labels would overlap inside fixed-size keys. The terminal text size is set separately under **Settings › Terminal**. Phone shortcut keys have 48 dp touch targets.

The row nodes and announcement region were checked in the accessibility tree on an Android 16 emulator with TalkBack enabled. Spoken output has not been checked on a device with audio.

## Performance

Each session thread sleeps in the kernel until the shell writes output, you type, or the pane is resized or restyled. It reads output as soon as it arrives and builds at most one frame every 16 ms. While Vireo is in the background, sessions keep reading output but skip building frames until a window is visible again. Text with the same style is drawn in runs, and neighbouring cells with the same background share one rectangle.

On the Android 16 emulator, compared with the previous build:

| Measurement | Before | After |
|---|---|---|
| `seq 1 100000` run time | 693 ms | 32 ms |
| Idle app CPU, foreground (ticks per 20 s) | 44 | 1 |
| Idle app CPU, background (ticks per 20 s) | 51 | 4 |
| Median UI-thread draw time, sustained output | 3.4 ms | 2.8 ms |

These are single emulator runs, not device measurements.


## Selection and clipboard

Long-press terminal output to select a word, then drag either handle and tap **Copy**. Selection covers the visible grid, including history you have already scrolled to. Soft wraps are joined and printed line breaks are kept. Tap the terminal to clear the selection.

Choose **Paste** in terminal options to paste into the focused shell. On a physical keyboard, use **Ctrl+Shift+C** and **Ctrl+Shift+V**, or **Ctrl+Insert** and **Shift+Insert**. Plain **Ctrl+C** still interrupts the shell. Paste uses libghostty’s current terminal mode, including bracketed paste, and asks for confirmation when the text could execute commands immediately.

## Settings

Open **Settings** from the phone navigation menu or the tablet and foldable rail. Use the search field to find a setting by name.

- **Appearance** chooses a light, dark, system-following, near-black OLED, or pure-black AMOLED theme. **Material You colors** uses wallpaper colors with the light, dark, and system-following themes. Dark lavender is the default.
- **Terminal** sets the font size from 10 to 26 sp and updates the terminal grid and shell dimensions. It also chooses the shell for new sessions (Bash or Android's shell), the color scheme, a font and the cursor shape (block, bar or underline). **Match app theme** follows the app's light or dark colors. Vireo dark, Vireo light, Solarized dark and Solarized light are fixed schemes. **Import font** copies a monospace `.ttf` or `.otf` file into Vireo's private storage. Vireo rejects proportional fonts and files over 32 MB.
- **Keyboard** sets the keyboard that opens when you tap the terminal. Quick switches in the terminal change the keyboard for the current app session.
- **Sessions** controls background sessions and tab restore, described below.
- **Tools** installs and removes optional tools, described under Optional tools above.
- **About Vireo** shows the version, the GPL-3.0 notice, a link to the source code and the license of every component in the APK.

**Shortcut keys** controls the accessory row above either keyboard. The Ctrl and Alt modifiers are specific to Vireo's keyboard. You can also open these controls directly through **Accessory keys** in terminal options. All settings survive app restarts.

## Background sessions and restore

With **Keep sessions running** on, leaving Vireo with Home or Back keeps the shells running. A low-priority notification shows how many sessions are open while Vireo is in the background. Tap it to return, or choose **Exit** to end every session. On Android 13 and newer, Vireo asks for notification permission. Without it the notification is hidden, but the service still runs. **Exit Vireo** in terminal options also ends all sessions and closes the app. With the setting off, Back ends the sessions as before.

**Restore tabs** saves tab names, the pane layout, local working folders and SSH profile references. After Android stops Vireo, local tabs start fresh shells and SSH tabs reopen disconnected. Tap **Reconnect SSH** on a restored tab to connect in the same pane. Running programs, scrollback and environment variables last for the current process. Android can still stop a background service when memory is low.

## Workspaces

Open **Workspaces** from the phone navigation menu or the wide-window rail. Use **New workspace** to give the project a name and a starting folder. Enter `~/` for Vireo’s private home or an absolute path the app can access. The project form can create missing folders inside Vireo’s home. Android’s normal app directory permissions apply.

New tabs and split panes start in the project folder and keep Vireo’s private directory as `$HOME`. Editing the folder changes where new and restarted shells begin. Switching between projects in the same app run keeps their shells alive. The scratch terminal remains available from the Workspaces toolbar.

Vireo automatically saves each project’s tab names and order, focused tab, split direction, pane positions and divider sizes. Reopen the project after relaunch to start fresh shells in that layout. Shell processes, scrollback and environment variables live for the duration of the app process.

## Files

Open a workspace, then choose **Files** from the phone menu or the tablet and foldable rail. The file list starts at the workspace’s starting folder. Use the path bar or Back to move up, and the search button to filter the current folder. **File options** includes refresh and hidden files.

Tap **Open terminal here** to start a new tab in the displayed directory, or choose it from a folder’s row menu to open that directory directly. The project remembers the starting directory of each such tab when restoring its layout. Within the scratch terminal, Files starts in Vireo’s private home. Browsing stays inside the workspace and follows Android’s normal filesystem permissions.

## SSH connections

Open **Connections** in the phone menu or the wide-window rail and save a hostname, port, username and display name. Tap a profile and enter its password, or select **Use private key** and choose a key file. Enter the key passphrase if the file is encrypted. Vireo asks you to verify the server’s SHA-256 fingerprint on the first connection. A changed key blocks the connection. After verifying a planned key rotation, use **Forget saved host key** in the profile editor to start verification again.

Profiles and trusted host keys are stored locally. Passwords, imported key contents and passphrases are held in memory for the connection attempt. Vireo asks for credentials again when you reconnect. Saved workspace layouts include disconnected SSH tabs so you can reconnect without rebuilding the layout.

For the opt-in SSH instrumentation test, start the loopback fixture on the emulator host using Python with Paramiko installed.

```sh
python3 tools/ssh_fixture.py --port 22220 --password VireoFixture32
```

In a second terminal, run on an Android emulator with the host fixture available at `10.0.2.2`.

```sh
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.sshFixturePort=22220 \
  -Pandroid.testInstrumentationRunnerArguments.sshFixturePassword=VireoFixture32
```

For private-key coverage, generate a throwaway encrypted key and pass its public half to the fixture with
`--authorized-key`. Stage the private half on the emulator, then add the runner arguments
`sshFixtureKeyPath` and `sshFixtureKeyPassphrase`. The test verifies key authentication, clears the
in-memory credentials, and reconnects a restored tab.

## Privacy

Vireo has no accounts, analytics, crash reporting or other network traffic of its own. The only connections it makes are the SSH connections you open and, when you install a tool from Settings › Tools, the download of that tool. Commands you run in a terminal make their own connections. Its own code writes nothing to the system log. Shell history, SSH profiles, trusted host keys, workspaces and settings stay in Vireo's private storage, and its data extraction rules exclude all of it from cloud backup and device-to-device transfer. SSH passwords, private keys and passphrases are never saved by Vireo. The terminal asks the keyboard not to learn or suggest from what you type.

## Licensing

Original Vireo code is GPL-3.0-only. The APK includes the project license and every upstream license notice in `assets/licenses`, and **Settings › About Vireo** shows them. AndroidX, Jetpack Compose and Kotlin are Apache-2.0. The Solarized color schemes use Ethan Schoonover's MIT-licensed palette. Loam is GPL-3.0-only. GNU Bash 5.3, with its bundled Readline, is GPL-3.0-or-later, and the ncurses library linked into it uses the X11 license. libghostty-vt is MIT-licensed and retains its upstream copyright and license. Vireo uses [JSch 2.28.4](https://github.com/mwiede/jsch/releases/tag/jsch-2.28.4) for SSH and includes its upstream BSD and ISC notices.
