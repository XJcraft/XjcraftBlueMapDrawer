# 渲染分片设计：消除主线程全量 I/O 导致的 watchdog 重启循环

- 日期：2026-12-13
- 关联问题报告：`D:\workspace\minecraft\docs\2026-12-13-spigot-restart-loop-bluemap-render.md`
- 涉及仓库：`XJCraftAudit`（根因）、`XjcraftBlueMapDrawer`（放大路径）
- 部署产物：`XJCraftAudit-1.4.4.jar`、`BlueMapAdaptor-1.3.0.jar`

## 1. 背景

主服在 2026-12-13 全天重启 80 次，根因已由问题报告定位：

`XJCraftBaseHomeBlueMapDrawer.renderAll()` 在**主线程**同步遍历全部玩家，每个玩家调用两次
`ApplyHelper.isApply()`，而 `isApply()` → `getPlayerMeta()` → `getFile()` 用 `dir.list()`
**完整枚举整个 `status/` 目录**来判断单个文件是否存在。该目录位于 hgfs，实测单次枚举 680ms。

枚举次数需要修正一下：同一个玩家同一轮里，第一次调用读目录并放进缓存，后续调用命中缓存，
因此**正常情况是每玩家 1 次枚举**，共 1292 次 ≈ 14.6 分钟；只有当 GC 在两次调用之间清掉了
`SoftReference`，才会退化成每玩家 2 次，共 2584 次 ≈ 29 分钟。两者都远超 Spigot watchdog 的
180 秒阈值，只是倍数不同。

修复前已确认的三个次要事实：

| 事实 | 影响 |
|---|---|
| `getFile()` 全仓库只有 `getPlayerMeta()` 一处调用 | 改动面可控 |
| `metas` 用 `SoftReference`，GC 一有压力就清空 | 每次全量渲染都要重新读+解析 1292 个 yml，是**第二大的成本** |
| `StatusChangeEvent` 只在状态变更时触发，`setPlayerLocation()` 改坐标时不触发 | 纯事件驱动有缺口，本设计不做事件驱动改造 |

## 2. 目标与范围

### 2.1 目标

1. 主线程单次阻塞时长**与玩家总数解耦**，从结构上不可能触发 watchdog。
2. 消除渲染路径上的重复目录枚举与重复缓存失效。
3. 在没有实时实测条件的前提下，用日志让真实 I/O 成本可见，并保留不改代码即可调节的旋钮。

### 2.2 明确不做

| 不做 | 理由 |
|---|---|
| 把坐标收集整体移到后台线程 | 改动面大，需要给 `ApplyHelper` 建立线程安全契约；本轮走最小改动 |
| 重构为事件驱动（给 `setPlayerLocation` 补事件） | 语义变更大，且需要兜底轮询，收益不在本次目标内 |
| 调整 `spigot.yml` 的 `timeout-time` | 一轮再慢也不该靠放宽 watchdog 掩盖 |
| 去掉 `StatusFileScanner` 的 `Files::isRegularFile` | 现有测试 `ignoresNonYmlAndDirectories` 已钉住该行为；实测收益仅 0.3–0.6s，不值得用测试换 |
| 迁移 hgfs 布局、补 `start.sh` | 独立运维事项，混入会让本次改动的效果无法归因 |

## 3. 设计

### 3.1 改动总览

```
XJCraftAudit
├── ApplyHelper.getFile()       readdir  → 单次 stat
├── ApplyHelper.metas           SoftReference → 强引用
└── ApplyHelper 缓存 key 归一化  保证强引用下的 unload 生效

BlueMapAdaptor
├── AuditPlayerLocationSource.location()   去掉重复的 getPlayerMeta 查询
├── renderAll()                            玩家循环分片，块间让出主线程
└── config.yml                             新增 senko.render.chunk-size
```

### 3.2 XJCraftAudit：`ApplyHelper.getFile()`

