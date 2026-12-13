# 渲染分片实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 消除主线程全量目录枚举与重复缓存失效，并用分片渲染让单次主线程阻塞与玩家总数解耦，使服务器不再因 watchdog 超时进入重启循环。

**Architecture:** 在 `XJCraftAudit` 修根因——`getFile()` 从 `readdir` 降为单次 `stat`，缓存从 `SoftReference` 改为强引用并统一 key 大小写；在 `BlueMapAdaptor` 去掉重复查询，把 `renderAll()` 的玩家循环切成可配置大小的分片，块间 `runTaskLater` 让出主线程，用 epoch 计数作废 reload 后的旧链。

**Tech Stack:** Java 25（drawer）/ Java 11（audit）、Maven、Spigot API、JUnit 5.10.2

**设计文档：** `docs/superpowers/specs/2026-12-13-render-chunking-design.md`

---

## 文件结构

| 文件 | 操作 | 职责 |
|---|---|---|
| `XJCraftAudit: src/main/java/org/jim/bukkit/audit/apply/ApplyHelper.java` | 修改 | 元数据缓存与文件查找，本方案的全部根因改动 |
| `XjcraftBlueMapDrawer: src/main/java/org/xjcraft/senkosan/bluemap/RenderChunk.java` | 新建 | 分片边界计算，纯函数 |
| `XjcraftBlueMapDrawer: src/main/java/org/xjcraft/senkosan/bluemap/source/PlayerEligibility.java` | 新建 | "这个 PlayerMeta 该不该画"的单一判定 |
| `XjcraftBlueMapDrawer: src/main/java/org/xjcraft/senkosan/bluemap/source/AuditPlayerLocationSource.java` | 修改 | 去掉重复的 `isApply` 查询，改用 `PlayerEligibility` |
| `XjcraftBlueMapDrawer: src/main/java/org/xjcraft/senkosan/bluemap/XJCraftBaseHomeBlueMapDrawer.java` | 修改 | 分片调度、epoch 作废、计时日志 |
| `XjcraftBlueMapDrawer: src/main/resources/config.yml` | 修改 | 新增 `senko.render.chunk-size` |
| `XjcraftBlueMapDrawer: src/test/java/org/xjcraft/senkosan/bluemap/RenderChunkTest.java` | 新建 | 分片边界单测 |
| `XjcraftBlueMapDrawer: src/test/java/org/xjcraft/senkosan/bluemap/source/PlayerEligibilityTest.java` | 新建 | 准入判定单测 |

关于测试的诚实说明：`XJCraftAudit` 仓库**没有 `src/test`**，`ApplyHelper` 的构造函数又依赖 `AuditPlugin` 实例，无法脱离服务器构造。Task 1 和 Task 2 没有可写的单测，验证手段是编译通过 + 人工复核 diff，计划里不会假装有测试步骤。

两个仓库的路径：

```
AUDIT=D:\Onedrive\ProjectsPrivate\XJCraftAudit
DRAWER=D:\Onedrive\ProjectsPrivate\XjcraftBlueMapDrawer
```

---

## Task 0：运维止血（非代码，需人工执行）

**这一步不在 agent 的职责范围内，但必须先于任何部署完成。**

- [ ] **Step 1: 停用问题插件**

在 mc 主机上执行：

```bash
cd ~/spigot-sync/plugins
mv BlueMapAdaptor-1.3.0.jar BlueMapAdaptor-1.3.0.jar.d
```

- [ ] **Step 2: 重启并确认循环终止**

重启服务器后观察，应满足：

- `Starting minecraft server` 不再在几十分钟内重复出现
- 玩家可以正常进服

此时 BlueMap 上的 home/base 标记暂停更新，属于预期。确认稳定后再进入 Task 1。

---

## Task 1：XJCraftAudit — `getFile()` 改单次 stat

