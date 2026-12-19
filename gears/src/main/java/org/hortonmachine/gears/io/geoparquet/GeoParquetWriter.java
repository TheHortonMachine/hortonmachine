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
package org.hortonmachine.gears.io.geoparquet;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import org.duckdb.DuckDBAppender;
import org.duckdb.DuckDBConnection;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.api.feature.type.AttributeDescriptor;
import org.geotools.api.feature.type.GeometryDescriptor;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.hortonmachine.gears.io.stac.auth.HMS3Authentication;
import org.hortonmachine.gears.utils.crs.HMCrsRegistry;
import org.hortonmachine.gears.utils.crs.HMProjJson;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.geom.MultiPoint;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Writes GeoParquet 1.1 files through DuckDB.
 *
 * <p>The features are appended to a DuckDB table, which spills to a temporary folder what doesn't fit in
 * memory, then copied to the parquet file, sorted along a Hilbert curve if asked, with:</p>
 * <ul>
 * <li>the geometries as ISO WKB;</li>
 * <li>a covering bbox column <code>&lt;geometry&gt;_bbox</code> (xmin, ymin, xmax, ymax as double) for the
 * primary geometry, whose row group statistics let the readers skip what is outside of their area;</li>
 * <li>the <code>geo</code> metadata with the geometry types, the bbox and the CRS of each geometry column,
 * none for lon/lat WGS84 (the GeoParquet default), PROJJSON for the others, see {@link HMProjJson}.</li>
 * </ul>
 *
 * <p>Developed with the assistance of an AI coding agent;
 * design, review and validation by the author.</p>
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
class GeoParquetWriter {

    private static final String GEOPARQUET_VERSION = "1.1.0";
    private static final String TABLE = "hm_features";
    /** The cells of the Hilbert curve on each axis. */
    private static final int HILBERT_SIZE = 1 << 16;

    /** How the values of a column are written. */
    private enum Kind {
        GEOMETRY("BLOB"), BOOLEAN("BOOLEAN"), INTEGER("INTEGER"), LONG("BIGINT"), BIGINTEGER("HUGEINT"), FLOAT("FLOAT"),
        DOUBLE("DOUBLE"), STRING("VARCHAR"), DATE("DATE"), TIMESTAMP("TIMESTAMP"), BYTES("BLOB");

        final String sqlType;

        Kind( String sqlType ) {
            this.sqlType = sqlType;
        }
    }

    private record Column( String name, Kind kind ) {
    }

    /** What is collected of a geometry column while writing, for its metadata. */
    private static class GeometryStats {
        final Envelope envelope = new Envelope();
        final Set<String> types = new TreeSet<>();
    }

    private GeoParquetWriter() {
    }

