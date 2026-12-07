# Tag Spotter

A Kotlin Multiplatform application for city walkers to capture, tag, geolocate, and explore urban street art, graffiti, architecture, and landmarks.

Tag Spotter brings **two distinct apps in one**:

- **TagSpotter** — The capture, gallery, and map space for adding spots, browsing your catalog, filtering by category, and tracking how urban art evolves over time.
- **TagAlong** — The conversational way to control and explore the app using natural language, powered by an AI agent that surfaces rich interactive cards (artist profiles, curated walking tours, nearby spots) alongside a live map.

## Screenshots

### TagSpotter (Android)

| Gallery | Map | Spot Details |
|:---:|:---:|:---:|
| ![TagSpotter Gallery](docs/screenshots/tagspotter-gallery-android.webp) | ![TagSpotter Map](docs/screenshots/tagspotter-map-android.webp) | ![TagSpotter Spot Details](docs/screenshots/tagspotter-detail-android.webp) |

### TagAlong (Android)

| Artist Profile Card | Curated Walking Tour |
|:---:|:---:|
| ![TagAlong Artist Profile](docs/screenshots/tagalong-artist-profile-android.webp) | ![TagAlong Walking Tour](docs/screenshots/tagalong-walking-tour-android.webp) |

**Adaptive Split-Screen (TagAlong + Live Urban Map)**

![TagAlong Split-Screen Map](docs/screenshots/tagalong-split-map-android.webp)

### Desktop

| Gallery Search | Map Search |
|:---:|:---:|
| ![TagSpotter Desktop Gallery](docs/screenshots/tagspotter-gallery-desktop.webp) | ![TagSpotter Desktop Map](docs/screenshots/tagspotter-map-desktop.webp) |

**TagAlong Split-Screen (Desktop)**

![TagAlong Desktop Split-Screen](docs/screenshots/tagalong-split-map-desktop.webp)

## Features

### TagSpotter (Capture, Gallery & Map)

- **Multiple Capture Flows**: Capture live photos or import from your photo library with automatic GPS extraction from device location or image EXIF metadata.
- **Gallery & Search**: Browse your collection in a visual grid, search by artist, title, or tags, and filter spots across categories (Graffiti, Sculpture, Nature, Architecture, Public places, and more).
- **Interactive Map**: Explore spots on an OpenStreetMap-powered map with category filter chips, color-coded pins, and quick spot previews.
- **Rich Spot Details & History**: Edit titles, artists/crews, photographers, painted dates, and tags; mark spots as painted over to preserve urban art history; and optionally share spots publicly.

### TagAlong (Conversational Control)

- **Natural Language Interface**: Ask TagAlong to search your catalog, highlight artists, find nearby spots, or build custom walking tours.
- **Generative Interactive UI (A2UI)**: Renders structured, interactive cards directly in the conversation—including artist profiles with notable pieces and walking tour itineraries with Google Maps navigation handoff.
- **Live Map Sync**: Automatically updates a live split-screen urban map on landscape and desktop layouts as you explore spots through conversation.

### Platform & Sync

- **Local-First with Optional Cloud Sync**: Stores spots, images, and notes locally in Room (SQLite) with optional Firebase sync, authentication, and public spot sharing.
- **Vibrant Urban Dark Theme**: High-contrast dark palette with neon accents designed for readability outdoors and at night.
- **Multiplatform**: Built with Kotlin Multiplatform targeting Android, Desktop (JVM), iOS, Web (Wasm/JS), and Wear OS.

## Tech Stack

- **Language & Multiplatform**: Kotlin, Kotlin Multiplatform (KMP), Kotlin Coroutines, Kotlinx Serialization
- **UI Framework**: Compose Multiplatform & Jetpack Compose with Material 3 (plus Wear Compose & Tiles for Wear OS)
- **Navigation**: Jetpack Navigation 3 (type-safe with Kotlinx Serialization)
- **Conversational AI & Generative UI**: Google ADK (Agent Development Kit) for Kotlin, Gemini (Firebase AI Logic on Android, Google GenAI SDK on JVM), A2UI (`androidx.a2ui` & `a2ui-4k`)
- **Local Storage**: Room (KMP / SQLite Bundled), Multiplatform Settings, Jetpack DataStore
- **Cloud Sync & Auth**: Firebase (Auth, Firestore, Cloud Storage, App Check) via GitLive Firebase Kotlin SDK & Firebase BoM
- **Dependency Injection**: Koin
- **Maps**: OpenStreetMap (OSMDroid on Android, OSM tile rendering across multiplatform targets)
- **Images & EXIF Metadata**: Coil 3 (with Ktor 3), ImagePickerKMP, Ashampoo Kim, AndroidX ExifInterface
- **Networking**: Ktor Client
- **Testing**: JUnit 5 (Jupiter), Kotlinx Coroutines Test, Turbine, AndroidX Test & Journeys

## Getting Started

### Build & Run

### Android

To build the debug APK:
```bash
./gradlew :androidApp:assembleDebug
```

To install and run the Android app on a connected device/emulator:
```bash
./gradlew :androidApp:installDebug
adb shell am start -n net.maiatoday.tagspotter/net.maiatoday.tagspotter.feature.main.MainActivity
```

To run Android unit tests:
```bash
./gradlew :androidApp:testDebugUnitTest
```

### iOS

To build and run the iOS app on an iOS Simulator:

1. **Start the Simulator**:
   ```bash
   open -a Simulator
   ```
   If needed, boot a specific simulator (e.g. iPhone 17):
   ```bash
   xcrun simctl boot "iPhone 17"
   ```

2. **Build the App**:
   Specify `ONLY_ACTIVE_ARCH=YES ARCHS=arm64` to match the simulator architecture and align with the KMP Gradle project target configurations:
   ```bash
   xcodebuild -project iosApp/iosApp.xcodeproj \
              -scheme iosApp \
              -configuration Debug \
              -sdk iphonesimulator \
              -derivedDataPath build/ios \
              ONLY_ACTIVE_ARCH=YES \
              ARCHS=arm64 \
              build
   ```

3. **Install the App**:
   ```bash
   xcrun simctl install booted build/ios/Build/Products/Debug-iphonesimulator/iosApp.app
   ```

4. **Launch the App**:
   ```bash
   xcrun simctl launch booted net.maiatoday.iosApp
   ```

### Unit Tests
To run all unit tests across the multiplatform modules:
```bash
./gradlew test
```

## License

This project is licensed under the MIT License. See the [LICENSE](LICENSE) file for details.
