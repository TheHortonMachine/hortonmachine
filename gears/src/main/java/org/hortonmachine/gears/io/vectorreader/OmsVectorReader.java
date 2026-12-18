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
package org.hortonmachine.gears.io.vectorreader;

import static org.hortonmachine.gears.io.vectorreader.OmsVectorReader.OMSVECTORREADER_AUTHORCONTACTS;
import static org.hortonmachine.gears.io.vectorreader.OmsVectorReader.OMSVECTORREADER_AUTHORNAMES;
import static org.hortonmachine.gears.io.vectorreader.OmsVectorReader.OMSVECTORREADER_DESCRIPTION;
import static org.hortonmachine.gears.io.vectorreader.OmsVectorReader.OMSVECTORREADER_DOCUMENTATION;
import static org.hortonmachine.gears.io.vectorreader.OmsVectorReader.OMSVECTORREADER_KEYWORDS;
import static org.hortonmachine.gears.io.vectorreader.OmsVectorReader.OMSVECTORREADER_LABEL;
import static org.hortonmachine.gears.io.vectorreader.OmsVectorReader.OMSVECTORREADER_LICENSE;
import static org.hortonmachine.gears.io.vectorreader.OmsVectorReader.OMSVECTORREADER_NAME;
import static org.hortonmachine.gears.io.vectorreader.OmsVectorReader.OMSVECTORREADER_STATUS;
import static org.hortonmachine.gears.libs.modules.HMConstants.FEATUREREADER;

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.Reader;
import java.sql.Struct;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.geotools.api.data.DataStore;
import org.geotools.api.data.DataStoreFinder;
import org.geotools.api.data.FileDataStore;
import org.geotools.api.data.FileDataStoreFinder;
import org.geotools.api.data.SimpleFeatureSource;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.api.feature.type.AttributeDescriptor;
import org.geotools.api.feature.type.GeometryDescriptor;
import org.geotools.api.filter.BinaryLogicOperator;
import org.geotools.api.filter.Filter;
import org.geotools.api.filter.Not;
import org.geotools.api.filter.expression.Expression;
import org.geotools.api.filter.expression.Literal;
import org.geotools.api.filter.spatial.BBOX;
import org.geotools.api.filter.spatial.BinarySpatialOperator;
import org.geotools.data.crs.ForceCoordinateSystemFeatureResults;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.store.ReTypingFeatureCollection;
import org.geotools.feature.simple.SimpleFeatureTypeBuilder;
import org.geotools.feature.FeatureCollection;
import org.geotools.feature.collection.FilteringSimpleFeatureCollection;
import org.geotools.geojson.feature.FeatureJSON;
import org.geotools.filter.text.cql2.CQL;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.geotools.jdbc.JDBCDataStoreFactory;
import org.hortonmachine.dbs.compat.EDb;
import org.hortonmachine.dbs.compat.GeometryColumn;
import org.hortonmachine.dbs.geopackage.GeopackageCommonDb;
import org.hortonmachine.dbs.utils.SqlName;
import org.hortonmachine.dbs.utils.TableName;
import org.hortonmachine.gears.io.properties.OmsPropertiesFeatureReader;
import org.hortonmachine.gears.io.shapefile.OmsShapefileFeatureReader;
import org.hortonmachine.gears.libs.exceptions.ModelsIllegalargumentException;
import org.hortonmachine.gears.libs.modules.HMConstants;
import org.hortonmachine.gears.libs.modules.HMModel;
import org.hortonmachine.gears.spatialite.SpatialDbsImportUtils;
import org.hortonmachine.gears.utils.crs.HMCrsRegistry;

import oms3.annotations.Author;
import oms3.annotations.Description;
import oms3.annotations.Documentation;
import oms3.annotations.Execute;
import oms3.annotations.In;
import oms3.annotations.Keywords;
import oms3.annotations.Label;
import oms3.annotations.License;
import oms3.annotations.Name;
import oms3.annotations.Out;
import oms3.annotations.Status;
import oms3.annotations.UI;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;

@Description(OMSVECTORREADER_DESCRIPTION)
@Documentation(OMSVECTORREADER_DOCUMENTATION)
@Author(name = OMSVECTORREADER_AUTHORNAMES, contact = OMSVECTORREADER_AUTHORCONTACTS)
@Keywords(OMSVECTORREADER_KEYWORDS)
@Label(OMSVECTORREADER_LABEL)
@Name(OMSVECTORREADER_NAME)
@Status(OMSVECTORREADER_STATUS)
@License(OMSVECTORREADER_LICENSE)
public class OmsVectorReader extends HMModel {