    /**
     * @see HMGeoParquet#write(SimpleFeatureCollection, String, HMS3Authentication, GeoParquetWriteOptions)
     */
    static void write( SimpleFeatureCollection features, String path, HMS3Authentication s3, GeoParquetWriteOptions options )
            throws IOException {
        if (options == null) {
            options = GeoParquetWriteOptions.defaults();
        }
        SimpleFeatureType schema = features.getSchema();
        GeometryDescriptor primary = schema.getGeometryDescriptor();
        if (primary == null) {
            throw new IllegalArgumentException("The features have no geometry, they can't be written as GeoParquet.");
        }
        String lower = path.toLowerCase(Locale.ROOT);
        boolean isS3 = lower.startsWith(HMGeoParquet.S3_PREFIX);
        String target;
        File localFile = null;
        if (isS3) {
            target = path;
        } else if (HMGeoParquet.isRemote(lower)) {
            throw new IllegalArgumentException("GeoParquet can be written only to local files and s3: " + path);
        } else {
            localFile = new File(path).getAbsoluteFile();
            File folder = localFile.getParentFile();
            if (folder == null || !folder.isDirectory()) {
                throw new IllegalArgumentException("The folder of the GeoParquet file does not exist: " + folder);
            }
            target = localFile.getPath().replace('\\', '/');
        }

        List<Column> columns = new ArrayList<>();
        Set<String> lowerNames = new HashSet<>();
        for( AttributeDescriptor descriptor : schema.getAttributeDescriptors() ) {
            Kind kind = descriptor instanceof GeometryDescriptor ? Kind.GEOMETRY : kindOf(descriptor.getType().getBinding());
            columns.add(new Column(descriptor.getLocalName(), kind));
            if (!lowerNames.add(descriptor.getLocalName().toLowerCase(Locale.ROOT))) {
                // DuckDB, as SQL, doesn't tell them apart
                throw new IllegalArgumentException(
                        "The attribute names differ only by case, they can't be written as GeoParquet: " + descriptor.getLocalName());
            }
        }
        String primaryName = primary.getLocalName();
        String coveringName = freeName(primaryName + "_bbox", lowerNames);
        String hilbertName = freeName("hm_hilbert", lowerNames);

        ReferencedEnvelope bounds = options.sorted() ? features.getBounds() : null;
        boolean sorted = bounds != null && !bounds.isEmpty();

        Path tempFolder = null;
        DuckDBConnection connection = null;
        boolean copied = false;
        try {
            connection = (DuckDBConnection) DriverManager.getConnection("jdbc:duckdb:");
            // what doesn't fit in memory, in a folder of its own, not in the working folder
            tempFolder = Files.createTempDirectory("hm-geoparquet");
            HMGeoParquet.execute(connection,
                    "SET temp_directory = " + GeoParquetFilterSql.quoteString(tempFolder.toString().replace('\\', '/')));
            if (isS3 && s3 != null) {
                HMGeoParquet.execute(connection, HMGeoParquet.secretSql(s3, HMGeoParquet.bucketOf(path)));
            }

            List<String> definitions = new ArrayList<>();
            for( Column column : columns ) {
                definitions.add(GeoParquetFilterSql.quote(column.name()) + " " + column.kind().sqlType);
            }
            definitions.add(GeoParquetFilterSql.quote(coveringName) + " STRUCT(xmin DOUBLE, ymin DOUBLE, xmax DOUBLE, ymax DOUBLE)");
            definitions.add(GeoParquetFilterSql.quote(hilbertName) + " BIGINT");
            HMGeoParquet.execute(connection, "CREATE TABLE " + TABLE + " (" + String.join(", ", definitions) + ")");

            GeometryStats[] stats = new GeometryStats[columns.size()];
            for( int i = 0; i < columns.size(); i++ ) {
                if (columns.get(i).kind() == Kind.GEOMETRY) {
                    stats[i] = new GeometryStats();
                }
            }
            append(connection, features, columns, primaryName, stats, sorted ? bounds : null);

            String geo = geoMetadata(schema, columns, stats, primaryName, coveringName);
            List<String> selects = new ArrayList<>();
            for( Column column : columns ) {
                selects.add(GeoParquetFilterSql.quote(column.name()));
            }
            selects.add(GeoParquetFilterSql.quote(coveringName));
            String query = "SELECT " + String.join(", ", selects) + " FROM " + TABLE
                    + (sorted ? " ORDER BY " + GeoParquetFilterSql.quote(hilbertName) : "");
            String copy = "COPY (" + query + ") TO " + GeoParquetFilterSql.quoteString(target) + " (FORMAT parquet, COMPRESSION "
                    + options.compression() + ", ROW_GROUP_SIZE " + options.rowGroupSize() + ", KV_METADATA {geo: "
                    + GeoParquetFilterSql.quoteString(geo) + "})";
            HMGeoParquet.execute(connection, copy);
            copied = true;
        } catch (SQLException e) {
            throw new IOException("Unable to write the GeoParquet file " + path + ": " + HMGeoParquet.firstLine(e.getMessage()), e);
        } finally {
            HMGeoParquet.closeQuietly(connection);
            if (tempFolder != null) {
                deleteQuietly(tempFolder.toFile());
            }
            if (!copied && localFile != null && localFile.exists()) {
                // no half written file
                localFile.delete();
            }
        }
    }

