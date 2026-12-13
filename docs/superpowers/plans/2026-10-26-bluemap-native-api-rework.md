# BlueMap 插件重构实施计划（原生 API 化）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 删除插件自带的在线玩家子系统（改由 BlueMap 原生 live-player-markers 提供），把家/基地标点重写为 API 2.8.2 builder 风格 + 内联 data URL 图标，并把编译链升级到 Java 25。

**Architecture:** 用 `PlayerLocationSource` 接口隔离数据来源（唯一实现 `AuditPlayerLocationSource` 依赖 XJCraftAudit），用 `HomeBaseMarkerRenderer` 只负责把「玩家名 + 坐标 + 类型」写成 `POIMarker` 写入 MarkerSet，用 `PlayerVisibility` 负责 opt-in 集合与 BlueMap 内部 `PluginState` 的桥接。三者互不依赖，可独立单测。

**Tech Stack:** Java 25、Maven（IDEA 自带）、`de.bluecolored:bluemap-api:2.8.2`（仓库 `repo.bluecolored.de`）、`spigot-api:26.2-R0.1-SNAPSHOT`、`org.jim:XJCraftAudit:1.4.4`（provided）、JUnit 5、maven-surefire 3.6.0。

**Spec:** `docs/superpowers/specs/2026-10-25-bluemap-native-api-rework-design.md`

---

## 环境约定（每个任务都适用）

本机默认 `java` 是 21，`mvn` 不在 PATH。所有构建命令前面先设置：

```bash
export JAVA_HOME="/c/Program Files/Java/jdk-25.0.4.1"
export MVN="/d/Program Files/JetBrains/IntelliJ IDEA 2026.2.3/plugins/maven-plugin/lib/maven3/bin/mvn"
```

下文所有 `mvn ...` 均指 `"$MVN" ...`。

BlueMap 内部类（`BukkitPlugin` / `Plugin` / `PluginState`）不在 `bluemap-api` 里，需要本地 jar。把它下载到仓库根目录的 `lib/`（该目录加入 `.gitignore`）：

```bash
mkdir -p lib
curl -L -o lib/BlueMap-5.29-spigot.jar \
  https://github.com/BlueMap-Minecraft/BlueMap/releases/download/v5.29/BlueMap-5.29-spigot.jar
printf 'lib/\n' >> .gitignore
```

`pom.xml` 通过 `-Dbluemap.jar=...` 属性指向它，默认 `lib/BlueMap-5.29-spigot.jar`。

---

## 文件结构（实施完成后的目标状态）

```
src/main/java/org/xjcraft/senkosan/bluemap/
├── XJCraftBaseHomeBlueMapDrawer.java      插件入口 + 生命周期 + 幂等初始化
├── source/
│   ├── PlayerLocationSource.java          接口：玩家列表 / 家坐标 / 基地坐标
│   ├── PlayerPosition.java                坐标记录（世界名 + x/y/z），不依赖 Bukkit
│   ├── AuditPlayerLocationSource.java     唯一依赖 org.jim.bukkit.audit.* 的类
│   └── StatusFileScanner.java             扫描 status/*.yml → 玩家名（纯文件逻辑，可测）
├── marker/
│   ├── IconRegistry.java                  PNG → data URL，启动时缓存
│   ├── HomeBaseMarkerRenderer.java        POIMarker 构建与写入 MarkerSet
│   └── MarkerKind.java                    HOME / BASE 枚举（含 set id、后缀、label）
├── visibility/
│   ├── PlayerVisibility.java              opt-in 集合 + 持久化
│   ├── VisibilityBackend.java             隐藏能力的抽象（便于降级与测试）
│   └── BlueMapVisibilityBackend.java      通过内部 PluginState 实现
├── command/
│   ├── XBMCommandHandler.java             /xjb 分发（精简版）
│   └── subs/{Show,Hide,Render,Reload,Remove,Help}Cmd.java
├── listener/AuditStatusChangeListener.java  审核状态变化 → 只重绘该玩家
└── utils/Log.java

src/main/resources/
├── config.yml
├── plugin.yml
└── images/{house,basement}.png

src/test/java/org/xjcraft/senkosan/bluemap/
├── marker/IconRegistryTest.java
├── marker/HomeBaseMarkerRendererTest.java
├── source/StatusFileScannerTest.java
└── visibility/PlayerVisibilityTest.java
```

**删除的类**（Task 9 中统一执行）：`listener/OnlinePlayerListener`、`manager/*`（6 个）、`entity/PlayerInfo`、`marker/OnlinePlayerMarkerBuilder`、`marker/MarkerCreator`、`marker/HomeBaseMarkerBuilder`、`marker/strategy/*`（2 个）、`utils/MojangUtil`、`utils/BlueMapUtil`（保留其中的 data URL 逻辑，迁到 `IconRegistry`）、`cmd/subs/ChangeMarkerCmd`、`cmd/ICmd`（改为抽象类留在原包）。

---

## Task 1: 构建链升级（Java 25 + API 2.8.2 + 测试框架）

**Files:**
- Modify: `pom.xml`
- Create: `src/test/java/org/xjcraft/senkosan/bluemap/SmokeTest.java`

- [ ] **Step 1: 准备本地 BlueMap jar**

```bash
mkdir -p lib
curl -L -o lib/BlueMap-5.29-spigot.jar \
  https://github.com/BlueMap-Minecraft/BlueMap/releases/download/v5.29/BlueMap-5.29-spigot.jar
ls -la lib/
printf 'lib/\n' >> .gitignore
```

Expected: `lib/BlueMap-5.29-spigot.jar` 约 7MB。

- [ ] **Step 2: 写一个必然通过的冒烟测试，确认测试框架能跑**

Create `src/test/java/org/xjcraft/senkosan/bluemap/SmokeTest.java`:

```java
package org.xjcraft.senkosan.bluemap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SmokeTest {

    @Test
    void java25AndTestFrameworkWork() {
        assertEquals(25, Runtime.version().feature());
    }
}
```

- [ ] **Step 3: 改写 `pom.xml`**

