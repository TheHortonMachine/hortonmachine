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
package org.hortonmachine.gears.utils.coverage;

import static java.lang.Math.max;
import static java.lang.Math.min;
import static org.hortonmachine.gears.libs.modules.HMConstants.doubleNovalue;
import static org.hortonmachine.gears.libs.modules.HMConstants.intNovalue;
import static org.hortonmachine.gears.libs.modules.HMConstants.isNovalue;
import static org.hortonmachine.gears.libs.modules.HMConstants.shortNovalue;

import java.awt.Point;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.ComponentSampleModel;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.awt.image.SampleModel;
import java.awt.image.WritableRaster;
import java.awt.image.WritableRenderedImage;
import java.io.File;
import java.io.IOException;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.eclipse.imagen.PlanarImage;
import org.eclipse.imagen.ROI;
import org.eclipse.imagen.ROIShape;
import org.eclipse.imagen.RasterFactory;
import org.eclipse.imagen.TiledImage;
import org.eclipse.imagen.iterator.RandomIter;
import org.eclipse.imagen.iterator.RandomIterFactory;
import org.eclipse.imagen.iterator.WritableRandomIter;
import org.eclipse.imagen.media.range.NoDataContainer;
import org.geotools.api.coverage.grid.GridCoverageReader;
import org.geotools.api.geometry.Bounds;
import org.geotools.api.geometry.Position;
import org.geotools.api.parameter.GeneralParameterValue;
import org.geotools.api.parameter.ParameterValue;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.crs.GeographicCRS;
import org.geotools.api.referencing.datum.PixelInCell;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.coverage.CoverageFactoryFinder;
import org.geotools.coverage.GridSampleDimension;
import org.geotools.coverage.grid.GridCoordinates2D;
import org.geotools.coverage.grid.GridCoverage2D;
import org.geotools.coverage.grid.GridCoverageFactory;
import org.geotools.coverage.grid.GridEnvelope2D;
import org.geotools.coverage.grid.GridGeometry2D;
import org.geotools.coverage.grid.InvalidGridGeometryException;
import org.geotools.coverage.grid.io.AbstractGridFormat;
import org.geotools.coverage.grid.io.GridCoverage2DReader;
import org.geotools.gce.imagemosaic.ImageMosaicReader;
import org.geotools.geometry.GeneralBounds;
import org.geotools.geometry.GeneralPosition;
import org.geotools.geometry.Position2D;
import org.geotools.geometry.jts.JTS;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.geotools.parameter.Parameter;
import org.geotools.process.ProcessException;
import org.geotools.referencing.GeodeticCalculator;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.geotools.referencing.operation.matrix.XAffineTransform;
import org.geotools.referencing.operation.transform.AffineTransform2D;
import org.hortonmachine.gears.libs.exceptions.ModelsIOException;
import org.hortonmachine.gears.libs.modules.HMConstants;
import org.hortonmachine.gears.libs.modules.HMRaster;
import org.hortonmachine.gears.libs.monitor.DummyProgressMonitor;
import org.hortonmachine.gears.libs.monitor.IHMProgressMonitor;
import org.hortonmachine.gears.utils.RegionMap;
import org.hortonmachine.gears.utils.features.FastLiteShape;
import org.hortonmachine.gears.utils.files.FileUtilities;
import org.hortonmachine.gears.utils.geometry.GeometryUtilities;
import org.hortonmachine.gears.utils.math.NumericsUtilities;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.locationtech.jts.operation.union.CascadedPolygonUnion;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;


/**
 * <p>
 * A class of utilities bound to raster analysis
 * </p>
 * 
 * @author Andrea Antonello - www.hydrologis.com
 * @since 0.1
 */
public class CoverageUtilities {
    public static final String NORTH = "NORTH"; //$NON-NLS-1$
    public static final String SOUTH = "SOUTH"; //$NON-NLS-1$
    public static final String WEST = "WEST"; //$NON-NLS-1$
    public static final String EAST = "EAST"; //$NON-NLS-1$
    public static final String XRES = "XRES"; //$NON-NLS-1$
    public static final String YRES = "YRES"; //$NON-NLS-1$
    public static final String ROWS = "ROWS"; //$NON-NLS-1$
    public static final String COLS = "COLS"; //$NON-NLS-1$

    /**
     * Creates a {@link RandomIter} for the given {@link GridCoverage2D}.
     * 
     * <p>It is important to use this method since it supports also 
     * large GRASS rasters.
     * 
     * @param coverage the coverage on which to wrap a {@link RandomIter}.
     * @return the iterator.
     */
    public static RandomIter getRandomIterator( GridCoverage2D coverage ) {
//        if (coverage instanceof GrassLegacyGridCoverage2D) {
//            GrassLegacyGridCoverage2D grassGC = (GrassLegacyGridCoverage2D) coverage;
//            GrassLegacyRandomIter iter = new GrassLegacyRandomIter(grassGC.getData());
//            return iter;
//        }
        RenderedImage renderedImage = coverage.getRenderedImage();
        RandomIter iter = RandomIterFactory.create(renderedImage, null);
        return iter;
    }

    /**
     * Creates a read-only {@link RandomIter} over a {@link RenderedImage}.
     *
     * <p>Use this (rather than casting a {@link WritableRandomIter}) for reads on a writable,
     * tiled image: {@link org.eclipse.imagen.media.iterator.WritableRandomIterFallback} shares its
     * internal "current tile" state between its inherited read path and its write path, so reading
     * and writing through the very same iterator instance can desynchronize the per-tile writer-lock
     * bookkeeping of a real {@link org.eclipse.imagen.TiledImage}. A separate, independent iterator instance for reads avoids
     * that entirely.
     *
     * @param image the image on which to wrap a {@link RandomIter}.
     * @return the iterator.
     */
    public static RandomIter getRandomIterator( RenderedImage image ) {
        RandomIter iter = RandomIterFactory.create(image, null);
        return iter;
    }

    /**
     * Creates a {@link WritableRandomIter}.
     * 
     * <p>It is important to use this method since it supports also 
     * large GRASS rasters.
     * 
     * <p>If the size would throw an integer overflow, a {@link GrassLegacyRandomIter}
     * will be proposed to try to save the saveable.
     * 
     * @param raster the coverage on which to wrap a {@link WritableRandomIter}.
     * @return the iterator.
     */
    public static WritableRandomIter getWritableRandomIterator( int width, int height ) {
        WritableRaster pitRaster = CoverageUtilities.createWritableRaster(width, height, null, null, null);
        WritableRandomIter iter = RandomIterFactory.createWritable(pitRaster, null);
        return iter;
    }

    /**
     * Creates a {@link WritableRandomIter}.
     * 
     * <p>It is important to use this method since it supports also 
     * large GRASS rasters.
     * 
     * <p>If the size would throw an integer overflow, a {@link GrassLegacyRandomIter}
     * will be proposed to try to save the saveable.
     * 
     * @param raster the coverage on which to wrap a {@link WritableRandomIter}.
     * @return the iterator.
     */
    public static WritableRandomIter getWritableRandomIterator( WritableRaster raster ) {
        WritableRandomIter iter = RandomIterFactory.createWritable(raster, null);
        return iter;
    }

    /**
     * Creates a {@link WritableRandomIter} over a {@link WritableRenderedImage}.
     *
     * @param image the image on which to wrap a {@link WritableRandomIter}.
     * @return the iterator.
     */
    public static WritableRandomIter getWritableRandomIterator( WritableRenderedImage image ) {
        WritableRandomIter iter = RandomIterFactory.createWritable(image, null);
        return iter;
    }

    /**
     * Get a {@link GridCoverage2D} from a reader.
     * 
     * @param reader the reader to use.
     * @param north north bound.
     * @param south south bound.
     * @param east east bound.
     * @param west west bound.
     * @param xRes x resolution.
     * @param yRes y resolution.
     * @param crs the {@link CoordinateReferenceSystem}.
     * @return the read coverage.
     * @throws Exception
     */
    public static GridCoverage2D getGridCoverage( GridCoverage2DReader reader, double north, double south, double east,
            double west, double xRes, double yRes, CoordinateReferenceSystem crs ) throws Exception {
        GeneralParameterValue[] readGeneralParameterValues = CoverageUtilities.createGridGeometryGeneralParameter(xRes, yRes,
                north, south, east, west, crs);

        GridCoverage2D readGC = reader.read(readGeneralParameterValues);
        return readGC;
    }

    /**
     * Creates a {@link WritableRaster writable raster}.
     * 
     * @param width width of the raster to create.
     * @param height height of the raster to create.
     * @param dataClass data type for the raster. If <code>null</code>, defaults to double.
     * @param sampleModel the samplemodel to use. If <code>null</code>, defaults to
     *                  <code>new ComponentSampleModel(dataType, width, height, 1, width, new int[]{0});</code>.
     *                  If its size differs from width and height (as the sample model of a tiled
     *                  image, which has the size of a tile), a compatible one of the right size is used.
     * @param value value to which to set the raster to. If null, the default of the raster creation is 
     *                  used, which is 0.
     * @return a {@link WritableRaster writable raster}.
     */
    public static WritableRaster createWritableRaster( int width, int height, Class< ? > dataClass, SampleModel sampleModel,
            Object value ) {
        int dataType = DataBuffer.TYPE_DOUBLE;
        if (dataClass != null) {
            if (dataClass.isAssignableFrom(Integer.class)) {
                dataType = DataBuffer.TYPE_INT;
            } else if (dataClass.isAssignableFrom(Float.class)) {
                dataType = DataBuffer.TYPE_FLOAT;
            } else if (dataClass.isAssignableFrom(Byte.class)) {
                dataType = DataBuffer.TYPE_BYTE;
            } else if (dataClass.isAssignableFrom(Short.class)) {
                dataType = DataBuffer.TYPE_SHORT;
            }
        }

        if (sampleModel == null) {
            sampleModel = new ComponentSampleModel(dataType, width, height, 1, width, new int[]{0});
        } else if (sampleModel.getWidth() != width || sampleModel.getHeight() != height) {
            sampleModel = sampleModel.createCompatibleSampleModel(width, height);
        }

        WritableRaster raster = RasterFactory.createWritableRaster(sampleModel, null);
        if (value != null) {
            // autobox only once
            if (value instanceof Double) {
                Double valueObj = (Double) value;
                double v = valueObj;
                double[] dArray = new double[sampleModel.getNumBands()];
                for( int i = 0; i < dArray.length; i++ ) {
                    dArray[i] = v;
                }
                for( int y = 0; y < height; y++ ) {
                    for( int x = 0; x < width; x++ ) {
                        raster.setPixel(x, y, dArray);
                    }
                }
            } else if (value instanceof Integer) {
                Integer valueObj = (Integer) value;
                int v = valueObj;
                int[] dArray = new int[sampleModel.getNumBands()];
                for( int i = 0; i < dArray.length; i++ ) {
                    dArray[i] = v;
                }
                for( int y = 0; y < height; y++ ) {
                    for( int x = 0; x < width; x++ ) {
                        raster.setPixel(x, y, dArray);
                    }
                }
            } else if (value instanceof Float) {
                Float valueObj = (Float) value;
                float v = valueObj;
                float[] dArray = new float[sampleModel.getNumBands()];
                for( int i = 0; i < dArray.length; i++ ) {
                    dArray[i] = v;
                }
                for( int y = 0; y < height; y++ ) {
                    for( int x = 0; x < width; x++ ) {
                        raster.setPixel(x, y, dArray);
                    }
                }
            } else {
                double v = ((Number) value).doubleValue();
                double[] dArray = new double[sampleModel.getNumBands()];
                for( int i = 0; i < dArray.length; i++ ) {
                    dArray[i] = v;
                }
                for( int y = 0; y < height; y++ ) {
                    for( int x = 0; x < width; x++ ) {
                        raster.setPixel(x, y, dArray);
                    }
                }
            }

        }
        return raster;
    }