**Files:**
- Modify: `D:\Onedrive\ProjectsPrivate\XJCraftAudit\src\main\java\org\jim\bukkit\audit\apply\ApplyHelper.java:199-207`

- [ ] **Step 1: 替换 `getFile()` 实现**

把第 199–207 行整体替换为：

```java
    public File getFile(File dir, String name) {
        File f = new File(dir, name);
        return f.exists() ? f : null;
    }
```

行为变化说明（写进 commit message，不要省）：

- 原实现忽略 `dir` 参数，返回 `new File(conf, name)`；唯一调用点 `getPlayerMeta()` 传的就是 `conf`，因此行为不变。
- 原实现的 `equalsIgnoreCase` 是死代码：它返回的始终是请求大小写的 `File`，Linux 上大小写不同时该文件本就不存在。精确 `exists()` 语义等价。

- [ ] **Step 2: 确认没有遗漏的调用点**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XJCraftAudit && grep -rn "getFile(" --include=*.java src/
```

Expected: 只剩两行——`ApplyHelper.java` 中的定义和 `getPlayerMeta()` 中的调用。出现第三处调用就停下来重新评估。

- [ ] **Step 3: 编译**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XJCraftAudit && mvn -q -DskipTests package
```

Expected: `BUILD SUCCESS`，产物 `target/XJCraftAudit-1.4.4.jar`。

- [ ] **Step 4: 提交**

```bash
cd /d/Onedrive/ProjectsPrivate/XJCraftAudit
git add src/main/java/org/jim/bukkit/audit/apply/ApplyHelper.java
git commit -F- <<'EOF'
fix: getFile 用单次 stat 替代整目录 readdir

原实现为了判断单个文件是否存在而枚举整个 status 目录，
在 hgfs 上单次约 680ms，1292 个玩家一轮约 29 分钟，
直接超过 Spigot watchdog 的 180 秒阈值。

ree.zhu@hairobotics.com
EOF
```

---

## Task 2：XJCraftAudit — 缓存改强引用并统一 key 大小写

**Files:**
- Modify: `D:\Onedrive\ProjectsPrivate\XJCraftAudit\src\main\java\org\jim\bukkit\audit\apply\ApplyHelper.java:17, 30-31, 128-130, 157-166, 174-195`

这一项和 Task 1 必须一起上线：只改 `getFile` 时，每次 GC 后仍要重新读+解析 1292 个 yml，那是渲染路径上第二大的成本。

- [ ] **Step 1: 删除 `SoftReference` 的 import**

第 17 行删除：

```java
import java.lang.ref.SoftReference;
```

- [ ] **Step 2: 把字段改成强引用**

第 30–31 行，改前：

```java
    private Map<String, SoftReference<PlayerMeta>> metas =
            new HashMap<>();
```

改后：

```java
    private Map<String, PlayerMeta> metas = new HashMap<>();
```

- [ ] **Step 3: `unload()` 按小写 key 删除**

第 128–130 行，改前：

```java
    public void unload(Player player) {
        metas.remove(player.getName());
    }
```

改后：

```java
    public void unload(Player player) {
        metas.remove(player.getName().toLowerCase());
    }
```

这一步不能省。缓存写入统一用 `toLowerCase()` 之后，如果这里仍按原始大小写删除，混合大小写的玩家退出后会在强引用缓存里留下永久残留——`SoftReference` 时代这个泄漏会被 GC 顺手清掉，换成强引用后不会。

- [ ] **Step 4: `getOrCreateMeta(String)` 按小写写入**

第 157–166 行，改前：

```java
    public PlayerMeta getOrCreateMeta(String player) {
        PlayerMeta meta = getPlayerMeta(player);
        if (meta == null) {
            meta = new PlayerMeta();
            meta.setPlayer(player);
            meta.setDataFile(new File(conf, player + ".yml"));
            metas.put(player, new SoftReference<>(meta));
        }
        return meta;
    }
```

改后：

