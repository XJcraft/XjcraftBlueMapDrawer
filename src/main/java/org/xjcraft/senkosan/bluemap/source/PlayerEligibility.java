package org.xjcraft.senkosan.bluemap.source;

import org.jim.bukkit.audit.PlayerMeta;
import org.jim.bukkit.audit.Status;

/**
 * 判断一个 PlayerMeta 是否应参与地图绘制。
 * 与 ApplyHelper.isApply(String) 语义等价，但复用调用方已经取到的 PlayerMeta，避免重复查询。
 */
final class PlayerEligibility {

    private PlayerEligibility() {
    }

    static boolean isEligible(PlayerMeta meta) {
        return meta != null && meta.getStatus() != Status.UNAPPLIED;
    }
}