    @Description(OMSVECTORREADER_P_TYPE_DESCRIPTION)
    @In
    // currently not used, for future compatibility
    public String pType = null;

    @Description(OMSVECTORREADER_FILE_DESCRIPTION)
    @UI(HMConstants.FILEIN_UI_HINT_VECTOR)
    @In
    public String file = null;

    @Description(OMSVECTORREADER_OUT_VECTOR_DESCRIPTION)
    @Out
    public SimpleFeatureCollection outVector = null;
    
    /**
     * An optional filter to apply to the read features, where applicable.
     */
    public Filter filter;

    // PARAM NAMES START
    public static final String OMSVECTORREADER_DESCRIPTION = "Vectors features reader module.";
    public static final String OMSVECTORREADER_DOCUMENTATION = "";
    public static final String OMSVECTORREADER_KEYWORDS = "IO, Shapefile, GeoPackage, GeoParquet, Feature, Vector, Reading";
    public static final String OMSVECTORREADER_LABEL = FEATUREREADER;
    public static final String OMSVECTORREADER_NAME = "vectorreader";
    public static final int OMSVECTORREADER_STATUS = 40;
    public static final String OMSVECTORREADER_LICENSE = "General Public License Version 3 (GPLv3)";
    public static final String OMSVECTORREADER_AUTHORNAMES = "Andrea Antonello";
    public static final String OMSVECTORREADER_AUTHORCONTACTS = "http://www.hydrologis.com";
    public static final String OMSVECTORREADER_P_TYPE_DESCRIPTION = "The vector type to read (Supported is: shp, properties).";
    public static final String OMSVECTORREADER_FILE_DESCRIPTION = "The vector file to read (shp, gpkg[#table], geojson, properties, GeoParquet file, folder, http(s) or s3 uri[#type]).";
    public static final String OMSVECTORREADER_TABLE_DESCRIPTION = "The table name (where applicable).";
    public static final String OMSVECTORREADER_OUT_VECTOR_DESCRIPTION = "The read feature collection.";
    // PARAM NAMES STOP

