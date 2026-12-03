package org.hortonmachine.gears;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeNoException;

import org.eclipse.imagen.Interpolation;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.cs.AxisDirection;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.coverage.grid.GridCoverage2D;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.feature.simple.SimpleFeatureBuilder;
import org.geotools.feature.simple.SimpleFeatureTypeBuilder;
import org.geotools.geometry.jts.JTS;
import org.geotools.referencing.CRS;
import org.geotools.referencing.operation.transform.AbstractMathTransform;
import org.hortonmachine.gears.libs.modules.HMRaster;
import org.hortonmachine.gears.utils.HMTestMaps;
import org.hortonmachine.gears.utils.RegionMap;
import org.hortonmachine.gears.utils.coverage.CoverageUtilities;
import org.hortonmachine.gears.utils.crs.CrsUtilities;
import org.hortonmachine.gears.utils.crs.HMCrsRegistry;
import org.hortonmachine.gears.utils.crs.HMCrsTransformer;
import org.junit.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;

public class TestCrs {

    private static final double TOL_DEGREES = 1e-7;
    private static final double TOL_METERS = 1e-2;

    @Test
    public void test6933To4326AtOrigin() throws Exception {
    	HMCrsRegistry.INSTANCE.init();
		CoordinateReferenceSystem sourceCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:6933", true);
        CoordinateReferenceSystem targetCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true);

        assertNotNull(sourceCrs);
        assertNotNull(targetCrs);

        MathTransform transform = CRS.findMathTransform(sourceCrs, targetCrs, true);
        assertNotNull(transform);

        GeometryFactory gf = new GeometryFactory();

        // In EPSG:6933, (0,0) should map to lon=0, lat=0
        Point sourcePoint = gf.createPoint(new Coordinate(0.0, 0.0));
        Point targetPoint = (Point) JTS.transform(sourcePoint, transform);

