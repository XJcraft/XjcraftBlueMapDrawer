# BlueMap 插件重构设计：删除在线玩家子系统，回归据点绘制

- 日期：2026-10-25
- 项目：XJCraftBaseHomeBlueMapDrawer
- 目标分支：master（在 master_remote 基础上）
- 目标 API：`de.bluecolored:bluemap-api:2.8.2`（BlueMap 5.29）

## 1. 背景

当前插件在 BlueMap 上绘制两类内容：

1. **家 / 基地标点**——从 `XJCraftAudit` 读取已审核玩家的 `town-cmdlocation` / `base-cmdlocation`，用 `POIMarker` 绘制；图标是复制到 BlueMap webroot 的 16×16 PNG。
2. **在线玩家位置**——每 2 秒轮询在线玩家坐标，用 `HtmlMarker` 拼出 `<div class="bm-marker-player" distance-data="near">` 模拟 BlueMap 的原生 player marker，并通过 `/xjb show|hide` + `online-player.yml` 做 opt-in。

BlueMap 5.x 已原生提供在线玩家标记（`live-player-markers: true`，由 `LivePlayersDataSupplier` 推送真实的 `player` 类型 marker，带头像、朝向、世界归属与前端距离分级）。因此插件中「在线玩家」这一整套实现属于对前端内部行为的模拟，既冗余又脆弱（`distance-data="near"` 硬编码，不随缩放变化）。

本设计的目标：

- 删除在线玩家子系统的全部自定义实现，完全交由 BlueMap 原生能力。
- 保留并现代化「家 / 基地标点」功能。
- 保留玩家「自己决定是否上地图」的 opt-in 隐私语义，通过 BlueMap 内部 `PluginState` 实现。
- 把数据来源（Audit）抽象成接口，解除对 `XJCraftAudit` 的硬绑定。
- 升级编译链到 Java 25 / API 2.8.2。

## 2. 范围

### 2.1 删除

| 删除项 | 理由 |
|---|---|
| `listener/OnlinePlayerListener` | 位置由 BlueMap 原生提供 |
| `manager/OnlinePlayerCache`、`entity/PlayerInfo` | 同上 |
| `marker/OnlinePlayerMarkerBuilder` | 不再构造 HTML marker |
| `manager/IRenderOnlinePlayerMarker` 中全部在线玩家方法 | 同上 |
| `XJCraftBaseHomeBlueMapDrawer.scheduleOnlinePlayerRender()`、两个线程池 | 不再有 2 秒轮询 |
| `utils/MojangUtil` | 不再查询 UUID / 头像 URL |
| `online-player.yml` 的白名单渲染含义 | 文件保留，仅用作 opt-in 状态持久化（键与格式见 5.4） |
| `XJCraftBlueMapContext` 单例 + `resetManager` | 替换为显式依赖注入 |

### 2.2 保留并改造

- 家 / 基地 POIMarker 绘制（改写为 builder 风格，图标内联为 data URL，MarkerSet id 沿用 `HOME_MARKER_SET` / `BASE_MARKER_SET`）。
- `/xjb render`、`/xjb reload`、`/xjb remove`、`/xjb help` 命令语义。
- `AuditStatusChangeListener`：审核状态变化时只重绘该玩家。
- 配置文件结构保持 `senko.*` 前缀与现有键名（向后兼容），仅新增键。

### 2.3 明确不做

- 不实现多地图投影（家/基地仍只画在主世界主地图）。
- 不提供独立 HTTP 静态资源端点。
- 不修改 BlueMap 本体或 `plugin.conf` 的在线玩家过滤规则。
- 不处理玩家改名：marker id 基于当前玩家名，改名后旧标点由下一次全量渲染自然收敛，不额外做迁移或监听。

## 3. 架构

```
BlueMapMarkerPlugin（JavaPlugin，原 XJCraftBaseHomeBlueMapDrawer）
├── PluginLifecycle
│     BlueMapAPI.onEnable / onDisable 注册；幂等初始化；监听器反注册
├── PlayerLocationSource（接口）
│     └── AuditPlayerLocationSource   唯一依赖 org.jim.bukkit.audit.* 的类
├── MarkerRenderer
│     ├── HomeBaseMarkerRenderer      POIMarker 构建与写入 MarkerSet
│     └── IconRegistry                PNG → data URL，启动时缓存
├── PlayerVisibility                  opt-in 状态 + 内部 PluginState 桥接
└── command/  /xjb show|hide|render|reload|remove|help
```

### 3.1 职责边界

- `PlayerLocationSource`：只知道「有哪些已审核玩家」、「某个玩家的家/基地坐标是多少」。不知道 BlueMap，不知道 MarkerSet。
- `HomeBaseMarkerRenderer`：只接收玩家名 + 坐标 + 类型，负责生成 `POIMarker` 并写入目标 `MarkerSet`。不知道 Audit。
- `PlayerVisibility`：只负责 opt-in 集合的读写和向 BlueMap 同步隐藏状态。不知道据点标记。
- `AuditPlayerLocationSource`：唯一的 Audit 适配层。

