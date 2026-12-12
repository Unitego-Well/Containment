# Containment · 收容

Minecraft 26.1.2，NeoForge 26.1.2.130，JDK 25。唯一项目内依赖为 `org.unitego:SeedOfLight:0.1.3`，可通过同级源码或 Maven Local 消费。独立入口为 `./gradlew classes test`、`runClient`、`runServer`。

内置内容由已安装的 Mod 提供。没有异想体时不生成替代档案；第三方仍可提交自己的工作上下文。Java API 与数据包走相同的服务端结算。不会因为可选物品不存在而创建空气物品或扣除代价。

## 玩家操作

独立版 `0.1.2` 在创造模式的功能方块栏提供收容核心、气密隔离门、设施连接器、工作终端、总控台和 E.G.O 研发台。安装旧 `lobecorp` 时仍由旧宿主接管。请使用独立测试世界，原设施存档尚未迁移。

1. 建造内部宽、长各 5 至 15 格，高 4 至 10 格的封闭房间。用完整碰撞方块围住地面、顶面和四壁。站在房外朝室内放置墙上的核心和气密门，门内外两格高度留空。一个房间只放一个朝向室内的核心。门打开 20 刻后自动关闭，门口有活体时延后。
2. 放置者为主管。用连接器右击核心，再右击同维度 32 格内的工作终端。对总控台、研发台分别重复。若要共用账本，用连接器选已有核心，再点还没打开面板或分配账本的新核心。已建账的核心不能合并。拆除核心会使站点连接失效，拆除最后一个核心后无法从站点访问该账本。
3. 房间中只留一个有工作方案的非玩家活体，关门后空手右击核心登记。方案 ID 必须与实体类型 ID 相同。安装异想体后可用 `lobecorp:der_freischutz` 测试。只装前置和收容时，可在数据包的 `data/minecraft/containment/work_programs/cow.json` 使用下文的工作方案，并在室内放一头牛。
4. 在总控台输入正整数能源目标并开班。在门外 6 格内操作工作终端，选择工作类型，600 游戏刻内进门并关门。等待入室和开门暂停期间不产箱。离室只结算已产箱，标本死亡、离室或房间失效时取消任务。要更换标本，先在核心解除登记。
5. 达到目标后在总控台结算。紧急结束需输入 `STOP`，会放弃本班暂存能源。工作终端按顺序消耗研究点解锁阶段，研发台用已结算能源和背包材料制作已解锁且产物已安装的蓝图。

操作使用原版对话框。每个面板只可提交一次，有效期 600 游戏刻。离开站点 8 格、重新绑定、替换方块或标本、开启新班次和成功重载均可使先前操作失效。工作时逐刻检查区块、核心、标本和门，每 10 刻核对房间结构，提前离室和完成前再核对一次。检查不会主动加载区块。

## 高阶收容

重型液压防爆门与逆卡巴拉能量闸门均占两列三层，面对室内放置，第二列在主控顺时针方向。完整门组用主控统一开闭，关门检查整个门洞。气密门评级为 2，液压门为 4，能量闸门顶部供电时由 4 升至 5，可阻断已登记室内标本的 NeoForge 越界传送。单向防爆观测窗朝向放置者，工作观察只允许从正面穿过；两侧均保留碰撞。

核心显示的稳定度以最弱边界计算，墙体取硬度和一半抗爆值中的较小值，再与门的最低评级合并并除以方案的 `risk.rating`（1 至 5）。未指定时按 1 计算。边界上有供电抑止器时，单元可抵消一次工作或融毁引起的计数下降，共享 200 刻冷却并随核心保存。

## 员工派遣

主管可在总控台招募员工，每人 8 颗绿宝石。仅在台侧有可站立的空位且生成成功后收费。工作终端按距离列出 64 格内最多 16 名同设施的空闲员工。派遣后员工前往最近的门，进入室内并等待关门后与玩家共用工作队列。取消、超时、重载或完成后员工尝试原路出门。已加入指挥家队伍的员工不能同时派工。

