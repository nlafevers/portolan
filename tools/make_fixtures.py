"""Make the GeoPDF test fixtures in app/src/test/resources/fixtures/.

Needs Python 3 with GDAL (osgeo, 3.8 or newer), numpy and the qpdf command.
Run from the repo root:  python3 tools/make_fixtures.py
It writes into the fixtures folder and rewrites expected.json. The expected
lat/lon values come from GDAL/PROJ transforming the source raster's corner
and test coordinates, independently of any PDF parsing.
"""
import os, sys
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "test", "resources", "fixtures")
os.makedirs(OUT, exist_ok=True)
os.chdir(OUT)
import json, numpy as np, subprocess
from osgeo import gdal, osr
gdal.UseExceptions(); osr.UseExceptions()
W,H=300,400
def src(name, epsg, ulx, uly, px):
    d=gdal.GetDriverByName('GTiff').Create(name,W,H,3,gdal.GDT_Byte)
    d.SetGeoTransform([ulx,px,0,uly,0,-px]); s=osr.SpatialReference(); s.ImportFromEPSG(epsg); d.SetProjection(s.ExportToWkt())
    yy,xx=np.indices((H,W))
    d.GetRasterBand(1).WriteArray(((xx//50+yy//50)%2*200+30).astype('uint8'))
    d.GetRasterBand(2).WriteArray((xx*255//W).astype('uint8'))
    d.GetRasterBand(3).WriteArray((yy*255//H).astype('uint8'))
    d=None
src('utm19.tif',26919,320000,4910000,50.0)
src('nad27.tif',26719,320000,4910000,50.0)
src('geo.tif',4326,-71.30,44.35,0.0006)
src('merc.tif',3395,-7930000,5490000,50.0)
fx={}
def make(out, tif, enc, margin=0):
    co=[f'GEO_ENCODING={enc}','DPI=72','COMPRESS=JPEG','JPEG_QUALITY=60']
    if margin: co.append(f'MARGIN={margin}')
    gdal.Translate(out,tif,format='PDF',creationOptions=co)
    ds=gdal.Open(tif); gt=ds.GetGeoTransform(); s=osr.SpatialReference(); s.ImportFromWkt(ds.GetProjection())
    t=osr.SpatialReference(); t.ImportFromEPSG(4326); t.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER); s.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
    ct=osr.CoordinateTransformation(s,t)
    pageW,pageH=W+2*margin,H+2*margin
    pts=[]
    for (u,v) in [(0,0),(W,0),(W,H),(0,H),(W/2,H/2),(75,300)]:  # raster px (col,row)
        X=gt[0]+u*gt[1]; Y=gt[3]+v*gt[5]
        lon,lat,_=ct.TransformPoint(X,Y)
        pts.append({"pageX":margin+u,"pageY":margin+(H-v),"lat":round(lat,8),"lon":round(lon,8)})
    fx[out]={"encoding":enc,"sourceEpsg":int(s.GetAuthorityCode(None)),"pageWidthPt":pageW,"pageHeightPt":pageH,"marginPt":margin,"points":pts}
make('iso32000_utm19.pdf','utm19.tif','ISO32000')
make('ogcbp_utm19.pdf','utm19.tif','OGC_BP')
make('both_utm19.pdf','utm19.tif','BOTH')
make('iso32000_utm19_margin.pdf','utm19.tif','ISO32000',36)
make('ogcbp_utm19_margin.pdf','utm19.tif','OGC_BP',36)
make('ogcbp_nad27.pdf','nad27.tif','OGC_BP')
make('iso32000_geographic.pdf','geo.tif','ISO32000')
make('iso32000_mercator.pdf','merc.tif','ISO32000')
gdal.Translate('not_georeferenced.pdf','utm19.tif',format='PDF',creationOptions=['GEO_ENCODING=NONE','DPI=72','COMPRESS=JPEG','JPEG_QUALITY=60'])
subprocess.run(['qpdf','--object-streams=generate','iso32000_utm19.pdf','iso32000_utm19_objstm.pdf'],check=True)
subprocess.run(['qpdf','--rotate=+90','iso32000_utm19.pdf','iso32000_utm19_rotate90.pdf'],check=True)
fx['iso32000_utm19_objstm.pdf']=dict(fx['iso32000_utm19.pdf'],note="same as iso32000_utm19.pdf, rewritten by qpdf with an xref stream and object streams")
fx['iso32000_utm19_rotate90.pdf']=dict(fx['iso32000_utm19.pdf'],note="same as iso32000_utm19.pdf with /Rotate 90 on the page; pageX/pageY are unrotated PDF user space")
fx['not_georeferenced.pdf']={"encoding":"NONE","note":"plain PDF, no VP or LGIDict: the parser must report 'not georeferenced'"}
json.dump(fx,open('expected.json','w'),indent=2)

for f in os.listdir('.'):
    if f.endswith('.tif') or f.endswith('.aux.xml'):
        os.remove(f)
