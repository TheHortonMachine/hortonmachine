/*
 * This file is part of HortonMachine (http://www.hortonmachine.org)
 * (C) Andrea Antonello - https://g-ant.eu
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
package org.hortonmachine.gears.io;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.util.Set;
import java.util.TreeSet;

import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.filter.Filter;
import org.geotools.api.filter.FilterFactory;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.factory.CommonFactoryFinder;
import org.geotools.filter.text.cql2.CQL;
import org.hortonmachine.gears.io.geoparquet.HMGeoParquet;
import org.hortonmachine.gears.io.vectorreader.OmsVectorReader;
import org.hortonmachine.gears.libs.exceptions.ModelsIllegalargumentException;
import org.hortonmachine.gears.utils.crs.HMCrsRegistry;
import org.junit.Test;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Polygon;

/**
 * Test the reading of GeoParquet with {@link OmsVectorReader}.
 *
 * <p>The fixture <code>formats/parquet/grid_crs84.parquet</code> is a 10x10 grid of 0.001 degree squares
 * in OGC:CRS84 starting at 11/46, attributes id (row*10+col), name (cell_row_col) and area.
 * It was written by GDAL 3.12 sorted by bbox, with covering bbox column and 10 rows per row group:</p>
 * <pre>
 * ogr2ogr -f Parquet grid_crs84.parquet grid_crs84.csv -a_srs OGC:CRS84 -nln grid_crs84 -nlt POLYGON \
 *   -lco SORT_BY_BBOX=YES -lco WRITE_COVERING_BBOX=YES -lco ROW_GROUP_SIZE=10 -lco COMPRESSION=ZSTD
 * </pre>
 * <p>For OGC:CRS84 GDAL writes no crs in the geo metadata, the only case GeoTools 35.2 reads right.</p>
 *
 * <p>The fixtures in <code>formats/parquet_projected</code> are the same grid in EPSG:32632 (100m squares from
 * 600000/5100000) and need to be refused: <code>grid_32632.parquet</code> carries the full PROJJSON written by GDAL,
 * which GeoTools fails to parse, <code>grid_32632_nobbox.parquet</code> the same PROJJSON without its bbox member,
 * which GeoTools parses but reports as EPSG:4326.</p>
 *
 * <p>Note that DuckDB downloads its spatial/parquet extensions to ~/.duckdb on first use.</p>
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public class TestGeoParquetReader {

    private static File fixture() throws Exception {
        return resource("/formats/parquet/grid_crs84.parquet");
    }

    private static File resource( String path ) throws Exception {
        return new File(TestGeoParquetReader.class.getResource(path).toURI());
    }

    private static Set<String> names( SimpleFeatureCollection fc ) {
        Set<String> names = new TreeSet<>();
        try (SimpleFeatureIterator iterator = fc.features()) {
            while( iterator.hasNext() ) {
                SimpleFeature feature = iterator.next();
                names.add(feature.getAttribute("name").toString());
            }
        }
        return names;
    }

    @Test
    public void testIsGeoParquet() throws Exception {
        assertTrue(HMGeoParquet.isGeoParquet("/data/basins.parquet"));
        assertTrue(HMGeoParquet.isGeoParquet("/data/basins.PARQUET#basins"));
        assertTrue(HMGeoParquet.isGeoParquet("https://example.org/data/basins.parquet"));
        assertTrue(HMGeoParquet.isGeoParquet("s3://bucket/data/basins.parquet"));
        assertTrue(HMGeoParquet.isGeoParquet("s3://bucket/release/theme=addresses/"));
        assertTrue(HMGeoParquet.isGeoParquet(fixture().getParent()));

        assertFalse(HMGeoParquet.isGeoParquet("/data/basins.gpkg#basins"));
        assertFalse(HMGeoParquet.isGeoParquet("/data/basins.shp"));
        assertFalse(HMGeoParquet.isGeoParquet("https://example.org/data/"));
        // folder without parquet files
        assertFalse(HMGeoParquet.isGeoParquet(new File(fixture().getParentFile().getParentFile(), "asc").getAbsolutePath()));
    }

    @Test
    public void testOpenAndQuery() throws Exception {
        try (HMGeoParquet parquet = HMGeoParquet.open(fixture().getAbsolutePath())) {
            assertEquals("grid_crs84", parquet.getTypeName());
            assertNull(parquet.getSchema().getDescriptor("geometry_bbox"));
            assertEquals(4, parquet.getSchema().getAttributeCount());
            assertEquals(11.0, parquet.getBounds().getMinX(), 1E-9);
            assertEquals(46.01, parquet.getBounds().getMaxY(), 1E-9);
            assertEquals(100, parquet.getCount(null));

            // the same extent as the bbox filter test, through the helper of the open data
            Filter bbox = parquet.bboxFilter(new Envelope(11.0015, 11.0035, 46.0015, 46.0025));
            assertEquals(6, parquet.getCount(bbox));
            SimpleFeatureCollection fc = parquet.read(bbox);
            assertNull(fc.getSchema().getDescriptor("geometry_bbox"));
            assertEquals(Set.of("cell_1_1", "cell_1_2", "cell_1_3", "cell_2_1", "cell_2_2", "cell_2_3"), names(fc));
            // read again, the data stays open
            assertEquals(6, names(parquet.read(bbox)).size());
            // limited, as for the budget of a tile
            assertEquals(4, names(parquet.read(bbox, 4)).size());
            assertEquals(6, names(parquet.read(bbox, 7)).size());
        }
    }

    @Test
    public void testReadAll() throws Exception {
        SimpleFeatureCollection fc = OmsVectorReader.readVector(fixture().getAbsolutePath());

        assertEquals("EPSG:4326", HMCrsRegistry.getCodeFromCrs(fc.getSchema().getCoordinateReferenceSystem()));
        assertEquals(Polygon.class, fc.getSchema().getGeometryDescriptor().getType().getBinding());
        // id stays an attribute, the covering bbox struct column is left out
        assertEquals(Integer.class, fc.getSchema().getDescriptor("id").getType().getBinding());
        assertNull(fc.getSchema().getDescriptor("geometry_bbox"));
        assertEquals(4, fc.getSchema().getAttributeCount());
        assertEquals(100, fc.size());
        // lon/lat axis order
        assertEquals(11.0, fc.getBounds().getMinX(), 1E-9);
        assertEquals(46.0, fc.getBounds().getMinY(), 1E-9);
        assertEquals(11.01, fc.getBounds().getMaxX(), 1E-9);
        assertEquals(46.01, fc.getBounds().getMaxY(), 1E-9);

        Set<String> names = names(fc);
        assertEquals(100, names.size());
        assertTrue(names.contains("cell_0_0"));
        assertTrue(names.contains("cell_9_9"));
    }

    @Test
    public void testBboxFilter() throws Exception {
        FilterFactory ff = CommonFactoryFinder.getFilterFactory();
        // touches columns 1-3 and rows 1-2
        Filter bbox = ff.bbox("geometry", 11.0015, 46.0015, 11.0035, 46.0025, "EPSG:4326");
        SimpleFeatureCollection fc = OmsVectorReader.readVector(fixture().getAbsolutePath(), bbox);

        Set<String> expected = new TreeSet<>(
                Set.of("cell_1_1", "cell_1_2", "cell_1_3", "cell_2_1", "cell_2_2", "cell_2_3"));
        assertEquals(expected, names(fc));
    }

    @Test
    public void testAttributeFilter() throws Exception {
        SimpleFeatureCollection fc = OmsVectorReader.readVector(fixture().getAbsolutePath(), CQL.toFilter("id < 10"));
        Set<String> names = names(fc);
        assertEquals(10, names.size());
        assertTrue(names.contains("cell_0_9"));
    }

    @Test
    public void testFolderAndTypeName() throws Exception {
        File folder = fixture().getParentFile();
        assertEquals(100, OmsVectorReader.readVector(folder.getAbsolutePath()).size());
        assertEquals(100, OmsVectorReader.readVector(fixture().getAbsolutePath() + "#grid_crs84").size());

        try {
            OmsVectorReader.readVector(fixture().getAbsolutePath() + "#missing");
            fail("A missing feature type should not be readable.");
        } catch (ModelsIllegalargumentException e) {
            assertTrue(e.getMessage().contains("grid_crs84"));
        }
    }

    @Test
    public void testProjectedIsRefused() throws Exception {
        for( String name : new String[]{"grid_32632.parquet", "grid_32632_nobbox.parquet"} ) {
            File file = resource("/formats/parquet_projected/" + name);
            try {
                OmsVectorReader.readVector(file.getAbsolutePath());
                fail("A projected GeoParquet should be refused: " + name);
            } catch (ModelsIllegalargumentException e) {
                assertTrue(name + ": " + e.getMessage(), e.getMessage().contains("OGC:CRS84"));
            }
        }
    }
}
