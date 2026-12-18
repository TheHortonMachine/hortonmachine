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
package org.hortonmachine.gears.modules.r.scanline;

import static org.hortonmachine.gears.libs.modules.HMConstants.RASTERPROCESSING;
import static org.hortonmachine.gears.libs.modules.HMConstants.doubleNovalue;
import static org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer.OMSSCANLINERASTERIZER_AUTHORCONTACTS;
import static org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer.OMSSCANLINERASTERIZER_AUTHORNAMES;
import static org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer.OMSSCANLINERASTERIZER_DESCRIPTION;
import static org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer.OMSSCANLINERASTERIZER_DOCUMENTATION;
import static org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer.OMSSCANLINERASTERIZER_KEYWORDS;
import static org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer.OMSSCANLINERASTERIZER_LABEL;
import static org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer.OMSSCANLINERASTERIZER_LICENSE;
import static org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer.OMSSCANLINERASTERIZER_NAME;
import static org.hortonmachine.gears.modules.r.scanline.OmsScanLineRasterizer.OMSSCANLINERASTERIZER_STATUS;

import java.text.MessageFormat;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.api.feature.type.GeometryDescriptor;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.coverage.grid.GridCoverage2D;
import org.geotools.coverage.grid.InvalidGridGeometryException;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.feature.FeatureIterator;
import org.hortonmachine.gears.libs.exceptions.ModelsIOException;
import org.hortonmachine.gears.libs.exceptions.ModelsIllegalargumentException;
import org.hortonmachine.gears.libs.exceptions.ModelsRuntimeException;
import org.hortonmachine.gears.libs.modules.HMConstants;
import org.hortonmachine.gears.libs.modules.HMModel;
import org.hortonmachine.gears.libs.modules.HMRaster;
import org.hortonmachine.gears.libs.monitor.IHMProgressMonitor;
import org.hortonmachine.gears.utils.RegionMap;
import org.hortonmachine.gears.utils.crs.HMCrsRegistry;
import org.hortonmachine.gears.utils.features.FeatureUtilities;
import org.hortonmachine.gears.utils.geometry.EGeometryType;
import org.hortonmachine.gears.utils.geometry.GeometryUtilities;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.operation.union.CascadedPolygonUnion;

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

@Description(OMSSCANLINERASTERIZER_DESCRIPTION)
@Documentation(OMSSCANLINERASTERIZER_DOCUMENTATION)
@Author(name = OMSSCANLINERASTERIZER_AUTHORNAMES, contact = OMSSCANLINERASTERIZER_AUTHORCONTACTS)
@Keywords(OMSSCANLINERASTERIZER_KEYWORDS)
@Label(OMSSCANLINERASTERIZER_LABEL)
@Name(OMSSCANLINERASTERIZER_NAME)
@Status(OMSSCANLINERASTERIZER_STATUS)
@License(OMSSCANLINERASTERIZER_LICENSE)
public class OmsScanLineRasterizer extends HMModel {

	@Description(OMSSCANLINERASTERIZER_IN_VECTOR_DESCRIPTION)
	@In
	public SimpleFeatureCollection inVector = null;

	@Description(OMSSCANLINERASTERIZER_P_VALUE_DESCRIPTION)
	@In
	public Double pValue = null;

	@Description(OMSSCANLINERASTERIZER_F_CAT_DESCRIPTION)
	@In
	public String fCat = null;

	@Description(OMSSCANLINERASTERIZER_P_NORTH_DESCRIPTION)
	@UI(HMConstants.PROCESS_NORTH_UI_HINT)
	@In
	public Double pNorth = null;

	@Description(OMSSCANLINERASTERIZER_P_SOUTH_DESCRIPTION)
	@UI(HMConstants.PROCESS_SOUTH_UI_HINT)
	@In
	public Double pSouth = null;

	@Description(OMSSCANLINERASTERIZER_P_WEST_DESCRIPTION)
	@UI(HMConstants.PROCESS_WEST_UI_HINT)
	@In
	public Double pWest = null;