```java
    public PlayerMeta getOrCreateMeta(String player) {
        PlayerMeta meta = getPlayerMeta(player);
        if (meta == null) {
            meta = new PlayerMeta();
            meta.setPlayer(player);
            meta.setDataFile(new File(conf, player + ".yml"));
            metas.put(player.toLowerCase(), meta);
        }
        return meta;
    }
```

- [ ] **Step 5: `getPlayerMeta(String)` 改为直接的强引用读取**

第 174–195 行，改前：

```java
    public PlayerMeta getPlayerMeta(String name) {
        SoftReference<PlayerMeta> meta = metas.get(name.toLowerCase());
        PlayerMeta pm = null;
        if (meta == null || (pm = meta.get()) == null) {
            // Logs.info("Loading status: " + name);
            File metaFile = getFile(conf, name + ".yml");
            if (metaFile == null || !metaFile.exists()) {
                return pm;
            } else {
                pm = new PlayerMeta();
                try {
                    pm.load(metaFile);
                    metas.put(name.toLowerCase(),
                            new SoftReference<>(pm));
                } catch (IOException | InvalidConfigurationException e) {
                    e.printStackTrace();
                    return null;
                }
            }
        }
        return pm;
    }
```

改后：

```java
    public PlayerMeta getPlayerMeta(String name) {
        PlayerMeta pm = metas.get(name.toLowerCase());
        if (pm != null) {
            return pm;
        }
        File metaFile = getFile(conf, name + ".yml");
        if (metaFile == null || !metaFile.exists()) {
            return null;
        }
        pm = new PlayerMeta();
        try {
            pm.load(metaFile);
            metas.put(name.toLowerCase(), pm);
        } catch (IOException | InvalidConfigurationException e) {
            e.printStackTrace();
            return null;
        }
        return pm;
    }
```

- [ ] **Step 6: 确认 `SoftReference` 已全部清除**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XJCraftAudit && grep -rn "SoftReference" --include=*.java src/
```

Expected: 无输出（grep 退出码 1）。

- [ ] **Step 7: 编译**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XJCraftAudit && mvn -q -DskipTests package
```

Expected: `BUILD SUCCESS`。

- [ ] **Step 8: 提交**

```bash
cd /d/Onedrive/ProjectsPrivate/XJCraftAudit
git add src/main/java/org/jim/bukkit/audit/apply/ApplyHelper.java
git commit -F- <<'EOF'
fix: PlayerMeta 缓存改强引用并统一 key 大小写

SoftReference 在每次 GC 后清空，导致每次全量渲染都要重新读取
并解析 1292 个 yml。改为强引用后常驻约 1~2MB。

写入 key 统一为 toLowerCase()，与读取一致；否则混合大小写的玩家
会在缓存里留下两条记录，且 unload 只能删掉其中一条。

ree.zhu@hairobotics.com
EOF
```

---

## Task 3：BlueMapAdaptor — 分片边界工具类

**Files:**
- Create: `D:\Onedrive\ProjectsPrivate\XjcraftBlueMapDrawer\src\main\java\org\xjcraft\senkosan\bluemap\RenderChunk.java`
- Test: `D:\Onedrive\ProjectsPrivate\XjcraftBlueMapDrawer\src\test\java\org\xjcraft\senkosan\bluemap\RenderChunkTest.java`

- [ ] **Step 1: 写失败的测试**

创建 `src/test/java/org/xjcraft/senkosan/bluemap/RenderChunkTest.java`：

