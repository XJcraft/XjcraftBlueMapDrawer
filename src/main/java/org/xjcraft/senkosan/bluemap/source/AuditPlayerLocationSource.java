package org.xjcraft.senkosan.bluemap.source;

import org.jim.bukkit.audit.AuditPlugin;
import org.jim.bukkit.audit.LocationRef;
import org.jim.bukkit.audit.PlayerMeta;
import org.jim.bukkit.audit.apply.ApplyHelper;
import org.xjcraft.senkosan.bluemap.utils.Log;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 唯一依赖 XJCraftAudit 的类。换审计插件时只需替换本实现。
 */
public final class AuditPlayerLocationSource implements PlayerLocationSource {

    private final ApplyHelper helper;
    private final Path statusDir;
    private final String homeKey;
    private final String baseKey;

    public AuditPlayerLocationSource(AuditPlugin auditPlugin, String playerMetaFolder,
                                     String homeKey, String baseKey) {
        this.helper = auditPlugin.getHelper();
        if (Objects.isNull(helper)) {
            throw new IllegalStateException("XJCraftAudit 尚未完成初始化，无法读取玩家坐标");
        }
        if (Objects.isNull(playerMetaFolder) || playerMetaFolder.isBlank()) {
            throw new IllegalStateException("apply-player-meta-path 未配置");
        }
        this.statusDir = auditPlugin.getDataFolder().toPath().resolve(playerMetaFolder).normalize();
        if (!statusDir.startsWith(auditPlugin.getDataFolder().toPath().normalize())) {
            throw new IllegalStateException("apply-player-meta-path 必须位于插件数据目录内: " + playerMetaFolder);
        }
        this.homeKey = homeKey;
        this.baseKey = baseKey;
    }

    @Override
    public List<String> listApprovedPlayers() {
        return StatusFileScanner.scan(statusDir);
    }

    @Override
    public Optional<PlayerPosition> homeLocation(String playerName) {
        return location(playerName, homeKey);
    }

    @Override
    public Optional<PlayerPosition> baseLocation(String playerName) {
        return location(playerName, baseKey);
    }

    private Optional<PlayerPosition> location(String playerName, String key) {
        try {
            PlayerMeta meta = helper.getPlayerMeta(playerName);
            if (!PlayerEligibility.isEligible(meta)) {
                return Optional.empty();
            }
            LocationRef ref = meta.getLocationRef(key);
            if (Objects.isNull(ref) || Objects.isNull(ref.getWorld())) {
                return Optional.empty();
            }
            return Optional.of(new PlayerPosition(ref.getWorld(), ref.getX(), ref.getY(), ref.getZ()));
        } catch (Exception | LinkageError e) {
            Log.warning("读取 " + playerName + " 的 " + key + " 坐标失败: " + e);
            return Optional.empty();
        }
    }
}
