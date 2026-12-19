# 数据包配置

[返回模组首页](../README.md)

## 重载与优先级

服务器通过 `/reload` 重新收集 Java 默认规则和数据包。同 ID 先按资源包优先级选取，再覆盖 Java 注册；移除数据包后恢复默认。格式非法时报告资源路径并拒绝该次重载。Java 接口见 SeedOfLight 仓库的 `GatherWorkRewardsEvent`、`GatherBlueprintsEvent`、`WorkCompletedEvent`、`QueryBlueprintsEvent`。

奖励池重载时只解析已注册物品和数量，抽中后使用原版物品模板创建新栈。实际堆叠上限由绑定后的物品组件决定，超限时原版记录警告并跳过该次发放。

## 服务器收容配置

独立收容读取 `containment-server.toml` 的 `[containment]` 段。`wild_region_width` 默认 256 格，新登记按维度、物种和网格去重，负坐标向下取整。调整宽度时沿用已登记的网格编号。`wild_shell_timeout` 默认 12000 游戏刻，只在生成野外卵壳时计算截止刻。两个值均为正整数。

`facility_capacity` 默认每座设施 24 个名额，`supervisor_capacity` 默认同一主管所有设施合计 48 个。两者均为正整数。收容中、复活中和已出逃的标本占用名额。迁移中的标本、休眠卵和野外卵壳不占名额。调低上限后保留现有绑定，新增标本按新上限检查。旧独立世界缺少全局房间登记的部分，在核心区块加载时逐步补录。旧整合版按已核验的单元和账本身份导入。

房间内部最小尺寸由 `min_room_width`、`min_room_length`、`min_room_height` 指定，默认 5 × 5 × 4。最大尺寸对应 `max_room_width`、`max_room_length`、`max_room_height`，默认 15 × 15 × 10。六个值的范围都是 1 至 32，允许水平旋转，长宽必须按同一朝向同时满足上下限。重新扫描和工作结算会复核尺寸。

## 工作方案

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

独立站点的方案可选 `"risk":{"counter":3,"escapable":true,"retaliation":{"erosion":3.5}}`。省略时不反击且不出逃。未防护的负箱触发 `WorkIncidentEvent.Retaliation`，Java 监听器可取消默认反击。物理扣生命，精神扣理智，侵蚀同时扣生命和理智，灵魂扣灵魂值。承伤读取光之种属性。独立版理智和灵魂保存在工作者身上，每 20 刻恢复 1 点，超额伤害扣生命；未接入旧宿主的恢复系统。死亡取消本次结算。

## 工具与观察

工具按实体 ID 登记，开班后在终端操作。`data/example/containment/tool_programs/orchid.json` 示例：

```json
{"mode":"BORROWED","duration_ticks":1200,"heal":2,"research_stages":[{"id":"example:usage","points":1}]}
```

`INSTANT` 时限必须为 0。`CHANNELLED` 和 `BORROWED` 必须指定正时限，在到期前再次操作终端归还。驻留须在房内，可在室内另设终端。借用需要背包空位，发放绑定本次使用的工具凭证。归还、超时或凭证离开主背包时结束借用，旧凭证不能用于下一次归还。正常完成才治疗、增加观察，每种工具每个设施最多两点，消费后不重置。工具不产箱；转化工具仅在实际消耗生命或吸收值时增加能源。断线、换班、重载、核心或标本失效均可中断使用。

## 设施规则

`data/lobecorp/containment/facility_rules/default.json` 整体覆盖 `FacilityRules.Configure` 提供的 Java 默认规则。以下为内置默认值，省略的字段按内置值补齐。界面和服务端消耗共用同一份配置，重载不追溯修改已付候选的退款金额或既有截止时间。

```json
{
  "hire_emeralds": 8, "exchange_emeralds": 16, "extract_energy": 30,
  "echo_shards": 1, "conversion_energy": 4,
  "meltdown_interval": 2400, "meltdown_duration": 1200,
  "suppressor_cooldown": 200, "relocation_cooldown": 1200
}
```

`facility_rules/default.json` 可加入 `"incidents":{"bird_research":30,"blessing_limit":12,"swan_cooldown":40,"swan_damage":3,"meltdown_penalty":10}`。同一设施同一维度三鸟出逃，全部镇压后发放终末鸟研究点。黑天鹅之梦只对造成生命损失的直接近战触发精神反击。疫医在完整结算时按工作者 UUID 去重登记祝福，达到上限且白夜提供者可用时转换活体并保留标本身份。融毁超时仅扣本班待结算能源。

## 档案挑战与考验

`data/lobecorp/containment/challenges/special_archive/{memory,trace,mirror}.json` 分别配置三种挑战。`data/lobecorp/containment/challenges/midnight_cleanup.json` 配置融毁考验，默认关闭。以下示例启用第三次融毁触发的考验，每班仅成功启动一次，结算或终止后清理。`quota` 为每波数量，整场最多生成 `quota × multiplier` 名，`echo_shards` 为每名参与者的额外掉落数，默认 0。重载仅影响下一次启动。Java 默认值入口为光之种 `ChallengeRules.Configure`。

```json
{"enabled":true,"duration":6000,"width":128,"quota":1,"multiplier":10,"reinforce_ticks":100,"meltdown_threshold":3,"echo_shards":1}
```

## 镇压与挑战掉落

在设施规则或任一挑战规则中加入 `"loot_table": "example:entities/bonus"`，用 `data/example/loot_table/entities/bonus.json` 替换额外的回响碎片。设施规则用于镇压突破标本，挑战规则用于有效挑战中的清道夫。以下示例额外掉落一颗紫水晶碎片。

```json
{
  "type": "minecraft:entity",
  "pools": [
    {"rolls": 1, "entries": [{"type": "minecraft:item", "name": "minecraft:amethyst_shard"}]}
  ]
}
```

省略 `loot_table` 时仍使用 `echo_shards`。指定的表不存在或抽取结果为空时不补发碎片。原有死亡掉落保持不变。挑战启动时保存表 ID，重载同名表会影响之后的抽取。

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