	@Description(OMSSCANLINERASTERIZER_P_EAST_DESCRIPTION)
	@UI(HMConstants.PROCESS_EAST_UI_HINT)
	@In
	public Double pEast = null;

	@Description(OMSSCANLINERASTERIZER_P_ROWS_DESCRIPTION)
	@UI(HMConstants.PROCESS_ROWS_UI_HINT)
	@In
	public Integer pRows = null;

	@Description(OMSSCANLINERASTERIZER_P_COLS_DESCRIPTION)
	@UI(HMConstants.PROCESS_COLS_UI_HINT)
	@In
	public Integer pCols = null;

	@Description(OMSSCANLINERASTERIZER_P_USEPIP_DESCRIPTION)
	@In
	public Boolean pUsePointInPolygon = false;

	@Description(OMSSCANLINERASTERIZER_IN_RASTER_DESCRIPTION)
	@In
	public GridCoverage2D inRaster;

	@Description(OMSSCANLINERASTERIZER_P_OUTPUT_TYPE_DESCRIPTION)
	@UI("combo:" + TYPE_DOUBLE + "," + TYPE_INT + "," + TYPE_SHORT + "," + TYPE_BYTE)
	@In
	public String pOutputType = TYPE_DOUBLE;

	@Description(OMSSCANLINERASTERIZER_OUT_RASTER_DESCRIPTION)
	@Out
	public GridCoverage2D outRaster;

	// PARAMS DESCR START
	public static final String OMSSCANLINERASTERIZER_DESCRIPTION = "Converts polygons to a raster: the cells whose center is inside a polygon get a value, the others are novalue. The value is a constant, the one of a field of the polygon, or the one of a raster, which so gets cut by the polygons.";
	public static final String OMSSCANLINERASTERIZER_DOCUMENTATION = """
			The polygons are intersected with a line through the centers of each row of cells, the scanline, and the cells between the intersections are filled. The grid is given by its bounds and number of rows and columns, or taken from a raster, which must have the CRS of the polygons.

			The value of the cells is the constant value if given, else the value of the field of each polygon. With a raster and neither of them, the cells take the values of the raster: the result is the raster cut with the polygons.

			Only polygons are supported. Where they overlap, the cells take the value of one of them. If the scanline fails on complex geometries, the point in polygon mode checks the center of each cell against the union of the polygons instead: it is slower, needs a raster for the grid, and uses only the constant value.
			""";
	public static final String OMSSCANLINERASTERIZER_KEYWORDS = "Raster, Vector, Rasterize";
	public static final String OMSSCANLINERASTERIZER_LABEL = RASTERPROCESSING;
	public static final String OMSSCANLINERASTERIZER_NAME = "rscanline";
	public static final int OMSSCANLINERASTERIZER_STATUS = 40;
	public static final String OMSSCANLINERASTERIZER_LICENSE = "General Public License Version 3 (GPLv3)";
	public static final String OMSSCANLINERASTERIZER_AUTHORNAMES = "Andrea Antonello";
	public static final String OMSSCANLINERASTERIZER_AUTHORCONTACTS = "http://www.hydrologis.com";
	public static final String OMSSCANLINERASTERIZER_IN_VECTOR_DESCRIPTION = "The polygons to rasterize.";
	public static final String OMSSCANLINERASTERIZER_P_VALUE_DESCRIPTION = "The constant value of the cells inside the polygons. If given, it is used instead of the field.";
	public static final String OMSSCANLINERASTERIZER_F_CAT_DESCRIPTION = "The numeric field of the polygons with the value of their cells.";
	public static final String OMSSCANLINERASTERIZER_P_NORTH_DESCRIPTION = "The north bound of the region to consider";
	public static final String OMSSCANLINERASTERIZER_P_SOUTH_DESCRIPTION = "The south bound of the region to consider";
	public static final String OMSSCANLINERASTERIZER_P_WEST_DESCRIPTION = "The west bound of the region to consider";
	public static final String OMSSCANLINERASTERIZER_P_EAST_DESCRIPTION = "The east bound of the region to consider";
	public static final String OMSSCANLINERASTERIZER_P_ROWS_DESCRIPTION = "The rows of the region to consider";
	public static final String OMSSCANLINERASTERIZER_P_COLS_DESCRIPTION = "The cols of the region to consider";
	public static final String OMSSCANLINERASTERIZER_P_MAX_THREADS_DESCRIPTION = "Max threads to use (default 4)";