完整替换 `pom.xml` 内容：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <groupId>org.xjcraft.senkosan.bluemap</groupId>
    <artifactId>BlueMapAdaptor</artifactId>
    <version>1.3.0</version>
    <packaging>jar</packaging>

    <name>XJCraftBlueMapDrawer</name>
    <description>为小鸡服适配的BlueMap绘制插件</description>

    <properties>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <maven.compiler.release>25</maven.compiler.release>
        <bluemap.jar>${project.basedir}/lib/BlueMap-5.29-spigot.jar</bluemap.jar>
    </properties>

    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-compiler-plugin</artifactId>
                <version>3.13.0</version>
            </plugin>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-surefire-plugin</artifactId>
                <version>3.6.0</version>
            </plugin>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-shade-plugin</artifactId>
                <version>3.5.2</version>
                <executions>
                    <execution>
                        <phase>package</phase>
                        <goals>
                            <goal>shade</goal>
                        </goals>
                        <configuration>
                            <createDependencyReducedPom>false</createDependencyReducedPom>
                        </configuration>
                    </execution>
                </executions>
            </plugin>
        </plugins>
        <resources>
            <resource>
                <directory>src/main/resources</directory>
                <filtering>true</filtering>
            </resource>
        </resources>
    </build>

    <repositories>
        <repository>
            <id>bluecolored</id>
            <url>https://repo.bluecolored.de/releases</url>
        </repository>
        <repository>
            <id>spigotmc-repo</id>
            <url>https://hub.spigotmc.org/nexus/content/repositories/snapshots/</url>
        </repository>
    </repositories>

    <dependencies>
        <dependency>
            <groupId>de.bluecolored</groupId>
            <artifactId>bluemap-api</artifactId>
            <version>2.8.2</version>
            <scope>provided</scope>
        </dependency>

        <!-- BlueMap 内部实现类（Plugin / PluginState / BukkitPlugin），仅编译期 -->
        <dependency>
            <groupId>de.bluecolored</groupId>
            <artifactId>bluemap</artifactId>
            <version>5.29</version>
            <scope>system</scope>
            <systemPath>${bluemap.jar}</systemPath>
        </dependency>

        <dependency>
            <groupId>org.jim</groupId>
            <artifactId>XJCraftAudit</artifactId>
            <version>1.4.4</version>
            <scope>provided</scope>
        </dependency>

        <dependency>
            <groupId>org.spigotmc</groupId>
            <artifactId>spigot-api</artifactId>
            <version>26.2-R0.1-SNAPSHOT</version>
            <scope>provided</scope>
        </dependency>

        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <version>5.10.2</version>
            <scope>test</scope>
        </dependency>
    </dependencies>
</project>
```

- [ ] **Step 4: 运行测试**

Run: `"$MVN" -q test`
Expected: `SmokeTest` 通过；若报 `java.lang.UnsupportedClassVersionError`，说明 `JAVA_HOME` 没指向 JDK 25。

- [ ] **Step 5: 提交**

```bash
git add pom.xml src/test/java/org/xjcraft/senkosan/bluemap/SmokeTest.java .gitignore
git commit -m "build: 升级到 Java 25 / BlueMap API 2.8.2 并引入 JUnit 5"
```

---

## Task 2: IconRegistry（PNG → data URL）

**Files:**
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/marker/IconRegistry.java`
- Test: `src/test/java/org/xjcraft/senkosan/bluemap/marker/IconRegistryTest.java`

- [ ] **Step 1: 写失败测试**

Create `src/test/java/org/xjcraft/senkosan/bluemap/marker/IconRegistryTest.java`:

```java
package org.xjcraft.senkosan.bluemap.marker;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IconRegistryTest {

    @Test
    void encodesPngBytesAsDataUrl() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

        String url = IconRegistry.toDataUrl(png);

        assertTrue(url.startsWith("data:image/png;base64,"));
        assertEquals("data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(png), url);
    }

    @Test
    void loadsBundledIconsFromClasspath() {
        IconRegistry registry = IconRegistry.loadDefaults();

        String home = registry.get(MarkerKind.HOME);
        String base = registry.get(MarkerKind.BASE);

        assertTrue(home.startsWith("data:image/png;base64,"));
        assertTrue(base.startsWith("data:image/png;base64,"));
        assertNotEquals(home, base);
    }

    @Test
    void missingResourceThrowsClearError() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> IconRegistry.toDataUrl(new byte[0]));
        assertTrue(ex.getMessage().contains("empty"));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `"$MVN" -q test -Dtest=IconRegistryTest`
Expected: 编译失败，`IconRegistry`、`MarkerKind` 不存在。

- [ ] **Step 3: 实现 `MarkerKind` 与 `IconRegistry`**

Create `src/main/java/org/xjcraft/senkosan/bluemap/marker/MarkerKind.java`:

```java
package org.xjcraft.senkosan.bluemap.marker;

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
        return playerName.toLowerCase() + markerIdSuffix;
    }

    public String label(String playerName) {
        return playerName + labelSuffix;
    }

    public String getResourcePath() {
        return resourcePath;
    }
}
```

Create `src/main/java/org/xjcraft/senkosan/bluemap/marker/IconRegistry.java`:

```java
package org.xjcraft.senkosan.bluemap.marker;

import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.EnumMap;
import java.util.Map;

public final class IconRegistry {

    private static final String PNG_PREFIX = "data:image/png;base64,";

    private final Map<MarkerKind, String> icons;

    private IconRegistry(Map<MarkerKind, String> icons) {
        this.icons = icons;
    }

    public static IconRegistry loadDefaults() {
        Map<MarkerKind, String> icons = new EnumMap<>(MarkerKind.class);
        for (MarkerKind kind : MarkerKind.values()) {
            icons.put(kind, toDataUrl(readResource(kind.getResourcePath())));
        }
        return new IconRegistry(icons);
    }

    public String get(MarkerKind kind) {
        return icons.get(kind);
    }