`src/main/java/org/jim/bukkit/audit/apply/ApplyHelper.java:199`

```java
// 改前：完整枚举目录
public File getFile(File dir, String name) {
    String[] files = dir.list();
    if (files != null) {
        for (String f : files)
            if (f.equalsIgnoreCase(name))
                return new File(conf, name);
    }
    return null;
}

// 改后：单次 stat
public File getFile(File dir, String name) {
    File f = new File(dir, name);
    return f.exists() ? f : null;
}
```

语义等价性论证：

- 原实现**忽略 `dir` 参数**，返回的是 `new File(conf, name)`。唯一调用点传的正好是 `conf`，因此行为不变，顺带修掉这个参数失效的缺陷。
- 原实现的 `equalsIgnoreCase` 实际是死代码：它返回的始终是**请求大小写**的 `File`，在 Linux 上若文件实际大小写不同，这个 `File` 本来就不存在。精确 `exists()` 与之一致且更正确。

### 3.3 XJCraftAudit：缓存改强引用

`ApplyHelper.java:30`、`:157-195`

```java
// 改前
private Map<String, SoftReference<PlayerMeta>> metas = new HashMap<>();
// 改后
private Map<String, PlayerMeta> metas = new HashMap<>();
```

`getPlayerMeta(String)` 直接取对象，未命中才读文件并放入缓存；`getOrCreateMeta(String)` 同样直存对象。

**key 归一化是强引用改造的必要配套。** 现有代码写入缓存时用 `player`（原始大小写，`getOrCreateMeta`），
读取时用 `name.toLowerCase()`（`getPlayerMeta`），大小写不一致时会存成两条。`SoftReference` 时代
多余的那条会被 GC 清掉；换成强引用后就变成永久残留，且 `unload(Player)` 只删原始大小写的 key。
因此统一为：

- `getPlayerMeta(String)` 读写都用 `name.toLowerCase(Locale.ROOT)`
- `unload(Player)` 删除 `player.getName().toLowerCase(Locale.ROOT)`
- `getOrCreateMeta(String)` **不再写入缓存**。它的入参可能来自命令参数（`Status` / `Give`），
  大小写未必与磁盘文件名一致；写进去会让一个新建的幽灵对象占住真实玩家的缓存槽位，
  表现为该玩家状态读到 `UNAPPLIED`、坐标全空、地图标记消失。历史代码把幽灵存在原始大小写的
  key 下，读路径永远看不到，所以只是死重；归一化之后就会命中，必须一并断掉。
  `save` 之后的下一次 `getPlayerMeta` 会从磁盘加载并正常命中。

`Locale.ROOT` 不是可选项：缓存键是身份标识，默认 locale 会让土耳其语环境把 `I` 小写成 `ı`。

内存成本：1292 个 `PlayerMeta` 约 1–2MB，可忽略。

**已知取舍**：强引用缓存不再感知外部手工修改的 `status/*.yml`，需重启服务器才能看到。当前没有任何
外部流程会写这个目录，接受。

### 3.4 BlueMapAdaptor：`location()` 去掉重复查询

`AuditPlayerLocationSource.java:56-74`

改前每个玩家 4 次 `getPlayerMeta`（`isApply` 一次 + 本方法一次，`homeLocation` / `baseLocation` 各一轮）。

```java
// 改前
if (!helper.isApply(playerName)) return Optional.empty();
PlayerMeta meta = helper.getPlayerMeta(playerName);
if (meta == null) return Optional.empty();

// 改后
PlayerMeta meta = helper.getPlayerMeta(playerName);
if (meta == null || meta.getStatus() == Status.UNAPPLIED) return Optional.empty();
```

等价性：`isApply(name)` 即 `getStatus(name) != UNAPPLIED`，而 `getStatus` 内部就是 `getPlayerMeta`，
且 meta 为 null 时返回 `UNAPPLIED`。改写后每玩家查询次数减半，语义不变。

### 3.5 BlueMapAdaptor：`renderAll()` 分片

