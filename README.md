# XJCraftBaseHomeBlueMapDrawer

## 描述

顾名难思义，这其实是一个为`XJCraft(小鸡服)`适配的插件，支持在`BlueMap(某卫星地图)`上渲染出已过审核玩家的`Home(小镇/家)`和`Base(基地/生存区域)`。在线玩家的位置显示由 BlueMap 原生的 `live-player-markers` 提供，玩家可通过`/xjb [show | hide]`决定自己是否出现在地图上（该开关依赖 BlueMap 内部状态，升级 BlueMap 后请回归验证）。


## 效果

- `小镇`和`基地`分开显示

> `小镇`的Marker默认不显示，防止预览地图时影响观察
>
> (可通过配置文件修改)。

![](https://gcore.jsdelivr.net/gh/Shinyoki/images_repository/blog_images/20220814145417.png)

- 在线玩家位置动态显示（BlueMap 原生能力）
> 玩家可以输入 `/xjb [show | hide]` 来决定是否让自己的位置显示在地图上。
> 
![](https://gcore.jsdelivr.net/gh/Shinyoki/images_repository/blog_images/20230205210005.png)

# 配置文件

- `config.yml`

```yml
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

`cancel-render-on-startup: true` 时插件会在初始化后自动执行一次 `bluemap stop`，避免每次启动都整图重渲染；需要渲染时请手动执行 `/xjb render` 或 `bluemap start`。

# 指令

![](https://gcore.jsdelivr.net/gh/Shinyoki/images_repository/blog_images/20230205210404.png)

# 需知

- 前置插件[AuditPlugin(小鸡服认证插件)](https://github.com/XJcraft/XJCraftAudit)和`BlueMap(某卫星地图插件)`。
- 不同版本里插件配置存在变动，需要提前删除旧的配置文件，否则部分功能会沿用默认配置。

> 兼容性：
>
> `BlueMap`：**5.29+**<br/>
> `BlueMap-API`：**2.8.2**<br/>
> `Java`：**25+**

# TODO

- 摸鱼