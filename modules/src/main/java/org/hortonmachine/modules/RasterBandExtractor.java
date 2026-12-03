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

import java.io.File;

import org.hortonmachine.gears.libs.exceptions.ModelsIllegalargumentException;
import org.hortonmachine.gears.libs.modules.HMConstants;
import org.hortonmachine.gears.libs.modules.HMModel;
import org.hortonmachine.gears.modules.r.bandextractor.OmsRasterBandExtractor;
import org.hortonmachine.gears.utils.files.FileUtilities;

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

@Description("Extracts the bands of a multiband raster into single band GeoTIFFs.")
@Documentation(OmsRasterBandExtractor.DOCUMENTATION)
@Author(name = OmsRasterBandExtractor.AUTHORNAMES, contact = OmsRasterBandExtractor.AUTHORCONTACTS)
@Keywords(OmsRasterBandExtractor.KEYWORDS)
@Label(OmsRasterBandExtractor.LABEL)
@Name("_" + OmsRasterBandExtractor.NAME)
@Status(OmsRasterBandExtractor.STATUS)
@License(OmsRasterBandExtractor.LICENSE)
public class RasterBandExtractor extends HMModel {

    @Description(OmsRasterBandExtractor.inRaster_DESCRIPTION)
    @UI(HMConstants.FILEIN_UI_HINT_RASTER)
    @In
    public String inRaster;

    @Description(OmsRasterBandExtractor.pBands_DESCRIPTION)
    @In
    public String pBands;

    @Description(OmsRasterBandExtractor.doDryRun_DESCRIPTION)
    @In
    public boolean doDryRun = false;

    @Description("The optional folder to write the extracted bands to. If not set, they are written next to the input.")
    @UI(HMConstants.FOLDEROUT_UI_HINT)
    @In
    public String outFolder;

    @Execute
    public void process() throws Exception {
        checkNull(inRaster);
        File inFile = new File(inRaster).getAbsoluteFile();

        OmsRasterBandExtractor extractor = new OmsRasterBandExtractor();
        extractor.pm = pm;
        extractor.inRaster = inFile.getAbsolutePath();
        extractor.pBands = pBands;
        extractor.doDryRun = doDryRun;
        try {
            extractor.initProcess();
            if (!extractor.doProcess) {
                return;
            }

            File folder = outFolder == null || outFolder.isBlank() ? inFile.getParentFile() : new File(outFolder).getAbsoluteFile();
            if (!folder.exists() && !folder.mkdirs()) {
                throw new ModelsIllegalargumentException("Unable to create the output folder: " + folder, this, pm);
            }
            String baseName = FileUtilities.getNameWithoutExtention(inFile);
            while( extractor.doProcess ) {
                extractor.process();
                if (extractor.outRaster == null) {
                    break;
                }
                File outFile = new File(folder, baseName + "_b" + extractor.outBandIndex + "." + HMConstants.GEOTIF);
                if (outFile.equals(inFile)) {
                    throw new ModelsIllegalargumentException("The band would replace the input: " + outFile, this, pm);
                }
                dumpRaster(extractor.outRaster, outFile.getAbsolutePath());
            }
        } finally {
            extractor.close();
        }
    }
}
