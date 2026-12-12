# Containment · 收容

Minecraft 26.1.2，NeoForge 26.1.2.130，JDK 25。唯一项目内依赖为 `org.unitego:SeedOfLight:0.1.1`，可通过同级源码或 Maven Local 消费。独立入口为 `./gradlew classes test`、`runClient`、`runServer`。

内置内容由已安装的 Mod 提供。没有异想体时不生成替代档案；第三方仍可提交自己的工作上下文。Java API 与数据包走相同的服务端结算。不会因为可选物品不存在而创建空气物品或扣除代价。

## 独立设施工作与研究

从服务端线程调用 `FacilityService.find(server)` 获取光之种定义的接口。独立模式才注册该服务，原 `lobecorp` 在场时不创建第二本台账。使用 `create` 创建设施后由调用方保管 UUID，只有创建时的主管有权开班、派工、研究和制作。持久状态保存在主世界的 `containment:facilities`，不读写旧设施存档。

数据包 `data/example/containment/work_programs/orchid.json` 定义 `example:orchid` 的工作方案。工作类型是带命名空间的 ID。未指定两个 `per_box` 字段时，每个正向箱格各产生 1 点待结算能源和物种研究点。一个方案最多 4096 箱，阶段必须具有不同 ID，按列表顺序解锁。将完整方案的 `enabled` 改为 `false` 可停用 Java 默认值。

```json
{
  "boxes": 10,
  "preferences": {"example:study": 0.75, "lobecorp:attachment": 0.5},
  "energy_per_box": 2,
  "points_per_box": 1,
  "research_stages": [
    {"id": "example:observation", "points": 4, "blueprints": ["example:crystal"]}
  ]
}
```

`start` 接受由服务端站点创建的 `Assignment` 和 `Site`。宿主负责校验房间、标本和员工权限，必须在 `validate` 中检查 `unit` 和 `claimVersion`。每名工作者和每个单元同一时刻只运行一个任务。工作持续 200 至 360 刻，基准 280 刻，速度变化保留进度。`status` 返回正负箱格和暂停状态。提前离开只结算已产生的箱格，失效和取消则完全不结算。完整工作从队列移除后才发奖，员工礼物交给主管，剩余物品在工作者位置按主管 UUID 保护掉落。

`progress` 返回独立的能源与研究余额。`settleShift` 要求达到目标；`terminateShift` 清空暂存能源并扣除不超过现有余额的惩罚。二者都终止本设施的工作。`unlock` 逐阶段扣研究点；`manufacture` 比较 `available` 给出的原始报价，检查材料、产物空间和已结算能源后才扣费。服务器重启或成功重载会取消运行中的任务，不清除已入账的进度。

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

独立服务可由 Java 站点驱动，尚未移交原设施方块、房间与员工 AI、互动奖励窗口、反击及突破、指挥家 HUD 和网络界面。不可据此认定旧存档可直接移除原模组。