    private static void append( DuckDBConnection connection, SimpleFeatureCollection features, List<Column> columns,
            String primaryName, GeometryStats[] stats, Envelope hilbertBounds ) throws SQLException {
        try (DuckDBAppender appender = connection.createAppender(DuckDBConnection.DEFAULT_SCHEMA, TABLE);
                SimpleFeatureIterator iterator = features.features()) {
            while( iterator.hasNext() ) {
                SimpleFeature feature = iterator.next();
                appender.beginRow();
                Envelope primaryEnvelope = null;
                for( int i = 0; i < columns.size(); i++ ) {
                    Column column = columns.get(i);
                    Object value = feature.getAttribute(column.name());
                    if (column.kind() == Kind.GEOMETRY) {
                        Geometry geometry = (Geometry) value;
                        if (geometry == null) {
                            appender.appendNull();
                            continue;
                        }
                        boolean hasZ = hasZ(geometry);
                        appender.append(IsoWkb.write(geometry, hasZ));
                        GeometryStats geometryStats = stats[i];
                        geometryStats.types.add(typeName(geometry) + (hasZ ? " Z" : ""));
                        if (!geometry.isEmpty()) {
                            geometryStats.envelope.expandToInclude(geometry.getEnvelopeInternal());
                        }
                        if (column.name().equals(primaryName) && !geometry.isEmpty()) {
                            primaryEnvelope = geometry.getEnvelopeInternal();
                        }
                    } else {
                        appendValue(appender, column, value);
                    }
                }
                if (primaryEnvelope == null) {
                    appender.appendNull();
                    appender.appendNull();
                } else {
                    appender.beginStruct();
                    appender.append(primaryEnvelope.getMinX());
                    appender.append(primaryEnvelope.getMinY());
                    appender.append(primaryEnvelope.getMaxX());
                    appender.append(primaryEnvelope.getMaxY());
                    appender.endStruct();
                    appender.append(hilbertBounds == null ? 0L : hilbert(primaryEnvelope, hilbertBounds));
                }
                appender.endRow();
            }
        }
    }

    private static void appendValue( DuckDBAppender appender, Column column, Object value ) throws SQLException {
        if (value == null) {
            appender.appendNull();
            return;
        }
        try {
            switch (column.kind()) {
            case BOOLEAN:
                boolean flag = value instanceof Boolean b ? b.booleanValue() : Boolean.parseBoolean(value.toString());
                appender.append(flag);
                break;
            case INTEGER:
                appender.append(((Number) value).intValue());
                break;
            case LONG:
                appender.append(((Number) value).longValue());
                break;
            case BIGINTEGER:
                appender.append(value instanceof BigInteger b ? b : BigInteger.valueOf(((Number) value).longValue()));
                break;
            case FLOAT:
                appender.append(((Number) value).floatValue());
                break;
            case DOUBLE:
                appender.append(((Number) value).doubleValue());
                break;
            case DATE:
                appender.append(((java.sql.Date) value).toLocalDate());
                break;
            case TIMESTAMP:
                Timestamp timestamp = value instanceof Timestamp t ? t : new Timestamp(((java.util.Date) value).getTime());
                appender.append(timestamp.toLocalDateTime());
                break;
            case BYTES:
                appender.append((byte[]) value);
                break;
            default:
                appender.append(value.toString());
                break;
            }
        } catch (ClassCastException | NumberFormatException e) {
            throw new IllegalArgumentException("The value " + value + " of the attribute " + column.name()
                    + " doesn't match its type, it can't be written as GeoParquet.", e);
        }
    }

    /**
     * The GeoParquet metadata: the geometry columns with their types, bbox and CRS, the covering bbox of the
     * primary one.
     */
    private static String geoMetadata( SimpleFeatureType schema, List<Column> columns, GeometryStats[] stats,
            String primaryName, String coveringName ) {
        ObjectNode geo = HMGeoParquet.MAPPER.createObjectNode();
        geo.put("version", GEOPARQUET_VERSION);
        geo.put("primary_column", primaryName);
        ObjectNode geometryColumns = geo.putObject("columns");
        for( int i = 0; i < columns.size(); i++ ) {
            Column column = columns.get(i);
            if (column.kind() != Kind.GEOMETRY) {
                continue;
            }
            ObjectNode metadata = geometryColumns.putObject(column.name());
            metadata.put("encoding", "WKB");
            ArrayNode types = metadata.putArray("geometry_types");
            stats[i].types.forEach(types::add);
            Envelope envelope = stats[i].envelope;
            if (!envelope.isNull()) {
                ArrayNode bbox = metadata.putArray("bbox");
                bbox.add(envelope.getMinX());
                bbox.add(envelope.getMinY());
                bbox.add(envelope.getMaxX());
                bbox.add(envelope.getMaxY());
            }
            CoordinateReferenceSystem crs = ((GeometryDescriptor) schema.getDescriptor(column.name())).getCoordinateReferenceSystem();
            if (crs == null) {
                // unknown, which differs from the missing member, lon/lat WGS84
                metadata.putNull("crs");
            } else if (!isLonLatWgs84(crs)) {
                metadata.set("crs", HMProjJson.toProjJson(crs));
            }
            if (column.name().equals(primaryName)) {
                ObjectNode covering = metadata.putObject("covering").putObject("bbox");
                for( String key : new String[]{"xmin", "ymin", "xmax", "ymax"} ) {
                    covering.putArray(key).add(coveringName).add(key);
                }
            }
        }
        return geo.toString();
    }

