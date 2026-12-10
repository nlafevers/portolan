# Testing on a phone

The unit tests (`./gradlew testDebugUnitTest`) cover the GeoPDF reader, the coordinate maths and the app's logic. Everything that needs a real phone, GPS, the camera or the outdoors is checked by hand against this list. The fixture PDFs are in [`app/src/test/resources/fixtures/`](../app/src/test/resources/fixtures/README.md); copy them to the phone first.

**Status as of v0.1.8 (2026-12-10):** a ticked item has passed on a phone. A note in *italics* says what is still open. When a release changes a feature, untick its item until it has been checked again.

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
- [x] A link to a web page that links to a PDF imports that PDF (the [fixtures page](../app/src/test/resources/fixtures/README.md#links-for-the-import-checks) lists one).
- [x] A link to a web page with no PDF link shows the web-page message.
- [x] Scanning the QR code on a CalTopo GeoPDF (on paper or on another screen) imports that map.
- [x] Scanning a QR code with plain text shows the text.
- [x] With Wi-Fi and data off, on a phone that has used the scanner before, scanning still works and the download fails with a clear message.
- [x] A PDF copied into `Portolan/Maps` (from a computer or a Syncthing folder) appears after pull-to-refresh.
- [x] Uninstall the app, reinstall it and choose the same folder: every map and setting comes back (maps re-render).

**Rendering**

- [x] The list shows progress and then a thumbnail for an imported map.
- [x] The thumbnail for `iso32000_utm19_rotate90.pdf` is upright (the same as the unrotated fixture): thumbnails are north up, like the map screen.
- [x] A 25 MB, 24 × 40 in QGIS GeoPDF finishes rendering in under two minutes.
- [x] A ready map's tiles load on the map screen (the first time a little slow, after that instant).

**Map screen**

- [x] A ready map opens at its extent, pans and zooms smoothly in airplane mode, and is cropped at the neatline. *Passed on CalTopo and on the Wild River QGIS GeoPDF. A QGIS PDF exported with* Append georeference information *instead of* Create Geospatial PDF (GeoPDF) *records no map frame, so it cannot be cropped.*
- [x] A QGIS GeoPDF of an area you know (such as the Wild River map) lines up with a known landmark.
- [x] The position dot appears within seconds outdoors, and the accuracy circle shrinks as the fix improves.
- [x] Follow mode tracks you while walking and stops after a pan.
- [ ] Off the map (for example at home with a Wild River map open), the arrow in the top-left corner points toward the map with a plausible distance and turns as the map rotates; tapping it shows the map and your position. With the position on the map but off screen, the arrow points to it and tapping it centers on you. *Moved to the top-left corner in 0.1.5; not tested yet.*
- [ ] Opening a map you are not on offers "Switch to <the map you are on>"; tapping Switch opens that map, jumps to your position and turns follow on, and tapping X dismisses the offer. Maps already on screen do not reload when you switch or pan across a map edge. *Switch fixed in 0.1.7 and made faster in 0.1.8; not tested yet.*
- [x] The coordinate readout matches another GPS app.
- [x] The legend and notes of a 24 × 40 in QGIS map are readable in the full-sheet view.

**Profiles and navigation tools**

- [ ] Switching **Profile** to Marine in the map's ⋮ menu changes the readout to DDM, knots and NM at once. *Moved from a chip to the menu in 0.1.6; retest.*
- [ ] The first time Marine is chosen, the one-line safety banner shows. *Retest after the move to the menu in 0.1.6.*
- [ ] **North** in the map's ⋮ menu switches between true and magnetic. Every bearing on screen carries °T or °M, and in Magnetic mode agrees with a hand compass within a few degrees. *Roughly right; a careful compass check is still to do.*
- [ ] The line under the coordinates shows the declination at your position (for example `Decl 14.3° W`) next to the accuracy, and it matches NOAA's calculator (ngdc.noaa.gov/geomag/calculators) to within a few tenths. *New in 0.1.7; not tested yet.*
- [ ] Tapping a summit shows a plausible distance and bearing. *Roughly right; a careful check is still to do.*
- [ ] In a moving car or boat, the course-over-ground vector points along the road or course. *Not tested yet.*
- [ ] Turning off **Course line in Land** in Settings hides the course line in Land at once, and Marine still shows it. *New in 0.1.5; not tested yet.*

**Tracks and GPX**

- [ ] A 20-minute walk with the screen off records a continuous track.
- [x] The track keeps recording after the app is swiped away, until Stop.
- [ ] Stop in the notification ends the track, and its GPX appears in `Portolan/Tracks`.
- [x] The track line grows on the map while walking, and the record button shows the recording state.
- [x] A shared GPX opens in QGIS.
- [x] An imported GPX shows on the map, and its visibility toggle works.
- [x] Tracks come back after a reinstall when the same folder is chosen.

**Field hardening**

- [x] At night, night mode makes the screen dim red with no white areas, and the map is still readable.
- [x] With the touch lock on, rain-like taps and swipes do nothing and the dot keeps moving; pressing Volume Down twice unlocks it.
- [x] Night mode, touch lock and the GPS interval take effect without restarting the app.
- [ ] At a 30 s GPS interval, an all-day hike uses noticeably less battery than at 1 s. *Not tested yet.*
- [ ] **Crop to map edge** is in Settings (no longer in the map menu) and switching it there crops or uncrops an open map when you go back to it. *Moved in 0.1.6; not tested yet.*
- [x] Two adjacent quads show seamlessly side by side with crop on (tested with `adjacent_west.pdf` and `adjacent_east.pdf` from the fixtures folder).

**Map list**

- [ ] Dragging a map's handle in the map list moves it, the new order is still there after restarting the app, and where two maps overlap, the one higher in the list is drawn on top (`iso32000_utm19.pdf` and `iso32000_geographic.pdf` overlap). Move up and Move down in the long-press menu do the same. *Dragging, stacking and Move up/down passed in 0.1.2; keeping the order after a restart is still to check.*
- [ ] Tapping the eye on a map card hides that map from the other maps (and from "Switch to"), the card says "Hidden on other maps", and the map still opens on its own. Tapping it again brings it back. *Not tested yet.*
- [ ] The first time a map higher in the list covers the open map, a one-time hint explains it. *Not tested yet.*
- [ ] The sort menu (the list icon in the map list) offers Stack order, Nearest, Name and Recently opened; Nearest puts the maps you are on first. Drag handles and Move up/down appear only in Stack order, and the stacking on the map does not change with the sort. The chosen sort comes back after swiping the app away and opening it again. *Not tested yet.*
- [ ] Search filters the list by map name as you type, and closing it shows every map again. *Not tested yet.*
- [ ] The Tracks button (the line with dots) opens Tracks. *Not tested yet.*