    public static String toDataUrl(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalStateException("icon resource is empty or missing");
        }
        return PNG_PREFIX + Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] readResource(String path) {
        try (InputStream in = IconRegistry.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("icon resource not found on classpath: " + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("failed to read icon resource: " + path, e);
        }
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `"$MVN" -q test -Dtest=IconRegistryTest`
Expected: 3 个测试全绿。

- [ ] **Step 5: 提交**

```bash
git add src/main/java/org/xjcraft/senkosan/bluemap/marker/IconRegistry.java \
        src/main/java/org/xjcraft/senkosan/bluemap/marker/MarkerKind.java \
        src/test/java/org/xjcraft/senkosan/bluemap/marker/IconRegistryTest.java
git commit -m "feat: 图标改为内联 data URL，去除对 webroot 的写入依赖"
```

---

## Task 3: StatusFileScanner + PlayerLocationSource 接口

**Files:**
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/source/PlayerLocationSource.java`
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/source/StatusFileScanner.java`
- Test: `src/test/java/org/xjcraft/senkosan/bluemap/source/StatusFileScannerTest.java`

- [ ] **Step 1: 写失败测试**

Create `src/test/java/org/xjcraft/senkosan/bluemap/source/StatusFileScannerTest.java`:

```java
package org.xjcraft.senkosan.bluemap.source;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StatusFileScannerTest {

    @Test
    void returnsPlayerNamesFromYmlFiles(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("alice.yml"), "status: DONE");
        Files.writeString(dir.resolve("Bob.yml"), "status: DONE");

        List<String> names = StatusFileScanner.scan(dir);

        assertEquals(List.of("Bob", "alice"), names);
    }

    @Test
    void ignoresNonYmlAndDirectories(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("alice.yml"), "");
        Files.writeString(dir.resolve("readme.txt"), "");
        Files.createDirectory(dir.resolve("nested.yml"));

        assertEquals(List.of("alice"), StatusFileScanner.scan(dir));
    }

    @Test
    void missingDirectoryReturnsEmptyList(@TempDir Path dir) {
        assertTrue(StatusFileScanner.scan(dir.resolve("nope")).isEmpty());
    }

    @Test
    void nullDirectoryReturnsEmptyList() {
        assertTrue(StatusFileScanner.scan(null).isEmpty());
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `"$MVN" -q test -Dtest=StatusFileScannerTest`
Expected: 编译失败，`StatusFileScanner` 不存在。

- [ ] **Step 3: 实现**

Create `src/main/java/org/xjcraft/senkosan/bluemap/source/PlayerLocationSource.java`:

```java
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
```

配套 `PlayerPosition`（已实现）：

```java
package org.xjcraft.senkosan.bluemap.source;

/**
 * 世界内的一个坐标点。带上世界名是因为 Audit 的数据里本来就有，供调用方判定是否属于目标地图。
 */
public record PlayerPosition(String world, double x, double y, double z) {
}
```

Create `src/main/java/org/xjcraft/senkosan/bluemap/source/StatusFileScanner.java`:

```java
package org.xjcraft.senkosan.bluemap.source;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 从 XJCraftAudit 的 status/ 目录中提取玩家名（文件名去掉 .yml）。
 */
public final class StatusFileScanner {

    private StatusFileScanner() {
    }

    public static List<String> scan(Path statusDir) {
        if (statusDir == null || !Files.isDirectory(statusDir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(statusDir)) {
            return files
                    .filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".yml"))
                    .map(name -> name.substring(0, name.length() - ".yml".length()))
                    .filter(name -> !name.isBlank())
                    .sorted()
                    .collect(Collectors.toList());
        } catch (IOException e) {
            return List.of();
        }
    }
}
```

注：`Objects` 未使用，删掉该 import。

- [ ] **Step 4: 运行测试确认通过**

Run: `"$MVN" -q test -Dtest=StatusFileScannerTest`
Expected: 4 个测试全绿。

- [ ] **Step 5: 提交**

```bash
git add src/main/java/org/xjcraft/senkosan/bluemap/source/ \
        src/test/java/org/xjcraft/senkosan/bluemap/source/
git commit -m "feat: 抽出 PlayerLocationSource 接口与 status 目录扫描器"
```

---

## Task 4: AuditPlayerLocationSource（Audit 适配）

**Files:**
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/source/AuditPlayerLocationSource.java`
- Modify: `src/main/resources/config.yml`

- [ ] **Step 1: 修改 `config.yml`**

完整替换为：

```yaml
senko:
  debug-mode: false # 开启debug模式
  render:
    # 自动显示marker
    default-show-home: false
    default-show-base: true
    # 初始化完成后分发 bluemap stop，由管理员手动触发渲染
    cancel-render-on-startup: true
  xjcraft:
    # 与XJcraftAudit中设置玩家命令方块的配置名保持一致
    town-cmdlocation: 'town-cmdlocation'
    base-cmdlocation: 'base-cmdlocation'
    # 存放玩家认证信息文件的所在文件夹相对路径 如 status
    apply-player-meta-path: 'status'
    # 服务器地图名称，如 mainland
    server-map-name: 'mainland'
```

- [ ] **Step 2: 实现 Audit 适配器**

Create `src/main/java/org/xjcraft/senkosan/bluemap/source/AuditPlayerLocationSource.java`:

```java
package org.xjcraft.senkosan.bluemap.source;

import org.jim.bukkit.audit.AuditPlugin;
import org.jim.bukkit.audit.LocationRef;
import org.jim.bukkit.audit.PlayerMeta;
import org.jim.bukkit.audit.apply.ApplyHelper;
import org.xjcraft.senkosan.bluemap.utils.Log;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 唯一依赖 XJCraftAudit 的类。换审计插件时只需替换本实现。
 */
public final class AuditPlayerLocationSource implements PlayerLocationSource {

    private final ApplyHelper helper;
    private final Path statusDir;
    private final String homeKey;
    private final String baseKey;

    public AuditPlayerLocationSource(AuditPlugin auditPlugin, String playerMetaFolder,
                                     String homeKey, String baseKey) {
        this.helper = auditPlugin.getHelper();
        this.statusDir = auditPlugin.getDataFolder().toPath().resolve(playerMetaFolder);
        this.homeKey = homeKey;
        this.baseKey = baseKey;
    }

    @Override
    public List<String> listApprovedPlayers() {
        return StatusFileScanner.scan(statusDir);
    }

    @Override
    public Optional<PlayerPosition> homeLocation(String playerName) {
        return location(playerName, homeKey);
    }

    @Override
    public Optional<PlayerPosition> baseLocation(String playerName) {
        return location(playerName, baseKey);
    }

    private Optional<PlayerPosition> location(String playerName, String key) {
        try {
            if (!helper.isApply(playerName)) {
                return Optional.empty();
            }
            PlayerMeta meta = helper.getPlayerMeta(playerName);
            if (Objects.isNull(meta)) {
                return Optional.empty();
            }
            LocationRef ref = meta.getLocationRef(key);
            if (Objects.isNull(ref) || Objects.isNull(ref.getWorld())) {
                return Optional.empty();
            }
            return Optional.of(new PlayerPosition(ref.getWorld(), ref.getX(), ref.getY(), ref.getZ()));
        } catch (RuntimeException e) {
            Log.d("读取 " + playerName + " 的坐标失败: " + e.getMessage());
            return Optional.empty();
        }
    }
}
```

注意：用 `getLocationRef(key)` 而不是 `getLocation(key)`。后者内部会调用 `Bukkit.getWorld(worldName)` 并构造 `Location`，在无服务器环境下 NPE；而它返回的 `World` 在本插件里没有任何消费方（只画主世界主地图）。

- [ ] **Step 3: 编译验证**

Run: `"$MVN" -q compile`
Expected: 编译通过（`AuditPlugin`、`ApplyHelper`、`PlayerMeta` 均可解析）。若 `AuditPlugin#getHelper` 名字不匹配，用 `javap -classpath <audit jar> org.jim.bukkit.audit.AuditPlugin` 确认实际方法名后再改。

- [ ] **Step 4: 提交**

```bash
git add src/main/java/org/xjcraft/senkosan/bluemap/source/AuditPlayerLocationSource.java \
        src/main/resources/config.yml
git commit -m "feat: 增加 Audit 数据源实现与启动取消渲染配置"
```

---

## Task 5: HomeBaseMarkerRenderer（POIMarker 写入）

**Files:**
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/marker/HomeBaseMarkerRenderer.java`
- Test: `src/test/java/org/xjcraft/senkosan/bluemap/marker/HomeBaseMarkerRendererTest.java`

- [ ] **Step 1: 写失败测试**

Create `src/test/java/org/xjcraft/senkosan/bluemap/marker/HomeBaseMarkerRendererTest.java`:

```java
package org.xjcraft.senkosan.bluemap.marker;

import com.flowpowered.math.vector.Vector2i;
import com.flowpowered.math.vector.Vector3d;
import de.bluecolored.bluemap.api.markers.Marker;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.markers.POIMarker;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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

        renderer.removeAll("Alice");

        assertTrue(home.getMarkers().isEmpty());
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
```

- [ ] **Step 2: 运行测试确认失败**

Run: `"$MVN" -q test -Dtest=HomeBaseMarkerRendererTest`
Expected: 编译失败，`HomeBaseMarkerRenderer` 不存在。

- [ ] **Step 3: 实现**

Create `src/main/java/org/xjcraft/senkosan/bluemap/marker/HomeBaseMarkerRenderer.java`:

```java
package org.xjcraft.senkosan.bluemap.marker;

import com.flowpowered.math.vector.Vector2i;
import com.flowpowered.math.vector.Vector3d;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.markers.POIMarker;

import java.util.Map;

/**
 * 把「玩家名 + 坐标 + 类型」写成 POIMarker。不认识 Audit，也不关心 BlueMap 生命周期。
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
```

- [ ] **Step 4: 运行测试确认通过**

Run: `"$MVN" -q test -Dtest=HomeBaseMarkerRendererTest`
Expected: 4 个测试全绿。

- [ ] **Step 5: 提交**

```bash
git add src/main/java/org/xjcraft/senkosan/bluemap/marker/HomeBaseMarkerRenderer.java \
        src/test/java/org/xjcraft/senkosan/bluemap/marker/HomeBaseMarkerRendererTest.java
git commit -m "feat: 家/基地标记改用 POIMarker builder，图标锚点居中"
```

---

## Task 6: PlayerVisibility + 内部 PluginState 桥接

**Files:**
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/visibility/VisibilityBackend.java`
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/visibility/BlueMapVisibilityBackend.java`
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/visibility/PlayerVisibility.java`
- Test: `src/test/java/org/xjcraft/senkosan/bluemap/visibility/PlayerVisibilityTest.java`

- [ ] **Step 1: 写失败测试**

Create `src/test/java/org/xjcraft/senkosan/bluemap/visibility/PlayerVisibilityTest.java`:

```java
package org.xjcraft.senkosan.bluemap.visibility;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerVisibilityTest {

    private static final UUID ALICE = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID BOB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");

    @Test
    void hidePersistsAndAppliesToBackend(@TempDir Path dir) {
        RecordingBackend backend = new RecordingBackend();
        PlayerVisibility visibility = new PlayerVisibility(dir.resolve("online-player.yml"), backend);

        visibility.hide(ALICE);

        assertTrue(visibility.isHidden(ALICE));
        assertTrue(backend.hidden.contains(ALICE));
        assertTrue(dir.resolve("online-player.yml").toFile().exists());
    }

    @Test
    void showReversesHide(@TempDir Path dir) {
        RecordingBackend backend = new RecordingBackend();
        PlayerVisibility visibility = new PlayerVisibility(dir.resolve("online-player.yml"), backend);
        visibility.hide(ALICE);

        visibility.show(ALICE);

        assertFalse(visibility.isHidden(ALICE));
        assertFalse(backend.hidden.contains(ALICE));
    }

    @Test
    void hiddenStateSurvivesReload(@TempDir Path dir) {
        Path file = dir.resolve("online-player.yml");
        RecordingBackend first = new RecordingBackend();
        new PlayerVisibility(file, first).hide(ALICE);

        RecordingBackend second = new RecordingBackend();
        PlayerVisibility reloaded = new PlayerVisibility(file, second);

        assertTrue(reloaded.isHidden(ALICE));
        assertEquals(List.of(ALICE), second.hidden);
    }

    @Test
    void duplicateHideIsIdempotent(@TempDir Path dir) {
        RecordingBackend backend = new RecordingBackend();
        PlayerVisibility visibility = new PlayerVisibility(dir.resolve("online-player.yml"), backend);

        visibility.hide(ALICE);
        visibility.hide(ALICE);

        assertEquals(1, backend.hidden.size());
    }

    @Test
    void corruptedFileStartsEmpty(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("online-player.yml");
        java.nio.file.Files.writeString(file, "not: [valid: yaml");

        PlayerVisibility visibility = new PlayerVisibility(file, new RecordingBackend());

        assertFalse(visibility.isHidden(ALICE));
    }

    private static final class RecordingBackend implements VisibilityBackend {
        private final List<UUID> hidden = new ArrayList<>();

        @Override
        public void setHidden(UUID playerId, boolean hidden) {
            if (hidden) {
                if (!this.hidden.contains(playerId)) this.hidden.add(playerId);
            } else {
                this.hidden.remove(playerId);
            }
        }
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `"$MVN" -q test -Dtest=PlayerVisibilityTest`
Expected: 编译失败，三个接口/类不存在。

- [ ] **Step 3: 实现**

Create `src/main/java/org/xjcraft/senkosan/bluemap/visibility/VisibilityBackend.java`:

```java
package org.xjcraft.senkosan.bluemap.visibility;

import java.util.UUID;

/**
 * 把「隐藏/显示」应用到 BlueMap 的能力抽象。解耦后便于降级与测试。
 */
public interface VisibilityBackend {

    void setHidden(UUID playerId, boolean hidden);
}
```

Create `src/main/java/org/xjcraft/senkosan/bluemap/visibility/BlueMapVisibilityBackend.java`:

```java
package org.xjcraft.senkosan.bluemap.visibility;

import de.bluecolored.bluemap.bukkit.BukkitPlugin;
import de.bluecolored.bluemap.common.plugin.Plugin;
import de.bluecolored.bluemap.common.plugin.PluginState;
import org.xjcraft.senkosan.bluemap.utils.Log;

import java.util.UUID;

/**
 * 通过 BlueMap 内部实现类隐藏玩家。内部 API 无兼容性承诺，所有调用都做兜底。
 *
 * <p>不缓存 {@link PluginState}：`/bluemap reload` 会通过 {@code Plugin.load()} 重新赋值该字段
 * （Plugin 实例本身不变），缓存会让后续写入落到已被丢弃的对象上。每次调用只做一次字段读取。
 */
public final class BlueMapVisibilityBackend implements VisibilityBackend {

    public static boolean isSupported() {
        try {
            Plugin plugin = BukkitPlugin.getInstance().getPlugin();
            if (plugin == null || plugin.getPluginState() == null) {
                return false;
            }
            // 确认方法真实存在，避免旧版本上到首次 /xjb hide 才失败
            PluginState.class.getMethod("addHiddenPlayer", UUID.class);
            PluginState.class.getMethod("removeHiddenPlayer", UUID.class);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void setHidden(UUID playerId, boolean hidden) {
        try {
            PluginState state = state();
            if (hidden) {
                state.addHiddenPlayer(playerId);
            } else {
                state.removeHiddenPlayer(playerId);
            }
            flush();
        } catch (Throwable t) {
            Log.warning("同步在线玩家可见性到 BlueMap 失败: " + t);
        }
    }

    @Override
    public boolean available() {
        return unavailableReason() == null;
    }

    @Override
    public String unavailableReason() {
        try {
            Plugin plugin = BukkitPlugin.getInstance().getPlugin();
            if (plugin == null || plugin.getPluginState() == null) {
                return "BlueMap 尚未完成加载，请稍后再试。";
            }
            PluginState.class.getMethod("addHiddenPlayer", UUID.class);
            PluginState.class.getMethod("removeHiddenPlayer", UUID.class);
            return null;
        } catch (NoSuchMethodException e) {
            return "当前 BlueMap 版本不支持隐藏在线玩家，请联系管理员。";
        } catch (Throwable t) {
            return "无法访问 BlueMap 内部状态（" + t.getClass().getSimpleName() + "），请联系管理员。";
        }
    }

    @Override
    public void flush() {
        try {
            plugin().save();
        } catch (Throwable t) {
            Log.d("保存 BlueMap pluginState 失败（不影响运行）: " + t.getMessage());
        }
    }

    private static Plugin plugin() {
        return BukkitPlugin.getInstance().getPlugin();
    }

    private static PluginState state() {
        return plugin().getPluginState();
    }
}
```

`VisibilityBackend` 相应增加一个可选的批量落盘出口：

```java
public interface VisibilityBackend {

    void setHidden(UUID playerId, boolean hidden);

    /**
     * 把当前隐藏集合落盘。BlueMap 的 save() 会全量保存地图，批量改动后调用一次即可。
     */
    default void flush() {
    }

    /**
     * 后端是否真的能把隐藏状态应用到 BlueMap。false 时命令层必须给出失败提示，不能谎报成功。
     */
    default boolean available() {
        return true;
    }

    /**
     * {@link #available()} 为 false 时的原因，可用时返回 null。
     */
    default String unavailableReason() {
        return null;
    }
}
```

Create `src/main/java/org/xjcraft/senkosan/bluemap/visibility/PlayerVisibility.java`:

```java
package org.xjcraft.senkosan.bluemap.visibility;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.xjcraft.senkosan.bluemap.utils.Log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * opt-in 状态：谁要求从地图上隐藏自己。持久化 + 同步到 BlueMap。
 */
public final class PlayerVisibility {

    private static final String KEY = "players";

    private final Path file;
    private final VisibilityBackend backend;
    private final Set<UUID> hidden = new LinkedHashSet<>();

    public PlayerVisibility(Path file, VisibilityBackend backend) {
        this.file = file;
        this.backend = backend;
        load();
    }

    public boolean available() {
        return backend.available();
    }

    public String unavailableReason() {
        return backend.unavailableReason();
    }

    public synchronized boolean isHidden(UUID playerId) {
        return hidden.contains(playerId);
    }

    public synchronized void hide(UUID playerId) {
        if (hidden.add(playerId)) {
            persist();
            backend.setHidden(playerId, true);
            backend.flush();
        }
    }

    public synchronized void show(UUID playerId) {
        if (hidden.remove(playerId)) {
            persist();
            backend.setHidden(playerId, false);
            backend.flush();
        }
    }

    private void load() {
        if (file == null || !file.toFile().isFile()) {
            return;
        }
        YamlConfiguration cfg = new YamlConfiguration();
        try {
            cfg.load(file.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            Log.warning("读取 " + file.getFileName() + " 失败，按空列表处理: " + e.getMessage());
            return;
        }
        for (String raw : cfg.getStringList(KEY)) {
            try {
                hidden.add(UUID.fromString(raw));
            } catch (IllegalArgumentException e) {
                Log.warning("忽略非法 UUID: " + raw);
            }
        }
        for (UUID id : hidden) {
            backend.setHidden(id, true);
        }
        backend.flush();
    }

    /**
     * 先写临时文件再原子替换：崩溃时宁可保留旧文件，也不能留下半截内容让所有人重新可见。
     */
    private void persist() {
        YamlConfiguration cfg = new YamlConfiguration();
        List<String> raw = new ArrayList<>(hidden.size());
        for (UUID id : hidden) {
            raw.add(id.toString());
        }
        cfg.set(KEY, raw);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            cfg.save(tmp.toFile());
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            Log.warning("保存 " + file.getFileName() + " 失败: " + e.getMessage());
        }
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `"$MVN" -q test -Dtest=PlayerVisibilityTest`
Expected: 5 个测试全绿。

- [ ] **Step 5: 提交**

```bash
git add src/main/java/org/xjcraft/senkosan/bluemap/visibility/ \
        src/test/java/org/xjcraft/senkosan/bluemap/visibility/
git commit -m "feat: 通过内部 PluginState 保留地图可见性 opt-in"
```

---

## Task 7: 命令层精简（show/hide 接入 PlayerVisibility）

**Files:**
- Modify: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/ICmd.java`
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/ShowCmd.java`
- Create: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/HideCmd.java`
- Modify: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/RenderCmd.java`
- Modify: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/RemoveMarkerSetCmd.java`
- Modify: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/XBMCommandHandler.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/ShowOnlinePlayerCmd.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/HideOnlinePlayerCmd.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/ChangeMarkerCmd.java`

- [ ] **Step 1: 新建 `ShowCmd`**

语义与原来相反的一半逻辑：`show` 表示「在地图上显示我」，即从隐藏集合移除。

Create `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/ShowCmd.java`:

```java
package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;
import org.xjcraft.senkosan.bluemap.visibility.PlayerVisibility;

import java.util.List;

public class ShowCmd extends ICmd {

    private final PlayerVisibility visibility;

    public ShowCmd(PlayerVisibility visibility) {
        super("show", "在卫星地图上显示自己");
        this.visibility = visibility;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("只有玩家才能执行该命令！");
            return true;
        }
        if (!visibility.available()) {
            String reason = visibility.unavailableReason();
            sender.sendMessage(reason != null ? reason : "当前无法操作地图可见性，请联系管理员。");
            return true;
        }
        visibility.show(player.getUniqueId());
        sender.sendMessage("等会卫星地图上应该会显示您了，可能需要几秒钟。");
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1, 1);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb show", "在卫星地图上显示自己");
    }
}
```

- [ ] **Step 2: 新建 `HideCmd`**

Create `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/HideCmd.java`:

```java
package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;
import org.xjcraft.senkosan.bluemap.visibility.PlayerVisibility;

import java.util.List;

public class HideCmd extends ICmd {

    private final PlayerVisibility visibility;

    public HideCmd(PlayerVisibility visibility) {
        super("hide", "在卫星地图上隐藏自己");
        this.visibility = visibility;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("只有玩家才能执行该命令！");
            return true;
        }
        if (!visibility.available()) {
            String reason = visibility.unavailableReason();
            sender.sendMessage(reason != null ? reason : "当前无法操作地图可见性，请联系管理员。");
            return true;
        }
        visibility.hide(player.getUniqueId());
        sender.sendMessage("您的在线图标已从卫星地图上隐藏，若正在显示，几秒内会消失。");
        player.playSound(player.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1, 1);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb hide", "在卫星地图上隐藏自己");
    }
}
```

- [ ] **Step 3: 改 `RenderCmd` 与 `RemoveMarkerSetCmd` 为构造注入**

`RenderCmd` 替换为：

```java
package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;

import java.util.List;
import java.util.function.Consumer;

public class RenderCmd extends ICmd {

    private final Runnable renderAll;
    private final Consumer<String> renderOne;

    public RenderCmd(Runnable renderAll, Consumer<String> renderOne) {
        super("render", "渲染BlueMap上玩家基地与家的图标", "render");
        this.renderAll = renderAll;
        this.renderOne = renderOne;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        if (args == null || args.length < 1) {
            renderAll.run();
            sender.sendMessage("开始渲染所有玩家基地与家的图标，完成后会另行通知。");
            return true;
        }
        String playerName = args[0];
        renderOne.accept(playerName);
        sender.sendMessage("正在渲染玩家 " + ChatColor.GOLD + playerName + ChatColor.WHITE + " 的基地与家的图标...");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return args != null && args.length == 1 ? List.of("玩家名") : List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb render", "渲染所有玩家基地与家的图标");
        this.appendNewLine("/xjb render <player>", "渲染指定玩家基地与家的图标");
    }
}
```

`RemoveMarkerSetCmd` 替换为：

```java
package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.command.CommandSender;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;

import java.util.List;

public class RemoveMarkerSetCmd extends ICmd {

    private final Runnable clearAll;

    public RemoveMarkerSetCmd(Runnable clearAll) {
        super("remove", "删除标记集", "remove");
        this.clearAll = clearAll;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        clearAll.run();
        sender.sendMessage("所有家与基地标记已清空。");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb remove", "删除所有标记");
    }
}
```

- [ ] **Step 4: 改 `XBMCommandHandler` 支持构造注入子命令**

替换 `XBMCommandHandler` 的字段与构造：

```java
    private final Map<String, ICmd> subCommands = new LinkedHashMap<>();

    public XBMCommandHandler() {
    }

    public XBMCommandHandler register(String name, ICmd cmd) {
        subCommands.put(name.toLowerCase(java.util.Locale.ROOT), cmd);
        return this;
    }

    public ICmd getSubCommand(String cmdName) {
        return cmdName == null ? null : subCommands.get(cmdName.toLowerCase(java.util.Locale.ROOT));
    }
```

删除原来用双大括号初始化的 `subCommands` 字段（`{{ put("reload", ...); ... }}`）。

- [ ] **Step 5: 改 `HelpCmd` 用 Supplier 注入处理器**

`HelpCmd` 原来通过静态方法 `XJCraftBaseHomeBlueMapDrawer.getCommandHandler()` 取处理器，新入口里没有该静态方法。改为构造注入：

```java
package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;
import org.xjcraft.senkosan.bluemap.cmd.XBMCommandHandler;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class HelpCmd extends ICmd {

    private final Supplier<XBMCommandHandler> handlerSupplier;

    public HelpCmd(Supplier<XBMCommandHandler> handlerSupplier) {
        super("help", "获取提示", "help");
        this.handlerSupplier = handlerSupplier;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        XBMCommandHandler handler = handlerSupplier.get();
        if (args == null || args.length == 0) {
            sender.sendMessage(handler.getSubCmdsUsages());
            return true;
        }
        String cmdName = args[0].toLowerCase();
        ICmd cmd = handler.getSubCommand(cmdName);
        if (cmd == null || !cmd.hasPermission(sender)) {
            sender.sendMessage(ChatColor.RED + "没有找到指令" + cmdName);
            return true;
        }
        sender.sendMessage(cmd.getCmdUsage());
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        XBMCommandHandler handler = handlerSupplier.get();
        if (args == null || args.length == 0) {
            return handler.getSubCommandsMap().entrySet().stream()
                    .filter(e -> e.getValue().hasPermission(sender))
                    .map(Map.Entry::getKey)
                    .collect(Collectors.toList());
        }
        String prefix = args[0].toLowerCase();
        return handler.getSubCommandsMap().entrySet().stream()
                .filter(e -> e.getKey().startsWith(prefix) && e.getValue().hasPermission(sender))
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb help <子指令>", "获取指令的使用方法（不许套娃）");
    }
}
```

- [ ] **Step 6: 编译并删除旧命令类**

```bash
git rm src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/ShowOnlinePlayerCmd.java \
       src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/HideOnlinePlayerCmd.java \
       src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/ChangeMarkerCmd.java
"$MVN" -q compile
```

Expected: 编译**不一定通过**。本任务的命令类已不再引用旧管理器，但插件入口 `XJCraftBaseHomeBlueMapDrawer` 仍是旧实现（引用已改签名的命令构造器），因此会报错。这是预期状态——Task 8 会重写入口并恢复编译。此时只需确认错误**全部集中在入口类**，命令包本身无报错：

Run: `"$MVN" -q compile 2>&1 | grep -c "XJCraftBaseHomeBlueMapDrawer.java"`
Expected: 大于 0；命令包路径下无错误输出。

- [ ] **Step 6: 提交**

```bash
git add src/main/java/org/xjcraft/senkosan/bluemap/cmd/
git commit -m "feat: 命令层改为构造注入，show/hide 接入可见性开关"
```

> 说明：本任务结束后构建为红，Task 8 完成后恢复绿。两个任务需连续执行，中间不要发布。

---

## Task 8: 插件入口重写（生命周期 / 幂等 / 监听器反注册）

**Files:**
- Modify: `src/main/java/org/xjcraft/senkosan/bluemap/XJCraftBaseHomeBlueMapDrawer.java`
- Modify: `src/main/java/org/xjcraft/senkosan/bluemap/listener/AuditStatusChangeListener.java`
- Modify: `src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/ReloadConfigCmd.java`
- Modify: `src/main/resources/plugin.yml`
- Modify: `src/main/java/org/xjcraft/senkosan/bluemap/utils/Log.java`（移除对 `getInstance()` 的依赖）

- [ ] **Step 1: 重写插件入口**

完整替换 `XJCraftBaseHomeBlueMapDrawer.java`：

```java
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class XJCraftBaseHomeBlueMapDrawer extends JavaPlugin {

    private static final String MAP_NOT_FOUND =
            "未能正确获取BlueMap地图，请检查配置文件中 server-map-name 是否正确";

    private final AtomicBoolean initialized = new AtomicBoolean(false);
    /**
     * BlueMap reload 会再次触发 init()，而 shutdown() 已经关闭过线程池；
     * 因此 worker 每次 init 重建，不能声明为 final 并只建一次。
     */
    private volatile ExecutorService worker;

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
        renderer = new HomeBaseMarkerRenderer(sets, IconRegistry.loadDefaults());

        VisibilityBackend backend;
        if (BlueMapVisibilityBackend.isSupported()) {
            backend = new BlueMapVisibilityBackend();
        } else {
            Log.warning("当前 BlueMap 版本不支持隐藏在线玩家，/xjb hide|show 将被拒绝执行");
            backend = new VisibilityBackend() {
                @Override
                public void setHidden(java.util.UUID playerId, boolean hidden) {
                }

                @Override
                public boolean available() {
                    return false;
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
        // 不做命令存在性探测：dispatchCommand 对未知命令本身安全，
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
        onMainThread(() -> {
            if (locationSource == null || renderer == null) {
                return;
            }
            List<String> players = locationSource.listApprovedPlayers();
            if (players.isEmpty()) {
                // 目录缺失与「确实没有玩家」无法区分，清空会误删全部标记
                Log.warning("未扫描到任何已认证玩家，保留现有标记不做清空");
                return;
            }
            Map<MarkerKind, Map<String, PlayerPosition>> snapshot = new EnumMap<>(MarkerKind.class);
            for (MarkerKind kind : MarkerKind.values()) {
                snapshot.put(kind, new HashMap<>());
            }
            for (String player : players) {
                locationSource.homeLocation(player)
                        .filter(this::inMainWorld)
                        .ifPresent(p -> snapshot.get(MarkerKind.HOME).put(player, p));
                locationSource.baseLocation(player)
                        .filter(this::inMainWorld)
                        .ifPresent(p -> snapshot.get(MarkerKind.BASE).put(player, p));
            }
            worker().submit(() -> {
                renderer.clearAll();
                snapshot.forEach((kind, positions) ->
                        positions.forEach((player, position) -> write(player, kind, position)));
                Log.info("全部标记渲染完成");
            });
        });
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
```

- [ ] **Step 2: 重写监听器**

完整替换 `AuditStatusChangeListener.java`：

```java
package org.xjcraft.senkosan.bluemap.listener;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jim.bukkit.audit.Status;
import org.jim.bukkit.audit.apply.StatusChangeEvent;
import org.xjcraft.senkosan.bluemap.XJCraftBaseHomeBlueMapDrawer;

public class AuditStatusChangeListener implements Listener {

    private final XJCraftBaseHomeBlueMapDrawer plugin;

    public AuditStatusChangeListener(XJCraftBaseHomeBlueMapDrawer plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAuditStatusChange(StatusChangeEvent event) {
        Status status = event.getStatus();
        if (Status.APPLIED.equals(status) || Status.UNAPPLIED.equals(status)) {
            return;
        }
        plugin.renderOne(event.getPlayer().getName());
    }
}
```

- [ ] **Step 3: 改 `ReloadConfigCmd`**

替换为：

```java
package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.command.CommandSender;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;

import java.util.List;

public class ReloadConfigCmd extends ICmd {

    private final Runnable reload;

    public ReloadConfigCmd(Runnable reload) {
        super("reload", "重新加载配置并重绘标记", "reload");
        this.reload = reload;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        reload.run();
        sender.sendMessage("配置已重新加载，正在重绘标记。");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb reload", "重新加载配置并重绘标记");
    }
}
```

- [ ] **Step 4: 更新 `plugin.yml`**

```yaml
name: XJCraftBaseHomeBlueMapDrawer
version: '${project.version}'
main: org.xjcraft.senkosan.bluemap.XJCraftBaseHomeBlueMapDrawer
api-version: '1.18'
authors: [ senko ]
description: 为小鸡服适配的BlueMap绘制插件，渲染玩家的家与基地

depend:
  - XJCraftAudit
  - BlueMap

commands:
  xjb:
    description: 在BlueMap的地图上绘制玩家基地与家的命令方块Marker
    permission-message: 你还没有权限： <permission>
    permission: xjcraft.bluemap.default
    usage: "请输入 §6/xjb help§f 获取帮助"

permissions:
  xjcraft.bluemap.default:
    default: true
  xjcraft.bluemap.op:
    default: op
  xjcraft.bluemap.help:
    default: true
  xjcraft.bluemap.reload:
    default: op
  xjcraft.bluemap.render:
    default: op
  xjcraft.bluemap.remove:
    default: op
```

- [ ] **Step 5: 编译**

Run:
```bash
"$MVN" compile 2>&1 | grep -E "[ERROR].*\.java" | grep -oE "senkosan/bluemap/[^ :]*\.java" | sort -u
```

Expected: **编译失败，且报错文件必须全部落在 Task 9 的删除集内**（`listener/OnlinePlayerListener`、`manager/**`、`entity/PlayerInfo`、`marker/{HomeBaseMarkerBuilder,MarkerCreator,OnlinePlayerMarkerBuilder}`、`marker/strategy/**`、`utils/{MojangUtil,BlueMapUtil}`）。若出现幸存文件（入口类、`cmd/**`、`source/**`、`marker/{IconRegistry,MarkerKind,HomeBaseMarkerRenderer}`、`visibility/**`、`utils/Log`），那是本任务的缺陷，必须修。

- [ ] **Step 6: 提交**

```bash
git add src/main/java/org/xjcraft/senkosan/bluemap/XJCraftBaseHomeBlueMapDrawer.java \
        src/main/java/org/xjcraft/senkosan/bluemap/listener/AuditStatusChangeListener.java \
        src/main/java/org/xjcraft/senkosan/bluemap/cmd/subs/ReloadConfigCmd.java \
        src/main/resources/plugin.yml
git commit -m "refactor: 插件入口改为幂等初始化并反注册监听器"
```

---

## Task 9: 删除在线玩家子系统与旧构件

**Files:**
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/listener/OnlinePlayerListener.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/manager/**`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/entity/PlayerInfo.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/marker/OnlinePlayerMarkerBuilder.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/marker/HomeBaseMarkerBuilder.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/marker/MarkerCreator.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/marker/strategy/**`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/utils/MojangUtil.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/utils/BlueMapUtil.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/enums/MarkerType.java`
- Delete: `src/main/java/org/xjcraft/senkosan/bluemap/constants/MapConstants.java`

- [ ] **Step 1: 删除文件**

```bash
cd src/main/java/org/xjcraft/senkosan/bluemap
git rm -r manager entity enums constants marker/strategy
git rm listener/OnlinePlayerListener.java \
       marker/OnlinePlayerMarkerBuilder.java \
       marker/HomeBaseMarkerBuilder.java \
       marker/MarkerCreator.java \
       utils/MojangUtil.java \
       utils/BlueMapUtil.java
```

- [ ] **Step 2: 编译并逐个修复残留引用**

Run: `"$MVN" -q compile`
Expected: 失败信息列出仍引用被删类的文件。按下面的规则修：

| 残留引用 | 处理 |
|---|---|
| `MarkerType` | 改为 `MarkerKind` |
| `MapConstants.*` | 改为 `MarkerKind` 上的常量或字面量 |
| `XJCraftBlueMapContext` | 删除该调用，改用 `XJCraftBaseHomeBlueMapDrawer` 的公开方法（`renderAll`/`renderOne`） |
| `BlueMapUtil.BaseIcon` | 改为 `MarkerKind` + `IconRegistry` |
| `MojangUtil` | 直接删除相关代码 |

- [ ] **Step 3: 全量测试**

Run: `"$MVN" -q test`
Expected: 所有测试通过（SmokeTest + 4 个测试类）。

- [ ] **Step 4: 打包并检查产物不含 BlueMap 类**

```bash
"$MVN" -q -DskipTests package
unzip -l target/BlueMapAdaptor-1.3.0.jar | grep -c "de/bluecolored" || true
```

Expected: 输出 `0`（`provided` / `system` 依赖不会进 shade 产物）。

- [ ] **Step 5: 提交**

```bash
git add -A src/main/java
git commit -m "refactor: 删除自研在线玩家子系统，改由 BlueMap 原生能力提供"
```

---

## Task 10: 文档与集成验证

**Files:**
- Modify: `README.md`

- [ ] **Step 1: 更新 README**

把「兼容性」「配置」「指令」三节替换为：

```markdown
> 兼容性：
>
> `BlueMap`：**5.29+**
> `BlueMap-API`：**2.8.2**
> `Java`：**25+**

在线玩家位置由 BlueMap 原生的 `live-player-markers` 提供，本插件不再负责；玩家可用 `/xjb hide` / `/xjb show` 控制自己是否出现在地图上（依赖 BlueMap 内部状态，升级 BlueMap 后请回归验证）。

`cancel-render-on-startup: true` 时插件会在初始化后自动执行 `bluemap stop`，避免每次启动都整图重渲染；需要渲染时请手动 `bluemap start`。
```

- [ ] **Step 2: 集成验证清单（真实服务器）**

逐项执行并记录结果：

1. 启动服务器，日志出现「初始化完成」，且 `bluemap stop` 已执行。
2. 打开地图，家/基地图标显示正常，无 404，图标锚点居中（图标中心对准坐标）。
3. 关闭 HOME 集合（配置 `default-show-home: false`）时，家默认隐藏、基地默认显示。
4. `/xjb hide` → 原生在线玩家头像消失；`/xjb show` → 恢复。
5. 服务器重启后，上一步的隐藏状态仍然生效。
6. 修改某玩家在 Audit 中的坐标 → 触发状态变化 → 地图上该玩家标记位置更新，且只更新一次。
7. `/xjb render` → 全量重绘；`/xjb remove` → 清空；`/xjb reload` → 重载配置并重绘。
8. `/bluemap reload` → 插件日志无重复初始化，标记仍在。

- [ ] **Step 3: 提交**

```bash
git add README.md
git commit -m "docs: 更新为 BlueMap 5.29 / Java 25 的兼容性与在线玩家说明"
```

---

## 完成标准

- `"$MVN" -q test` 全绿。
- `"$MVN" -q -DskipTests package` 产出 `target/BlueMapAdaptor-1.3.0.jar`，且 jar 内无 `de/bluecolored/**`。
- Task 10 的 8 项集成验证全部通过并记录在 PR/commit 描述中。
- 仓库中不再存在任何 `online-player.yml` 白名单渲染逻辑（该文件仅存 UUID 列表）。
