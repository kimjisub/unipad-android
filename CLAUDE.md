# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

UniPad is an Android rhythm game application that enables performance with physical launchpad controllers via USB MIDI. Users can create custom beatmaps using the "unipack" format and share them with the community.

**Key Concepts:**
- **UniPack**: Custom beatmap format containing sounds, LED animations, and autoplay sequences
- **Chain**: Performance sequences that can be switched during playback (similar to scenes/banks)
- **Runners**: Background processors for sound playback, LED animations, and autoplay sequences
- **Drivers**: Hardware abstraction layer for different Launchpad models (MK2, PRO, X, MK3, S, etc.)

## Build Commands

### Prerequisites (Windows)
```bash
# Set JAVA_HOME to Android Studio's bundled JDK
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
export PATH="$JAVA_HOME/bin:$PATH"
```

### Development Build
```bash
# Clean build
./gradlew clean

# Build debug APK
./gradlew assembleDebug

# Install debug APK to connected device
./gradlew installDebug

# Built APK location: app/build/outputs/apk/debug/app-debug.apk
```

### Release Build
```bash
# Build release APK (requires keystore.properties)
./gradlew assembleRelease
```

**Note:** Create `keystore.properties` in project root with dummy values for debug builds:
```properties
storeFile=dummy.jks
storePassword=dummy
keyAlias=dummy
keyPassword=dummy
```

### Gradle on a Shared Machine
When several builds run on one machine at once (agents or CI jobs in separate worktrees):
- Never run `./gradlew --stop`. It stops every Gradle daemon of this Gradle version on the machine, including daemons in the middle of other builds, which then fail as cancelled. To end your own build, stop its process or let your own timeout end it.
- Pass `--no-daemon`, and give all the tasks of one check to a single invocation, with `--continue` so one failing task does not hide the others' results:
  ```bash
  ./gradlew --no-daemon --continue assembleDebug lintDebug testDebugUnitTest
  ```
  Every invocation starts a new Java process: an up-to-date `:app:compileDebugKotlin` costs about 40 CPU seconds that way against about 6 in a reused daemon, so three separate calls pay that start three times. A kept daemon would avoid it but holds 0.7–1 GB of memory until its idle timeout (3 hours by default), which a busy shared machine cannot spare.

### Testing

#### Running Tests
```bash
# Run unit tests
./gradlew testDebugUnitTest

# Check the Android test worker's success/failure tracking for USB and wireless adb serials
./gradlew checkUtpDeviceTracking --no-daemon --console=plain

# Run UI tests (requires connected device/emulator)
./gradlew connectedDebugAndroidTest

# Run specific test class
./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.kimjisub.launchpad.AppLaunchTest

# Run one specific method; verify the report contains the intended checks
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.kimjisub.launchpad.AppLaunchTest#testAppLaunch

# Run several classes or methods; fails unless every selected test ran and passed
# (do not pass a comma-separated class=A,B to Gradle: only A runs, and the build still succeeds)
ANDROID_SERIAL=<serial> bash scripts/ci-connected-tests.sh \
  com.kimjisub.launchpad.AppLaunchTest com.kimjisub.launchpad.StoreTest#testStoreActivityNavigation

# Run all tests (unit + UI)
./gradlew testDebugUnitTest connectedDebugAndroidTest
```

#### Viewing Test Reports
After running tests, open the HTML reports in your browser:
- **Unit tests**: `app/build/reports/tests/testDebugUnitTest/index.html`
- **UI tests**: `app/build/reports/androidTests/connected/index.html`

Windows (PowerShell):
```powershell
# Open unit test report
Start-Process app/build/reports/tests/testDebugUnitTest/index.html

# Open UI test report
Start-Process app/build/reports/androidTests/connected/index.html
```

#### Test Structure
The expected instrumented test count is the number of `@Test` annotations in each module's
`src/androidTest` (`python3 scripts/check_connected_results.py --expected-only app design`).
See [the instrumented test inventory](app/src/androidTest/README.md) for the current
classes, individual scenarios, offline Store catalogue and complete-suite command.
Run both `:app:connectedDebugAndroidTest` and `:design:connectedDebugAndroidTest`;
verify discovery counts as well as zero failures and skips.

#### Multi-API Level Testing

