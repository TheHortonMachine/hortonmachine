/*
 * This file is part of HortonMachine (http://www.hortonmachine.org)
 * (C) HydroloGIS - www.hydrologis.com 
 * 
 * The HortonMachine is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.hortonmachine.gears.modules;

import java.util.List;

import org.eclipse.imagen.iterator.RandomIter;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.api.geometry.Bounds;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.coverage.grid.GridCoverage2D;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.feature.DefaultFeatureCollection;
import org.geotools.feature.simple.SimpleFeatureBuilder;
import org.geotools.feature.simple.SimpleFeatureTypeBuilder;
import org.hortonmachine.gears.libs.modules.HMRaster;
import org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer;
import org.hortonmachine.gears.utils.HMTestCase;
import org.hortonmachine.gears.utils.HMTestMaps;
import org.hortonmachine.gears.utils.RegionMap;
import org.hortonmachine.gears.utils.coverage.CoverageUtilities;
import org.hortonmachine.gears.utils.features.FeatureUtilities;
import org.hortonmachine.gears.utils.geometry.GeometryUtilities;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Polygon;
/**
 * Test for the {@link OmsScanLineRasterizer}
 * <
 * @author Andrea Antonello (https://g-ant.eu)
 */
public class TestScanLineRasterizer extends HMTestCase {
    private CoordinateReferenceSystem crs = HMTestMaps.getCrs();
    private RegionMap ep = HMTestMaps.getEnvelopeparams();
    private Polygon polygon;
    private GridCoverage2D elevationCoverage;
    private double[][] elevationData;

    @Override
    protected void setUp() throws Exception {
        super.setUp();

        elevationData = HMTestMaps.mapData;
        elevationCoverage = CoverageUtilities.buildCoverage("elevation", elevationData, ep, crs, true);
        var envelope = elevationCoverage.getEnvelope2D();
        polygon = FeatureUtilities.envelopeToPolygon((Bounds)envelope);
    }

    @SuppressWarnings("nls")
    public void testScanLineRasterizer() throws Exception {
        RegionMap ep = HMTestMaps.getEnvelopeparams();
        SimpleFeatureCollection newCollection = doCollection(ep);

        OmsScanLineRasterizer raster = new OmsScanLineRasterizer();
        raster.inVector = newCollection;
        raster.pCols = ep.getCols();
        raster.pRows = ep.getRows();
        raster.pNorth = ep.getNorth();
        raster.pSouth = ep.getSouth();
        raster.pEast = ep.getEast();
        raster.pWest = ep.getWest();
        raster.pValue = 2.0;
        raster.process();

        GridCoverage2D outGeodata = raster.outRaster;
        checkMatrixEqual(outGeodata.getRenderedImage(), HMTestMaps.all2Data);

        raster = new OmsScanLineRasterizer();
        raster.inVector = newCollection;
        raster.pCols = ep.getCols();
        raster.pRows = ep.getRows();
        raster.pNorth = ep.getNorth();
        raster.pSouth = ep.getSouth();
        raster.pEast = ep.getEast();
        raster.pWest = ep.getWest();
        raster.fCat = "cat";
        raster.process();

        outGeodata = raster.outRaster;
        checkMatrixEqual(outGeodata.getRenderedImage(), HMTestMaps.all1Data);
    }

    /**
     * With a raster and no value or field, the cells inside the polygons take the values of the raster.
     */
    public void testScanLineRasterizerRasterValues() throws Exception {
        OmsScanLineRasterizer raster = new OmsScanLineRasterizer();
        raster.inVector = doCollection(ep);
        raster.inRaster = elevationCoverage;
        raster.process();

        checkMatrixEqual(raster.outRaster.getRenderedImage(), elevationData);
    }

    /**
     * Only the cells whose center is inside the polygon are filled, also when the border of the
     * polygon is close to the centers outside of it.
     */
    public void testScanLineRasterizerCellCenters() throws Exception {
        // grid of 10x10 cells of 1m, the centers at 0.5, 1.5, ... 9.5
        // a square from 2.6 to 7.4 contains the centers from 3.5 to 6.5: 4x4 cells
        Polygon square = GeometryUtilities.gf().createPolygon(new Coordinate[]{new Coordinate(2.6, 2.6),
                new Coordinate(7.4, 2.6), new Coordinate(7.4, 7.4), new Coordinate(2.6, 7.4), new Coordinate(2.6, 2.6)});

        OmsScanLineRasterizer raster = new OmsScanLineRasterizer();
        raster.inVector = FeatureUtilities.featureCollectionFromGeometry(crs, square);
        raster.pWest = 0.0;
        raster.pEast = 10.0;
        raster.pSouth = 0.0;
        raster.pNorth = 10.0;
        raster.pCols = 10;
        raster.pRows = 10;
        raster.pValue = 1.0;
        raster.process();

        try (HMRaster outRaster = HMRaster.fromGridCoverage(raster.outRaster)) {
            for( int row = 0; row < 10; row++ ) {
                for( int col = 0; col < 10; col++ ) {
                    boolean inside = row >= 3 && row <= 6 && col >= 3 && col <= 6;
                    double value = outRaster.getValue(col, row);
                    if (inside) {
                        assertEquals("cell " + col + "/" + row, 1.0, value, DELTA);
                    } else {
                        assertTrue("cell " + col + "/" + row, outRaster.isNovalue(value));
                    }
                }
            }
        }
    }

