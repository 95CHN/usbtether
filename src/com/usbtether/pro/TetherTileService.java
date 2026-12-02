package com.usbtether.pro;

import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * 控制中心磁贴：
 *  - 单击：请求开启 USB 网络共享；
 *  - 长按：由系统按 QS_TILE_PREFERENCES 启动 MainActivity（标准行为，部分 ROM 可能不响应）。
 */
public class TetherTileService extends TileService {

    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
        TetherCore.detectTetherStateAsync((on, ip) -> handler.postDelayed(this::updateTile, 150));
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean active = UsbState.tetherActive();
        if (!active) {
            TetherService.requestEnable(this, "控制中心磁贴");
            TetherCore.detectTetherStateAsync((on, ip) -> updateTile());
            handler.postDelayed(this::updateTile, 1200);
            handler.postDelayed(this::updateTile, 3000);
            handler.postDelayed(this::updateTile, 6000);
        } else {
            updateTile();
        }
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        updateTile();
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        boolean on = UsbState.tetherActive();
        tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(getString(R.string.tile_label));
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                tile.setSubtitle(on ? "已开启" : "点击开启");
            }
            if (Build.VERSION.SDK_INT >= 33) {
                tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile));
            }
        } catch (Throwable ignored) {
        }
        tile.updateTile();
    }
}