	public static final String OMSSCANLINERASTERIZER_P_USEPIP_DESCRIPTION = "If true, the slower point in polygon mode is used, for the geometries where the scanline fails. It needs the raster and the constant value.";
	public static final String OMSSCANLINERASTERIZER_IN_RASTER_DESCRIPTION = "An optional raster that gives the grid, instead of bounds, rows and columns; without value and field, also the values of the cells.";
	public static final String OMSSCANLINERASTERIZER_P_OUTPUT_TYPE_DESCRIPTION = "The data type of the output raster: double (default), int, short or byte. Values are truncated to the type. The novalue is -9999, but 255 for byte.";
	public static final String OMSSCANLINERASTERIZER_OUT_RASTER_DESCRIPTION = "The rasterized polygons.";
	// PARAMS DESCR END

	public static final String TYPE_DOUBLE = "double";
	public static final String TYPE_INT = "int";
	public static final String TYPE_SHORT = "short";
	public static final String TYPE_BYTE = "byte";

//    private WritableRaster outWR;
//    private int height;
//    private int width;
//    private RegionMap paramsMap;
//    private double xRes;

	private GeometryFactory gf = GeometryUtilities.gf();
	private HMRaster inRasterHMR = null;

	@Execute
	public void process() throws Exception {
		checkNull(inVector);
		if (pValue == null && fCat == null && inRaster == null) {
			throw new ModelsIllegalargumentException("One of pValue, fCat or inRaster have to be defined.", this, pm);
		}
		if (pNorth == null || pSouth == null || pWest == null || pEast == null || pRows == null || pCols == null) {
			if (inRaster == null) {
				throw new ModelsIllegalargumentException(
						"It is necessary to supply all the information about the processing region. Did you set the boundaries and rows/cols?",
						this, pm);
			}
		}

		SimpleFeatureType schema = inVector.getSchema();
		CoordinateReferenceSystem vectorCrs = schema.getCoordinateReferenceSystem();

		RegionMap regionMap;
		if (inRaster != null) {
			inRasterHMR = HMRaster.fromGridCoverage(inRaster);
			regionMap = inRasterHMR.getRegionMap();
			pNorth = regionMap.getNorth();
			pSouth = regionMap.getSouth();
			pWest = regionMap.getWest();
			pEast = regionMap.getEast();
			pRows = regionMap.getRows();
			pCols = regionMap.getCols();
			CoordinateReferenceSystem rasterCrs = inRasterHMR.getCrs();
			if (!HMCrsRegistry.crsEquals(rasterCrs, vectorCrs)) {
				throw new ModelsIllegalargumentException("The CRS of the input raster and the vector are not the same.",
						this, pm);
			}
		} else {
			regionMap = RegionMap.fromBoundsAndGrid(pWest, pEast, pSouth, pNorth, pCols, pRows);
		}

//        GridGeometry2D pGrid;
//        if (inRaster != null) {
//            pGrid = inRaster.getGridGeometry();
//        } else {
//            pGrid = gridGeometryFromRegionValues(pNorth, pSouth, pEast, pWest, pCols, pRows, crs);
//        }
//        if (outWR == null) {
//            paramsMap = gridGeometry2RegionParamsMap(pGrid);
//            height = paramsMap.getRows();
//            width = paramsMap.getCols();
//            xRes = paramsMap.getXres();
//
//            outWR = CoverageUtilities.createWritableRaster(width, height, null, null, doubleNovalue);
//        }
		var builder = new HMRaster.HMRasterWritableBuilder().setName("rasterized").setRegion(regionMap)
				.setCrs(vectorCrs);
		String outputType = pOutputType == null ? TYPE_DOUBLE : pOutputType.trim().toLowerCase();
		switch (outputType) {
		case TYPE_DOUBLE:
			builder.setNoValue(doubleNovalue);
			break;
		case TYPE_INT:
			builder.setDoInteger(true).setNoValue(doubleNovalue);
			break;
		case TYPE_SHORT:
			builder.setDoShort(true).setNoValue(doubleNovalue);
			break;
		case TYPE_BYTE:
			// -9999 does not fit a byte: the default byte novalue is used
			builder.setDoByte(true);
			break;
		default:
			throw new ModelsIllegalargumentException("Unknown output type: " + pOutputType, this, pm);
		}
		try (var outRasterHMR = builder.build()) {

			GeometryDescriptor geometryDescriptor = schema.getGeometryDescriptor();
			if (EGeometryType.isPoint(geometryDescriptor)) {
				throw new ModelsRuntimeException("Not implemented yet for points", this.getClass().getSimpleName());
			} else if (EGeometryType.isLine(geometryDescriptor)) {
				throw new ModelsRuntimeException("Not implemented yet for lines", this.getClass().getSimpleName());
			} else if (EGeometryType.isPolygon(geometryDescriptor)) {

				if (pUsePointInPolygon) {
					if (inRaster == null) {
						throw new ModelsIllegalargumentException(
								"The point in polygon mode needs an input raster to work on.", this);
					}
					// the polygons are merged, so the value can't come from their field
					if (pValue == null) {
						throw new ModelsIllegalargumentException("The point in polygon mode needs the value pValue.",
								this);
					}
					pm.beginTask("Prepare input data...", IHMProgressMonitor.UNKNOWN);
					List<Geometry> allGeoms = FeatureUtilities.featureCollectionToGeometriesList(inVector, false, null);
					Geometry allGeomsUnion = CascadedPolygonUnion.union(allGeoms);
					PreparedGeometry preparedGeometry = PreparedGeometryFactory.prepare(allGeomsUnion);
					pm.done();

					double value = pValue;
					pm.beginTask("Rasterizing...", pRows);
					for (int row = 0; row < pRows; row++) {
						for (int col = 0; col < pCols; col++) {
							Coordinate coord = outRasterHMR.getWorld(col, row);
							if (preparedGeometry.intersects(gf.createPoint(coord))) {
								outRasterHMR.setValue(col, row, value);
							}
						}
						pm.worked(1);
					}
					pm.done();
				} else {
					rasterizepolygon(outRasterHMR);
				}
			} else {
				throw new ModelsIllegalargumentException("Couldn't recognize the geometry type of the file.",
						this.getClass().getSimpleName(), pm);
			}

			outRaster = outRasterHMR.buildCoverage();
//			outRaster = CoverageUtilities.buildCoverage("rasterized", outWR, paramsMap,
//					inVector.getSchema().getCoordinateReferenceSystem());
		}

	}