    @Execute
    public void process() throws Exception {
        if (!concatOr(outVector == null, doReset)) {
            return;
        }

        checkNull(file);

        if (isGeoParquet(file)) {
            outVector = readGeoParquet();
            return;
        }

        File vectorFile = new File(file);
        String name = vectorFile.getName();
        if (name.toLowerCase().endsWith(HMConstants.SHP)) {
        	checkExistence(vectorFile);
            OmsShapefileFeatureReader reader = new OmsShapefileFeatureReader();
            reader.file = vectorFile.getAbsolutePath();
            reader.pm = pm;
            reader.readFeatureCollection();
            outVector = reader.geodata;
            if (outVector.getSchema().getCoordinateReferenceSystem() == null) {
                pm.errorMessage("The coordinate reference system could not be defined for: " + reader.file);
            }
        } else if (name.toLowerCase().contains("." + HMConstants.GPKG)) {
            SqlName spatialTable = null;
            String dbPath = null;
            if (!name.contains(HMConstants.DB_TABLE_PATH_SEPARATOR)) {
            	checkExistence(vectorFile);
                try (GeopackageCommonDb db = (GeopackageCommonDb) EDb.GEOPACKAGE.getSpatialDb()) {
                    db.open(vectorFile.getAbsolutePath());
                    db.initSpatialMetadata(null);
                    List<TableName> tables = db.getTables();
                    for( TableName t : tables ) {
                        GeometryColumn gc = db.getGeometryColumnsForTable(t.toSqlName());
                        if (gc != null) {
                            if (spatialTable != null) {
                                throw new ModelsIllegalargumentException(
                                        "The geopackage contains several tables, the table name needs to be specified in the path after the #.",
                                        this);
                            }
                            spatialTable = t.toSqlName();
                            dbPath = vectorFile.getAbsolutePath();
                        }
                    }
                    if (spatialTable == null) {
                        throw new ModelsIllegalargumentException(
                                "The table name needs to be specified in the geopackage path after the #.", this);
                    }
                }
            } else {
                String[] split = file.split(HMConstants.DB_TABLE_PATH_SEPARATOR);
                if (split.length == 1 || split[1].trim().length() == 0) {
                    throw new ModelsIllegalargumentException(
                            "The geopackage contains several tables, the table neame needs to be specified in the path after the #.",
                            this);
                }
                spatialTable = SqlName.m(split[1]);
                dbPath = split[0];
                checkExistence(new File(dbPath));
            }
            try (GeopackageCommonDb db = (GeopackageCommonDb) EDb.GEOPACKAGE.getSpatialDb()) {
                db.open(dbPath);
                db.initSpatialMetadata(null);
                if (filter != null) {
                    Envelope spatialEnvelope = extractSpatialEnvelope(filter);
                    if (spatialEnvelope != null) {
                        SimpleFeatureCollection prefiltered = SpatialDbsImportUtils.tableToFeatureFCollection(db, spatialTable, -1,
                                -1, spatialEnvelope, null);
                        outVector = new FilteringSimpleFeatureCollection(prefiltered, filter);
                    } else {
                        String whereStr = CQL.toCQL(filter);
                        outVector = SpatialDbsImportUtils.tableToFeatureFCollection(db, spatialTable, -1, -1, whereStr);
                    }
                } else {
                    outVector = SpatialDbsImportUtils.tableToFeatureFCollection(db, spatialTable, -1, -1, null);
                }
            }
        } else if (name.toLowerCase().endsWith("properties")) {
        	checkExistence(vectorFile);
            outVector = OmsPropertiesFeatureReader.readPropertiesfile(vectorFile.getAbsolutePath());
        } else if (name.toLowerCase().endsWith("geojson") || name.toLowerCase().endsWith("json")) {
        	checkExistence(vectorFile);
        	FeatureJSON fjson = new FeatureJSON();
        	try (Reader r = new FileReader(vectorFile)) {
        	    outVector = (SimpleFeatureCollection) fjson.readFeatureCollection(r);
        	}
        	if (outVector.getSchema().getCoordinateReferenceSystem() == null) {
        	    // without a crs member, the coordinates are longitude and latitude in WGS84 (RFC 7946)
        	    outVector = new ForceCoordinateSystemFeatureResults(outVector, HMCrsRegistry.INSTANCE.getCrs("EPSG:4326", true));
        	}
        } else {
        	Map<String, Object> params = new HashMap<>();
        	// check geopackage with table name
        	String typeName = null;
        	if (name.toLowerCase().contains("." + HMConstants.GPKG) && name.toLowerCase().contains(HMConstants.DB_TABLE_PATH_SEPARATOR)) {
        		String[] split = file.split(HMConstants.DB_TABLE_PATH_SEPARATOR);
        		checkExistence(new File(split[0]));
				params.put("dbtype", "geopkg");
				params.put("database", split[0]);
				if (split.length > 1 && split[1].trim().length() != 0) {
					typeName = split[1];
				}
        	} else {
        		checkExistence(vectorFile);
        		params.put("url", vectorFile.toURI().toURL());
        	}
        	
        	DataStore store = DataStoreFinder.getDataStore(params);
        	if (store== null)
        		throw new IOException("Format is currently not supported for file: " + name);
        	SimpleFeatureSource fs = store.getFeatureSource(typeName!=null? typeName : store.getTypeNames()[0]);
        	if (filter != null) {
				outVector = fs.getFeatures(filter);
			} else {
				outVector = fs.getFeatures();
			}
        }
    }

