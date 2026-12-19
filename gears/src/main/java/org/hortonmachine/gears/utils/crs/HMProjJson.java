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
package org.hortonmachine.gears.utils.crs;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.measure.IncommensurableException;
import javax.measure.UnconvertibleException;
import javax.measure.Unit;

import org.geotools.api.parameter.GeneralParameterDescriptor;
import org.geotools.api.parameter.ParameterValue;
import org.geotools.api.parameter.ParameterValueGroup;
import org.geotools.api.referencing.IdentifiedObject;
import org.geotools.api.referencing.ReferenceIdentifier;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.crs.GeographicCRS;
import org.geotools.api.referencing.crs.ProjectedCRS;
import org.geotools.api.referencing.cs.CoordinateSystem;
import org.geotools.api.referencing.cs.CoordinateSystemAxis;
import org.geotools.api.referencing.datum.Ellipsoid;
import org.geotools.api.referencing.datum.GeodeticDatum;
import org.geotools.api.referencing.datum.PrimeMeridian;
import org.geotools.api.referencing.operation.Conversion;
import org.geotools.api.referencing.operation.OperationMethod;
import org.geotools.api.util.GenericName;

import tech.units.indriya.AbstractUnit;
import tech.units.indriya.unit.Units;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Writes coordinate reference systems as PROJJSON, the JSON encoding of the CRSs of PROJ, as needed by
 * GeoParquet and by the <code>proj:projjson</code> field of STAC.
 *
 * <p>Supported are the geographic CRSs and the projected CRSs of the common projections (Transverse
 * Mercator, Lambert Conic Conformal, Albers, Mercator, Pseudo-Mercator, Stereographic, Lambert Azimuthal
 * Equal Area, Equidistant Cylindrical, Cassini, Hotine Oblique Mercator and Polyconic), with the names and
 * codes of the EPSG dataset that PROJ uses to recognize the methods and their parameters.</p>
 *
 * <p>A CRS with an EPSG code is written with the axis order of the EPSG dataset (latitude first for the
 * geographic CRSs), also if it is used longitude first: the order of the coordinates of GeoParquet and of
 * GeoJSON is anyway x, y.</p>
 *
 * <p>Developed with the assistance of an AI coding agent;
 * design, review and validation by the author.</p>
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public final class HMProjJson {

    private static final String SCHEMA = "https://proj.org/schemas/v0.7/projjson.schema.json";
    private static final String EPSG = "EPSG";
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    /** The axis directions along a meridian, as GeoTools names them for the polar projections. */
    private static final Pattern POLAR_DIRECTION = Pattern.compile("(north|south) along ([0-9.]+) deg ?(east|west)?");

    /** The EPSG names of the parameters of the projections, by EPSG code, the current name first. */
    private static final Map<Integer, String[]> PARAMETER_NAMES = Map.ofEntries( //
            Map.entry(8801, new String[]{"Latitude of natural origin"}), //
            Map.entry(8802, new String[]{"Longitude of natural origin"}), //
            Map.entry(8805, new String[]{"Scale factor at natural origin"}), //
            Map.entry(8806, new String[]{"False easting"}), //
            Map.entry(8807, new String[]{"False northing"}), //
            Map.entry(8811, new String[]{"Latitude of projection centre"}), //
            Map.entry(8812, new String[]{"Longitude of projection centre"}), //
            Map.entry(8813, new String[]{"Azimuth at projection centre", "Azimuth of initial line"}), //
            Map.entry(8814, new String[]{"Angle from Rectified to Skew Grid"}), //
            Map.entry(8815, new String[]{"Scale factor at projection centre", "Scale factor on initial line"}), //
            Map.entry(8816, new String[]{"Easting at projection centre"}), //
            Map.entry(8817, new String[]{"Northing at projection centre"}), //
            Map.entry(8821, new String[]{"Latitude of false origin"}), //
            Map.entry(8822, new String[]{"Longitude of false origin"}), //
            Map.entry(8823, new String[]{"Latitude of 1st standard parallel"}), //
            Map.entry(8824, new String[]{"Latitude of 2nd standard parallel"}), //
            Map.entry(8826, new String[]{"Easting at false origin"}), //
            Map.entry(8827, new String[]{"Northing at false origin"}), //
            Map.entry(8832, new String[]{"Latitude of standard parallel"}), //
            Map.entry(8833, new String[]{"Longitude of origin"}));

    private static final int[] NATURAL_ORIGIN_SCALED = {8801, 8802, 8805, 8806, 8807};
    private static final int[] NATURAL_ORIGIN = {8801, 8802, 8806, 8807};
    private static final int[] FALSE_ORIGIN_TWO_PARALLELS = {8821, 8822, 8823, 8824, 8826, 8827};

    /**
     * The EPSG codes of the parameters of the supported methods, by EPSG code of the method: the GeoTools
     * parameters can stand for several EPSG ones (as latitude_of_origin for the latitude of the natural
     * origin or of the false origin), the method tells which.
     */
    private static final Map<Integer, int[]> METHOD_PARAMETERS = Map.ofEntries( //
            Map.entry(9807, NATURAL_ORIGIN_SCALED), // Transverse Mercator
            Map.entry(9808, NATURAL_ORIGIN_SCALED), // Transverse Mercator (South Orientated)
            Map.entry(9801, NATURAL_ORIGIN_SCALED), // Lambert Conic Conformal (1SP)
            Map.entry(9802, FALSE_ORIGIN_TWO_PARALLELS), // Lambert Conic Conformal (2SP)
            Map.entry(9803, FALSE_ORIGIN_TWO_PARALLELS), // Lambert Conic Conformal (2SP Belgium)
            Map.entry(9822, FALSE_ORIGIN_TWO_PARALLELS), // Albers Equal Area
            Map.entry(9804, NATURAL_ORIGIN_SCALED), // Mercator (variant A)
            Map.entry(9805, new int[]{8823, 8802, 8806, 8807}), // Mercator (variant B)
            Map.entry(1024, NATURAL_ORIGIN), // Popular Visualisation Pseudo Mercator
            Map.entry(9820, NATURAL_ORIGIN), // Lambert Azimuthal Equal Area
            Map.entry(9809, NATURAL_ORIGIN_SCALED), // Oblique Stereographic
            Map.entry(9810, NATURAL_ORIGIN_SCALED), // Polar Stereographic (variant A)
            Map.entry(9829, new int[]{8832, 8833, 8806, 8807}), // Polar Stereographic (variant B)
            Map.entry(1028, new int[]{8823, 8802, 8806, 8807}), // Equidistant Cylindrical
            Map.entry(9806, NATURAL_ORIGIN), // Cassini-Soldner
            Map.entry(9812, new int[]{8811, 8812, 8813, 8814, 8815, 8806, 8807}), // Hotine Oblique Mercator (variant A)
            Map.entry(9815, new int[]{8811, 8812, 8813, 8814, 8815, 8816, 8817}), // Hotine Oblique Mercator (variant B)
            Map.entry(9818, NATURAL_ORIGIN)); // American Polyconic

    private HMProjJson() {
    }

    /**
     * Write a CRS as PROJJSON.
     *
     * @param crs the geographic or projected CRS.
     * @return the PROJJSON object, with the EPSG id of the CRS if it has one.
     * @throws IllegalArgumentException if the CRS is of another kind or its projection is not supported.
     */
    public static ObjectNode toProjJson( CoordinateReferenceSystem crs ) {
        if (crs == null) {
            throw new IllegalArgumentException("A CRS is needed to write it as PROJJSON.");
        }
        CoordinateReferenceSystem toWrite = crs;
        Integer code = epsgCode(crs);
        if (code == null) {
            try {
                code = HMCrsRegistry.getSrid(crs);
            } catch (Exception e) {
                // written without id
            }
        }
        if (code != null) {
            try {
                // the axis order of the EPSG dataset, as PROJ knows the CRS
                toWrite = HMCrsRegistry.INSTANCE.getCrs(EPSG + ":" + code, false);
            } catch (Exception e) {
                toWrite = crs;
            }
        }
        ObjectNode json;
        if (toWrite instanceof ProjectedCRS projected) {
            json = projected(projected);
        } else if (toWrite instanceof GeographicCRS geographic) {
            json = geographic(geographic);
        } else {
            throw new IllegalArgumentException(
                    "Only geographic and projected CRSs can be written as PROJJSON: " + crs.getName().getCode());
        }
        json.set("$schema", NODES.stringNode(SCHEMA));
        // as first member, the order PROJ writes
        ObjectNode ordered = NODES.objectNode();
        ordered.set("$schema", json.get("$schema"));
        json.properties().forEach(entry -> {
            if (!entry.getKey().equals("$schema")) {
                ordered.set(entry.getKey(), entry.getValue());
            }
        });
        if (code != null) {
            ordered.set("id", id(code));
        }
        return ordered;
    }

    private static ObjectNode geographic( GeographicCRS crs ) {
        ObjectNode json = NODES.objectNode();
        json.put("type", "GeographicCRS");
        json.put("name", name(crs));
        json.set("datum", datum(crs.getDatum()));
        json.set("coordinate_system", coordinateSystem(crs.getCoordinateSystem(), "ellipsoidal"));
        putId(json, crs);
        return json;
    }

    private static ObjectNode projected( ProjectedCRS crs ) {
        ObjectNode json = NODES.objectNode();
        json.put("type", "ProjectedCRS");
        json.put("name", name(crs));
        GeographicCRS base = crs.getBaseCRS();
        Integer baseCode = epsgCode(base);
        if (baseCode != null) {
            try {
                CoordinateReferenceSystem epsgBase = HMCrsRegistry.INSTANCE.getCrs(EPSG + ":" + baseCode, false);
                if (epsgBase instanceof GeographicCRS) {
                    base = (GeographicCRS) epsgBase;
                }
            } catch (Exception e) {
                // the base as it is
            }
        }
        json.set("base_crs", geographic(base));
        json.set("conversion", conversion(crs.getConversionFromBase(), name(crs)));
        json.set("coordinate_system", coordinateSystem(crs.getCoordinateSystem(), "Cartesian"));
        putId(json, crs);
        return json;
    }

    private static ObjectNode datum( GeodeticDatum datum ) {
        ObjectNode json = NODES.objectNode();
        json.put("type", "GeodeticReferenceFrame");
        json.put("name", name(datum));
        Ellipsoid ellipsoid = datum.getEllipsoid();
        ObjectNode ellipsoidJson = NODES.objectNode();
        ellipsoidJson.put("name", name(ellipsoid));
        double toMetre = factor(ellipsoid.getAxisUnit(), Units.METRE);
        if (ellipsoid.isSphere()) {
            ellipsoidJson.put("radius", ellipsoid.getSemiMajorAxis() * toMetre);
        } else {
            ellipsoidJson.put("semi_major_axis", ellipsoid.getSemiMajorAxis() * toMetre);
            if (ellipsoid.isIvfDefinitive()) {
                ellipsoidJson.put("inverse_flattening", ellipsoid.getInverseFlattening());
            } else {
                ellipsoidJson.put("semi_minor_axis", ellipsoid.getSemiMinorAxis() * toMetre);
            }
        }
        putId(ellipsoidJson, ellipsoid);
        json.set("ellipsoid", ellipsoidJson);
        PrimeMeridian meridian = datum.getPrimeMeridian();
        if (meridian != null && meridian.getGreenwichLongitude() != 0) {
            ObjectNode meridianJson = NODES.objectNode();
            meridianJson.put("name", name(meridian));
            ObjectNode longitude = NODES.objectNode();
            longitude.put("value", meridian.getGreenwichLongitude());
            longitude.set("unit", unit(meridian.getAngularUnit()));
            meridianJson.set("longitude", longitude);
            putId(meridianJson, meridian);
            json.set("prime_meridian", meridianJson);
        }
        putId(json, datum);
        return json;
    }

    private static ObjectNode coordinateSystem( CoordinateSystem cs, String subtype ) {
        ObjectNode json = NODES.objectNode();
        json.put("subtype", subtype);
        ArrayNode axes = NODES.arrayNode();
        for( int i = 0; i < cs.getDimension(); i++ ) {
            CoordinateSystemAxis axis = cs.getAxis(i);
            ObjectNode axisJson = NODES.objectNode();
            axisJson.put("name", name(axis));
            axisJson.put("abbreviation", axis.getAbbreviation());
            String direction = axis.getDirection().name();
            Matcher polar = POLAR_DIRECTION.matcher(direction.trim().toLowerCase(Locale.ROOT));
            if (polar.matches()) {
                // the axes of the polar projections, as "north along 90 deg east"
                axisJson.put("direction", polar.group(1));
                double longitude = Double.parseDouble(polar.group(2));
                if ("west".equals(polar.group(3))) {
                    longitude = -longitude;
                }
                ObjectNode meridian = NODES.objectNode();
                meridian.put("longitude", longitude);
                axisJson.set("meridian", meridian);
            } else {
                axisJson.put("direction", direction(direction));
            }
            axisJson.set("unit", unit(axis.getUnit()));
            axes.add(axisJson);
        }
        json.set("axis", axes);
        return json;
    }

    private static ObjectNode conversion( Conversion conversion, String crsName ) {
        OperationMethod method = conversion.getMethod();
        Integer methodCode = epsgCode(method);
        if (methodCode == null) {
            methodCode = epsgAliasCode(method);
        }
        int[] parameterCodes = methodCode != null ? METHOD_PARAMETERS.get(methodCode) : null;
        if (parameterCodes == null) {
            throw new IllegalArgumentException("The projection " + method.getName().getCode() + " of the CRS " + crsName
                    + " can't be written as PROJJSON: supported are " + supportedMethods() + ".");
        }
        ObjectNode json = NODES.objectNode();
        json.put("name", name(conversion));
        ObjectNode methodJson = NODES.objectNode();
        methodJson.put("name", epsgName(method));
        methodJson.set("id", id(methodCode));
        json.set("method", methodJson);

        ParameterValueGroup values = conversion.getParameterValues();
        ArrayNode parameters = NODES.arrayNode();
        for( int parameterCode : parameterCodes ) {
            String[] names = PARAMETER_NAMES.get(parameterCode);
            ParameterValue< ? > value = findParameter(values, names);
            if (value == null) {
                throw new IllegalArgumentException("The parameter " + names[0] + " of the projection " + method.getName().getCode()
                        + " of the CRS " + crsName + " is missing, it can't be written as PROJJSON.");
            }
            ObjectNode parameter = NODES.objectNode();
            parameter.put("name", names[0]);
            parameter.put("value", value.doubleValue());
            parameter.set("unit", unit(value.getUnit()));
            parameter.set("id", id(parameterCode));
            parameters.add(parameter);
        }
        json.set("parameters", parameters);
        return json;
    }

    /**
     * @return the value of the parameter known in the EPSG dataset by one of the names, with its default if
     *          not set, <code>null</code> if the method has no such parameter.
     */
    private static ParameterValue< ? > findParameter( ParameterValueGroup values, String[] names ) {
        for( GeneralParameterDescriptor descriptor : values.getDescriptor().descriptors() ) {
            if (hasEpsgName(descriptor, names)) {
                try {
                    return values.parameter(descriptor.getName().getCode());
                } catch (Exception e) {
                    return null;
                }
            }
        }
        return null;
    }

    private static boolean hasEpsgName( IdentifiedObject object, String[] names ) {
        List<String> candidates = new ArrayList<>();
        candidates.add(object.getName().getCode());
        for( GenericName alias : object.getAlias() ) {
            String text = alias.toString();
            if (text.startsWith(EPSG + ":")) {
                candidates.add(text.substring(EPSG.length() + 1));
            }
        }
        for( String candidate : candidates ) {
            for( String name : names ) {
                if (candidate.equalsIgnoreCase(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @return the name of the method in the EPSG dataset, else its name.
     */
    private static String epsgName( OperationMethod method ) {
        ReferenceIdentifier name = method.getName();
        if (EPSG.equalsIgnoreCase(name.getCodeSpace())) {
            return name.getCode();
        }
        for( GenericName alias : method.getAlias() ) {
            String text = alias.toString();
            if (text.startsWith(EPSG + ":")) {
                String epsgName = text.substring(EPSG.length() + 1);
                if (!epsgName.chars().allMatch(Character::isDigit)) {
                    return epsgName;
                }
            }
        }
        return name.getCode();
    }

    /**
     * @return the EPSG code among the aliases, as <code>EPSG:9807</code> for the methods of a CRS read from WKT.
     */
    private static Integer epsgAliasCode( IdentifiedObject object ) {
        for( GenericName alias : object.getAlias() ) {
            String text = alias.toString();
            if (text.startsWith(EPSG + ":")) {
                String code = text.substring(EPSG.length() + 1);
                if (!code.isEmpty() && code.chars().allMatch(Character::isDigit)) {
                    return Integer.valueOf(code);
                }
            }
        }
        return null;
    }

    private static Integer epsgCode( IdentifiedObject object ) {
        for( ReferenceIdentifier identifier : object.getIdentifiers() ) {
            if (EPSG.equalsIgnoreCase(identifier.getCodeSpace())) {
                try {
                    return Integer.valueOf(identifier.getCode().trim());
                } catch (NumberFormatException e) {
                    // not a number
                }
            }
        }
        return null;
    }

    private static void putId( ObjectNode json, IdentifiedObject object ) {
        Integer code = epsgCode(object);
        if (code != null) {
            json.set("id", id(code));
        }
    }

    private static ObjectNode id( int code ) {
        ObjectNode id = NODES.objectNode();
        id.put("authority", EPSG);
        id.put("code", code);
        return id;
    }

    private static String name( IdentifiedObject object ) {
        return object.getName().getCode();
    }

    /**
     * @return the direction as PROJJSON writes it, as <code>north</code> or <code>northEast</code>.
     */
    private static String direction( String name ) {
        String[] parts = name.toLowerCase(Locale.ROOT).split("_");
        StringBuilder direction = new StringBuilder(parts[0]);
        for( int i = 1; i < parts.length; i++ ) {
            if (!parts[i].isEmpty()) {
                direction.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
            }
        }
        return direction.toString();
    }

    /**
     * @return the unit, by the name PROJJSON knows for metre, degree and unity, else as unit object with the
     *          factor to the SI unit.
     */
    private static tools.jackson.databind.JsonNode unit( Unit< ? > unit ) {
        if (unit == null || unit.equals(AbstractUnit.ONE)) {
            return NODES.stringNode("unity");
        }
        if (unit.isCompatible(Units.METRE)) {
            double factor = factor(unit, Units.METRE);
            if (factor == 1) {
                return NODES.stringNode("metre");
            }
            return unitObject("LinearUnit", unit, factor);
        }
        if (unit.isCompatible(Units.RADIAN)) {
            double factor = factor(unit, Units.RADIAN);
            if (Math.abs(factor - Math.PI / 180) < 1E-15) {
                return NODES.stringNode("degree");
            }
            return unitObject("AngularUnit", unit, factor);
        }
        if (unit.isCompatible(AbstractUnit.ONE)) {
            double factor = factor(unit, AbstractUnit.ONE);
            if (factor == 1) {
                return NODES.stringNode("unity");
            }
            return unitObject("ScaleUnit", unit, factor);
        }
        throw new IllegalArgumentException("The unit " + unit + " can't be written as PROJJSON.");
    }

    private static ObjectNode unitObject( String type, Unit< ? > unit, double factor ) {
        ObjectNode json = NODES.objectNode();
        json.put("type", type);
        json.put("name", unit.toString());
        json.put("conversion_factor", factor);
        return json;
    }

    private static double factor( Unit< ? > unit, Unit< ? > target ) {
        if (unit == null) {
            return 1;
        }
        try {
            return unit.getConverterToAny(target).convert(1.0);
        } catch (IncommensurableException | UnconvertibleException e) {
            throw new IllegalArgumentException("The unit " + unit + " can't be converted to " + target + ".", e);
        }
    }

    private static String supportedMethods() {
        return "Transverse Mercator, Lambert Conic Conformal, Albers Equal Area, Mercator, Pseudo-Mercator, "
                + "Stereographic, Lambert Azimuthal Equal Area, Equidistant Cylindrical, Cassini-Soldner, "
                + "Hotine Oblique Mercator and Polyconic";
    }
}