`XJCraftBaseHomeBlueMapDrawer.java:222-252`

```
扫描目录（单块，1 次 readdir + N 次 stat）
  → 第 1 块：玩家 0..32      记耗时
  → runTaskLater(..., 1L)
  → 第 2 块：玩家 32..64     记耗时
  → …
  → 最后一块：汇总耗时 → worker 线程 clearAll + 全量写入
```

要点：

- 块大小取 `senko.render.chunk-size`，默认 `32`，处理时下限钳到 1。
- 单块阻塞上界 ≈ 块大小 × 单玩家成本。即使单玩家 200ms，32 个玩家也是 6.4s，与 180s 有两个数量级余量。
- 分片跑在 `runTaskLater` 上，`doInit()` 结尾不再阻塞，服务器启动后即便渲染仍在进行，玩家也能正常进服。
- 用 `AtomicInteger renderEpoch` 作废旧分片链：`doInit()` 重建 `renderer`/`locationSource` 之前和
  `shutdown()` 中各自 `incrementAndGet()`。每个分片执行前比对 epoch，不等则静默放弃。仅靠
  `BukkitTask.cancel()` 不够——BlueMap reload 走的是 `shutdown()`，插件本身并未 disable。
- **终块的写入任务也必须复检 epoch。** 分片调度只是链的一半：终块的 lambda 在执行时读取的是
  `renderer` **字段**而非捕获值，reload 后会拿旧快照写新 renderer；并且 `shutdown()` 是优雅关闭
  （队列中的任务仍会跑完），`doInit()` 又会新建线程池，新旧两个终块可能并发 `clearAll` 同一个
  `MarkerSet`，违反 `HomeBaseMarkerRenderer` 的单线程契约。在终块开头比对 epoch 后直接丢弃过期结果。
- `volatile boolean renderInProgress`：分片期间再次触发 `/xjb render`、`/xjb reload` 时记一条日志后返回。
  `doInit()` 与 `shutdown()` 都必须重置该标志，否则 reload 后永久无法渲染。
- 扫描抛出的 `UncheckedIOException` 在 `startRenderPass()` 内就地捕获并记错误日志，随后返回。
  这相对旧实现是行为变更：扫描失败**不再**冒泡到 `doInit()` 的外层 catch 去 disable 插件。
  理由是一次读不到目录不该让整个地图插件下线；标记保持原样，下一轮重试。

**日志契约**（第 7 节的验收依赖它，字符串以此为准）：

- 每个分片：`Log.d("渲染分片 " + from + ".." + to + " 耗时 " + chunkMs + "ms")`
- 单个分片超过 5 秒：追加一条 `Log.warning`，提示可调小 `senko.render.chunk-size`。
  这条必须是无条件 `warning`——`Log.d` 在默认配置（`debug-mode: false`）下是空操作，
  而第 7 节的现场调参完全依赖这条证据。
- 每轮结束：`Log.info("标记收集完成: " + players.size() + " 个玩家, 耗时 " + totalMs + "ms (扫描 " + scanMs + "ms)")`
- 总耗时超过 30 秒：追加一条 `Log.warning`，提示 `status/` 目录可能仍在 hgfs 上

分片边界计算抽成包内静态工具 `org.xjcraft.senkosan.bluemap.RenderChunk.next(from, total, size)`，
使边界逻辑可以脱离 Bukkit 运行时单测。

### 3.6 已知并发边界

`renderOne()` 与分片共存时，`renderOne` 的 worker 任务可能排在最终 `clearAll` 之前而被覆盖。
不做额外加锁：

- 该玩家若仍在快照中，最终结果正确；
- 该玩家若已不在目录里，被清掉也正确；
- 唯一残留是"分片期间该玩家改了坐标"，他会带着旧坐标留到下一轮。

