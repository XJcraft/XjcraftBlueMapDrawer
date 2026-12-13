package org.xjcraft.senkosan.bluemap.utils;

import org.bukkit.plugin.Plugin;

/**
 * 快速输出插件日志
 *
 * @author senko
 * @date 2022/8/13 14:36
 */
public class Log {

    private static final String PLUGIN_NAME = "XJCraftBaseHomeBlueMapDrawer";

    private static volatile Plugin plugin;
    private static boolean isDebugMode = false;

    /**
     * 由插件入口在 onEnable 时注入，避免静态单例。
     */
    public static void setPlugin(Plugin plugin) {
        Log.plugin = plugin;
    }

    /**
     * 取插件 logger；单元测试或插件尚未加载时退回 JUL，避免 NPE。
     */
    private static java.util.logging.Logger logger() {
        Plugin current = plugin;
        if (current != null) {
            return current.getLogger();
        }
        return java.util.logging.Logger.getLogger(PLUGIN_NAME);
    }

    /**
     * 级别：INFO
     */
    public static void info(String message) {
        logger().info(message);
    }

    /**
     * 级别：WARNING
     */
    public static void warning(String message) {
        logger().warning(message);
    }

    /**
     * 级别：SEVERE
     */
    public static void error(String message) {
        logger().severe(message);
    }

    public static void d(String message) {
        debug(message);
    }

    public static void debug(String message) {
        if (isDebugMode) {
            info(message);
        }
        // do-nothing
    }

    public static void setIsDebugMode(boolean isDebugMode) {
        Log.isDebugMode = isDebugMode;
    }
}