    private static boolean isLonLatWgs84( CoordinateReferenceSystem crs ) {
        try {
            Integer srid = HMCrsRegistry.getSrid(crs);
            return srid != null && srid == 4326;
        } catch (Exception e) {
            return false;
        }
    }

    private static Kind kindOf( Class< ? > binding ) {
        if (Geometry.class.isAssignableFrom(binding)) {
            return Kind.GEOMETRY;
        }
        if (binding == Boolean.class) {
            return Kind.BOOLEAN;
        }
        if (binding == Integer.class || binding == Short.class || binding == Byte.class) {
            return Kind.INTEGER;
        }
        if (binding == Long.class) {
            return Kind.LONG;
        }
        if (binding == BigInteger.class) {
            return Kind.BIGINTEGER;
        }
        if (binding == Float.class) {
            return Kind.FLOAT;
        }
        if (binding == Double.class || binding == BigDecimal.class) {
            // the decimals without a known scale, as double
            return Kind.DOUBLE;
        }
        if (binding == java.sql.Date.class) {
            return Kind.DATE;
        }
        if (binding == Timestamp.class || binding == java.util.Date.class) {
            return Kind.TIMESTAMP;
        }
        if (binding == byte[].class) {
            return Kind.BYTES;
        }
        // strings and everything else, as text
        return Kind.STRING;
    }

    /**
     * @return the name, or the name with as many trailing underscores as needed not to be among the taken ones.
     */
    private static String freeName( String name, Set<String> lowerNames ) {
        String free = name;
        while( lowerNames.contains(free.toLowerCase(Locale.ROOT)) ) {
            free = free + "_";
        }
        lowerNames.add(free.toLowerCase(Locale.ROOT));
        return free;
    }

    private static String typeName( Geometry geometry ) {
        if (geometry instanceof Point) {
            return "Point";
        }
        if (geometry instanceof LineString) {
            // also the linear rings
            return "LineString";
        }
        if (geometry instanceof Polygon) {
            return "Polygon";
        }
        if (geometry instanceof MultiPoint) {
            return "MultiPoint";
        }
        if (geometry instanceof MultiLineString) {
            return "MultiLineString";
        }
        if (geometry instanceof MultiPolygon) {
            return "MultiPolygon";
        }
        return "GeometryCollection";
    }

