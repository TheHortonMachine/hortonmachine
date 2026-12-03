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
package org.hortonmachine.gears.modules.r.bandextractor;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.geotools.coverage.GridSampleDimension;
import org.geotools.coverage.grid.GridCoverage2D;
import org.hortonmachine.gears.io.rasterreader.OmsRasterReader;
import org.hortonmachine.gears.libs.exceptions.ModelsIllegalargumentException;
import org.hortonmachine.gears.libs.modules.HMConstants;
import org.hortonmachine.gears.libs.modules.HMModel;
import org.hortonmachine.gears.libs.modules.HMRaster;
import org.hortonmachine.gears.libs.modules.hmraster.HMMBRaster;
import org.hortonmachine.gears.utils.StringUtilities;
import org.hortonmachine.gears.utils.coverage.CoverageUtilities;

import oms3.annotations.Author;
import oms3.annotations.Description;
import oms3.annotations.Documentation;
import oms3.annotations.Execute;
import oms3.annotations.Finalize;
import oms3.annotations.In;
import oms3.annotations.Initialize;
import oms3.annotations.Keywords;
import oms3.annotations.Label;
import oms3.annotations.License;
import oms3.annotations.Name;
import oms3.annotations.Out;
import oms3.annotations.Status;
import oms3.annotations.UI;

@Description(OmsRasterBandExtractor.DESCRIPTION)
@Documentation(OmsRasterBandExtractor.DOCUMENTATION)
@Author(name = OmsRasterBandExtractor.AUTHORNAMES, contact = OmsRasterBandExtractor.AUTHORCONTACTS)
@Keywords(OmsRasterBandExtractor.KEYWORDS)
@Label(OmsRasterBandExtractor.LABEL)
@Name(OmsRasterBandExtractor.NAME)
@Status(OmsRasterBandExtractor.STATUS)
@License(OmsRasterBandExtractor.LICENSE)
public class OmsRasterBandExtractor extends HMModel {

    @Description(inRaster_DESCRIPTION)
    @UI(HMConstants.FILEIN_UI_HINT_RASTER)
    @In
    public String inRaster;

    @Description(pBands_DESCRIPTION)
    @In
    public String pBands;

    @Description(doDryRun_DESCRIPTION)
    @In
    public boolean doDryRun = false;

    @Description(outRaster_DESCRIPTION)
    @Out
    public GridCoverage2D outRaster;

    @Description(outBandIndex_DESCRIPTION)
    @Out
    public Integer outBandIndex;

    public static final String DESCRIPTION = "Extracts the bands of a multiband raster one by one, as single band rasters.";
    public static final String DOCUMENTATION = """
            Run it first with the dry run flag to list the bands of the raster, with their number, name, data type and novalue, without extracting anything.

            Then choose the bands to extract by their number, starting from 1 as in GDAL and QGIS, as a comma separated list that can contain ranges, as 1,3,5-8. Without bands all of them are extracted.

            The bands are given one at each run, with their number, while there are bands left. They are views on the input raster, read tile by tile when they are used, so also rasters larger than the available memory can be split. The input is released at the end of the iteration.

            The scripting module writes each band as a GeoTIFF named as the input with the band number appended, as image_b3.tif for the third band of image.tif, in the output folder or, if that is not set, next to the input. Existing files with the same name are replaced.
            """;
    public static final String KEYWORDS = "Raster, Band, Multiband, Extract, Split, GeoTIFF";
    public static final String LABEL = HMConstants.RASTERPROCESSING;
    public static final String NAME = "rbandextract";
    public static final int STATUS = Status.EXPERIMENTAL;
    public static final String LICENSE = "General Public License Version 3 (GPLv3)";
    public static final String AUTHORNAMES = "Andrea Antonello";
    public static final String AUTHORCONTACTS = "https://g-ant.eu";
    public static final String inRaster_DESCRIPTION = "The multiband raster to extract the bands from.";
    public static final String pBands_DESCRIPTION = "The numbers of the bands to extract, starting from 1, as a comma separated list with optional ranges, as 1,3,5-8. If not set, all bands are extracted.";
    public static final String doDryRun_DESCRIPTION = "If true, only list the bands of the raster, without extracting them.";
    public static final String outRaster_DESCRIPTION = "The current extracted band.";
    public static final String outBandIndex_DESCRIPTION = "The number of the current extracted band, starting from 1.";

