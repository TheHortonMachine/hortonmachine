/*
 * This file is part of HortonMachine (http://www.hortonmachine.org)
 * (C) G-ANT - www.g-ant.eu 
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

import java.io.File;

import org.eclipse.imagen.Interpolation;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.crs.GeographicCRS;
import org.geotools.api.referencing.crs.ProjectedCRS;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.coverage.grid.GridCoverage2D;
import org.geotools.coverage.grid.GridGeometry2D;
import org.geotools.coverage.processing.Operations;
import org.geotools.data.crs.ForceCoordinateSystemFeatureResults;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.geometry.jts.JTS;
import org.geotools.referencing.CRS;
import org.geotools.referencing.operation.projection.ProjectionException;
import org.hortonmachine.gears.io.vectorreader.OmsVectorReader;
import org.hortonmachine.gears.libs.modules.HMRaster;
import org.hortonmachine.gears.utils.features.ConcurrentReprojectingFeatureCollection;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;

/**
 * Utility class for transforming geometries, features, and rasters between different
 * coordinate reference systems (CRS).
 */
public class HMCrsTransformer {
	private static final double SAFE_MAX_LAT = 89.9999;
	private static final double SAFE_MAX_LON = 179.9999;
	private static final Geometry SAFE_GEOGRAPHIC_EXTENT = new GeometryFactory().toGeometry(
	        new Envelope(-SAFE_MAX_LON, SAFE_MAX_LON, -SAFE_MAX_LAT, SAFE_MAX_LAT));
	
	private CoordinateReferenceSystem fromCrs;
	private CoordinateReferenceSystem toCrs;
	private boolean acceptLenientDatumShift = true;
	private MathTransform mathTransform;

	/**
	 * Creates a new HMCrsTransformer for transforming between the specified source and target CRS.
	 * 
	 * @param fromCrs
	 * @param toCrs
	 */
	public HMCrsTransformer(CoordinateReferenceSystem fromCrs, CoordinateReferenceSystem toCrs) {
		this.fromCrs = fromCrs;
		this.toCrs = toCrs;
	}
	
	/**
	 * Creates a new HMCrsTransformer for transforming between the specified source 
	 * and target CRS, with options for longitude-first axis order. 
	 * 
	 * @param fromEpsgCode
	 * @param toEpsgCode
	 * @param fromLongitudeFirst setting to true will attempt to retrieve the source CRS 
	 * 			with longitude-first axis order.
	 * @param toLongitudeFirst setting to true will attempt to retrieve the target CRS 
	 * 			with longitude-first axis order.
	 * @throws Exception
	 */
	public HMCrsTransformer(String fromEpsgCode, String toEpsgCode, boolean fromLongitudeFirst, boolean toLongitudeFirst) throws Exception {
		this.fromCrs = HMCrsRegistry.INSTANCE.getCrs(fromEpsgCode, fromLongitudeFirst);
		this.toCrs = HMCrsRegistry.INSTANCE.getCrs(toEpsgCode, toLongitudeFirst);
	}

	/**
	 * Creates a new HMCrsTransformer for transforming between the specified source and target CRS.
	 * The CRSs are retrieved with the longitude (easting) first, the axis order HortonMachine works
	 * with, as {@link HMCrsRegistry#getCrs(String)}.
	 *
	 * @param fromEpsgCode
	 * @param toEpsgCode
	 * @throws Exception
	 */
	public HMCrsTransformer(String fromEpsgCode, String toEpsgCode) throws Exception {
		this(fromEpsgCode, toEpsgCode, true, true);
	}
	
	/**
	 * Sets whether to accept lenient datum shifts during transformation.
	 * 
	 * @param acceptLenientDatumShift
	 */
	public void setAcceptLenientDatumShift(boolean acceptLenientDatumShift) {
		this.acceptLenientDatumShift = acceptLenientDatumShift;
	}
	
	/**
	 * Initializes the math transform if it has not been initialized yet.
	 * 
	 * @throws Exception
	 */
	private void init() throws Exception {
		if (mathTransform == null) {
			mathTransform = CRS.findMathTransform(fromCrs, toCrs, acceptLenientDatumShift);
		}
	}
	
