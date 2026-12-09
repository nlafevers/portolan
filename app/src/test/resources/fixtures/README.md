# GeoPDF test fixtures

Small GeoPDFs for the parser and georeferencing tests. They were made in the planning pass with GDAL 3.8 and qpdf by [`tools/make_fixtures.py`](../../../../../tools/make_fixtures.py), from synthetic rasters (a checkerboard with colour ramps), 300 × 400 px at 72 dpi, so one pixel is one PDF point. Regenerating them gives the same `expected.json`. The qpdf-made files differ byte for byte because of their random `/ID`.

| File | What it tests |
|---|---|
| `iso32000_utm19.pdf` | ISO 32000 (`/VP` → `/Measure /GEO`), NAD83 UTM 19N (EPSG 26919), 50 m pixels, page 300 × 400 pt |
| `iso32000_utm19_margin.pdf` | Same map with a 36 pt margin, so the viewport `/BBox` is `[36 36 336 436]` on a 372 × 472 pt page |
| `iso32000_utm19_objstm.pdf` | Same as `iso32000_utm19.pdf`, rewritten with an xref stream and object streams |
| `iso32000_utm19_rotate90.pdf` | Same, with `/Rotate 90` on the page |
| `iso32000_geographic.pdf` | ISO 32000, geographic WGS 84 (EPSG 4326) |
| `iso32000_mercator.pdf` | ISO 32000, World Mercator (EPSG 3395), like many nautical charts |
| `ogcbp_utm19.pdf` | OGC best practice / TerraGo `/LGIDict` with `/CTM`, `/Neatline` and `/Projection` (with WKT) |
| `ogcbp_utm19_margin.pdf` | Same with a 36 pt margin |
| `ogcbp_nad27.pdf` | `/LGIDict`, NAD27 UTM 19N (EPSG 26719), datum code `NAS` |
| `both_utm19.pdf` | Both encodings on one page |
| `not_georeferenced.pdf` | A plain PDF with no georeferencing |
| `adjacent_west.pdf`, `adjacent_east.pdf` | Two sheets that share an edge, each with a 36 pt margin, for the seam and crop checks on a phone. Made by [`tools/make_adjacent_sheets.py`](../../../../../tools/make_adjacent_sheets.py), not listed in `expected.json` |

## expected.json

For each file: the encoding, the source EPSG code, the page size and margin in points, and six test points. Each point gives `pageX`, `pageY` in **unrotated PDF user space** (origin bottom left, y up) and the true WGS 84 `lat`, `lon`, computed by GDAL/PROJ from the source raster's own georeferencing, not from the PDF. The points are the four raster corners, the centre and one off-centre point.

Tolerances used by the tests: 2 m for every file, except 25 m for `ogcbp_nad27.pdf`, because Portolan places NAD27 with a mean datum shift (measured 18 m off PROJ's result at the first corner).

Proj4J 1.5.0 reproduces the EPSG 26919 and EPSG 3395 corner values to within 1e-8 degrees.

## Links for the import checks

The [phone checks](../../../../../docs/testing.md) need a few links to try on the phone:

- Direct link to a GeoPDF: <https://raw.githubusercontent.com/nlafevers/portolan/main/app/src/test/resources/fixtures/iso32000_utm19_margin.pdf>
- Web page that links to a PDF: this page on GitHub,
  <https://github.com/nlafevers/portolan/blob/main/app/src/test/resources/fixtures/README.md>, whose only PDF link is the one above.

The linked file is the margin fixture, so it also shows the crop: with **Crop to map edge** on, its white 36 pt margin is hidden.