    /**
     * Class codes from a field into a short raster: the data type is short, the codes are kept, the
     * cells outside of the polygons are novalue. The squares touch the first and last rows, which
     * are at the limits of the rows scanned for each polygon.
     */
    public void testScanLineRasterizerShortOutput() throws Exception {
        // grid of 10x10 cells of 1m: an upper square on the rows 0-3, cols 0-3, a lower one on
        // the rows 6-9, cols 5-9
        SimpleFeatureTypeBuilder b = new SimpleFeatureTypeBuilder();
        b.setName("classes");
        b.setCRS(crs);
        b.add("the_geom", Polygon.class);
        b.add("code", Integer.class);
        SimpleFeatureType type = b.buildFeatureType();
        SimpleFeatureBuilder builder = new SimpleFeatureBuilder(type);
        DefaultFeatureCollection fc = new DefaultFeatureCollection();
        builder.addAll(new Object[]{square(0, 6, 4, 10), 910});
        fc.add(builder.buildFeature(null));
        builder.addAll(new Object[]{square(5, 0, 10, 4), 422});
        fc.add(builder.buildFeature(null));

        OmsScanLineRasterizer raster = new OmsScanLineRasterizer();
        raster.inVector = fc;
        raster.pWest = 0.0;
        raster.pEast = 10.0;
        raster.pSouth = 0.0;
        raster.pNorth = 10.0;
        raster.pCols = 10;
        raster.pRows = 10;
        raster.fCat = "code";
        raster.pOutputType = OmsScanLineRasterizer.TYPE_SHORT;
        raster.process();

        assertEquals(java.awt.image.DataBuffer.TYPE_SHORT,
                raster.outRaster.getRenderedImage().getSampleModel().getDataType());
        try (HMRaster outRaster = HMRaster.fromGridCoverage(raster.outRaster)) {
            for( int row = 0; row < 10; row++ ) {
                for( int col = 0; col < 10; col++ ) {
                    double value = outRaster.getValue(col, row);
                    if (row <= 3 && col <= 3) {
                        assertEquals("cell " + col + "/" + row, 910.0, value, DELTA);
                    } else if (row >= 6 && col >= 5) {
                        assertEquals("cell " + col + "/" + row, 422.0, value, DELTA);
                    } else {
                        assertTrue("cell " + col + "/" + row, outRaster.isNovalue(value));
                    }
                }
            }
        }
    }

    private Polygon square( double minX, double minY, double maxX, double maxY ) {
        return GeometryUtilities.gf().createPolygon(new Coordinate[]{new Coordinate(minX, minY), new Coordinate(maxX, minY),
                new Coordinate(maxX, maxY), new Coordinate(minX, maxY), new Coordinate(minX, minY)});
    }

    public void testScanLineRasterizerUtilsMethod() throws Exception {
        RandomIter rasterIter = CoverageUtilities.getRandomIterator(elevationCoverage);
        RegionMap regionMap = CoverageUtilities.getRegionParamsFromGridCoverage(elevationCoverage);

        List<Coordinate> coordinates = CoverageUtilities.extractPolygonOnCoverage(rasterIter, regionMap.getCols(),
                regionMap.getRows(), regionMap.getXres(), elevationCoverage.getGridGeometry(), polygon, 0);

        int index = 0;
        for( int r = 0; r < elevationData.length; r++ ) {
            for( int c = 0; c < elevationData[0].length; c++ ) {
                Coordinate coordinate = coordinates.get(index++);
                assertEquals(elevationData[r][c], coordinate.z, DELTA);
            }
        }
    }

    private SimpleFeatureCollection doCollection( RegionMap envelopeParams ) {

        SimpleFeatureTypeBuilder b = new SimpleFeatureTypeBuilder();
        b.setName("typename");
        b.setCRS(crs);
        b.add("the_geom", Polygon.class);
        b.add("cat", Double.class);
        SimpleFeatureType type = b.buildFeatureType();
        SimpleFeatureBuilder builder = new SimpleFeatureBuilder(type);
        Object[] values = new Object[]{polygon, 1.0};
        builder.addAll(values);
        SimpleFeature feature = builder.buildFeature(null);
        DefaultFeatureCollection newCollection = new DefaultFeatureCollection();
        newCollection.add(feature);
        return newCollection;
    }
}
