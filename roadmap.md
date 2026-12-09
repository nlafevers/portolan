# Portolan Implementation Roadmap (Release 1)

This roadmap builds **portolan**, a native Android app that shows your GPS position on your own georeferenced PDF maps and charts, offline. It is meant for backcountry hiking and skiing, and as a backup for nautical charts. It exists so that lightweight implementer agents can build the app one self-contained step at a time without the planning conversation. Every design decision is recorded in this document.

## Product Description

Portolan is a native Android app that:

1. Imports georeferenced PDF maps (GeoPDF in either the ISO 32000 encoding or the older OGC/TerraGo `LGIDict` encoding) from a file, a share from another app, a web link, a QR code (such as the one printed on a CalTopo PDF), or by dropping it into the Portolan folder, with no account and no network needed afterwards.
2. Keeps every map PDF and every recorded track as ordinary files in a **Portolan folder** the user chooses (for example `Documents/Portolan`), so nothing the user cares about is lost when the app is uninstalled or reinstalled; only rebuildable tiles live inside the app.
3. Opens a map in one tap from a simple list, with the maps that contain your current position listed first.
4. Shows your live position as a blue dot with an accuracy circle, a center-on-me button, and an edge arrow with distance pointing back to the map when you are off it.
5. Renders each PDF once at import into image tiles, so opening, panning and zooming are instant and never redraw the PDF.
6. Crops the map to its neatline by default, and shows the full sheet with its collar (legend, notes, tide tables) one tap away.
7. Has a one-tap **Land / Marine** profile that switches units (mi/ft or km/m vs nautical miles and knots) and the coordinate readout (UTM, MGRS or lat/lon vs degrees and decimal minutes for a radio call).
8. Shows bearings as **true or magnetic** (offline declination), a tap-to-measure range and bearing line with time en route, and a course-over-ground vector with time ticks.
9. Records GPS tracks with one button, keeps recording with the screen off, and exports them as GPX; also overlays imported GPX tracks and waypoints.
10. Offers field hardening: a red/black night mode, a touch lock for rain and pockets, a GPS interval setting, and showing every map that covers the view at once (sheet quilting).

It is a backup and convenience tool, **not for primary navigation**, and says so on first launch and in Marine mode.

Additions agreed during planning (2026-12-04): the user-chosen Portolan folder (maps and tracks survive a reinstall), QR-code import, neatline cropping, sheet quilting, the Land/Marine profile, DDM for marine radio calls, COG vector, range/bearing tool, night mode and touch lock.

**Deferred (out of scope for this roadmap):** toggling the PDF's own optional-content layers (OCGs) — Android's `PdfRenderer` cannot switch them, and a renderer that can would cost the speed this app exists for; online basemaps under the PDFs; routes and AIS; iOS.

## Workspace And Git Rules

- Single Git repository at `/home/nathan/portolan`, branch `main`, remote `https://github.com/nlafevers/portolan`. There is no `AGENTS.md`; this section is the git policy.
- Every step ends with one commit made with the `conventional-committer` skill (`.agents/skills/conventional-committer/SKILL.md`). Suggested scopes: `build`, `pdf`, `geo`, `data`, `import`, `render`, `map`, `nav`, `track`, `settings`, `ui`, `docs`.
- Never commit `local.properties`, `build/`, `.gradle/`, `*.apk`, `.env`, or anything under `$HOME`. Step PT-0.2 adds these to `.gitignore`.
- Files under `.agents/`, `.claude/`, and `CLAUDE.md` are git-ignored on purpose; do not add them.
- Do not push unless the user asks.
- This roadmap is self-contained: no step reads, copies from or depends on any other repository or project. Everything a step needs is in this file or in this repository.

## How To Use This Roadmap

Implement with: `Use roadmap-implementer on @roadmap.md — implement the next incomplete step only.`

