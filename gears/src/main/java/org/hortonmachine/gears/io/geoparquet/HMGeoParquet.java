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
import java.net.URI;
import java.sql.Blob;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Properties;

import org.duckdb.DuckDBConnection;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.api.filter.And;
import org.geotools.api.filter.Filter;
import org.geotools.api.filter.FilterFactory;
import org.geotools.api.filter.expression.PropertyName;
import org.geotools.api.filter.spatial.BBOX;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.factory.CommonFactoryFinder;
import org.geotools.feature.collection.BaseSimpleFeatureCollection;
import org.geotools.feature.simple.SimpleFeatureBuilder;
import org.geotools.feature.simple.SimpleFeatureTypeBuilder;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.hortonmachine.gears.io.stac.auth.HMS3Authentication;
import org.hortonmachine.gears.libs.modules.HMConstants;
import org.hortonmachine.gears.utils.crs.HMCrsRegistry;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.geom.MultiPoint;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKBReader;

import com.github.davidmoten.aws.lw.client.Credentials;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * GeoParquet data opened for reading, through DuckDB.
 *
 * <p>The data stays open until {@link #close()}, so that it can be queried many times, as by the tiles of
 * a map. DuckDB reads only the parts of the files it needs, also of remote files through range requests:
 * the bbox filters become conditions on the covering bbox column (GeoParquet 1.1, as written by GDAL with
 * <code>WRITE_COVERING_BBOX=YES</code> or the <code>bbox</code> column of Overture Maps), whose row group
 * statistics let DuckDB skip what can't match, and the simple conditions on the attributes become SQL
 * conditions, see {@link GeoParquetFilterSql}.</p>
 *
 * <p>A folder, or an s3 prefix ending with <code>/</code>, is read as a single dataset of all its
 * <code>.parquet</code> files. The keys of hive partitioned folders (<code>year=2023/month=02/...</code>)
 * become attributes, and the conditions on them make DuckDB skip the folders that don't match.</p>
 *
 * <p>The CRS is read from the GeoParquet metadata: none means lon/lat WGS84 (OGC:CRS84), a PROJJSON is
 * decoded by its authority code (as EPSG:32632). The geometries need the WKB encoding.</p>
 *
 * <p>DuckDB loads its httpfs extension for the remote data, downloading it to <code>~/.duckdb</code> on first
 * use.</p>
 *
 * <p>The instances can be used by several threads.</p>
 *
 * <p>Developed with the assistance of an AI coding agent;
 * design, review and validation by the author.</p>
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public class HMGeoParquet implements AutoCloseable {

    static final String S3_PREFIX = "s3://";
    private static final int MAX_PARQUET_SEARCH_DEPTH = 4;
    /**
     * The remote datasets of more files have no extent: DuckDB reads the metadata of the files one at a time,
     * about a tenth of a second each, over a minute for the 512 files of the Overture Maps buildings.
     */
    private static final int MAX_REMOTE_FILES_FOR_EXTENT = 16;
    private static final FilterFactory FF = CommonFactoryFinder.getFilterFactory();
    static final ObjectMapper MAPPER = new ObjectMapper();

    /** How the values of a column are read and typed. */
    private enum Kind {
        GEOMETRY(Geometry.class), BOOLEAN(Boolean.class), INTEGER(Integer.class), LONG(Long.class),
        BIGINTEGER(BigInteger.class), FLOAT(Float.class), DOUBLE(Double.class), DECIMAL(BigDecimal.class),
        STRING(String.class), DATE(java.sql.Date.class), TIMESTAMP(java.sql.Timestamp.class), TIME(java.sql.Time.class),
        BYTES(byte[].class),
        /** Types without a matching java type, as structs, lists and maps, read as text. */
        TEXT(String.class);

        final Class< ? > binding;

        Kind( Class< ? > binding ) {
            this.binding = binding;
        }

        boolean isNumeric() {
            return this == INTEGER || this == LONG || this == BIGINTEGER || this == FLOAT || this == DOUBLE || this == DECIMAL;
        }
    }

    /** A column read as attribute. */
    private record Column( String name, Kind kind ) {
        String selectSql() {
            String quoted = GeoParquetFilterSql.quote(name);
            return switch (kind) {
            case TEXT -> "CAST(" + quoted + " AS VARCHAR)";
            case TIMESTAMP -> "CAST(" + quoted + " AS TIMESTAMP)";
            default -> quoted;
            };
        }
    }

    /**
     * How a filter is applied.
     *
     * @param where the SQL condition, <code>null</code> for none.
     * @param envelopes the extents the geometries need to intersect, in the CRS of the data, checked on the
     *          features read (the covering bbox is stored as float, rounded outwards).
     * @param remaining the part of the filter evaluated on the features read.
     */
    private record Plan( String where, List<Envelope> envelopes, Filter remaining ) {
        boolean isAllInSql() {
            return envelopes.isEmpty() && remaining == Filter.INCLUDE;
        }
    }

    private final String path;
    private final HMS3Authentication s3;
    private final DuckDBConnection connection;
    /** The table function reading the data. */
    private final String source;
    private final SimpleFeatureType schema;
    private final List<Column> columns;
    private final String geometryName;
    /** The SQL expressions of the covering bbox, xmin, ymin, xmax, ymax, <code>null</code> if none. */
    private final String[] covering;
    private final ReferencedEnvelope bounds;
    private final GeoParquetFilterSql filterSql;
    private final String selectSql;

    private HMGeoParquet( String path, HMS3Authentication s3, DuckDBConnection connection, String source,
            SimpleFeatureType schema, List<Column> columns, String[] covering, ReferencedEnvelope bounds ) {
        this.path = path;
        this.s3 = s3;
        this.connection = connection;
        this.source = source;
        this.schema = schema;
        this.columns = columns;
        this.geometryName = schema.getGeometryDescriptor().getLocalName();
        this.covering = covering;
        this.bounds = bounds;
        Map<String, Kind> kinds = new LinkedHashMap<>();
        for( Column column : columns ) {
            kinds.put(column.name(), column.kind());
        }
        filterSql = new GeoParquetFilterSql(name -> kinds.containsKey(name) && kinds.get(name) != Kind.GEOMETRY,
                name -> kinds.containsKey(name) && kinds.get(name).isNumeric());
        List<String> selects = new ArrayList<>();
        for( Column column : columns ) {
            selects.add(column.selectSql());
        }
        selectSql = String.join(", ", selects);
    }

    /**
     * Checks whether a path points to GeoParquet data.
     *
     * <p>Recognized are: a <code>.parquet</code> file (local, http(s) or s3), an s3 prefix ending with
     * <code>/</code> (folder or hive partitioned dataset) and a local folder containing <code>.parquet</code>
     * files. An optional <code>#</code> suffix is ignored here.</p>
     *
     * @param path the path or uri to check.
     * @return <code>true</code> if the path should be read as GeoParquet.
     */
    public static boolean isGeoParquet( String path ) {
        if (path == null) {
            return false;
        }
        String base = stripSuffix(path);
        String lower = base.toLowerCase();
        if (lower.endsWith("." + HMConstants.PARQUET)) {
            return true;
        }
        if (lower.startsWith(S3_PREFIX)) {
            return lower.endsWith("/");
        }
        if (isRemote(lower)) {
            return false;
        }
        File folder = new File(base);
        return folder.isDirectory() && containsParquet(folder, MAX_PARQUET_SEARCH_DEPTH);
    }

    /**
     * Open GeoParquet data, s3 data with anonymous access, as the public buckets.
     *
     * @param path see {@link #open(String, HMS3Authentication)}.
     * @return the open data, to be closed after use.
     * @throws IllegalArgumentException if the data doesn't exist or isn't readable GeoParquet.
     * @throws IOException if the data can't be read.
     */
    public static HMGeoParquet open( String path ) throws IOException {
        return open(path, null);
    }

    /**
     * Open GeoParquet data.
     *
     * @param path a GeoParquet file (local, http(s) or s3), or a local folder or an s3 prefix ending with
     *          <code>/</code>, read as one dataset of all their <code>.parquet</code> files. An optional
     *          <code>#</code> suffix gives for a dataset a partition to read (as
     *          <code>#year=2023/month=02</code>), for a file its feature type name, which needs to match.
     * @param s3 the credentials of the s3 data, with endpoint and region for S3 compatible services,
     *          <code>null</code> for anonymous access.
     * @return the open data, to be closed after use.
     * @throws IllegalArgumentException if the data doesn't exist or isn't readable GeoParquet.
     * @throws IOException if the data can't be read.
     */
    public static HMGeoParquet open( String path, HMS3Authentication s3 ) throws IOException {
        String base = stripSuffix(path);
        String suffix = path.length() > base.length() + 1 ? path.substring(base.length() + 1).trim() : "";
        String lower = base.toLowerCase();
        boolean isS3 = lower.startsWith(S3_PREFIX);
        boolean dataset;
        String uri;
        if (isRemote(lower)) {
            dataset = isS3 && base.endsWith("/");
            uri = base;
        } else {
            File file = new File(base);
            if (!file.exists()) {
                throw new IllegalArgumentException("The input file does not exist: " + file);
            }
            dataset = file.isDirectory();
            uri = file.getAbsolutePath().replace('\\', '/');
        }
        String typeName = typeNameOf(base);
        if (!suffix.isEmpty()) {
            if (dataset) {
                uri = joinPath(uri, suffix);
            } else if (!suffix.equals(typeName)) {
                throw new IllegalArgumentException("The feature type " + suffix
                        + " does not exist in the GeoParquet data. Available is: " + typeName);
            }
        }
        String files = dataset ? joinPath(uri, "**/*." + HMConstants.PARQUET) : uri;
        // the files of a dataset need the same columns: with union_by_name DuckDB would read the schema of all of
        // them at each query, one at a time, over a minute for the hundreds of remote files of Overture Maps
        String source = "read_parquet(" + GeoParquetFilterSql.quoteString(files) + (dataset ? ", hive_partitioning = true" : "")
                + ")";

        DuckDBConnection connection;
        try {
            Properties properties = new Properties();
            // the results are fetched while iterated, a query stopped early doesn't read everything
            properties.setProperty("jdbc_stream_results", "true");
            connection = (DuckDBConnection) DriverManager.getConnection("jdbc:duckdb:", properties);
        } catch (SQLException e) {
            throw new IOException("Unable to start DuckDB: " + e.getMessage(), e);
        }
        try {
            // the geometries as the WKB of the files, not as the DuckDB geometry type
            execute(connection, "SET enable_geoparquet_conversion = false");
            // the footers and the remote metadata read once, reused by the next queries, as of the tiles
            execute(connection, "SET enable_http_metadata_cache = true");
            execute(connection, "SET parquet_metadata_cache = true");
            if (isS3 && s3 != null) {
                execute(connection, secretSql(s3, bucketOf(base)));
            }
            boolean largeRemote = false;
            String firstFile = files;
            if (dataset) {
                List<String> fileList = new ArrayList<>();
                try (Statement statement = connection.createStatement();
                        ResultSet rs = statement.executeQuery("SELECT file FROM glob(" + GeoParquetFilterSql.quoteString(files) + ")")) {
                    while( rs.next() ) {
                        fileList.add(rs.getString(1));
                    }
                }
                if (fileList.isEmpty()) {
                    throw new IllegalArgumentException("No parquet files found in: " + uri);
                }
                firstFile = fileList.get(0);
                largeRemote = isRemote(lower) && fileList.size() > MAX_REMOTE_FILES_FOR_EXTENT;
            }
            return create(path, s3, connection, files, firstFile, largeRemote, source, typeName);
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new IOException("Unable to read the GeoParquet data " + base + ": " + firstLine(e.getMessage()), e);
        } catch (IOException | RuntimeException e) {
            closeQuietly(connection);
            throw e;
        }
    }

    /**
     * @param files the file or the glob of the files of a dataset.
     * @param firstFile the file whose metadata gives the geometry columns and the CRS.
     * @param largeRemote if the data is a remote dataset of many files, whose extent is not read.
     */
    private static HMGeoParquet create( String path, HMS3Authentication s3, DuckDBConnection connection, String files,
            String firstFile, boolean largeRemote, String source, String typeName ) throws SQLException, IOException {
        // the geo metadata of all the files, for the extent of a dataset, else of the first only
        List<JsonNode> geos = readGeoMetadata(connection, largeRemote ? firstFile : files);
        if (geos.isEmpty()) {
            throw new IllegalArgumentException("The parquet data has no GeoParquet metadata (geo), it can't be read as vector: "
                    + stripSuffix(path));
        }
        JsonNode geo = geos.get(0);
        String primary = geo.path("primary_column").asString(null);
        JsonNode geometryColumns = geo.path("columns");
        if (primary == null || !geometryColumns.has(primary)) {
            throw new IllegalArgumentException("The GeoParquet metadata has no primary geometry column: " + stripSuffix(path));
        }
        JsonNode primaryMetadata = geometryColumns.get(primary);
        CoordinateReferenceSystem crs = readCrs(primaryMetadata);

        // the columns of the data, as DuckDB reads them
        Map<String, String> types = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
                ResultSet rs = statement.executeQuery("DESCRIBE SELECT * FROM " + source)) {
            while( rs.next() ) {
                types.put(rs.getString("column_name"), rs.getString("column_type"));
            }
        }

        String[] covering = readCovering(primaryMetadata, primary, types);
        String coveringColumn = covering != null ? coveringColumnOf(primaryMetadata, primary, types) : null;

        SimpleFeatureTypeBuilder builder = new SimpleFeatureTypeBuilder();
        builder.setName(typeName);
        builder.setCRS(crs);
        List<Column> columns = new ArrayList<>();
        for( Map.Entry<String, String> entry : types.entrySet() ) {
            String name = entry.getKey();
            if (name.equals(coveringColumn)) {
                // used only to filter
                continue;
            }
            JsonNode geometryMetadata = geometryColumns.get(name);
            if (geometryMetadata != null) {
                String encoding = geometryMetadata.path("encoding").asString("WKB");
                if (!encoding.equalsIgnoreCase("WKB")) {
                    throw new IllegalArgumentException(
                            "Only the WKB encoding of the GeoParquet geometries is supported, " + name + " has: " + encoding);
                }
                builder.add(name, geometryClass(geometryMetadata), crs);
                columns.add(new Column(name, Kind.GEOMETRY));
            } else {
                Kind kind = kindOf(entry.getValue());
                builder.add(name, kind.binding);
                columns.add(new Column(name, kind));
            }
        }
        builder.setDefaultGeometry(primary);
        SimpleFeatureType schema = builder.buildFeatureType();

        Envelope extent = null;
        if (!largeRemote) {
            extent = readExtent(geos, primary);
            if (extent == null) {
                extent = queryExtent(connection, source, covering, primary);
            }
        }
        ReferencedEnvelope bounds = new ReferencedEnvelope(extent != null ? extent : new Envelope(), crs);
        return new HMGeoParquet(path, s3, connection, source, schema, columns, covering, bounds);
    }

    /**
     * Open the same data again, with the same credentials, as for a new layer while the old one is still
     * in use.
     *
     * @return the data opened again, to be closed after use.
     * @throws IOException if the data can't be read.
     */
    public HMGeoParquet reopen() throws IOException {
        return open(path, s3);
    }

    /**
     * @return the path the data was opened with.
     */
    public String getPath() {
        return path;
    }

    /**
     * @return the name of the feature type: the name of the file or of the folder.
     */
    public String getTypeName() {
        return schema.getTypeName();
    }

    /**
     * @return the type of the features, without the covering bbox column.
     */
    public SimpleFeatureType getSchema() {
        return schema;
    }

    /**
     * @return the bounds of the data, from the metadata of the files where available. Empty for the remote
     *          datasets of many files, whose extent would take long to read.
     */
    public ReferencedEnvelope getBounds() {
        return bounds;
    }

    /**
     * Count features.
     *
     * <p>All the features, and those of filters DuckDB evaluates entirely (conditions on the attributes), are
     * counted by DuckDB, mostly from the metadata of the files. With bbox or other filters the features are
     * read and counted. To tell if the features are over a number, use {@link #read(Filter, int)}.</p>
     *
     * @param filter the filter, <code>null</code> for all.
     * @return the number of features, at most {@link Integer#MAX_VALUE} (the Overture Maps buildings are
     *          more).
     * @throws IOException if the data can't be read.
     */
    public int getCount( Filter filter ) throws IOException {
        Plan plan = plan(filter);
        if (plan.isAllInSql()) {
            String sql = "SELECT count(*) FROM " + source + (plan.where() != null ? " WHERE " + plan.where() : "");
            try (DuckDBConnection c = connection.duplicate();
                    Statement statement = c.createStatement();
                    ResultSet rs = statement.executeQuery(sql)) {
                return rs.next() ? (int) Math.min(rs.getLong(1), Integer.MAX_VALUE) : 0;
            } catch (SQLException e) {
                throw new IOException("Unable to count the features of " + path + ": " + firstLine(e.getMessage()), e);
            }
        }
        int count = 0;
        try (SimpleFeatureIterator iterator = new FeatureReader(plan, -1)) {
            while( iterator.hasNext() ) {
                iterator.next();
                count++;
            }
        }
        return count;
    }

    /**
     * Read features.
     *
     * @param filter the filter, <code>null</code> for all.
     * @return the features, read lazily each time the collection is iterated, as long as the data is open.
     * @throws IOException if the filter can't be applied.
     */
    public SimpleFeatureCollection read( Filter filter ) throws IOException {
        return read(filter, -1);
    }

    /**
     * Read features, at most a number of them.
     *
     * @param filter the filter, <code>null</code> for all.
     * @param maxFeatures the most features read, -1 for all. Read one more than a limit to tell if the features
     *          are over it, with a single query.
     * @return the features, read lazily each time the collection is iterated, as long as the data is open.
     * @throws IOException if the filter can't be applied.
     */
    public SimpleFeatureCollection read( Filter filter, int maxFeatures ) throws IOException {
        return new ParquetFeatureCollection(filter, plan(filter), maxFeatures);
    }

    /**
     * @param envelope an extent in the CRS of the data.
     * @return the filter of the features whose bbox intersects the extent, read through the covering bbox
     *          column if the data has one.
     */
    public Filter bboxFilter( Envelope envelope ) {
        return FF.bbox(FF.property(geometryName), new ReferencedEnvelope(envelope, schema.getCoordinateReferenceSystem()));
    }

    /**
     * Write features to a local GeoParquet file, with the {@link GeoParquetWriteOptions#defaults() defaults}.
     *
     * @param features the features to write.
     * @param path the GeoParquet file, overwritten if it exists.
     * @throws IllegalArgumentException if the features can't be written as GeoParquet, as for a CRS without
     *          PROJJSON form.
     * @throws IOException if the file can't be written.
     */
    public static void write( SimpleFeatureCollection features, String path ) throws IOException {
        write(features, path, null, null);
    }

    /**
     * Write features to a GeoParquet file, local or on s3, as GeoParquet 1.1: the geometries as WKB, a
     * covering bbox column for the primary geometry, the CRS as PROJJSON (none for lon/lat WGS84). Sorted, the
     * features near in space are in the same row groups, so that the readers of a small area skip most of
     * the file, also remotely.
     *
     * @param features the features to write.
     * @param path the GeoParquet file, overwritten if it exists, or an s3 uri.
     * @param s3 the credentials for the s3 uri, with endpoint and region for S3 compatible services,
     *          <code>null</code> for a local file.
     * @param options how to write, <code>null</code> for the {@link GeoParquetWriteOptions#defaults() defaults}.
     * @throws IllegalArgumentException if the features can't be written as GeoParquet, as for a CRS without
     *          PROJJSON form.
     * @throws IOException if the file can't be written.
     */
    public static void write( SimpleFeatureCollection features, String path, HMS3Authentication s3,
            GeoParquetWriteOptions options ) throws IOException {
        GeoParquetWriter.write(features, path, s3, options);
    }

    @Override
    public void close() {
        closeQuietly(connection);
    }

    @Override
    public String toString() {
        return path;
    }

    /**
     * Split a filter in what DuckDB applies and what is checked on the features read.
     */
    private Plan plan( Filter filter ) throws IOException {
        if (filter == null || filter == Filter.INCLUDE) {
            return new Plan(null, List.of(), Filter.INCLUDE);
        }
        List<Filter> parts = filter instanceof And ? ((And) filter).getChildren() : List.of(filter);
        List<String> conditions = new ArrayList<>();
        List<Envelope> envelopes = new ArrayList<>();
        List<Filter> remaining = new ArrayList<>();
        for( Filter part : parts ) {
            Envelope envelope = bboxEnvelope(part);
            if (envelope != null) {
                envelopes.add(envelope);
                if (covering != null) {
                    conditions.add("(" + covering[0] + " <= " + envelope.getMaxX() + " AND " + covering[2] + " >= "
                            + envelope.getMinX() + " AND " + covering[1] + " <= " + envelope.getMaxY() + " AND " + covering[3]
                            + " >= " + envelope.getMinY() + ")");
                }
                continue;
            }
            String sql = filterSql.toSql(part);
            if (sql != null) {
                conditions.add(sql);
            } else {
                remaining.add(part);
            }
        }
        String where = conditions.isEmpty() ? null : String.join(" AND ", conditions);
        Filter remainingFilter = remaining.isEmpty() ? Filter.INCLUDE
                : remaining.size() == 1 ? remaining.get(0) : FF.and(remaining);
        return new Plan(where, envelopes, remainingFilter);
    }

    /**
     * @return the extent of a bbox filter on the geometry, in the CRS of the data, <code>null</code> if the
     *          filter is not one.
     */
    private Envelope bboxEnvelope( Filter filter ) throws IOException {
        if (!(filter instanceof BBOX)) {
            return null;
        }
        BBOX bbox = (BBOX) filter;
        if (!(bbox.getExpression1() instanceof PropertyName)) {
            return null;
        }
        String name = ((PropertyName) bbox.getExpression1()).getPropertyName();
        if (name != null && !name.isEmpty() && !name.equals(geometryName)) {
            return null;
        }
        ReferencedEnvelope envelope = ReferencedEnvelope.reference(bbox.getBounds());
        CoordinateReferenceSystem dataCrs = schema.getCoordinateReferenceSystem();
        CoordinateReferenceSystem bboxCrs = envelope.getCoordinateReferenceSystem();
        if (dataCrs != null && bboxCrs != null && !HMCrsRegistry.crsEquals(bboxCrs, dataCrs)) {
            try {
                return envelope.transform(dataCrs, true);
            } catch (Exception e) {
                throw new IOException("Unable to transform the bbox of the filter to the CRS of the data: " + e.getMessage(), e);
            }
        }
        return new Envelope(envelope);
    }

    /**
     * The features of a filter, read again at each iteration.
     */
    private class ParquetFeatureCollection extends BaseSimpleFeatureCollection {
        private final Filter filter;
        private final Plan plan;
        private final int maxFeatures;

        ParquetFeatureCollection( Filter filter, Plan plan, int maxFeatures ) {
            super(HMGeoParquet.this.schema);
            this.filter = filter;
            this.plan = plan;
            this.maxFeatures = maxFeatures;
        }

        @Override
        public SimpleFeatureIterator features() {
            return new FeatureReader(plan, maxFeatures);
        }

        @Override
        public int size() {
            try {
                int count = getCount(filter);
                return maxFeatures >= 0 ? Math.min(count, maxFeatures) : count;
            } catch (IOException e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        }

        @Override
        public ReferencedEnvelope getBounds() {
            if (plan.where() == null && plan.isAllInSql() && maxFeatures < 0) {
                return new ReferencedEnvelope(bounds);
            }
            return super.getBounds();
        }
    }

    /**
     * The features of a query, read while iterated, on a connection of its own.
     */
    private class FeatureReader implements SimpleFeatureIterator {
        private final Plan plan;
        private final int maxFeatures;
        private final SimpleFeatureBuilder builder = new SimpleFeatureBuilder(schema);
        private final WKBReader wkbReader = new WKBReader();
        private DuckDBConnection readerConnection;
        private Statement statement;
        private ResultSet resultSet;
        private SimpleFeature next;
        private int returned = 0;
        private long row = 0;
        private boolean done = false;

        FeatureReader( Plan plan, int maxFeatures ) {
            this.plan = plan;
            this.maxFeatures = maxFeatures;
        }

        private void start() throws SQLException {
            String sql = "SELECT " + selectSql + " FROM " + source + (plan.where() != null ? " WHERE " + plan.where() : "");
            if (maxFeatures >= 0 && plan.isAllInSql()) {
                sql += " LIMIT " + maxFeatures;
            }
            readerConnection = connection.duplicate();
            statement = readerConnection.createStatement();
            resultSet = statement.executeQuery(sql);
        }

        @Override
        public boolean hasNext() {
            if (next != null) {
                return true;
            }
            if (done || (maxFeatures >= 0 && returned >= maxFeatures)) {
                close();
                return false;
            }
            try {
                if (resultSet == null) {
                    start();
                }
                while( resultSet.next() ) {
                    SimpleFeature feature = readFeature();
                    if (accepts(feature)) {
                        next = feature;
                        return true;
                    }
                }
            } catch (SQLException | ParseException e) {
                close();
                throw new IllegalStateException("Unable to read the features of " + path + ": " + firstLine(e.getMessage()), e);
            }
            close();
            return false;
        }

        @Override
        public SimpleFeature next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            SimpleFeature feature = next;
            next = null;
            returned++;
            return feature;
        }

        private SimpleFeature readFeature() throws SQLException, ParseException {
            for( int i = 0; i < columns.size(); i++ ) {
                builder.add(readValue(columns.get(i).kind(), i + 1));
            }
            return builder.buildFeature(schema.getTypeName() + "." + (++row));
        }

        private Object readValue( Kind kind, int index ) throws SQLException, ParseException {
            switch (kind) {
            case GEOMETRY:
                byte[] wkb = readBytes(index);
                return wkb == null ? null : wkbReader.read(wkb);
            case BYTES:
                return readBytes(index);
            case BOOLEAN: {
                boolean value = resultSet.getBoolean(index);
                return resultSet.wasNull() ? null : value;
            }
            case INTEGER: {
                int value = resultSet.getInt(index);
                return resultSet.wasNull() ? null : value;
            }
            case LONG: {
                long value = resultSet.getLong(index);
                return resultSet.wasNull() ? null : value;
            }
            case FLOAT: {
                float value = resultSet.getFloat(index);
                return resultSet.wasNull() ? null : value;
            }
            case DOUBLE: {
                double value = resultSet.getDouble(index);
                return resultSet.wasNull() ? null : value;
            }
            case BIGINTEGER: {
                Object value = resultSet.getObject(index);
                return value == null || value instanceof BigInteger ? value : new BigInteger(value.toString());
            }
            case DECIMAL:
                return resultSet.getBigDecimal(index);
            case DATE:
                return resultSet.getDate(index);
            case TIMESTAMP:
                return resultSet.getTimestamp(index);
            case TIME:
                return resultSet.getTime(index);
            default:
                return resultSet.getString(index);
            }
        }

        private byte[] readBytes( int index ) throws SQLException {
            Object value = resultSet.getObject(index);
            if (value == null) {
                return null;
            }
            if (value instanceof byte[]) {
                return (byte[]) value;
            }
            Blob blob = (Blob) value;
            return blob.getBytes(1, (int) blob.length());
        }

        private boolean accepts( SimpleFeature feature ) {
            if (!plan.envelopes().isEmpty()) {
                Geometry geometry = (Geometry) feature.getAttribute(geometryName);
                if (geometry == null) {
                    return false;
                }
                Envelope envelope = geometry.getEnvelopeInternal();
                for( Envelope bbox : plan.envelopes() ) {
                    if (!envelope.intersects(bbox)) {
                        return false;
                    }
                }
            }
            return plan.remaining() == Filter.INCLUDE || plan.remaining().evaluate(feature);
        }

        @Override
        public void close() {
            done = true;
            next = null;
            closeQuietly(resultSet);
            closeQuietly(statement);
            closeQuietly(readerConnection);
            resultSet = null;
            statement = null;
            readerConnection = null;
        }
    }

    /**
     * @param files a file or the glob of the files of a dataset.
     * @return the geo metadata of the files, parsed.
     */
    private static List<JsonNode> readGeoMetadata( DuckDBConnection connection, String files ) throws SQLException {
        List<JsonNode> geos = new ArrayList<>();
        String sql = "SELECT decode(value) FROM parquet_kv_metadata(" + GeoParquetFilterSql.quoteString(files)
                + ") WHERE decode(key) = 'geo'";
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            while( rs.next() ) {
                geos.add(MAPPER.readTree(rs.getString(1)));
            }
        }
        return geos;
    }

    /**
     * The CRS of a geometry column: none means OGC:CRS84, an explicit null an unknown CRS, a PROJJSON is
     * decoded by its authority code.
     */
    private static CoordinateReferenceSystem readCrs( JsonNode geometryMetadata ) {
        try {
            if (!geometryMetadata.has("crs")) {
                return HMCrsRegistry.INSTANCE.getCrs("EPSG:4326");
            }
            JsonNode crs = geometryMetadata.get("crs");
            if (crs.isNull()) {
                return null;
            }
            JsonNode id = crs.path("id");
            String authority = id.path("authority").asString(null);
            String code = id.path("code").asString(null);
            if (authority == null || code == null) {
                throw new IllegalArgumentException("The CRS of the GeoParquet data has no authority code, it can't be read: "
                        + crs.path("name").asString("unnamed"));
            }
            if (authority.equalsIgnoreCase("OGC") && code.equalsIgnoreCase("CRS84")) {
                return HMCrsRegistry.INSTANCE.getCrs("EPSG:4326");
            }
            return HMCrsRegistry.INSTANCE.getCrs(authority + ":" + code);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Unable to decode the CRS of the GeoParquet data: " + e.getMessage(), e);
        }
    }

    /**
     * The covering bbox of the primary geometry: declared in the metadata (GeoParquet 1.1) or a struct
     * column named <code>bbox</code> or <code>&lt;geometry&gt;_bbox</code> with xmin, ymin, xmax, ymax (as in
     * the older Overture Maps releases).
     *
     * @return the SQL expressions of xmin, ymin, xmax, ymax, <code>null</code> if none.
     */
    private static String[] readCovering( JsonNode primaryMetadata, String primary, Map<String, String> types ) {
        JsonNode bbox = primaryMetadata.path("covering").path("bbox");
        String[] keys = {"xmin", "ymin", "xmax", "ymax"};
        if (bbox.isObject()) {
            String[] expressions = new String[4];
            for( int i = 0; i < 4; i++ ) {
                JsonNode pathNode = bbox.path(keys[i]);
                if (!pathNode.isArray() || pathNode.size() != 2 || !types.containsKey(pathNode.get(0).asString(""))) {
                    return null;
                }
                expressions[i] = GeoParquetFilterSql.quote(pathNode.get(0).asString()) + "."
                        + GeoParquetFilterSql.quote(pathNode.get(1).asString());
            }
            return expressions;
        }
        String column = bboxStructColumn(primary, types);
        if (column == null) {
            return null;
        }
        String[] expressions = new String[4];
        for( int i = 0; i < 4; i++ ) {
            expressions[i] = GeoParquetFilterSql.quote(column) + "." + GeoParquetFilterSql.quote(keys[i]);
        }
        return expressions;
    }

    private static String coveringColumnOf( JsonNode primaryMetadata, String primary, Map<String, String> types ) {
        JsonNode xmin = primaryMetadata.path("covering").path("bbox").path("xmin");
        if (xmin.isArray() && xmin.size() == 2) {
            return xmin.get(0).asString();
        }
        return bboxStructColumn(primary, types);
    }

    private static String bboxStructColumn( String primary, Map<String, String> types ) {
        for( String name : new String[]{primary + "_bbox", "bbox"} ) {
            String type = types.get(name);
            if (type == null) {
                continue;
            }
            String lower = type.toLowerCase(Locale.ROOT);
            if (lower.startsWith("struct(") && lower.contains("xmin ") && lower.contains("ymin ") && lower.contains("xmax ")
                    && lower.contains("ymax ")) {
                return name;
            }
        }
        return null;
    }

    /**
     * @return the union of the bbox of the primary geometry in the metadata of the files, <code>null</code>
     *          if a file has none.
     */
    private static Envelope readExtent( List<JsonNode> geos, String primary ) {
        Envelope extent = new Envelope();
        for( JsonNode geo : geos ) {
            JsonNode bbox = geo.path("columns").path(primary).path("bbox");
            if (!bbox.isArray() || (bbox.size() != 4 && bbox.size() != 6)) {
                return null;
            }
            int half = bbox.size() / 2;
            extent.expandToInclude(bbox.get(0).asDouble(), bbox.get(1).asDouble());
            extent.expandToInclude(bbox.get(half).asDouble(), bbox.get(half + 1).asDouble());
        }
        return extent;
    }

    /**
     * @return the extent from the covering bbox, else from the geometries, <code>null</code> if no data.
     */
    private static Envelope queryExtent( DuckDBConnection connection, String source, String[] covering, String primary )
            throws SQLException {
        if (covering != null) {
            String sql = "SELECT min(" + covering[0] + "), min(" + covering[1] + "), max(" + covering[2] + "), max(" + covering[3]
                    + ") FROM " + source;
            try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
                if (rs.next() && rs.getObject(1) != null) {
                    return new Envelope(rs.getDouble(1), rs.getDouble(3), rs.getDouble(2), rs.getDouble(4));
                }
                return null;
            }
        }
        Envelope extent = new Envelope();
        WKBReader reader = new WKBReader();
        String sql = "SELECT " + GeoParquetFilterSql.quote(primary) + " FROM " + source;
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            while( rs.next() ) {
                Object value = rs.getObject(1);
                if (value == null) {
                    continue;
                }
                byte[] wkb = value instanceof byte[] ? (byte[]) value
                        : ((Blob) value).getBytes(1, (int) ((Blob) value).length());
                extent.expandToInclude(reader.read(wkb).getEnvelopeInternal());
            }
        } catch (ParseException e) {
            throw new SQLException("Unable to read a geometry: " + e.getMessage(), e);
        }
        return extent.isNull() ? null : extent;
    }

    /**
     * @return the class of a geometry column from its declared types, {@link Geometry} if mixed or unknown.
     */
    private static Class< ? extends Geometry> geometryClass( JsonNode geometryMetadata ) {
        JsonNode types = geometryMetadata.path("geometry_types");
        Class< ? extends Geometry> found = null;
        if (types.isArray()) {
            for( JsonNode typeNode : types ) {
                // as "Polygon Z": the dimension doesn't change the class
                String type = typeNode.asString("").trim().split(" ")[0];
                Class< ? extends Geometry> geometryClass = switch (type) {
                case "Point" -> Point.class;
                case "LineString" -> LineString.class;
                case "Polygon" -> Polygon.class;
                case "MultiPoint" -> MultiPoint.class;
                case "MultiLineString" -> MultiLineString.class;
                case "MultiPolygon" -> MultiPolygon.class;
                case "GeometryCollection" -> GeometryCollection.class;
                default -> Geometry.class;
                };
                if (found != null && found != geometryClass) {
                    return Geometry.class;
                }
                found = geometryClass;
            }
        }
        return found != null ? found : Geometry.class;
    }

    private static Kind kindOf( String duckdbType ) {
        String type = duckdbType.toUpperCase(Locale.ROOT).trim();
        switch (type) {
        case "BOOLEAN":
            return Kind.BOOLEAN;
        case "TINYINT":
        case "SMALLINT":
        case "INTEGER":
        case "UTINYINT":
        case "USMALLINT":
            return Kind.INTEGER;
        case "BIGINT":
        case "UINTEGER":
            return Kind.LONG;
        case "UBIGINT":
        case "HUGEINT":
        case "UHUGEINT":
            return Kind.BIGINTEGER;
        case "FLOAT":
            return Kind.FLOAT;
        case "DOUBLE":
            return Kind.DOUBLE;
        case "VARCHAR":
            return Kind.STRING;
        case "DATE":
            return Kind.DATE;
        case "TIME":
            return Kind.TIME;
        case "BLOB":
            return Kind.BYTES;
        default:
            if (type.startsWith("DECIMAL")) {
                return Kind.DECIMAL;
            }
            if (type.startsWith("TIMESTAMP")) {
                return Kind.TIMESTAMP;
            }
            return Kind.TEXT;
        }
    }

    /**
     * The DuckDB secret with the credentials, for the bucket of the data.
     */
    static String secretSql( HMS3Authentication s3, String bucket ) {
        Credentials credentials = s3.getCredentials();
        List<String> options = new ArrayList<>();
        options.add("TYPE s3");
        options.add("KEY_ID " + GeoParquetFilterSql.quoteString(credentials.accessKey()));
        options.add("SECRET " + GeoParquetFilterSql.quoteString(credentials.secretKey()));
        credentials.sessionToken().ifPresent(token -> options.add("SESSION_TOKEN " + GeoParquetFilterSql.quoteString(token)));
        String region = s3.getRegion();
        String endpoint = s3.getEndpoint();
        if (endpoint != null) {
            // S3 compatible service: host and port, path style addresses
            URI uri = URI.create(endpoint);
            String host = uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
            options.add("ENDPOINT " + GeoParquetFilterSql.quoteString(host));
            options.add("URL_STYLE 'path'");
            options.add("USE_SSL " + (!"http".equalsIgnoreCase(uri.getScheme())));
            if (region == null) {
                region = HMS3Authentication.CUSTOM_ENDPOINT_DEFAULT_REGION;
            }
        }
        if (region != null) {
            options.add("REGION " + GeoParquetFilterSql.quoteString(region));
        }
        options.add("SCOPE " + GeoParquetFilterSql.quoteString(S3_PREFIX + bucket));
        return "CREATE OR REPLACE SECRET hm_s3 (" + String.join(", ", options) + ")";
    }

    static String bucketOf( String s3Path ) {
        String rest = s3Path.substring(S3_PREFIX.length());
        int slash = rest.indexOf('/');
        return slash < 0 ? rest : rest.substring(0, slash);
    }

    /**
     * @return the name of the file without extension, or of the folder.
     */
    private static String typeNameOf( String base ) {
        String name = base;
        while( name.endsWith("/") || name.endsWith("\\") ) {
            name = name.substring(0, name.length() - 1);
        }
        int query = name.indexOf('?');
        if (query >= 0 && isRemote(name.toLowerCase())) {
            name = name.substring(0, query);
        }
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        String extension = "." + HMConstants.PARQUET;
        if (name.toLowerCase().endsWith(extension)) {
            name = name.substring(0, name.length() - extension.length());
        }
        return name;
    }

    private static String joinPath( String folder, String child ) {
        return folder.endsWith("/") ? folder + child : folder + "/" + child;
    }

    static void execute( DuckDBConnection connection, String sql ) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    static void closeQuietly( AutoCloseable closeable ) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception e) {
            // nothing to do
        }
    }

    static String firstLine( String message ) {
        if (message == null) {
            return "";
        }
        int newLine = message.indexOf('\n');
        return newLine < 0 ? message : message.substring(0, newLine);
    }

    static boolean isRemote( String lowerPath ) {
        return lowerPath.startsWith(S3_PREFIX) || lowerPath.startsWith("http://") || lowerPath.startsWith("https://");
    }

    private static String stripSuffix( String path ) {
        int index = path.indexOf(HMConstants.DB_TABLE_PATH_SEPARATOR);
        return index < 0 ? path : path.substring(0, index);
    }

    private static boolean containsParquet( File folder, int depth ) {
        File[] children = folder.listFiles();
        if (children == null) {
            return false;
        }
        for( File child : children ) {
            if (child.isFile() && child.getName().toLowerCase().endsWith("." + HMConstants.PARQUET)) {
                return true;
            }
        }
        if (depth > 1) {
            for( File child : children ) {
                if (child.isDirectory() && containsParquet(child, depth - 1)) {
                    return true;
                }
            }
        }
        return false;
    }
}
