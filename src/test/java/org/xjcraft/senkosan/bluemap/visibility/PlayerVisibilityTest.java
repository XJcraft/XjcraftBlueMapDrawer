package org.xjcraft.senkosan.bluemap.visibility;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerVisibilityTest {

    private static final UUID ALICE = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID BOB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");

    @Test
    void hidePersistsAndAppliesToBackend(@TempDir Path dir) {
        RecordingBackend backend = new RecordingBackend();
        PlayerVisibility visibility = new PlayerVisibility(dir.resolve("online-player.yml"), backend);

        visibility.hide(ALICE);

        assertTrue(visibility.isHidden(ALICE));
        assertTrue(backend.hidden.contains(ALICE));
        assertTrue(dir.resolve("online-player.yml").toFile().exists());
    }

    @Test
    void showReversesHide(@TempDir Path dir) {
        RecordingBackend backend = new RecordingBackend();
        PlayerVisibility visibility = new PlayerVisibility(dir.resolve("online-player.yml"), backend);
        visibility.hide(ALICE);

        visibility.show(ALICE);

        assertFalse(visibility.isHidden(ALICE));
        assertFalse(backend.hidden.contains(ALICE));
    }

    @Test
    void hiddenStateSurvivesReload(@TempDir Path dir) {
        Path file = dir.resolve("online-player.yml");
        RecordingBackend first = new RecordingBackend();
        new PlayerVisibility(file, first).hide(ALICE);

        RecordingBackend second = new RecordingBackend();
        PlayerVisibility reloaded = new PlayerVisibility(file, second);

        assertTrue(reloaded.isHidden(ALICE));
        assertEquals(List.of(ALICE), second.hidden);
    }

    @Test
    void duplicateHideIsIdempotent(@TempDir Path dir) {
        RecordingBackend backend = new RecordingBackend();
        PlayerVisibility visibility = new PlayerVisibility(dir.resolve("online-player.yml"), backend);

        visibility.hide(ALICE);
        visibility.hide(ALICE);

        assertEquals(1, backend.hidden.size());
    }

    @Test
    void persistedFileUsesPlayersKeyAndDropsShownPlayers(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("online-player.yml");
        PlayerVisibility visibility = new PlayerVisibility(file, new RecordingBackend());
        visibility.hide(ALICE);
        visibility.hide(BOB);

        assertEquals(List.of(ALICE.toString(), BOB.toString()),
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file.toFile())
                        .getStringList("players"));

        visibility.show(ALICE);

        assertEquals(List.of(BOB.toString()),
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file.toFile())
                        .getStringList("players"));
    }

    @Test
    void flushesOnceAfterBatchLoad(@TempDir Path dir) {
        Path file = dir.resolve("online-player.yml");
        new PlayerVisibility(file, new RecordingBackend()).hide(ALICE);

        RecordingBackend backend = new RecordingBackend();
        new PlayerVisibility(file, backend);

        assertEquals(1, backend.flushCount);
    }

    @Test
    void unavailableBackendIsReported(@TempDir Path dir) {
        VisibilityBackend unavailable = new VisibilityBackend() {
            @Override
            public void setHidden(UUID playerId, boolean hidden) {
            }

            @Override
            public boolean available() {
                return false;
            }
        };

        PlayerVisibility visibility = new PlayerVisibility(dir.resolve("online-player.yml"), unavailable);

        assertFalse(visibility.available());
    }

    @Test
    void corruptedFileStartsEmpty(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("online-player.yml");
        java.nio.file.Files.writeString(file, "not: [valid: yaml");

        PlayerVisibility visibility = new PlayerVisibility(file, new RecordingBackend());

        assertFalse(visibility.isHidden(ALICE));
    }

    private static final class RecordingBackend implements VisibilityBackend {
        private final List<UUID> hidden = new ArrayList<>();
        private int flushCount;

        @Override
        public void setHidden(UUID playerId, boolean hidden) {
            if (hidden) {
                if (!this.hidden.contains(playerId)) this.hidden.add(playerId);
            } else {
                this.hidden.remove(playerId);
            }
        }

        @Override
        public void flush() {
            flushCount++;
        }
    }
}
