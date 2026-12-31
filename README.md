# DuplicateFinder

Offline Android application to find duplicate and low-value images in the device gallery and remove them safely.

## Features

- **Exact Duplicate Detection** - Finds identical images using MD5 hash comparison
- **Similar Image Detection** - Finds visually similar images using perceptual hashing (pHash)
- **Duplicate Quality Hints** - Shows a higher/lower quality hint for the unambiguous extremes of a similar group: more pixels win when sharpness, detail and compression are equivalent or better and the aspect ratio matches; file size is ignored. No hint for exact copies, ties, visible deterioration, conflicts, intermediate versions or missing data; byte-identical copies share the hint
- **Quality Review** - Scores image quality (sharpness, detail density, blockiness) and lets you batch-send low-quality photos to trash
- **Resolution Review** - Lists images by megapixel range for manual review
- **Watermark Review** - Detects visible overlays on-device and hands edits off to Samsung Gallery
- **Smart Grouping** - Groups duplicates with similarity scores
- **Visual Comparison** - Thumbnails with folder, resolution and size that always fit the list height, plus a full-screen preview sized to each photo that keeps the selection
- **Trash System** - Deleted images go to trash and are kept for a configurable period (30 days by default)
- **Filters** - Choose folders to scan and filter results by match type
- **Space Savings** - Shows potential storage savings for each duplicate group
- **Dark Mode** - Optional dark theme
- **Privacy First** - 100% offline, no data leaves your device

## Tech Stack

| Component | Technology |
|-----------|------------|
| Language | Kotlin 2.4 |
| UI | Jetpack Compose + Material 3 |
| Architecture | Clean Architecture + MVVM |
| DI | Hilt |
| Database | Room |
| Preferences | DataStore |
| Images | Coil |
| Animations | Lottie |
| Overlay detection | ONNX Runtime |
| Async | Coroutines + Flow |
| Background | WorkManager |

## Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                    PRESENTATION LAYER                        │
│         Screens (Compose) → ViewModels → UI States          │
└─────────────────────────────────────────────────────────────┘
                              │
                              ▼
┌─────────────────────────────────────────────────────────────┐
│                      DOMAIN LAYER                            │
│            Use Cases → Models → Repository Interfaces        │
└─────────────────────────────────────────────────────────────┘
                              │
                              ▼
┌─────────────────────────────────────────────────────────────┐
│                       DATA LAYER                             │
│          Repositories → Room DB → MediaStore                 │
└─────────────────────────────────────────────────────────────┘
```

## Project Structure

```
app/src/main/java/com/duplicatefinder/
├── di/                     # Hilt modules
├── data/
│   ├── local/
│   │   ├── db/             # Room database, DAOs, entities
│   │   └── datastore/      # User preferences
│   ├── media/              # MediaStore data source
│   └── repository/         # Repository implementations
├── domain/
│   ├── model/              # Domain models
│   ├── repository/         # Repository interfaces
│   └── usecase/            # Business logic
├── presentation/
│   ├── navigation/         # Navigation graph
│   ├── screens/            # UI screens with ViewModels
│   ├── components/         # Reusable UI components
│   └── theme/              # Material 3 theming
├── util/
│   ├── hash/               # MD5 and pHash calculators
│   ├── image/              # Image processing utilities
│   └── extension/          # Kotlin extensions
└── worker/                 # WorkManager for trash cleanup
```

## How It Works

### Duplicate Detection Algorithm

1. **Scan** - Read all images from MediaStore API
2. **Group by Size** - Images with same size are potential exact duplicates
3. **MD5 Hash** - Calculate MD5 for exact byte-by-byte comparison
4. **Perceptual Hash** - Calculate pHash for visual similarity:
   - Resize to 32x32
   - Convert to grayscale
   - Apply DCT (Discrete Cosine Transform)
   - Generate a 63-bit binary hash (8x8 low frequencies without the DC term)
5. **Compare** - Use Hamming distance to find similar images (90% threshold by default)
6. **Group** - Create duplicate groups sorted by potential space savings;
   the oldest image of each group is its original and savings count the rest

### Quality Review Flow

1. **Load selected folders** from Home
2. **Analyze thumbnails** to extract sharpness, detail density, and blockiness
3. **Score quality** from 0 to 100 using weighted metrics
4. **Cache quality metrics** in Room to avoid recalculating unchanged images
5. **Review and batch apply** decisions (Keep / Mark for Trash)

### Review Progress

Quality, resolution and watermark reviews show results while the scan is still running. After each decision the next item is the first pending one in the current order, including items that arrived before it. Decisions last as long as the screen's ViewModel (for example across rotation); they are not persisted after the process is killed or the screen is closed.

### Trash System

- Deleted images are moved to app's internal `.trash/` folder
- A batch is copied into trash only if it fits, plus a 200 MB margin, in both the free and the allocatable storage space
- Metadata stored in Room database (original path, deletion date, expiry)
- WorkManager runs daily to clean expired items (30 days default)
- Users can restore or permanently delete from trash
- The source is deleted only after a non-empty copy, matching the image size when known, is recorded
- Empty or truncated trash copies are not restored and are not removed by a restore attempt
- Restore never overwrites an existing file; entries remain until their trash copy is physically deleted

### Watermark/Overlay Review (offline model)

- Detection runs fully on-device with ONNX Runtime
- The model ships inside the APK (`assets/overlay_models/`) and is installed
  into `files/overlay_models/current/` with a `bundle.json` manifest; the app
  never downloads anything
- The bundled model is installed atomically and verified against the APK copy,
  so interrupted installations are repaired
- Without a bundle installed, a built-in heuristic analysis is used
- Model execution and out-of-memory errors stop the scan and are reported;
  images that cannot be decoded are skipped and retried on the next scan
- If a scan stops early, partial results stay reviewable and are marked as
  incomplete
- Only candidates scoring 60/100 or higher are listed, to bound memory use; the
  review score filter covers 60-100
- Inference runs in parallel across CPU cores (tuned for S23 Ultra-class
  devices) and results are cached in Room per model version

## Requirements

### App Requirements

- **Min SDK**: 26 (Android 8.0)
- **Target SDK**: 34 (Android 14)

- **Device Baseline (Validated)**: Samsung Galaxy S23 Ultra
- **Intended Devices**: S23 Ultra-class devices and newer (or equivalent/high-end hardware)
- **Performance Note**: Older devices may run, but the app is optimized and documented for S23 Ultra and above

### Development Requirements

- **JDK**: 17
- **Gradle Wrapper**: Included (`gradlew`, `gradlew.bat`)
- **Android SDK packages**:
  - `platform-tools`
  - `platforms;android-37.1`
  - `build-tools;36.0.0`
- **Optional**: Android Studio (recommended for emulator + debugging)

## Permissions

```xml
<uses-permission android:name="android.permission.READ_MEDIA_IMAGES" />
<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE"
    android:maxSdkVersion="32" />
<uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE"
    android:maxSdkVersion="29" />
```

**Note**: No INTERNET permission - the app is 100% offline. This is a hard
project rule: features must never require network access.

## Setup

### 1) Clone

```bash
git clone https://github.com/jhanva/DuplicateFinder.git
cd DuplicateFinder
```

### 2) Configure Android SDK Path

Create a `local.properties` file in project root:

```properties
sdk.dir=C:\\Users\\YOUR_USER\\AppData\\Local\\Android\\Sdk
```

If you use a custom/local SDK folder, point `sdk.dir` to that location.

### 3) Verify Tooling

Windows:

```powershell
.\gradlew.bat --version
```

macOS/Linux:

```bash
./gradlew --version
```

## Build

### Build Debug APK

Windows:

```powershell
.\gradlew.bat assembleDebug
```

macOS/Linux:

```bash
./gradlew assembleDebug
```

APK output:

`app/build/outputs/apk/debug/app-debug.apk`

Debug package name:

`com.duplicatefinder.debug`

### Install on Device

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

If you install by opening the APK directly on device, debug uses a separate package
(`com.duplicatefinder.debug`) so it can coexist with production/release installs.

## Testing

### Unit Tests (JVM)

Windows:

```powershell
.\gradlew.bat testDebugUnitTest
```

macOS/Linux:

```bash
./gradlew testDebugUnitTest
```

HTML report:

`app/build/reports/tests/testDebugUnitTest/index.html`

### Lint

```bash
./gradlew lintDebug
```

On Windows use `.\gradlew.bat`. Add `--max-workers=2` to limit resource usage.

## Configuration

Settings available in the app:

| Setting | Default | Description |
|---------|---------|-------------|
| Similarity Threshold | 90% | Minimum similarity to consider as duplicate |
| Auto-delete Days | 30 | Days before trash items are permanently deleted |
| Find similar images | On | Disable to scan exact duplicates only |
| Dark Mode | Off | Dark theme |

## Privacy & Security

- **No Internet Access** - App cannot connect to any server
- **No Analytics** - No tracking or telemetry
- **No Ads** - No advertising SDKs
- **Local Processing** - All hashing done on-device
- **Open Source** - Full code transparency

## License

MIT License

## Contributing

This repository uses GitFlow.

| Branch | Purpose | Merges into |
|--------|---------|-------------|
| `main` | Stable, releasable | - |
| `develop` | Integration | `main` through `release/*` |
| `fix/*`, `perf/*`, `refactor/*`, `feat/*` | One branch per change or phase, from `develop` | `develop` |
| `release/*` | Release preparation, from `develop` | `main` and `develop` |
| `hotfix/*` | Urgent production fix, from `main` | `main` and `develop` |

- Use Conventional Commits for commits and PR titles
- Run unit tests, lint and a debug build before opening a PR
- Bump `versionName` and `versionCode` only in `release/*` or `hotfix/*`

## Author

**jhanva** - [GitHub](https://github.com/jhanva)
