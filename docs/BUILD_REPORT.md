# Preview build report — November 30, 2026

- APK: `openbot-glasses-0.1.0-preview.apk`
- Package: `com.thegaultfamily.openbotglasses`
- Version: 0.1.0-preview (code 1)
- Minimum Android: 12 (API 31); target API 36; compile API 37
- Build: `assembleDebug`, `testDebugUnitTest`, `lintDebug` passed
- Android unit tests: 5 passed, 0 failures
- Host HTTP integration tests: 5 passed, 0 failures
- Lint: 0 errors, 16 warnings (style, version recommendations, and icon/SDK compatibility suggestions)
- APK signature: verified with Android SDK apksigner; debug signing
- SHA-256: `06615dd74294dce330755cbb9b44347747b08c0a37409191916ecc856fce690e`

Tests use a local mock OpenBot listener. They do not contact a real agent or execute a home-device command. No emulator or physical phone/glasses test was performed. Follow DEVICE_TESTS.md before relying on the preview.

VDK source reviewed: macedonga/visor-kit commit `489d5fc11f480fcfb2c8de5bff8916f33ba6462d`; compiled dependency: published kit 0.1.2.
