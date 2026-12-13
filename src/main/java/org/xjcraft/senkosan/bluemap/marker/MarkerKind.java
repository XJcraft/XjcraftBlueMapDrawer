package org.xjcraft.senkosan.bluemap.marker;

import java.util.Locale;

public enum MarkerKind {

    HOME("HOME_MARKER_SET", "家", "_HOME_MARKER", "的家", "images/house.png"),
    BASE("BASE_MARKER_SET", "基地", "_BASE_MARKER", "的基地", "images/basement.png");

    private final String markerSetId;
    private final String markerSetLabel;
    private final String markerIdSuffix;
    private final String labelSuffix;
    private final String resourcePath;

    MarkerKind(String markerSetId, String markerSetLabel,
               String markerIdSuffix, String labelSuffix, String resourcePath) {
        this.markerSetId = markerSetId;
        this.markerSetLabel = markerSetLabel;
        this.markerIdSuffix = markerIdSuffix;
        this.labelSuffix = labelSuffix;
        this.resourcePath = resourcePath;
    }

    public String getMarkerSetId() {
        return markerSetId;
    }

    public String getMarkerSetLabel() {
        return markerSetLabel;
    }

    public String markerId(String playerName) {
        return playerName.toLowerCase(Locale.ROOT) + markerIdSuffix;
    }

    public String label(String playerName) {
        return playerName + labelSuffix;
    }

    public String getResourcePath() {
        return resourcePath;
    }
}