	/**
	 * Returns the MathTransform object for transforming between the source and target CRS.
	 * 
	 * @return
	 * @throws Exception
	 */
	public MathTransform getMathTransform() throws Exception {
		init();
		return mathTransform;
	}
	
	public Geometry transform(Geometry geometry) throws Exception {
	    init();
	    try {
	        return JTS.transform(geometry, mathTransform);
	    } catch (ProjectionException e) {
	        if (!(fromCrs instanceof GeographicCRS) || !(toCrs instanceof ProjectedCRS)) {
	            throw e; // not a pole/antimeridian issue, rethrow
	        }
	        Geometry clipped = geometry.intersection(SAFE_GEOGRAPHIC_EXTENT);
	        if (clipped.isEmpty()) {
	            throw e; // geometry was entirely outside safe extent, rethrow original
	        }
	        return JTS.transform(clipped, mathTransform);
	    }
	}

	
	public Coordinate transform(Coordinate coordinate) throws Exception {
		init();
		return JTS.transform(coordinate, null, mathTransform);
	}
	
	public Envelope transform(Envelope envelope) throws Exception {
		init();
		return JTS.transform(envelope, mathTransform);
	}
	
	public Envelope transformDensified(Envelope envelope, int numDensificationPoints) throws Exception {
		init();
		return JTS.transform(envelope, null, mathTransform, numDensificationPoints);
	}

	/**
	 * Transforms points in place with the transform of this transformer, see
	 * {@link #transformPoints(MathTransform, double[], int)}.
	 *
	 * @param coords the coordinates, x and y of each point one after the other.
	 * @param numPoints the number of points.
	 * @throws Exception if the transform can't be created.
	 */
	public void transformPoints(double[] coords, int numPoints) throws Exception {
		init();
		transformPoints(mathTransform, coords, numPoints);
	}

	/**
	 * Transforms points in place, x and y one after the other, all at once.
	 *
	 * <p>If the transform fails on some point (some projections throw instead of returning NaN
	 * outside of their area of use), the points are transformed one by one and those that fail are
	 * set to NaN.</p>
	 *
	 * @param transform a two dimensional transform.
	 * @param coords the coordinates, x and y of each point one after the other.
	 * @param numPoints the number of points.
	 */
	public static void transformPoints(MathTransform transform, double[] coords, int numPoints) {
		double[] original = coords.clone();
		try {
			transform.transform(coords, 0, coords, 0, numPoints);
		} catch (TransformException e) {
			double[] point = new double[2];
			for (int i = 0; i < numPoints * 2; i += 2) {
				point[0] = original[i];
				point[1] = original[i + 1];
				try {
					transform.transform(point, 0, point, 0, 1);
				} catch (TransformException e1) {
					point[0] = Double.NaN;
					point[1] = Double.NaN;
				}
				coords[i] = point[0];
				coords[i + 1] = point[1];
			}
		}
	}
	
	/**
	 * Reproject a feature collection on the fly, with the transform of this transformer, lenient
	 * or not. The result can be read by more threads at the same time.
	 *
	 * @param featureCollection the features. If they have no CRS, they are taken to be in the source
	 *        CRS of this transformer.
	 * @return the reprojected features, read again from the given ones at each use.
	 * @throws Exception
	 */
	public SimpleFeatureCollection transform(SimpleFeatureCollection featureCollection) throws Exception {
		init();
		if (featureCollection.getSchema().getCoordinateReferenceSystem() == null) {
			featureCollection = new ForceCoordinateSystemFeatureResults(featureCollection, fromCrs);
		}
		// the plain reprojecting collection finds a lenient transform by itself: use this one
		return new ConcurrentReprojectingFeatureCollection(featureCollection, toCrs, mathTransform);
	}
	
	public SimpleFeature transform(SimpleFeature feature) throws Exception {
		init();
		feature.setDefaultGeometry(transform((Geometry) feature.getDefaultGeometry()));
		return feature;
	}
	
	public HMRaster transform(HMRaster raster, GridGeometry2D gridGeometry, Interpolation interpolation) throws Exception {
		init();
		GridCoverage2D outRaster = (GridCoverage2D) Operations.DEFAULT.resample(raster.buildCoverage(), toCrs, gridGeometry, interpolation);
		return HMRaster.fromGridCoverage(outRaster);
	}
	