The skills this roadmap names (`roadmap-implementer`, `conventional-committer`) live in `.agents/skills/` of the local sandbox, which is git-ignored here. In any other environment, such as a cloud session, read them from the private repository [`nlafevers/agents`](https://github.com/nlafevers/agents), folder `.agents/skills/<name>/SKILL.md`, and follow them from there. Paths like `/home/nathan/portolan` then mean wherever that environment has cloned this repository.

Toolchain conventions used by every step (PT-0.1 installs them):

```bash
# All Gradle commands run from the repo root. If `./gradlew` or `java` is not found,
# the persistent env was not loaded — prefix with a login shell:
bash -l -c 'cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest'

# Expected environment (defined in /etc/sandbox-persistent.sh, installed by PT-0.1):
#   JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
#   ANDROID_HOME=$HOME/android-sdk   (/home/agent/android-sdk in the sandbox)
#   PATH includes $JAVA_HOME/bin and $ANDROID_HOME/cmdline-tools/latest/bin
```

- The standard per-step verification is `./gradlew assembleDebug testDebugUnitTest`. It compiles the app, runs KSP/Room codegen, and runs all JVM unit tests. `lint` runs only in the final phase.
- There is no emulator or device in the sandbox. Items marked **(manual, on device)** are for the user to check later and are **not** blocking for marking a step done.
- The sandbox reaches the internet through an HTTP proxy (PT-0.1 writes the proxy settings to `~/.gradle/gradle.properties`). `maven.google.com` is blocked, but Gradle's `google()` repository resolves to `https://dl.google.com/dl/android/maven2/`, which is allowed. Never add a test that needs the network.
- Kotlin source root is `app/src/main/java/com/portolan/app/`; unit tests live in `app/src/test/java/com/portolan/app/`; test fixtures live in `app/src/test/resources/fixtures/`. Package names mirror directories.
- Code under `com.portolan.app.domain` must have **zero** `android.*` / `androidx.*` imports so it runs in plain JVM unit tests. The PDF reader, georeferencing, tile math, formatting and GPX code all live there.
- Use JUnit 4 (`org.junit.Test`, `org.junit.Assert.*`) for tests.
- Only `material-icons-core` is available. Use only these icons: `Icons.Default.Add`, `Icons.AutoMirrored.Filled.ArrowBack`, `Check`, `Clear`, `Close`, `Delete`, `Done`, `Edit`, `Info`, `List`, `Menu`, `MoreVert`, `Place`, `Refresh`, `Search`, `Settings`, `Share`, `Star`, `Warning`. Do not add `material-icons-extended`. Where a step needs another glyph (crosshair, record dot, padlock, compass arrow), draw it as a small vector drawable in `app/src/main/res/drawable/` with plain `<path>` data.
- When a step says "write file X with the following content", the content is prescriptive; small naming/formatting deviations are fine, API shape is not.

## Design Decisions (recorded from the planning pass, 2026-12-04)

| Area | Decision |
| --- | --- |
| Toolchain | JDK 21, Android cmdline-tools `16111833`, `platforms;android-36`, `build-tools;36.0.0`, Gradle **8.14.5**, AGP **8.13.2**, Kotlin **2.3.21**, KSP **2.3.12**. `compileSdk 36`, `targetSdk 36`, `minSdk 26`. Java/Kotlin target 17. Do not move to AGP 9. |
| Libraries | Pinned set (Compose BOM `2026.06.00`, material3, core-ktx `1.18.0`, activity-compose `1.13.0`, lifecycle `2.10.0`, navigation-compose `2.9.8`, Room `2.8.5` (KSP), DataStore preferences `1.2.1`, MapLibre `org.maplibre.gl:android-sdk-opengl:13.6.1`, play-services-location `21.4.0`, kotlinx-serialization-json `1.10.0`, kotlinx-coroutines `1.10.2`, NanoHTTPD `2.3.1`, JUnit `4.13.2`) plus **Proj4J** `org.locationtech.proj4j:proj4j:1.5.0` and `proj4j-epsg:1.5.0` (Apache 2.0; the EPSG table is under the EPSG distribution licence). No PDF library: the app reads PDF objects itself (see *PDF reader*) and renders with the platform `android.graphics.pdf.PdfRenderer`. |
| Architecture | Single Gradle module `app`, package `com.portolan.app`, application id `com.portolan.app`. Kotlin + Jetpack Compose + Material 3, single `MainActivity`, MVVM (`ViewModel` + `StateFlow`), coroutines, **manual DI** through `AppContainer` held by `PortolanApplication` (no Hilt). Packages: `domain/pdf`, `domain/geo`, `domain/tiles`, `domain/nav`, `domain/gpx`, `data/...`, `ui/...`. MapLibre `MapView` hosted in Compose via `AndroidView`; all MapLibre calls funnel through `ui/map/MapController.kt`. |
| PDF reader | A small pure-Kotlin reader in `domain/pdf`, enough to find georeferencing, not to render: object syntax (null, booleans, numbers, strings, names, arrays, dictionaries, references, streams), classic xref tables with `/Prev` chains, **xref streams** (`/W`, `/Index`, PNG predictors) and **object streams** (`/Type /ObjStm`), `FlateDecode` via `java.util.zip.Inflater`, and the page tree with inherited `/MediaBox`, `/CropBox` and `/Rotate`. Reads through a `ByteSource` interface (random access by offset) so a 100 MB map is never loaded whole; tests use a `ByteArray` source, the app a `FileChannel` source. Encrypted PDFs (`/Encrypt` in the trailer) are reported as unsupported. A library (PdfBox-Android) was considered and rejected: its package names differ from desktop PDFBox, so the parser could not be unit-tested on the JVM, and it is several MB for a few dictionary lookups. |
| Georeferencing | Every encoding is reduced to one model: a list of **control points** (page point in unrotated PDF user space ↔ WGS 84 lat/lon) and a **neatline** polygon in page space. Page ↔ ground goes through the map's **own CRS**: a projective transform (homography; affine for an LGIDict `/CTM` or exactly 3 points) from page coordinates to that CRS's coordinates (metres when projected, lon/lat degrees when geographic), then Proj4J to WGS 84. A map is drawn linearly in its own CRS, so this is exact. (The first plan fitted page → Web Mercator directly; measured on the fixtures that puts the centre of a 15 × 20 km UTM sheet 12 m off, and the error grows with the square of the sheet size. Changed 2026-12-04, step PT-2.2a.) The WGS 84 control points are kept for display and tests. **ISO 32000** (`/VP` → `/Measure` `/Subtype /GEO`): control points from `GPTS` (lat, lon pairs, **latitude first**) and `LPTS` (unit square within the viewport `/BBox`, y up); neatline from `/Bounds` (default the whole BBox); the datum of `GPTS` is the `/GCS` datum. **OGC/TerraGo** (`/LGIDict`, dictionary or array): `/CTM [a b c d e f]` maps page to projected coordinates (`X = a·x + c·y + e`, `Y = b·x + d·y + f`); neatline from `/Neatline` (default the CropBox); control points are the neatline vertices pushed through the CTM and then the projection. When a page carries both encodings, ISO 32000 wins. When a page has several viewports or LGIDicts (insets), the one with the largest page area wins. |
| Projections | Proj4J. Resolve a CRS in this order: an `/EPSG` number; the last `AUTHORITY["EPSG","n"]` in a WKT string; otherwise translate WKT1 `PROJECTION`/`PARAMETER` values to a proj string for Transverse Mercator, Mercator (1SP/2SP), Lambert Conformal Conic (1SP/2SP), Albers and Polar Stereographic. LGIDict projection codes without WKT: `UT` (UTM with `/Zone`, `/Hemisphere`) and `GEODETIC`/`GEOGRAPHIC`; datum codes `WGE` → WGS 84, `NAR`/`NAR-C` → NAD83, `NAS`/`NAS-C` → NAD27. Anything else is "unsupported projection: <name>". **NAD27** is always resolved with `+ellps=clrk66 +towgs84=-8,160,176,0,0,0,0` (CONUS mean shift), because Proj4J's `+datum=NAD27` needs grid files it does not have; this is good to about 20 m (measured 18 m on the fixture) and the map is flagged `datumApproximate`. NAD83 is treated as WGS 84 (under 2 m in CONUS). |
| Rendering | At import, `PdfRenderer` renders the page once into a **page pyramid**: level 0 at 200 dpi (capped so the long side is at most 10 000 px), in horizontal bands of 512 px, cut into 512 × 512 tiles stored as WebP (lossy, quality 85) under `filesDir/maps/<id>/page/L<level>/<row>_<col>.webp`; each further level halves the previous one until the long side is at most 512 px. Rendering runs in an app-scope coroutine with progress in Room; a map left in `RENDERING` when the app starts is rendered again from scratch. The page pyramid is in unrotated page space; the renderer compensates for `/Rotate` itself. |
| Tiles on the map | A loopback **tile server** (`NanoHTTPD` bound to `127.0.0.1`, ephemeral port) serves Web Mercator XYZ tiles `GET /tiles/<mapId>/<crop>/<z>/<x>/<y>.png`, 256 px. A tile is made on first request by inverse-mapping each output pixel through `GeoReference.metersToPage` into the page pyramid (sampling grid every 16 px, bilinear inside cells), sampling the best level bilinearly, and making pixels outside the page (and, when `crop=1`, outside the neatline) transparent. Results are cached under `filesDir/maps/<id>/xyz/<crop>/<z>/<x>/<y>.png`. MapLibre shows each open map as a raster source with that tile URL template, `bounds` set to the map footprint and `maxzoom` from the page resolution. `res/xml/network_security_config.xml` allows cleartext to `127.0.0.1` only. |
| Map screen | No basemap: a plain background (`#EDE9E0`) under the map raster. MapLibre is used only for the camera, gestures and overlay layers. Overlays are drawn with circle, line and fill layers only — **never a `SymbolLayer`**, because the style has no glyph source; text lives in Compose UI. |
| Location | Play Services `FusedLocationProviderClient`, high accuracy, interval 1 s while the map is visible (configurable in Phase 8). Position dot, accuracy circle, center-on-me with follow mode (any pan gesture turns follow off). Screen stays on while a map is open (setting, default on). |
| Profiles and units | DataStore setting `profile` = `LAND` or `MARINE` (default `LAND`), switched by one chip on the map. Land: distance mi/ft or km/m (setting `landUnits`, default imperial), speed mph or km/h, coordinates per `landCoordinateFormat` = `UTM` (default), `MGRS`, `LATLON_DECIMAL` or `LATLON_DMS`. Marine: distance in NM with two decimals (metres below 0.1 NM), speed knots, coordinates always **DDM** (`44° 19.257′ N 071° 15.438′ W`). Internally everything is metres, metres per second and degrees. |
| Bearings | Setting `northReference` = `TRUE` (default) or `MAGNETIC`. `magnetic = (true − declination + 360) mod 360`, declination from `android.hardware.GeomagneticField` (WMM, offline) at the current position, behind a `DeclinationProvider` seam in `data/`. Every displayed bearing carries `°T` or `°M`. |
| Nav tools | **Range/bearing**: tap the map to set a target; a line from the position to it, and a panel with distance, bearing and ETE (only when SOG ≥ 0.5 m/s). The target persists until cleared. **COG vector**: when SOG ≥ 0.5 m/s, a dashed line along course over ground to the 30-minute point with ticks at 5, 15 and 30 minutes. COG and SOG come from `Location.bearing`/`speed`, smoothed over the last 5 fixes. Great-circle (haversine, R = 6 371 008.8 m) for distance and initial bearing. |
| Tracks | A foreground service (`foregroundServiceType="location"`) records fixes while a track is on, with the screen off. A point is kept when it is at least 5 m from the last kept point or 30 s after it, and its accuracy is under 50 m. Room tables `tracks` and `track_points`. Every finished track is written at once to `Tracks/<name>.gpx` in the Portolan folder (GPX 1.1, `trk/trkseg/trkpt` with `ele` and `time`), and a track in progress is flushed there every 5 minutes, so a crash or reinstall loses at most 5 minutes. Tracks can also be shared through the share sheet (`FileProvider`). GPX import copies the file to `Overlays/` in the Portolan folder and shows its tracks and waypoints as overlays (indexed in Room as `overlays`). |
| Import sources | `ACTION_SEND` and `ACTION_VIEW` for `application/pdf` (share from Drive, Gmail, Files), the Storage Access Framework picker, a web link (HTTPS download with progress), a QR code, and any PDF the user puts in the Portolan folder's `Maps/` subfolder (scanned at app start and on pull-to-refresh). Every import from outside the folder is **written into `Maps/`** first, named after the map's title. Duplicates are detected by SHA-256 of the file. |
| QR import | The **Google code scanner** (`com.google.android.gms:play-services-code-scanner`, `GmsBarcodeScanning` with `Barcode.FORMAT_QR_CODE`): Play services shows its own camera UI, so the app needs no camera permission and no CameraX. The scanned text is handled by `QrPayload.parse`: an `https:` URL is downloaded as a link import; `portolan://import?url=<https URL>` and QField's `qfield://local?import=<https URL>` are unwrapped to that URL; `http:` URLs are upgraded to `https:` once and refused if that fails; anything else (plain text, a CalTopo custom QR message) is shown to the user with a Copy button. When the URL answers with an HTML page instead of a PDF, the downloader looks in the page for links whose href ends in `.pdf` (first 5, same host first), tries each, and imports the first real PDF; otherwise it says "This QR code opens a web page, not a map file" with an Open in browser button. CalTopo's default PDF QR code is a short link to the PDF; a Pro user's custom QR text is not a map. The scanner module is requested at install through the manifest's `com.google.mlkit.vision.DEPENDENCIES` meta-data (`barcode_ui`); if it still isn't there and there is no network the app says "The QR scanner needs a connection the first time it is used." |
| Portolan folder | Chosen once at first launch with `OpenDocumentTree` (persisted URI permission), suggested as `Documents/Portolan`; the app creates `Maps/`, `Tracks/` and `Overlays/` in it and writes `portolan-settings.json` (the user's settings, as JSON) there whenever settings change. **The files in this folder are the source of truth**: Room is an index that can be rebuilt from them. After a reinstall (or on a new phone with the folder copied over), the user picks the same folder, the app reads `portolan-settings.json`, imports every PDF in `Maps/` (rendering them again), and lists every GPX in `Tracks/` and `Overlays/`. Renaming or deleting a map or track in the app renames or deletes its file (deleting asks first). A file removed from the folder outside the app marks its map "file missing" (it still displays from its tiles until the user removes it). Android's private app storage (`filesDir`) holds only rebuildable data: the page pyramid, the tile cache and the Room database. Settings → "Portolan folder" can point at another folder, which is then scanned; nothing is moved automatically. Android Auto Backup is left on for the database and settings only (`dataExtractionRules` exclude `maps/`). |
| Persistence | Room DB `portolan.db` (tables `maps`, `tracks`, `track_points`, `overlays`), DataStore preferences for settings (mirrored to `portolan-settings.json`), the current range/bearing target and the Portolan folder URI. Each map row stores its file's document URI in the Portolan folder; the PDF is read in place through `ContentResolver.openFileDescriptor`, never copied into private storage. |
| Night mode | Raster paint on every map layer: `raster-brightness-max 0.45`, `raster-saturation -0.6`, plus a full-screen Compose overlay `Color(0x99FF0000)` drawn with `BlendMode.Multiply`, and a dark Material colour scheme. Toggle on the map's overflow menu. |
| Touch lock | A lock button covers the map with a transparent layer that consumes every touch; GPS, the track and screen-on carry on. Unlock by holding the padlock for 1.5 s or pressing Volume Down twice within 1 s. |
| Quilting | With the setting on (default on), every READY map whose footprint intersects the view is drawn: larger-scale maps (smaller ground area) above smaller-scale ones, the opened map always on top. When the position leaves the opened map and is inside another, a snackbar offers "Switch to <title>". |
| Safety | A first-launch screen and a one-line banner the first time Marine is chosen: "Portolan is a backup. It is not certified for navigation. Carry official charts and instruments." Accepting is stored in DataStore. |
| Defaults | Land profile, imperial, UTM, true north, screen on, quilting on, crop on. Default camera before any map: the user's position if known, else lat 39.5, lon −98.35, zoom 3. |

## Phase 0: Toolchain And Project Skeleton

Goal: the sandbox builds an empty Compose app called Portolan and runs JVM unit tests, using the pinned toolchain.

- [x] **PT-0.1** Install JDK 21 and the Android SDK in the sandbox and persist the environment (Commit: none, environment only)
  - **Repos:** none (environment only; nothing to commit)
  - **Read:** /etc/sandbox-persistent.sh
  - **Edit:** /etc/sandbox-persistent.sh, ~/.gradle/gradle.properties
  - **Instructions:**
    1. Run the Verify command first. If every check already passes, the step is done; change nothing. Otherwise do the rest, skipping any part that is already in place.
    2. Install packages: `sudo apt-get update && sudo apt-get install -y openjdk-21-jdk-headless unzip zip`.
    3. Install the Android command-line tools:
       ```bash
       mkdir -p "$HOME/android-sdk/cmdline-tools"
       curl -fsSL -o /tmp/cmdline-tools.zip https://dl.google.com/android/repository/commandlinetools-linux-16111833_latest.zip
       rm -rf /tmp/cmdline-tools && unzip -q /tmp/cmdline-tools.zip -d /tmp/cmdline-tools
       mv /tmp/cmdline-tools/cmdline-tools "$HOME/android-sdk/cmdline-tools/latest"
       ```
    4. Accept licences and install the SDK packages (the proxy settings in `JAVA_TOOL_OPTIONS` are honoured by `sdkmanager`):
       ```bash
       export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME="$HOME/android-sdk"
       yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses > /dev/null
       $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0"
       ```
    5. Append this block to `/etc/sandbox-persistent.sh` (it is sourced before every shell command; write the real absolute home directory instead of `$HOME` if the file is read by another user). The `case` guard keeps `PATH` from growing; do **not** guard with a flag variable, because the harness keeps exported variables between commands but resets `PATH`. Never add shell-completion scripts to this file.
       ```bash
       export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
       export ANDROID_HOME="$HOME/android-sdk"
       export ANDROID_SDK_ROOT=$ANDROID_HOME
       case ":$PATH:" in *":$JAVA_HOME/bin:"*) ;; *) export PATH=$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH ;; esac
       ```
    6. Create `~/.gradle/gradle.properties` with the proxy taken from `echo "$JAVA_TOOL_OPTIONS"` (expected host `gateway.docker.internal`, port `3128`):
       ```properties
       systemProp.http.proxyHost=gateway.docker.internal
       systemProp.http.proxyPort=3128
       systemProp.https.proxyHost=gateway.docker.internal
       systemProp.https.proxyPort=3128
       systemProp.http.nonProxyHosts=localhost|127.*|[::1]|gateway.docker.internal
       org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8
       ```
  - **Verify:** `bash -l -c 'java -version 2>&1 | grep -v "Picked up" | head -1; echo JAVA_HOME=$JAVA_HOME; which sdkmanager; sdkmanager --list_installed 2>/dev/null | grep -E "platforms[;/]android-36|build-tools[;/]36.0.0|platform-tools"'` (a self-updated `sdkmanager` prints `/`-delimited package names, hence `[;/]`)
  - **Done when:** `java -version` reports 21.x; `JAVA_HOME` points at the JDK 21 directory; `which sdkmanager` resolves under `$ANDROID_HOME/cmdline-tools/latest/bin`; the three SDK packages are listed; `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest` passes in a fresh login shell (the Phase 0 build files are already committed).

- [x] **PT-0.2** Create the Gradle wrapper, root build files, version catalog and gitignore (Commit: 4e15a15)
  - **Repos:** portolan
  - **Read:** none (completed; the committed files are authoritative)
  - **Edit:** gradlew, gradlew.bat, gradle/wrapper/gradle-wrapper.jar, gradle/wrapper/gradle-wrapper.properties, settings.gradle.kts, build.gradle.kts, gradle.properties, gradle/libs.versions.toml, .gitignore
  - **Instructions:**
    1. Create (completed; now committed): `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`, `gradle/wrapper/gradle-wrapper.properties` (Gradle 8.14.5), `build.gradle.kts`, `gradle.properties`, `.gitignore`.
    2. Create `settings.gradle.kts` and set `rootProject.name` to `"portolan"`.
    3. Create `gradle/libs.versions.toml` with the pinned versions in the design table and these Proj4J entries:
       ```toml
       [versions]
       proj4j = "1.5.0"

       [libraries]
       proj4j = { group = "org.locationtech.proj4j", name = "proj4j", version.ref = "proj4j" }
       proj4j-epsg = { group = "org.locationtech.proj4j", name = "proj4j-epsg", version.ref = "proj4j" }
       ```
       (alongside every other pinned library, including `nanohttpd`).
    4. Make `gradlew` executable (`chmod +x gradlew`, and `git update-index --chmod=+x gradlew` after adding).
  - **Verify:** `cd /home/nathan/portolan && ./gradlew --version`
  - **Done when:** the wrapper reports Gradle 8.14.5; `git status` shows no build output.

- [x] **PT-0.3** Add the `app` module with an empty Compose screen and a smoke test (Commit: 5876c4a)
  - **Repos:** portolan
  - **Read:** none (completed; the committed files are authoritative)
  - **Edit:** app/build.gradle.kts, app/src/main/AndroidManifest.xml, app/src/main/java/com/portolan/app/PortolanApplication.kt, app/src/main/java/com/portolan/app/AppContainer.kt, app/src/main/java/com/portolan/app/MainActivity.kt, app/src/main/java/com/portolan/app/ui/theme/Theme.kt, app/src/main/res/values/strings.xml, app/src/main/res/xml/network_security_config.xml, app/src/main/res/xml/file_paths.xml, launcher icon resources, app/src/test/java/com/portolan/app/SmokeTest.kt
  - **Instructions:**
    1. `app/build.gradle.kts`: `namespace` and `applicationId` `com.portolan.app`, every pinned plugin and dependency from the design table, plus `implementation(libs.proj4j)` and `implementation(libs.proj4j.epsg)`.
    2. Manifest: permissions `INTERNET`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`, `WAKE_LOCK`. Application `android:name=".PortolanApplication"`, label `Portolan`, `android:networkSecurityConfig="@xml/network_security_config"`. `MainActivity` exported with the launcher intent filter, `launchMode="singleTask"`, and `configChanges="orientation|screenSize|keyboardHidden"`. A `FileProvider` with authority `${applicationId}.fileprovider` and `@xml/file_paths`.
    3. `network_security_config.xml`: base config cleartext not permitted; a `domain-config cleartextTrafficPermitted="true"` for `127.0.0.1` only.
    4. `file_paths.xml`: `<cache-path name="exports" path="exports/" />`.
    5. `PortolanApplication` creates `AppContainer` (empty for now). `MainActivity` sets a Compose `PortolanTheme { Text("Portolan") }`. `Theme.kt` holds light and dark Material 3 colour schemes and a `nightMode: Boolean` parameter (used in Phase 8).
    6. Launcher icon: a simple vector (a compass rose or a north arrow over a chart square) as an adaptive icon in `mipmap-anydpi-v26`.
    7. `SmokeTest`: `assertEquals(4, 2 + 2)`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build succeeds and `SmokeTest` passes; **(manual, on device)** the app launches and shows "Portolan".

- [x] **PT-0.4** Add the GeoPDF test fixtures and the fixture generator (Commit: 247fbfb)
  - **Repos:** portolan
  - **Read:** app/src/test/resources/fixtures/README.md (already in the repo from the planning pass)
  - **Edit:** none, unless a file is missing
  - **Instructions:**
    1. The planning pass committed `app/src/test/resources/fixtures/` (eleven small PDFs, `expected.json`, `README.md`) and `tools/make_fixtures.py`. Confirm they are present and that Gradle puts `src/test/resources` on the unit-test classpath (it does by default).
    2. Add `app/src/test/java/com/portolan/app/Fixtures.kt` with `object Fixtures { fun bytes(name: String): ByteArray; val expected: JsonObject }` reading through `javaClass.getResourceAsStream("/fixtures/$name")` and kotlinx-serialization.
    3. Add `FixturesTest`: every PDF named in `expected.json` loads and starts with `%PDF-`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `FixturesTest` passes.

Acceptance criteria for Phase 0:

- `./gradlew assembleDebug testDebugUnitTest` passes from a clean clone.
- The app id is `com.portolan.app` and no names from other projects remain anywhere in the repository.

## Phase 1: PDF Object Reader

Goal: pure-Kotlin code that opens any normal PDF by random access and returns its page dictionaries, so georeferencing can be read without rendering.

- [x] **PT-1.1** Implement byte sources, the lexer and the object model (Commit: fcc9098)
  - **Repos:** portolan
  - **Read:** none
  - **Edit:** app/src/main/java/com/portolan/app/domain/pdf/ByteSource.kt, app/src/main/java/com/portolan/app/domain/pdf/PdfObject.kt, app/src/main/java/com/portolan/app/domain/pdf/PdfLexer.kt, app/src/main/java/com/portolan/app/domain/pdf/PdfObjectParser.kt, app/src/test/java/com/portolan/app/domain/pdf/PdfObjectParserTest.kt
  - **Instructions:**
    1. `ByteSource`: `interface ByteSource : java.io.Closeable { val size: Long; fun read(offset: Long, length: Int): ByteArray }` with `class ByteArraySource(bytes: ByteArray)` and `class ChannelByteSource(channel: java.nio.channels.FileChannel)` (positional reads; on Android the channel comes from `FileInputStream(parcelFileDescriptor.fileDescriptor).channel`; `java.io` and `java.nio` are allowed in `domain`).
    2. `PdfObject`: `sealed interface PdfObject` with `PdfNull`, `PdfBool(value)`, `PdfInt(value: Long)`, `PdfReal(value: Double)`, `PdfString(bytes: ByteArray)` (with `text()` decoding PDFDocEncoding/UTF-16BE BOM), `PdfName(value: String)` (with `#xx` escapes decoded), `PdfArray(items: List<PdfObject>)`, `PdfDict(map: Map<String, PdfObject>)`, `PdfRef(num: Int, gen: Int)`, `PdfStream(dict: PdfDict, dataOffset: Long, length: Long)`. Helpers: `PdfObject.asNumber(): Double?`, `PdfDict.get(name)`, `PdfDict.name(key)`, `PdfDict.numbers(key): DoubleArray?`.
    3. `PdfLexer` over a window of bytes: whitespace and `%` comments, numbers, literal strings with nesting and escapes (`\n \r \t \b \f \( \) \\ \ddd`, line continuation), hex strings, names, `[ ] << >>`, keywords (`true false null obj endobj stream endstream R xref trailer startxref`).
    4. `PdfObjectParser.parse(bytes, offset): Pair<PdfObject, Int>` returns the object and the offset after it, recognising `n g R`. For `n g obj … endobj` with a stream, return `PdfStream` whose `dataOffset` is after the EOL following `stream`; `length` comes from `/Length` (resolved later if it is a reference).
    5. Tests: parse `<< /Type /Page /MediaBox [0 0 612 792] /Rotate 90 /VP [7 0 R] >>`; literal string `(a\(b\)c\101)` → bytes `a(b)cA`; hex `<48656C6C6F>` → `Hello`; name `/A#20B` → `A B`; nested arrays and dicts; reals `-.5` and `3.`; a stream object header.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `PdfObjectParserTest` passes; no `android.*` imports in `domain/pdf`.

- [x] **PT-1.2** Implement the document reader: xref tables, xref streams, object streams, Flate and the page tree (Commit: fce58fa)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/pdf/*.kt, app/src/test/resources/fixtures/README.md
  - **Edit:** app/src/main/java/com/portolan/app/domain/pdf/PdfDocument.kt, app/src/main/java/com/portolan/app/domain/pdf/Filters.kt, app/src/main/java/com/portolan/app/domain/pdf/PdfPage.kt, app/src/main/java/com/portolan/app/domain/pdf/PdfException.kt, app/src/test/java/com/portolan/app/domain/pdf/PdfDocumentTest.kt
  - **Instructions:**
    1. `PdfException(message)` and `UnsupportedPdfException(message)`.
    2. `Filters.decode(dict, raw)`: `FlateDecode` via `java.util.zip.Inflater`, with PNG predictors (`/DecodeParms /Predictor 10–15 /Columns n`, filter types 0–4 per row) and TIFF predictor 2 rejected as unsupported; no filter returns raw bytes; any other filter throws `UnsupportedPdfException`.
    3. `PdfDocument.open(source: ByteSource)`: find `startxref` in the last 1 024 bytes; read the xref section there. A classic `xref` table fills an offset map (`num → offset`) and its `trailer`; a cross-reference **stream** (`/Type /XRef`) is decoded with `/W` and `/Index` (default `[0 Size]`) and gives type-1 entries (offset) and type-2 entries (object stream number, index). Follow `/Prev` (and `/XRefStm` in hybrid files); entries found first win. If `startxref` is missing or broken, rebuild by scanning the file for `n g obj`.
    4. `resolve(obj)`: follows references; type-2 objects are read from the decoded object stream (`/N` pairs of `num offset` before `/First`), cached per object stream. `/Length` given as a reference is resolved before reading stream data. `streamData(stream): ByteArray` returns decoded bytes.
    5. If the trailer has `/Encrypt`, throw `UnsupportedPdfException("encrypted PDF")`.
    6. `pageCount` and `page(index): PdfPage` walk `/Root → /Pages` (`/Kids`, `/Type /Pages | /Page`); `PdfPage(dict, mediaBox: DoubleArray, cropBox: DoubleArray, rotate: Int)` with `/MediaBox`, `/CropBox` (default MediaBox) and `/Rotate` (default 0, normalised to 0/90/180/270) inherited from ancestors. `info(): Map<String,String>` returns `/Info` text fields (`Title`, `Creator`, `Producer`).
    7. Tests with the fixtures: `iso32000_utm19.pdf` and `iso32000_utm19_objstm.pdf` (xref stream + object streams) both open, have 1 page, MediaBox `[0 0 300 400]`, and the page dict has key `VP`; `iso32000_utm19_rotate90.pdf` has `rotate == 90`; `iso32000_utm19_margin.pdf` has MediaBox `[0 0 372 472]`; a truncated copy of a fixture (drop the last 200 bytes) still opens through the rebuild path; a hand-written trailer with `/Encrypt` throws `UnsupportedPdfException`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `PdfDocumentTest` passes.

Acceptance criteria for Phase 1:

- Every fixture opens; classic and stream cross-reference files give identical page dictionaries.
- Opening reads only what it needs (no `readAllBytes` of the file in `ChannelByteSource`).

## Phase 2: Georeferencing

Goal: pure-Kotlin code that turns a GeoPDF page into control points, a neatline and a page ↔ WGS 84 transform, for both encodings.

- [x] **PT-2.1** Implement Web Mercator, the homography and the georeference model (Commit: 91f291d)
  - **Repos:** portolan
  - **Read:** none
  - **Edit:** app/src/main/java/com/portolan/app/domain/geo/LatLon.kt, app/src/main/java/com/portolan/app/domain/geo/WebMercator.kt, app/src/main/java/com/portolan/app/domain/geo/Homography.kt, app/src/main/java/com/portolan/app/domain/geo/GeoReference.kt, app/src/test/java/com/portolan/app/domain/geo/HomographyTest.kt
  - **Instructions:**
    1. `data class LatLon(val lat: Double, val lon: Double)`, `data class PagePoint(val x: Double, val y: Double)` (PDF user space, y up, unrotated).
    2. `WebMercator`: `R = 6378137.0`; `toMeters(LatLon)`, `toLatLon(x, y)`.
    3. `Homography(h: DoubleArray /* 9, row-major, h[8] = 1 */)` with `apply(x, y)` and `inverse()`. `Homography.fit(src: List<Pair<Double,Double>>, dst: …)`: direct linear transform with Hartley normalisation, least squares over ≥ 4 points (solve the 8 × 8 normal equations with partial-pivot Gaussian elimination; no library). Throw if fewer than 4 points or degenerate.
    4. `data class GeoReference(val controlPoints: List<Pair<PagePoint, LatLon>>, val neatline: List<PagePoint>, val crsName: String, val encoding: Encoding /* ISO32000, OGC_BP */, val datumApproximate: Boolean)` with lazily fitted `pageToMeters`/`metersToPage` homographies, `pageToLatLon(p)`, `latLonToPage(ll)`, `footprint(): List<LatLon>` (neatline corners mapped), `contains(ll): Boolean` (point in neatline polygon in page space), and `metersPerPagePoint(): Double` (mean ground metres per PDF point at the neatline centre, used to choose zoom levels). Serializable with kotlinx-serialization (stored in Room as JSON).
    5. Tests: a pure scale+offset maps exactly; a known projective case round-trips within 1e-9; fitting 4 exact points reproduces a 5th; fewer than 4 points throws.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `HomographyTest` passes.

- [x] **PT-2.2** Resolve coordinate systems with Proj4J (Commit: 1537ac9)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/geo/LatLon.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/geo/CrsResolver.kt, app/src/main/java/com/portolan/app/domain/geo/WktToProj.kt, app/src/test/java/com/portolan/app/domain/geo/CrsResolverTest.kt
  - **Instructions:**
    1. `class ResolvedCrs(val name: String, val crs: org.locationtech.proj4j.CoordinateReferenceSystem, val isGeographic: Boolean, val datumApproximate: Boolean)` with `toWgs84(x, y): LatLon` (Proj4J `BasicCoordinateTransform` to `EPSG:4326`; for geographic input x = lon, y = lat).
    2. `CrsResolver.fromEpsg(code)`, `fromWkt(wkt)`, `fromLgiProjection(dict: PdfDict)`, following the *Projections* design row: EPSG number first; else the last `AUTHORITY["EPSG","n"]` in the WKT; else `WktToProj` (Transverse_Mercator, Mercator_1SP/2SP, Lambert_Conformal_Conic_1SP/2SP, Albers_Conic_Equal_Area, Polar_Stereographic; `SPHEROID` → `+a +rf`; `TOWGS84` kept; units metre/foot/US survey foot via `+to_meter`). LGIDict without WKT: `UT` → `+proj=utm +zone=<Zone> [+south]`, `GEODETIC`/`GEOGRAPHIC` → `+proj=longlat`, datum codes as in the design row.
    3. Any CRS whose datum is NAD27 (EPSG 4267, 267xx, 32xxx state plane NAD27, WKT datum names containing `1927` or `North_American_Datum_1927`, LGIDict `NAS`/`NAS-C`) is rebuilt as the same projection with `+ellps=clrk66 +towgs84=-8,160,176,0,0,0,0` and `datumApproximate = true`.
    4. Unknown → `UnsupportedProjectionException(name)`.
    5. Tests (values measured in the planning pass with Proj4J 1.5.0 against GDAL/PROJ): EPSG 26919 at (320000, 4910000) → 44.32095854, −71.25730332 (±1e-6); EPSG 3395 at (−7930000, 5490000) → 44.35073326, −71.23640203 (±1e-6); EPSG 26719 at (320000, 4910000) → within 25 m of 44.3229873, −71.25692911 and `datumApproximate`; the GDAL WKT from `ogcbp_utm19.pdf` resolves to EPSG 26919; a WKT with no AUTHORITY for UTM zone 19N NAD83 gives the same point within 0.01 m; `ProjectionType (XX)` throws.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `CrsResolverTest` passes.

- [x] **PT-2.2a** Transform through the map's own CRS instead of a page → Web Mercator homography (Commit: 0c9bf17)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/geo/LatLon.kt, app/src/main/java/com/portolan/app/domain/geo/WebMercator.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/geo/Homography.kt, app/src/main/java/com/portolan/app/domain/geo/GeoReference.kt, app/src/main/java/com/portolan/app/domain/geo/CrsResolver.kt, app/src/test/java/com/portolan/app/domain/geo/HomographyTest.kt, app/src/test/java/com/portolan/app/domain/geo/CrsResolverTest.kt, app/src/test/java/com/portolan/app/domain/geo/GeoReferenceTest.kt
  - **Why:** a PDF map is drawn linearly in its own CRS. The PT-2.1 model fitted a 4-point homography from the page straight to Web Mercator, which puts the centre of the 15 × 20 km UTM fixture 12 m off (14 m for the lat/lon fixture), and the error grows with the square of the sheet size. See the *Georeferencing* design row.
  - **Instructions:**
    1. `Homography`: add `Homography.affine(a, b, c, d, e, f)` using the PDF CTM convention (`X = a·x + c·y + e`, `Y = b·x + d·y + f`), and `Homography.fitAffine(src, dst)` (least squares over ≥ 3 points; throw if fewer or collinear). Keep `fit`.
    2. `ResolvedCrs`: add `val projString: String` (the Proj4J parameter string that recreates `crs`, including the NAD27 `+ellps=clrk66 +towgs84=…` rebuild), `fromWgs84(ll: LatLon): Pair<Double, Double>` (inverse of `toWgs84`) and `project(lon: Double, lat: Double): Pair<Double, Double>` (from the CRS's own geographic datum to its coordinates: Proj4J transform from `crs.createGeographic()` to `crs`; identity when `isGeographic`). Add `CrsResolver.fromProj(name: String, projString: String, datumApproximate: Boolean): ResolvedCrs`. All `ResolvedCrs` methods must be thread-safe (tiles are made on several threads).
    3. `GeoReference` becomes `@Serializable data class GeoReference(val controlPoints: List<Pair<PagePoint, LatLon>>, val neatline: List<PagePoint>, val crsName: String, val crsProj: String, val pageToCrs: List<Double> /* 9 values, row-major homography page → CRS coordinates; geographic CRS: x = lon, y = lat */, val encoding: Encoding, val datumApproximate: Boolean)`. `@Transient` lazies in the class body: the `Homography`, its inverse, and the `ResolvedCrs` from `CrsResolver.fromProj(crsName, crsProj, datumApproximate)`. Remove the `pageToMeters`/`metersToPage` homography properties.
       - `pageToLatLon(p)` = homography to CRS coordinates, then `toWgs84`. `latLonToPage(ll)` = `fromWgs84`, then the inverse homography.
       - `metersToPage(mx: Double, my: Double): PagePoint` = `WebMercator.toLatLon`, then `latLonToPage` (used by `TileWarp` in PT-4.1).
       - `footprint()` and `contains(ll)` keep their meaning. `metersPerPagePoint()` = mean haversine ground distance of a 1-point step in x and in y at the neatline centre.
       - `controlPoints` stay WGS 84, for display and tests; they no longer drive the transform.
    4. Companion factories (both copy `crs.name`, `crs.projString`, `crs.datumApproximate`):
       - `fromCrsPoints(page: List<PagePoint>, crsPoints: List<Pair<Double, Double>>, crs: ResolvedCrs, neatline: List<PagePoint>, encoding: Encoding)`: `Homography.fit` for ≥ 4 points, `fitAffine` for exactly 3, else throw; `controlPoints` = each page point with `crs.toWgs84` of its CRS point.
       - `fromTransform(pageToCrs: Homography, crs: ResolvedCrs, neatline: List<PagePoint>, encoding: Encoding)`: `controlPoints` = the neatline vertices plus the neatline centroid, each mapped through `pageToLatLon`.
    5. Tests:
       - `HomographyTest`: `affine` maps exactly; `fitAffine` recovers a known affine from 3 points; fewer than 3 throws. Update or move the existing `GeoReference` tests to the new model.
       - `CrsResolverTest`: `fromWgs84` round-trips EPSG 26919 at (320000, 4910000) within 1e-3 m; `project(−71.25730332, 44.32095854)` on EPSG 26919 gives (320000, 4910000) within 0.01 m; `fromProj(name, crs.projString, …)` gives the same `toWgs84` result as the original for EPSG 26919 and for the NAD27 EPSG 26719.
       - `GeoReferenceTest`: the UTM fixture sheet is 50 m per PDF point with its top-left corner (page (0, 400)) at (320000, 4910000) in EPSG 26919, i.e. `Homography.affine(50.0, 0.0, 0.0, 50.0, 320000.0, 4890000.0)`. A `GeoReference` from `fromTransform` with that affine and neatline `(0,0) (300,0) (300,400) (0,400)` maps every point of `iso32000_utm19.pdf` in `app/src/test/resources/fixtures/expected.json` (including the centre (150, 200) → 44.23281153, −71.1600171) within **0.05 m** (haversine); `latLonToPage` round-trips within 1e-6 pt; a JSON round trip gives the same `pageToLatLon`; `contains` is true at the centre and false 1 km outside; `metersPerPagePoint()` is within 1 % of 50 × the UTM scale factor (use 50 ± 0.5).
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `HomographyTest`, `CrsResolverTest` and `GeoReferenceTest` pass; `GeoReference` has no `pageToMeters` property.

- [x] **PT-2.3** Read ISO 32000 georeferencing (Commit: f6377eb)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/pdf/PdfDocument.kt, app/src/main/java/com/portolan/app/domain/geo/*.kt, app/src/test/resources/fixtures/README.md
  - **Edit:** app/src/main/java/com/portolan/app/domain/geo/Iso32000Reader.kt, app/src/test/java/com/portolan/app/domain/geo/Iso32000ReaderTest.kt
  - **Instructions:**
    1. `Iso32000Reader.read(doc, page): GeoReference?`: for each `/VP` entry (resolve references) with `/Measure` of `/Subtype /GEO`, take `/BBox [x0 y0 x1 y1]`, `GPTS` (pairs **lat, lon**), `LPTS` (pairs in the unit square of the BBox, y up; default the same as `/Bounds` when absent), `/Bounds` (unit-square polygon; default `0 0 0 1 1 1 1 0`) and `/GCS`.
    2. Page point for an LPTS pair: `x = x0 + lx·(x1 − x0)`, `y = y0 + ly·(y1 − y0)`. Resolve `/GCS` with `CrsResolver` (`/EPSG` first, else `/WKT`; NAD27 rule applies); no `/GCS` → `fromEpsg(4326)`. GPTS lat/lon are in the GCS's own geographic datum: turn each into CRS coordinates with `crs.project(lon, lat)` (identity for a geographic GCS), then build with `GeoReference.fromCrsPoints(pagePoints, crsPoints, crs, neatline, Encoding.ISO32000)`. Do not reduce the GCS to its geographic base: the fit must be linear in the map's own CRS.
    3. Neatline: `/Bounds` points mapped into page space the same way.
    4. Choose the viewport with the largest BBox area. Return `null` when there is no GEO measure.
    5. Tests over `expected.json` for `iso32000_utm19.pdf`, `iso32000_utm19_margin.pdf`, `iso32000_utm19_objstm.pdf`, `iso32000_geographic.pdf`, `iso32000_mercator.pdf`: for every listed point, `pageToLatLon(PagePoint(pageX, pageY))` is within **2 m** of `lat, lon` (use haversine); the margin fixture's neatline is the square `36..336 × 36..436`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `Iso32000ReaderTest` passes.

- [x] **PT-2.4** Read OGC/TerraGo `LGIDict` georeferencing (Commit: 06a6b35)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/geo/Iso32000Reader.kt, app/src/main/java/com/portolan/app/domain/geo/CrsResolver.kt, app/src/main/java/com/portolan/app/domain/geo/GeoReference.kt, app/src/main/java/com/portolan/app/domain/geo/Homography.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/geo/LgiDictReader.kt, app/src/test/java/com/portolan/app/domain/geo/LgiDictReaderTest.kt
  - **Instructions:**
    1. `LgiDictReader.read(doc, page): GeoReference?`: `/LGIDict` may be a dictionary or an array of them; take the one whose neatline has the largest area.
    2. Transform: `/CTM [a b c d e f]` → `Homography.affine(a, b, c, d, e, f)` (`X = a·x + c·y + e`, `Y = b·x + d·y + f`). If `/CTM` is missing and `/Registration` (array of `[pageX pageY X Y]` quadruples) has ≥ 3 entries, use `Homography.fitAffine` instead.
    3. Neatline: `/Neatline` as x y pairs in page space; default the CropBox rectangle.
    4. CRS from `/Projection` through `CrsResolver.fromLgiProjection` (`/WKT` when present, else the codes). Build with `GeoReference.fromTransform(transform, crs, neatline, Encoding.OGC_BP)`, whose control points are the neatline vertices plus the centroid in WGS 84.
    5. Tests over `expected.json` for `ogcbp_utm19.pdf` and `ogcbp_utm19_margin.pdf` within **2 m**, and `ogcbp_nad27.pdf` within **25 m** with `datumApproximate == true`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `LgiDictReaderTest` passes.

- [x] **PT-2.5** Add the `GeoPdfInspector` facade (Commit: b140ab9)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/geo/*.kt, app/src/main/java/com/portolan/app/domain/pdf/PdfDocument.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/geo/GeoPdfInspector.kt, app/src/test/java/com/portolan/app/domain/geo/GeoPdfInspectorTest.kt
  - **Instructions:**
    1. `sealed interface InspectResult` with `Georeferenced(pageIndex: Int, geo: GeoReference, cropBox: DoubleArray, rotate: Int, title: String?)`, `NotGeoreferenced`, `Unsupported(reason: String)`.
    2. `GeoPdfInspector.inspect(source: ByteSource)`: open the document; look at pages in order and return the first georeferenced one (ISO 32000 first, then LGIDict); `title` is `/Info /Title` when it is not blank. Map `UnsupportedPdfException` and `UnsupportedProjectionException` to `Unsupported` with a human sentence ("This PDF is encrypted.", "This map uses a projection Portolan can't read yet: <name>.").
    3. Tests: every georeferenced fixture returns `Georeferenced`; `both_utm19.pdf` returns `ISO32000` and its points agree with `ogcbp_utm19.pdf` within 1 m; `iso32000_utm19_rotate90.pdf` returns `rotate == 90` and the same control points as the unrotated file; `not_georeferenced.pdf` returns `NotGeoreferenced`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `GeoPdfInspectorTest` passes.

- [x] **PT-2.6** Harden the inspector and cover the untested reader paths (Commit: a431351)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/geo/GeoPdfInspector.kt, app/src/main/java/com/portolan/app/domain/geo/LgiDictReader.kt, app/src/main/java/com/portolan/app/domain/pdf/PdfDocument.kt, app/src/main/java/com/portolan/app/domain/pdf/PdfException.kt, app/src/main/java/com/portolan/app/domain/pdf/ByteSource.kt, app/src/main/java/com/portolan/app/domain/geo/GeoReference.kt, app/src/test/java/com/portolan/app/domain/geo/Iso32000ReaderTest.kt, app/src/test/resources/fixtures/README.md
  - **Edit:** app/src/main/java/com/portolan/app/domain/geo/GeoPdfInspector.kt, app/src/test/java/com/portolan/app/domain/pdf/MiniPdf.kt, app/src/test/java/com/portolan/app/domain/pdf/PdfDocumentTest.kt, app/src/test/java/com/portolan/app/domain/geo/LgiDictReaderTest.kt, app/src/test/java/com/portolan/app/domain/geo/GeoPdfInspectorTest.kt
  - **Why:** a damaged or non-PDF file made `GeoPdfInspector.inspect` throw a plain `PdfException` (or an `IOException`) instead of returning a result, so every import path would have to catch it. Five paths also had no fixture: hybrid xref (`/XRefStm`), the encrypted → `Unsupported` mapping, an LGIDict array, LGIDict numbers stored as strings, and `/Registration` instead of `/CTM`.
  - **Instructions:**
    1. `InspectResult` gains `data class Unreadable(val reason: String)`. In `inspect`, after the existing `UnsupportedPdfException` and `UnsupportedProjectionException` mappings, map any other `PdfException` and any `java.io.IOException` to `Unreadable("This file isn't a readable PDF.")`. Keep closing the source in every case. Other exceptions still propagate (they are bugs).
    2. Add the test-only builder `MiniPdf` (package `com.portolan.app.domain.pdf`, test sources): add objects as PDF source text (`obj(num, "<< … >>")`, `stream(num, dictText, bytes)` with no filter), set the trailer entries, and `build(xref = TABLE | STREAM | HYBRID): ByteArray` writing the header, the objects with exact byte offsets, and the cross-reference: a classic table, an uncompressed `/Type /XRef` stream (`/W [1 4 2]`), or a hybrid file (classic table plus a trailer `/XRefStm` pointing to an xref stream that holds some of the objects). Optionally put chosen objects in an uncompressed object stream (`/Type /ObjStm`) for the STREAM and HYBRID forms. The reader accepts streams with no filter, so nothing needs compressing.
    3. `PdfDocumentTest`: a `MiniPdf` with a one-page tree opens with each of the three xref forms, without the rebuild path (`rebuilt == false`); in the HYBRID form, an object found only through `/XRefStm` (inside an object stream) resolves.
    4. `LgiDictReaderTest`, using the UTM fixture's known transform (50 m per PDF point, `X = 50·x + 320000`, `Y = 50·y + 4890000`, EPSG 26919, page 300 × 400) and checking the six `iso32000_utm19.pdf` points in `expected.json` within **2 m**:
       - a `/CTM` written as strings (`[(50) (0) (0) (50) (320000) (4890000)]`) and a `/Neatline` written as strings;
       - an `/LGIDict` **array** of two dictionaries, a small inset (neatline 10 × 10 pt, a different CTM) and the full map; the full map wins;
       - no `/CTM` but a `/Registration` of four `[pageX pageY X Y]` quadruples at the corners (as numbers or strings); fitted as an affine.
       - The `/Projection` dictionary can be `<< /Type /Projection /ProjectionType (UT) /Zone 19 /Hemisphere (N) /Datum (NAR) >>` (no WKT).
    5. `GeoPdfInspectorTest`: a `MiniPdf` with `/Encrypt` in the trailer returns `Unsupported("This PDF is encrypted.")`; random bytes, an empty file and a file that is only `%PDF-1.7` return `Unreadable`; a `MiniPdf` whose LGIDict uses `/ProjectionType (XX)` returns `Unsupported` naming the projection.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `PdfDocumentTest`, `LgiDictReaderTest` and `GeoPdfInspectorTest` pass; `inspect` never throws `PdfException` or `IOException` on the bad inputs above.

Acceptance criteria for Phase 2:

- Every fixture is located to within 2 m (25 m for NAD27) at every expected point.
- No file under `domain/` imports `android.*` or `androidx.*`.

## Phase 3: Data Layer And Import

Goal: maps can be added from every source, are saved in the Portolan folder, inspected and recorded, and appear in a list.

- [x] **PT-3.1a** Add the Room database and the map entity (Commit: 97b2b0c)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/AppContainer.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/db/PortolanDatabase.kt, app/src/main/java/com/portolan/app/data/db/MapEntity.kt, app/src/main/java/com/portolan/app/data/db/MapDao.kt, app/src/main/java/com/portolan/app/data/MapRepository.kt, app/src/main/java/com/portolan/app/AppContainer.kt
  - **Instructions:**
    1. `MapEntity` (table `maps`): `id: String` (UUID, primary key), `title`, `fileName`, `sha256`, `sizeBytes`, `importedAtMs`, `lastOpenedMs: Long?`, `pageIndex`, `cropBoxJson`, `rotate`, `georefJson` (serialized `GeoReference`), `renderState` (`PENDING`, `RENDERING`, `READY`, `FAILED`), `renderProgress: Float`, `pageLevels: Int`, `level0Scale: Double` (pixels per PDF point), `error: String?`, `documentUri: String` (the PDF in the Portolan folder), `fileMissing: Boolean`. Database `PortolanDatabase` version 1, `exportSchema = false`, one entity for now.
    2. `MapDao`: `observeAll(): Flow<List<MapEntity>>`, `get(id)`, `findBySha(sha)`, `insert`, `update`, `delete`.
    3. `MapRepository` wraps `MapDao` one-to-one (`maps: Flow<List<MapEntity>>`, `get`, `findBySha`, `insert`, `update`, `delete`).
    4. `AppContainer` builds the database lazily with `Room.databaseBuilder(context, PortolanDatabase::class.java, "portolan.db")` and exposes `database` and `mapRepository`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes and KSP generates `MapDao`.

- [x] **PT-3.1b** Add the settings model and store (Commit: 7fa348d)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/AppContainer.kt, app/src/main/java/com/portolan/app/domain/geo/LatLon.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/settings/Settings.kt, app/src/main/java/com/portolan/app/data/settings/SettingsRepository.kt, app/src/main/java/com/portolan/app/AppContainer.kt, app/src/test/java/com/portolan/app/data/SettingsTest.kt
  - **Instructions:**
    1. `Settings` data class with every field in the design table (`profile`, `landUnits`, `landCoordinateFormat`, `northReference`, `keepScreenOn`, `quilting`, `crop`, `nightMode`, `gpsIntervalS = 1`, `safetyAccepted`, `marineBannerShown`, `folderUri: String?`, `navTarget: LatLon?`) and enums for the choices, with the defaults from the *Defaults* row. `Settings` is `@Serializable` so it can be mirrored to `portolan-settings.json` later; `folderUri` is not written to the JSON. Enum `name` values are the stored format; never rename them.
    2. `SettingsRepository(dataStore: DataStore<Preferences>)` over DataStore preferences, with `val Context.settingsDataStore by preferencesDataStore(name = "settings")`. One `Preferences.Key` per field in a private `Keys` object (`stringPreferencesKey`, `booleanPreferencesKey`, `intPreferencesKey`, `doublePreferencesKey` for the two `navTarget` coordinates). `val settings: Flow<Settings>` maps preferences to `Settings` through a pure function `Settings.fromPreferences(prefs)`; each enum is read with `runCatching { enumValueOf<E>(it) }.getOrNull() ?: default`, so an unknown stored value falls back to the default. `suspend fun update(transform: (Settings) -> Settings)` reads the current value, applies the transform and writes every key inside `dataStore.edit { }`.
    3. `AppContainer` exposes `settingsRepository` built from `context.settingsDataStore`.
    4. `SettingsTest`: `Settings.fromPreferences(emptyPreferences())` equals the defaults in the design table; an unknown enum string falls back to the default.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes and `SettingsTest` passes.

- [x] **PT-3.2** Implement the import pipeline (Commit: 5b289b0)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/geo/GeoPdfInspector.kt, app/src/main/java/com/portolan/app/data/MapRepository.kt, app/src/main/java/com/portolan/app/data/settings/Settings.kt, app/src/main/java/com/portolan/app/data/settings/SettingsRepository.kt, gradle/libs.versions.toml
  - **Edit:** app/src/main/java/com/portolan/app/data/storage/PortolanFolder.kt, app/src/main/java/com/portolan/app/data/importer/MapImporter.kt, app/src/main/java/com/portolan/app/data/importer/ImportResult.kt, app/src/main/java/com/portolan/app/data/MapRepository.kt, app/src/main/java/com/portolan/app/AppContainer.kt, gradle/libs.versions.toml, app/build.gradle.kts
  - **Instructions:**
    0. Add AndroidX DocumentFile: in the version catalog `documentfile = "1.1.0"` and `androidx-documentfile = { group = "androidx.documentfile", name = "documentfile", version.ref = "documentfile" }`; in the app `implementation(libs.androidx.documentfile)`.
    1. `PortolanFolder` (`data/storage/PortolanFolder.kt`): wraps the folder URI with `DocumentFile`; `ensureLayout()` creates `Maps/`, `Tracks/`, `Overlays/`; `createFile(sub, name, mime): Uri` picks a free name (`Name.pdf`, `Name (2).pdf`, …); `list(sub)`, `rename(uri, name)`, `delete(uri)`. Until the folder is chosen (the folder setup screen), importing is disabled and the list shows the folder setup instead.
    2. `MapImporter.importExternal(uri: Uri, displayName: String?): ImportResult` on `Dispatchers.IO` (share, picker, link, QR): stream the content into `cacheDir/import-<uuid>.pdf` while computing SHA-256 and size; if a map with that SHA exists, delete the temp file and return `Duplicate(existingId)`; inspect with `GeoPdfInspector` over a `ChannelByteSource`; `NotGeoreferenced` → delete and return `NotGeoreferenced` ("This PDF has no map coordinates. Export it from QGIS with 'Create Geospatial PDF' ticked."); `Unsupported` → delete and return it; `Unreadable(reason)` → delete and return `Failed(reason)`; `Georeferenced` → title = PDF title or the file name without `.pdf`; copy the temp file to `Maps/<title>.pdf` in the Portolan folder, delete the temp file, insert a `MapEntity` with that `documentUri` and `renderState = PENDING`, and return `Imported(id)`.
    3. `MapImporter.importInFolder(documentUri)` (used by the folder scan): the same checks, reading the file in place, with no copy.
    4. `MapRepository.delete(id, deleteFile: Boolean)` deletes the row and `filesDir/maps/<id>/` (pyramid and tile cache), and the PDF when `deleteFile`; `rename(id, title)` renames the row and the file (`<title>.pdf`).
    5. `ImportResult` is a sealed interface: `Imported(id)`, `Duplicate(id)`, `NotGeoreferenced`, `Unsupported(reason)`, `Failed(message)`. Neither import function throws: any other exception (I/O, permission, a full disk) deletes the temp file and returns `Failed` with a short human message; only `CancellationException` is rethrown.
    6. Wiring in `AppContainer`: `suspend fun portolanFolder(): PortolanFolder?` builds one from the current `Settings.folderUri`, or returns `null` when it is unset or its persisted permission is gone; `mapRepository` gets what `delete`/`rename` need (`filesDir` and the folder); `val mapImporter: MapImporter` (lazy). With no folder, `importExternal` returns `Failed("Choose your Portolan folder first.")`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device, possible only once PT-3.4b adds the folder setup)** a map imported from the picker or a share shows in the list with its title and size.

- [x] **PT-3.3** Add the map list screen and the "Add map" entry points (Commit: 21451bd)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/importer/MapImporter.kt, app/src/main/java/com/portolan/app/MainActivity.kt, app/src/main/java/com/portolan/app/AppContainer.kt, app/src/main/java/com/portolan/app/PortolanApplication.kt
  - **Edit:** app/src/main/java/com/portolan/app/ui/AppNav.kt, app/src/main/java/com/portolan/app/ui/maps/MapListScreen.kt, app/src/main/java/com/portolan/app/ui/maps/MapListViewModel.kt, app/src/main/java/com/portolan/app/MainActivity.kt, app/src/main/AndroidManifest.xml
  - **Instructions:**
    1. `AppNav`: a `NavHost(rememberNavController(), startDestination = "maps")` with one `composable` per route: `maps`, `map/{id}`, `sheet/{id}`, `tracks`, `settings` (routes whose screens do not exist yet show a `Text` placeholder). `MainActivity` sets `PortolanTheme { AppNav() }`.
    2. `MapListScreen`: a list of cards (thumbnail from the last page-pyramid level once READY, title, size, render progress bar while `RENDERING`, error text when `FAILED`, "File missing" when `fileMissing`). Long-press → Rename / Delete (the confirmation dialog has "Also delete the PDF from your Portolan folder", ticked by default). Tap a READY map → `map/{id}`. Empty state: one large "Add a map" button and one line explaining where maps come from.
    3. A floating **Add** button opens a menu: "From a file" (`OpenDocument` with `application/pdf`), "From a link" (a dialog with a URL field that calls `MapListViewModel.importLink(url)`, a stub that shows the snackbar "Links are not set up yet" until a later step fills it), and a line "Or put PDFs in Portolan/Maps" that opens the folder in the Files app.
    4. Manifest: on `MainActivity` add intent filters for `ACTION_SEND` and `ACTION_VIEW` with `mimeType="application/pdf"` (`DEFAULT` and `BROWSABLE` categories for VIEW). `MainActivity.onCreate`/`onNewIntent` hand the URI to `MapListViewModel.importUri`, which shows a snackbar with the result ("Added <title>", "Already in your maps", or the error sentence).
    5. `MapListViewModel` gets `mapRepository`, `mapImporter` and `settingsRepository` from the `AppContainer` held by `PortolanApplication`, through a `viewModelFactory { initializer { … } }`.
    6. Sorting: maps whose footprint contains the last known location first (badge "You are here"), then by `lastOpenedMs` descending, then title. Location is read once from `FusedLocationProviderClient.lastLocation` if permission is already granted; the list never asks for permission itself.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** sharing `iso32000_utm19.pdf` from the Files app adds it to the list; sharing `not_georeferenced.pdf` shows the "no map coordinates" message; sharing the same map twice says "Already in your maps" (needs a folder, so check after PT-3.4b).

- [x] **PT-3.4a** Import a map from a web link (Commit: d27a52c)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/importer/MapImporter.kt, app/src/main/java/com/portolan/app/ui/maps/MapListViewModel.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/importer/LinkDownloader.kt, app/src/main/java/com/portolan/app/ui/maps/MapListViewModel.kt, app/src/main/java/com/portolan/app/ui/maps/MapListScreen.kt
  - **Instructions:**
    1. `LinkDownloader.download(url, onProgress: (Float) -> Unit): Uri`: HTTPS only (reject `http:` with the message "Only https links can be imported."), `HttpURLConnection` following redirects, progress from `Content-Length`, written into `cacheDir/downloads/`; it returns that file's `Uri` and never imports itself. A response whose first bytes are not `%PDF-` fails with "That link isn't a PDF file (it may be a web page about the file)."
    2. `MapListViewModel.importLink(url)` runs the download on `Dispatchers.IO`, passes the file to `mapImporter.importExternal(fileUri, <last path segment of the URL>)`, then deletes the downloaded file; exposes progress as `StateFlow<Float?>`, and reports the result through the same snackbar as `importUri`.
    3. `MapListScreen` shows a determinate progress bar under the top bar while a link download runs, with a Cancel button.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** a direct HTTPS link to a GeoPDF imports and its PDF appears in `Portolan/Maps` in the Files app.

- [x] **PT-3.4b** Add the Portolan folder setup and the settings mirror (Commit: 36e7944)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/storage/PortolanFolder.kt, app/src/main/java/com/portolan/app/data/settings/SettingsRepository.kt, app/src/main/AndroidManifest.xml
  - **Edit:** app/src/main/java/com/portolan/app/ui/setup/FolderSetupScreen.kt, app/src/main/java/com/portolan/app/data/storage/SettingsMirror.kt, app/src/main/java/com/portolan/app/ui/AppNav.kt, app/src/main/java/com/portolan/app/AppContainer.kt, app/src/main/res/xml/data_extraction_rules.xml, app/src/main/AndroidManifest.xml
  - **Instructions:**
    1. Add a `setup` route to `AppNav`. `FolderSetupScreen` is shown, after the safety screen once that exists, whenever `folderUri` is unset or its permission is gone: one paragraph ("Portolan keeps your maps and tracks in a folder you choose, so they survive reinstalling the app or moving to a new phone. Pick or create a folder such as Documents/Portolan.") and a "Choose folder" button (`OpenDocumentTree`, initial location Documents where the picker supports it, `takePersistableUriPermission` with read and write). Then call `PortolanFolder.ensureLayout()`, and if `portolan-settings.json` exists in the folder, load it into the settings (keeping the local `safetyAccepted`).
    2. `SettingsMirror`: collects `SettingsRepository.settings`, and on every change (debounced 2 s) writes `portolan-settings.json` (the `Settings` JSON without `folderUri`) to the folder root. Started from `AppContainer` once a folder is chosen.
    3. `data_extraction_rules.xml` (and `android:dataExtractionRules` on the application element, plus `android:fullBackupContent` for API < 31): include the database and DataStore, exclude `files/maps/`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** choosing a folder creates `Maps/`, `Tracks/`, `Overlays/` and `portolan-settings.json` in it, and changing a setting updates the JSON within a few seconds.

- [x] **PT-3.4c** Scan the Portolan folder for maps (Commit: 50d1532)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/importer/MapImporter.kt, app/src/main/java/com/portolan/app/data/storage/PortolanFolder.kt, app/src/main/java/com/portolan/app/data/MapRepository.kt, app/src/main/java/com/portolan/app/AppContainer.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/storage/FolderScanner.kt, app/src/main/java/com/portolan/app/ui/maps/MapListViewModel.kt, app/src/main/java/com/portolan/app/ui/maps/MapListScreen.kt
  - **Instructions:**
    1. `FolderScanner.scan()`: lists `Maps/*.pdf` and imports in place, through `MapImporter`, every file whose `(name, size, lastModified)` is not yet in the scan index. The index is a JSON string kept in DataStore under its own key; on a fresh install it is empty, so every map is imported and rendered again. Sets `fileMissing = true` on maps whose document is gone and clears it if the file returns. GPX files in `Tracks/` and `Overlays/` are not touched here.
    2. `MapListViewModel` builds the `FolderScanner` from the `AppContainer` pieces (`portolanFolder()`, `mapImporter`, `mapRepository`, `context.settingsDataStore`), runs `scan()` at app start (once the folder is set) and on pull-to-refresh; `MapListScreen` wraps the list in a pull-to-refresh container.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** a PDF copied into `Portolan/Maps` (from a computer or a Syncthing folder) appears after pull-to-refresh; **uninstall the app, reinstall it, choose the same folder: every map and setting comes back** (maps re-render).

- [x] **PT-3.5a** Add the QR payload and HTML link parsers (Commit: 4089999)
  - **Repos:** portolan
  - **Read:** none
  - **Edit:** app/src/main/java/com/portolan/app/domain/importer/QrPayload.kt, app/src/main/java/com/portolan/app/domain/importer/HtmlPdfLinks.kt, app/src/test/java/com/portolan/app/domain/importer/QrPayloadTest.kt
  - **Instructions:**
    1. `domain/importer/QrPayload.kt` (pure Kotlin, no `android.*`): `sealed interface QrPayload { data class MapUrl(val url: String) : QrPayload; data class Text(val text: String) : QrPayload }` and `fun parse(raw: String): QrPayload`. Trim whitespace; accept `https://`; upgrade `http://` to `https://`; unwrap `portolan://import?url=<https URL>` and QField's `qfield://local?import=<https URL>` with URL decoding to that URL; everything else is `Text`.
    2. `domain/importer/HtmlPdfLinks.kt`: `fun find(html: String, baseUrl: String): List<String>` returns the absolute URLs of `href` values that end in `.pdf` (case-insensitive, ignoring a query string when checking), resolved against `baseUrl`, same host as `baseUrl` first, at most 5, no duplicates.
    3. `QrPayloadTest`: `https://caltopo.com/p/ABC12` → `MapUrl` unchanged; `http://example.com/a.pdf` → `MapUrl("https://example.com/a.pdf")`; `qfield://local?import=https%3A%2F%2Fexample.com%2Fmap.pdf` → `MapUrl("https://example.com/map.pdf")`; `portolan://import?url=https://example.com/m.pdf` → `MapUrl("https://example.com/m.pdf")`; `Meet at the trailhead 7am` → `Text`. `HtmlPdfLinks` test: a page with `<a href="/files/map.pdf?dl=1">`, `<a href="https://other.org/x.pdf">` and `<a href="/about">` at base `https://caltopo.com/p/ABC` returns `https://caltopo.com/files/map.pdf?dl=1` then `https://other.org/x.pdf`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `QrPayloadTest` passes; no `android.*` imports in `domain/importer`.

- [x] **PT-3.5b** Fall back to PDF links found in a web page (Commit: d8eb6d6)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/importer/LinkDownloader.kt, app/src/main/java/com/portolan/app/domain/importer/HtmlPdfLinks.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/importer/LinkDownloader.kt
  - **Instructions:**
    1. In `LinkDownloader.download`, when the first bytes of the response are not `%PDF-` and the content type is `text/html`, read up to 1 MB of the page and try each `HtmlPdfLinks.find(html, url)` result in order, importing the first one that is a real PDF.
    2. If none is a PDF, fail with a `NotAPdfException(pageUrl)` whose message is "This QR code opens a web page, not a map file", carrying the page URL so the UI can offer an Open in browser button. Keep the existing "That link isn't a PDF file…" message for non-HTML, non-PDF responses.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** a link to a web page that links to a PDF imports that PDF; a link to a page with no PDF link shows the web-page message.

- [x] **PT-3.5c** Add the Google code scanner dependency and wrapper (Commit: f4da676)
  - **Repos:** portolan
  - **Read:** gradle/libs.versions.toml, app/build.gradle.kts
  - **Edit:** gradle/libs.versions.toml, app/build.gradle.kts, app/src/main/AndroidManifest.xml, app/src/main/java/com/portolan/app/data/importer/QrScanner.kt
  - **Instructions:**
    1. Version catalog: `playServicesCodeScanner = "16.1.0"` and `play-services-code-scanner = { group = "com.google.android.gms", name = "play-services-code-scanner", version.ref = "playServicesCodeScanner" }`; add `implementation(libs.play.services.code.scanner)` to the app. If a newer 16.x is available from `https://dl.google.com/dl/android/maven2/` and builds with `compileSdk 36` and AGP 8.13, it may be used instead; record the version in the commit body. Also add `kotlinx-coroutines-play-services` (version `1.10.2`) for `await()` if it is not already in the catalog.
    2. Add `<meta-data android:name="com.google.mlkit.vision.DEPENDENCIES" android:value="barcode_ui" />` inside the manifest's `application` element so Play services fetches the scanner module at install time. The scanner shows its own camera UI, so no camera permission and no CameraX are added.
    3. `QrScanner.scan(activity: Activity): String?` wraps `GmsBarcodeScanning.getClient(activity, GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()).startScan().await()` and returns `rawValue`; a cancel returns `null`; a module-not-available failure throws `ScannerUnavailableException` with the message "The QR scanner needs a connection the first time it is used."
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes and the dependency resolves from `dl.google.com`.

- [x] **PT-3.5d** Add "Scan a QR code" to the Add menu (Commit: 0b1a05d)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/importer/QrScanner.kt, app/src/main/java/com/portolan/app/domain/importer/QrPayload.kt, app/src/main/java/com/portolan/app/ui/maps/MapListViewModel.kt
  - **Edit:** app/src/main/java/com/portolan/app/ui/maps/MapListScreen.kt, app/src/main/java/com/portolan/app/ui/maps/MapListViewModel.kt
  - **Instructions:**
    1. Add "Scan a QR code" to the Add menu, between "From a file" and "From a link". It calls `QrScanner.scan(activity)`, then `QrPayload.parse`.
    2. A `MapUrl` result calls `MapListViewModel.importLink(url)` with the same progress UI as a link import. A `Text` result shows a dialog with the text and Copy / Close buttons.
    3. A `NotAPdfException` shows its message with an "Open in browser" button that opens the carried page URL. A `ScannerUnavailableException` shows its message in a snackbar.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** scanning the QR code on a CalTopo GeoPDF (on paper or on another screen) imports that map; scanning a QR code with plain text shows the text; with Wi-Fi and data off on a phone that has used the scanner before, scanning still works and the download fails with a clear message.

Acceptance criteria for Phase 3:

- Maps import from share, file picker, link, QR code and the Portolan folder, and duplicates are caught.
- Every map is a PDF in the Portolan folder; uninstalling the app loses nothing but rebuildable tiles.

## Phase 4: Rendering And Tiles

Goal: an imported map becomes a page pyramid once, and the map screen can fetch Web Mercator tiles for it from a loopback server.

- [x] **PT-4.1** Implement the tile math (Commit: 3f3aa87)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/geo/GeoReference.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/tiles/TileMath.kt, app/src/main/java/com/portolan/app/domain/tiles/PagePyramid.kt, app/src/main/java/com/portolan/app/domain/tiles/TileWarp.kt, app/src/test/java/com/portolan/app/domain/tiles/TileMathTest.kt
  - **Instructions:**
    1. `TileMath`: `tileBoundsMeters(z, x, y)`, `tilesCovering(footprint: List<LatLon>, z)`, `metersPerPixel(z) = 2πR / (256·2^z)`, and `maxZoomFor(geo, level0Scale)`: the smallest z whose `metersPerPixel(z)` is ≤ the ground size of one level-0 pixel (`geo.metersPerPagePoint() / level0Scale`), plus 1 for overzoom, capped at 20. `minZoomFor(geo)`: the z where the footprint spans about 256 px, minus 2, floored at 0.
    2. `PagePyramid(level0Width, level0Height, levels, tileSize = 512)` with `levelFor(pagePixelsPerOutputPixel)` (the finest level whose pixel is not smaller than half an output pixel), `levelSize(l)`, and `tileIndex(l, px, py)`.
    3. `TileWarp.grid(geo, cropBox, rotate, level0Scale, z, x, y, step = 16): FloatArray`: for each grid node (17 × 17 for a 256 tile) the level-0 pixel coordinates (`(pageX − cropX0)·scale`, `(cropY1 − pageY)·scale`, i.e. image y down) obtained by mapping the node's Web Mercator metres through `metersToPage`; `insideNeatline(geo, pageX, pageY)` for cropping. Rotation is not applied here: the pyramid is unrotated (see PT-4.2).
    4. Tests: tile bounds at z = 0 cover ±20037508.34 m; `tilesCovering` for the `iso32000_utm19.pdf` footprint at z = 12 returns a non-empty set that contains the tile holding the footprint centre; a grid node at the footprint centre maps to the centre of the page in level-0 pixels (±1 px); `maxZoomFor` for that fixture at `level0Scale = 200/72` is between 13 and 15.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `TileMathTest` passes.

- [x] **PT-4.2** Render the page pyramid at import (Commit: 7a61665)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/tiles/PagePyramid.kt, app/src/main/java/com/portolan/app/data/MapRepository.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/render/PageRenderer.kt, app/src/main/java/com/portolan/app/data/render/RenderQueue.kt, app/src/main/java/com/portolan/app/PortolanApplication.kt
  - **Instructions:**
    1. `PageRenderer.render(map: MapEntity, onProgress)`: open the map's `documentUri` with `ContentResolver.openFileDescriptor(uri, "r")` and `PdfRenderer` (if it is missing, set `fileMissing` and fail with "The map's PDF is no longer in your Portolan folder."); page `pageIndex`. `level0Scale = min(200/72, 10000 / max(cropW, cropH))` where `cropW/H` are the CropBox size in points. Level-0 size = crop size × scale, rounded up.
    2. Render level 0 in bands 512 px high: an ARGB_8888 bitmap `width × 512`, filled white, then `page.render(bitmap, null, matrix, RENDER_MODE_FOR_DISPLAY)` where `matrix` scales points to pixels and translates the band to the bitmap origin. `PdfRenderer` draws the page **with its `/Rotate` applied**; build the matrix so the result is the **unrotated** page (pre-rotate by `−rotate` about the page centre and swap width/height accordingly), because georeferencing is in unrotated space. Cut each band into 512 × 512 tiles and save as WebP (`Bitmap.CompressFormat.WEBP_LOSSY` on API 30+, `WEBP` before) at quality 85.
    3. Build levels 1..n by scaling 2 × 2 blocks of the previous level's tiles (`Bitmap.createScaledBitmap` with filtering) until the long side ≤ 512.
    4. Update `renderState`, `renderProgress` (fraction of level-0 bands done), `pageLevels` and `level0Scale` in Room. On any exception, `FAILED` with the message.
    5. `RenderQueue`: one render at a time in an application-scope coroutine on `Dispatchers.Default`; enqueue on import; at app start re-enqueue every `PENDING` or `RENDERING` map (wiping its `page/` folder first).
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** the list shows progress and then a thumbnail for an imported map; for `iso32000_utm19_rotate90.pdf` the thumbnail is upright (same as the unrotated fixture); a 25 MB, 24 × 40 in QGIS GeoPDF finishes in under two minutes.

- [x] **PT-4.3** Serve Web Mercator tiles from a loopback server (Commit: 14c71c7)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/tiles/TileWarp.kt, app/src/main/java/com/portolan/app/domain/tiles/TileMath.kt, app/src/main/java/com/portolan/app/AppContainer.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/render/TileServer.kt, app/src/main/java/com/portolan/app/data/render/TileMaker.kt, app/src/main/java/com/portolan/app/AppContainer.kt
  - **Instructions:**
    1. `class TileServer(...) : NanoHTTPD("127.0.0.1", 0)` (IPv4 loopback only, OS-assigned port, so nothing outside the device can reach it), started lazily by `AppContainer` with `start(SOCKET_READ_TIMEOUT, true)` (daemon threads); `val port get() = listeningPort` is valid only after the start; `baseUrl` = `http://127.0.0.1:<port>`. Override `serve(session)`: route `GET /tiles/<mapId>/<crop>/<z>/<x>/<y>.png`; anything else is 404. Answer with `newFixedLengthResponse(Response.Status.OK, "image/png", ByteArrayInputStream(bytes), bytes.size.toLong())`, 204 when the tile is empty, 404 for an unknown map. NanoHTTPD serves each request on its own worker thread.
    2. `TileMaker.tile(map, crop, z, x, y): ByteArray?`: return the cached file if present; return `null` (server answers 204) when the tile does not touch the footprint; else compute the `TileWarp` grid, choose the pyramid level, and for each output pixel bilinearly interpolate its level pixel from the grid and bilinearly sample the level image (page tiles loaded through an LRU cache of 48 decoded bitmaps, `inPreferredConfig = ARGB_8888`). Pixels outside the page, or outside the neatline when `crop = 1`, are transparent. Encode PNG, write the cache file atomically (temp + rename), return bytes.
    3. One lock per tile key so two requests never make the same tile twice. Deleting a map clears its cache.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** a READY map's tiles load on the map screen once it exists (first request a little slow, repeats instant).

Acceptance criteria for Phase 4:

- A map renders once; afterwards no code path opens `PdfRenderer` for that map except the full-sheet view.
- Tiles outside the map return 204, and cropped tiles are transparent outside the neatline.

## Phase 5: Map Screen

Goal: open a map, see it instantly, and see yourself on it.

- [x] **PT-5.1** Show a map with MapLibre (Commit: 5180467)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/render/TileServer.kt, app/src/main/java/com/portolan/app/domain/tiles/TileMath.kt
  - **Edit:** app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/main/java/com/portolan/app/ui/map/MapViewModel.kt, app/src/main/assets/styles/blank.json
  - **Instructions:**
    1. `blank.json`: MapLibre style version 8 with one `background` layer (`#EDE9E0`) and no sources or glyphs.
    2. `MapController` (the only file that calls MapLibre): `showMaps(list: List<MapLayerSpec>)` where `MapLayerSpec(id, tileUrl, bounds, minZoom, maxZoom)`; each becomes a `RasterSource` (`TileSet("2.2.0", url)`, tile size 256, bounds, min/max zoom) and a `RasterLayer` `map-<id>` below every overlay layer. The style is loaded with `map.setStyle(Style.Builder().fromJson(json)) { style -> installMapLayers(style); installOverlays(style) }`. Overlay sources and layers are installed in one canonical order in `installOverlays()`, and the last data given to each overlay is kept in a field and re-applied there, so a style reload (for example night mode) never loses an overlay. `MapView` is hosted in Compose through `AndroidView`, with its lifecycle forwarded (`onStart`/`onResume`/`onPause`/`onStop`/`onDestroy`) from the activity lifecycle.
    3. `MapScreen` for `map/{id}`: on first show, fit the camera to the map footprint with 24 dp padding; set `lastOpenedMs`. Minimum zoom = `minZoomFor`, maximum = `maxZoomFor`. Top bar: back arrow, map title, overflow menu (placeholders for later steps).
    4. The tile URL is `"$baseUrl/tiles/$id/${if (crop) 1 else 0}/{z}/{x}/{y}.png"`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** a READY map opens at its extent, pans and zooms smoothly in airplane mode, is cropped at the neatline, and the Wild River QGIS GeoPDF lines up with a known landmark.

- [x] **PT-5.2** Show the live position and center-on-me (Commit: b2a2914)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/location/LocationRepository.kt, app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/main/java/com/portolan/app/ui/map/MapViewModel.kt, app/src/main/res/drawable/ic_crosshair.xml
  - **Instructions:**
    1. `LocationRepository.locations(intervalMs): Flow<Location>` as a `callbackFlow` over `LocationServices.getFusedLocationProviderClient(context)`: `LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs).setMinUpdateIntervalMillis(intervalMs).build()`, a `LocationCallback` whose `onLocationResult` does `trySend(result.lastLocation)`, `requestLocationUpdates(request, callback, Looper.getMainLooper())`, and `awaitClose { client.removeLocationUpdates(callback) }`. A companion `hasPermission(context)` is true when `ContextCompat.checkSelfPermission` grants `ACCESS_FINE_LOCATION` or `ACCESS_COARSE_LOCATION`. `MapScreen` requests the permission with `rememberLauncherForActivityResult(RequestMultiplePermissions)` the first time a map opens, with a one-line rationale, and collects the flow only while permission is granted and the screen is started.
    2. Overlay `position`: a circle layer for the accuracy circle (fill blue 15 %; radius in pixels = accuracy metres ÷ (78271.517 × cos(latitude) ÷ 2^zoom), recomputed on every camera move and fix) and a dot (white stroke 2 px, blue `#1A73E8`, radius 7 px). When the fix is older than 10 s, grey the dot.
    3. Center-on-me button (bottom right, `ic_crosshair`): pans to the position and turns on follow mode; any user pan gesture turns follow mode off. Keep the screen on while the map is visible when `keepScreenOn` is set.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** the dot appears within seconds outdoors, the accuracy circle shrinks with a better fix, follow mode tracks while walking and stops after a pan.

- [x] **PT-5.3** Point back to the map when you are off it (Commit: f00638b)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/geo/GeoReference.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/nav/Geodesy.kt, app/src/main/java/com/portolan/app/ui/map/OffMapIndicator.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/test/java/com/portolan/app/domain/nav/GeodesyTest.kt
  - **Instructions:**
    1. `Geodesy`: `distanceM(a, b)` (haversine), `initialBearingDeg(a, b)`, `destination(a, bearingDeg, distanceM)`, `nearestPointOnPolygon(p, polygon): LatLon` (in Web Mercator metres).
    2. When the position is outside the opened map's footprint, show a Compose arrow at the screen edge on the bearing to the nearest footprint point, with the distance ("2.4 mi to map"). Tapping it fits the camera to include both the position and the map.
    3. When the position is off screen but inside the map, show the same arrow pointing to the position, with no distance.
    4. `GeodesyTest`: known distance between two points (e.g. 1° of latitude ≈ 111.2 km ±0.1 %), bearing due east at the equator = 90°, `destination` round-trips with `distanceM` within 0.5 m.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** `GeodesyTest` passes; **(manual, on device)** at home with a Wild River map open, the arrow points toward the White Mountains with a plausible distance.

- [x] **PT-5.4a** Add coordinate formatting (Commit: faa0382)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/settings/Settings.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/nav/CoordinateFormat.kt, app/src/main/java/com/portolan/app/domain/nav/Mgrs.kt, app/src/test/java/com/portolan/app/domain/nav/CoordinateFormatTest.kt
  - **Instructions:**
    1. `CoordinateFormat.format(ll, format)` in `domain/nav` (no `android.*`): `UTM` → `19T 0320000 4910000` (zone, latitude band, 7-digit easting and northing; via Proj4J `+proj=utm` on WGS 84); `MGRS` → `19T CK 20000 10000` style (`Mgrs.kt`: own implementation of the 100 km square letters for both sets, AA scheme for WGS 84); `LATLON_DECIMAL` → `44.32096° N 71.25730° W`; `LATLON_DMS` → `44° 19′ 15.4″ N 071° 15′ 26.3″ W`; `DDM` → `44° 19.257′ N 071° 15.438′ W`.
    2. Tests (MGRS values computed in the planning pass with the `mgrs` Python package, which wraps GeoTrans): (44.32095854, −71.25730332) formats to UTM `19T` easting 320000 ±1 m and northing 4910000 ±1 m, and to MGRS `19T CK 20000 10000`; (44.0, −71.0) → MGRS `19T CJ 39650 73817` (±1 m in the last digits); (−33.5, 151.25) → MGRS `56H LH 37440 91910` (±1 m) and DDM `33° 30.000′ S 151° 15.000′ E`.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `CoordinateFormatTest` passes; no `android.*` imports in `domain/nav`.

- [x] **PT-5.4b** Add the units formatter and the HUD strip (Commit: 670c005)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/settings/Settings.kt, app/src/main/java/com/portolan/app/domain/nav/CoordinateFormat.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/nav/UnitsFormat.kt, app/src/main/java/com/portolan/app/ui/map/Hud.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt
  - **Instructions:**
    1. `UnitsFormat` in `domain/nav`: distance (imperial: ft below 0.1 mi, else mi with 2 decimals; metric: m below 1 km, else km; marine: NM with 2 decimals, below 0.1 NM in metres), speed (mph, km/h, kn from metres per second), and bearings `"123°T"` / `"123°M"`.
    2. `Hud`: a bottom strip with coordinates (the profile's format; Marine is always `DDM`), speed (SOG) and course (COG) when moving, and `±accuracy`. Tap the coordinates to cycle the land formats (saved to settings); long-press copies them to the clipboard.
    3. `MapScreen` shows `Hud` above the bottom edge, fed by the latest fix.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** the HUD shows coordinates that match another GPS app.

- [x] **PT-5.5** Show the full sheet with its collar (Commit: 4167a26)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/tiles/PagePyramid.kt
  - **Edit:** app/src/main/java/com/portolan/app/ui/sheet/SheetScreen.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt
  - **Instructions:**
    1. `SheetScreen` (`sheet/{id}`): a non-georeferenced, zoomable and pannable view of the whole page, drawn on a Compose `Canvas` from the page pyramid tiles (choose the level from the zoom), from the lowest level up to level 0, with pinch-zoom and double-tap.
    2. On the map screen, a "Full sheet" item in the overflow menu opens it; a "Crop to map edge" toggle switches the tile URL's `crop` value and is saved in settings.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** the legend and notes of a QGIS 24 × 40 map are readable in the sheet view.

Acceptance criteria for Phase 5:

- A map opens instantly after its first render, offline, with the position shown and a way back to the map from off it.
- No MapLibre call outside `MapController.kt`; no `SymbolLayer` anywhere.

## Phase 6: Profiles And Navigation Tools

Goal: Land/Marine, true/magnetic, range and bearing, and the COG vector.

- [x] **PT-6.1** Add the Land/Marine chip, true/magnetic and the settings screen (Commit: 1bc46a6)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/settings/SettingsRepository.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/main/java/com/portolan/app/data/storage/FolderScanner.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/DeclinationProvider.kt, app/src/main/java/com/portolan/app/ui/settings/SettingsScreen.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/main/java/com/portolan/app/ui/map/Hud.kt
  - **Instructions:**
    1. `interface DeclinationProvider { fun declinationDeg(position: LatLon, timeMs: Long): Double }` and `AndroidDeclination` implementing it with `GeomagneticField(lat.toFloat(), lon.toFloat(), 0f, timeMs).declination.toDouble()`; exposed by `AppContainer`.
    2. A chip on the map (top right): `LAND` / `MARINE`; one tap switches the profile. The first switch to Marine shows the marine safety banner once.
    3. A second chip `°T` / `°M` switches `northReference`.
    4. `SettingsScreen` (from the overflow menu): land units, land coordinate format, keep screen on, quilting, crop, GPS interval (Phase 8), and a "Portolan folder" row showing the folder name with "Change folder…" (runs `OpenDocumentTree`, `takePersistableUriPermission`, stores the new `folderUri`, calls `PortolanFolder.ensureLayout()` then `FolderScanner.scan()`; nothing is moved), and an "About" line with the safety text and the app version.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** switching to Marine changes the HUD to DDM, knots and NM immediately.

- [x] **PT-6.2** Add the range and bearing tool (Commit: b7464a0)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/nav/Geodesy.kt, app/src/main/java/com/portolan/app/ui/map/MapController.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/nav/RangeBearing.kt, app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/main/java/com/portolan/app/ui/map/TargetPanel.kt, app/src/test/java/com/portolan/app/domain/nav/RangeBearingTest.kt
  - **Instructions:**
    1. `RangeBearing.compute(from, to, sogMps, declinationDeg, north): Result(distanceM, bearingTrueDeg, bearingDisplayedDeg, eteSeconds: Long?)`; ETE only when `sogMps ≥ 0.5`.
    2. A tap on the map (not on a control) sets `navTarget` (saved in settings); an overlay draws a target ring and a straight line from the position to it (line layer, 3 px, `#D81B60`).
    3. `TargetPanel` above the HUD: distance, bearing with `°T`/`°M`, ETE (`h:mm`), and a Clear button. A tap elsewhere moves the target.
    4. Tests: bearing from (44, −71) to (45, −71) is 0° true and, with declination −15°, displays as 15°M; ETE for 1 000 m at 2 m/s is 500 s; below 0.5 m/s ETE is null.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `RangeBearingTest` passes; **(manual, on device)** tapping a summit shows a plausible distance and bearing.

- [x] **PT-6.3** Add the course-over-ground vector (Commit: 09d01cb)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/nav/Geodesy.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/nav/CogVector.kt, app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/java/com/portolan/app/ui/map/MapViewModel.kt, app/src/test/java/com/portolan/app/domain/nav/CogVectorTest.kt
  - **Instructions:**
    1. `CogSmoother`: keeps the last 5 fixes; SOG = mean speed; COG = circular mean of bearings (vector mean), only from fixes with `hasBearing()` and speed ≥ 0.5 m/s.
    2. `CogVector.build(position, cogDeg, sogMps): Line + ticks` — end point at 30 minutes, ticks at 5, 15 and 30 minutes (each tick a short perpendicular segment).
    3. Overlay: dashed line (`line-dasharray [2, 2]`, 2 px, `#1A73E8`) and ticks; hidden when SOG < 0.5 m/s.
    4. Tests: the circular mean of 350° and 10° is 0°; at 2 m/s the 30-minute end point is 3 600 m from the start (±1 m); ticks sit at 600, 1 800 and 3 600 m.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `CogVectorTest` passes; **(manual, on device)** in a moving car or boat the vector points along the road or course.

Acceptance criteria for Phase 6:

- Every bearing on screen carries `°T` or `°M` and agrees with a hand compass within a few degrees in Magnetic mode.
- Marine shows DDM, knots and NM everywhere.

## Phase 7: Tracks And GPX

Goal: one-button track recording that survives the screen turning off, GPX export, and GPX overlays.

- [x] **PT-7.1a** Add the track and overlay tables (Commit: a977c37)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/db/PortolanDatabase.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/db/TrackEntity.kt, app/src/main/java/com/portolan/app/data/db/TrackPointEntity.kt, app/src/main/java/com/portolan/app/data/db/OverlayEntity.kt, app/src/main/java/com/portolan/app/data/db/TrackDao.kt, app/src/main/java/com/portolan/app/data/db/PortolanDatabase.kt
  - **Instructions:**
    1. Tables `tracks` (`id`, `name`, `startedMs`, `endedMs?`, `distanceM`, `documentUri?`), `track_points` (`trackId`, `seq`, `lat`, `lon`, `ele?`, `timeMs`, `accuracyM`; primary key `(trackId, seq)`), `overlays` (`id`, `name`, `geojson`, `importedMs`, `documentUri`).
    2. `TrackDao`: tracks (`observeTracks()`, `getTrack(id)`, `insertTrack`, `updateTrack`, `deleteTrack` which also deletes its points), points (`insertPoints`, `getPoints(trackId)`), overlays (`observeOverlays()`, `insertOverlay`, `deleteOverlay`).
    3. Bump `PortolanDatabase` to version 2, add the three entities, expose `trackDao()`, and add a `Migration(1, 2)` that only creates the new tables (no device has data worth losing yet, but write the migration anyway so the habit is set).
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes, KSP generates `TrackDao`, and the migration compiles.

- [x] **PT-7.1b** Add the GPX reader and writer (Commit: aaac988)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/geo/LatLon.kt
  - **Edit:** app/src/main/java/com/portolan/app/domain/gpx/Gpx.kt, app/src/test/java/com/portolan/app/domain/gpx/GpxTest.kt
  - **Instructions:**
    1. `Gpx.write(name, points): String` — GPX 1.1 with `creator="Portolan"`, one `trk`/`trkseg`, `ele` when present, ISO-8601 UTC `time`. `GpxPoint(lat, lon, ele?, timeMs)`.
    2. `Gpx.read(text): GpxData(tracks: List<List<LatLon>>, waypoints: List<Pair<String, LatLon>>)`. Use a tiny hand-written tag scanner in `domain` (`javax.xml.stream` is not on Android and `org.xmlpull` is not available in plain JVM unit tests), so the code has no `android.*` imports and the test runs on the JVM.
    3. Tests: write then read round-trips 3 points; a GPX with a `wpt` and two `trkseg` reads both.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `GpxTest` passes; no `android.*` imports in `domain/gpx`.

- [x] **PT-7.2a** Record tracks in a foreground service (Commit: d45aeeb)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/location/LocationRepository.kt, app/src/main/java/com/portolan/app/data/db/TrackDao.kt, app/src/main/java/com/portolan/app/domain/gpx/Gpx.kt, app/src/main/java/com/portolan/app/data/storage/PortolanFolder.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/track/TrackingService.kt, app/src/main/java/com/portolan/app/data/track/TrackRecorder.kt, app/src/main/AndroidManifest.xml
  - **Instructions:**
    1. `TrackingService`: declared in the manifest with `android:foregroundServiceType="location"`, started with `startForegroundService`; ongoing notification "Recording track · 2.4 mi" with a Stop action; the caller requests the notification permission on Android 13+ before starting.
    2. `TrackRecorder`: keep a fix when its accuracy is under 50 m and it is at least 5 m from the last kept point or at least 30 s after it; write kept points to `track_points` and update `distanceM`; the name defaults to `Track YYYY-MM-DD HH:mm`.
    3. On Stop, write the track to `Tracks/<name>.gpx` in the Portolan folder with `Gpx.write` and store its document URI on the track row; while recording, rewrite that file every 5 minutes.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** a 20-minute walk with the screen off records a continuous track; Stop from the notification ends it and the GPX appears in `Portolan/Tracks`.

- [x] **PT-7.2b** Add the record button and the live track line (Commit: 8eedc6c)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/track/TrackRecorder.kt, app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt
  - **Edit:** app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/res/drawable/ic_record.xml
  - **Instructions:**
    1. `ic_record.xml`: a filled-circle vector drawable drawn with plain `<path>` data.
    2. A round record button on the map (bottom left, `ic_record`, red while recording) that starts and stops `TrackingService` (asking for the notification permission first on Android 13+).
    3. The current track is drawn as an orange line (`#F57C00`, 4 px) through a `track` overlay in `MapController`, updated as points are kept and re-applied after a style reload.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** the line grows while walking and the button shows the recording state.

- [x] **PT-7.3** Add the track list, export and GPX overlays (Commit: 898d458)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/domain/gpx/Gpx.kt
  - **Edit:** app/src/main/java/com/portolan/app/ui/tracks/TracksScreen.kt, app/src/main/java/com/portolan/app/ui/tracks/TracksViewModel.kt, app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt
  - **Instructions:**
    1. `TracksScreen` (from the overflow menu): tracks with date, length and duration; tap → show on map; long-press → Rename (renames the GPX file too), Share GPX (from the folder file through a copy in `cacheDir/exports/` and the `FileProvider`), Delete (asks; deletes the file too).
    2. "Import GPX" (`OpenDocument`, `application/gpx+xml` and `*/*`): copy to `Overlays/` in the Portolan folder and index it as an overlay;
    3. `FolderScanner.scan()` also indexes any `Tracks/*.gpx` and `Overlays/*.gpx` not yet in Room (reading points with `Gpx.read`), so tracks and overlays come back after a reinstall, and drops rows whose file is gone; overlays are listed in the same screen with a visibility switch, drawn as purple lines (`#7B1FA2`) and circles for waypoints. Waypoint names show in a Compose bottom sheet when a waypoint is tapped (no `SymbolLayer`).
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** a shared GPX opens in QGIS; an imported GPX shows on the map.

Acceptance criteria for Phase 7:

- Tracks keep recording with the screen off and survive the app being swiped away until Stop.
- Every track is a GPX file in `Portolan/Tracks`, and tracks come back after a reinstall.
- GPX written by the app opens in QGIS.

## Phase 8: Field Hardening

Goal: night mode, touch lock, GPS interval, and quilting of adjacent sheets.

- [x] **PT-8.1** Add night mode (Commit: 7921823)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/ui/theme/Theme.kt, app/src/main/java/com/portolan/app/ui/map/MapController.kt
  - **Edit:** app/src/main/java/com/portolan/app/ui/theme/Theme.kt, app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/main/java/com/portolan/app/MainActivity.kt
  - **Instructions:** as the *Night mode* design row: raster paint properties on every `map-*` layer, the red multiply overlay over the whole activity content (drawn last, not consuming touches), the dark colour scheme, and the toggle in the overflow menu, saved in settings.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** at night the screen is dim red with no white areas, and the map is still readable.

- [x] **PT-8.2** Add touch lock (Commit: 860b112)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/ui/map/MapScreen.kt
  - **Edit:** app/src/main/java/com/portolan/app/ui/map/TouchLock.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/main/java/com/portolan/app/MainActivity.kt, app/src/main/res/drawable/ic_lock.xml
  - **Instructions:** as the *Touch lock* design row. `MainActivity.onKeyDown` handles `KEYCODE_VOLUME_DOWN` only while locked (consume it so the volume doesn't change); two presses within 1 s unlock. While locked, follow mode is forced on.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** with the lock on, rain-like taps and swipes do nothing, the dot keeps moving, and the volume-down double press unlocks.

- [x] **PT-8.3** Add the GPS interval setting (Commit: 11568a0)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/data/location/LocationRepository.kt, app/src/main/java/com/portolan/app/data/track/TrackingService.kt
  - **Edit:** app/src/main/java/com/portolan/app/data/location/LocationRepository.kt, app/src/main/java/com/portolan/app/data/track/TrackingService.kt, app/src/main/java/com/portolan/app/ui/settings/SettingsScreen.kt
  - **Instructions:** a setting with 1, 5, 15 and 30 s ("1 s — boating", "5 s", "15 s — long hikes", "30 s — battery saver"); the live map and the tracking service both use it; a running track restarts its request when it changes. The COG vector is hidden at 15 s and 30 s (too coarse).
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; **(manual, on device)** at 30 s, an all-day hike uses noticeably less battery than at 1 s.

- [x] **PT-8.4** Quilt adjacent sheets and offer to switch (Commit: 21e4d6e)
  - **Repos:** portolan
  - **Read:** app/src/main/java/com/portolan/app/ui/map/MapController.kt, app/src/main/java/com/portolan/app/data/MapRepository.kt
  - **Edit:** app/src/main/java/com/portolan/app/ui/map/MapViewModel.kt, app/src/main/java/com/portolan/app/ui/map/MapScreen.kt, app/src/main/java/com/portolan/app/domain/tiles/Quilt.kt, app/src/test/java/com/portolan/app/domain/tiles/QuiltTest.kt
  - **Instructions:**
    1. `Quilt.order(maps, openedId, viewBounds): List<id>` — READY maps whose footprint intersects the view, bottom to top: by ground area descending (smaller-scale below), the opened map last (on top).
    2. With `quilting` on, `MapController.showMaps` gets that list on every camera idle; with it off, only the opened map.
    3. When the position leaves the opened map and is inside another READY map, a snackbar offers "Switch to <title>"; accepting makes that map the opened one (title bar changes; the camera does not move).
    4. Tests: two overlapping footprints of different area sort large-then-small; the opened map is always last; a map outside the view is excluded.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew testDebugUnitTest`
  - **Done when:** `QuiltTest` passes; **(manual, on device)** two adjacent quads show seamlessly side by side with crop on.

Acceptance criteria for Phase 8:

- Night mode, touch lock and the GPS interval work without restarting the app.
- Adjacent sheets join at their neatlines.

## Phase 9: Documentation And Final Verification

Goal: a README, the safety screen, lint clean, and a device checklist.

- [x] **PT-9.1** Add the first-launch safety screen and the README (Commit: 1d3c15e)
  - **Repos:** portolan
  - **Read:** this roadmap's *Safety* row, README.md
  - **Edit:** app/src/main/java/com/portolan/app/ui/SafetyScreen.kt, app/src/main/java/com/portolan/app/ui/AppNav.kt, README.md
  - **Instructions:**
    1. `SafetyScreen` before the map list until `safetyAccepted`.
    2. `README.md` with these sections in order: Overview, Features, Your files (the Portolan folder, what lives in it, and how to restore after a reinstall), Supported maps (ISO 32000 and OGC/TerraGo GeoPDF; QGIS "Create Geospatial PDF"; USGS US Topo; NOAA Custom Chart; what isn't supported and why — encrypted PDFs, OCG layer toggles), Building, Acceptance Checklist (the **(manual, on device)** items from every phase, consolidated), Safety disclaimer, Licence (GPL-3.0, Proj4J Apache-2.0, EPSG data licence).
  - **Verify:** `cd /home/nathan/portolan && ./gradlew assembleDebug testDebugUnitTest`
  - **Done when:** the build passes; README links resolve.

- [x] **PT-9.2** Run lint and fix what matters (Commit: 193d9a2)
  - **Repos:** portolan
  - **Read:** app/build/reports/lint-results-debug.html after running lint
  - **Edit:** as needed
  - **Instructions:** run `./gradlew lintDebug`; fix every error and every warning about permissions, foreground services, exported components, `WakeLock`, missing translations of hard-coded user strings into `strings.xml`, and accessibility content descriptions on icon buttons. Leave cosmetic warnings and list them in the commit body.
  - **Verify:** `cd /home/nathan/portolan && ./gradlew lintDebug assembleDebug testDebugUnitTest`
  - **Done when:** lint reports no errors.

Acceptance criteria for Phase 9:

- A fresh clone builds and tests green; the phone checklist (now [`docs/testing.md`](docs/testing.md)) covers every manual check in this roadmap.

## Notes For Future Implementers

- `domain/*` must stay Android-free; the seams to Android are `ChannelByteSource` (plain `java.nio`, allowed), `PortolanFolder`, `DeclinationProvider`, `LocationRepository`, `PageRenderer`, `TileServer` and `MapController`.
- **Latitude comes first** in ISO 32000 `GPTS`; longitude first everywhere else (Proj4J, GeoJSON, MapLibre). Most georeferencing bugs will be this.
- Georeferencing is always in **unrotated PDF user space** (y up). The page pyramid is unrotated, with image y down; `TileWarp` does the y flip, and `PageRenderer` undoes `/Rotate`. Never apply rotation in two places.
- Page ↔ ground is computed in the map's **own CRS** (homography or affine from page to CRS coordinates, then Proj4J), never by fitting page → Web Mercator directly: that bends a 15 × 20 km sheet by 12 m. Web Mercator is only the tile grid; `GeoReference.metersToPage` converts through lat/lon. `ResolvedCrs` is thread-safe because tiles are made on several threads.
- NAD27 maps are placed with a mean shift (about 20 m off at worst in CONUS) and flagged `datumApproximate`; show "approximate position on this map (NAD27)" in the map's info, not a scary warning.
- Never re-render a READY map to answer a tile request; if a page tile is missing, mark the map `FAILED` and say "Re-render this map" in the list.
- **The Portolan folder is the source of truth** for maps, tracks, overlays and settings; Room and `filesDir` are caches that must always be rebuildable from it. Never store anything the user would miss only in private storage.
- The tile cache can grow; a later step may add a size cap (LRU by file time). Deleting a map deletes everything under `filesDir/maps/<id>/` and, if the user agrees, its PDF.
- Enum `name` values in `Settings` are the stored format; do not rename them.
- The live map never uses a MapLibre `SymbolLayer` (no glyph source).
- Pinned versions: do not bump AGP, Compose, core-ktx, lifecycle or navigation past the pinned versions in the design table without moving to AGP 9 and `compileSdk 37` deliberately.
- Deferred: OCG layer toggles, online basemaps, routes, AIS, tide data, iOS.
