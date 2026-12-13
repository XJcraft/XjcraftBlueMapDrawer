package org.xjcraft.senkosan.bluemap.marker;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IconRegistryTest {

    @Test
    void encodesPngBytesAsDataUrl() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

        String url = IconRegistry.toDataUrl(png);

        assertTrue(url.startsWith("data:image/png;base64,"));
        assertEquals("data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(png), url);
    }

    @Test
    void loadsBundledIconsFromClasspath() {
        IconRegistry registry = IconRegistry.loadDefaults();

        String home = registry.get(MarkerKind.HOME);
        String base = registry.get(MarkerKind.BASE);

        assertTrue(home.startsWith("data:image/png;base64,"));
        assertTrue(base.startsWith("data:image/png;base64,"));
        assertNotEquals(home, base);
    }

    @Test
    void missingResourceThrowsClearError() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> IconRegistry.toDataUrl(new byte[0]));
        assertTrue(ex.getMessage().contains("empty"));
    }
}