    /**
     * Default tile size for writing tiled rasters. See{@link #createWritableImage(int, int, Class, Object)}.
     */
    private static final int DEFAULT_WRITABLE_IMAGE_TILE_SIZE = 1024;

    /**
     * Creates a tiled {@link WritableRenderedImage writable rendered image}.
     *
     * <p>Unlike {@link #createWritableRaster(int, int, Class, SampleModel, Object)}, this backs the
     * image with many small tiles (each with its own, small {@link SampleModel}) instead of a single
     * monolithic raster. This allows creating images whose total width * height would otherwise
     * exceed the maximum size a single {@link SampleModel} can address (an <code>int</code>-indexed
     * {@link DataBuffer}).
     *
     * @param width width of the image to create.
     * @param height height of the image to create.
     * @param dataClass data type for the image. If <code>null</code>, defaults to double.
     * @param value value to which to set the image to. If null, defaults to 0.
     * @return a {@link WritableRenderedImage writable rendered image}.
     */
    public static WritableRenderedImage createWritableImage( int width, int height, Class< ? > dataClass, Object value ) {
        int dataType = DataBuffer.TYPE_DOUBLE;
        if (dataClass != null) {
            if (dataClass.isAssignableFrom(Integer.class)) {
                dataType = DataBuffer.TYPE_INT;
            } else if (dataClass.isAssignableFrom(Float.class)) {
                dataType = DataBuffer.TYPE_FLOAT;
            } else if (dataClass.isAssignableFrom(Byte.class)) {
                dataType = DataBuffer.TYPE_BYTE;
            } else if (dataClass.isAssignableFrom(Short.class)) {
                dataType = DataBuffer.TYPE_SHORT;
            }
        }

        int tileWidth = Math.min(width, DEFAULT_WRITABLE_IMAGE_TILE_SIZE);
        int tileHeight = Math.min(height, DEFAULT_WRITABLE_IMAGE_TILE_SIZE);
        SampleModel tileSampleModel = new ComponentSampleModel(dataType, tileWidth, tileHeight, 1, tileWidth, new int[]{0});
        ColorModel colorModel = PlanarImage.createColorModel(tileSampleModel);
        if (colorModel == null) {
            // no default for some data types (e.g. signed short), without one the image can't be written
            colorModel = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), false, false, Transparency.OPAQUE,
                    dataType);
        }
        TiledImage image = new TiledImage(0, 0, width, height, 0, 0, tileSampleModel, colorModel);
        if (value != null) {
            fillWritableRenderedImage(image, ((Number) value).doubleValue());
        }
        return image;
    }

    /**
     * Fills every pixel of a {@link WritableRenderedImage} (band 0) with the given value, tile by tile.
     *
     * <p>This is used instead of a per-pixel <code>setPixel</code> loop because that would be far too
     * slow across images with billions of pixels.
     *
     * @param image the image to fill.
     * @param value the value to fill the image with.
     */
    public static void fillWritableRenderedImage( WritableRenderedImage image, double value ) {
        int minTileX = image.getMinTileX();
        int maxTileX = minTileX + image.getNumXTiles() - 1;
        int minTileY = image.getMinTileY();
        int maxTileY = minTileY + image.getNumYTiles() - 1;
        int dataType = image.getSampleModel().getDataType();
        for( int tx = minTileX; tx <= maxTileX; tx++ ) {
            for( int ty = minTileY; ty <= maxTileY; ty++ ) {
                WritableRaster tile = image.getWritableTile(tx, ty);
                try {
                    DataBuffer dataBuffer = tile.getDataBuffer();
                    for( int bank = 0; bank < dataBuffer.getNumBanks(); bank++ ) {
                        int size = dataBuffer.getSize();
                        switch( dataType ) {
                        case DataBuffer.TYPE_BYTE:
                            byte byteValue = (byte) value;
                            for( int i = 0; i < size; i++ ) {
                                dataBuffer.setElem(bank, i, byteValue);
                            }
                            break;
                        case DataBuffer.TYPE_SHORT:
                        case DataBuffer.TYPE_USHORT:
                            short shortValue = (short) value;
                            for( int i = 0; i < size; i++ ) {
                                dataBuffer.setElem(bank, i, shortValue);
                            }
                            break;
                        case DataBuffer.TYPE_INT:
                            int intValue = (int) value;
                            for( int i = 0; i < size; i++ ) {
                                dataBuffer.setElem(bank, i, intValue);
                            }
                            break;
                        case DataBuffer.TYPE_FLOAT:
                            for( int i = 0; i < size; i++ ) {
                                dataBuffer.setElemFloat(bank, i, (float) value);
                            }
                            break;
                        default:
                            for( int i = 0; i < size; i++ ) {
                                dataBuffer.setElemDouble(bank, i, value);
                            }
                            break;
                        }
                    }
                } finally {
                    image.releaseWritableTile(tx, ty);
                }
            }
        }
    }

    /**
     * Creates a new {@link GridCoverage2D} using an existing as template.
     * 
     * @param template the template to use.
     * @param value the value to set the new raster to, if not <code>null</code>.
     * @param writableRasterHolder an array of length 1 to place the writable raster in, that 
     *                  was can be used to populate the coverage. If <code>null</code>, it is ignored.
     * @return the new coverage.
     */
    public static GridCoverage2D createCoverageFromTemplate( GridCoverage2D template, Double value,
            WritableRaster[] writableRasterHolder ) {
        RegionMap regionMap = getRegionParamsFromGridCoverage(template);

        int cols = regionMap.getCols();
        int rows = regionMap.getRows();
        ComponentSampleModel sampleModel = new ComponentSampleModel(DataBuffer.TYPE_DOUBLE, cols, rows, 1, cols, new int[]{0});

        WritableRaster raster = RasterFactory.createWritableRaster(sampleModel, null);
        if (value != null) {
            // autobox only once
            double v = value;
            for( int y = 0; y < rows; y++ ) {
                for( int x = 0; x < cols; x++ ) {
                    raster.setSample(x, y, 0, v);
                }
            }
        }
        if (writableRasterHolder != null) {
            writableRasterHolder[0] = raster;
        }

        // with the novalue as nodata, so that the writers declare it in the file
        return buildCoverageWithNovalue("newraster", raster, regionMap, template.getCoordinateReferenceSystem(),
                HMConstants.doubleNovalue);
    }

    /**
     * Create a subcoverage given a template coverage and an envelope.
     * 
     * @param template the template coverage used for the resolution.
     * @param subregion the envelope to extract to the new coverage. This should
     *                  be snapped on the resolution of the coverage, in order to avoid 
     *                  shifts.
     * @param value the value to set the new raster to, if not <code>null</code>. 
     * @param writableRasterHolder an array of length 1 to place the writable raster in, that 
     *                  was can be used to populate the coverage. If <code>null</code>, it is ignored.
     * @return the new coverage.
     */
    public static GridCoverage2D createSubCoverageFromTemplate( GridCoverage2D template, Envelope subregion, Double value,
            WritableRaster[] writableRasterHolder ) {
        RegionMap regionMap = getRegionParamsFromGridCoverage(template);
        double xRes = regionMap.getXres();
        double yRes = regionMap.getYres();

        double west = subregion.getMinX();
        double south = subregion.getMinY();
        double east = subregion.getMaxX();
        double north = subregion.getMaxY();

        // rounded: the subregion is snapped on the grid, but the division can be off by a rounding error
        int cols = (int) Math.round((east - west) / xRes);
        int rows = (int) Math.round((north - south) / yRes);
        ComponentSampleModel sampleModel = new ComponentSampleModel(DataBuffer.TYPE_DOUBLE, cols, rows, 1, cols, new int[]{0});

        WritableRaster writableRaster = RasterFactory.createWritableRaster(sampleModel, null);
        if (value != null) {
            // autobox only once
            double v = value;
            for( int y = 0; y < rows; y++ ) {
                for( int x = 0; x < cols; x++ ) {
                    writableRaster.setSample(x, y, 0, v);
                }
            }
        }
        if (writableRasterHolder != null)
            writableRasterHolder[0] = writableRaster;
        ReferencedEnvelope writeEnvelope = new ReferencedEnvelope(west, east, south, north,
        						template.getCoordinateReferenceSystem());
        GridCoverageFactory factory = CoverageFactoryFinder.getGridCoverageFactory(null);
        GridCoverage2D coverage2D = factory.create("newraster", writableRaster, writeEnvelope);
        return coverage2D;
    }

    /**
     * Clip a coverage to a given envelope.
     * 
     * The region is cut to keep the resolution consistent.
     * @param newRasterName TODO
     */
    public static GridCoverage2D clipCoverage( HMRaster raster, ReferencedEnvelope envelope, String newRasterName )
            throws Exception {
        RegionMap regionMap = raster.getRegionMap();
        double xRes = regionMap.getXres();
        double yRes = regionMap.getYres();

        if (newRasterName == null) {
            newRasterName = "newraster";
        }

        envelope = envelope.transform(raster.getCrs(), true);

        // snap the envelope to the grid in order to properly crop the raster
        RegionMap subRegion = regionMap.toSubRegion(envelope);
        envelope = new ReferencedEnvelope(subRegion.toEnvelope(), raster.getCrs());

        double west = envelope.getMinX();
        double south = envelope.getMinY();
        double east = envelope.getMaxX();
        double north = envelope.getMaxY();

        int cols = (int) ((east - west) / xRes);
        int rows = (int) ((north - south) / yRes);

        ReferencedEnvelope writeEnvelope = new ReferencedEnvelope(west, east, south, north, raster.getCrs());
        RegionMap clipRegion = RegionMap.fromEnvelopeAndGrid(writeEnvelope, cols, rows);

        try (HMRaster clipRaster = new HMRaster.HMRasterWritableBuilder().setRegion(clipRegion).setCrs(raster.getCrs())
                .setName(newRasterName).build()) {

            for( int y = 0; y < rows; y++ ) {
                for( int x = 0; x < cols; x++ ) {
                    Coordinate worldC = clipRaster.getWorld(x, y);
                    double value = raster.getValue(worldC);
                    clipRaster.setValue(x, y, value);
                }
            }
            return clipRaster.buildCoverage();
        }
    }

    /**
     * Apply an operation to the coverage's values.
     * 
     * @param coverage the original coverage.
     * @param operator the operator to apply.
     * @return the new coverage.
     * @throws Exception
     */
    public static GridCoverage2D apply( GridCoverage2D coverage, DoubleUnaryOperator operator ) throws Exception {
        RegionMap regionMap = getRegionParamsFromGridCoverage(coverage);
        int cols = regionMap.getCols();
        int rows = regionMap.getRows();

        double nv = HMConstants.getNovalue(coverage);

        WritableRaster outWR = renderedImage2WritableRaster(coverage.getRenderedImage(), false);
        WritableRandomIter iter = RandomIterFactory.createWritable(outWR, null);
        for( int y = 0; y < rows; y++ ) {
            for( int x = 0; x < cols; x++ ) {
                double value = iter.getSampleDouble(x, y, 0);
                if (!HMConstants.isNovalue(value, nv)) {
                    double newValue = operator.applyAsDouble(value);
                    iter.setSample(x, y, 0, newValue);
                }
            }
        }
        iter.done();
        GridCoverage2D outCoverage = buildCoverage("applied", outWR, regionMap, coverage.getCoordinateReferenceSystem());
        return outCoverage;
    }


    //     private static double clampLatitude( double lat ) {
    //     return Math.max(-90.0, Math.min(90.0, lat));
    // }

    // private static double clampLongitude( double lon ) {
    //     return Math.max(-180.0, Math.min(180.0, lon));
    // }

    /**
     * Get the parameters of the region covered by the {@link GridCoverage2D coverage}. 
     * 
     * <b>This also sets the metric resolution based on the crs of the coverage!</b>
     * 
     * @param gridCoverage the coverage.
     * @return the {@link HashMap map} of parameters. ( {@link #NORTH} and the 
     *          other static vars can be used to retrieve them.
     */
    public static RegionMap getRegionParamsFromGridCoverage( GridCoverage2D gridCoverage ) {
        RegionMap envelopeParams = new RegionMap();

        Bounds envelope = gridCoverage.getEnvelope();

        Position lowerCorner = envelope.getLowerCorner();
        double[] westSouth = lowerCorner.getCoordinate();
        Position upperCorner = envelope.getUpperCorner();
        double[] eastNorth = upperCorner.getCoordinate();

        GridGeometry2D gridGeometry = gridCoverage.getGridGeometry();
        GridEnvelope2D gridRange = gridGeometry.getGridRange2D();
        int height = gridRange.height;
        int width = gridRange.width;
        int startX = gridRange.x;
        int startY = gridRange.y;

        AffineTransform gridToCRS = (AffineTransform) gridGeometry.getGridToCRS();
        double xRes = XAffineTransform.getScaleX0(gridToCRS);
        double yRes = XAffineTransform.getScaleY0(gridToCRS);

        CoordinateReferenceSystem crs = gridCoverage.getCoordinateReferenceSystem();
        // check if crs is geographic
        if (crs != null && crs instanceof GeographicCRS) {
            // convert to metric, making sure the coordinates are clamped to the valid range for lat/lon
            double westClamped = Math.max(-180.0, Math.min(180.0, westSouth[0]));
            double southClamped = Math.max(-90.0, Math.min(90.0, westSouth[1]));
            double eastClamped = Math.max(-180.0, Math.min(180.0, eastNorth[0]));
            double northClamped = Math.max(-90.0, Math.min(90.0, eastNorth[1]));

            GeodeticCalculator gc = new GeodeticCalculator(crs);
            gc.setStartingGeographicPoint(westClamped, southClamped);
            gc.setDestinationGeographicPoint(eastClamped, southClamped);
            double xExtend = gc.getOrthodromicDistance();
            envelopeParams.xresMetric = xExtend / width;
            gc.setStartingGeographicPoint(westClamped, southClamped);
            gc.setDestinationGeographicPoint(westClamped, northClamped);
            double yExtend = gc.getOrthodromicDistance();
            envelopeParams.yresMetric = yExtend / height;
        }

        envelopeParams.north = eastNorth[1];
        envelopeParams.south = westSouth[1];
        envelopeParams.west = westSouth[0];
        envelopeParams.east = eastNorth[0];
        envelopeParams.xres = xRes;
        envelopeParams.yres = yRes;
        envelopeParams.rows = height;
        envelopeParams.cols = width;
        envelopeParams.startCol = startX;
        envelopeParams.startRow = startY;

        return envelopeParams;
    }

    /**
     * Get the parameters of the region covered by the {@link ImageMosaicReader}. 
     * 
     * @param reader the ImageMosaicReader.
     * @return the {@link HashMap map} of parameters. ( {@link #NORTH} and the 
     *          other static vars can be used to retrieve them.
     */
    public static RegionMap getRegionParamsFromImageMosaicReader( ImageMosaicReader reader ) throws IOException {
        RegionMap envelopeParams = new RegionMap();

        Bounds envelope = reader.getOriginalEnvelope();

        Position lowerCorner = envelope.getLowerCorner();
        double[] westSouth = lowerCorner.getCoordinate();
        Position upperCorner = envelope.getUpperCorner();
        double[] eastNorth = upperCorner.getCoordinate();

        GridEnvelope2D gridRange = (GridEnvelope2D) reader.getOriginalGridRange();
        int height = gridRange.height;
        int width = gridRange.width;
        double[][] resolutionLevels = reader.getResolutionLevels();
        double xRes = resolutionLevels[0][0];
        double yRes = resolutionLevels[0][1];

        envelopeParams.north = eastNorth[1];
        envelopeParams.south = westSouth[1];
        envelopeParams.west = westSouth[0];
        envelopeParams.east = eastNorth[0];
        envelopeParams.xres = xRes;
        envelopeParams.yres = yRes;
        envelopeParams.rows = height;
        envelopeParams.cols = width;

        return envelopeParams;
    }

    /**
     * Get the array of region parameters covered by the {@link GridCoverage2D coverage}. 
     * 
     * @param gridCoverage the coverage.
     * @return the array of region parameters as [n, s, w, e, xres, yres, cols, rows]
     */
    public static double[] getRegionArrayFromGridCoverage( GridCoverage2D gridCoverage ) {
        Bounds envelope = gridCoverage.getEnvelope();
        Position lowerCorner = envelope.getLowerCorner();
        double[] westSouth = lowerCorner.getCoordinate();
        Position upperCorner = envelope.getUpperCorner();
        double[] eastNorth = upperCorner.getCoordinate();

        GridGeometry2D gridGeometry = gridCoverage.getGridGeometry();
        GridEnvelope2D gridRange = gridGeometry.getGridRange2D();
        int height = gridRange.height;
        int width = gridRange.width;

        AffineTransform gridToCRS = (AffineTransform) gridGeometry.getGridToCRS();
        double xRes = XAffineTransform.getScaleX0(gridToCRS);
        double yRes = XAffineTransform.getScaleY0(gridToCRS);
        
        CoordinateReferenceSystem crs = gridCoverage.getCoordinateReferenceSystem();
        // check if crs is geographic
        if (crs != null && crs instanceof GeographicCRS) {
            // convert to metric
            GeodeticCalculator gc = new GeodeticCalculator(crs);
            gc.setStartingGeographicPoint(westSouth[0], westSouth[1]);
            gc.setDestinationGeographicPoint(eastNorth[0],westSouth[1]);
            double xExtend = gc.getOrthodromicDistance();
            xRes = xExtend / width;
            gc.setStartingGeographicPoint(westSouth[0], westSouth[1]);
            gc.setDestinationGeographicPoint(westSouth[0],eastNorth[1]);
            double yExtend = gc.getOrthodromicDistance();
            yRes = yExtend / height;
        }

        double[] params = new double[]{eastNorth[1], westSouth[1], westSouth[0], eastNorth[0], xRes, yRes, width, height};

        return params;
    }

    /**
     * Get the array of rows and cols. 
     * 
     * @param gridCoverage the coverage.
     * @return the array as [cols, rows]
     */
    public static int[] getRegionColsRows( GridCoverage2D gridCoverage ) {
        GridGeometry2D gridGeometry = gridCoverage.getGridGeometry();
        GridEnvelope2D gridRange = gridGeometry.getGridRange2D();
        int height = gridRange.height;
        int width = gridRange.width;
        int[] params = new int[]{width, height};
        return params;
    }

    /**
     * Create a bounds polygon of a {@link GridCoverage2D}.
     * 
     * @param gridCoverage the coverage to use.
     * @return the bounding polygon.
     */
    public static Polygon getRegionPolygon( GridCoverage2D gridCoverage ) {
        ReferencedEnvelope env = gridCoverage.getEnvelope2D();
        Coordinate[] c = new Coordinate[]{new Coordinate(env.getMinX(), env.getMinY()),
                new Coordinate(env.getMinX(), env.getMaxY()), new Coordinate(env.getMaxX(), env.getMaxY()),
                new Coordinate(env.getMaxX(), env.getMinY()), new Coordinate(env.getMinX(), env.getMinY())};
        GeometryFactory gf = GeometryUtilities.gf();
        LinearRing linearRing = gf.createLinearRing(c);
        Polygon polygon = gf.createPolygon(linearRing, null);
        return polygon;
    }

    /**
     * Get the cols and rows ranges to use to loop the original gridcoverage.
     * 
     * @param gridCoverage the coverage.
     * @param subregion the sub region of the coverage to get the cols and rows to loop on.
     * @return the array of looping values in the form [minCol, maxCol, minRow, maxRow].
     * @throws Exception
     */
    public static int[] getLoopColsRowsForSubregion( GridCoverage2D gridCoverage, ReferencedEnvelope subregion ) throws Exception {
        GridGeometry2D gridGeometry = gridCoverage.getGridGeometry();
        GridEnvelope2D subRegionGrid = gridGeometry.worldToGrid(subregion);
        int minCol = subRegionGrid.x;
        int maxCol = subRegionGrid.x + subRegionGrid.width;
        int minRow = subRegionGrid.y;
        int maxRow = subRegionGrid.y + subRegionGrid.height;
        return new int[]{minCol, maxCol, minRow, maxRow};
    }

    public static RegionMap generalParameterValues2RegionParamsMap( GeneralParameterValue[] params ) {
        GridGeometry2D gg = null;
        if (params != null) {
            for( int i = 0; i < params.length; i++ ) {
                final ParameterValue< ? > param = (ParameterValue< ? >) params[i];
                final String name = param.getDescriptor().getName().getCode();
                if (name.equals(AbstractGridFormat.READ_GRIDGEOMETRY2D.getName().toString())) {
                    gg = (GridGeometry2D) param.getValue();
                    break;
                }
            }
        }
        if (gg == null) {
            throw new IllegalArgumentException("No gridgeometry present"); //$NON-NLS-1$
        }
        RegionMap regionParams = gridGeometry2RegionParamsMap(gg);
        return regionParams;
    }

    /**
     * @param gridGeometry
     * @return
     * 
     * @deprecated Use {@link RegionMap#fromGridGeometry(GridGeometry2D)}
     */
    public static RegionMap gridGeometry2RegionParamsMap( GridGeometry2D gridGeometry ) {
        RegionMap envelopeParams = new RegionMap();

        ReferencedEnvelope envelope = gridGeometry.getEnvelope2D();
        Position lowerCorner = envelope.getLowerCorner();
        double[] westSouth = lowerCorner.getCoordinate();
        Position upperCorner = envelope.getUpperCorner();
        double[] eastNorth = upperCorner.getCoordinate();

        GridEnvelope2D gridRange = gridGeometry.getGridRange2D();
        int height = gridRange.height;
        int width = gridRange.width;

        AffineTransform gridToCRS = (AffineTransform) gridGeometry.getGridToCRS();
        double xRes = XAffineTransform.getScaleX0(gridToCRS);
        double yRes = XAffineTransform.getScaleY0(gridToCRS);

        CoordinateReferenceSystem crs = envelope.getCoordinateReferenceSystem();
        // check if crs is geographic
        if (crs != null && crs instanceof GeographicCRS) {
            // convert to metric
            GeodeticCalculator gc = new GeodeticCalculator(crs);
            gc.setStartingGeographicPoint(westSouth[0], westSouth[1]);
            gc.setDestinationGeographicPoint(eastNorth[0],westSouth[1]);
            double xExtend = gc.getOrthodromicDistance();
            xRes = xExtend / width;
            gc.setStartingGeographicPoint(westSouth[0], westSouth[1]);
            gc.setDestinationGeographicPoint(westSouth[0],eastNorth[1]);
            double yExtend = gc.getOrthodromicDistance();
            yRes = yExtend / height;
        }

        envelopeParams.north = eastNorth[1];
        envelopeParams.south = westSouth[1];
        envelopeParams.west = westSouth[0];
        envelopeParams.east = eastNorth[0];
        envelopeParams.xres = xRes;
        envelopeParams.yres = yRes;
        envelopeParams.rows = height;
        envelopeParams.cols = width;

        return envelopeParams;
    }

    /**
     * @param north
     * @param south
     * @param west
     * @param east
     * @param xRes
     * @param yRes
     * @param width
     * @param height
     * @return
     * 
     * @deprecated Use {@link RegionMap#fromBoundsAndResolution(double, double, double, double, double, double)}
     */
    public static RegionMap makeRegionParamsMap( double north, double south, double west, double east, double xRes, double yRes,
            int width, int height ) {
        RegionMap envelopeParams = new RegionMap();
        envelopeParams.north = north;
        envelopeParams.south = south;
        envelopeParams.west = west;
        envelopeParams.east = east;
        envelopeParams.xres = xRes;
        envelopeParams.yres = yRes;
        envelopeParams.rows = height;
        envelopeParams.cols = width;
        return envelopeParams;
    }

    public static GridGeometry2D gridGeometryFromRegionParams( RegionMap envelopeParams,
            CoordinateReferenceSystem crs ) {
        double west = envelopeParams.west;
        double south = envelopeParams.south;
        double east = envelopeParams.east;
        double north = envelopeParams.north;
        int rows = envelopeParams.rows;
        int cols = envelopeParams.cols;

        return gridGeometryFromRegionValues(north, south, east, west, cols, rows, crs);
    }

    public static GridGeometry2D gridGeometryFromRegionValues( double north, double south, double east, double west, int cols,
            int rows, CoordinateReferenceSystem crs ) {
//        Envelope envelope = new Envelope2D(crs, west, south, east - west, north - south);
		ReferencedEnvelope envelope = new ReferencedEnvelope(west, east, south, north, crs);
        GridEnvelope2D gridRange = new GridEnvelope2D(0, 0, cols, rows);
        GridGeometry2D gridGeometry2D = new GridGeometry2D(gridRange, envelope);
        return gridGeometry2D;
    }

    /**
     * Utility method to create read parameters for {@link GridCoverageReader} 
     * 
     * @param width the needed number of columns.
     * @param height the needed number of columns.
     * @param north the northern boundary.
     * @param south the southern boundary.
     * @param east the eastern boundary.
     * @param west the western boundary.
     * @param crs the {@link CoordinateReferenceSystem}. Can be null, even if it should not.
     * @return the {@link GeneralParameterValue array of parameters}.
     */
    public static GeneralParameterValue[] createGridGeometryGeneralParameter( int width, int height, double north, double south,
            double east, double west, CoordinateReferenceSystem crs ) {
        GeneralParameterValue[] readParams = new GeneralParameterValue[1];
        Parameter<GridGeometry2D> readGG = new Parameter<GridGeometry2D>(AbstractGridFormat.READ_GRIDGEOMETRY2D);
        GridEnvelope2D gridEnvelope = new GridEnvelope2D(0, 0, width, height);
        Bounds env;
        if (crs != null) {
            env = new ReferencedEnvelope(west, east, south, north, crs);
        } else {
        	GeneralPosition minGp = new GeneralPosition(west, south);
        	GeneralPosition maxGp = new GeneralPosition(east, north);
            env = new GeneralBounds(minGp, maxGp);
        }
        GridGeometry2D gridGeometry = new GridGeometry2D(gridEnvelope, env);
        readGG.setValue(gridGeometry);
        readParams[0] = readGG;

        return readParams;
    }

    /**
     * Utility method to create read parameters for {@link GridCoverageReader} 
     * 
     * @param regionMap the RegionMap.
     * @param crs the {@link CoordinateReferenceSystem}. Can be null, even if it should not.
     * @return the {@link GeneralParameterValue array of parameters}.
     */
    public static GeneralParameterValue[] createGridGeometryGeneralParameter( RegionMap regionMap,
            CoordinateReferenceSystem crs ) {
        GeneralParameterValue[] readParams = new GeneralParameterValue[1];
        Parameter<GridGeometry2D> readGG = new Parameter<GridGeometry2D>(AbstractGridFormat.READ_GRIDGEOMETRY2D);
        GridEnvelope2D gridEnvelope = new GridEnvelope2D(0, 0, regionMap.getCols(), regionMap.getRows());
        Bounds env;
        double north = regionMap.getNorth();
        double south = regionMap.getSouth();
        double east = regionMap.getEast();
        double west = regionMap.getWest();
        if (crs != null) {
            env = new ReferencedEnvelope(west, east, south, north, crs);
        } else {
        	GeneralPosition minDp = new GeneralPosition(west, south);
        	GeneralPosition maxDp = new GeneralPosition(east, north);
        	env = new GeneralBounds(minDp, maxDp);
        }
        readGG.setValue(new GridGeometry2D(gridEnvelope, env));
        readParams[0] = readGG;
        return readParams;
    }

    /**
     * Utility method to create read parameters for {@link GridCoverageReader} 
     * 
     * @param xres the X resolution.
     * @param yres the Y resolution.
     * @param north the northern boundary.
     * @param south the southern boundary.
     * @param east the eastern boundary.
     * @param west the western boundary.
     * @param crs the {@link CoordinateReferenceSystem}. Can be null, even if it should not.  
     * @return the {@link GeneralParameterValue array of parameters}.
     */
    public static GeneralParameterValue[] createGridGeometryGeneralParameter( double xres, double yres, double north,
            double south, double east, double west, CoordinateReferenceSystem crs ) {
        // make sure the resolution gives integer rows and cols
        int height = (int) Math.round((north - south) / yres);
        if (height < 1)
            height = 1;
        int width = (int) Math.round((east - west) / xres);
        if (width < 1)
            width = 1;

        GeneralParameterValue[] generalParameter = createGridGeometryGeneralParameter(width, height, north, south, east, west,
                crs);

        return generalParameter;
    }

    /**
     * Create a {@link WritableRaster} from a double matrix.
     * 
     * @param matrix the matrix to take the data from.
     * @param matrixIsRowCol a flag to tell if the matrix has rowCol or colRow order.
     * @return the produced raster.
     */
    public static WritableRaster createWritableRasterFromMatrix( double[][] matrix, boolean matrixIsRowCol ) {
        int height = matrix.length;
        int width = matrix[0].length;
        if (!matrixIsRowCol) {
            int tmp = height;
            height = width;
            width = tmp;
        }
        WritableRaster writableRaster = createWritableRaster(width, height, null, null, HMConstants.doubleNovalue);

        WritableRandomIter rasterIter = RandomIterFactory.createWritable(writableRaster, null);
        for( int row = 0; row < height; row++ ) {
            for( int col = 0; col < width; col++ ) {
                if (matrixIsRowCol) {
                    if (!HMConstants.isNovalue(matrix[row][col]))
                        rasterIter.setSample(col, row, 0, matrix[row][col]);
                } else {
                    if (!HMConstants.isNovalue(matrix[col][row]))
                        rasterIter.setSample(col, row, 0, matrix[col][row]);
                }
            }
        }
        rasterIter.done();

        return writableRaster;
    }

    /**
     * Create a {@link WritableRaster} from a float matrix.
     * 
     * @param matrix the matrix to take the data from.
     * @param matrixIsRowCol a flag to tell if the matrix has rowCol or colRow order.
     * @return the produced raster.
     */
    public static WritableRaster createWritableRasterFromMatrix( float[][] matrix, boolean matrixIsRowCol ) {
        int height = matrix.length;
        int width = matrix[0].length;
        if (!matrixIsRowCol) {
            int tmp = height;
            height = width;
            width = tmp;
        }
        WritableRaster writableRaster = createWritableRaster(width, height, null, null, null);

        WritableRandomIter randomIter = RandomIterFactory.createWritable(writableRaster, null);
        for( int row = 0; row < height; row++ ) {
            for( int col = 0; col < width; col++ ) {
                if (matrixIsRowCol) {
                    randomIter.setSample(col, row, 0, matrix[row][col]);
                } else {
                    randomIter.setSample(col, row, 0, matrix[col][row]);
                }
            }
        }
        randomIter.done();

        return writableRaster;
    }

    public static WritableRaster createWritableRasterFromMatrix( int[][] matrix, boolean matrixIsRowCol ) {
        int height = matrix.length;
        int width = matrix[0].length;
        if (!matrixIsRowCol) {
            int tmp = height;
            height = width;
            width = tmp;
        }
        WritableRaster writableRaster = createWritableRaster(width, height, null, null, null);

        WritableRandomIter randomIter = RandomIterFactory.createWritable(writableRaster, null);
        for( int row = 0; row < height; row++ ) {
            for( int col = 0; col < width; col++ ) {
                if (matrixIsRowCol) {
                    randomIter.setSample(col, row, 0, matrix[row][col]);
                } else {
                    randomIter.setSample(col, row, 0, matrix[col][row]);
                }
            }
        }
        randomIter.done();

        return writableRaster;
    }

    /**
     * Create a {@link WritableRaster} from a int array.
     * 
     * @param width the width of the raster to create.
     * @param height the height of the raster to create.
     * @param pixels the array of data.
     * @return the produced raster.
     */
    public static WritableRaster createWritableRasterFromArray( int width, int height, int[] pixels ) {
        WritableRaster writableRaster = createWritableRaster(width, height, null, null, null);
        int index = 0;
        for( int row = 0; row < height; row++ ) {
            for( int col = 0; col < width; col++ ) {
                double value = (double) pixels[index];
                if (value == 0) {
                    value = doubleNovalue;
                }
                writableRaster.setSample(col, row, 0, value);
                index++;
            }
        }
        return writableRaster;
    }

    /**
     * Creates a {@link GridCoverage2D coverage} from a double[][] matrix and the necessary geographic Information.
     * 
     * @param name the name of the coverage.
     * @param dataMatrix the matrix containing the data.
     * @param envelopeParams the map of boundary parameters.
     * @param crs the {@link CoordinateReferenceSystem}.
     * @param matrixIsRowCol a flag to tell if the matrix has rowCol or colRow order.
     * @return the {@link GridCoverage2D coverage}.
     */
    public static GridCoverage2D buildCoverage( String name, double[][] dataMatrix, RegionMap envelopeParams,
            CoordinateReferenceSystem crs, boolean matrixIsRowCol ) {
        WritableRaster writableRaster = createWritableRasterFromMatrix(dataMatrix, matrixIsRowCol);
        return buildCoverageWithNovalue(name, writableRaster, envelopeParams, crs, HMConstants.doubleNovalue);
    }

    public static GridCoverage2D buildCoverageWithNovalue( String name, double[][] dataMatrix,
            RegionMap envelopeParams, CoordinateReferenceSystem crs, boolean matrixIsRowCol, double novalue ) {
        WritableRaster writableRaster = createWritableRasterFromMatrix(dataMatrix, matrixIsRowCol);
        return buildCoverageWithNovalue(name, writableRaster, envelopeParams, crs, novalue);
    }

    /**
     * Creates a {@link GridCoverage2D coverage} from a float[][] matrix and the necessary geographic Information.
     * 
     * @param name the name of the coverage.
     * @param dataMatrix the matrix containing the data.
     * @param envelopeParams the map of boundary parameters.
     * @param crs the {@link CoordinateReferenceSystem}.
     * @param matrixIsRowCol a flag to tell if the matrix has rowCol or colRow order.
     * @return the {@link GridCoverage2D coverage}.
     */
    public static GridCoverage2D buildCoverage( String name, float[][] dataMatrix, RegionMap envelopeParams,
            CoordinateReferenceSystem crs, boolean matrixIsRowCol ) {
        WritableRaster writableRaster = createWritableRasterFromMatrix(dataMatrix, matrixIsRowCol);
        return buildCoverageWithNovalue(name, writableRaster, envelopeParams, crs, HMConstants.floatNovalue);
    }

    public static GridCoverage2D buildCoverage( String name, int[][] dataMatrix, RegionMap envelopeParams,
            CoordinateReferenceSystem crs, boolean matrixIsRowCol ) {
        WritableRaster writableRaster = createWritableRasterFromMatrix(dataMatrix, matrixIsRowCol);
        return buildCoverageWithNovalue(name, writableRaster, envelopeParams, crs, HMConstants.intNovalue);
    }

    public static GridCoverage2D buildCoverageWithNovalue( String name, int[][] dataMatrix,
            RegionMap envelopeParams, CoordinateReferenceSystem crs, boolean matrixIsRowCol, int novalue ) {
        WritableRaster writableRaster = createWritableRasterFromMatrix(dataMatrix, matrixIsRowCol);
        return buildCoverageWithNovalue(name, writableRaster, envelopeParams, crs, novalue);
    }

    /**
     * Creates a {@link GridCoverage2D coverage} from the {@link RenderedImage image} and the necessary geographic Information.
     * 
     * @param name the name of the coverage.
     * @param renderedImage the image containing the data.
     * @param envelopeParams the map of boundary parameters.
     * @param crs the {@link CoordinateReferenceSystem}.
     * @return the {@link GridCoverage2D coverage}.
     */
    public static GridCoverage2D buildCoverage( String name, RenderedImage renderedImage, RegionMap envelopeParams,
            CoordinateReferenceSystem crs ) {
        return buildCoverageWithNovalue(name, renderedImage, envelopeParams, crs, HMConstants.doubleNovalue);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static GridCoverage2D buildCoverageWithNovalue( String name, RenderedImage renderedImage,
            RegionMap envelopeParams, CoordinateReferenceSystem crs, double novalue ) {

        double west = envelopeParams.west;
        double south = envelopeParams.south;
        double east = envelopeParams.east;
        double north = envelopeParams.north;
        ReferencedEnvelope writeEnvelope = new ReferencedEnvelope(west, east, south, north, crs);

        Raster sampleTile = renderedImage.getTile(renderedImage.getMinTileX(), renderedImage.getMinTileY());
        final GridSampleDimension[] bands = RenderedSampleDimension.create(name, sampleTile, null, null, null, null, null);

        GridCoverageFactory factory = CoverageFactoryFinder.getGridCoverageFactory(null);

        Map properties = new HashMap<>();
        NoDataContainer ndc = new NoDataContainer(novalue);
        properties.put(NoDataContainer.GC_NODATA, ndc);

        GridCoverage2D coverage2D = factory.create(name, renderedImage, writeEnvelope, bands, null, properties);
        return coverage2D;
    }

    /**
     * Creates a {@link GridCoverage2D coverage} from the {@link WritableRaster writable raster} and the necessary geographic Information.
     * 
     * @param name the name of the coverage.
     * @param writableRaster the raster containing the data.
     * @param envelopeParams the map of boundary parameters.
     * @param crs the {@link CoordinateReferenceSystem}.
     * @return the {@link GridCoverage2D coverage}.
     */
    public static GridCoverage2D buildCoverage( String name, WritableRaster writableRaster,
            RegionMap envelopeParams, CoordinateReferenceSystem crs ) {
        return buildCoverageWithNovalue(name, writableRaster, envelopeParams, crs, HMConstants.doubleNovalue);
    }

    /**
     * Creates a {@link GridCoverage2D coverage} from the {@link WritableRaster writable raster} and the necessary geographic Information.
     * 
     * <p>This also sets the nodata value in the metadata (useful for tiffs for example).</p>
     * 
     * @param name the name of the coverage.
     * @param writableRaster the raster containing the data.
     * @param envelopeParams the map of boundary parameters.
     * @param crs the {@link CoordinateReferenceSystem}.
     * @param novalue the novalue to set in the metadata.
     * @return the {@link GridCoverage2D coverage}.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static GridCoverage2D buildCoverageWithNovalue( String name, WritableRaster writableRaster,
            RegionMap envelopeParams, CoordinateReferenceSystem crs, double novalue ) {
        double west = envelopeParams.west;
        double south = envelopeParams.south;
        double east = envelopeParams.east;
        double north = envelopeParams.north;
        ReferencedEnvelope writeEnvelope = new ReferencedEnvelope(west, east, south, north, crs);
        final GridSampleDimension[] bands = RenderedSampleDimension.create(name, writableRaster, null, null, null, null, null);
        final ColorModel model = bands[0].getColorModel(0, bands.length, writableRaster.getSampleModel().getDataType());
        final RenderedImage image = new BufferedImage(model, writableRaster, false, null);

        GridCoverageFactory factory = CoverageFactoryFinder.getGridCoverageFactory(null);

        Map properties = new HashMap<>();
        NoDataContainer ndc = new NoDataContainer(novalue);
        properties.put(NoDataContainer.GC_NODATA, ndc);

        GridCoverage2D coverage2D = factory.create(name, image, writeEnvelope, bands, null, properties);
        return coverage2D;
    }

    /**
     * Creates a useless {@link GridCoverage2D} that might be usefull as placeholder.
     * 
     * @return the dummy grod coverage.
     */
    public static GridCoverage2D buildDummyCoverage() {
        RegionMap envelopeParams = new RegionMap();
        envelopeParams.north = 1.0;
        envelopeParams.south = 0.0;
        envelopeParams.west = 0.0;
        envelopeParams.east = 1.0;
        envelopeParams.xres = 1.0;
        envelopeParams.yres = 1.0;
        envelopeParams.rows = 1;
        envelopeParams.cols = 1;
        double[][] dataMatrix = new double[1][1];
        dataMatrix[0][0] = 0;
        WritableRaster writableRaster = createWritableRasterFromMatrix(dataMatrix, true);
        return buildCoverage("dummy", writableRaster, envelopeParams, DefaultGeographicCRS.WGS84); //$NON-NLS-1$
    }

    /**
     * Creates a compatible {@link WritableRaster} from a {@link RenderedImage}.
     * 
     * @param renderedImage the image to convert.
     * @param nullBorders a flag that indicates if the borders should be set to null.
     * @return the converted writable raster.
     */
    public static WritableRaster renderedImage2WritableRaster( RenderedImage renderedImage, boolean nullBorders ) {
        int width = renderedImage.getWidth();
        int height = renderedImage.getHeight();

        Raster data = renderedImage.getData();
        WritableRaster writableRaster = data.createCompatibleWritableRaster();
        writableRaster.setDataElements(0, 0, data);
        if (nullBorders) {
            for( int c = 0; c < width; c++ ) {
                writableRaster.setSample(c, 0, 0, doubleNovalue);
                writableRaster.setSample(c, height - 1, 0, doubleNovalue);
            }
            for( int r = 0; r < height; r++ ) {
                writableRaster.setSample(0, r, 0, doubleNovalue);
                writableRaster.setSample(width - 1, r, 0, doubleNovalue);
            }
        }

        return writableRaster;
    }

    public static WritableRaster renderedImage2DoubleWritableRaster( RenderedImage renderedImage, boolean nullBorders ) {
        int width = renderedImage.getWidth();
        int height = renderedImage.getHeight();

        Raster data = renderedImage.getData();
        WritableRaster writableRaster = createWritableRaster(width, height, Double.class, null, null);
        writableRaster.setRect(data);
        if (nullBorders) {
            for( int c = 0; c < width; c++ ) {
                writableRaster.setSample(c, 0, 0, doubleNovalue);
                writableRaster.setSample(c, height - 1, 0, doubleNovalue);
            }
            for( int r = 0; r < height; r++ ) {
                writableRaster.setSample(0, r, 0, doubleNovalue);
                writableRaster.setSample(width - 1, r, 0, doubleNovalue);
            }
        }
        return writableRaster;
    }

    public static WritableRaster renderedImage2IntWritableRaster( RenderedImage renderedImage, boolean nullBorders ) {
        int width = renderedImage.getWidth();
        int height = renderedImage.getHeight();

        Raster data = renderedImage.getData();
        WritableRaster writableRaster = createWritableRaster(width, height, Integer.class, null, null);
        writableRaster.setRect(data);
        if (nullBorders) {
            for( int c = 0; c < width; c++ ) {
                writableRaster.setSample(c, 0, 0, intNovalue);
                writableRaster.setSample(c, height - 1, 0, intNovalue);
            }
            for( int r = 0; r < height; r++ ) {
                writableRaster.setSample(0, r, 0, intNovalue);
                writableRaster.setSample(width - 1, r, 0, intNovalue);
            }
        }
        return writableRaster;
    }

    public static WritableRaster renderedImage2ShortWritableRaster( RenderedImage renderedImage, boolean nullBorders ) {
        int width = renderedImage.getWidth();
        int height = renderedImage.getHeight();

        Raster data = renderedImage.getData();
        WritableRaster writableRaster = createWritableRaster(width, height, Short.class, null, null);
        writableRaster.setRect(data);
        if (nullBorders) {
            for( int c = 0; c < width; c++ ) {
                writableRaster.setSample(c, 0, 0, shortNovalue);
                writableRaster.setSample(c, height - 1, 0, shortNovalue);
            }
            for( int r = 0; r < height; r++ ) {
                writableRaster.setSample(0, r, 0, shortNovalue);
                writableRaster.setSample(width - 1, r, 0, shortNovalue);
            }
        }
        return writableRaster;
    }

    /**
     * Transform a rendered image in its array representation.
     * 
     * @param renderedImage the rendered image to transform.
     * @return the array holding the data.
     */
    public static double[] renderedImage2DoubleArray( RenderedImage renderedImage ) {
        return renderedImage2DoubleArray(renderedImage, 0);
    }

    /**
     * Transform a rendered image in its array representation.
     * 
     * @param renderedImage the rendered image to transform.
     * @param bandNumber the the number of the band to consider..
     * @return the array holding the data.
     */
    public static double[] renderedImage2DoubleArray( RenderedImage renderedImage, int bandNumber ) {
        int width = renderedImage.getWidth();
        int height = renderedImage.getHeight();

        double[] values = new double[width * height];
        RandomIter imageIter = RandomIterFactory.create(renderedImage, null);
        int index = 0;;
        for( int x = 0; x < width; x++ ) {
            for( int y = 0; y < height; y++ ) {
                double sample = imageIter.getSampleDouble(x, y, bandNumber);
                values[index++] = sample;
            }
        }
        imageIter.done();
        return values;
    }

    /**
     * Transform a double values rendered image in its integer array representation by scaling the values.
     * 
     * @param renderedImage the rendered image to transform.
     * @param multiply value by which to multiply the values before casting to integer.
     * @return the array holding the data.
     */
    public static int[] renderedImage2IntegerArray( RenderedImage renderedImage, double multiply ) {
        int width = renderedImage.getWidth();
        int height = renderedImage.getHeight();

        int[] values = new int[width * height];
        RandomIter imageIter = RandomIterFactory.create(renderedImage, null);
        int index = 0;;
        for( int x = 0; x < width; x++ ) {
            for( int y = 0; y < height; y++ ) {
                double sample = imageIter.getSampleDouble(x, y, 0);
                sample = sample * multiply;
                values[index++] = (int) sample;
            }
        }
        imageIter.done();
        return values;
    }

    /**
     * Transform a double values rendered image in its byte array.
     * 
     * <p>No check is done if the double value fits in a byte.</p> 
     * 
     * @param renderedImage the rendered image to transform.
     * @param doRowsThenCols if <code>true</code>, rows are processed in the outer loop.
     * @return the array holding the data.
     */
    public static byte[] renderedImage2ByteArray( RenderedImage renderedImage, boolean doRowsThenCols ) {
        int width = renderedImage.getWidth();
        int height = renderedImage.getHeight();

        byte[] values = new byte[width * height];
        RandomIter imageIter = RandomIterFactory.create(renderedImage, null);
        int index = 0;
        if (doRowsThenCols) {
            for( int y = 0; y < height; y++ ) {
                for( int x = 0; x < width; x++ ) {
                    double sample = imageIter.getSampleDouble(x, y, 0);
                    values[index++] = (byte) sample;
                }
            }
        } else {
            for( int x = 0; x < width; x++ ) {
                for( int y = 0; y < height; y++ ) {
                    double sample = imageIter.getSampleDouble(x, y, 0);
                    values[index++] = (byte) sample;
                }
            }
        }
        imageIter.done();
        return values;
    }

    /**
     * Transforms an array of integer values into a {@link WritableRaster}.
     * 
     * @param array the values to transform.
     * @param divide the factor by which to divide the values.
     * @param width the width of the resulting image.
     * @param height the height of the resulting image.
     * @return the raster.
     */
    public static WritableRaster integerArray2WritableRaster( int[] array, double divide, int width, int height ) {
        WritableRaster writableRaster = createWritableRaster(width, height, null, null, null);
        int index = 0;;
        for( int y = 0; y < height; y++ ) {
            for( int x = 0; x < width; x++ ) {
                double value = (double) array[index++] / divide;
                writableRaster.setSample(x, y, 0, value);
            }
        }
        return writableRaster;
    }

    /**
     * Transforms an array of values into a {@link WritableRaster}.
     * 
     * @param array the values to transform.
     * @param divide the factor by which to divide the values.
     * @param width the width of the resulting image.
     * @param height the height of the resulting image.
     * @return the raster.
     */
    public static WritableRaster doubleArray2WritableRaster( double[] array, int width, int height ) {
        WritableRaster writableRaster = createWritableRaster(width, height, null, null, null);
        int index = 0;;
        for( int y = 0; y < height; y++ ) {
            for( int x = 0; x < width; x++ ) {
                writableRaster.setSample(x, y, 0, array[index++]);
            }
        }
        return writableRaster;
    }

    /**
     * Creates a border of novalues.
     * 
     * @param raster the raster to process.
     */
    public static void setNovalueBorder( WritableRaster raster ) {
        int width = raster.getWidth();
        int height = raster.getHeight();

        for( int c = 0; c < width; c++ ) {
            raster.setSample(c, 0, 0, doubleNovalue);
            raster.setSample(c, height - 1, 0, doubleNovalue);
        }
        for( int r = 0; r < height; r++ ) {
            raster.setSample(0, r, 0, doubleNovalue);
            raster.setSample(width - 1, r, 0, doubleNovalue);
        }
    }

    /**
     * Calculates the profile of a raster map between given {@link Coordinate coordinates}.
     * 
     * @param coverage the coverage from which to extract the profile.
     * @param coordinates the coordinates to use to trace the profile.
     * @return the list of {@link ProfilePoint}s.
     * @throws Exception
     */
    public static List<ProfilePoint> doProfile( GridCoverage2D coverage, Coordinate... coordinates ) throws Exception {
        GridGeometry2D gridGeometry = coverage.getGridGeometry();
        RenderedImage renderedImage = coverage.getRenderedImage();
        RandomIter iter = RandomIterFactory.create(renderedImage, null);

        List<ProfilePoint> profilePointsList = doProfile(iter, gridGeometry, coordinates);

        iter.done();
        return profilePointsList;
    }

    /**
     * Calculates the profile of a raster map between given {@link Coordinate coordinates}.
     * 
     * <p>Note that novalues and points outside of the given raster region are 
     * added to the list with a {@link HMConstants#doubleNovalue novalue} elevation.
     * 
     * @param mapIter the {@link RandomIter map iterator}.
     * @param gridGeometry the gridgeometry of the map.
     * @param coordinates the {@link Coordinate}s to create the profile on.
     * @return the list of {@link ProfilePoint}s.
     * @throws TransformException
     */
    public static List<ProfilePoint> doProfile( RandomIter mapIter, GridGeometry2D gridGeometry, Coordinate... coordinates )
            throws TransformException {
        List<ProfilePoint> profilePointsList = new ArrayList<ProfilePoint>();

        GridEnvelope2D gridRange = gridGeometry.getGridRange2D();
        int rows = gridRange.height;
        int cols = gridRange.width;
        AffineTransform gridToCRS = (AffineTransform) gridGeometry.getGridToCRS();
        double xres = XAffineTransform.getScaleX0(gridToCRS);
        double yres = XAffineTransform.getScaleY0(gridToCRS);

        double step = Math.min(xres, yres);

        LineString line = GeometryUtilities.gf().createLineString(coordinates);
        double lineLength = line.getLength();
        LengthIndexedLine indexedLine = new LengthIndexedLine(line);

        double progressive = 0.0;
        GridCoordinates2D gridCoords;
        while( progressive < lineLength + step ) { // run over by a step to make sure we get the
                                                   // last coord back from the extractor
            if (progressive > lineLength) {
                // the last point is the end of the line, at its length
                progressive = lineLength;
            }
            Coordinate c = indexedLine.extractPoint(progressive);
            gridCoords = gridGeometry.worldToGrid(new Position2D(c.x, c.y));
            double value = HMConstants.doubleNovalue;
            if (// envelope2d.contains(c.x, c.y) &&
            isInside(cols - 1, rows - 1, gridCoords)) {
                value = mapIter.getSampleDouble(gridCoords.x, gridCoords.y, 0);
            }
            ProfilePoint profilePoint = new ProfilePoint(progressive, value, c.x, c.y);
            profilePointsList.add(profilePoint);
            progressive = progressive + step;
        }
        return profilePointsList;
    }

    private static boolean isInside( int cols, int rows, GridCoordinates2D gridCoords ) {
        return gridCoords.x >= 0 && gridCoords.x <= cols && gridCoords.y >= 0 && gridCoords.y <= rows;
    }
    /**
     * Utility to tranform row/col to easting/westing.
     * 
     * @param gridGeometry
     * @param x
     * @param y
     * @return the world easting and northing.
     * @throws InvalidGridGeometryException
     * @throws TransformException
     */
    public static Point2D gridToWorld( GridGeometry2D gridGeometry, int x, int y )
            throws InvalidGridGeometryException, TransformException {
        final Point2D worldPosition = new Point2D.Double(x, y);
        gridGeometry.getGridToCRS2D().transform(worldPosition, worldPosition);
        return worldPosition;
    }

    /**
     * Replace the current internal novalue with a given value.
     * 
     * @param renderedImage a {@link RenderedImage}.
     * @param newValue the value to put in instead of the novalue.
     * @return the rendered image with the substituted novalue. 
     */
    public static WritableRaster replaceNovalue( RenderedImage renderedImage, double newValue ) {
        // a writable copy: getData() is not writable for every image
        WritableRaster tmpWR = renderedImage.copyData(null);
        int height = renderedImage.getHeight();
        int width = renderedImage.getWidth();
        for( int y = 0; y < height; y++ ) {
            for( int x = 0; x < width; x++ ) {
                if (isNovalue(tmpWR.getSampleDouble(x, y, 0))) {
                    tmpWR.setSample(x, y, 0, newValue);
                }
            }
        }
        return tmpWR;
    }

    /**
     * Utility method for transforming a geometry ROI into the raster space, using the provided affine transformation.
     * 
     * @param roi a {@link Geometry} in model space.
     * @param mt2d an {@link AffineTransform} that maps from raster to model space. This is already referred to the pixel corner.
     * @return a {@link ROI} suitable for using with JAI.
     * @throws ProcessException in case there are problems with ivnerting the provided {@link AffineTransform}. Very unlikely to happen.
     */
    public static ROI prepareROI( Geometry roi, AffineTransform mt2d ) throws Exception {
        // transform the geometry to raster space so that we can use it as a ROI source
        Geometry rasterSpaceGeometry = JTS.transform(roi, new AffineTransform2D(mt2d.createInverse()));

        // simplify the geometry so that it's as precise as the coverage, excess coordinates
        // just make it slower to determine the point in polygon relationship
        Geometry simplifiedGeometry = DouglasPeuckerSimplifier.simplify(rasterSpaceGeometry, 1);

        // build a shape using a fast point in polygon wrapper
        return new ROIShape(new FastLiteShape(simplifiedGeometry));
    }

    /**
     * Checks if the given path is a GRASS raster file.
     * 
     * <p>Note that there is no check on the existence of the file.
     * 
     * @param path the path to check.
     * @return true if the file is a grass raster.
     */
    public static boolean isGrass( String path ) {
        File file = new File(path);
        File cellFolderFile = file.getParentFile();
        File mapsetFile = cellFolderFile.getParentFile();
        File windFile = new File(mapsetFile, "WIND");
        return cellFolderFile.getName().toLowerCase().equals("cell") && windFile.exists();
    }

    /**
     * Utility method to get col and row of a coordinate from a {@link GridGeometry2D}.
     * 
     * @param coordinate the coordinate to transform.
     * @param gridGeometry the gridgeometry to use.
     * @param point if not <code>null</code>, the row col values are put inside the supplied point's x and y.
     * @return the array with [col, row] or <code>null</code> if something went wrong.
     */
    public static int[] colRowFromCoordinate( Coordinate coordinate, GridGeometry2D gridGeometry, Point point ) {
        try {
            Position pos = new Position2D(coordinate.x, coordinate.y);
            GridCoordinates2D worldToGrid = gridGeometry.worldToGrid(pos);
            if (point != null) {
                point.x = worldToGrid.x;
                point.y = worldToGrid.y;
            }
            return new int[]{worldToGrid.x, worldToGrid.y};
        } catch (InvalidGridGeometryException e) {
            e.printStackTrace();
        } catch (TransformException e) {
            e.printStackTrace();
        }

        point.x = Integer.MAX_VALUE;
        point.y = Integer.MAX_VALUE;
        return null;
    }

    /**
     * Utility method to get the coordinate of a col and row from a {@link GridGeometry2D}.
     * 
     * @param col the col to transform.
     * @param row the row to transform.
     * @param gridGeometry the gridgeometry to use.
     * @return the coordinate or <code>null</code> if something went wrong.
     */
    public static Coordinate coordinateFromColRow( int col, int row, GridGeometry2D gridGeometry ) {
        // in double precision, unlike GridGeometry2D.gridToWorld, that transforms a float point
        // and is up to half a meter off at the northings of the projected crs
        try {
            MathTransform gridToCRS = gridGeometry.getGridToCRS(PixelInCell.CELL_CENTER);
            Position pos = new Position2D();
            gridToCRS.transform(new Position2D(col, row), pos);
            // GridCoordinates2D pos = new GridCoordinates2D(col, row);
            // DirectPosition gridToWorld = gridGeometry.gridToWorld(pos);
            double[] coord = pos.getCoordinate();
            return new Coordinate(coord[0], coord[1]);
        } catch (InvalidGridGeometryException e) {
            e.printStackTrace();
        } catch (TransformException e) {
            e.printStackTrace();
        }
        return null;
    }

    /**
     * Mappes the values of a map (valuesMap) into the valid pixels of the second map (maskMap).
     * 
     * @param valuesMap the map holding the values that are needed in the resulting map.
     * @param maskMap the map to use as mask for the values.
     * @return the map containing the values of the valuesMap, but only in the places in which the maskMap is valid.
     */
    public static GridCoverage2D coverageValuesMapper( GridCoverage2D valuesMap, GridCoverage2D maskMap ) {
        RegionMap valuesRegionMap = getRegionParamsFromGridCoverage(valuesMap);
        int cs = valuesRegionMap.getCols();
        int rs = valuesRegionMap.getRows();
        RegionMap maskRegionMap = getRegionParamsFromGridCoverage(maskMap);
        int tmpcs = maskRegionMap.getCols();
        int tmprs = maskRegionMap.getRows();

        if (cs != tmpcs || rs != tmprs) {
            throw new IllegalArgumentException("The raster maps have to be of equal size to be mapped.");
        }

        RandomIter valuesIter = RandomIterFactory.create(valuesMap.getRenderedImage(), null);
        RandomIter maskIter = RandomIterFactory.create(maskMap.getRenderedImage(), null);
        WritableRaster writableRaster = createWritableRaster(cs, rs, null, null, HMConstants.doubleNovalue);
        WritableRandomIter outIter = RandomIterFactory.createWritable(writableRaster, null);
        try {
            for( int r = 0; r < rs; r++ ) {
                for( int c = 0; c < cs; c++ ) {
                    if (!isNovalue(maskIter.getSampleDouble(c, r, 0))) {
                        // if not nv, put the value from the valueMap in the new map
                        double value = valuesIter.getSampleDouble(c, r, 0);
                        if (!isNovalue(value))
                            outIter.setSample(c, r, 0, value);
                    }
                }
            }
        } finally {
            valuesIter.done();
            maskIter.done();
            outIter.done();
        }

        GridCoverage2D outCoverage = buildCoverage("mapped", writableRaster, maskRegionMap, //$NON-NLS-1$
                valuesMap.getCoordinateReferenceSystem());
        return outCoverage;
    }

    /**
     * Coverage merger.
     * 
     * <p>Values from valuesMap are placed into the onMap coverage, if they are valid.</p>
     * 
     * @param valuesMap the map from which to take teh valid values to place in the output map.
     * @param onMap the base map on which to place the valuesMap values.
     * @return the merged map of valuesMap over onMap.
     */
    public static GridCoverage2D mergeCoverages( GridCoverage2D valuesMap, GridCoverage2D onMap ) {
        RegionMap valuesRegionMap = getRegionParamsFromGridCoverage(valuesMap);
        int cs = valuesRegionMap.getCols();
        int rs = valuesRegionMap.getRows();
        RegionMap onRegionMap = getRegionParamsFromGridCoverage(onMap);
        int tmpcs = onRegionMap.getCols();
        int tmprs = onRegionMap.getRows();

        if (cs != tmpcs || rs != tmprs) {
            throw new IllegalArgumentException("The raster maps have to be of equal size to be mapped.");
        }

        RandomIter valuesIter = RandomIterFactory.create(valuesMap.getRenderedImage(), null);
        WritableRaster outWR = renderedImage2WritableRaster(onMap.getRenderedImage(), false);
        WritableRandomIter outIter = RandomIterFactory.createWritable(outWR, null);

        for( int r = 0; r < rs; r++ ) {
            for( int c = 0; c < cs; c++ ) {
                double value = valuesIter.getSampleDouble(c, r, 0);
                if (!isNovalue(value))
                    outIter.setSample(c, r, 0, value);
            }
        }

        GridCoverage2D outCoverage = buildCoverage("merged", outWR, onRegionMap, valuesMap.getCoordinateReferenceSystem()); //$NON-NLS-1$
        return outCoverage;
    }

    /**
     * Coverage adder.
     *
     * <p>Where gc1 is valid, its values are added to the ones of gc2; elsewhere, and where gc2 is
     * novalue, gc2 is kept.</p>
     *
     * @param gc1 the map of the values to add.
     * @param gc2 the base map.
     * @return the sum of gc1 over gc2.
     */
    public static GridCoverage2D sumCoverages( GridCoverage2D gc1, GridCoverage2D gc2 ) {
        RegionMap gc1RegionMap = getRegionParamsFromGridCoverage(gc1);
        int c1 = gc1RegionMap.getCols();
        int r1 = gc1RegionMap.getRows();
        RegionMap gc2RegionMap = getRegionParamsFromGridCoverage(gc2);
        int c2 = gc2RegionMap.getCols();
        int r2 = gc2RegionMap.getRows();

        if (c1 != c2 || r1 != r2) {
            throw new IllegalArgumentException("The raster maps have to be of equal size to be mapped.");
        }

        RandomIter gc1Iter = RandomIterFactory.create(gc1.getRenderedImage(), null);
        WritableRaster outWR = renderedImage2WritableRaster(gc2.getRenderedImage(), false);
        WritableRandomIter gc2Iter = RandomIterFactory.createWritable(outWR, null);

        double nv1 = HMConstants.getNovalue(gc1);
        double nv2 = HMConstants.getNovalue(gc2);
        for( int r = 0; r < r1; r++ ) {
            for( int c = 0; c < c1; c++ ) {
                double v1 = gc1Iter.getSampleDouble(c, r, 0);
                double v2 = gc2Iter.getSampleDouble(c, r, 0);
                // the novalues of the base map stay novalue
                if (!HMConstants.isNovalue(v1, nv1) && !HMConstants.isNovalue(v2, nv2)) {
                    double newV = v1 + v2;
                    gc2Iter.setSample(c, r, 0, newV);
                }
            }
        }

        GridCoverage2D outCoverage = buildCoverage("merged", outWR, gc2RegionMap, gc1.getCoordinateReferenceSystem());
        return outCoverage;
    }

    /**
     * Calculates the hypsographic curve for the given raster, using the supplied bins.
     * 
     * @param elevationCoverage the elevation raster.
     * @param bins the bins to use.
     * @param pm the monitor.
     * @return the matrix containing the hypsographic curve in [elev, area] pairs per row.
     */
    public static double[][] calculateHypsographic( GridCoverage2D elevationCoverage, int bins, IHMProgressMonitor pm ) {
        if (pm == null) {
            pm = new DummyProgressMonitor();
        }
        RegionMap regionMap = getRegionParamsFromGridCoverage(elevationCoverage);
        int cols = regionMap.getCols();
        int rows = regionMap.getRows();
        double xres = regionMap.getXres();
        double yres = regionMap.getYres();

        /*
         * calculate the maximum and minimum value of the raster data
         */
        RandomIter elevIter = getRandomIterator(elevationCoverage);
        double maxRasterValue = Double.NEGATIVE_INFINITY;
        double minRasterValue = Double.POSITIVE_INFINITY;
        for( int r = 0; r < rows; r++ ) {
            for( int c = 0; c < cols; c++ ) {
                double value = elevIter.getSampleDouble(c, r, 0);
                if (isNovalue(value)) {
                    continue;
                }
                maxRasterValue = max(maxRasterValue, value);
                minRasterValue = min(minRasterValue, value);
            }
        }

        /*
         * subdivide the whole value range in bins and count the number of pixels in each bin
         */
        double binWidth = (maxRasterValue - minRasterValue) / (bins);
        double[] pixelPerBinCount = new double[bins];
        double[] areaAtGreaterElevation = new double[bins];

        pm.beginTask("Performing calculation of hypsographic curve...", rows);
        for( int r = 0; r < rows; r++ ) {
            for( int c = 0; c < cols; c++ ) {
                double value = elevIter.getSampleDouble(c, r, 0);
                if (isNovalue(value)) {
                    continue;
                }
                for( int k = 0; k < pixelPerBinCount.length; k++ ) {
                    double thres = minRasterValue + k * binWidth;
                    if (value >= thres) {
                        pixelPerBinCount[k] = pixelPerBinCount[k] + 1;
                        areaAtGreaterElevation[k] = areaAtGreaterElevation[k] + (yres * xres);
                    }
                }
            }
            pm.worked(1);
        }
        pm.done();

        double[][] hypso = new double[pixelPerBinCount.length][3];
        for( int j = 0; j < hypso.length; j++ ) {
            hypso[j][0] = minRasterValue + (j * binWidth) + (binWidth / 2.0);
            hypso[j][1] = areaAtGreaterElevation[j] / 1000000.0;
        }

        return hypso;
    }

    /**
     * Simple method to get a value from a single band raster.
     * 
     * <p>Note that this method does always return a value. If invalid, a novalue is returned.</p>
     * 
     * @param raster the single band raster.
     * @param col the column.
     * @param row the row.
     * @return the value in the [col, row] of the first band.
     */
    public static double getValue( GridCoverage2D raster, int col, int row ) {
        double[] values = null;
        try {
            values = raster.evaluate(new GridCoordinates2D(col, row), (double[]) null);
        } catch (Exception e) {
            return doubleNovalue;
        }
        return values[0];
    }

    /**
     * Simple method to get a value from a single band raster.
     * 
     * <p>Note that this method does always return a value. If invalid, a novalue is returned.</p>
     * 
     * @param raster
     * @param easting
     * @param northing
     * @return
     */
    public static double getValue( GridCoverage2D raster, double easting, double northing ) {
        double[] values = null;
        try {
            values = raster.evaluate(new Point2D.Double(easting, northing), (double[]) null);
        } catch (Exception e) {
            return doubleNovalue;
        }
        return values[0];
    }

    public static double getValue( GridCoverage2D raster, Coordinate coordinate ) {
        return getValue(raster, coordinate.x, coordinate.y);
    }

    public static GridCoverage2D invert( GridCoverage2D raster, double max ) {
        RegionMap regionMap = CoverageUtilities.getRegionParamsFromGridCoverage(raster);
        int nCols = regionMap.getCols();
        int nRows = regionMap.getRows();

        RandomIter rasterIter = CoverageUtilities.getRandomIterator(raster);

        WritableRaster outWR = CoverageUtilities.createWritableRaster(nCols, nRows, null, null, doubleNovalue);
        WritableRandomIter outIter = RandomIterFactory.createWritable(outWR, null);
        for( int r = 0; r < nRows; r++ ) {
            for( int c = 0; c < nCols; c++ ) {
                double value = rasterIter.getSampleDouble(c, r, 0);
                if (!isNovalue(value)) {
                    outIter.setSample(c, r, 0, max - value);
                }
            }
        }
        GridCoverage2D invertedRaster = CoverageUtilities.buildCoverage("inverted", outWR, regionMap,
                raster.getCoordinateReferenceSystem());
        return invertedRaster;
    }

    /**
     * Checks two rasters for equality of content.
     * 
     * @param wr1 the first raster.
     * @param wr2 the second raster.
     * @return <code>true</code>, if the rasters contain the same values.
     */
    public static boolean equals( WritableRaster wr1, WritableRaster wr2 ) {
        int w1 = wr1.getWidth();
        int h1 = wr1.getHeight();
        int w2 = wr2.getWidth();
        int h2 = wr2.getHeight();

        if (w1 != w2 || h1 != h2) {
            return false;
        }
        for( int c = 0; c < w1; c++ ) {
            for( int r = 0; r < h1; r++ ) {
                double v1 = wr1.getSampleDouble(c, r, 0);
                double v2 = wr2.getSampleDouble(c, r, 0);
                if (isNovalue(v1) && isNovalue(v2)) {
                    continue;
                }
                if (!NumericsUtilities.dEq(v1, v2)) {
                    return false;
                }
            }
        }
        return true;
    }

    public static void writeWorldFiles( GridCoverage2D coverage, String outPath ) throws Exception {
        String ext = ".tfw";
        if (outPath.toLowerCase().endsWith("tif") || outPath.toLowerCase().endsWith("tiff")) {
            ext = ".tfw";
        } else if (outPath.toLowerCase().endsWith("png")) {
            ext = ".pgw";
        } else if (outPath.toLowerCase().endsWith("jpg")) {
            ext = ".jgw";
        } else if (outPath.toLowerCase().endsWith("gif")) {
            ext = ".gfw";
        }

        RegionMap rm = gridGeometry2RegionParamsMap(coverage.getGridGeometry());
        // create tfw
        double dx = (rm.getEast() - rm.getWest()) / rm.getCols();
        double dy = (rm.getNorth() - rm.getSouth()) / rm.getRows();
        StringBuilder sb = new StringBuilder();
        sb.append(dx).append("\n");
        sb.append("0.00000000").append("\n");
        sb.append("0.00000000").append("\n");
        sb.append(-dy).append("\n");
        sb.append(rm.getWest()).append("\n");
        sb.append(rm.getNorth()).append("\n");
        File outFile = new File(outPath);
        String fileName = FileUtilities.getNameWithoutExtention(outFile);
        File folder = outFile.getParentFile();
        File tfwFile = new File(folder, fileName + ext);
        FileUtilities.writeFile(sb.toString(), tfwFile);
        // create prj
        File prjFile = new File(folder, fileName + ".prj");
        FileUtilities.writeFile(coverage.getCoordinateReferenceSystem().toWKT(), prjFile);
    }

    /**
     * Extracts a list of polygons from the cell bounds of a given {@link GridCoverage2D coverage}.
     * 
     * <p><b>Note that the cells are added in a rows 
     * and cols order (for each row evaluate each column).</b></p> 
     * 
     * <p>The userdata of the geometry contains the value of the raster.
     * 
     * @param coverage the coverage to use.
     * @param keepCoordinatePredicate an optional predicate to filter out some of the cells.
     * @return the list of envelope geometries.
     */
    public static List<Polygon> gridcoverageToCellPolygons( GridCoverage2D coverage,
            Predicate<Coordinate> keepCoordinatePredicate, boolean doIncrementalMerge, IHMProgressMonitor pm ) {
        if (pm == null) {
            pm = new DummyProgressMonitor();
        }
        RegionMap regionMap = CoverageUtilities.getRegionParamsFromGridCoverage(coverage);
        double west = regionMap.getWest();
        double north = regionMap.getNorth();
        double xres = regionMap.getXres();
        double yres = regionMap.getYres();
        int cols = regionMap.getCols();
        int rows = regionMap.getRows();

        int everyRows = 1000;

        GeometryFactory gf = GeometryUtilities.gf();
        RandomIter iter = CoverageUtilities.getRandomIterator(coverage);
        List<Geometry> bigPolygons = new ArrayList<Geometry>();
        List<Polygon> polygons = new ArrayList<Polygon>();
        pm.beginTask("Vectorizing raster cells...", rows);
        for( int r = 0; r < rows; r++ ) {
            for( int c = 0; c < cols; c++ ) {
                double w = west + xres * c;
                double e = w + xres;
                double n = north - yres * r;
                double s = n - yres;

                if (keepCoordinatePredicate != null
                        && !keepCoordinatePredicate.test(new Coordinate(w + xres / 2, s + yres / 2))) {
                    continue;
                }

                Coordinate[] coords = new Coordinate[5];
                coords[0] = new Coordinate(w, n);
                coords[1] = new Coordinate(e, n);
                coords[2] = new Coordinate(e, s);
                coords[3] = new Coordinate(w, s);
                coords[4] = new Coordinate(w, n);

                LinearRing linearRing = gf.createLinearRing(coords);
                Polygon polygon = gf.createPolygon(linearRing, null);
                polygons.add(polygon);

                double value = iter.getSampleDouble(c, r, 0);
                polygon.setUserData(value);
            }

            if (doIncrementalMerge && ((r > 0 && r % everyRows == 0) || r == rows - 1)) {
                // merge same value to single geometries to save memory
                Map<Integer, List<Geometry>> collected = polygons.parallelStream()
                        .filter(poly -> ((Number) poly.getUserData()).doubleValue() != HMConstants.doubleNovalue)
                        .collect(Collectors.groupingBy(poly -> ((Number) poly.getUserData()).intValue()));
                pm.message(r + " of " + rows);

                polygons = new ArrayList<Polygon>();
                int size = collected.size();
                int count = 0;
                for( Entry<Integer, List<Geometry>> entry : collected.entrySet() ) {
                    count++;
                    if (count % 10 == 0)
                        pm.message("   -> " + count + " of " + size);
                    Integer basinId = entry.getKey();
                    List<Geometry> value = entry.getValue();
                    Geometry tmpGeom = CascadedPolygonUnion.union(value);
                    for( int i = 0; i < tmpGeom.getNumGeometries(); i++ ) {
                        Polygon geometryN = (Polygon) tmpGeom.getGeometryN(i);
                        geometryN.setUserData(basinId);
                        bigPolygons.add(geometryN);
                    }
                }

            }
            pm.worked(1);
        }
        pm.done();

        if (doIncrementalMerge) {
            polygons = new ArrayList<Polygon>();
            for( Geometry tmpGeom : bigPolygons ) {
                Object userData = tmpGeom.getUserData();
                for( int i = 0; i < tmpGeom.getNumGeometries(); i++ ) {
                    Polygon geometryN = (Polygon) tmpGeom.getGeometryN(i);
                    geometryN.setUserData(userData);
                    polygons.add(geometryN);
                }
            }
        }
        return polygons;
    }

    public static List<Polygon> gridcoverageToValuesAggregatedPolygons( HMRaster raster, IHMProgressMonitor pm )
            throws Exception {
        if (pm == null) {
            pm = new DummyProgressMonitor();
        }
        IHMProgressMonitor _pm = pm;
        int rows = raster.getRows();
        int cols = raster.getCols();
        double xres = raster.getXRes();
        double yres = raster.getYRes();
        double north = raster.getRegionMap().getNorth();
        double west = raster.getRegionMap().getWest();

        GeometryFactory gf = GeometryUtilities.gf();

        List<Geometry> bigPolygons = new ArrayList<Geometry>();

        pm.beginTask("Generate values matrix...", rows);
        double[][] matrix = new double[rows][cols];
        for( int r = 0; r < rows; r++ ) {
            for( int c = 0; c < cols; c++ ) {
                double value = raster.getValue(c, r);
                matrix[r][c] = value;
            }
            pm.worked(1);
        }
        pm.done();

        pm.beginTask("Vectorizing raster cells...", rows);
        IntStream.range(0, rows).parallel().forEach(r -> {
            List<Polygon> polygons = new ArrayList<Polygon>();

            for( int c = 0; c < cols; c++ ) {
                double w = west + xres * c;
                double e = w + xres;
                double n = north - yres * r;
                double s = n - yres;

                Coordinate[] coords = new Coordinate[5];
                coords[0] = new Coordinate(w, n);
                coords[1] = new Coordinate(e, n);
                coords[2] = new Coordinate(e, s);
                coords[3] = new Coordinate(w, s);
                coords[4] = new Coordinate(w, n);

                LinearRing linearRing = gf.createLinearRing(coords);
                Polygon polygon = gf.createPolygon(linearRing, null);
                polygons.add(polygon);
                polygon.setUserData(matrix[r][c]);
            }
            Map<Integer, List<Geometry>> collected = polygons.parallelStream()
                    .filter(poly -> ((Number) poly.getUserData()).doubleValue() != HMConstants.doubleNovalue)
                    .collect(Collectors.groupingBy(poly -> ((Number) poly.getUserData()).intValue()));
            polygons = new ArrayList<Polygon>();
            for( Entry<Integer, List<Geometry>> entry : collected.entrySet() ) {
                Integer basinId = entry.getKey();
                List<Geometry> value = entry.getValue();
                Geometry tmpGeom = CascadedPolygonUnion.union(value);

                synchronized (bigPolygons) {
                    for( int i = 0; i < tmpGeom.getNumGeometries(); i++ ) {
                        Polygon geometryN = (Polygon) tmpGeom.getGeometryN(i);
                        geometryN.setUserData(basinId);
                        bigPolygons.add(geometryN);
                    }
                }
            }

            _pm.worked(1);
        });
        pm.done();

        // final aggregation
        Map<Integer, List<Geometry>> finalAggregated = bigPolygons.parallelStream()
                .filter(poly -> ((Number) poly.getUserData()).doubleValue() != HMConstants.doubleNovalue)
                .collect(Collectors.groupingBy(poly -> ((Number) poly.getUserData()).intValue()));

        List<Polygon> polygons = new ArrayList<Polygon>();

        pm.beginTask("Aggregating polygons...", finalAggregated.size());
        for( Entry<Integer, List<Geometry>> item : finalAggregated.entrySet() ) {
            List<Geometry> geoms = item.getValue();
            Geometry union = CascadedPolygonUnion.union(geoms);
            int id = item.getKey();

            for( int i = 0; i < union.getNumGeometries(); i++ ) {
                Polygon geometryN = (Polygon) union.getGeometryN(i);
                geometryN.setUserData(id);
                polygons.add(geometryN);
            }
            pm.worked(1);
        }
        pm.done();

        return polygons;
    }

    /**
     * Extracts the positions and values of a polygon mapped on a raster(rasterization).
     * 
     * <p><b>Bound checks (polygon completely covering the raster) need to be
     * made before running this method.</b></p>
     * 
     * @param coverageIterator the raster from which to extract the values.
     * @param cols the cols of the raster.
     * @param rows the rows of the raster.
     * @param xRes the resolution of the raster.
     * @param gridGeometry the {@link GridGeometry2D} of the raster.
     * @param polygon the polygon to extract.
     * @param defaultValue a defaultvalue in case no raster is supplied.
     * @return the list of coordinates, with the z values set to the raster or default value.
     * @throws Exception
     */
    public static List<Coordinate> extractPolygonOnCoverage( RandomIter coverageIterator, int cols, int rows, double xRes,
            GridGeometry2D gridGeometry, Polygon polygon, double defaultValue ) throws Exception {
        GeometryFactory gf = GeometryUtilities.gf();
        PreparedGeometry preparedGeometry = PreparedGeometryFactory.prepare(polygon);
        double delta = xRes / 4.0;

        List<Coordinate> coordinatesList = new ArrayList<Coordinate>();

        for( int r = 0; r < rows; r++ ) {
            // do scan line to fill the polygon
            Coordinate west = coordinateFromColRow(0, r, gridGeometry);
            Coordinate east = coordinateFromColRow(cols - 1, r, gridGeometry);
            LineString line = gf.createLineString(new Coordinate[]{west, east});
            if (preparedGeometry.intersects(line)) {
                Geometry internalLines = polygon.intersection(line);
                int lineNums = internalLines.getNumGeometries();
                for( int l = 0; l < lineNums; l++ ) {
                    Coordinate[] coords = internalLines.getGeometryN(l).getCoordinates();
                    if (coords.length == 2) {
                        for( int j = 0; j < coords.length; j = j + 2 ) {
                            Coordinate startC = new Coordinate(coords[j].x + delta, coords[j].y);
                            Coordinate endC = new Coordinate(coords[j + 1].x - delta, coords[j + 1].y);

                            Position2D startDP;
                            Position2D endDP;
                            if (startC.x < endC.x) {
                                startDP = new Position2D(startC.x, startC.x);
                                endDP = new Position2D(endC.x, endC.x);
                            } else {
                                startDP = new Position2D(endC.x, endC.x);
                                endDP = new Position2D(startC.x, startC.x);
                            }
                            GridCoordinates2D startGridCoord = gridGeometry.worldToGrid(startDP);
                            GridCoordinates2D endGridCoord = gridGeometry.worldToGrid(endDP);

                            /*
                             * the part in between has to be filled
                             */
                            for( int k = startGridCoord.x; k <= endGridCoord.x; k++ ) {
                                double v = defaultValue;
                                if (coverageIterator != null) {
                                    v = coverageIterator.getSampleDouble(k, r, 0);
                                }
                                Coordinate coordinate = coordinateFromColRow(k, r, gridGeometry);
                                coordinate.z = v;
                                coordinatesList.add(coordinate);
                            }
                        }
                    } else {
                        if (coords.length == 1) {
                            throw new ModelsIOException(
                                    MessageFormat.format("Found a cusp in: {0}/{1}", coords[0].x, coords[0].y),
                                    "FeatureUtilities");
                        } else {
                            throw new ModelsIOException(MessageFormat
                                    .format("Found intersection with more than 2 points in: {0}/{1}", coords[0].x, coords[0].y),
                                    "FeatureUtilities");
                        }
                    }
                }

            }
        }

        return coordinatesList;
    }

    /**
     * Get the novalue defined for the raster.
     * 
     * @param raster 
     * @return the novalue or null if none defined.
     */
    /**
     * Get the GDAL name of a data type, as used in VRT files and by gdalinfo.
     *
     * @param dataType a {@link DataBuffer} data type.
     * @return the GDAL name of the data type, as Float32.
     * @throws IllegalArgumentException for the data types GDAL has no name for.
     */
    public static String getGdalDataTypeName( int dataType ) {
        switch( dataType ) {
        case DataBuffer.TYPE_BYTE:
            return "Byte";
        case DataBuffer.TYPE_USHORT:
            return "UInt16";
        case DataBuffer.TYPE_SHORT:
            return "Int16";
        case DataBuffer.TYPE_INT:
            return "Int32";
        case DataBuffer.TYPE_FLOAT:
            return "Float32";
        case DataBuffer.TYPE_DOUBLE:
            return "Float64";
        default:
            throw new IllegalArgumentException("Data type without a GDAL name: " + dataType);
        }
    }

    public static Double getNovalue( GridCoverage2D raster ) {
        NoDataContainer noDataProperty = org.geotools.coverage.util.CoverageUtilities.getNoDataProperty(raster);
        if (noDataProperty != null) {
            double noValue = noDataProperty.getAsSingleValue();
            return noValue;
        }
        return null;
    }

}