	private void rasterizepolygon(final HMRaster outRasterHMR) throws InvalidGridGeometryException, TransformException {

		int size = inVector.size();
		pm.beginTask("Rasterizing features...", size);
		FeatureIterator<SimpleFeature> featureIterator = inVector.features();

		ExecutorService fixedThreadPool = Executors.newFixedThreadPool(getDefaultThreadsNum());
		double xRes = outRasterHMR.getXRes();
		double yRes = outRasterHMR.getYRes();
		double north = outRasterHMR.getRegionMap().getNorth();
		int rows = outRasterHMR.getRows();
		int cols = outRasterHMR.getCols();
		while (featureIterator.hasNext()) {
			final SimpleFeature feature = featureIterator.next();

			// extract the value to put into the raster.
			// with a raster and no field, the cells take the values of the raster
			double tmpValue = doubleNovalue;
			if (pValue != null) {
				tmpValue = pValue;
			} else if (fCat != null) {
				tmpValue = ((Number) feature.getAttribute(fCat)).doubleValue();
			}
			final double value = tmpValue;
			// tolerance in cells for the centers lying on the border of a polygon
			final double centerTolerance = 1E-9;

			Runnable runner = new Runnable() {
				public void run() {
					try {
						Geometry geometry = (Geometry) feature.getDefaultGeometry();
						int numGeometries = geometry.getNumGeometries();
						for (int i = 0; i < numGeometries; i++) {
							final Geometry geometryN = geometry.getGeometryN(i);
							// PreparedGeometry preparedGeometryN =
							// PreparedGeometryFactory.prepare(geometryN);
							/*
							 * only the rows whose center line can cross the polygon: the center of
							 * the row r is at north - (r + 0.5) * yRes. One row more on each side
							 * keeps the centers on the border of the envelope.
							 */
							Envelope envelope = geometryN.getEnvelopeInternal();
							int fromRow = Math.max(0, (int) Math.floor((north - envelope.getMaxY()) / yRes - 0.5) - 1);
							int toRow = Math.min(rows - 1, (int) Math.ceil((north - envelope.getMinY()) / yRes - 0.5) + 1);
							for (int r = fromRow; r <= toRow; r++) {
								// do scan line to fill the polygon
								Coordinate west = outRasterHMR.getWorld(0, r);
								Coordinate east = outRasterHMR.getWorld(cols - 1, r);
//								double[] westPos = outRasterHMR.gridToWorld(new GridCoordinates2D(0, r))
//										.getCoordinate();
//								double[] eastPos = outRasterHMR.gridToWorld(new GridCoordinates2D(width - 1, r))
//										.getCoordinate();
//								Coordinate west = new Coordinate(westPos[0], westPos[1]);
//								Coordinate east = new Coordinate(eastPos[0], eastPos[1]);
								LineString line = gf.createLineString(new Coordinate[] { west, east });
								if (geometryN.intersects(line)) {
									Geometry internalLines = geometryN.intersection(line);
									int lineNums = internalLines.getNumGeometries();
									for (int l = 0; l < lineNums; l++) {
										Coordinate[] coords = internalLines.getGeometryN(l).getCoordinates();
										if (coords.length == 2) {
											for (int j = 0; j < coords.length; j = j + 2) {
												double startX = Math.min(coords[j].x, coords[j + 1].x);
												double endX = Math.max(coords[j].x, coords[j + 1].x);

												/*
												 * the cells whose center is inside the part of the scanline
												 * inside the polygon have to be filled: the center of the
												 * cell k is at west.x + k * xRes
												 */
												int startCol = (int) Math.ceil((startX - west.x) / xRes - centerTolerance);
												int endCol = (int) Math.floor((endX - west.x) / xRes + centerTolerance);
												startCol = Math.max(startCol, 0);
												endCol = Math.min(endCol, cols - 1);
												for (int k = startCol; k <= endCol; k++) {
													if (inRasterHMR != null && fCat == null) {
														double v = inRasterHMR.getValue(k, r);
														outRasterHMR.setValue(k, r, v);
													} else {
														outRasterHMR.setValue(k, r, value);
													}
												}
											}
										} else {
											if (coords.length == 1) {
												pm.errorMessage(MessageFormat.format("Found a cusp in: {0}/{1}",
														coords[0].x, coords[0].y));
											} else {
												throw new ModelsIOException(MessageFormat.format(
														"Found intersection with more than 2 points in: {0}/{1}",
														coords[0].x, coords[0].y), this);
											}
										}
									}

								}
							}
						}

						pm.worked(1);
					} catch (Exception e) {
						pm.errorMessage(e.getLocalizedMessage());
						e.printStackTrace();
					}
				}
			};
			fixedThreadPool.execute(runner);
		}

		try {
			fixedThreadPool.shutdown();
			fixedThreadPool.awaitTermination(30, TimeUnit.DAYS);
			fixedThreadPool.shutdownNow();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		pm.done();
		featureIterator.close();
	}
}
