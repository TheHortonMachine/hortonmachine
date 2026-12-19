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
package org.hortonmachine.gears.io.vectorwriter;

import static org.hortonmachine.gears.io.vectorwriter.OmsVectorWriter.OMSVECTORWRITER_AUTHORCONTACTS;
import static org.hortonmachine.gears.io.vectorwriter.OmsVectorWriter.OMSVECTORWRITER_AUTHORNAMES;
import static org.hortonmachine.gears.io.vectorwriter.OmsVectorWriter.OMSVECTORWRITER_DESCRIPTION;
import static org.hortonmachine.gears.io.vectorwriter.OmsVectorWriter.OMSVECTORWRITER_DOCUMENTATION;
import static org.hortonmachine.gears.io.vectorwriter.OmsVectorWriter.OMSVECTORWRITER_KEYWORDS;
import static org.hortonmachine.gears.io.vectorwriter.OmsVectorWriter.OMSVECTORWRITER_LABEL;
import static org.hortonmachine.gears.io.vectorwriter.OmsVectorWriter.OMSVECTORWRITER_LICENSE;
import static org.hortonmachine.gears.io.vectorwriter.OmsVectorWriter.OMSVECTORWRITER_NAME;
import static org.hortonmachine.gears.io.vectorwriter.OmsVectorWriter.OMSVECTORWRITER_STATUS;
import static org.hortonmachine.gears.libs.modules.HMConstants.FEATUREWRITER;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.feature.FeatureCollection;
import org.geotools.feature.collection.DecoratingSimpleFeatureCollection;
import org.geotools.geojson.feature.FeatureJSON;
import org.geotools.geojson.geom.GeometryJSON;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.hortonmachine.dbs.compat.EDb;
import org.hortonmachine.dbs.geopackage.GeopackageCommonDb;
import org.hortonmachine.dbs.utils.SqlName;
import org.hortonmachine.gears.io.geoparquet.HMGeoParquet;
import org.hortonmachine.gears.io.shapefile.OmsShapefileFeatureWriter;
import org.hortonmachine.gears.libs.exceptions.ModelsIOException;
import org.hortonmachine.gears.libs.exceptions.ModelsIllegalargumentException;
import org.hortonmachine.gears.libs.modules.HMConstants;
import org.hortonmachine.gears.libs.modules.HMModel;
import org.hortonmachine.gears.spatialite.SpatialDbsImportUtils;
import org.hortonmachine.gears.utils.crs.CrsUtilities;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;

import oms3.annotations.Author;
import oms3.annotations.Description;
import oms3.annotations.Documentation;
import oms3.annotations.Execute;
import oms3.annotations.In;
import oms3.annotations.Keywords;
import oms3.annotations.Label;
import oms3.annotations.License;
import oms3.annotations.Name;
import oms3.annotations.Status;
import oms3.annotations.UI;

@Description(OMSVECTORWRITER_DESCRIPTION)
@Documentation(OMSVECTORWRITER_DOCUMENTATION)
@Author(name = OMSVECTORWRITER_AUTHORNAMES, contact = OMSVECTORWRITER_AUTHORCONTACTS)
@Keywords(OMSVECTORWRITER_KEYWORDS)
@Label(OMSVECTORWRITER_LABEL)
@Name(OMSVECTORWRITER_NAME)
@Status(OMSVECTORWRITER_STATUS)
@License(OMSVECTORWRITER_LICENSE)
public class OmsVectorWriter extends HMModel {

    @Description(OMSVECTORWRITER_IN_VECTOR_DESCRIPTION)
    @In
    public SimpleFeatureCollection inVector = null;

    @Description(OMSVECTORWRITER_P_TYPE_DESCRIPTION)
    @In
    // currently not used, for future compatibility
    public String pType = null;

    @Description(OMSVECTORWRITER_P_OVERWRITE_DESCRIPTION)
    @In
    public boolean doOverwrite = true;

    @Description(OMSVECTORWRITER_FILE_DESCRIPTION)
    @UI(HMConstants.FILEIN_UI_HINT_VECTOR)
    @In
    public String file = null;

    public Integer suggestedSrid;
    
    // PARAM NAMES START
    public static final String OMSVECTORWRITER_DESCRIPTION = "Vectors features writer to file module.";
    public static final String OMSVECTORWRITER_DOCUMENTATION = "";
    public static final String OMSVECTORWRITER_KEYWORDS = "IO, Shapefile, Geopackage, GeoJSON, GeoParquet, Feature, Vector, Writing";
    public static final String OMSVECTORWRITER_LABEL = FEATUREWRITER;
    public static final String OMSVECTORWRITER_NAME = "vectorwriter";
    public static final int OMSVECTORWRITER_STATUS = 40;
    public static final String OMSVECTORWRITER_LICENSE = "General Public License Version 3 (GPLv3)";
    public static final String OMSVECTORWRITER_AUTHORNAMES = "Andrea Antonello";
    public static final String OMSVECTORWRITER_AUTHORCONTACTS = "http://www.hydrologis.com";
    public static final String OMSVECTORWRITER_IN_VECTOR_DESCRIPTION = "The read feature collection.";
    public static final String OMSVECTORWRITER_P_TYPE_DESCRIPTION = "The vector type to write (Supported is: shp).";
    public static final String OMSVECTORWRITER_P_OVERWRITE_DESCRIPTION = "Flag to define if existing data should be overwritten.";
    public static final String OMSVECTORWRITER_TABLE_DESCRIPTION = "The table to write to (where applicable).";
    public static final String OMSVECTORWRITER_FILE_DESCRIPTION = "The vector file to write.";
    // PARAM NAMES STOP

