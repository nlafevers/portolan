# Portolan

## Overview

Portolan is an offline Android app that shows your GPS position on your own georeferenced PDF maps and charts. It is meant for backcountry hiking and skiing, and as a backup for nautical charts. It needs no account, and once a map is imported it needs no network.

Portolan is a backup and convenience tool. It is not certified for navigation (see [Safety disclaimer](#safety-disclaimer)).

> **Beta.** Portolan is in beta testing. Everything listed below is built, and most of it has been checked on a phone, but GPS tracking, follow mode and battery use have not yet had long field tests. Please [report problems](#reporting-problems) and keep another way to navigate with you.

## Features

- **Import maps from anywhere:** share a PDF from Drive, Gmail or Files; pick one with the file picker; paste a web link; scan a QR code (such as the one printed on a CalTopo PDF); or drop the PDF into the Portolan folder. Duplicates are caught.
- **One-tap map list,** with a "You are here" badge on maps that contain your position, a name search, and a sort menu: stack order (yours, set by dragging), nearest, name or recently opened.
- **Live position:** a blue dot with an accuracy circle, a center-on-me button with follow mode, and an arrow in the top-left corner with the distance back to the map when you are off it.
- **Fast:** each PDF is rendered once at import into image tiles, so opening, panning and zooming never redraw the PDF.
- **Neatline cropping:** maps are cropped to their map edge by default; the full sheet with its legend, notes and tide tables is one tap away.
- **Land / Marine profile:** one item in the map menu switches units (mi/ft or km/m vs nautical miles and knots) and the coordinate readout (UTM, MGRS or lat/lon vs degrees and decimal minutes for a radio call).
- **True or magnetic bearings,** with offline declination for your position (shown under the coordinates), switched in the map menu. Every bearing shows °T or °M.
- **Range and bearing:** tap the map to set a target and see distance, bearing and time en route.
- **Course over ground:** a vector along your course with ticks at 5, 15 and 30 minutes (it can be turned off for Land in Settings).
- **Tracks:** record with one button, keep recording with the screen off, and export as GPX. Import GPX tracks and waypoints as overlays.
- **Field hardening:** red/black night mode, a touch lock for rain and pockets, a GPS interval setting, and sheet quilting (every map that covers the view is drawn at once, in the map list's order: drag a map's handle in stack order to put it higher, and the top of the stack is drawn on top; the eye on a map hides it from the others).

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

- **QGIS:** in a print layout, **Layout → Export as PDF…** with both **Create Geospatial PDF (GeoPDF)** and **Append georeference information** ticked. QGIS writes no map coordinates without the second box, and gives no warning. With only the second box, the coordinates cover the whole page, so the map can't be cropped to its edge.
- **CalTopo** PDF exports.
- **USGS US Topo** and other USGS GeoPDF quadrangles.
- **NOAA Custom Chart** GeoPDF exports.

Projections: anything with an EPSG code, plus WKT for Transverse Mercator (including UTM), Mercator, Lambert Conformal Conic, Albers and Polar Stereographic, and geographic lat/lon. NAD83 is treated as WGS 84 (under 2 m apart in the contiguous US). NAD27 maps are placed with an average datum shift, good to about 20 m, so positions on them are approximate.

Not supported:

- **Encrypted PDFs.** Portolan reads the PDF's structure itself to find the georeferencing and does not decrypt files. Save an unencrypted copy first.
- **Turning the PDF's own layers on and off** (optional content groups). Android's built-in PDF renderer cannot switch them, and a renderer that can would make rendering much slower. The map is shown with its layers as they are set to display by default.
- **PDFs with no georeferencing.** Portolan says so on import, or on pull-to-refresh for a PDF copied into `Maps/`. Export them again with georeferencing turned on.
- Online basemaps, routes, AIS and tide data.

## Privacy

- Your position never leaves your phone. Portolan has no account, no analytics and no ads, and sends nothing anywhere.
- The only network use is downloading a map when you import one from a link or a QR code.
- **Location** is used to show your position and record tracks. Tracks keep recording with the screen off, through a foreground service with a notification.
- **Notifications** are only for that recording notification.
- The QR scanner is Google's code scanner in Play Services. It opens its own camera screen, so Portolan has no camera permission.

## Reporting problems

Please open an issue on the [Issues page](https://github.com/nlafevers/portolan/issues). The form asks for what helps most:

- your phone model and Android version;
- the Portolan version (Settings → About, or the release you installed);
- where the map came from (QGIS, CalTopo, USGS, NOAA, …) and, if you can share it, a link to the PDF;
- what you did, what you expected and what happened instead.

Ideas and feature requests are welcome as issues too.

## Building

Requirements: JDK 21 and the Android SDK with `platforms;android-36` and `build-tools;36.0.0`. Point `local.properties` at your SDK (`sdk.dir=...`); the Gradle wrapper fetches Gradle 8.14.5.

```bash
./gradlew assembleDebug testDebugUnitTest   # build and run the unit tests
./gradlew lintDebug                         # lint
./gradlew installDebug                      # install on a connected phone
```

The debug APK is written to `app/build/outputs/apk/debug/`. Debug builds install as `com.portolan.app.debug`, alongside a release install.

Releases are built, signed and published by GitHub Actions when a version tag is pushed.

The app was built one step at a time from [`roadmap.md`](roadmap.md), the development plan, which records every design decision and the reasons for it. The checks that need a real phone, and how far they have got, are in [`docs/testing.md`](docs/testing.md).

Test fixtures for the GeoPDF reader are in [`app/src/test/resources/fixtures/`](app/src/test/resources/fixtures/README.md), made by [`tools/make_fixtures.py`](tools/make_fixtures.py).

## Safety disclaimer

Portolan is a backup. It is not certified for navigation. Carry official charts and instruments.

A position on a map is only as good as the map's georeferencing, the map's datum and your phone's GPS. Maps can be out of date, phones can fail, and batteries run out. Do not rely on Portolan as your only means of navigation on land or at sea.

## Licence

Portolan is licensed under the GNU General Public License v3.0; see [`LICENSE`](LICENSE).

It uses [Proj4J](https://github.com/locationtech/proj4j) (Apache License 2.0) for coordinate conversion. Proj4J's EPSG table (`proj4j-epsg`) is derived from the EPSG Geodetic Parameter Dataset, which is distributed under the [EPSG terms of use](https://epsg.org/terms-of-use.html).