**分片把这条窗口从"一瞬"拉长到"数十秒到数分钟"。** 旧实现整段阻塞主线程，`StatusChangeEvent`
只能在终块提交之后才被处理，`renderOne` 恰好排在 `clearAll` 之后；分片之后事件可以在任意两块之间
插入，于是出现一个旧实现没有的场景：该玩家刚设好基地、快照里还没有他的 BASE 项，
`renderOne` 写进去的标记被终块的 `clearAll` 抹掉，要等下一轮全量渲染才恢复。

这是分片带来的**已知回归**，不是崩溃也不丢数据，接受。若将来要消除，正确做法是把终块的
"`clearAll` + 全量重写"改成按 marker id 做差集清理，而不是整集清空。不在本次范围。

## 4. 配置

`src/main/resources/config.yml` 新增：

```yaml
senko:
  render:
    # 全量渲染每个分片的玩家数；hgfs I/O 慢时可调小（如 8）以缩短单次主线程阻塞
    chunk-size: 32
```

## 5. 错误处理

| 场景 | 行为 |
|---|---|
| `status/` 目录读不到（`UncheckedIOException`） | `startRenderPass` 就地捕获、记错误日志并返回；不清空标记，不禁用插件 |
| 分片执行中抛出 `RuntimeException` / `Error` | 先复位 `renderInProgress` 再原样抛出，避免此后所有渲染静默失效 |
| 扫描结果为空 | 记警告，保留现有标记，不清空（现有语义） |
| 上一轮渲染未完成 | 记 debug 日志，忽略本次请求 |
| 分片执行时 epoch 已变 | 静默放弃，不开新链 |
| 单个玩家 `getPlayerMeta` 返回 null | 跳过该玩家（现有语义） |
| yml 解析失败 | `ApplyHelper` 现有逻辑返回 null，跳过该玩家 |

## 6. 测试

- `StatusFileScannerTest` 全部保留，一行不改。
- 新增 `RenderChunkTest`，覆盖 `RenderChunk.next(from, total, size)` 的边界：
  - `total = 0`
  - `size >= total`
  - 整除（`total = 64, size = 32`）
  - 不整除（`total = 65, size = 32`）
  - `size <= 0` 时钳到 1
- `XJCraftAudit` 无 `src/test`，两处改动是纯替换，靠编译 + 部署验证；不为它临时搭建测试框架。
- 合并前 `mvn test` 必须全绿。

## 7. 验证与验收

现场无法执行实测命令，因此验收完全依赖日志。部署后三条缺一不可：

1. 日志出现 `标记收集完成: N 个玩家, 耗时 Xms (扫描 Yms)`，且 `X < 30000`
2. 全天 `Starting minecraft server` 次数不再增长
3. `Done (Xs)` 不再随时间爬升

失败时的动作不需要重新发版：若日志中单块耗时持续 > 10s，把 `senko.render.chunk-size` 调小
（32 → 16 → 8）后重启即可。

## 8. 发布顺序

1. **停用 `plugins/BlueMapAdaptor-1.3.0.jar`（改名 `.jar.d`）止血**，确认服务器稳定。这是本次唯一
   可以立刻执行的步骤。
2. 修改两个仓库的源码，各自 `mvn package`。
3. 部署两个 jar，恢复插件。
4. 观察第 7 节三条日志证据。
5. 保留改动前的两个 jar 作为回滚点。

## 9. 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 强引用缓存不感知外部改文件 | 手工改 `status/*.yml` 后需重启 | 已知取舍，无外部写入流程 |
| XJCraftAudit 是上游 fork | 后续同步上游时冲突 | 改动集中在两个方法，冲突面小 |
| 分片与 `renderOne` 的竞争窗口 | 极短时间内标记可能回退 | 下一轮渲染或事件自然收敛 |
| `chunk-size` 配置不当 | 单块仍可能过长 | 每块耗时进日志，可现场调小 |
| hgfs 本身仍是病灶 | 其他 I/O 路径依旧慢 | 独立事项，不在本次范围 |
