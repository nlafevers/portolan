"""Make two adjacent GeoPDF test sheets for the quilting and crop checks on a phone.

Writes adjacent_west.pdf (blue) and adjacent_east.pdf (tan) into
app/src/test/resources/fixtures/. Each is 15 x 20 km in NAD83 / UTM 19N
(50 m pixels, 300 x 400 pt) with a 36 pt white margin, and they share the
easting 335000 edge. Black 1 km grid lines sit at the same ground positions on
both, so they should run straight across the join.

Needs Python 3 with GDAL (osgeo) and numpy. Run from the repo root:
python3 tools/make_adjacent_sheets.py
"""
import os
import numpy as np
from osgeo import gdal, osr

gdal.UseExceptions()
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "test", "resources", "fixtures")
W, H, PX, TOP = 300, 400, 50, 4910000


def sheet(name, ulx, tint):
    tif = os.path.join(OUT, name + ".tif")
    d = gdal.GetDriverByName("GTiff").Create(tif, W, H, 3, gdal.GDT_Byte)
    d.SetGeoTransform([ulx, PX, 0, TOP, 0, -PX])
    s = osr.SpatialReference()
    s.ImportFromEPSG(26919)
    d.SetProjection(s.ExportToWkt())
    yy, xx = np.indices((H, W))
    grid = ((ulx + xx * PX) % 1000 < PX) | ((TOP - yy * PX) % 1000 < PX)
    for band, base in enumerate(tint):
        a = np.full((H, W), base, "uint8")
        a[grid] = 0
        d.GetRasterBand(band + 1).WriteArray(a)
    d = None
    gdal.Translate(os.path.join(OUT, name + ".pdf"), tif, format="PDF",
                   creationOptions=["GEO_ENCODING=ISO32000", "DPI=72", "MARGIN=36", "COMPRESS=JPEG", "JPEG_QUALITY=80"])
    os.remove(tif)


sheet("adjacent_west", 320000, (170, 210, 240))
sheet("adjacent_east", 335000, (240, 215, 170))
