package org.xjcraft.senkosan.bluemap.source;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * 从 XJCraftAudit 的 status/ 目录中提取玩家名（文件名去掉 .yml）。
 */
public final class StatusFileScanner {

    private StatusFileScanner() {
    }

    /**
     * @throws UncheckedIOException 目录存在但无法读取时抛出，避免调用方把「读不到」误当成「没有玩家」而清空地图标记
     */
    public static List<String> scan(Path statusDir) {
        if (statusDir == null || !Files.isDirectory(statusDir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(statusDir)) {
            return files
                    .filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.toLowerCase(Locale.ROOT).endsWith(".yml"))
                    .map(name -> name.substring(0, name.length() - ".yml".length()))
                    .filter(name -> !name.isBlank())
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取目录: " + statusDir, e);
        }
    }
}