三者互不依赖，可独立测试。

## 4. 数据流

### 4.1 全量渲染（启动 / `/xjb render` / `/xjb reload`）

```
BlueMapAPI.onEnable
  → PlayerLocationSource.listApprovedPlayers()        读 status/*.yml 文件名
  → 对每个玩家 getLocation(HOME_KEY) / getLocation(BASE_KEY)
  → HomeBaseMarkerRenderer.render(player, location, type)
       └→ mainMap.getMarkerSets().get("HOME_MARKER_SET"/"BASE_MARKER_SET")
             .put(player.toLowerCase() + suffix, POIMarker)
```

- 全量渲染在一个单线程执行器上运行，`AtomicBoolean` 防止并发重入（重复点击 `/xjb render` 时排队而非叠加）。
- MarkerSet 在首次使用时创建；已存在则复用（BlueMap reload 后不清空重建，避免闪烁）。

### 4.2 增量渲染（审核状态变化）

```
StatusChangeEvent
  → 若是 APPLIED / UNAPPLIED：忽略（保持现有语义）
  → 否则 HomeBaseMarkerRenderer.renderPlayer(name)
       先 remove 该类所有旧 marker id，再按当前坐标重新 put
```

### 4.3 opt-in 切换

```
/xjb hide
  → PlayerVisibility.disable(player.getUniqueId())
       ① 写入持久化文件
       ② BlueMap 内部 PluginState.addHiddenPlayer(uuid)
/xjb show
  → PlayerVisibility.enable(uuid)
       ① 写入持久化文件
       ② PluginState.removeHiddenPlayer(uuid)
```

### 4.4 opt-in 状态恢复（启动）

```
服务器启动时，对持久化文件中的每个 UUID 调用 addHiddenPlayer
BlueMap onEnable 之后执行（此时 PluginState 才可用）
```

## 5. 关键实现细节

### 5.1 构建与版本

- `bluemap-api` 固定版本 `2.8.2`（不使用区间）。
- `pom.xml`：`maven.compiler.source/target` 或 `release` = `25`；移除 `<java.version>1.8</java.version>` 的误导性属性。
- 移除重复的 `spigot-api` 依赖，仅保留 `26.2-R0.1-SNAPSHOT`（`provided`）。
- `XJCraftAudit:1.4.4` 保持 `provided`。
- 提交前在 JDK 25 下执行 `mvn -q package` 验证。

### 5.2 内部类桥接（opt-in 的唯一脆弱点）

BlueMap 公开 API（`de.bluecolored.bluemap.api.*`）不提供隐藏玩家的入口。可用的内部接口：

- `BukkitPlugin.getInstance()` → `common.plugin.Plugin`
- `Plugin.getPluginState()` → `common.plugin.PluginState`
- `PluginState.addHiddenPlayer(UUID)` / `removeHiddenPlayer(UUID)` / `isPlayerHidden(UUID)`

实现要求：

- 编译期以 `provided` 依赖 BlueMap 5.29 插件 jar（获取 `common.plugin.Plugin` / `PluginState` / `BukkitPlugin`），直接强转调用，compile 阶段即可发现签名变化；运行时对强转失败仍做兜底捕获。
- 启动时做**能力探测**：反射解析 `getPluginState` 与 `addHiddenPlayer/removeHiddenPlayer`，成功则启用 `/xjb hide`、`show`；失败则这两个子命令返回明确的不可用提示，并记录一次警告。
- 所有桥接调用包裹 `try/catch (ReflectiveOperationException | LinkageError | ClassCastException)`，失败不崩溃主流程。
- 每次增删隐藏玩家后调用一次 `Plugin.save()`（内部实现为 `public synchronized void save()`，会把 `PluginState` 写入 `data/pluginState.json`），使状态尽快落盘；保存失败仅记日志，不回滚内存状态。
- 启动恢复时以**插件自己的持久化文件**为准重放，不依赖 BlueMap 的 `pluginState.json`（避免 BlueMap 重装丢状态）。

### 5.3 图标内联

```java
String icon = "data:image/png;base64," + Base64.getEncoder().encodeToString(pngBytes);
POIMarker.builder()
        .label(playerName + "的家")
        .position(new Vector3d(x + 0.5, y + 0.5, z + 0.5))
        .icon(icon, new Vector2i(8, 8))
        .listed(true)
        .build();
```

- 16×16 PNG 位于 `src/main/resources/images/`，启动时读一次缓存为 String。
- 锚点 `(8, 8)` 为图标中心；现有代码的 `(0, 0)` 会使图标向右下偏移半个图标。
- `POIMarker` 的 `icon` 最终赋给 `<img src>`，data URL 可用（已核对 BlueMap 5.29 的 `PoiMarker.js`）。

