package org.xjcraft.senkosan.bluemap.source;

import java.util.List;
import java.util.Optional;

/**
 * 家/基地坐标的数据来源。实现方除了返回数据，不知道任何 BlueMap 概念。
 */
public interface PlayerLocationSource {

    List<String> listApprovedPlayers();

    Optional<PlayerPosition> homeLocation(String playerName);

    Optional<PlayerPosition> baseLocation(String playerName);
}