The app builds with compileSdk/targetSdk 37 and minSdk 24. Gradle Managed Devices test across key API levels for compatibility.

**Configured Test Devices:**
- `pixel2Api29` - Android 10 (API 29) - Scoped Storage baseline (minSdk is 24)
- `pixel2Api33` - Android 13 (API 33) - Notification Runtime Permission
- `pixel2Api35` - Android 15 (API 35) - Highest Gradle Managed Device configured here (targetSdk is 37)

**Why These API Levels?**
- **API 29**: Scoped Storage introduced (minSdk is 24; no managed device is configured below 29)
- **API 33**: Notification runtime permission required
- **API 35**: Highest Gradle Managed Device configured here; targetSdk itself is 37, and no managed device is configured for 36 or 37 yet

The managed devices are not the only test targets: other API levels, including 24–28 and 37, are tested on emulators you create yourself (see [Manual AVD Creation](#manual-avd-creation-optional)) with `ANDROID_SERIAL=<serial> bash scripts/ci-connected-tests.sh`. Below API 30 some tests are filtered by `@SdkSuppress`, which fails the test count check. The base feature tests run on Android 12+ phones; below API 33, only the one platform-language skip listed in [the preflight instructions](app/src/androidTest/java/com/kimjisub/launchpad/basefeatures/README.md#version-specific-skips) are allowed. Pass the actual device SDK through `CONNECTED_TEST_DEVICE_API`; other skips still fail. For other suites on older devices, select the supported classes or methods from [the instrumented test inventory](app/src/androidTest/README.md).

**Running Multi-API Tests:**

```bash
# Test on a specific API level
./gradlew pixel2Api29DebugAndroidTest
./gradlew pixel2Api33DebugAndroidTest
./gradlew pixel2Api35DebugAndroidTest

# Test on all configured devices (3 devices, ~15-20 min)
./gradlew allApisDebugAndroidTest

# Test on the lowest and highest configured API levels only (29 and 35; fastest, ~8-12 min)
./gradlew minAndMaxDebugAndroidTest
```

**How Managed Devices Work:**
1. Gradle automatically downloads required system images (first run only)
2. Creates and starts virtual devices automatically
3. Installs the test APK
4. Runs all tests
5. Collects results and shuts down devices
6. Generates combined test reports

**Test Reports:**
- Individual device reports: `app/build/reports/androidTests/managedDevice/debug/<device-name>/`
- Combined report: `app/build/reports/androidTests/managedDevice/debug/allDevices/`

**First-Time Setup:**
On first run, Gradle will download system images for each API level. This may take 10-30 minutes depending on your connection. Subsequent runs will be much faster as system images are cached.

**Tips:**
- Use `allApisDebugAndroidTest` for comprehensive testing before releases
- Use `minAndMaxDebugAndroidTest` for faster CI/CD pipelines
- Use specific device tasks (e.g., `pixel2Api29DebugAndroidTest`) when debugging API-specific issues
- System images are cached in `$ANDROID_HOME/system-images/`

#### Manual AVD Creation (Optional)

If you prefer to manually create and manage emulators, you can use Android Studio's AVD Manager or command line tools. These AVDs can be used with `connectedAndroidTest`.

**Using Android Studio AVD Manager:**
1. Open Android Studio
2. Go to Tools → Device Manager
3. Click "Create Device"
4. Select a device (e.g., Pixel 2)
5. Select a system image (download if needed)
6. Configure AVD settings and click "Finish"
7. Start the emulator before running tests

**Using Command Line (avdmanager):**

```bash
# Set environment variable
export ANDROID_HOME="$LOCALAPPDATA/Android/Sdk"  # Windows
# export ANDROID_HOME="$HOME/Library/Android/sdk"  # macOS
# export ANDROID_HOME="$HOME/Android/Sdk"  # Linux

# List available system images
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --list | grep system-images

# Install system images (any API from 24, the app's minSdk, to 36 has an image in this form;
# API 37 images are named differently, e.g. "system-images;android-37.0;google_apis_ps16k;arm64-v8a";
# use arm64-v8a instead of x86_64 on Apple silicon)
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "system-images;android-29;google_apis;x86_64"
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "system-images;android-35;google_apis;x86_64"

# Create AVDs (use the same image name you installed above, e.g. arm64-v8a on Apple silicon)
"$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd \
  --name "Pixel_2_API_29" \
  --package "system-images;android-29;google_apis;x86_64" \
  --device "pixel_2"

"$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd \
  --name "Pixel_2_API_35" \
  --package "system-images;android-35;google_apis;x86_64" \
  --device "pixel_2"

# List created AVDs
"$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" list avd
```

**Starting and Using Manual AVDs:**

```bash
# Start emulator in background
"$ANDROID_HOME/emulator/emulator" -avd Pixel_2_API_29 -no-snapshot-load &

# Wait for device to boot (check with adb)
"$ANDROID_HOME/platform-tools/adb" wait-for-device

# Run tests on connected device
./gradlew connectedDebugAndroidTest

# Stop emulator
"$ANDROID_HOME/platform-tools/adb" -s emulator-5554 emu kill
```

**Comparison: Managed Devices vs Manual AVDs**

| Feature | Managed Devices | Manual AVDs |
|---------|----------------|-------------|
| Setup | Automatic | Manual |
| Creation | First run | Before first use |
| Management | Gradle handles it | You manage it |
| Multi-API testing | Built-in groups | Custom scripts needed |
| CI/CD friendly | Yes | Requires setup |
| Best for | Automated testing | Interactive debugging |

**Recommendation:** Use Managed Devices for automated testing and CI/CD. Use manual AVDs only when you need interactive debugging or specific emulator configurations.

### Linting & Code Quality
```bash
# Run Android lint (warnings fail the build in app and design; CI runs both)
./gradlew lintDebug :app:lintRelease

# Format Kotlin code (if ktlint is configured)
./gradlew ktlintFormat
```

## Architecture

### Core Components

#### 1. UniPack System (`app/src/main/java/com/kimjisub/launchpad/unipack/`)
- **UniPack.kt**: Abstract base class for beatmap packages
  - Manages sound tables (3D arrays: chain x X x Y)
  - Manages LED animation tables (3D arrays: chain x X x Y)
  - Implements circular queue for multi-mapped sounds/LEDs
  - Key methods: `Sound_get()`, `Sound_push()`, `led_get()`, `led_push()`
- **UniPackFolder.kt**: File-based UniPack implementation

#### 2. Runners (`app/src/main/java/com/kimjisub/launchpad/unipack/runner/`)
Execute unipack content during playback:
- **SoundRunner**: Manages audio playback using Android MediaPlayer pools
- **LedRunner**: Handles LED animation timing and rendering
- **AutoPlayRunner**: Executes pre-programmed sequences with guide overlays
- **ChainObserver**: Observable pattern for chain switching events

#### 3. MIDI Connection (`app/src/main/java/com/kimjisub/launchpad/midi/`)
- **MidiConnection.kt**: Singleton managing USB MIDI communication
  - Uses coroutines (Dispatchers.IO) for receiving MIDI signals
  - Handles device detection and driver selection by product ID
  - Implements listener pattern for controllers
- **Drivers** (`midi/driver/`): Hardware-specific implementations
  - LaunchpadMK2, LaunchpadPRO, LaunchpadX, LaunchpadMK3, LaunchpadS
  - MidiFighter, Matrix, MasterKeyboard (generic MIDI)
  - Each driver translates between pad coordinates and MIDI notes

#### 4. PlayActivity (`app/src/main/java/com/kimjisub/launchpad/activity/PlayActivity.kt`)
Main performance activity (1200+ lines):
- Initializes runners and MIDI controller
- Manages UI state (checkboxes for feedback, LED, autoplay, trace log, recording)
- Handles pad touches and converts to sound/LED events
- **ChannelManager**: Priority-based LED channel system (GUIDE > PRESSED > LED > CHAIN > UI)
- Implements recording functionality (generates command log)
- Manages volume control via launchpad side buttons

#### Pack Editor (`activity/PackEditActivity.kt`, `viewmodel/PackEditViewModel.kt`, `ui/compose/edit/`, `unipack/edit/`)
Opened with the pencil in the main screen's pack panel; edits the pack's size, sounds and their files, lights, autoplay and pack info.
- `unipack/PackLines.kt` reads one keySound or autoPlay line and turns autoPlay lines into elements. `UniPackFolder` and the editor share it, so change the format's meaning only there. `unipack/LedLines.kt` does the same for a keyLED file's name and lines.
- `unipack/edit/` holds the draft without Android: line-preserving documents, undo history, recorder and `PackEditSession.save`. Nothing reaches the pack folder before a save.
- `PackDraft.grid` is the one pack size; it comes from the draft's info. `PackDraft.withGrid` reads every document again for another one. Lines outside it stay in their files.
- `PackSounds` is the draft's sound folder. A `SoundContent` keeps a sound's bytes reachable after a save took its file away, so undo reaches past saves.
- Change single autoplay steps through `DraftReading.changeSteps`: it keeps every other step on its chain and counts those whose sound still changes.
- Lights: `LedDocument` is one keyLED file as frames, `PackLights` the files of every pad, and `LightFolder` turns a draft into file names (order and repeats live in the names) and checks them after a save. Only names are read when a pack opens; a file is read when its pad is chosen. `viewmodel/PackEditLights.kt` holds the tab's state.
- `PackFilesTransaction` replaces and deletes all changed files together through a journal in the pack's `.unipad-edit` folder; `UniPackFolder.checkFile` undoes a save the app was closed in the middle of. Never write pack files past it.
- `PackEditLayout` places the screen's parts in dp as a pure function; every supported window is in `PackEditLayoutTest`.

#### 5. Database Layer (`app/src/main/java/com/kimjisub/launchpad/db/`)
- **AppDatabase.kt**: Room database ("UniPad.db")
- **Unipack** entity: Stores metadata, open count, last opened date
- **UnipackRepository**: Repository pattern for database operations
- Uses Koin for dependency injection

#### 6. Managers (`app/src/main/java/com/kimjisub/launchpad/manager/`)
- **PreferenceManager**: Wraps SharedPreferences for app settings
- **WorkspaceManager**: Manages unipack file storage locations
- **FileManager**: Utility for file operations
- **ChannelManager**: Multi-channel LED priority system
- **ColorManager**: Color conversion for LED values
- **ThemeResources**: Dynamic theme/skin loading from external packages

### Application Flow

1. **BaseApplication.kt**: Initializes Koin DI, Firebase, notification channels, logger
2. **SplashActivity**: Entry point, handles permissions and initial setup
3. **MainActivity**: Main hub for browsing/selecting unipacks
   - MainListFragment: RecyclerView of installed unipacks
   - MainTotalPanelFragment/MainPackPanelFragment: Detail panels
4. **PlayActivity**: Performance mode (loads unipack → starts runners → MIDI loop)
5. **FBStoreActivity**: Browse/download community unipacks from Firebase

### Data Structures

**Sound/LED Tables:**
```plaintext
// 3D arrays indexed by [chain][x][y]
soundTable: Array<Array<Array<ArrayList<Sound>?>>>
ledAnimationTable: Array<Array<Array<ArrayList<LedAnimation>?>>>

// Each cell contains ArrayList for multi-mapping support
// Circular queue: Sound_push() rotates, Sound_get() retrieves current
```

**Channel Priority (ChannelManager):**
```
GUIDE (autoplay hints) > PRESSED (user touch) > LED (animation) > CHAIN (selected) > UI (watermark)
```

## Development Notes

### Build Configuration (Full Modernization 2025-2026)
The project was fully modernized with the following changes:

1. **Gradle 8.0 → 9.7.1** (2026-09: 9.3.1 → 9.7.1)
2. **AGP 8.2.2 → 9.5.3**: Built-in Kotlin support; compileSdk/targetSdk 37, minSdk 24, NDK 29.0.14206865. The bundled UTP worker correctly tracks wireless adb serials containing colons.
3. **Kotlin 1.9.0-Beta → 2.4.10**: Unified Kotlin version; `kotlin-android` plugin removed (AGP 9.0 built-in)
4. **KSP 2.1.21-2.0.1 → 2.3.11**: New standalone versioning (no longer tied to Kotlin version)
5. **Java target 1.8 → 21**: sourceCompatibility, targetCompatibility, and jvmTarget all set to 21 (JDK toolchain 21)
6. **JCenter removed**: All repositories migrated to google(), mavenCentral(), and JitPack
7. **JCenter library replacements**:
   - `com.polyak:icon-switch:1.0.0` → Removed; `android.enableJetifier=true` was dropped at the same time
   - `com.azoft.carousellayoutmanager:carousel` → `com.mig35:carousellayoutmanager:1.4.6` (mavenCentral)
   - `gun0912.ted:tedpermission` → Removed, replaced with AndroidX Activity Result API
   - `cn.aigestudio.wheelpicker:WheelPicker` → Removed (unused)
   - `com.amitshekhar.android:debug-db` → Commented out (JCenter only)
8. **Deprecated API replacements**:
   - AsyncTask → Coroutines (MidiConnection.kt)
   - Handler() → Handler(Looper.getMainLooper())
   - ProgressDialog → AlertDialog + ProgressBar
   - Environment.getExternalStorageDirectory() → context.getExternalFilesDir(null)
   - TedPermission → AndroidX ActivityResultContracts.RequestMultiplePermissions()
9. **Firebase**: Uses BOM 34.10.0 (no individual version numbers on Firebase deps)
10. **Scoped Storage**: requestLegacyExternalStorage removed, storage permissions have maxSdkVersion=32
11. **AGP 9.0 migration**: `kotlin-gradle-plugin` classpath removed, `managedDevices.devices` → `localDevices`, `nonTransitiveRClass`/`nonFinalResIds` set to true, `--add-opens` JVM args removed

### Known Issues
- **NullSafeMutableLiveData lint**: Disabled due to Kotlin 2.x incompatibility with lifecycle-lint
- **OSS Licenses plugin**: `OssLicensesCleanUp` tasks disabled via workaround due to Gradle 9.x task dependency validation incompatibility

### ProGuard Configuration
Release builds use multiple ProGuard configs:
- `proguard-common.pro`: General rules
- `proguard-firebase.pro`: Firebase-specific keeps
- `proguard-okhttp3.pro`: OkHttp/networking rules
- `proguard-retrofit2.pro`: Retrofit API rules

### Dependencies
- **Kotlin 2.4.10** with coroutines 1.11.0 and serialization 1.11.0
- **KSP 2.3.11**: Annotation processing for Room (standalone versioning)
- **AndroidX**: AppCompat 1.8.0, ConstraintLayout 2.2.2, Core-KTX 1.19.1, Lifecycle 2.11.0, Activity-Compose 1.13.0, Room 2.8.5
- **Koin 4.2.2**: Dependency injection
- **Firebase BOM 34.18.0**: Firestore, Realtime Database, Messaging, Analytics, Crashlytics, Performance, Remote Config
- **Compose BOM 2026.08.00**: Material3, UI, Runtime
- **Retrofit 3.0.0** + OkHttp 5.5.1: API networking (logging interceptor stays at HEADERS, see BaseApiService)
- **Material 1.14.0**: Material Design components
- **Splitties 3.0.0**: Android utilities
- **zip4j 2.11.6**: UniPack archive handling
- **Oboe 1.10.0**: low-latency audio (`app/src/main/cpp`), play-services-oss-licenses 17.5.2 (needs minSdk 24)

### Key Files
- `app/build.gradle`: Build configuration, requires `keystore.properties` for release
- `build.gradle`: Project-level config with dependency versions
- Design module (`design/`): Custom views (PadView, ChainView) with LED rendering

### MIDI Implementation
- USB MIDI via Android USB Host API
- 4-byte MIDI messages: [cmd, sig, note, velocity]
- Device detection by USB product ID
- Bulk transfer with 1000ms timeout
- LED velocity values: 0-127 (driver-specific color mapping)

### UniPack Format
UniPacks are ZIP archives containing:
- `info.json`: Metadata (title, producer, pad size, chain count)
- `sound/`: Audio files organized by chain/position
- `led/`: LED animation definitions
- `autoplay/`: Autoplay sequence data

### Theme ZIP Format
The public theme guide is <https://unipad.io/docs/theme> (English and Korean), kept in the
[unipad.io repository](https://github.com/kimjisub/unipad.io) under `content/docs/{en,ko}/theme.mdx`;
the in-app "create theme" button opens it. When a change alters which files a theme ZIP may
contain or how the app reads them (`ZipThemeImporter`, `ZipThemeResources`, `ThemeAdapter`, the
play screen's use of theme images), update both language versions of that page in the same week.
`docs/THEME_CREATION_GUIDE.md` only points to it.