    /**
     * @return <code>true</code> if a coordinate of the geometry has a z.
     */
    private static boolean hasZ( Geometry geometry ) {
        for( Coordinate coordinate : geometry.getCoordinates() ) {
            if (!Double.isNaN(coordinate.getZ())) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the position along the Hilbert curve of the center of the envelope, in a grid of
     *          {@value #HILBERT_SIZE} cells on each side over the bounds.
     */
    static long hilbert( Envelope envelope, Envelope bounds ) {
        int x = cell((envelope.getMinX() + envelope.getMaxX()) / 2, bounds.getMinX(), bounds.getWidth());
        int y = cell((envelope.getMinY() + envelope.getMaxY()) / 2, bounds.getMinY(), bounds.getHeight());
        long d = 0;
        for( int s = HILBERT_SIZE / 2; s > 0; s /= 2 ) {
            int rx = (x & s) > 0 ? 1 : 0;
            int ry = (y & s) > 0 ? 1 : 0;
            d += (long) s * s * ((3 * rx) ^ ry);
            // rotate the quadrant
            if (ry == 0) {
                if (rx == 1) {
                    x = HILBERT_SIZE - 1 - x;
                    y = HILBERT_SIZE - 1 - y;
                }
                int t = x;
                x = y;
                y = t;
            }
        }
        return d;
    }

    private static int cell( double value, double min, double size ) {
        if (size <= 0) {
            return 0;
        }
        int cell = (int) ((value - min) / size * (HILBERT_SIZE - 1));
        return Math.max(0, Math.min(HILBERT_SIZE - 1, cell));
    }

    private static void deleteQuietly( File file ) {
        File[] children = file.listFiles();
        if (children != null) {
            for( File child : children ) {
                deleteQuietly(child);
            }
        }
        file.delete();
    }

    /**
     * ISO WKB, little endian, as GeoParquet needs it: JTS writes the 3D geometries with the extended WKB
     * flags of PostGIS instead.
     */
    static final class IsoWkb {
        private static final int Z_OFFSET = 1000;

        private IsoWkb() {
        }

        static byte[] write( Geometry geometry, boolean hasZ ) {
            int dimension = hasZ ? 3 : 2;
            ByteBuffer buffer = ByteBuffer.allocate(size(geometry, dimension)).order(ByteOrder.LITTLE_ENDIAN);
            write(geometry, dimension, buffer);
            return buffer.array();
        }

        private static int size( Geometry geometry, int dimension ) {
            int header = 5;
            int coordinate = 8 * dimension;
            if (geometry instanceof Point) {
                return header + coordinate;
            }
            if (geometry instanceof LineString line) {
                return header + 4 + line.getNumPoints() * coordinate;
            }
            if (geometry instanceof Polygon polygon) {
                if (polygon.isEmpty()) {
                    return header + 4;
                }
                int size = header + 4 + 4 + polygon.getExteriorRing().getNumPoints() * coordinate;
                for( int i = 0; i < polygon.getNumInteriorRing(); i++ ) {
                    size += 4 + polygon.getInteriorRingN(i).getNumPoints() * coordinate;
                }
                return size;
            }
            int size = header + 4;
            for( int i = 0; i < geometry.getNumGeometries(); i++ ) {
                size += size(geometry.getGeometryN(i), dimension);
            }
            return size;
        }

        private static void write( Geometry geometry, int dimension, ByteBuffer buffer ) {
            int zOffset = dimension == 3 ? Z_OFFSET : 0;
            buffer.put((byte) 1);
            if (geometry instanceof Point point) {
                buffer.putInt(1 + zOffset);
                if (point.isEmpty()) {
                    // the empty point as NaN coordinates
                    for( int i = 0; i < dimension; i++ ) {
                        buffer.putDouble(Double.NaN);
                    }
                } else {
                    putCoordinates(point.getCoordinateSequence(), dimension, buffer, false);
                }
            } else if (geometry instanceof LineString line) {
                buffer.putInt(2 + zOffset);
                putCoordinates(line.getCoordinateSequence(), dimension, buffer, true);
            } else if (geometry instanceof Polygon polygon) {
                buffer.putInt(3 + zOffset);
                if (polygon.isEmpty()) {
                    buffer.putInt(0);
                    return;
                }
                buffer.putInt(1 + polygon.getNumInteriorRing());
                putCoordinates(polygon.getExteriorRing().getCoordinateSequence(), dimension, buffer, true);
                for( int i = 0; i < polygon.getNumInteriorRing(); i++ ) {
                    putCoordinates(polygon.getInteriorRingN(i).getCoordinateSequence(), dimension, buffer, true);
                }
            } else {
                int type = geometry instanceof MultiPoint ? 4
                        : geometry instanceof MultiLineString ? 5 : geometry instanceof MultiPolygon ? 6 : 7;
                buffer.putInt(type + zOffset);
                buffer.putInt(geometry.getNumGeometries());
                for( int i = 0; i < geometry.getNumGeometries(); i++ ) {
                    write(geometry.getGeometryN(i), dimension, buffer);
                }
            }
        }

        private static void putCoordinates( CoordinateSequence sequence, int dimension, ByteBuffer buffer, boolean withCount ) {
            if (withCount) {
                buffer.putInt(sequence.size());
            }
            for( int i = 0; i < sequence.size(); i++ ) {
                buffer.putDouble(sequence.getX(i));
                buffer.putDouble(sequence.getY(i));
                if (dimension == 3) {
                    double z = sequence.getZ(i);
                    // the missing z of a geometry with some
                    buffer.putDouble(Double.isNaN(z) ? 0 : z);
                }
            }
        }
    }
}
