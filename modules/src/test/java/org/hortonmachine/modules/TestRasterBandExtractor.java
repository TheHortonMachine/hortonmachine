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
package org.hortonmachine.modules;

import java.awt.image.DataBuffer;
import java.awt.image.PixelInterleavedSampleModel;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.imagen.media.range.NoDataContainer;
import org.geotools.coverage.grid.GridCoverage2D;
import org.geotools.coverage.grid.GridCoverageFactory;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.hortonmachine.gears.io.rasterreader.OmsRasterReader;
import org.hortonmachine.gears.io.rasterwriter.OmsRasterWriter;
import org.hortonmachine.gears.libs.modules.HMRaster;
import org.hortonmachine.gears.utils.coverage.CoverageUtilities;
import org.hortonmachine.gears.utils.files.FileUtilities;

/**
 * Test for {@link RasterBandExtractor}, writing the bands to files.
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public class TestRasterBandExtractor extends HMTestCase {
    private static final int COLS = 20;
    private static final int ROWS = 15;
    private static final int BANDS = 4;
    private static final double NOVALUE = -9999.0;

    private File folder;
    private File tif;

    @Override
    protected void setUp() throws Exception {
        folder = FileUtilities.createTemporaryFolder("bandextract");
        tif = new File(folder, "multi.tif");
        OmsRasterWriter.writeRaster(tif.getAbsolutePath(), createMultibandCoverage());
    }

    @Override
    protected void tearDown() throws Exception {
        FileUtilities.deleteFileOrDir(folder);
    }

    public void testDryRunWritesNothing() throws Exception {
        int filesBefore = folder.listFiles().length;

        RasterBandExtractor extractor = new RasterBandExtractor();
        extractor.inRaster = tif.getAbsolutePath();
        extractor.doDryRun = true;
        extractor.process();

        assertEquals(filesBefore, folder.listFiles().length);
    }

    public void testSelectedBandsNextToInput() throws Exception {
        extract("2,4", null);

        for( int band = 1; band <= BANDS; band++ ) {
            File out = new File(folder, "multi_b" + band + ".tif");
            if (band == 2 || band == 4) {
                checkBandFile(out, band);
            } else {
                assertFalse(out.getName(), out.exists());
            }
        }
    }

    public void testAllBandsToOutputFolder() throws Exception {
        File outFolder = new File(folder, "out/sub");

        extract(null, outFolder);

        for( int band = 1; band <= BANDS; band++ ) {
            checkBandFile(new File(outFolder, "multi_b" + band + ".tif"), band);
        }
    }

    private void extract( String bands, File outFolder ) throws Exception {
        RasterBandExtractor extractor = new RasterBandExtractor();
        extractor.inRaster = tif.getAbsolutePath();
        extractor.pBands = bands;
        extractor.outFolder = outFolder == null ? null : outFolder.getAbsolutePath();
        extractor.process();
    }

    private void checkBandFile( File file, int band ) throws Exception {
        assertTrue(file.getName(), file.exists());
        GridCoverage2D read = OmsRasterReader.readRaster(file.getAbsolutePath());
        assertEquals(1, read.getNumSampleDimensions());
        assertEquals(NOVALUE, CoverageUtilities.getNovalue(read), DELTA);
        try (HMRaster raster = HMRaster.fromGridCoverage(read)) {
            assertEquals(COLS, raster.getCols());
            assertEquals(ROWS, raster.getRows());
            for( int r = 0; r < ROWS; r++ ) {
                for( int c = 0; c < COLS; c++ ) {
                    assertEquals("band " + band + " at " + c + "/" + r, value(c, r, band - 1), raster.getValue(c, r), DELTA);
                }
            }
        }
    }

    private static double value( int col, int row, int band ) {
        return 1000.0 * (band + 1) + row * COLS + col;
    }

    private static GridCoverage2D createMultibandCoverage() {
        int[] offsets = new int[BANDS];
        for( int b = 0; b < BANDS; b++ ) {
            offsets[b] = b;
        }
        WritableRaster raster = Raster.createWritableRaster(
                new PixelInterleavedSampleModel(DataBuffer.TYPE_FLOAT, COLS, ROWS, BANDS, COLS * BANDS, offsets), null);
        for( int r = 0; r < ROWS; r++ ) {
            for( int c = 0; c < COLS; c++ ) {
                for( int b = 0; b < BANDS; b++ ) {
                    raster.setSample(c, r, b, value(c, r, b));
                }
            }
        }
        ReferencedEnvelope envelope = new ReferencedEnvelope(600000, 600000 + COLS * 5, 5000000, 5000000 + ROWS * 5,
                HMTestMaps.crs);
        GridCoverageFactory factory = new GridCoverageFactory();
        GridCoverage2D coverage = factory.create("multiband", raster, envelope);
        Map<String, Object> properties = new HashMap<>();
        properties.put(NoDataContainer.GC_NODATA, new NoDataContainer(NOVALUE));
        return factory.create("multiband", coverage.getRenderedImage(), coverage.getEnvelope(), null, null, properties);
    }
}