```java
package org.xjcraft.senkosan.bluemap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RenderChunkTest {

    @Test
    void emptyListStaysAtZero() {
        assertEquals(0, RenderChunk.next(0, 0, 32));
    }

    @Test
    void sizeLargerThanTotalClampsToTotal() {
        assertEquals(10, RenderChunk.next(0, 10, 32));
    }

    @Test
    void exactDivision() {
        assertEquals(32, RenderChunk.next(0, 64, 32));
        assertEquals(64, RenderChunk.next(32, 64, 32));
    }

    @Test
    void remainderClampsOnLastChunk() {
        assertEquals(32, RenderChunk.next(0, 65, 32));
        assertEquals(64, RenderChunk.next(32, 65, 32));
        assertEquals(65, RenderChunk.next(64, 65, 32));
    }

    @Test
    void nonPositiveSizeIsTreatedAsOne() {
        assertEquals(1, RenderChunk.next(0, 10, 0));
        assertEquals(1, RenderChunk.next(0, 10, -5));
    }
}
```

- [ ] **Step 2: 运行测试，确认它失败**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer && mvn -q test -Dtest=RenderChunkTest
```

Expected: 编译失败，`cannot find symbol: class RenderChunk`。

- [ ] **Step 3: 写最小实现**

创建 `src/main/java/org/xjcraft/senkosan/bluemap/RenderChunk.java`：

```java
package org.xjcraft.senkosan.bluemap;

/**
 * 全量渲染的分片边界计算。抽成纯函数以便脱离 Bukkit 运行时单测。
 */
final class RenderChunk {

    private RenderChunk() {
    }

    /**
     * @param from  本块起始下标（含）
     * @param total 玩家总数
     * @param size  期望块大小，小于 1 时按 1 处理
     * @return 本块结束下标（不含），不超过 total
     */
    static int next(int from, int total, int size) {
        return Math.min(from + Math.max(1, size), total);
    }
}
```

- [ ] **Step 4: 运行测试，确认通过**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer && mvn -q test -Dtest=RenderChunkTest
```

Expected: `Tests run: 5, Failures: 0, Errors: 0`，`BUILD SUCCESS`。

- [ ] **Step 5: 提交**

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer
git add src/main/java/org/xjcraft/senkosan/bluemap/RenderChunk.java src/test/java/org/xjcraft/senkosan/bluemap/RenderChunkTest.java
git commit -F- <<'EOF'
feat: 新增渲染分片边界计算

ree.zhu@hairobotics.com
EOF
```

---

## Task 4：BlueMapAdaptor — 去掉每个玩家的重复查询

**Files:**
- Create: `D:\Onedrive\ProjectsPrivate\XjcraftBlueMapDrawer\src\main\java\org\xjcraft\senkosan\bluemap\source\PlayerEligibility.java`
- Modify: `D:\Onedrive\ProjectsPrivate\XjcraftBlueMapDrawer\src\main\java\org\xjcraft\senkosan\bluemap\source\AuditPlayerLocationSource.java:56-74`
- Test: `D:\Onedrive\ProjectsPrivate\XjcraftBlueMapDrawer\src\test\java\org\xjcraft\senkosan\bluemap\source\PlayerEligibilityTest.java`

背景：改前每个玩家要查 4 次 `getPlayerMeta`——`homeLocation` 和 `baseLocation` 各一轮，每轮先 `isApply()` 查一次、自己再查一次。改成直接判定 `PlayerMeta` 后减半。

判定逻辑放进独立类而不是放在 `AuditPlayerLocationSource` 里，是为了让测试只加载 `PlayerMeta` 和 `Status`，不牵入 Bukkit 的类加载。

- [ ] **Step 1: 写失败的测试**

创建 `src/test/java/org/xjcraft/senkosan/bluemap/source/PlayerEligibilityTest.java`：

```java
package org.xjcraft.senkosan.bluemap.source;