        assertEquals(0.0, targetPoint.getX(), TOL_DEGREES); // longitude
        assertEquals(0.0, targetPoint.getY(), TOL_DEGREES); // latitude
    }

    @Test
    public void test6933To4326RoundTrip() throws Exception {
    	HMCrsRegistry.INSTANCE.init();
		CoordinateReferenceSystem sourceCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:6933", true);
        CoordinateReferenceSystem targetCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true);

        MathTransform to4326 = CRS.findMathTransform(sourceCrs, targetCrs, true);
        MathTransform to6933 = CRS.findMathTransform(targetCrs, sourceCrs, true);

        GeometryFactory gf = new GeometryFactory();

        Point p6933 = gf.createPoint(new Coordinate(964862.802509, 1269436.7435378));
        Point p4326 = (Point) JTS.transform(p6933, to4326);
        Point p6933Back = (Point) JTS.transform(p4326, to6933);
        assertEquals(p4326.getX(), 10.0, TOL_DEGREES);
        assertEquals(p4326.getY(), 10.0, TOL_DEGREES);
        assertEquals(p6933.getX(), p6933Back.getX(), TOL_METERS);
        assertEquals(p6933.getY(), p6933Back.getY(), TOL_METERS);
    }

    @Test
    public void testHMCrsTransformerCoordinateGeometryAndEnvelopeMethods() throws Exception {
        HMCrsRegistry.INSTANCE.init();

        CoordinateReferenceSystem sourceCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:32632", true);
        CoordinateReferenceSystem targetCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true);
        MathTransform expectedTransform = CRS.findMathTransform(sourceCrs, targetCrs, true);

        HMCrsTransformer transformer = new HMCrsTransformer(sourceCrs, targetCrs);
        transformer.setAcceptLenientDatumShift(true);

        HMCrsTransformer transformerFromCodes = new HMCrsTransformer("EPSG:32632", "EPSG:4326", false, true);
        transformerFromCodes.setAcceptLenientDatumShift(true);

        MathTransform mathTransform = transformer.getMathTransform();
        assertNotNull(mathTransform);
        assertNotNull(transformerFromCodes.getMathTransform());

        Coordinate sourceCoordinate = HMTestMaps.getCenterCoord();
        Coordinate expectedCoordinate = JTS.transform(sourceCoordinate, null, expectedTransform);
        Coordinate transformedCoordinate = transformer.transform(sourceCoordinate);
        Coordinate transformedCoordinateFromCodes = transformerFromCodes.transform(sourceCoordinate);

        assertEquals(expectedCoordinate.x, transformedCoordinate.x, TOL_DEGREES);
        assertEquals(expectedCoordinate.y, transformedCoordinate.y, TOL_DEGREES);
        assertEquals(expectedCoordinate.x, transformedCoordinateFromCodes.x, TOL_DEGREES);
        assertEquals(expectedCoordinate.y, transformedCoordinateFromCodes.y, TOL_DEGREES);

        GeometryFactory gf = new GeometryFactory();
        Point point = gf.createPoint(sourceCoordinate);
        Point transformedPoint = (Point) transformer.transform(point);
        assertEquals(expectedCoordinate.x, transformedPoint.getX(), TOL_DEGREES);
        assertEquals(expectedCoordinate.y, transformedPoint.getY(), TOL_DEGREES);

        RegionMap region = HMTestMaps.getEnvelopeparams();
        Envelope sourceEnvelope = new Envelope(region.getWest(), region.getEast(), region.getSouth(), region.getNorth());
        Envelope expectedEnvelope = JTS.transform(sourceEnvelope, expectedTransform);
        Envelope transformedEnvelope = transformer.transform(sourceEnvelope);
        Envelope densifiedEnvelope = transformer.transformDensified(sourceEnvelope, 10);

        assertEquals(expectedEnvelope.getMinX(), transformedEnvelope.getMinX(), TOL_DEGREES);
        assertEquals(expectedEnvelope.getMaxX(), transformedEnvelope.getMaxX(), TOL_DEGREES);
        assertEquals(expectedEnvelope.getMinY(), transformedEnvelope.getMinY(), TOL_DEGREES);
        assertEquals(expectedEnvelope.getMaxY(), transformedEnvelope.getMaxY(), TOL_DEGREES);
        assertTrue(densifiedEnvelope.getWidth() >= transformedEnvelope.getWidth());
        assertTrue(densifiedEnvelope.getHeight() >= transformedEnvelope.getHeight());
    }

    @Test
    public void testHMCrsTransformerFeatureMethods() throws Exception {
        HMCrsRegistry.INSTANCE.init();

        CoordinateReferenceSystem sourceCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:32632", true);
        CoordinateReferenceSystem targetCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true);
        HMCrsTransformer transformer = new HMCrsTransformer(sourceCrs, targetCrs);

        SimpleFeatureCollection sourceCollection = HMTestMaps.getTestFC();
        SimpleFeatureCollection transformedCollection = transformer.transform(sourceCollection);
        assertTrue(HMCrsRegistry.crsEquals(targetCrs, transformedCollection.getSchema().getCoordinateReferenceSystem()));

        SimpleFeatureIterator sourceIterator = sourceCollection.features();
        SimpleFeatureIterator transformedIterator = transformedCollection.features();
        try {
            while( sourceIterator.hasNext() ) {
                SimpleFeature sourceFeature = sourceIterator.next();
                SimpleFeature transformedFeature = transformedIterator.next();
                Coordinate expected = transformer.transform(((Point) sourceFeature.getDefaultGeometry()).getCoordinate());
                Point transformedPoint = (Point) transformedFeature.getDefaultGeometry();
                assertEquals(expected.x, transformedPoint.getX(), TOL_DEGREES);
                assertEquals(expected.y, transformedPoint.getY(), TOL_DEGREES);
                assertEquals(sourceFeature.getAttribute("cat"), transformedFeature.getAttribute("cat"));
            }
        } finally {
            sourceIterator.close();
            transformedIterator.close();
        }

        SimpleFeatureTypeBuilder builder = new SimpleFeatureTypeBuilder();
        builder.setName("singleFeature");
        builder.setCRS(sourceCrs);
        builder.add("the_geom", Point.class);
        builder.add("id", Integer.class);
        SimpleFeatureType type = builder.buildFeatureType();
        SimpleFeatureBuilder featureBuilder = new SimpleFeatureBuilder(type);
        Coordinate sourceCoordinate = HMTestMaps.getCenterCoord();
        featureBuilder.addAll(new Object[]{new GeometryFactory().createPoint(sourceCoordinate), Integer.valueOf(7)});
        SimpleFeature singleFeature = featureBuilder.buildFeature("singleFeature.1");

        SimpleFeature transformedFeature = transformer.transform(singleFeature);
        assertSame(singleFeature, transformedFeature);
        Coordinate expected = transformer.transform(sourceCoordinate);
        Point transformedPoint = (Point) transformedFeature.getDefaultGeometry();
        assertEquals(expected.x, transformedPoint.getX(), TOL_DEGREES);
        assertEquals(expected.y, transformedPoint.getY(), TOL_DEGREES);
        assertEquals(Integer.valueOf(7), transformedFeature.getAttribute("id"));
    }

    @Test
    public void testHMCrsTransformerFeaturesWithoutCrs() throws Exception {
        HMCrsRegistry.INSTANCE.init();
        // features without a crs, as read from a GeoJSON without crs member, in lon/lat
        SimpleFeatureTypeBuilder builder = new SimpleFeatureTypeBuilder();
        builder.setName("noCrs");
        builder.add("the_geom", Point.class);
        builder.add("id", Integer.class);
        SimpleFeatureType type = builder.buildFeatureType();
        SimpleFeatureBuilder featureBuilder = new SimpleFeatureBuilder(type);
        featureBuilder.addAll(new Object[]{new GeometryFactory().createPoint(new Coordinate(11.0, 46.5)), Integer.valueOf(1)});
        org.geotools.feature.DefaultFeatureCollection noCrs = new org.geotools.feature.DefaultFeatureCollection("noCrs", type);
        noCrs.add(featureBuilder.buildFeature("noCrs.1"));

        HMCrsTransformer transformer = new HMCrsTransformer("EPSG:4326", "EPSG:32632", true, true);
        SimpleFeatureCollection transformed = transformer.transform(noCrs);
        assertTrue(HMCrsRegistry.crsEquals(HMCrsRegistry.INSTANCE.getCrs("EPSG:32632"),
                transformed.getSchema().getCoordinateReferenceSystem()));
        Coordinate expected = transformer.transform(new Coordinate(11.0, 46.5));
        try (SimpleFeatureIterator iterator = transformed.features()) {
            SimpleFeature feature = iterator.next();
            Point point = (Point) feature.getDefaultGeometry();
            assertEquals(expected.x, point.getX(), TOL_METERS);
            assertEquals(expected.y, point.getY(), TOL_METERS);
            assertEquals(Integer.valueOf(1), feature.getAttribute("id"));
        }
    }

    @Test
    public void testHMCrsTransformer4326To102700() throws Exception {
        HMCrsRegistry.INSTANCE.init();

        // EPSG:4326 uses (lat, lon) axis order by default in GeoTools.
        // fromLongitudeFirst=true lets us pass (lon, lat) as expected by most callers.
        // EPSG:102700 (Montana State Plane, NAD83) is a projected CRS whose default
        // axis order is already (easting, northing), so toLongitudeFirst=false.
        HMCrsTransformer transformer = new HMCrsTransformer("EPSG:4326", "EPSG:102700", true, false);
        transformer.setAcceptLenientDatumShift(true);

        // A point near the centre of Montana: lon=-109.5, lat=47.0
        Coordinate source4326 = new Coordinate(-109.5, 47.0);
        Coordinate projected = transformer.transform(source4326);

        // Montana State Plane values should be in the hundreds-of-thousands of metres range
        assertTrue("Easting should be positive", projected.x > 0);
        assertTrue("Northing should be positive", projected.y > 0);

        // Round-trip back to 4326
        HMCrsTransformer inverse = new HMCrsTransformer("EPSG:102700", "EPSG:4326", false, true);
        inverse.setAcceptLenientDatumShift(true);
        Coordinate roundTrip = inverse.transform(projected);

        assertEquals(source4326.x, roundTrip.x, TOL_DEGREES);
        assertEquals(source4326.y, roundTrip.y, TOL_DEGREES);
    }

    @Test
    public void testHMCrsTransformerTransformPoints() throws Exception {
        HMCrsTransformer transformer = new HMCrsTransformer(HMCrsRegistry.INSTANCE.getCrs("EPSG:32612"),
                HMCrsRegistry.INSTANCE.getCrs("EPSG:5070"));
        double[] coords = {500000, 5000000, 510000, 5010000, 520000, 5020000};
        transformer.transformPoints(coords, 3);
        for( int i = 0; i < 3; i++ ) {
            Coordinate expected = transformer.transform(new Coordinate(500000 + i * 10000, 5000000 + i * 10000));
            assertEquals(expected.x, coords[i * 2], 1E-6);
            assertEquals(expected.y, coords[i * 2 + 1], 1E-6);
        }

        // a transform failing on a point: the others are transformed, the failing one is NaN
        MathTransform failingOnNegativeX = new AbstractMathTransform(){
            @Override
            public int getSourceDimensions() {
                return 2;
            }
            @Override
            public int getTargetDimensions() {
                return 2;
            }
            @Override
            public void transform( double[] srcPts, int srcOff, double[] dstPts, int dstOff, int numPts )
                    throws TransformException {
                for( int i = 0; i < numPts * 2; i += 2 ) {
                    if (srcPts[srcOff + i] < 0) {
                        throw new TransformException("negative x");
                    }
                    dstPts[dstOff + i] = srcPts[srcOff + i] * 2;
                    dstPts[dstOff + i + 1] = srcPts[srcOff + i + 1] * 2;
                }
            }
        };
        double[] points = {1, 2, -3, 4, 5, 6};
        HMCrsTransformer.transformPoints(failingOnNegativeX, points, 3);
        assertEquals(2, points[0], 0);
        assertEquals(4, points[1], 0);
        assertTrue(Double.isNaN(points[2]) && Double.isNaN(points[3]));
        assertEquals(10, points[4], 0);
        assertEquals(12, points[5], 0);
    }

    // -----------------------------------------------------------------------
    // HMCrsRegistry – EPSG codes, bare integers, lowercase authority
    // -----------------------------------------------------------------------

    @Test
    public void testRegistry_epsg4326() throws Exception {
        HMCrsRegistry.INSTANCE.init();
        assertNotNull(HMCrsRegistry.INSTANCE.getCrs("EPSG:4326"));
    }

    @Test
    public void testRegistry_epsg32632() throws Exception {
        HMCrsRegistry.INSTANCE.init();
        assertNotNull(HMCrsRegistry.INSTANCE.getCrs("EPSG:32632"));
    }

    @Test
    public void testRegistry_lowercaseAuthority_epsg4326() throws Exception {
        HMCrsRegistry.INSTANCE.init();
        CoordinateReferenceSystem byUpper = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326");
        CoordinateReferenceSystem byLower = HMCrsRegistry.INSTANCE.getCrs("epsg:4326");
        assertNotNull(byLower);
        assertTrue(CRS.equalsIgnoreMetadata(byUpper, byLower));
    }

    @Test
    public void testRegistry_bareInt4326_treatedAsEpsg() throws Exception {
        HMCrsRegistry.INSTANCE.init();
        CoordinateReferenceSystem byFull = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326");
        CoordinateReferenceSystem byInt  = HMCrsRegistry.INSTANCE.getCrs("4326");
        assertNotNull(byInt);
        assertTrue(CRS.equalsIgnoreMetadata(byFull, byInt));
    }

    @Test
    public void testRegistry_bareInt32632_treatedAsEpsg() throws Exception {
        HMCrsRegistry.INSTANCE.init();
        CoordinateReferenceSystem byFull = HMCrsRegistry.INSTANCE.getCrs("EPSG:32632");
        CoordinateReferenceSystem byInt  = HMCrsRegistry.INSTANCE.getCrs("32632");
        assertNotNull(byInt);
        assertTrue(CRS.equalsIgnoreMetadata(byFull, byInt));
    }

    // -----------------------------------------------------------------------
    // HMCrsRegistry – ESRI authority
    //
    // If the ESRI factory is absent the test is skipped via assumeNoException.
    // -----------------------------------------------------------------------

    @Test
    public void testRegistry_esri102700() {
        HMCrsRegistry.INSTANCE.init();
        CoordinateReferenceSystem crs = null;
        try {
            crs = HMCrsRegistry.INSTANCE.getCrs("ESRI:102700");
        } catch (FactoryException e) {
            assumeNoException("ESRI CRS factory not available on this classpath", e);
        }
        assertNotNull(crs);
    }

    @Test
    public void testRegistry_esri102700_andEpsg102700_bothDecodable() throws Exception {
        HMCrsRegistry.INSTANCE.init();
        CoordinateReferenceSystem epsgCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:102700");
        assertNotNull("EPSG:102700 should decode to a non-null CRS", epsgCrs);

        CoordinateReferenceSystem esriCrs = null;
        try {
            esriCrs = HMCrsRegistry.INSTANCE.getCrs("ESRI:102700");
        } catch (FactoryException e) {
            assumeNoException("ESRI CRS factory not available on this classpath", e);
        }
        assertNotNull("ESRI:102700 should decode to a non-null CRS", esriCrs);

        // getCodeFromCrs prefers EPSG when an EPSG lookup succeeds — both may
        // produce "EPSG:102700", which is the expected and correct behaviour.
        String epsgId = CrsUtilities.getCodeFromCrs(epsgCrs);
        String esriId = CrsUtilities.getCodeFromCrs(esriCrs);
        assertTrue("authority prefix must be present", epsgId.contains(":"));
        assertTrue("authority prefix must be present", esriId.contains(":"));
    }

    // -----------------------------------------------------------------------
    // CrsUtilities.getCodeFromCrs – encoding round-trips (not deprecated)
    // -----------------------------------------------------------------------

    @Test
    public void testGetCodeFromCrs_epsg4326_roundTrip() throws Exception {
        CoordinateReferenceSystem crs = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326");
        assertEquals("EPSG:4326", CrsUtilities.getCodeFromCrs(crs));
    }

    @Test
    public void testGetCodeFromCrs_epsg32632_roundTrip() throws Exception {
        CoordinateReferenceSystem crs = HMCrsRegistry.INSTANCE.getCrs("EPSG:32632");
        assertEquals("EPSG:32632", CrsUtilities.getCodeFromCrs(crs));
    }

    @Test
    public void testGetCodeFromCrs_alwaysIncludesAuthorityPrefix() throws Exception {
        CoordinateReferenceSystem crs = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326");
        assertTrue(CrsUtilities.getCodeFromCrs(crs).contains(":"));
    }

    // -----------------------------------------------------------------------
    // CrsUtilities.getCrsFromSrid (no-flag variant) – backwards compatibility
    // -----------------------------------------------------------------------

    @Test
    public void testGetCrsFromSrid_4326_backwardsCompat() {
        // getCrsFromSrid(4326) uses a fast-path shortcut that returns CrsUtilities.WGS84 directly
        assertSame(CrsUtilities.WGS84, CrsUtilities.getCrsFromSrid(4326));
    }

    @Test
    public void testGetCrsFromSrid_32632_backwardsCompat() throws Exception {
        CoordinateReferenceSystem byRegistry = HMCrsRegistry.INSTANCE.getCrs("EPSG:32632");
        CoordinateReferenceSystem bySrid = CrsUtilities.getCrsFromSrid(32632);
        assertNotNull(bySrid);
        assertTrue(CRS.equalsIgnoreMetadata(byRegistry, bySrid));
    }

    // -----------------------------------------------------------------------
    // CrsUtilities deprecated methods – verify they still work and that
    // the doLatitudeFirst flag is now semantically correct (true = lat first).
    // -----------------------------------------------------------------------

    @Test
    @SuppressWarnings("deprecation")
    public void testGetCrsFromEpsg_noFlag_backwardsCompat() throws Exception {
        CoordinateReferenceSystem byRegistry = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326");
        CoordinateReferenceSystem byOld = CrsUtilities.getCrsFromEpsg("EPSG:4326");
        assertNotNull(byOld);
        assertTrue(CRS.equalsIgnoreMetadata(byRegistry, byOld));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testGetCrsFromSrid_doLatitudeFirstTrue_flagInversionApplied() throws Exception {
        // doLatitudeFirst=true must forward longitudeFirst=false to the registry.
        // Compare directly against the registry call to avoid environment-dependent axis-name checks.
        CoordinateReferenceSystem viaDeprecated = CrsUtilities.getCrsFromSrid(4326, true);
        CoordinateReferenceSystem viaRegistry   = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", false);
        assertNotNull(viaDeprecated);
        assertTrue(CRS.equalsIgnoreMetadata(viaRegistry, viaDeprecated));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testGetCrsFromSrid_doLatitudeFirstFalse_flagInversionApplied() throws Exception {
        // doLatitudeFirst=false must forward longitudeFirst=true to the registry.
        CoordinateReferenceSystem viaDeprecated = CrsUtilities.getCrsFromSrid(4326, false);
        CoordinateReferenceSystem viaRegistry   = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true);
        assertNotNull(viaDeprecated);
        assertTrue(CRS.equalsIgnoreMetadata(viaRegistry, viaDeprecated));
    }

    // -----------------------------------------------------------------------
    // (existing raster test follows)
    // -----------------------------------------------------------------------

    @Test
    public void testHMCrsTransformerRasterMethods() throws Exception {
        HMCrsRegistry.INSTANCE.init();

        CoordinateReferenceSystem sourceCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:32632", true);
        CoordinateReferenceSystem targetCrs = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true);
        HMCrsTransformer transformer = new HMCrsTransformer(sourceCrs, targetCrs);

        RegionMap region = HMTestMaps.getEnvelopeparams();
        GridCoverage2D sourceCoverage = CoverageUtilities.buildCoverage("test", HMTestMaps.mapData, region, sourceCrs, true);
        HMRaster sourceRaster = HMRaster.fromGridCoverage(sourceCoverage);

        HMRaster transformedRaster = transformer.transform(sourceRaster);
        assertTrue(HMCrsRegistry.crsEquals(targetCrs, transformedRaster.getCrs()));
        assertTrue(transformedRaster.getCols() > 0);
        assertTrue(transformedRaster.getRows() > 0);

        Coordinate sourceCoordinate = HMTestMaps.getCenterCoord();
        Coordinate targetCoordinate = transformer.transform(sourceCoordinate);
        double transformedValue = transformedRaster.getValue(targetCoordinate);
        assertTrue(!transformedRaster.isNovalue(transformedValue));

        HMRaster transformedRasterWithGrid = transformer.transform(sourceRaster, transformedRaster.getGridGeometry(),
                Interpolation.getInstance(Interpolation.INTERP_NEAREST));
        assertTrue(CRS.equalsIgnoreMetadata(targetCrs, transformedRasterWithGrid.getCrs()));
        assertEquals(transformedRaster.getCols(), transformedRasterWithGrid.getCols());
        assertEquals(transformedRaster.getRows(), transformedRasterWithGrid.getRows());
        assertEquals(transformedValue, transformedRasterWithGrid.getValue(targetCoordinate), 0.1);
    }

    private static AxisDirection firstAxis( CoordinateReferenceSystem crs ) {
        return crs.getCoordinateSystem().getAxis(0).getDirection();
    }

    @Test
    public void testAxisOrder_longitudeFirstByDefault() throws Exception {
        HMCrsRegistry.initLongitudeFirst();
        assertEquals(AxisDirection.EAST, firstAxis(HMCrsRegistry.INSTANCE.getCrs("EPSG:4326")));
        assertEquals(AxisDirection.EAST, firstAxis(HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true)));
        // the global order reaches the plain GeoTools decoding too
        assertEquals(AxisDirection.EAST, firstAxis(CRS.decode("EPSG:4326")));
    }

    @Test
    public void testAxisOrder_authorityOrderWithGlobalLongitudeFirst() throws Exception {
        HMCrsRegistry.initLongitudeFirst();
        CoordinateReferenceSystem latFirst = HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", false);
        assertEquals(AxisDirection.NORTH, firstAxis(latFirst));
        // the same EPSG code, but not the same CRS for the comparisons
        assertEquals("EPSG:4326", CRS.lookupIdentifier(latFirst, true));
        assertTrue(!HMCrsRegistry.crsEquals(latFirst, HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true)));
        // projected CRSs have the easting first in both orders
        assertEquals(AxisDirection.EAST, firstAxis(HMCrsRegistry.INSTANCE.getCrs("EPSG:32632", false)));
        assertEquals(AxisDirection.EAST, firstAxis(HMCrsRegistry.INSTANCE.getCrs("EPSG:32632", true)));
    }

    @Test
    public void testAxisOrder_authorityOrderOfOtherAuthorities() throws Exception {
        HMCrsRegistry.initLongitudeFirst();
        CoordinateReferenceSystem esri;
        try {
            esri = HMCrsRegistry.INSTANCE.getCrs("ESRI:102700", false);
        } catch (FactoryException e) {
            assumeNoException("ESRI authority not available", e);
            return;
        }
        assertNotNull(esri);
        assertEquals(AxisDirection.EAST, firstAxis(esri));
    }

}