	private void checkExistence(File vectorFile) {
		if (!vectorFile.exists()) {
			throw new ModelsIllegalargumentException("The input file does not exist: " + vectorFile, this);
		}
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

    private static final String S3_PREFIX = "s3://";
    private static final int MAX_PARQUET_SEARCH_DEPTH = 4;
    /**
     * GeoTools 35.2 reads the CRS right only if the geo metadata has none, which means OGC:CRS84.
     */
    private static final String GEOPARQUET_CRS84_ONLY = "Only GeoParquet data in lon/lat WGS84 (OGC:CRS84) is supported "
            + "for now, a projected CRS can't be read. Create the file for example with: "
            + "ogr2ogr -f Parquet -t_srs OGC:CRS84 -lco SORT_BY_BBOX=YES -lco WRITE_COVERING_BBOX=YES out.parquet in.gpkg.";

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

    /**
     * Read GeoParquet through the GeoTools geoparquet datastore (DuckDB based, read-only).
     *
     * <p>The returned collection is lazy: filters, and in particular bbox filters on files that
     * have a covering bbox column, are pushed down to DuckDB.</p>
     */
    private SimpleFeatureCollection readGeoParquet() throws Exception {
        String base = stripTypeName(file);
        String typeName = null;
        if (file.length() > base.length() + 1) {
            typeName = file.substring(base.length() + 1).trim();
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
            checkExistence(localFile);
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
        String[] typeNames = store.getTypeNames();
        if (typeName == null) {
            if (typeNames.length != 1) {
                store.dispose();
                throw new ModelsIllegalargumentException("The GeoParquet data contains " + typeNames.length
                        + " feature types, the one to read needs to be specified in the path after the #. Available are: "
                        + Arrays.toString(typeNames), this);
            }
            typeName = typeNames[0];
        } else if (!Arrays.asList(typeNames).contains(typeName)) {
            store.dispose();
            throw new ModelsIllegalargumentException("The feature type " + typeName
                    + " does not exist in the GeoParquet data. Available are: " + Arrays.toString(typeNames), this);
        }

        SimpleFeatureSource fs;
        ReferencedEnvelope bounds;
        try {
            fs = store.getFeatureSource(typeName);
            bounds = fs.getBounds();
        } catch (Exception e) {
            // a PROJJSON crs written by GDAL/PROJ fails to parse in GeoTools 35.2
            store.dispose();
            throw new ModelsIllegalargumentException(GEOPARQUET_CRS84_ONLY + " Reading failed with: " + e.getMessage(),
                    this);
        }
        if (isOutsideLonLat(bounds)) {
            // a PROJJSON crs that parses is still reported as EPSG:4326 by GeoTools 35.2
            store.dispose();
            throw new ModelsIllegalargumentException(
                    GEOPARQUET_CRS84_ONLY + " The data bounds are not in lon/lat: " + bounds, this);
        }
        SimpleFeatureCollection features = filter != null ? fs.getFeatures(filter) : fs.getFeatures();

        SimpleFeatureType schema = fs.getSchema();
        List<String> properties = new ArrayList<>();
        for( AttributeDescriptor descriptor : schema.getAttributeDescriptors() ) {
            if (!isCoveringBbox(descriptor, schema)) {
                properties.add(descriptor.getLocalName());
            }
        }
        if (properties.size() == schema.getAttributeCount()) {
            return features;
        }
        // not through a Query with property names: in gt-geoparquet 35.2 the returned features
        // keep reporting the full schema while carrying only the selected attributes
        SimpleFeatureType retyped = SimpleFeatureTypeBuilder.retype(schema, properties);
        return new ReTypingFeatureCollection(features, retyped);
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

    /**
     * Fast read access mode. 
     * 
     * @param path the vector file path.
     * @return the read {@link FeatureCollection}.
     * @throws IOException
     */
    public static SimpleFeatureCollection readVector( String path ) throws Exception {
        SimpleFeatureCollection fc = getFC(path, null);
        return fc;
    }
    
    public  static SimpleFeatureCollection readVector( String path, Filter filter ) throws Exception {
    	return getFC(path, filter);
    }

    private static SimpleFeatureCollection getFC( String path, Filter filter  ) throws Exception {
        OmsVectorReader reader = new OmsVectorReader();
        reader.file = path;
        reader.filter = filter;
        reader.process();
        SimpleFeatureCollection fc = reader.outVector;
        return fc;
    }

    public static ReferencedEnvelope readEnvelope( String filePath ) throws Exception {
        File shapeFile = new File(filePath);
        FileDataStore store = FileDataStoreFinder.getDataStore(shapeFile);
        SimpleFeatureSource featureSource = store.getFeatureSource();
        return featureSource.getBounds();
    }

    private static Envelope extractSpatialEnvelope( Filter filter ) {
        if (filter == null || filter == Filter.INCLUDE || filter == Filter.EXCLUDE) {
            return null;
        }
        if (filter instanceof BBOX bbox) {
            var bounds = bbox.getBounds();
            if (bounds != null) {
                return new Envelope(bounds.getMinX(), bounds.getMaxX(), bounds.getMinY(), bounds.getMaxY());
            }
            return null;
        }
        if (filter instanceof BinarySpatialOperator spatialOperator) {
            Geometry geometry = extractLiteralGeometry(spatialOperator.getExpression1());
            if (geometry == null) {
                geometry = extractLiteralGeometry(spatialOperator.getExpression2());
            }
            if (geometry != null && !geometry.isEmpty()) {
                return geometry.getEnvelopeInternal();
            }
            return null;
        }
        if (filter instanceof BinaryLogicOperator logicOperator) {
            Envelope merged = null;
            for( Filter child : logicOperator.getChildren() ) {
                Envelope childEnvelope = extractSpatialEnvelope(child);
                if (childEnvelope != null) {
                    if (merged == null) {
                        merged = new Envelope(childEnvelope);
                    } else {
                        merged.expandToInclude(childEnvelope);
                    }
                }
            }
            return merged;
        }
        if (filter instanceof Not) {
            return null;
        }
        return null;
    }

    private static Geometry extractLiteralGeometry( Expression expression ) {
        if (!(expression instanceof Literal)) {
            return null;
        }
        Object value = expression.evaluate(null);
        if (value instanceof Geometry) {
            return (Geometry) value;
        }
        return expression.evaluate(null, Geometry.class);
    }

}