用连接器选核心再点门即可绑定。两扇门绑定同一核心并关闭后，依次选择两扇门建立互锁；连续选择同一扇门可解绑。员工按外门、内门顺序进入，按相反顺序退出，两门应同向朝室内。关联门未加载、已打开或身份不符时拒绝开门。登记后从外侧进入需要主管本人预约，室内向外通行仍受互锁约束。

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

## 工作互动

默认按 `R` 互动，可在键位设置中修改。工作有 2 至 3 次机会。按提示对准目标，本能要求 2.5 格内且空手或持肉，洞察要求与标本相距 2 至 8 格并对准粒子标记，沟通要求双手空置、距离 2 至 5 格且在中心节拍的 6 刻内，压迫要求 3 格内持木棍潜行并持续瞄准 6 刻。员工按工作成功率自动尝试。每次成功只保护下一箱，增加 15 个百分点成功率并免除该箱反击。服务端对机会、身份、时机、视线和站点再次核验。自定义工作 ID 不套用内置互动。

## 工作风险

开班 2400 刻后，首个满足条件的已加载计数型核心进入 1200 刻融毁倒计时。每个设施每 2400 刻最多新增一次。倒计时随账本保存，正式工作时解除。到期后在房间和标本可验证时扣一次计数。回溯之钟每隔 200 刻可充一次，满三次后再次使用可清除本设施尚未到期的融毁。

独立站点的方案可选 `"risk":{"counter":3,"escapable":true,"retaliation":{"erosion":3.5}}`。省略时不反击且不出逃。未防护的负箱触发 `WorkIncidentEvent.Retaliation`，Java 监听器可取消默认反击。物理扣生命，精神扣理智，侵蚀同时扣生命和理智，灵魂扣灵魂值。承伤读取光之种属性。独立版理智和灵魂保存在工作者身上，每 20 刻恢复 1 点，超额伤害扣生命；未接入旧宿主的恢复系统。死亡取消本次结算。

负箱多于正箱的有效结算使计数减少 1。解除再登记不能刷回剩余计数。可出逃标本归零时解除登记、打开最近的气密门并发送 `WorkIncidentEvent`；重新关门收容后再登记可撤销追击。第三方 `FacilityService.Site` 自行实现标本及风险处理，不自动向任意 Java 工作者施加反击。

## 工具与观察

工具按实体 ID 登记，开班后在终端操作。`data/example/containment/tool_programs/orchid.json` 示例：

```json
{"mode":"BORROWED","duration_ticks":1200,"heal":2,"research_stages":[{"id":"example:usage","points":1}]}
```

`INSTANT` 时限必须为 0。`CHANNELLED` 和 `BORROWED` 必须指定正时限，在到期前再次操作终端归还。驻留须在房内，可在室内另设终端。借用状态由服务端记录，不发可转移的物品。正常完成才治疗、增加观察，每种工具每个设施最多两点，消费后不重置。工具不产箱；转化工具仅在实际消耗生命或吸收值时增加能源。断线、换班、重载、核心或标本失效均可中断使用。

通过光之种的 `GatherToolProgramsEvent` 发布方案和按使用模式注册的 Java 效果。数据包可用 `effect` 引用注册 ID，例如 `lobecorp:research_notes`。未知效果或使用模式不匹配时方案不可用。`enabled: false` 关闭同 ID 的默认方案。常规工作与工具不得共用同一个实体 ID，冲突时终端优先常规工作。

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

按 `K` 打开原版指挥面板。瞄准自己的空闲员工可编入或释放，非员工单位需要游戏管理员权限。指向地面可让同维度 64 格内最多 32 个队员编队移动，也可以停止、返回或对符合阵营条件的目标下令。服务端自行射线选取目标，指令绑定发起者、维度和当时的队员，不加载远端区块。普通生物执行目标指令需要自身 AI 支持。特殊门禁、房间稳定度和原版俯视镜头、技能栏等仍由旧工程提供。
