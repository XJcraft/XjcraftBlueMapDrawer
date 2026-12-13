package org.xjcraft.senkosan.bluemap.visibility;

import de.bluecolored.bluemap.bukkit.BukkitPlugin;
import de.bluecolored.bluemap.common.plugin.Plugin;
import de.bluecolored.bluemap.common.plugin.PluginState;
import org.xjcraft.senkosan.bluemap.utils.Log;

import java.util.UUID;

/**
 * 通过 BlueMap 内部实现类隐藏玩家。内部 API 无兼容性承诺，所有调用都做兜底。
 *
 * <p>不缓存 {@link PluginState}：`/bluemap reload` 会通过 {@code Plugin.load()} 重新赋值该字段
 * （Plugin 实例本身不变），缓存会让后续写入落到已被丢弃的对象上。每次调用只做一次字段读取。
 */
public final class BlueMapVisibilityBackend implements VisibilityBackend {

    public static boolean isSupported() {
        try {
            Plugin plugin = BukkitPlugin.getInstance().getPlugin();
            if (plugin == null || plugin.getPluginState() == null) {
                return false;
            }
            // 确认方法真实存在，避免旧版本上到首次 /xjb hide 才失败
            PluginState.class.getMethod("addHiddenPlayer", UUID.class);
            PluginState.class.getMethod("removeHiddenPlayer", UUID.class);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void setHidden(UUID playerId, boolean hidden) {
        try {
            PluginState state = state();
            if (hidden) {
                state.addHiddenPlayer(playerId);
            } else {
                state.removeHiddenPlayer(playerId);
            }
            flush();
        } catch (Throwable t) {
            Log.warning("同步在线玩家可见性到 BlueMap 失败: " + t);
        }
    }

    @Override
    public boolean available() {
        return unavailableReason() == null;
    }

    @Override
    public String unavailableReason() {
        try {
            Plugin plugin = BukkitPlugin.getInstance().getPlugin();
            if (plugin == null || plugin.getPluginState() == null) {
                return "BlueMap 尚未完成加载，请稍后再试。";
            }
            PluginState.class.getMethod("addHiddenPlayer", UUID.class);
            PluginState.class.getMethod("removeHiddenPlayer", UUID.class);
            return null;
        } catch (NoSuchMethodException e) {
            return "当前 BlueMap 版本不支持隐藏在线玩家，请联系管理员。";
        } catch (Throwable t) {
            return "无法访问 BlueMap 内部状态（" + t.getClass().getSimpleName() + "），请联系管理员。";
        }
    }

    @Override
    public void flush() {
        try {
            plugin().save();
        } catch (Throwable t) {
            Log.d("保存 BlueMap pluginState 失败（不影响运行）: " + t.getMessage());
        }
    }

    private static Plugin plugin() {
        return BukkitPlugin.getInstance().getPlugin();
    }

    private static PluginState state() {
        return plugin().getPluginState();
    }
}