    @Execute
    public void process() throws Exception {
        checkNull(file);

        File vectorFile = new File(file);
        if (inVector.size() == 0) {
            pm.message("Warning, not writing an empty vector to file: " + vectorFile.getName());
            return;
        }
        String name = vectorFile.getName();
        if (name.toLowerCase().endsWith(HMConstants.SHP) || (pType != null && pType.equals(HMConstants.SHP))) {
            if (vectorFile.exists() && !doOverwrite) {
                throw new ModelsIOException("Overwriting is disabled. First delete the data.", this);
            }
            OmsShapefileFeatureWriter.writeShapefile(vectorFile.getAbsolutePath(), inVector, pm);
        } else if (name.toLowerCase().contains("." + HMConstants.GPKG)) {
            if (!name.contains(HMConstants.DB_TABLE_PATH_SEPARATOR)) {
                throw new ModelsIllegalargumentException(
                        "The table name needs to be specified in the geopackage path after the #.", this);
            }
            String[] split = file.split(HMConstants.DB_TABLE_PATH_SEPARATOR);
            if (split.length == 1 || split[1].trim().length() == 0) {
                throw new ModelsIllegalargumentException(
                        "The geopackage contains several tables, the table neame needs to be specified in the path after the #.",
                        this);
            }
            SqlName table = SqlName.m(split[1]);
            String dbPath = split[0];

			try (GeopackageCommonDb db = (GeopackageCommonDb) EDb.GEOPACKAGE.getSpatialDb()) {
				boolean existed = db.open(dbPath);
				db.initSpatialMetadata(null);

				CoordinateReferenceSystem crs = inVector.getSchema().getCoordinateReferenceSystem();
				Integer srid = CrsUtilities.getSrid(crs);
				if (srid == null && suggestedSrid != null) {
					srid = suggestedSrid;
				}
				if (srid != null) {
					db.addCRS("EPSG", srid, crs.toWKT());
				} else {
					pm.errorMessage("Unable to find epsg code for projection.");
				}

				if (db.hasTable(table)) {
					if (!doOverwrite) {
						throw new ModelsIOException("Overwriting is disabled. First delete the data.", this);
					} else {
						pm.message("Overwriting existing table: " + table);
						try {
							db.deleteGeoTable(table);
						} catch (Exception e) {
							pm.errorMessage("Error while dropping existing table: " + e.getMessage());
						}
					}
				}

				if (!db.hasTable(table) || !existed) {
					SpatialDbsImportUtils.createTableFromSchema(db, inVector.getSchema(), table, null, false);
				}
				SpatialDbsImportUtils.importFeatureCollection(db, inVector, table, -1, false, pm);
				db.updateFeatureTableBounds(table);
			}
        } else if (name.toLowerCase().endsWith("." + HMConstants.PARQUET)) {
            if (vectorFile.exists() && !doOverwrite) {
                throw new ModelsIOException("Overwriting is disabled. First delete the data.", this);
            }
            HMGeoParquet.write(inVector, vectorFile.getAbsolutePath());
        } else if (name.toLowerCase().endsWith("geojson") || name.toLowerCase().endsWith("json")) {
            if (vectorFile.exists() && !doOverwrite) {
                throw new ModelsIOException("Overwriting is disabled. First delete the data.", this);
            }
            writeGeojson(vectorFile, inVector);
        } else {
            throw new IOException("Format is currently not supported for file: " + name);
        }
    }

    /**
     * Write a feature collection to GeoJSON.
     *
     * <p>Data in WGS84 are written as RFC 7946 GeoJSON, without crs member and
     * with 7 decimals (about 1 cm). Data in any other CRS are written in that CRS,
     * with the legacy crs member naming it (as GDAL, QGIS and the vector reader
     * understand it) and 3 decimals.
     */
    private static void writeGeojson( File vectorFile, SimpleFeatureCollection fc ) throws Exception {
        CoordinateReferenceSystem crs = fc.getSchema().getCoordinateReferenceSystem();
        Integer srid = crs != null ? CrsUtilities.getSrid(crs) : null;
        boolean isWgs84 = crs == null || (srid != null && srid == 4326);

        SimpleFeatureCollection toWrite = fc;
        if (isWgs84) {
            // the crs member is written from the bounds' crs: without it, the
            // output is standard GeoJSON
            toWrite = new DecoratingSimpleFeatureCollection(fc){
                @Override
                public ReferencedEnvelope getBounds() {
                    return new ReferencedEnvelope(delegate.getBounds(), null);
                }
            };
        }

        FeatureJSON fjson = new FeatureJSON(new GeometryJSON(isWgs84 ? 7 : 3));
        fjson.setEncodeFeatureCollectionCRS(!isWgs84);
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(vectorFile))) {
            fjson.writeFeatureCollection(toWrite, out);
        }
    }

    /**
     * Fast write access mode.
     * 
     * @param path the vector file path.
     * @param featureCollection the {@link FeatureCollection} to write.
     * @throws IOException
     */
    public static void writeVector( String path, SimpleFeatureCollection featureCollection ) throws Exception {
    	writeVector(path, featureCollection, null);
    }
    
    public static void writeVector( String path, SimpleFeatureCollection featureCollection, Integer suggestedSrid ) throws Exception {
    	OmsVectorWriter writer = new OmsVectorWriter();
    	writer.file = path;
    	writer.inVector = featureCollection;
    	writer.suggestedSrid = suggestedSrid;
    	writer.process();
    }

}
