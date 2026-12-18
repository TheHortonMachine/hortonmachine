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
package org.hortonmachine.gears.io.stac.assets.handlers;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import org.geotools.data.simple.SimpleFeatureCollection;
import org.hortonmachine.gears.io.geoparquet.HMGeoParquet;
import org.hortonmachine.gears.io.stac.HMStacAsset;
import org.hortonmachine.gears.io.stac.HMStacUtils;
import org.hortonmachine.gears.io.stac.assets.IHMStacAssetHandler;
import org.hortonmachine.gears.io.stac.auth.HMStacAccess;
import org.hortonmachine.gears.libs.monitor.IHMProgressMonitor;

/**
 * Handler of the GeoParquet assets.
 *
 * <p>Differently from the other vector handlers, the assets are read in place where possible, without
 * downloading them: DuckDB reads only the parts of the file it needs through range requests, as the row
 * groups matching a bbox filter. This is possible for the http(s) and local assets and for the s3 objects of
 * public buckets, read through their https address. The assets that need authentication are downloaded
 * first.</p>
 *
 * <p>Only GeoParquet in lon/lat WGS84 (OGC:CRS84) is supported for now, see {@link HMGeoParquet}.</p>
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public class GeoParquetHandler implements IHMStacAssetHandler {
    /**
     * The media types of the parquet assets, matched as part of the asset type: the registered
     * <code>application/vnd.apache.parquet</code> and the older <code>application/x-parquet</code>.
     */
    public final static String[] ACCEPTED_TYPES = {"application/vnd.apache.parquet", "application/x-parquet",
            "application/parquet"};

    private HMStacAsset asset;
    private boolean supported = false;
    private String assetUrl;

    @Override
    public void initialize( HMStacAsset asset ) throws IOException {
        this.asset = asset;
        this.assetUrl = asset.getAssetNode().get("href").stringValue(null);
        if (asset.getType() == null) {
            // assets without type: by the extension of the file
            supported = HMStacUtils.hasExtension(assetUrl, ".parquet", ".geoparquet");
        } else {
            String type = asset.getType().toLowerCase();
            for( String acceptedType : ACCEPTED_TYPES ) {
                if (type.contains(acceptedType)) {
                    supported = true;
                    break;
                }
            }
        }
    }

    private void checkSupported() {
        if (!supported) {
            throw new UnsupportedOperationException("Asset type " + asset.getType() + " is not supported by GeoParquet Handler.");
        }
    }

    @Override
    public HMStacAsset getAsset() {
        return asset;
    }

    @Override
    public String getAssetUrl() {
        return assetUrl;
    }

    @Override
    public boolean supports() {
        return supported;
    }

    /**
     * @return the address the asset can be read from in place, as a local path or an http(s) url, or
     *          <code>null</code> if it needs authentication and has to be downloaded.
     */
    public String getStreamingUrl() {
        String href = assetUrl;
        if (href == null || href.isBlank()) {
            return null;
        }
        href = href.trim();
        // the fragment is not part of the address of the object, and would be taken as type name
        int fragment = href.indexOf('#');
        if (fragment >= 0) {
            href = href.substring(0, fragment);
        }
        HMStacAccess access = asset.getAccess();
        if (access != null && access.isAuthenticated(href)) {
            return null;
        }
        if (HMStacAccess.isS3Scheme(href)) {
            // public buckets, through their https address
            if (access == null) {
                access = new HMStacAccess();
            }
            return access.toHttpUrl(href, asset.getStorageEndpoint(), asset.getStorageRegion());
        }
        if (href.startsWith("file:")) {
            return Paths.get(URI.create(href)).toFile().getAbsolutePath();
        }
        return href;
    }

    /**
     * Open the asset, in place if possible, else after downloading it.
     *
     * @param monitor the progress monitor of the download.
     * @return the open data, to be closed after use.
     * @throws IllegalArgumentException if the data is not in OGC:CRS84.
     * @throws Exception if the asset can't be read.
     */
    public HMGeoParquet open( IHMProgressMonitor monitor ) throws Exception {
        checkSupported();
        String url = getStreamingUrl();
        if (url == null) {
            url = download(monitor).getAbsolutePath();
        }
        return HMGeoParquet.open(url);
    }

    private File download( IHMProgressMonitor monitor ) throws Exception {
        File tempFile = File.createTempFile("stac_asset_", ".parquet");
        tempFile.deleteOnExit();
        downloadAsset(tempFile.getAbsolutePath(), monitor);
        return tempFile;
    }

    /**
     * {@inheritDoc}
     *
     * <p>As {@link SimpleFeatureCollection} the features are read lazily from the data opened in place, which
     * stays open, as for {@link org.hortonmachine.gears.io.vectorreader.OmsVectorReader}. As {@link File} the
     * asset is downloaded.</p>
     */
    @Override
    public <T> T read( Class<T> targetType, IHMProgressMonitor monitor ) throws Exception {
        checkSupported();
        if (targetType.isAssignableFrom(SimpleFeatureCollection.class)) {
            try {
                return targetType.cast(open(monitor).read(null));
            } catch (IllegalArgumentException e) {
                if (monitor != null) {
                    monitor.errorMessage("Unable to read the GeoParquet asset " + asset.getId() + ": " + e.getMessage());
                }
                return null;
            }
        } else if (targetType.isAssignableFrom(File.class)) {
            return targetType.cast(download(monitor));
        }
        return null;
    }

    @Override
    public <T> Map<String, T> readAll( Class<T> targetType, IHMProgressMonitor monitor ) throws Exception {
        // a single feature type
        Map<String, T> objectsMap = new HashMap<>();
        T result = read(targetType, monitor);
        if (result != null) {
            objectsMap.put(asset.getId(), result);
        }
        return objectsMap;
    }
}