import org.jim.bukkit.audit.PlayerMeta;
import org.jim.bukkit.audit.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerEligibilityTest {

    @Test
    void nullMetaIsNotEligible() {
        assertFalse(PlayerEligibility.isEligible(null));
    }

    @Test
    void unappliedMetaIsNotEligible() {
        PlayerMeta meta = new PlayerMeta();
        meta.setStatus(Status.UNAPPLIED);
        assertFalse(PlayerEligibility.isEligible(meta));
    }

    @Test
    void appliedMetaIsEligible() {
        PlayerMeta meta = new PlayerMeta();
        meta.setStatus(Status.APPLIED);
        assertTrue(PlayerEligibility.isEligible(meta));
    }

    @Test
    void appliedVillageMetaIsEligible() {
        PlayerMeta meta = new PlayerMeta();
        meta.setStatus(Status.APPLIED_VILLAGE);
        assertTrue(PlayerEligibility.isEligible(meta));
    }
}
```

- [ ] **Step 2: 运行测试，确认它失败**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer && mvn -q test -Dtest=PlayerEligibilityTest
```

Expected: 编译失败，`cannot find symbol: class PlayerEligibility`。

- [ ] **Step 3: 写最小实现**

创建 `src/main/java/org/xjcraft/senkosan/bluemap/source/PlayerEligibility.java`：

```java
package org.xjcraft.senkosan.bluemap.source;

import org.jim.bukkit.audit.PlayerMeta;
import org.jim.bukkit.audit.Status;

/**
 * 判断一个 PlayerMeta 是否应参与地图绘制。
 * 与 ApplyHelper.isApply(String) 语义等价，但复用调用方已经取到的 PlayerMeta，避免重复查询。
 */
final class PlayerEligibility {

    private PlayerEligibility() {
    }

    static boolean isEligible(PlayerMeta meta) {
        return meta != null && meta.getStatus() != Status.UNAPPLIED;
    }
}
```

