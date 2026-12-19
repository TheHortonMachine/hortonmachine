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
package org.hortonmachine.gears;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.List;

import org.hortonmachine.gears.utils.crs.HMCrsRegistry;
import org.hortonmachine.gears.utils.crs.HMProjJson;
import org.junit.Test;

import tools.jackson.databind.JsonNode;

/**
 * Test {@link HMProjJson}.
 *
 * <p>The expected values are those of the PROJJSON of PROJ 9 (GDAL 3.12). PROJ itself read the PROJJSON
 * written for 24 EPSG CRSs of all the supported projections as the same CRS as its EPSG definition, and
 * identified each one as its EPSG code at 100%; that check is outside of the tests, which are pure Java.</p>
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public class TestHMProjJson {

    private static JsonNode projJson( String code ) throws Exception {
        return HMProjJson.toProjJson(HMCrsRegistry.INSTANCE.getCrs(code));
    }

    private static List<Integer> parameterCodes( JsonNode json ) {
        List<Integer> codes = new ArrayList<>();
        for( JsonNode parameter : json.path("conversion").path("parameters") ) {
            codes.add(parameter.path("id").path("code").asInt());
        }
        return codes;
    }

    @Test
    public void testAlbers() throws Exception {
        JsonNode json = projJson("EPSG:5070");
        assertEquals("ProjectedCRS", json.path("type").asString());
        assertEquals("NAD83 / Conus Albers", json.path("name").asString());
        assertEquals(5070, json.path("id").path("code").asInt());
        assertEquals("EPSG", json.path("id").path("authority").asString());

        JsonNode base = json.path("base_crs");
        assertEquals("GeographicCRS", base.path("type").asString());
        assertEquals(4269, base.path("id").path("code").asInt());
        // the EPSG axis order, latitude first, also if the CRS is used longitude first
        assertEquals("north", base.path("coordinate_system").path("axis").get(0).path("direction").asString());
        assertEquals("east", base.path("coordinate_system").path("axis").get(1).path("direction").asString());
        JsonNode ellipsoid = base.path("datum").path("ellipsoid");
        assertEquals(6378137.0, ellipsoid.path("semi_major_axis").asDouble(), 0);
        assertEquals(298.257222101, ellipsoid.path("inverse_flattening").asDouble(), 1E-9);

        JsonNode method = json.path("conversion").path("method");
        assertEquals("Albers Equal Area", method.path("name").asString());
        assertEquals(9822, method.path("id").path("code").asInt());
        // the false origin parameters, which GeoTools shares with the natural origin ones
        assertEquals(List.of(8821, 8822, 8823, 8824, 8826, 8827), parameterCodes(json));
        JsonNode first = json.path("conversion").path("parameters").get(0);
        assertEquals("Latitude of false origin", first.path("name").asString());
        assertEquals(23.0, first.path("value").asDouble(), 0);
        assertEquals("degree", first.path("unit").asString());

        JsonNode axes = json.path("coordinate_system").path("axis");
        assertEquals("Cartesian", json.path("coordinate_system").path("subtype").asString());
        assertEquals("east", axes.get(0).path("direction").asString());
        assertEquals("metre", axes.get(0).path("unit").asString());
    }

    @Test
    public void testTransverseMercatorAndGeographic() throws Exception {
        JsonNode utm = projJson("EPSG:32632");
        assertEquals(9807, utm.path("conversion").path("method").path("id").path("code").asInt());
        assertEquals(List.of(8801, 8802, 8805, 8806, 8807), parameterCodes(utm));
        JsonNode scale = utm.path("conversion").path("parameters").get(2);
        assertEquals(0.9996, scale.path("value").asDouble(), 0);
        assertEquals("unity", scale.path("unit").asString());

        JsonNode wgs84 = projJson("EPSG:4326");
        assertEquals("GeographicCRS", wgs84.path("type").asString());
        assertEquals(4326, wgs84.path("id").path("code").asInt());
        assertEquals("ellipsoidal", wgs84.path("coordinate_system").path("subtype").asString());
        assertFalse(wgs84.has("conversion"));
    }

    @Test
    public void testFeetAndPolarAxes() throws Exception {
        // NAD83 / New York Long Island (ftUS): GeoTools gives the parameters in metres, the axes in feet
        JsonNode feet = projJson("EPSG:2263");
        JsonNode easting = feet.path("conversion").path("parameters").get(4);
        assertEquals(8826, easting.path("id").path("code").asInt());
        assertEquals(300000, easting.path("value").asDouble(), 1E-6);
        assertEquals("metre", easting.path("unit").asString());
        JsonNode axisUnit = feet.path("coordinate_system").path("axis").get(0).path("unit");
        assertEquals("LinearUnit", axisUnit.path("type").asString());
        assertEquals(0.304800609601219, axisUnit.path("conversion_factor").asDouble(), 1E-12);

        // WGS 84 / Antarctic Polar Stereographic: the axes along meridians
        JsonNode polar = projJson("EPSG:3031");
        assertEquals(9829, polar.path("conversion").path("method").path("id").path("code").asInt());
        assertEquals(List.of(8832, 8833, 8806, 8807), parameterCodes(polar));
        JsonNode axis = polar.path("coordinate_system").path("axis").get(0);
        assertEquals("north", axis.path("direction").asString());
        assertEquals(90.0, axis.path("meridian").path("longitude").asDouble(), 0);
    }

    @Test
    public void testUnsupportedProjection() throws Exception {
        try {
            // WGS 84 / NSIDC EASE-Grid 2.0 Global, cylindrical equal area
            projJson("EPSG:6933");
            fail("The cylindrical equal area projection is not supported.");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("can't be written as PROJJSON"));
        }
    }
}
