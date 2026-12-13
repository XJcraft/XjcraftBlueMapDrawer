package org.xjcraft.senkosan.bluemap.marker;

import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.EnumMap;
import java.util.Map;

public final class IconRegistry {

    private static final String PNG_PREFIX = "data:image/png;base64,";

    private final Map<MarkerKind, String> icons;

    private IconRegistry(Map<MarkerKind, String> icons) {
        this.icons = icons;
    }

    public static IconRegistry loadDefaults() {
        Map<MarkerKind, String> icons = new EnumMap<>(MarkerKind.class);
        for (MarkerKind kind : MarkerKind.values()) {
            icons.put(kind, toDataUrl(readResource(kind.getResourcePath())));
        }
        return new IconRegistry(icons);
    }

    public String get(MarkerKind kind) {
        return icons.get(kind);
    }

    public static String toDataUrl(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalStateException("icon resource is empty or missing");
        }
        return PNG_PREFIX + Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] readResource(String path) {
        try (InputStream in = IconRegistry.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("icon resource not found on classpath: " + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("failed to read icon resource: " + path, e);
        }
    }
}
