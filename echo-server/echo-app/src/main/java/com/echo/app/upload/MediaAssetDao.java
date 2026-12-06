package com.echo.app.upload;

import com.echo.port.model.MediaAsset;

import java.util.Optional;

/** media_asset 的读写（M1 独有，别的模块只读）。 */
public interface MediaAssetDao {

    Optional<MediaAsset> findBySha256(String sha256);

    Optional<MediaAsset> findById(String id);

    void insert(MediaAsset asset);

    void updateStatus(String id, String status);
}