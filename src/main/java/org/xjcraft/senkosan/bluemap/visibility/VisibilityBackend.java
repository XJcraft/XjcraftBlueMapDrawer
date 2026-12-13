package org.xjcraft.senkosan.bluemap.visibility;

import java.util.UUID;

/**
 * 把「隐藏/显示」应用到 BlueMap 的能力抽象。解耦后便于降级与测试。
 */
public interface VisibilityBackend {

    void setHidden(UUID playerId, boolean hidden);

    /**
     * 把当前隐藏集合落盘。BlueMap 的 save() 会全量保存地图，批量改动后调用一次即可。
     */
    default void flush() {
    }

    /**
     * 后端是否真的能把隐藏状态应用到 BlueMap。false 时命令层必须给出失败提示，不能谎报成功。
     */
    default boolean available() {
        return true;
    }

    /**
     * {@link #available()} 为 false 时的原因，可用时返回 null。
     */
    default String unavailableReason() {
        return null;
    }
}