- [ ] **Step 4: 运行测试，确认通过**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer && mvn -q test -Dtest=PlayerEligibilityTest
```

Expected: `Tests run: 4, Failures: 0, Errors: 0`，`BUILD SUCCESS`。

- [ ] **Step 5: 让 `location()` 使用它**

`AuditPlayerLocationSource.java:56-63`，改前：

```java
    private Optional<PlayerPosition> location(String playerName, String key) {
        try {
            if (!helper.isApply(playerName)) {
                return Optional.empty();
            }
            PlayerMeta meta = helper.getPlayerMeta(playerName);
            if (Objects.isNull(meta)) {
                return Optional.empty();
            }
```

改后：

```java
    private Optional<PlayerPosition> location(String playerName, String key) {
        try {
            PlayerMeta meta = helper.getPlayerMeta(playerName);
            if (!PlayerEligibility.isEligible(meta)) {
                return Optional.empty();
            }
```

文件里原有的 `import org.jim.bukkit.audit.PlayerMeta;` 保留，不需要新增 import（`PlayerEligibility` 同包）。

- [ ] **Step 6: 全量测试**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer && mvn -q test
```

Expected: `BUILD SUCCESS`，所有已有测试（`StatusFileScannerTest`、`HomeBaseMarkerRendererTest`、`IconRegistryTest`、`PlayerVisibilityTest`、`SmokeTest`）继续通过。

- [ ] **Step 7: 提交**

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer
git add src/main/java/org/xjcraft/senkosan/bluemap/source/PlayerEligibility.java src/main/java/org/xjcraft/senkosan/bluemap/source/AuditPlayerLocationSource.java src/test/java/org/xjcraft/senkosan/bluemap/source/PlayerEligibilityTest.java
git commit -F- <<'EOF'
perf: 坐标读取不再重复查询 PlayerMeta

isApply(name) 内部就是 getPlayerMeta(name)。先判断状态再取元数据
会让每个玩家的缓存查询次数翻倍，改为只取一次后直接判定。

ree.zhu@hairobotics.com
EOF
```

---

## Task 5：BlueMapAdaptor — `renderAll()` 分片

**Files:**
- Modify: `D:\Onedrive\ProjectsPrivate\XjcraftBlueMapDrawer\src\main\java\org\xjcraft\senkosan\bluemap\XJCraftBaseHomeBlueMapDrawer.java`

这是本方案的核心。没有单测——分片依赖 Bukkit 调度器，脱离服务器无法验证。验证手段是编译、已有测试通过、以及部署后看日志。

- [ ] **Step 1: 新增 import**

在 import 区块加入（与现有 `java.util.concurrent.atomic.AtomicBoolean` 相邻）：

```java
import java.util.concurrent.atomic.AtomicInteger;
```

- [ ] **Step 2: 新增常量与状态字段**

在 `private volatile ExecutorService worker;`（第 49 行）之后插入：

```java
    private static final int DEFAULT_CHUNK_SIZE = 32;
    private static final long SLOW_PASS_WARN_MS = 30_000L;

    /**
     * 每次 init / shutdown 递增。分片链执行前比对，不等则放弃，
     * 避免 BlueMap reload 后用旧的 renderer 引用写孤儿 MarkerSet。
     */
    private final AtomicInteger renderEpoch = new AtomicInteger();
    private volatile boolean renderInProgress;
```

- [ ] **Step 3: `doInit()` 开头作废旧链**

`doInit()` 第一行 `worker(); // 确保线程池可用...`（第 108 行）之后插入：

```java
        renderEpoch.incrementAndGet();
        renderInProgress = false;
```

- [ ] **Step 4: 替换 `renderAll()`**

把第 222–252 行的整个 `renderAll()` 方法替换为下面三个方法：

```java
    public void renderAll() {
        onMainThread(this::startRenderPass);
    }

    private void startRenderPass() {
        if (locationSource == null || renderer == null) {
            return;
        }
        if (renderInProgress) {
            Log.d("上一轮渲染尚未完成，忽略本次请求");
            return;
        }
        List<String> players;
        long scanStart = System.nanoTime();
        try {
            players = locationSource.listApprovedPlayers();
        } catch (RuntimeException e) {
            Log.error("扫描玩家目录失败: " + e);
            return;
        }
        long scanMs = (System.nanoTime() - scanStart) / 1_000_000L;
        if (players.isEmpty()) {
            // 目录缺失与「确实没有玩家」无法区分，清空会误删全部标记
            Log.warning("未扫描到任何已认证玩家，保留现有标记不做清空");
            return;
        }
        Map<MarkerKind, Map<String, PlayerPosition>> snapshot = new EnumMap<>(MarkerKind.class);
        for (MarkerKind kind : MarkerKind.values()) {
            snapshot.put(kind, new HashMap<>());
        }
        renderInProgress = true;
        int chunkSize = getConfig().getInt("senko.render.chunk-size", DEFAULT_CHUNK_SIZE);
        renderChunk(players, 0, chunkSize, snapshot, scanMs, renderEpoch.get(), System.nanoTime());
    }

    private void renderChunk(List<String> players, int from, int chunkSize,
                             Map<MarkerKind, Map<String, PlayerPosition>> snapshot,
                             long scanMs, int epoch, long passStart) {
        if (epoch != renderEpoch.get()) {
            // 插件被 reload 或 shutdown，本轮作废；标志已由调用方重置
            return;
        }
        int to = RenderChunk.next(from, players.size(), chunkSize);
        long chunkStart = System.nanoTime();
        for (int i = from; i < to; i++) {
            String player = players.get(i);
            locationSource.homeLocation(player)
                    .filter(this::inMainWorld)
                    .ifPresent(p -> snapshot.get(MarkerKind.HOME).put(player, p));
            locationSource.baseLocation(player)
                    .filter(this::inMainWorld)
                    .ifPresent(p -> snapshot.get(MarkerKind.BASE).put(player, p));
        }
        Log.d("渲染分片 " + from + ".." + to + " 耗时 "
                + (System.nanoTime() - chunkStart) / 1_000_000L + "ms");
        if (to < players.size()) {
            Bukkit.getScheduler().runTaskLater(this,
                    () -> renderChunk(players, to, chunkSize, snapshot, scanMs, epoch, passStart), 1L);
            return;
        }
        renderInProgress = false;
        long totalMs = (System.nanoTime() - passStart) / 1_000_000L;
        Log.info("标记收集完成: " + players.size() + " 个玩家, 耗时 " + totalMs
                + "ms (扫描 " + scanMs + "ms)");
        if (totalMs > SLOW_PASS_WARN_MS) {
            Log.warning("全量渲染耗时 " + totalMs + "ms，status/ 目录可能仍在 hgfs 上，"
                    + "可调小 senko.render.chunk-size 降低单次阻塞");
        }
        worker().submit(() -> {
            renderer.clearAll();
            snapshot.forEach((kind, positions) ->
                    positions.forEach((player, position) -> write(player, kind, position)));
            Log.info("全部标记渲染完成");
        });
    }
```

注意保持原方法体里的两处语义不变：`players.isEmpty()` 时不清空标记；最终的 `renderer.clearAll()` 与写入仍然整批提交给 worker 线程。

- [ ] **Step 5: `shutdown()` 作废旧链**

`shutdown()` 方法体，改前：

```java
    private void shutdown() {
        initialized.set(false);
        if (auditListener != null) {
            HandlerList.unregisterAll(auditListener);
        }
```

改后：

```java
    private void shutdown() {
        initialized.set(false);
        renderEpoch.incrementAndGet();
        renderInProgress = false;
        if (auditListener != null) {
            HandlerList.unregisterAll(auditListener);
        }
```

这一步不能省。BlueMap reload 走的是 `shutdown()`，插件本身没有 disable，待执行的 `runTaskLater` 不会被 Bukkit 自动取消；不重置 `renderInProgress` 会导致 reload 后永久无法渲染。

- [ ] **Step 6: 全量测试**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer && mvn -q test
```

Expected: `BUILD SUCCESS`，`RenderChunkTest` 与 `PlayerEligibilityTest` 以及全部既有测试通过。

- [ ] **Step 7: 打包**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer && mvn -q -DskipTests package
```

Expected: `BUILD SUCCESS`，产物 `target/BlueMapAdaptor-1.3.0.jar`。

- [ ] **Step 8: 提交**

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer
git add src/main/java/org/xjcraft/senkosan/bluemap/XJCraftBaseHomeBlueMapDrawer.java
git commit -F- <<'EOF'
perf: renderAll 分片执行，块间让出主线程

单次主线程阻塞时长原本与玩家总数成正比，1292 个玩家在 hgfs 上
超过 watchdog 的 180 秒阈值。改为每 senko.render.chunk-size 个玩家
让出一 tick 后，单次阻塞上界只取决于块大小。

用 renderEpoch 作废旧分片链：BlueMap reload 走 shutdown() 而插件
未 disable，待执行的 runTaskLater 不会被自动取消。

ree.zhu@hairobotics.com
EOF
```

---

## Task 6：BlueMapAdaptor — 暴露分片大小配置

**Files:**
- Modify: `D:\Onedrive\ProjectsPrivate\XjcraftBlueMapDrawer\src\main\resources\config.yml`

- [ ] **Step 1: 新增配置项**

`senko.render` 下、`cancel-render-on-startup` 之后追加：

```yaml
    # 全量渲染每个分片的玩家数；hgfs I/O 慢时可调小（如 8）以缩短单次主线程阻塞
    chunk-size: 32
```

改完后这一段应为：

```yaml
senko:
  debug-mode: false # 开启debug模式
  render:
    # 自动显示marker
    default-show-home: false
    default-show-base: true
    # 初始化完成后分发 bluemap stop，由管理员手动触发渲染
    cancel-render-on-startup: true
    # 全量渲染每个分片的玩家数；hgfs I/O 慢时可调小（如 8）以缩短单次主线程阻塞
    chunk-size: 32
```

- [ ] **Step 2: 打包确认配置随 jar 生效**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer && mvn -q -DskipTests package && jar xf target/BlueMapAdaptor-1.3.0.jar config.yml && grep chunk-size config.yml && rm config.yml
```

Expected: 输出 `    chunk-size: 32`。

- [ ] **Step 3: 提交**

```bash
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer
git add src/main/resources/config.yml
git commit -F- <<'EOF'
feat: 新增 senko.render.chunk-size 配置

无法现场实测 hgfs 的单次 stat 成本，因此把分片大小做成配置，
运维可直接调小而不需要重新构建。

ree.zhu@hairobotics.com
EOF
```

---

## Task 7：验证与部署

- [ ] **Step 1: 两个仓库完整构建**

Run:

```bash
cd /d/Onedrive/ProjectsPrivate/XJCraftAudit && mvn -q -DskipTests package
cd /d/Onedrive/ProjectsPrivate/XjcraftBlueMapDrawer && mvn -q test && mvn -q -DskipTests package
```

Expected: 两条 `BUILD SUCCESS`。

- [ ] **Step 2: 人工复核 `ApplyHelper` 的最终形态**

打开 `XJCraftAudit/src/main/java/org/jim/bukkit/audit/apply/ApplyHelper.java`，确认：

- `getFile()` 只有两行逻辑，没有 `dir.list()`
- 文件内不存在 `SoftReference`
- `getPlayerMeta` / `getOrCreateMeta` / `unload` 三处的 key 都是 `toLowerCase()`
- 其它方法（`setPlayerLocation`、`save`、`getStatus` 等）一行未动

- [ ] **Step 3: 部署**

把两个 jar 放到 mc 主机：

```
XJCraftAudit/target/XJCraftAudit-1.4.4.jar        → ~/spigot-sync/plugins/
XjcraftBlueMapDrawer/target/BlueMapAdaptor-1.3.0.jar → ~/spigot-sync/plugins/
```

同时把 Task 0 改名的 `.jar.d` 恢复成 `.jar`。旧的两个 jar 留作回滚点。

- [ ] **Step 4: 重启后核对三条验收证据**

| # | 证据 | 判据 |
|---|---|---|
| 1 | 日志 `标记收集完成: N 个玩家, 耗时 Xms (扫描 Yms)` | `X < 30000`，且 `N` 与 `status/` 文件数一致 |
| 2 | `Starting minecraft server` 出现次数 | 重启后 24 小时内不再增长 |
| 3 | `Done (Xs)` | 不再随时间爬升 |

- [ ] **Step 5: 失败时的处置**

若第 4 步第 1 条的 `X` 接近或超过 30000，或日志中单个分片耗时持续 > 10s：

1. 把 `plugins/BlueMapAdaptor/config.yml` 的 `chunk-size` 从 32 改成 8
2. 重启服务器，重新核对第 4 步

不需要重新构建或发版。若调小后仍不达标，说明瓶颈不在分片粒度，回到问题报告第七节的 hgfs 迁移事项处理。

- [ ] **Step 6: 回写问题报告状态**

验收通过后，把 `D:\workspace\minecraft\docs\2026-12-13-spigot-restart-loop-bluemap-render.md`
开头的状态行改为已修复，并附上本轮部署的时间与验收日志摘要。这一步留给能访问运维文档的人做，
agent 不要擅自修改该文件。

---

## 附：与设计文档的对应关系

| 设计文档章节 | 对应任务 |
|---|---|
| 3.2 `getFile()` | Task 1 |
| 3.3 强引用缓存 + key 归一化 | Task 2 |
| 3.4 `location()` 去重复查询 | Task 4 |
| 3.5 `renderAll()` 分片 + epoch | Task 3、Task 5 |
| 3.6 已知并发边界 | 不实现，仅有文档约定 |
| 4 配置 | Task 6 |
| 6 测试 | Task 3、Task 4、Task 5 Step 6 |
| 7 验证与验收 | Task 7 |
| 8 发布顺序 | Task 0、Task 7 |
