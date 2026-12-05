# Portolan

## Overview

Portolan is an offline Android app that shows your GPS position on your own georeferenced PDF maps and charts. It is meant for backcountry hiking and skiing, and as a backup for nautical charts. It needs no account, and once a map is imported it needs no network.

Portolan is a backup and convenience tool. It is not certified for navigation (see [Safety disclaimer](#safety-disclaimer)).

## Features

- **Import maps from anywhere:** share a PDF from Drive, Gmail or Files; pick one with the file picker; paste a web link; scan a QR code (such as the one printed on a CalTopo PDF); or drop the PDF into the Portolan folder. Duplicates are caught.
- **One-tap map list,** with the maps that contain your position listed first.
- **Live position:** a blue dot with an accuracy circle, a center-on-me button with follow mode, and an edge arrow with the distance back to the map when you are off it.
- **Fast:** each PDF is rendered once at import into image tiles, so opening, panning and zooming never redraw the PDF.
- **Neatline cropping:** maps are cropped to their map edge by default; the full sheet with its legend, notes and tide tables is one tap away.
- **Land / Marine profile:** one chip switches units (mi/ft or km/m vs nautical miles and knots) and the coordinate readout (UTM, MGRS or lat/lon vs degrees and decimal minutes for a radio call).
- **True or magnetic bearings,** with offline declination. Every bearing shows °T or °M.
- **Range and bearing:** tap the map to set a target and see distance, bearing and time en route.
- **Course over ground:** a vector along your course with ticks at 5, 15 and 30 minutes.
- **Tracks:** record with one button, keep recording with the screen off, and export as GPX. Import GPX tracks and waypoints as overlays.
- **Field hardening:** red/black night mode, a touch lock for rain and pockets, a GPS interval setting, and sheet quilting (every map that covers the view is drawn at once).

## Installing

Signed APKs are published on the [Releases page](https://github.com/nlafevers/portolan/releases).

1. On your phone, open the latest release and download `portolan-<version>.apk`.
2. Open the downloaded file. Android asks you to allow installs from your browser or file manager; allow it, then tap **Install**.
3. To update later, install the newer APK the same way. Your maps, tracks and settings are kept. [Obtainium](https://github.com/ImranR98/Obtainium) can watch this repository and offer updates automatically.

Portolan needs Android 8.0 (API 26) or newer and Google Play Services.

## Your files

On first launch Portolan asks you to choose a folder, for example `Documents/Portolan`. Everything you would miss lives there as ordinary files:

| Path | Contents |
|---|---|
| `Maps/` | Every imported map PDF, named after the map's title. Maps you import from elsewhere are copied here first. |
| `Tracks/` | Every recorded track as a GPX 1.1 file. A track in progress is saved every 5 minutes. |
| `Overlays/` | GPX files you imported as overlays. |
| `portolan-settings.json` | Your settings, rewritten whenever you change one. |

The app's private storage holds only things it can rebuild: the rendered tiles, the tile cache and the map index. Renaming or deleting a map or track in the app renames or deletes its file (deleting asks first). If you delete a PDF from the folder outside the app, its map is marked "file missing" but still displays until you remove it.

**Restoring after a reinstall or on a new phone:**

1. Keep the Portolan folder (or copy it to the new phone).
2. Install Portolan and accept the safety notice.
3. When asked, choose the same folder.
4. Portolan reads `portolan-settings.json`, imports every PDF in `Maps/` (rendering each one again, which takes a moment), and lists every GPX in `Tracks/` and `Overlays/`.

To use a different folder later, go to Settings → Portolan folder. The new folder is scanned; nothing is moved automatically.

## Supported maps

Portolan reads PDFs that carry georeferencing in either common encoding:

- **ISO 32000 GeoPDF** (a `/VP` viewport with a `/Measure` dictionary of subtype `/GEO`).
- **OGC / TerraGo GeoPDF** (the older `/LGIDict` encoding).

When a page carries both, the ISO 32000 one is used. When a page has several georeferenced areas (insets), the largest one is used.

Known to work:

- **QGIS:** Project → Import/Export → Export Map to PDF with **Create Geospatial PDF** ticked.
- **USGS US Topo** and other USGS GeoPDF quadrangles.
- **NOAA Custom Chart** GeoPDF exports.

Projections: anything with an EPSG code, plus WKT for Transverse Mercator (including UTM), Mercator, Lambert Conformal Conic, Albers and Polar Stereographic, and geographic lat/lon. NAD83 is treated as WGS 84 (under 2 m apart in the contiguous US). NAD27 maps are placed with an average datum shift, good to about 20 m, so positions on them are approximate.

Not supported:

- **Encrypted PDFs.** Portolan reads the PDF's structure itself to find the georeferencing and does not decrypt files. Save an unencrypted copy first.
- **Turning the PDF's own layers on and off** (optional content groups). Android's built-in PDF renderer cannot switch them, and a renderer that can would make rendering much slower. The map is shown with its layers as they are set to display by default.
- **PDFs with no georeferencing.** Portolan says so on import. Export them again with georeferencing turned on.
- Online basemaps, routes, AIS and tide data.

## Building

Requirements: JDK 21 and the Android SDK with `platforms;android-36` and `build-tools;36.0.0`. Point `local.properties` at your SDK (`sdk.dir=...`); the Gradle wrapper fetches Gradle 8.14.5.

```bash
./gradlew assembleDebug testDebugUnitTest   # build and run the unit tests
./gradlew lintDebug                         # lint
./gradlew installDebug                      # install on a connected phone
```

The debug APK is written to `app/build/outputs/apk/debug/`. Debug builds install as `com.portolan.app.debug`, alongside a release install.

Releases are published automatically when a version tag is pushed; see [`docs/releasing.md`](docs/releasing.md).

The app is built one step at a time from [`roadmap.md`](roadmap.md), which records every design decision. The skills it refers to (`roadmap-implementer`, `conventional-committer`) are kept in the private repository [`nlafevers/agents`](https://github.com/nlafevers/agents) under `.agents/skills/`. Outside the local sandbox, for example in a cloud session, read them from there.

Test fixtures for the GeoPDF reader are in [`app/src/test/resources/fixtures/`](app/src/test/resources/fixtures/README.md), made by [`tools/make_fixtures.py`](tools/make_fixtures.py).

## Acceptance Checklist

These checks need a real phone. Do them in order on a fresh install. The fixture PDFs are in [`app/src/test/resources/fixtures/`](app/src/test/resources/fixtures/README.md); copy them to the phone first.

Status after the first run on v0.1.0 (2026-12-04): ticked items passed. A note in *italics* says what is still open; "retest in 0.1.1" means it failed in 0.1.0 and has a fix waiting to be checked.

**First launch and the Portolan folder**

- [x] The app launches and shows "Portolan".
- [x] On first launch the safety notice appears before anything else; after "I understand" it does not appear again.
- [x] Choosing a folder creates `Maps/`, `Tracks/`, `Overlays/` and `portolan-settings.json` in it.
- [x] Changing a setting updates `portolan-settings.json` within a few seconds.

**Importing maps**

- [x] A map imported from the file picker or a share shows in the list with its title and size.
- [x] Sharing `iso32000_utm19.pdf` from the Files app adds it to the list.
- [x] Sharing `not_georeferenced.pdf` shows the "no map coordinates" message.
- [x] Sharing the same map twice says "Already in your maps".
- [x] A direct HTTPS link to a GeoPDF imports, and its PDF appears in `Portolan/Maps` in the Files app.
- [ ] A link to a web page that links to a PDF imports that PDF (the [fixtures page](app/src/test/resources/fixtures/README.md#links-for-the-import-checks) lists one). *Not tested yet.*
- [x] A link to a web page with no PDF link shows the web-page message.
- [x] Scanning the QR code on a CalTopo GeoPDF (on paper or on another screen) imports that map.
- [x] Scanning a QR code with plain text shows the text.
- [x] With Wi-Fi and data off, on a phone that has used the scanner before, scanning still works and the download fails with a clear message.
- [x] A PDF copied into `Portolan/Maps` (from a computer or a Syncthing folder) appears after pull-to-refresh.
- [x] Uninstall the app, reinstall it and choose the same folder: every map and setting comes back (maps re-render).

**Rendering**

- [x] The list shows progress and then a thumbnail for an imported map.
- [ ] The thumbnail for `iso32000_utm19_rotate90.pdf` is upright (the same as the unrotated fixture): thumbnails are north up, like the map screen. *Retest in 0.1.1: it was sideways in 0.1.0.*
- [x] A 25 MB, 24 × 40 in QGIS GeoPDF finishes rendering in under two minutes.
- [x] A ready map's tiles load on the map screen (the first time a little slow, after that instant).

**Map screen**

- [ ] A ready map opens at its extent, pans and zooms smoothly in airplane mode, and is cropped at the neatline. *Opens, pans and zooms: passed. Cropping works on CalTopo maps; retest the crop on a QGIS map exported with* Create Geospatial PDF (GeoPDF) *ticked. A plain PDF with* Append georeference information *records no map frame, so it cannot be cropped.*
- [x] A QGIS GeoPDF of an area you know (such as the Wild River map) lines up with a known landmark.
- [ ] The position dot appears within seconds outdoors, and the accuracy circle shrinks as the fix improves. *Not fully tested outdoors yet.*
- [ ] Follow mode tracks you while walking and stops after a pan. *Not tested yet.*
- [ ] Off the map (for example at home with a Wild River map open), the edge arrow points toward the map with a plausible distance. *Direction and distance passed; retest in 0.1.1: the arrow was hidden behind the °T/Land chips at the top.*
- [x] The coordinate readout matches another GPS app.
- [x] The legend and notes of a 24 × 40 in QGIS map are readable in the full-sheet view.

**Profiles and navigation tools**

- [x] Switching to Marine changes the readout to DDM, knots and NM at once.
- [x] The first time Marine is chosen, the one-line safety banner shows.
- [ ] Every bearing on screen carries °T or °M, and in Magnetic mode agrees with a hand compass within a few degrees. *Roughly right; a careful compass check is still to do.*
- [ ] Tapping a summit shows a plausible distance and bearing. *Roughly right; a careful check is still to do.*
- [ ] In a moving car or boat, the course-over-ground vector points along the road or course. *Not tested yet.*

**Tracks and GPX**

*None tested yet.*

- [ ] A 20-minute walk with the screen off records a continuous track.
- [ ] The track keeps recording after the app is swiped away, until Stop.
- [ ] Stop in the notification ends the track, and its GPX appears in `Portolan/Tracks`.
- [ ] The track line grows on the map while walking, and the record button shows the recording state.
- [ ] A shared GPX opens in QGIS.
- [ ] An imported GPX shows on the map.
- [ ] Tracks come back after a reinstall when the same folder is chosen.

**Field hardening**

- [ ] At night, night mode makes the screen dim red with no white areas, and the map is still readable. *Retest in 0.1.1: in 0.1.0 the red covered the map.*
- [ ] With the touch lock on, rain-like taps and swipes do nothing and the dot keeps moving; pressing Volume Down twice unlocks it. *Locking and unlocking passed; the dot while moving is still to test. Retest in 0.1.1: the unlock hint was hidden under the status bar.*
- [ ] Night mode, touch lock and the GPS interval take effect without restarting the app. *The GPS interval is still to test.*
- [ ] At a 30 s GPS interval, an all-day hike uses noticeably less battery than at 1 s. *Not tested yet.*
- [ ] Two adjacent quads show seamlessly side by side with crop on. *Not tested yet. Test sheets: `adjacent_west.pdf` and `adjacent_east.pdf` in the fixtures folder.*

## Safety disclaimer

Portolan is a backup. It is not certified for navigation. Carry official charts and instruments.

A position on a map is only as good as the map's georeferencing, the map's datum and your phone's GPS. Maps can be out of date, phones can fail, and batteries run out. Do not rely on Portolan as your only means of navigation on land or at sea.

## Licence

Portolan is licensed under the GNU General Public License v3.0; see [`LICENSE`](LICENSE).

It uses [Proj4J](https://github.com/locationtech/proj4j) (Apache License 2.0) for coordinate conversion. Proj4J's EPSG table (`proj4j-epsg`) is derived from the EPSG Geodetic Parameter Dataset, which is distributed under the [EPSG terms of use](https://epsg.org/terms-of-use.html).