    private GridCoverage2D inCoverage;
    private Iterator<Integer> bandsIterator;

    @Initialize
    public void initProcess() throws Exception {
        if (inCoverage != null) {
            return;
        }
        checkNull(inRaster);
        File inFile = new File(inRaster).getAbsoluteFile();
        if (!inFile.exists()) {
            throw new ModelsIllegalargumentException("The input raster doesn't exist: " + inRaster, this, pm);
        }

        inCoverage = OmsRasterReader.readRaster(inFile.getAbsolutePath());
        // all the bands of the raster
        int bandsCount = HMMBRaster.fromGridCoverage(inCoverage).getBandsCount();
        if (doDryRun) {
            listBands(bandsCount);
            close();
            doProcess = false;
            return;
        }

        // the bands chosen for the extraction
        List<Integer> selectedBands = getSelectedBands(bandsCount);
        bandsIterator = selectedBands.iterator();
        doProcess = bandsIterator.hasNext();
        pm.beginTask("Extracting " + selectedBands.size() + " of " + bandsCount + " bands...", selectedBands.size());
    }

    @Execute
    public void process() throws Exception {
        if (bandsIterator == null || !bandsIterator.hasNext()) {
            outRaster = null;
            outBandIndex = null;
            doProcess = false;
            return;
        }
        if (pm.isCanceled()) {
            doProcess = false;
            return;
        }
        outBandIndex = bandsIterator.next();
        outRaster = HMRaster.extractBand(inCoverage, outBandIndex - 1);
        pm.worked(1);
        doProcess = bandsIterator.hasNext();
        if (!doProcess) {
            pm.done();
        }
    }

    /**
     * Release the input raster. Call it once the last band has been used, since the bands are views on it.
     */
    @Finalize
    public void close() {
        if (inCoverage != null) {
            inCoverage.dispose(true);
            inCoverage = null;
        }
        bandsIterator = null;
    }

    private List<Integer> getSelectedBands( int bandsCount ) {
        if (pBands == null || pBands.isBlank()) {
            List<Integer> all = new ArrayList<>();
            for( int b = 1; b <= bandsCount; b++ ) {
                all.add(b);
            }
            return all;
        }
        List<Integer> selectedBands;
        try {
            selectedBands = StringUtilities.parseIntegerSequence(pBands);
        } catch (IllegalArgumentException e) {
            throw new ModelsIllegalargumentException(e.getMessage(), this, pm);
        }
        if (selectedBands.isEmpty() || selectedBands.get(0) < 1 || selectedBands.get(selectedBands.size() - 1) > bandsCount) {
            throw new ModelsIllegalargumentException(
                    "The bands " + pBands + " are not available, the raster has bands from 1 to " + bandsCount, this, pm);
        }
        return selectedBands;
    }

    private void listBands( int bandsCount ) {
        String dataType = CoverageUtilities.getGdalDataTypeName(inCoverage.getRenderedImage().getSampleModel().getDataType());
        Double coverageNovalue = CoverageUtilities.getNovalue(inCoverage);
        pm.message("Bands of " + new File(inRaster).getName() + ": " + bandsCount);
        for( int i = 0; i < bandsCount; i++ ) {
            GridSampleDimension sampleDimension = inCoverage.getSampleDimension(i);
            String name = sampleDimension.getDescription() != null ? sampleDimension.getDescription().toString() : "";
            double[] noData = sampleDimension.getNoDataValues();
            Double novalue = noData != null && noData.length > 0 ? Double.valueOf(noData[0]) : coverageNovalue;
            pm.message("  band " + (i + 1) + ": name=" + name + ", type=" + dataType + ", novalue="
                    + (novalue != null ? novalue : "none"));
        }
    }
}
