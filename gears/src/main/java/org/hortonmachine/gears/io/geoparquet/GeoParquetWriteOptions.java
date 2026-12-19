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

import java.util.List;
import java.util.Locale;

/**
 * How GeoParquet data is written by {@link HMGeoParquet#write(org.geotools.data.simple.SimpleFeatureCollection, String,
 * org.hortonmachine.gears.io.stac.auth.HMS3Authentication, GeoParquetWriteOptions)}.
 *
 * <p>Developed with the assistance of an AI coding agent;
 * design, review and validation by the author.</p>
 *
 * @param sorted if the features are sorted along a Hilbert curve of the centers of their envelopes, so that the
 *          features near in space are in the same row groups, whose bbox statistics then let the readers skip
 *          most of the file for a small area.
 * @param rowGroupSize the number of features of a row group, the unit the readers skip or read: smaller groups
 *          skip better, larger ones compress better. DuckDB rounds it up to a multiple of 2048.
 * @param compression the compression of the columns: zstd, snappy, gzip, lz4, brotli or uncompressed.
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public record GeoParquetWriteOptions( boolean sorted, int rowGroupSize, String compression ) {

    /** The row group size of the defaults, as GDAL writes. */
    public static final int DEFAULT_ROW_GROUP_SIZE = 65536;

    private static final List<String> COMPRESSIONS = List.of("zstd", "snappy", "gzip", "lz4", "brotli", "uncompressed");

    public GeoParquetWriteOptions {
        if (rowGroupSize < 1) {
            throw new IllegalArgumentException("The row group size needs to be positive: " + rowGroupSize);
        }
        compression = compression == null ? "zstd" : compression.trim().toLowerCase(Locale.ROOT);
        if (!COMPRESSIONS.contains(compression)) {
            throw new IllegalArgumentException("Unknown compression " + compression + ", supported are: " + COMPRESSIONS);
        }
    }

    /**
     * @return the defaults: sorted, row groups of {@value #DEFAULT_ROW_GROUP_SIZE} features, zstd.
     */
    public static GeoParquetWriteOptions defaults() {
        return new GeoParquetWriteOptions(true, DEFAULT_ROW_GROUP_SIZE, "zstd");
    }
}
