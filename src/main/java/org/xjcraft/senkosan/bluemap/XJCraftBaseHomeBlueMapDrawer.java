package org.xjcraft.senkosan.bluemap;

import com.flowpowered.math.vector.Vector3d;
import de.bluecolored.bluemap.api.BlueMapAPI;
import de.bluecolored.bluemap.api.BlueMapMap;
import de.bluecolored.bluemap.api.BlueMapWorld;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import org.bukkit.Bukkit;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.java.JavaPlugin;
import org.jim.bukkit.audit.AuditPlugin;
import org.xjcraft.senkosan.bluemap.cmd.XBMCommandHandler;
import org.xjcraft.senkosan.bluemap.cmd.subs.HelpCmd;
import org.xjcraft.senkosan.bluemap.cmd.subs.HideCmd;
import org.xjcraft.senkosan.bluemap.cmd.subs.ReloadConfigCmd;
import org.xjcraft.senkosan.bluemap.cmd.subs.RemoveMarkerSetCmd;
import org.xjcraft.senkosan.bluemap.cmd.subs.RenderCmd;
import org.xjcraft.senkosan.bluemap.cmd.subs.ShowCmd;
import org.xjcraft.senkosan.bluemap.listener.AuditStatusChangeListener;
import org.xjcraft.senkosan.bluemap.marker.HomeBaseMarkerRenderer;
import org.xjcraft.senkosan.bluemap.marker.IconRegistry;
import org.xjcraft.senkosan.bluemap.marker.MarkerKind;
import org.xjcraft.senkosan.bluemap.source.AuditPlayerLocationSource;
import org.xjcraft.senkosan.bluemap.source.PlayerLocationSource;
import org.xjcraft.senkosan.bluemap.source.PlayerPosition;
import org.xjcraft.senkosan.bluemap.utils.Log;
import org.xjcraft.senkosan.bluemap.visibility.BlueMapVisibilityBackend;
import org.xjcraft.senkosan.bluemap.visibility.PlayerVisibility;
import org.xjcraft.senkosan.bluemap.visibility.VisibilityBackend;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public final class XJCraftBaseHomeBlueMapDrawer extends JavaPlugin {

    private final AtomicBoolean initialized = new AtomicBoolean(false);
    /**
     * BlueMap reload 会再次触发 init()，而 shutdown() 已经关闭过线程池；
     * 因此 worker 每次 init 重建，不能声明为 final 并只建一次。
     */
    private volatile ExecutorService worker;

    private static final int DEFAULT_CHUNK_SIZE = 32;
    private static final long SLOW_CHUNK_WARN_MS = 5_000L;
    private static final long SLOW_PASS_WARN_MS = 30_000L;

    /**
     * 每次 init / shutdown 递增。分片链执行前比对，不等则放弃，
     * 避免 BlueMap reload 后用旧的 renderer 引用写孤儿 MarkerSet。
     */
    private final AtomicInteger renderEpoch = new AtomicInteger();
    private volatile boolean renderInProgress;

    private final Consumer<BlueMapAPI> enableListener = api -> Bukkit.getScheduler().runTask(this, this::init);
    private final Consumer<BlueMapAPI> disableListener = api -> Bukkit.getScheduler().runTask(this, this::shutdown);

    private String mainWorldName;
    private PlayerLocationSource locationSource;
    private HomeBaseMarkerRenderer renderer;
    private PlayerVisibility visibility;
    private AuditStatusChangeListener auditListener;

    @Override
    public void onEnable() {
        Log.setPlugin(this);
        saveDefaultConfig();
        Log.setIsDebugMode(getConfig().getBoolean("senko.debug-mode"));
        BlueMapAPI.onEnable(enableListener);
        BlueMapAPI.onDisable(disableListener);
    }

    @Override
    public void onDisable() {
        BlueMapAPI.unregisterListener(enableListener);
        BlueMapAPI.unregisterListener(disableListener);
        shutdown();
    }

    private ExecutorService worker() {
        ExecutorService current = worker;
        if (current == null || current.isShutdown()) {
            synchronized (this) {
                if (worker == null || worker.isShutdown()) {
                    worker = Executors.newSingleThreadExecutor(r -> {
                        Thread t = new Thread(r, "XJCraftBlueMapWorker");
                        t.setDaemon(true);
                        return t;
                    });
                }
                current = worker;
            }
        }
        return current;
    }

    private void init() {
        if (!initialized.compareAndSet(false, true)) {
            return;
        }
        try {
            doInit();
        } catch (RuntimeException e) {
            Log.error("初始化失败，插件停止运行: " + e);
            e.printStackTrace();
            initialized.set(false);
            disableThis();
        }
    }

    private void doInit() {
        worker(); // 确保线程池可用（reload 后上一次已被 shutdown）
        renderEpoch.incrementAndGet();
        renderInProgress = false;

        BlueMapAPI api = BlueMapAPI.getInstance().orElse(null);
        if (api == null) {
            Log.error("未能获取 BlueMap API，插件停止运行");
            disableThis();
            return;
        }
        String mapName = getConfig().getString("senko.xjcraft.server-map-name", "mainland");
        Optional<BlueMapMap> map = api.getMap(mapName);
        if (map.isEmpty()) {
            Log.error("地图不存在: " + mapName + "，可用: " + api.getMaps().stream().map(BlueMapMap::getId).toList());
            disableThis();
            return;
        }
        if (Bukkit.getPluginManager().getPlugin("XJCraftAudit") == null) {
            Log.error("未能正确获取XJCraftAudit插件，插件停止运行");
            disableThis();
            return;
        }

        Map<MarkerKind, MarkerSet> sets = new EnumMap<>(MarkerKind.class);
        for (MarkerKind kind : MarkerKind.values()) {
            MarkerSet set = map.get().getMarkerSets().computeIfAbsent(kind.getMarkerSetId(),
                    id -> MarkerSet.builder()
                            .label(kind.getMarkerSetLabel())
                            .defaultHidden(kind == MarkerKind.HOME
                                    ? !getConfig().getBoolean("senko.render.default-show-home", false)
                                    : !getConfig().getBoolean("senko.render.default-show-base", true))
                            .toggleable(true)
                            .build());
            sets.put(kind, set);
        }

        locationSource = new AuditPlayerLocationSource(
                AuditPlugin.getPlugin(),
                getConfig().getString("senko.xjcraft.apply-player-meta-path", "status"),
                getConfig().getString("senko.xjcraft.town-cmdlocation", "town-cmdlocation"),
                getConfig().getString("senko.xjcraft.base-cmdlocation", "base-cmdlocation"));
        // 只画该地图所属世界：Audit 里可能存在下界/末地坐标，画到主世界地图上会错位
        BlueMapWorld mapWorld = map.get().getWorld();
        mainWorldName = mapWorld == null ? null : mapWorld.getId();
        // 每次 init 都新建：BlueMap reload 会重建 MarkerSet 对象，旧引用会写入孤儿集合
        renderer = new HomeBaseMarkerRenderer(sets, IconRegistry.loadDefaults());

        VisibilityBackend backend;
        if (BlueMapVisibilityBackend.isSupported()) {
            backend = new BlueMapVisibilityBackend();
        } else {
            Log.warning("当前 BlueMap 版本不支持隐藏在线玩家，/xjb hide|show 将被拒绝执行");
            backend = new VisibilityBackend() {
                @Override
                public void setHidden(UUID playerId, boolean hidden) {
                }

                @Override
                public boolean available() {
                    return false;
                }

                @Override
                public String unavailableReason() {
                    return "当前 BlueMap 版本不支持隐藏在线玩家，请联系管理员。";
                }
            };
        }
        visibility = new PlayerVisibility(getDataFolder().toPath().resolve("online-player.yml"), backend);

        registerCommands();
        if (auditListener == null) {
            auditListener = new AuditStatusChangeListener(this);
        }
        HandlerList.unregisterAll(auditListener);
        Bukkit.getPluginManager().registerEvents(auditListener, this);

        renderAll();
        maybeCancelRenderOnStartup();
        Log.info("初始化完成");
    }

    private void maybeCancelRenderOnStartup() {
        if (!getConfig().getBoolean("senko.render.cancel-render-on-startup", true)) {
            return;
        }
        // 不做命令存在性探测：dispatchCommand 对未知命令本身是安全的，
        // 而 getPluginCommand 只能拿到 PluginCommand，命令来源不同就会漏发。
        Log.d("分发 bluemap stop，停止启动时的自动渲染");
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "bluemap stop");
    }

    private void registerCommands() {
        XBMCommandHandler[] holder = new XBMCommandHandler[1];
        XBMCommandHandler handler = new XBMCommandHandler()
                .register("help", new HelpCmd(() -> holder[0]))
                .register("show", new ShowCmd(visibility))
                .register("hide", new HideCmd(visibility))
                .register("render", new RenderCmd(this::renderAll, this::renderOne))
                .register("remove", new RemoveMarkerSetCmd(renderer::clearAll))
                .register("reload", new ReloadConfigCmd(this::reloadAll));
        holder[0] = handler;
        Optional.ofNullable(getCommand("xjb")).ifPresent(c -> c.setExecutor(handler));
    }

    /**
     * 收集坐标必须在主线程：XJCraftAudit 的 ApplyHelper 用普通 HashMap 缓存 PlayerMeta 且会写入。
     */
    private void onMainThread(Runnable action) {
        if (Bukkit.isPrimaryThread()) {
            action.run();
        } else {
            Bukkit.getScheduler().runTask(this, action);
        }
    }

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
        try {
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
            long chunkMs = (System.nanoTime() - chunkStart) / 1_000_000L;
            Log.d("渲染分片 " + from + ".." + to + " 耗时 " + chunkMs + "ms");
            if (chunkMs > SLOW_CHUNK_WARN_MS) {
                Log.warning("渲染分片 " + from + ".." + to + " 耗时 " + chunkMs
                        + "ms，可调小 senko.render.chunk-size 降低单次主线程阻塞");
            }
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
                if (epoch != renderEpoch.get()) {
                    Log.d("渲染结果已过期，跳过写入");
                    return;
                }
                renderer.clearAll();
                snapshot.forEach((kind, positions) ->
                        positions.forEach((player, position) -> write(player, kind, position)));
                Log.info("全部标记渲染完成");
            });
        } catch (RuntimeException | Error e) {
            // 抛出后不会再有终块复位标志；不复位会让此后所有渲染静默失效（默认配置下连日志都没有）
            renderInProgress = false;
            throw e;
        }
    }

    public void renderOne(String playerName) {
        onMainThread(() -> {
            if (locationSource == null || renderer == null) {
                return;
            }
            Map<MarkerKind, PlayerPosition> positions = new EnumMap<>(MarkerKind.class);
            locationSource.homeLocation(playerName)
                    .filter(this::inMainWorld)
                    .ifPresent(p -> positions.put(MarkerKind.HOME, p));
            locationSource.baseLocation(playerName)
                    .filter(this::inMainWorld)
                    .ifPresent(p -> positions.put(MarkerKind.BASE, p));
            worker().submit(() -> {
                renderer.removeAll(playerName);
                positions.forEach((kind, position) -> write(playerName, kind, position));
            });
        });
    }

    private boolean inMainWorld(PlayerPosition position) {
        if (mainWorldName == null) {
            Log.d("地图未绑定世界，跳过世界过滤（坐标: " + position.world() + "）");
            return true;
        }
        return mainWorldName.equals(position.world());
    }

    private void write(String playerName, MarkerKind kind, PlayerPosition position) {
        renderer.render(playerName, kind,
                new Vector3d(position.x(), position.y(), position.z()));
    }

    private void reloadAll() {
        reloadConfig();
        Log.setIsDebugMode(getConfig().getBoolean("senko.debug-mode"));
        // 地图名与 status 路径都在 init 时固化，仅重载配置不会生效
        Log.info("配置已重载；server-map-name、apply-player-meta-path、default-show-home/base 的变更需重启服务器生效");
        renderAll();
    }

    private void shutdown() {
        initialized.set(false);
        renderEpoch.incrementAndGet();
        renderInProgress = false;
        if (auditListener != null) {
            HandlerList.unregisterAll(auditListener);
        }
        ExecutorService current = worker;
        if (current != null) {
            Log.d("关闭工作线程");
            current.shutdown();
        }
    }

    private void disableThis() {
        Bukkit.getPluginManager().disablePlugin(this);
    }
}
