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
import java.sql.Struct;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.geotools.api.data.DataStore;
import org.geotools.api.data.DataStoreFinder;
import org.geotools.api.data.Query;
import org.geotools.api.data.SimpleFeatureSource;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.api.feature.type.AttributeDescriptor;
import org.geotools.api.feature.type.GeometryDescriptor;
import org.geotools.api.filter.Filter;
import org.geotools.api.filter.FilterFactory;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.data.store.ReTypingFeatureCollection;
import org.geotools.factory.CommonFactoryFinder;
import org.geotools.feature.simple.SimpleFeatureTypeBuilder;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.geotools.jdbc.JDBCDataStoreFactory;
import org.hortonmachine.gears.libs.modules.HMConstants;
import org.locationtech.jts.geom.Envelope;

/**
 * GeoParquet data opened for reading, through the GeoTools geoparquet datastore (DuckDB based, read-only).
 *
 * <p>The data stays open until {@link #close()}, so that it can be queried many times, as by the tiles of
 * a map. Filters, and in particular bbox filters on data with a covering bbox column, are pushed down to
 * DuckDB, which reads only the row groups that can match, also of remote files through range requests.</p>
 *
 * <p>Only data in lon/lat WGS84 (OGC:CRS84) is supported for now: GeoTools 35.2 can't read a PROJJSON crs
 * and the data is refused when opened.</p>
 *
 * <p>The instances can be used by several threads.</p>
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public class HMGeoParquet implements AutoCloseable {

    /**
     * GeoTools 35.2 reads the CRS right only if the geo metadata has none, which means OGC:CRS84.
     */
    public static final String CRS84_ONLY_MESSAGE = "Only GeoParquet data in lon/lat WGS84 (OGC:CRS84) is supported "
            + "for now, a projected CRS can't be read. Create the file for example with: "
            + "ogr2ogr -f Parquet -t_srs OGC:CRS84 -lco SORT_BY_BBOX=YES -lco WRITE_COVERING_BBOX=YES out.parquet in.gpkg.";

    private static final String S3_PREFIX = "s3://";
    private static final int MAX_PARQUET_SEARCH_DEPTH = 4;
    private static final FilterFactory FF = CommonFactoryFinder.getFilterFactory();

    private final String path;
    private final DataStore store;
    private final SimpleFeatureSource featureSource;
    /** The type of the features, without the covering bbox column. */
    private final SimpleFeatureType schema;
    /** Whether the features of the datastore are retyped to {@link #schema}, dropping the covering bbox column. */
    private final boolean retype;
    private final ReferencedEnvelope bounds;

    private HMGeoParquet( String path, DataStore store, SimpleFeatureSource featureSource, ReferencedEnvelope bounds ) {
        this.path = path;
        this.store = store;
        this.featureSource = featureSource;
        this.bounds = bounds;

        SimpleFeatureType storeSchema = featureSource.getSchema();
        List<String> properties = new ArrayList<>();
        for( AttributeDescriptor descriptor : storeSchema.getAttributeDescriptors() ) {
            if (!isCoveringBbox(descriptor, storeSchema)) {
                properties.add(descriptor.getLocalName());
            }
        }
        retype = properties.size() != storeSchema.getAttributeCount();
        schema = retype ? SimpleFeatureTypeBuilder.retype(storeSchema, properties) : storeSchema;
    }

    /**
     * Checks whether a path points to GeoParquet data.
     *
     * <p>Recognized are: a <code>.parquet</code> file (local, http(s) or s3), an s3 prefix ending with
     * <code>/</code> (folder or hive partitioned dataset) and a local folder containing <code>.parquet</code>
     * files. An optional <code>#typename</code> suffix is ignored here.</p>
     *
     * @param path the path or uri to check.
     * @return <code>true</code> if the path should be read as GeoParquet.
     */
    public static boolean isGeoParquet( String path ) {
        if (path == null) {
            return false;
        }
        String base = stripTypeName(path);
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
     * Open GeoParquet data.
     *
     * @param path a GeoParquet file (local, http(s) or s3), an s3 prefix ending with <code>/</code> or a local
     *          folder, optionally followed by <code>#typename</code> to pick one of several feature types (as the
     *          partitions of a dataset). For s3 the credentials are taken from the environment, the aws config
     *          files, IAM roles or SSO.
     * @return the open data, to be closed after use.
     * @throws IllegalArgumentException if the data doesn't exist, the feature type is missing or not given when
     *          needed, or the data is not in OGC:CRS84.
     * @throws IOException if the data can't be read.
     */
    public static HMGeoParquet open( String path ) throws IOException {
        String base = stripTypeName(path);
        String typeName = null;
        if (path.length() > base.length() + 1) {
            typeName = path.substring(base.length() + 1).trim();
            if (typeName.isEmpty()) {
                typeName = null;
            }
        }

        String lower = base.toLowerCase();
        String uri;
        if (isRemote(lower)) {
            uri = base;
        } else {
            File localFile = new File(base);
            if (!localFile.exists()) {
                throw new IllegalArgumentException("The input file does not exist: " + localFile);
            }
            // the datastore needs absolute paths, relative ones fail with "URI is not hierarchical"
            uri = localFile.getAbsolutePath();
        }

        Map<String, Object> params = new HashMap<>();
        params.put("dbtype", "geoparquet");
        params.put("uri", uri);
        // else a column named id becomes the feature id and disappears from the attributes
        params.put(JDBCDataStoreFactory.EXPOSE_PK.key, Boolean.TRUE);
        if (lower.startsWith(S3_PREFIX)) {
            // credentials from environment, aws config files, IAM roles or SSO
            params.put("use_aws_credential_chain", Boolean.TRUE);
        }

        DataStore store = DataStoreFinder.getDataStore(params);
        if (store == null) {
            throw new IOException("Could not open the GeoParquet data: " + base);
        }
        try {
            String[] typeNames = store.getTypeNames();
            if (typeName == null) {
                if (typeNames.length != 1) {
                    throw new IllegalArgumentException("The GeoParquet data contains " + typeNames.length
                            + " feature types, the one to read needs to be specified in the path after the #. Available are: "
                            + Arrays.toString(typeNames));
                }
                typeName = typeNames[0];
            } else if (!Arrays.asList(typeNames).contains(typeName)) {
                throw new IllegalArgumentException("The feature type " + typeName
                        + " does not exist in the GeoParquet data. Available are: " + Arrays.toString(typeNames));
            }

            SimpleFeatureSource fs;
            ReferencedEnvelope bounds;
            try {
                fs = store.getFeatureSource(typeName);
                bounds = fs.getBounds();
            } catch (Exception e) {
                // a PROJJSON crs written by GDAL/PROJ fails to parse in GeoTools 35.2
                throw new IllegalArgumentException(CRS84_ONLY_MESSAGE + " Reading failed with: " + e.getMessage(), e);
            }
            if (isOutsideLonLat(bounds)) {
                // a PROJJSON crs that parses is still reported as EPSG:4326 by GeoTools 35.2
                throw new IllegalArgumentException(CRS84_ONLY_MESSAGE + " The data bounds are not in lon/lat: " + bounds);
            }
            return new HMGeoParquet(path, store, fs, bounds);
        } catch (IOException | RuntimeException e) {
            store.dispose();
            throw e;
        }
    }

    /**
     * @return the path the data was opened with.
     */
    public String getPath() {
        return path;
    }

    /**
     * @return the name of the feature type read.
     */
    public String getTypeName() {
        return schema.getTypeName();
    }

    /**
     * @return the type of the features, without the covering bbox column, in OGC:CRS84.
     */
    public SimpleFeatureType getSchema() {
        return schema;
    }

    /**
     * @return the bounds of the data, from the metadata of the files where available.
     */
    public ReferencedEnvelope getBounds() {
        return bounds;
    }

    /**
     * Count features.
     *
     * <p>The count of all is read from the metadata of the files. With a filter the features are read and
     * counted: in gt-geoparquet 35.2 the counting query of the datastore fails on bbox filters, since the
     * covering bbox column is known only while reading. To tell if the features are over a number, use
     * {@link #read(Filter, int)}.</p>
     *
     * @param filter the filter, <code>null</code> for all.
     * @return the number of features.
     * @throws IOException if the data can't be read.
     */
    public int getCount( Filter filter ) throws IOException {
        if (filter == null || filter == Filter.INCLUDE) {
            int count = featureSource.getCount(Query.ALL);
            if (count >= 0) {
                return count;
            }
        }
        int count = 0;
        try (SimpleFeatureIterator iterator = read(filter).features()) {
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
     * @throws IOException if the data can't be read.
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
     * @throws IOException if the data can't be read.
     */
    public SimpleFeatureCollection read( Filter filter, int maxFeatures ) throws IOException {
        Query query = new Query(featureSource.getSchema().getTypeName(), filter != null ? filter : Filter.INCLUDE);
        if (maxFeatures >= 0) {
            query.setMaxFeatures(maxFeatures);
        }
        SimpleFeatureCollection features = featureSource.getFeatures(query);
        if (!retype) {
            return features;
        }
        // not through a Query with property names: in gt-geoparquet 35.2 the returned features
        // keep reporting the full schema while carrying only the selected attributes
        return new ReTypingFeatureCollection(features, schema);
    }

    /**
     * @param envelope an extent in lon/lat.
     * @return the filter of the features whose bbox intersects the extent, pushed down to the covering bbox
     *          column if the data has one.
     */
    public Filter bboxFilter( Envelope envelope ) {
        String geometryName = schema.getGeometryDescriptor().getLocalName();
        return FF.bbox(FF.property(geometryName), new ReferencedEnvelope(envelope, schema.getCoordinateReferenceSystem()));
    }

    @Override
    public void close() {
        store.dispose();
    }

    @Override
    public String toString() {
        return path;
    }

    private static boolean isRemote( String lowerPath ) {
        return lowerPath.startsWith(S3_PREFIX) || lowerPath.startsWith("http://") || lowerPath.startsWith("https://");
    }

    private static String stripTypeName( String path ) {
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

    private static boolean isOutsideLonLat( ReferencedEnvelope bounds ) {
        if (bounds == null || bounds.isEmpty()) {
            return false;
        }
        double tol = 1E-6;
        return bounds.getMinX() < -180 - tol || bounds.getMaxX() > 180 + tol || bounds.getMinY() < -90 - tol
                || bounds.getMaxY() > 90 + tol;
    }

    /**
     * The GeoParquet 1.1 covering bbox column is a struct (xmin, ymin, xmax, ymax) used only to filter.
     *
     * <p>It is left out of the features, named <code>bbox</code> or <code>&lt;geometry&gt;_bbox</code> by
     * the common writers (Overture, GDAL). Bbox filters still use it in the pushed down query.</p>
     */
    private static boolean isCoveringBbox( AttributeDescriptor descriptor, SimpleFeatureType schema ) {
        if (!Struct.class.isAssignableFrom(descriptor.getType().getBinding())) {
            return false;
        }
        String name = descriptor.getLocalName();
        if (name.equalsIgnoreCase("bbox")) {
            return true;
        }
        GeometryDescriptor geometryDescriptor = schema.getGeometryDescriptor();
        return geometryDescriptor != null && name.equalsIgnoreCase(geometryDescriptor.getLocalName() + "_bbox");
    }
}
