package org.xjcraft.senkosan.bluemap.source;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StatusFileScannerTest {

    @Test
    void returnsPlayerNamesFromYmlFiles(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("alice.yml"), "status: DONE");
        Files.writeString(dir.resolve("Bob.yml"), "status: DONE");

        List<String> names = StatusFileScanner.scan(dir);

        assertEquals(List.of("Bob", "alice"), names);
    }

    @Test
    void ignoresNonYmlAndDirectories(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("alice.yml"), "");
        Files.writeString(dir.resolve("readme.txt"), "");
        Files.createDirectory(dir.resolve("nested.yml"));

        assertEquals(List.of("alice"), StatusFileScanner.scan(dir));
    }

    @Test
    void sortsNamesRegardlessOfFilesystemOrder(@TempDir Path dir) throws IOException {
        // 倒序创建，避免依赖 NTFS 恰好按名返回
        Files.writeString(dir.resolve("zed.yml"), "");
        Files.writeString(dir.resolve("monty.yml"), "");
        Files.writeString(dir.resolve("alice.yml"), "");

        assertEquals(List.of("alice", "monty", "zed"), StatusFileScanner.scan(dir));
    }

    @Test
    void keepsDottedNamesAndDropsBareExtension(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("alice.smith.yml"), "");
        Files.writeString(dir.resolve(".yml"), "");

        assertEquals(List.of("alice.smith"), StatusFileScanner.scan(dir));
    }

    @Test
    void acceptsUpperCaseExtension(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("Carol.YML"), "");

        assertEquals(List.of("Carol"), StatusFileScanner.scan(dir));
    }

    @Test
    void missingDirectoryReturnsEmptyList(@TempDir Path dir) {
        assertTrue(StatusFileScanner.scan(dir.resolve("nope")).isEmpty());
    }

    @Test
    void nullDirectoryReturnsEmptyList() {
        assertTrue(StatusFileScanner.scan(null).isEmpty());
    }
}
