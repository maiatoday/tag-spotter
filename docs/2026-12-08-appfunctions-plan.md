# TagAlong Android AppFunctions — Architecture, Phased Plan & QA

> **Document:** `docs/2026-12-08-appfunctions-plan.md`  
> **Date:** 2026-12-08  
> **Status:** Refined via design review — ready for phased execution  
> **References:** [Android AppFunctions Docs](https://developer.android.com/ai/appfunctions) · [Official Samples & Testing Agent](https://github.com/android/appfunctions/blob/main/README.md)  
> **Execution Workflow:** Each phase is designed to run in a clean context using the copy-pasteable prompts in [Section 4](#4-clean-context-phase-prompts).

---

## 1. Locked-In Architectural & Product Decisions

| Area | Decision |
|---|---|
| **Shared KMP Domain Module** | Create a new pure KMP module **`:core:domain`** for `StreetArtOperations` and shared city-coordinate fallback resolution. `:core:agent` depends on `:core:domain` (`StreetArtTools` becomes a thin ADK `@Tool` → JSON wrapper). `:feature:appfunctions` depends on `:core:domain` with **zero** ADK, A2UI, or Firebase AI transitive dependencies. |
| **Mobile AppFunctions Module** | Dedicated Android library module **`:feature:appfunctions`** (`androidx.appfunctions:1.0.0` + KSP), keeping Android-only code isolated from KMP `commonMain` and slims `:androidApp`. |
| **Dependency Injection** | **Koin** (`KoinComponent` + `by inject()`), matching existing Android services such as `WearCompanionListenerService` (no Hilt migration). |
| **Privacy / Spot Visibility** | Add a dedicated `allowAppFunctionsPrivateSpots` boolean setting in `SettingsRepository`, **default `false`** (privacy-first). Shown in Settings UI **only on Android API 36+**. When `false`, read-only AppFunctions return **public spots only**; when `true`, they also include the user's private local spots. |
| **Background Location Fallback** | `latitude` and `longitude` are optional on `getNearbySpots` and `generateWalkingTour`. When omitted, try `LocationProvider.getCurrentLocation()`; if unavailable in background, fall back to the user's configured **`homeCity`** (`SettingsRepository.homeCity` → coordinates via shared city resolver) and include `usedFallbackCity: String?` in the response DTO so the assistant can inform the user. |
| **Images in DTOs** | **Remote `https://` URLs only** in Phase 1 — omit local private file paths (no `FileProvider` / `AppFunctionUriGrant` complexity). |
| **UI Handoff (`PendingIntent`)** | Expose dedicated **`openSpotInApp(spotUuid)`** and **`openTagAlong()`** functions returning `PendingIntent`. Keep read DTOs lightweight without per-item `PendingIntent`s. |
| **Stretch Goal (`addNoteToSpot`)** | Require a **signed-in Firebase account** (`activeUid != null`, reject anonymous/signed-out callers), enforce strict **owner-only** mutations (`spot.ownerUid == activeUid`), save to Room immediately, and **trigger background sync** via `SyncManager`. |
| **Wear OS Scope (`:wear`)** | **Read-only** (`getNearbySpots` + `openSpotOnPhone`), keeping `:wear` thin (no Room/Firestore/ADK). `WearPhoneBridge` uses **cache-first with 15-minute TTL** (return `tagspotter_wear_prefs` cache immediately if `< 15 min` old; otherwise request `/query_nearby_spots` with a 6s timeout and fall back to stale cache). |
| **Toolchain Baseline** | Already satisfied: AGP `9.5.1`, `compileSdk = 37`, `targetSdk = 37`, `minSdk = 29` (mobile) / `30` (wear). Target Jetpack `androidx.appfunctions:1.0.0` (`@AppFunctionServiceEntryPoint`, `@AppFunctionDeclaration`, `@AppFunctionSerializable`). |

---

## 2. Target Architecture

```mermaid
flowchart TD
    subgraph KMP ["Shared KMP Modules (commonMain — Android, Desktop JVM, iOS, Web)"]
        MODEL[":core:model"]
        SETTINGS[":core:settings\nhomeCity + allowAppFunctionsPrivateSpots"]
        SYNC[":core:sync\nHybridSpotRepository, SyncManager"]
        LOC[":core:location\nLocationProvider, GoogleMapsRouteUrlBuilder\nCityCoordinateResolver"]
        DOMAIN[":core:domain (NEW KMP Module)\nStreetArtOperations\nTyped inputs & domain results"]
        ADK[":core:agent\nStreetArtTools\nThin ADK @Tool -> JSON adapter"]
    end

    subgraph Mobile ["Android Mobile Only"]
        AF[":feature:appfunctions (NEW Android Library)\n@AppFunctionSerializable DTOs\nBaseTagAlongAppFunctionService\nAppFunctionIntentFactory interface\nres/xml/app_metadata.xml"]
        APP[":androidApp\nMainActivity (EXTRA_SPOT_UUID deep link)\nAppFunctionIntentFactory impl (Koin)\nManifest service declaration\nWearCompanionListenerService"]
    end

    subgraph Wear ["Wear OS Only"]
        WEAR[":wear\nWearTagAlongAppFunctionService\nWearPhoneBridge (15m TTL Cache + MessageClient)\nres/xml/wear_app_metadata.xml"]
    end

    DOMAIN --> SYNC
    DOMAIN --> LOC
    DOMAIN --> SETTINGS
    DOMAIN --> MODEL
    ADK --> DOMAIN
    AF --> DOMAIN
    AF --> SETTINGS
    AF --> MODEL
    APP --> AF
    APP --> ADK
    WEAR -. "Wearable MessageClient\n(/query_nearby_spots, /open_on_phone)" .-> APP
```

### Non-Negotiable Guardrails
1. **No inner LLM loop inside AppFunctions:** Never invoke the ADK `Runner` from `AppFunctionService`. System assistants (Gemini) orchestrate these deterministic functions directly.
2. **No silent `(0.0, 0.0)` GPS fallback:** Always fall back to `homeCity` coordinates when device GPS is unavailable, and surface `usedFallbackCity` in the response so the assistant doesn't hallucinate that it used live GPS.
3. **No private spots leaked by default:** Enforce `includePrivateSpots = settingsRepository.allowAppFunctionsPrivateSpots.first()` (default `false`) inside read-only AppFunctions.
4. **No private file paths leaked:** Return only remote `http://`/`https://` image URLs.
5. **KMP non-regression:** Every phase must keep `:core:domain:allTests`, `:core:agent:allTests`, `:feature:tagalong:allTests`, and `:desktopApp:assemble` green.

---

## 3. Phased Plan & Parallelism Map

```mermaid
flowchart LR
    P1["Phase 1\n:core:domain KMP Extraction\n+ CityCoordinateResolver"]
    P2["Phase 2 (Parallel)\nUUID Deep Links + Settings Toggle\n(:core:settings, :feature:settings, :androidApp)"]
    P3["Phase 3\n:feature:appfunctions\nRead-Only Mobile"]
    P4["Phase 4 (Stretch)\naddNoteToSpot\n(Signed-In Owner + Sync)"]
    P5["Phase 5 (Parallel w/ P1-P4)\nWear OS Read-Only AppFunctions\n(:wear Cache-First TTL + RPC)"]

    P1 --> P3
    P2 --> P3
    P3 --> P4
```

### Parallel Execution Matrix

| Phase | Depends On | Can Run in Parallel With | Primary Files / Modules Touched |
|---|---|---|---|
| **Phase 1: `:core:domain` KMP Extraction** | None | **Phase 2**, **Phase 5** | `settings.gradle.kts`, `core/location/...`, `core/domain/**`, `core/agent/...`, `feature/map/...` |
| **Phase 2: UUID Deep Links & Privacy Toggle** | None | **Phase 1**, **Phase 5** | `core/settings/**`, `feature/settings/**`, `androidApp/.../MainActivity.kt`, `androidApp/.../AndroidManifest.xml` |
| **Phase 3: `:feature:appfunctions` (Read-Only)** | Phase 1, Phase 2 | **Phase 5** | `settings.gradle.kts`, `gradle/libs.versions.toml`, `feature/appfunctions/**`, `androidApp/build.gradle.kts`, `androidApp/.../TagSpotterApplication.kt`, `androidApp/.../AndroidManifest.xml` |
| **Phase 4: `addNoteToSpot` (Stretch)** | Phase 3 | **Phase 5** | `feature/appfunctions/**`, `core/domain/**`, `androidApp/...` (cold-start auth + sync trigger) |
| **Phase 5: Wear OS Read-Only AppFunctions** | None (fully independent!) | **Phase 1**, **Phase 2**, **Phase 3**, **Phase 4** | `wear/build.gradle.kts`, `wear/src/main/**` |

> [!IMPORTANT]
> If running Phase 3 and Phase 5 in parallel branches, both add `androidx-appfunctions` entries to `gradle/libs.versions.toml`. Land the version catalog entries once (or rebase Phase 5 onto Phase 3) to avoid trivial TOML merge conflicts.

---

## 4. Clean-Context Phase Prompts

Each prompt below is self-contained and ready to paste into a fresh agent session.

---

### Phase 1 Prompt — `:core:domain` KMP Extraction & Shared City Resolver

```text
Context:
We are implementing Phase 1 of docs/2026-12-08-appfunctions-plan.md.
Currently, `core/agent/src/commonMain/kotlin/net/maiatoday/tagspotter/core/agent/StreetArtTools.kt` mixes pure business logic with ADK `@Tool` annotations and JSON string serialization, and `:core:agent` depends on `google-adk-kotlin`, `firebase-ai`, and `:core:a2ui`.
Meanwhile, `feature/map/src/commonMain/kotlin/net/maiatoday/tagspotter/feature/map/MapViewModel.kt` has `resolveCityCoordinate(homeCityName)` which maps `SettingsRepository.homeCity` to lat/lon coordinates.

Goal (Phase 1):
Create a clean, pure KMP `:core:domain` module housing `StreetArtOperations` (typed Kotlin inputs & outputs, zero ADK/A2UI/Firebase AI dependencies) and extract shared city-coordinate resolution so both `:core:agent` and `:feature:appfunctions` (Phase 3) share one source of truth.

Requirements:
1. Extract `CityCoordinateResolver` (or promote `resolveCityCoordinate` + city map from `MapViewModel.kt`) into `:core:location` (`commonMain`) so both `:feature:map` and `:core:domain` can resolve `SettingsRepository.homeCity` (including `"Custom:lat,lon"` and named cities, defaulting to Berlin) to `(latitude, longitude)`. Update `MapViewModel` to call it.
2. Create a new KMP module `:core:domain` registered in `settings.gradle.kts`, targeting the same KMP targets as `:core:sync` / `:core:location` (Android, JVM, iOS, WasmJs as applicable) with dependencies ONLY on `:core:model`, `:core:database`, `:core:sync`, `:core:location`, `:core:settings`, `kotlinx-coroutines-core`, and `koin-core`.
3. Implement `StreetArtOperations(hybridSpotRepository, locationProvider, settingsRepository)` in `:core:domain` (`commonMain`) with typed Kotlin results (not JSON strings) for:
   - `getNearbySpots(latitude: Double?, longitude: Double?, radiusMeters: Double?, includePrivateSpots: Boolean = true, fallbackToHomeCity: Boolean = false)` → returns spots + `usedFallbackCity: String?`
   - `generateWalkingTour(latitude: Double?, longitude: Double?, maxStops: Int?, maxMinutes: Int?, includePrivateSpots: Boolean = true, fallbackToHomeCity: Boolean = false)` → returns tour plan + `usedFallbackCity: String?`
   - `createGoogleMapsWalkingRoute(spotIds: List<String>, tourTitle: String?, originLatitude: Double?, originLongitude: Double?, includePrivateSpots: Boolean = true)`
   - `getArtistBio(artistName: String, includePrivateSpots: Boolean = true)`
   - `identifyMuralByPhoto(photoDescription: String, latitude: Double?, longitude: Double?, includePrivateSpots: Boolean = true)`
   - `saveNewSpot(...)`
   - `updateExistingSpot(...)`
   - `addNoteToSpot(spotUuid: String, noteText: String, requireSignedInOwner: Boolean = false)`
   - `getSpotByUuid(spotUuid: String, includePrivateSpots: Boolean = true)`
4. Implement `includePrivateSpots` filtering cleanly: when `false`, exclude spots where `!spot.isPublic`.
5. Implement `resolvePublicImageUrl(detail: SpotDetails): String?` returning ONLY remote `http://`/`https://` URLs (never local filesystem paths).
6. Update `:core:agent` to depend on `:core:domain` and refactor `StreetArtTools` into a thin ADK `@Tool` → JSON adapter delegating to `StreetArtOperations`. Keep all existing ADK tool signatures, behavior, and tests unchanged.

Verification:
- Add unit tests in `:core:domain` covering: `includePrivateSpots = false` filtering private spots, `fallbackToHomeCity = true` resolving `homeCity` when GPS is null and setting `usedFallbackCity`, `resolvePublicImageUrl` rejecting local file paths, and `requireSignedInOwner = true` rejecting signed-out/non-owned spots.
- Run `./gradlew :core:domain:allTests :core:location:allTests :core:agent:allTests :feature:map:allTests :feature:tagalong:allTests :desktopApp:assemble`.
- Follow AGENTS.md security and linear git rules.
```

---

### Phase 2 Prompt — UUID Deep Links & AppFunctions Privacy Setting

```text
Context:
We are implementing Phase 2 of docs/2026-12-08-appfunctions-plan.md (can run in parallel with Phase 1 and Phase 5).

Goal (Phase 2):
1. Add the `allowAppFunctionsPrivateSpots` privacy toggle (default `false`) to `:core:settings` and expose it in Settings UI only on Android API 36+.
2. Add UUID-based spot deep-linking (`EXTRA_SPOT_UUID` and `tagspotter://spot/{uuid}`) to `MainActivity.kt` so Phase 3 AppFunctions can return `PendingIntent`s for `openSpotInApp` and `openTagAlong`.

Requirements:
1. Privacy Setting (`:core:settings` + `:feature:settings`):
   - Add `val allowAppFunctionsPrivateSpots: Flow<Boolean>` (default `false`) and `suspend fun updateAllowAppFunctionsPrivateSpots(allow: Boolean)` to `SettingsRepository` and all platform implementations (`DataStoreSettingsRepository`, `WasmSettingsRepository`, `FakeSettingsRepository`).
   - Expose it in `SettingsViewModel` and render a clear Switch in `SettingsScreen` ONLY when running on Android API 36+ (e.g., via a small `expect fun isAppFunctionsSupported(): Boolean` helper that returns `Build.VERSION.SDK_INT >= 36` on Android and `false` on Desktop/iOS/Web).
   - Copy should clearly state: external AI assistants (like Gemini) can only see public spots unless this is enabled.
2. UUID Deep Linking (`:androidApp`):
   - Update `androidApp/src/main/java/net/maiatoday/tagspotter/feature/main/MainActivity.kt` to handle `EXTRA_SPOT_UUID` (String) and `tagspotter://spot/{uuid}` in both `onCreate` and `onNewIntent`.
   - Resolve `uuid` → local Room `Spot.id: Long` via `SpotRepository` on a coroutine and set `initialSpotId` to navigate to Spot Detail. Handle missing UUIDs gracefully without crashing.
   - Add the `<data android:scheme="tagspotter" android:host="spot" />` intent-filter to `androidApp/src/main/AndroidManifest.xml` alongside `tagspotter://tagalong`.
   - Preserve `EXTRA_SPOT_ID` and all existing intent filters.

Verification:
- Add/update tests in `:core:settings` and `:feature:settings` verifying `allowAppFunctionsPrivateSpots` defaults to `false` and persists updates.
- Run `./gradlew :core:settings:allTests :feature:settings:allTests :androidApp:testDebugUnitTest :androidApp:assembleDebug :desktopApp:assemble`.
- Follow AGENTS.md security and linear git rules.
```

---

### Phase 3 Prompt — `:feature:appfunctions` Module & Read-Only Mobile AppFunctions

```text
Context:
We are implementing Phase 3 of docs/2026-12-08-appfunctions-plan.md.
Prerequisites: Phase 1 (`:core:domain` with `StreetArtOperations`) and Phase 2 (`allowAppFunctionsPrivateSpots` setting + `MainActivity` UUID deep links) are complete.
Docs reference: https://developer.android.com/ai/appfunctions and https://github.com/android/appfunctions/blob/main/README.md.

Goal (Phase 3):
Create the Android-only `:feature:appfunctions` library module exposing TagAlong's read-only capabilities and UI handoffs via Jetpack `androidx.appfunctions:1.0.0`, wired into `:androidApp` with Koin.

Requirements:
1. Gradle & Version Catalog:
   - Add `androidx-appfunctions = "1.0.0"` (`androidx.appfunctions:appfunctions`, `androidx.appfunctions:appfunctions-compiler`, `androidx.appfunctions:appfunctions-testing`) to `gradle/libs.versions.toml`.
   - Register `:feature:appfunctions` in `settings.gradle.kts`.
   - Create `feature/appfunctions/build.gradle.kts` (`com.android.library` + `ksp`, `compileSdk = 37`, `minSdk = 29`, Java 21) depending ONLY on `:core:domain`, `:core:model`, `:core:settings`, `koin-core`, `koin-android`, `androidx-appfunctions`, and `ksp(libs.androidx.appfunctions.compiler)` — NO `:core:agent`, ADK, or A2UI dependencies.
   - Verify `appfunctions-compiler:1.0.0` works cleanly with the repo's KSP (`2.3.10`) + Kotlin (`2.4.10`) versions; flag immediately if alignment is needed.
2. DTOs & Intent Factory in `:feature:appfunctions`:
   - Define `@AppFunctionSerializable(isDescribedByKDoc = true)` models with clear KDoc on every class and property:
     - `AppSpotSummary` (remote HTTPS `imageUrl` only — never local file paths), `NearbySpotsResult` (includes `spots: List<AppSpotSummary>` and `usedFallbackCity: String?`)
     - `AppTourStop`, `AppTourPlan` (includes `usedFallbackCity: String?`, `googleMapsUrl`, `mobileBrowserUrls`)
     - `AppWalkingRouteStop`, `AppWalkingRoute`
     - `AppArtistArtwork`, `AppArtistBio`
     - `AppUiHandoffResult` (includes `pendingIntent: PendingIntent` and `description: String`)
   - Define `interface AppFunctionIntentFactory { fun createOpenSpotIntent(spotUuid: String): PendingIntent; fun createOpenTagAlongIntent(): PendingIntent }`.
3. Service Entry Point in `:feature:appfunctions`:
   - Create `@RequiresApi(36)` abstract `BaseTagAlongAppFunctionService : AppFunctionService(), KoinComponent` annotated with:
     `@AppFunctionServiceEntryPoint(serviceName = "TagAlongAppFunctionService", appFunctionXmlFileName = "tagalong_app_function_service")`.
   - Inject `StreetArtOperations`, `SettingsRepository`, and `AppFunctionIntentFactory` via Koin `by inject()`.
   - Read `includePrivate = settingsRepository.allowAppFunctionsPrivateSpots.first()` on every read call.
   - Expose 6 `@AppFunctionDeclaration(isDescribedByKDoc = true)` `suspend` functions:
     - `getNearbySpots(latitude: Double?, longitude: Double?, radiusMeters: Double?): NearbySpotsResult` (uses `fallbackToHomeCity = true`)
     - `generateWalkingTour(latitude: Double?, longitude: Double?, maxStops: Int?, maxMinutes: Int?): AppTourPlan` (uses `fallbackToHomeCity = true`)
     - `createGoogleMapsWalkingRoute(spotIds: List<String>, tourTitle: String?, originLatitude: Double?, originLongitude: Double?): AppWalkingRoute`
     - `getArtistBio(artistName: String): AppArtistBio`
     - `openSpotInApp(spotUuid: String): AppUiHandoffResult`
     - `openTagAlong(): AppUiHandoffResult`
   - Map errors to typed `AppFunctionException` subclasses (`AppFunctionInvalidArgumentException`, `AppFunctionElementNotFoundException`).
4. Manifest, Metadata & `:androidApp` Wiring:
   - Create `res/xml/app_metadata.xml` (`<AppFunctionAppMetadata xmlns:appfn="http://schemas.android.com/apk/androidx.appfunctions" appfn:instructions="..." />`) describing TagSpotter's street art discovery, walking tours, artist bios, and in-app handoff capabilities.
   - Register the KSP-generated `TagAlongAppFunctionService` (`android:permission="android.permission.BIND_APP_FUNCTION_SERVICE"`, `android:exported="true"`, `android.app.appfunctions.AppFunctionService` intent-filter, `schema` & `v2` `<property>` tags) and global `android.app.appfunctions.app_metadata` `<property>`.
   - Wire `:feature:appfunctions` into `androidApp/build.gradle.kts`, and bind `StreetArtOperations` + `AndroidAppFunctionIntentFactory` in Koin inside `TagSpotterApplication.kt`.

Verification:
- Write unit tests in `:feature:appfunctions` using `AppFunctionTestRule` (`androidx.appfunctions:appfunctions-testing`) covering: private spots hidden when setting is `false` and visible when `true`, `homeCity` fallback sets `usedFallbackCity`, remote-only `imageUrl`, `openSpotInApp` & `openTagAlong` `PendingIntent`s, and `AppFunctionInvalidArgumentException` / `AppFunctionElementNotFoundException`.
- Run `./gradlew :feature:appfunctions:testDebugUnitTest :androidApp:assembleDebug :core:domain:allTests :core:agent:allTests :desktopApp:assemble`.
- Follow AGENTS.md security and linear git rules.
```

---

### Phase 4 Prompt — Stretch Goal: `addNoteToSpot` (Signed-In Owner + Sync)

```text
Context:
We are implementing Phase 4 (Stretch Goal) of docs/2026-12-08-appfunctions-plan.md.
Prerequisite: Phase 3 (`:feature:appfunctions` read-only AppFunctions) is complete.

Goal (Phase 4):
Expose `addNoteToSpot` in `BaseTagAlongAppFunctionService` allowing external assistants to append a timestamped note ONLY when the user is signed into Firebase and owns the target spot, saving to Room immediately and triggering background sync.

Requirements:
1. Cold-Start Auth Audit:
   - Verify what `SpotRepository.activeUid` and `AuthService` report when Android wakes `TagSpotterApplication` directly via `AppFunctionService` (without opening `MainActivity`).
   - Ensure `activeUid` is hydrated from Firebase Auth before ownership checks run. If `activeUid.isNullOrBlank()`, reject with `AppFunctionPermissionRequiredException("Sign in to TagSpotter to add notes to your spots.")`.
2. Ownership & Sync:
   - Call `StreetArtOperations.addNoteToSpot(spotUuid, noteText, requireSignedInOwner = true)`.
   - Verify strictly that `spot.ownerUid == activeUid` (never allow mutating public spots owned by others or unowned local spots when signed out).
   - After saving the note to Room, trigger a background sync via `SyncManager` (non-blocking or best-effort so offline writes still succeed locally and sync when online).
3. AppFunction Surface:
   - Add `@AppFunctionSerializable(isDescribedByKDoc = true)` `AppAddNoteResult(spotUuid: String, noteId: Long)`.
   - Expose `@AppFunctionDeclaration(isDescribedByKDoc = true)` `suspend fun addNoteToSpot(spotUuid: String, noteText: String): AppAddNoteResult` (with appropriate `@AppFunctionAccessLevel`).
   - Map `SpotMutationResult`:
     - `Success` → `AppAddNoteResult`
     - `NotFound` → `AppFunctionElementNotFoundException`
     - `NotOwner` → `AppFunctionDeniedException`
     - `ValidationError` → `AppFunctionInvalidArgumentException`
   - Update `res/xml/app_metadata.xml` instructions to document `addNoteToSpot` and its signed-in owner requirement.

Verification:
- Add unit tests in `:feature:appfunctions` covering: signed-out rejection (`AppFunctionPermissionRequiredException`), non-owned spot (`AppFunctionDeniedException`), unknown UUID (`AppFunctionElementNotFoundException`), blank note (`AppFunctionInvalidArgumentException`), and signed-in owner success + sync trigger.
- Run `./gradlew :feature:appfunctions:testDebugUnitTest :androidApp:assembleDebug`.
- Follow AGENTS.md security and linear git rules.
```

---

### Phase 5 Prompt — Wear OS Read-Only AppFunctions (`:wear`)

```text
Context:
We are implementing Phase 5 of docs/2026-12-08-appfunctions-plan.md (can run in parallel with Phases 1–4).
`:wear` is a thin Wear OS companion app (depends only on `:core:model` and `play-services-wearable`) that communicates with `WearCompanionListenerService` on `:androidApp` (`/query_nearby_spots`, `/open_on_phone`) and caches nearby spots in `tagspotter_wear_prefs` (`cached_spots_json`).

Goal (Phase 5):
Expose read-only, watch-friendly AppFunctions on Wear OS (`getNearbySpots` and `openSpotOnPhone`) using a cache-first strategy with a 15-minute freshness TTL to avoid unnecessary phone wake-ups/foreground notifications, while keeping `:wear` thin (no Room, Firestore, or `:core:agent`).

Requirements:
1. Gradle (`wear/build.gradle.kts` + `gradle/libs.versions.toml` if not yet added):
   - Apply `alias(libs.plugins.ksp)`.
   - Add `libs.androidx.appfunctions`, `ksp(libs.androidx.appfunctions.compiler)`, and `testImplementation(libs.androidx.appfunctions.testing)`.
2. Cache Timestamp & `WearPhoneBridge` in `:wear`:
   - Update `WearDataListenerService.kt` to store `cached_spots_updated_at` (epoch millis) alongside `cached_spots_json` in `tagspotter_wear_prefs` whenever `/nearby_spots_response` arrives, and notify any awaiting `WearPhoneBridge` request.
   - Implement `WearPhoneBridge`:
     - `getNearbySpots(ttlMillis: Long = 15 * 60 * 1000L, phoneTimeoutMillis: Long = 6_000L)`:
       1. If `cached_spots_json` exists and is `< 15 min` old, return it immediately (`fromCache = true`).
       2. Otherwise, send `/query_nearby_spots` to connected phone node(s) via `MessageClient` and await `/nearby_spots_response` up to 6s.
       3. On timeout/disconnected phone, fall back to stale `cached_spots_json` if present (`fromCache = true`, `isStale = true`); if cache is empty, throw `AppFunctionException` (e.g. `AppFunctionElementNotFoundException` or `AppFunctionInvalidArgumentException` with clear guidance).
     - `openSpotOnPhone(spotId: Long)`: send `/open_on_phone` to the connected phone node; throw an `AppFunctionException` if no connected phone node is available.
3. Wear Service Entry Point:
   - Create `@RequiresApi(36)` `@AppFunctionServiceEntryPoint(serviceName = "WearTagAlongAppFunctionService", appFunctionXmlFileName = "wear_tagalong_app_function_service")` abstract `BaseWearTagAlongAppFunctionService : AppFunctionService()`.
   - Define compact `@AppFunctionSerializable(isDescribedByKDoc = true)` DTOs: `WearSpotSummary`, `WearNearbySpotsResult`, `WearOpenOnPhoneResult`.
   - Expose `@AppFunctionDeclaration(isDescribedByKDoc = true)` `getNearbySpots()` and `openSpotOnPhone(spotId: Long)`.
4. Manifest & Metadata:
   - Add `wear/src/main/res/xml/wear_app_metadata.xml` tailored for quick watch queries.
   - Declare `WearTagAlongAppFunctionService` and `android.app.appfunctions.app_metadata` in `wear/src/main/AndroidManifest.xml`.

Verification:
- Add unit tests in `:wear` covering: fresh cache hit (<15m, no phone RPC), stale cache + phone reply, stale cache + phone timeout fallback, empty cache + phone timeout error, and `openSpotOnPhone`.
- Run `./gradlew :wear:testDebugUnitTest :wear:assembleDebug`.
- Follow AGENTS.md security and linear git rules.
```

---

## 5. QA Plan

### 5.1 Automated QA Gate (Run Before Manual QA)

```bash
# 1. KMP non-regression (new :core:domain, :core:agent, :core:settings, :feature:settings, :feature:tagalong, Desktop JVM)
./gradlew :core:domain:allTests :core:location:allTests :core:settings:allTests :core:agent:allTests :feature:settings:allTests :feature:tagalong:allTests :desktopApp:assemble

# 2. Android AppFunctions unit tests (AppFunctionTestRule) & mobile APK
./gradlew :feature:appfunctions:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:assembleDebug

# 3. Wear OS unit tests & APK
./gradlew :wear:testDebugUnitTest :wear:assembleDebug
```

### 5.2 Manual & On-Device QA Scenarios (API 36+ / 37)

| ID | Target | Scenario | Expected Result |
|---|---|---|---|
| **AF-1** | Mobile | **OS Schema Discovery:** Install `:androidApp` debug APK and run `adb shell cmd app_function list-app-functions --package net.maiatoday.tagspotter` | Lists all 6 Phase 3 functions (`getNearbySpots`, `generateWalkingTour`, `createGoogleMapsWalkingRoute`, `getArtistBio`, `openSpotInApp`, `openTagAlong`) + `addNoteToSpot` in Phase 4, with KDoc descriptions intact |
| **AF-2** | Mobile | **Privacy Toggle (Default OFF vs ON):** Call `getNearbySpots` with a private local spot nearby | With `allowAppFunctionsPrivateSpots = false` (default), private spot is **excluded** and only public spots return; toggling ON in Settings (API 36+) includes private spots; toggle is **hidden** on Desktop/iOS/Web and Android < API 36 |
| **AF-3** | Mobile | **Background Location Fallback:** Revoke Location permission (or omit coords in background) and call `getNearbySpots` & `generateWalkingTour` | Falls back to configured `homeCity` coordinates (e.g., Berlin), returns spots near home city, and populates `usedFallbackCity = "Berlin"` (never searches `(0.0, 0.0)`) |
| **AF-4** | Mobile | **Image Hygiene:** Inspect `imageUrl` in `getNearbySpots`, `generateWalkingTour`, and `getArtistBio` | Only `https://` remote URLs appear; local `/data/user/0/...` paths are omitted |
| **AF-5** | Mobile | **`createGoogleMapsWalkingRoute` & `getArtistBio`:** Valid vs invalid/unknown inputs | Valid inputs return route URLs / artist bio; empty `spotIds` throws `AppFunctionInvalidArgumentException`; unknown artist throws `AppFunctionElementNotFoundException` |
| **AF-6** | Mobile | **`openSpotInApp` & `openTagAlong` (`PendingIntent`):** Fire from cold start and warm start | `openSpotInApp(uuid)` launches `MainActivity` onto the matching Spot Detail screen; `openTagAlong()` opens the TagAlong tab |
| **AF-7** | Mobile (Stretch) | **`addNoteToSpot` Auth, Ownership & Sync** (force-stop app first) | Signed-out → `AppFunctionPermissionRequiredException`; signed-in non-owner → `AppFunctionDeniedException`; unknown UUID → `AppFunctionElementNotFoundException`; blank text → `AppFunctionInvalidArgumentException`; signed-in owner → note saved to Room, visible in Detail screen, and background sync triggered |
| **AF-8** | Wear OS | **`getNearbySpots` Cache-First TTL** (fresh cache <15m, stale cache + phone connected, stale cache + Bluetooth off, empty cache + Bluetooth off) | Fresh cache returns immediately without triggering phone foreground notification; stale + connected refreshes from phone; stale + disconnected falls back cleanly; empty + disconnected returns structured `AppFunctionException` within ~6s |
| **AF-9** | Wear OS | **`openSpotOnPhone`** | Opens matching spot on paired phone via `WearCompanionListenerService` |
| **AF-10** | Mobile + Wear | **End-to-End LLM Tool Calling** via Testing Agent (`Agent Demo` tab) or Gemini Preview | Natural language prompts (*"Find street art near me"*, *"Build a 30 minute mural walking tour"*, *"Tell me about artist X"*, *"Open TagAlong"*) pick the right AppFunction with accurate arguments |
| **AF-11** | Desktop / KMP | **Non-Regression Smoke Test** on `:desktopApp:run` | TagAlong chat still invokes all `StreetArtTools` cleanly with identical A2UI / plain-text behavior |

---

## 6. Installation & Registering with Gemini on Device

There are **three tiers** of testing and registration, from fastest local iteration to live Gemini on-device invocation.

### Tier 1: Local Verification via ADB (No Gemini / Play Console Needed)
Requires an emulator or physical device running **Android 16+ / Android 17** with **Developer Options** and **USB Debugging** enabled.

1. Install the debug build:
   ```bash
   ./gradlew :androidApp:installDebug
   ```
2. Verify OS indexing of your KSP-generated XML schema:
   ```bash
   adb shell cmd app_function list-app-functions --package net.maiatoday.tagspotter
   ```
3. Execute a function directly with JSON parameters:
   ```bash
   adb shell "cmd app_function execute-app-function \
     --package net.maiatoday.tagspotter \
     --function 'net.maiatoday.tagspotter.feature.appfunctions.BaseTagAlongAppFunctionService#getArtistBio' \
     --parameters '{\"artistName\": \"Banksy\"}'"
   ```
   *(Adjust the fully qualified class name to match the exact identifier printed by `list-app-functions`.)*

---

### Tier 2: Local LLM Tool-Calling via the Official AppFunctions Testing Agent
Use this to test natural-language tool discovery and execution **before** Play Console / Connected Apps enrollment.

1. Clone the official sample repo:
   ```bash
   git clone https://github.com/android/appfunctions.git
   ```
2. Connect your Android 16+ device (Developer Options + USB Debugging enabled) and install the privileged Testing Agent from the `agent/` directory:
   ```bash
   cd appfunctions/agent
   ./run_privileged.sh --build
   ```
3. Open the **AppFunctions Testing Agent** app on the device:
   - **Debug tab:** Inspect TagSpotter's discovered AppFunctions, parameter schemas, and run deterministic invocations.
   - **Agent Demo tab:** Chat with the on-device/local LLM loop to verify that your KDoc descriptions and `app_metadata.xml` instructions guide the model to pick the right TagAlong functions.

---

### Tier 3: Registering & Testing with Live Gemini on Device (Connected Apps Preview)

> [!IMPORTANT]
> Consumer Gemini on Android does **not** automatically invoke sideloaded debug APKs. Live Gemini integration requires enrolling your app via the **Google Connected Console** (Connected Apps Platform developer preview) and linking it to your **Google Play Console** listing.

1. **Access Connected Apps Preview:** Sign in to the [Google Connected Console](https://developers.google.com/connected-apps) with your developer account (requires Connected Apps Platform developer preview / EAP access).
2. **Create an Android MCP Connected App:**
   - Create a new connected app and choose the **Android MCP** connection type.
   - Link it to your Google Play Console listing for `net.maiatoday.tagspotter`.
   - Fill out the public App Card metadata (description, supported languages, and example prompts like *"Find street art near me with TagSpotter"*).
3. **Build & Upload an App Bundle (`.aab`) to Play Console:**
   - Build a signed release bundle containing `:feature:appfunctions`:
     ```bash
     ./gradlew :androidApp:bundleRelease
     ```
   - Upload the `.aab` to a **Google Play Console Internal or Alpha testing track**.
   - On the Play Console release page, check the **"App functions were detected in your app bundle"** section to confirm Google Play parsed your `@AppFunctionDeclaration` count and schemas.
4. **Configure Matching Test Accounts:**
   - Add your test Google account email to **both** the Connected Console tester list **and** the Play Console internal/alpha track tester list.
   - Click **Submit connected app** in the Connected Console to enable preview testing.
5. **Enable & Test in Gemini on Your Phone:**
   - Install the matching Play Console test build on an Android 16+ device signed into your authorized test account.
   - Open the **Gemini** app → **Settings & help → Connected Apps**, verify **TagSpotter** appears and is enabled.
   - Test both explicit invocation (`@TagSpotter find murals near me`) and natural language prompts without `@`.
