# vireo

Vireo is an Android-native terminal and development environment. Its Android-first scope excludes bundling Termux or a Linux distribution.

**Status** · Pre-alpha. The app runs Android's own shell through a native PTY and libghostty-vt on ARM64 Android 12 and newer. Current features:

- Local shell tabs and split panes, with layouts adapted for phones, tablets and foldables
- Android's keyboard with a terminal key row, or Vireo's own keyboard
- Light, dark and Material You themes, plus terminal color schemes, fonts and cursor shapes
- Background sessions with a notification, and restore of tab names and folders
- Project workspaces, a file browser, and password-based SSH sessions with host-key checks

There are no accounts and no telemetry. See [BUILDING.md](BUILDING.md) to build, test and use the app.

**License** · GNU General Public License v3.0 only (`GPL-3.0-only`). See [LICENSE](LICENSE).
