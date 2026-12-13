package org.xjcraft.senkosan.bluemap.marker;

import com.flowpowered.math.vector.Vector2i;
import com.flowpowered.math.vector.Vector3d;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.markers.POIMarker;

import java.util.Map;

/**
 * 把「玩家名 + 坐标 + 类型」写成 POIMarker。不认识 Audit，也不关心 BlueMap 生命周期。
 *
 * <p>只在单线程（XJCraftBlueMapWorker）上调用。{@code location} 必须是整数方块坐标，
 * 本类会加上 0.5 把图标放到方块中心。
 *
 * <p>MarkerSet 引用在构造时固定：BlueMap reload 会重建地图对象，届时必须新建本类实例。
 */
public final class HomeBaseMarkerRenderer {

    private static final Vector2i ICON_ANCHOR = new Vector2i(8, 8);

    private final Map<MarkerKind, MarkerSet> markerSets;
    private final IconRegistry icons;

    public HomeBaseMarkerRenderer(Map<MarkerKind, MarkerSet> markerSets, IconRegistry icons) {
        this.markerSets = markerSets;
        this.icons = icons;
    }

    public void render(String playerName, MarkerKind kind, Vector3d location) {
        MarkerSet set = markerSets.get(kind);
        if (set == null) {
            throw new IllegalStateException("marker set not registered for " + kind);
        }
        POIMarker marker = POIMarker.builder()
                .label(kind.label(playerName))
                .position(location.add(0.5, 0.5, 0.5))
                .icon(icons.get(kind), ICON_ANCHOR)
                .listed(true)
                .build();
        set.getMarkers().put(kind.markerId(playerName), marker);
    }

    public void removeAll(String playerName) {
        for (MarkerKind kind : MarkerKind.values()) {
            MarkerSet set = markerSets.get(kind);
            if (set != null) {
                set.getMarkers().remove(kind.markerId(playerName));
            }
        }
    }

    public void clearAll() {
        for (MarkerSet set : markerSets.values()) {
            set.getMarkers().clear();
        }
    }
}
