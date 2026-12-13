package org.xjcraft.senkosan.bluemap.marker;

import com.flowpowered.math.vector.Vector2i;
import com.flowpowered.math.vector.Vector3d;
import de.bluecolored.bluemap.api.markers.Marker;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.markers.POIMarker;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HomeBaseMarkerRendererTest {

    private final MarkerSet home = new MarkerSet("家");
    private final MarkerSet base = new MarkerSet("基地");

    private HomeBaseMarkerRenderer newRenderer() {
        Map<MarkerKind, MarkerSet> sets = new java.util.EnumMap<>(MarkerKind.class);
        sets.put(MarkerKind.HOME, home);
        sets.put(MarkerKind.BASE, base);
        IconRegistry icons = IconRegistry.loadDefaults();
        return new HomeBaseMarkerRenderer(sets, icons);
    }

    @Test
    void writesPoiMarkerWithCenteredAnchorAndPositionOffset() {
        HomeBaseMarkerRenderer renderer = newRenderer();

        renderer.render("Alice", MarkerKind.HOME, new Vector3d(10, 64, -5));

        Marker marker = home.get("alice_HOME_MARKER");
        assertInstanceOf(POIMarker.class, marker);
        POIMarker poi = (POIMarker) marker;
        assertEquals("Alice的家", poi.getLabel());
        assertEquals(new Vector3d(10.5, 64.5, -4.5), poi.getPosition());
        assertEquals(new Vector2i(8, 8), poi.getAnchor());
        assertTrue(poi.getIconAddress().startsWith("data:image/png;base64,"));
    }

    @Test
    void rerenderReplacesOldPosition() {
        HomeBaseMarkerRenderer renderer = newRenderer();

        renderer.render("Alice", MarkerKind.HOME, new Vector3d(0, 64, 0));
        renderer.render("Alice", MarkerKind.HOME, new Vector3d(100, 64, 100));

        assertEquals(1, home.getMarkers().size());
        assertEquals(new Vector3d(100.5, 64.5, 100.5), home.get("alice_HOME_MARKER").getPosition());
    }

    @Test
    void removesBothKindsForPlayer() {
        HomeBaseMarkerRenderer renderer = newRenderer();
        renderer.render("Alice", MarkerKind.HOME, new Vector3d(0, 64, 0));
        renderer.render("Alice", MarkerKind.BASE, new Vector3d(1, 64, 1));
        renderer.render("Bob", MarkerKind.HOME, new Vector3d(2, 64, 2));

        renderer.removeAll("Alice");

        assertTrue(home.getMarkers().containsKey("bob_HOME_MARKER"));
        assertEquals(1, home.getMarkers().size());
        assertTrue(base.getMarkers().isEmpty());
    }

    @Test
    void clearAllEmptiesEverySet() {
        HomeBaseMarkerRenderer renderer = newRenderer();
        renderer.render("Alice", MarkerKind.HOME, new Vector3d(0, 64, 0));
        renderer.render("Bob", MarkerKind.BASE, new Vector3d(1, 64, 1));

        renderer.clearAll();

        assertTrue(home.getMarkers().isEmpty());
        assertTrue(base.getMarkers().isEmpty());
    }
}
