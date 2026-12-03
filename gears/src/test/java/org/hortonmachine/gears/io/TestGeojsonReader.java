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
import static org.junit.Assert.assertTrue;

import java.io.File;

import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.hortonmachine.gears.io.vectorreader.OmsVectorReader;
import org.hortonmachine.gears.utils.crs.HMCrsRegistry;
import org.hortonmachine.gears.utils.files.FileUtilities;
import org.junit.Test;
import org.locationtech.jts.geom.Point;

/**
 * Test the reading of GeoJSON with {@link OmsVectorReader}.
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public class TestGeojsonReader {

    private static final String FEATURES = "\"features\": [{\"type\": \"Feature\", \"properties\": {\"name\": \"a\"}, "
            + "\"geometry\": {\"type\": \"Point\", \"coordinates\": [%s]}}]";

    private static SimpleFeatureCollection read( String json ) throws Exception {
        File file = File.createTempFile("hm_geojson_", ".geojson");
        try {
            FileUtilities.writeFile(json, file);
            return OmsVectorReader.readVector(file.getAbsolutePath());
        } finally {
            file.delete();
        }
    }

    @Test
    public void testWithoutCrsIsLonLat() throws Exception {
        // RFC 7946: no crs member, longitude and latitude in WGS84
        SimpleFeatureCollection fc = read("{\"type\": \"FeatureCollection\", " + String.format(FEATURES, "-110.69, 46.17") + "}");
        CoordinateReferenceSystem crs = fc.getSchema().getCoordinateReferenceSystem();
        assertTrue(HMCrsRegistry.crsEquals(HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true), crs));
        try (SimpleFeatureIterator iterator = fc.features()) {
            SimpleFeature feature = iterator.next();
            Point point = (Point) feature.getDefaultGeometry();
            // the coordinates are not touched
            assertEquals(-110.69, point.getX(), 1E-12);
            assertEquals(46.17, point.getY(), 1E-12);
            assertEquals("a", feature.getAttribute("name"));
        }
    }

    @Test
    public void testCrsMemberIsKept() throws Exception {
        // the crs member of the 2008 specification
        SimpleFeatureCollection fc = read("{\"type\": \"FeatureCollection\", "
                + "\"crs\": {\"type\": \"name\", \"properties\": {\"name\": \"urn:ogc:def:crs:EPSG::32632\"}}, "
                + String.format(FEATURES, "650000, 5150000") + "}");
        // as decoded by the GeoJSON reader, with the latitude first in the base crs: compare the code
        assertEquals(Integer.valueOf(32632), HMCrsRegistry.getSrid(fc.getSchema().getCoordinateReferenceSystem()));
    }
}
