package org.xjcraft.senkosan.bluemap.visibility;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.xjcraft.senkosan.bluemap.utils.Log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * opt-in 状态：谁要求从地图上隐藏自己。持久化 + 同步到 BlueMap。
 */
public final class PlayerVisibility {

    private static final String KEY = "players";

    private final Path file;
    private final VisibilityBackend backend;
    private final Set<UUID> hidden = new LinkedHashSet<>();

    public PlayerVisibility(Path file, VisibilityBackend backend) {
        this.file = file;
        this.backend = backend;
        load();
    }

    public boolean available() {
        return backend.available();
    }

    public String unavailableReason() {
        return backend.unavailableReason();
    }

    public synchronized boolean isHidden(UUID playerId) {
        return hidden.contains(playerId);
    }

    public synchronized void hide(UUID playerId) {
        if (hidden.add(playerId)) {
            persist();
            backend.setHidden(playerId, true);
            backend.flush();
        }
    }

    public synchronized void show(UUID playerId) {
        if (hidden.remove(playerId)) {
            persist();
            backend.setHidden(playerId, false);
            backend.flush();
        }
    }

    private void load() {
        if (file == null || !file.toFile().isFile()) {
            return;
        }
        YamlConfiguration cfg = new YamlConfiguration();
        try {
            cfg.load(file.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            Log.warning("读取 " + file.getFileName() + " 失败，按空列表处理: " + e.getMessage());
            return;
        }
        for (String raw : cfg.getStringList(KEY)) {
            try {
                hidden.add(UUID.fromString(raw));
            } catch (IllegalArgumentException e) {
                Log.warning("忽略非法 UUID: " + raw);
            }
        }
        for (UUID id : hidden) {
            backend.setHidden(id, true);
        }
        backend.flush();
    }

    /**
     * 先写临时文件再原子替换：崩溃时宁可保留旧文件，也不能留下半截内容让所有人重新可见。
     */
    private void persist() {
        YamlConfiguration cfg = new YamlConfiguration();
        List<String> raw = new ArrayList<>(hidden.size());
        for (UUID id : hidden) {
            raw.add(id.toString());
        }
        cfg.set(KEY, raw);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            cfg.save(tmp.toFile());
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            Log.warning("保存 " + file.getFileName() + " 失败: " + e.getMessage());
        }
    }
}