### 5.4 持久化格式

`online-player.yml` 改为只存 opt-in 玩家的 UUID：

```yaml
players:
  - 069a79f4-44e9-4726-a5be-fca90e38aaf5
  - ...
```

- 现有实现中 `initOnlinePlayerCache()` 用 `getString` 读、Show/Hide 用 `getStringList` 写的 bug 一并消除。
- 写入采用「读-改-写」并在单线程执行器上串行化，避免并发写坏文件。

### 5.5 生命周期与幂等

- `PluginLifecycle.init()` 使用 `AtomicBoolean initialized`；BlueMap reload 导致 `onEnable` 回调多次触发时只初始化一次。
- 监听器在 `BlueMapAPI.onDisable` 与插件 `onDisable` 时反注册（`HandlerList.unregisterAll(this)` + `BlueMapAPI.unregisterListener`）。

### 5.6 主动停止渲染

插件初始化完成后，向控制台分发 `bluemap stop`，使 BlueMap 在服务器启动后**默认不进行自动渲染**，由管理员按需手动触发。

这是刻意的运维策略，不是历史遗留：全量渲染开销大且本插件的地图内容变更频率低，启动即渲染没有收益。实现要求：

- 仅在**首次初始化**时执行，BlueMap reload 触发重复 `onEnable` 时不重复分发（与 5.5 的幂等初始化共用 `AtomicBoolean`）。
- 分发前检查 BlueMap 命令存在；命令不可用时记 debug 日志，不报错、不影响初始化。
- 在配置中留一个开关 `senko.render.cancel-render-on-startup`，默认 `true`，允许需要时恢复自动渲染。

### 5.7 配置

保持现有键名，新增：

```yaml
senko:
  render:
    default-show-home: false   # 现有
    default-show-base: true    # 现有
    cancel-render-on-startup: true  # 新增：初始化后分发 bluemap stop
  xjcraft:
    town-cmdlocation: 'town-cmdlocation'  # 现有
    base-cmdlocation: 'base-cmdlocation'  # 现有
    apply-player-meta-path: 'status'      # 现有
    server-map-name: 'mainland'           # 现有
```

移除 `senko.render.enable-online-player-marker-render`（在线玩家改由 BlueMap 控制）。旧配置残留不报错，忽略即可。

## 6. 错误处理

| 场景 | 行为 |
|---|---|
| BlueMap 未加载 | 依赖声明已保证；`BlueMapAPI.getInstance()` 为空时记错误并禁用插件（现有行为） |
| XJCraftAudit 未加载 | 同上（依赖声明） |
| 主地图不存在（配置的 `server-map-name` 在 BlueMap 中查不到） | 记错误，禁用插件，日志输出配置的 map 名与当前可用 map 列表 |
| `status/` 目录不存在 | 视为无玩家，不报错 |
| 单个玩家 yml 解析失败 | 跳过该玩家，记录 debug 日志，继续处理其余玩家 |
| 玩家无家/无基地坐标 | 跳过该类型，不生成 marker（现有语义） |
| PluginState 桥接不可用 | 禁用 show/hide 子命令，其余功能正常 |
| 图标资源缺失 | 构建期即失败（资源随 jar），运行期不处理 |

## 7. 测试

### 7.1 单元测试

- `AuditPlayerLocationSource`：临时目录构造 `status/*.yml`，验证玩家名提取、坐标读取、缺字段/坏文件时跳过。
- `IconRegistry`：验证 PNG → data URL 前缀和长度。
- `PlayerVisibility`：验证持久化读写、UUID 去重。

### 7.2 集成验证（真实服务器）

1. 家/基地图标正常显示，不是 404，锚点居中。
2. 只有主世界主地图出现标记；其他 map 无标记。
3. `/xjb hide` 后原生在线玩家标记消失，`/xjb show` 后恢复。
4. BlueMap reload 后标记仍在，监听器未重复注册（触发一次审核事件只重绘一次）。
5. 服务器重启后 opt-in 状态正确恢复。
6. 在未提供 `getPluginState` 的旧 BlueMap 上，show/hide 子命令给出明确提示且不影响其他命令。

## 8. 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| BlueMap 内部类签名变化 | opt-in 功能静默失效 | 启动能力探测 + 运行时异常捕获 + 明确提示 |
| `provided` 内部 jar 与目标版本不匹配 | 编译通过但运行期 `NoSuchMethodError` | 锁死 BlueMap 5.29 作为编译基线；运行时版本检查 |
| Java 25 要求 | 旧服务器无法运行 | 显式在 README 与启动日志中声明最低 JDK |
| data URL 增大 marker JSON | 网络传输量增加 | 16×16 PNG 内联约 0.3–0.8 KB/标记，可接受 |
