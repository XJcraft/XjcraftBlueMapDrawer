package org.xjcraft.senkosan.bluemap;

/**
 * 全量渲染的分片边界计算。抽成纯函数以便脱离 Bukkit 运行时单测。
 */
final class RenderChunk {

    private RenderChunk() {
    }

    /**
     * @param from  本块起始下标（含），必须 &gt;= 0；负数会让返回值也可能为负，调用方按下标取值会越界
     * @param total 玩家总数
     * @param size  期望块大小，小于 1 时按 1 处理
     * @return 本块结束下标（不含），不超过 total
     */
    static int next(int from, int total, int size) {
        return Math.min(from + Math.max(1, size), total);
    }
}
