# Containment · 收容

Minecraft 26.1.2，NeoForge 26.1.2.130，JDK 25。唯一项目内依赖为 `org.unitego:SeedOfLight:0.1.0`，可通过同级源码或 Maven Local 消费。独立入口为 `./gradlew classes test`、`runClient`、`runServer`。

内置内容由已安装的 Mod 提供。没有异想体时不生成替代档案；第三方仍可提交自己的工作上下文。Java API 与数据包走相同的服务端结算。不会因为可选物品不存在而创建空气物品或扣除代价。

## 工作奖励

`data/example/containment/work_rewards/orchid_bonus.json` 对应规则 ID `example:orchid_bonus`。一个文件一次独立抽取；抽取前剔除未注册物品，剩余条目按权重抽取一个。`work_type` 可省略，`count` 和 `weight` 默认 1。正产量等于阈值时可触发。`chance: 0` 可以禁用同 ID 的 Java 规则或回调。

```json
{
  "abnormality": "example:orchid",
  "work_type": "lobecorp:attachment",
  "minimum_positive_ratio": 0.5,
  "chance": 0.25,
  "rewards": [
    {"item": "minecraft:amethyst_shard", "count": 2, "weight": 3},
    {"item": "othermod:gem", "weight": 1}
  ]
}
```

内置礼物规则的 ID 等于异想体 ID。例如要覆盖魔弹射手，使用 `data/lobecorp/containment/work_rewards/der_freischutz.json`，`abnormality` 写 `lobecorp:der_freischutz`。

## 研发蓝图

`data/lobecorp/containment/blueprints/magic_bullet_weapon.json` 覆盖原蓝图 ID。`stage` 指定已经解锁的研究阶段；省略时沿用原蓝图解锁记录。新增蓝图需要可达的阶段。`enabled: false` 隐藏蓝图。缺失材料或产物时，展示和实际制作都不可用。

```json
{
  "abnormality": "lobecorp:der_freischutz",
  "output": "lobecorp:magic_bullet_weapon",
  "energy": 48,
  "ingredients": [{"item": "minecraft:copper_ingot", "count": 8}],
  "stage": "lobecorp:der_freischutz/escape_weapons"
}
```

服务器通过 `/reload` 重新收集 Java 默认规则和数据包。同 ID 先按资源包优先级选取，再覆盖 Java 注册；移除数据包后恢复默认。格式非法时报告资源路径并拒绝该次重载。Java 接口见 SeedOfLight 仓库的 `GatherWorkRewardsEvent`、`GatherBlueprintsEvent`、`WorkCompletedEvent`、`QueryBlueprintsEvent`。

## 指挥家

独立模式通过 `ConductorData.get(server)` 管理队伍、成员和待交付指令；`putTeam`、`join`、`update`、`remove` 在服务端线程调用。基础移动、返回和目标指令使用实体导航及公共阵营关系。与旧整合项目同装时，由原指挥家持有存档与实体附件，禁止双写。

独立项目尚未包含原设施方块、员工全流程、指挥家 HUD、专项能力与全部网络交互。完整工作循环目前由联合工程接入。
