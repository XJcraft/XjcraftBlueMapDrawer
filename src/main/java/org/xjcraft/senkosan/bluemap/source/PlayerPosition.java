package org.xjcraft.senkosan.bluemap.source;

/**
 * 世界内的一个坐标点。带上世界名是因为 Audit 的数据里本来就有，供调用方判定是否属于目标地图。
 *
 * @param world 世界名
 * @param x     x 坐标
 * @param y     y 坐标
 * @param z     z 坐标
 */
public record PlayerPosition(String world, double x, double y, double z) {
}