	public HMRaster transform(HMRaster raster) throws Exception {
		return transform(raster, null, Interpolation.getInstance(Interpolation.INTERP_NEAREST));
	}

	public static double[] evaluateAreaDistortion(Object obj, String epsgCode1, String epsgCode2) throws Exception {
		CoordinateReferenceSystem sourceCrs;
		double area1;
		double area2;

		if (obj instanceof String) {
			obj = OmsVectorReader.readVector((String) obj);
		} else if (obj instanceof File) {
			obj = OmsVectorReader.readVector(((File) obj).getAbsolutePath());
		}

		if (obj instanceof SimpleFeatureCollection) {
			SimpleFeatureCollection featureCollection = (SimpleFeatureCollection) obj;
			sourceCrs = featureCollection.getSchema().getCoordinateReferenceSystem();
			if (sourceCrs == null) {
				throw new IllegalArgumentException("The supplied feature collection has no coordinate reference system.");
			}
			area1 = evaluateAreaInProjection(featureCollection, sourceCrs, epsgCode1);
			area2 = evaluateAreaInProjection(featureCollection, sourceCrs, epsgCode2);
		} else if (obj instanceof SimpleFeature) {
			SimpleFeature feature = (SimpleFeature) obj;
			sourceCrs = feature.getFeatureType().getCoordinateReferenceSystem();
			if (sourceCrs == null) {
				throw new IllegalArgumentException("The supplied feature has no coordinate reference system.");
			}
			Geometry geometry = (Geometry) feature.getDefaultGeometry();
			area1 = evaluateAreaInProjection(geometry, sourceCrs, epsgCode1);
			area2 = evaluateAreaInProjection(geometry, sourceCrs, epsgCode2);
		} else if (obj instanceof Geometry) {
			Geometry geometry = (Geometry) obj;
			sourceCrs = null;
			Object userData = geometry.getUserData();
			if (userData instanceof CoordinateReferenceSystem) {
				sourceCrs = (CoordinateReferenceSystem) userData;
			}
			if (sourceCrs == null && geometry.getSRID() > 0) {
				sourceCrs = CrsUtilities.getCrsFromSrid(geometry.getSRID());
			}
			if (sourceCrs == null) {
				throw new IllegalArgumentException("The supplied geometry has no CRS in userData and no valid SRID.");
			}
			area1 = evaluateAreaInProjection(geometry, sourceCrs, epsgCode1);
			area2 = evaluateAreaInProjection(geometry, sourceCrs, epsgCode2);
		} else {
			throw new IllegalArgumentException("Unsupported input type for area distortion evaluation: " + obj);
		}

		double areaDiff = Math.abs(area1 - area2);
		return new double[]{area1, area2, areaDiff};
	}

	private static double evaluateAreaInProjection(SimpleFeatureCollection featureCollection, CoordinateReferenceSystem sourceCrs,
			String targetEpsgCode) throws Exception {
		CoordinateReferenceSystem targetCrs = HMCrsRegistry.INSTANCE.getCrs(targetEpsgCode, true);
		HMCrsTransformer transformer = new HMCrsTransformer(sourceCrs, targetCrs);
		double totalArea = 0.0;
		try (SimpleFeatureIterator iterator = featureCollection.features()) {
			while (iterator.hasNext()) {
				SimpleFeature feature = iterator.next();
				Geometry geometry = (Geometry) feature.getDefaultGeometry();
				if (geometry == null || geometry.isEmpty()) {
					continue;
				}
				totalArea += transformer.transform(geometry).getArea();
			}
		}
		return totalArea;
	}

	private static double evaluateAreaInProjection(Geometry geometry, CoordinateReferenceSystem sourceCrs, String targetEpsgCode)
			throws Exception {
		if (geometry == null || geometry.isEmpty()) {
			return 0.0;
		}
		CoordinateReferenceSystem targetCrs = HMCrsRegistry.INSTANCE.getCrs(targetEpsgCode, true);
		HMCrsTransformer transformer = new HMCrsTransformer(sourceCrs, targetCrs);
		return transformer.transform(geometry).getArea();
	}
}
