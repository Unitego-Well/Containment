# Containment · 收容

Minecraft 26.1.2，NeoForge 26.1.2.130，JDK 25。唯一项目内依赖为 `org.unitego:SeedOfLight:0.1.8`，可通过同级源码或 Maven Local 消费。独立入口为 `./gradlew classes test`、`runClient`、`runServer`。

内置内容由已安装的 Mod 提供。没有异想体时不生成替代档案；第三方仍可提交自己的工作上下文。Java API 与数据包走相同的服务端结算。不会因为可选物品不存在而创建空气物品或扣除代价。

显式授权后可在同级检出 Lobecorp 时运行 `./gradlew -PheadlessGame=true test`。该模式只跑无头世界用例，复用测试服务器源码，不加载旧宿主。可选 `-PlegacyWorldCopy=<离线世界副本的绝对路径>` 再复制到临时目录验证旧版主世界收容核心，要求账本非空且对应核心仍存在。普通 `test` 不启动服务器。检查 `build/minecraft-junit/logs/latest.log` 中的缺失注册项和存档警告，核心验证通过不表示可安全从原世界移除 Mod。

已授权的隐藏客户端测试使用 `./gradlew -PclientSmokeBatch=<全新批次名> runSmokeClient`。新目录位于 `build/client-smoke/<批次>/game`，不复用个人设置、存档或端口。测试模组仅在专用运行中加载，隐藏窗口、禁止抓取鼠标，在新世界内用游戏按键映射打开指挥家，验证服务端回包及相机，保存后自动退出。普通入口不加载该夹具。检查 `logs/latest.log` 中的 `SMOKE` 和资源错误，不以流程完成替代画面验收。

联调仓的 `-Suite Clients` 还会运行五模组组合。在新玩家的真实 Curios 槽位依次验证魔弹未佩戴、佩戴、卸下的同刻数值，随后穿戴理解背饰、触发接触、进入俯视、单选女皇施放加护，再验证切割体提交一次。Curios 只在该夹具的编译类路径上显式声明，正式收容不依赖饰品或 Curios。

`-Suite Photon` 在单独的五模组隐藏客户端中启用 `-PsmokePhoton=true`，依赖联调仓的 `resources/ldlib2/assets/photon/fx/first_effect.fx`。测试资源仅进入 `clientSmoke`，验证光之种的特效启动与缺失回退，不进入正式资源。自定义运行配置与主游戏类路径对齐版本，避免加载间接依赖的旧 fastutil。

## 玩家操作

`facility_rules/default.json` 可加入 `"incidents":{"bird_research":30,"blessing_limit":12,"swan_cooldown":40,"swan_damage":3,"meltdown_penalty":10}`。同一设施同一维度三鸟出逃，全部镇压后发放终末鸟研究点。黑天鹅之梦只对造成生命损失的直接近战触发精神反击。疫医在完整结算时按工作者 UUID 去重登记祝福，达到上限且白夜提供者可用时转换活体并保留标本身份。融毁超时仅扣本班待结算能源。

独立版保留 `abnormality_egg_shell`、`containment_encapsulator` 和五级 `awakening_catalyst_*`。已登记标本死亡后，由签发设施主管用封装具右击卵壳，背包须留空位。催化剂右击核心时先取副手、再找背包中的休眠卵，匹配常规方案的 `risk.rating` 后才尝试放入，失败不消耗。原有直接放卵入口仍可用。

`WildClaims.reserve(supervisor, facility, subject)` 允许 Java 扩展在服务端关联已加载的野生实体。按维度、物种和 256 格分区限制占用，每区每物种一个。野生卵壳 12000 刻后失效。旧账本中的野生记录与卵壳按占用版本和实体身份校验，独立账本已消费的记录不从旧存档重复导入。未开启自动野外刷怪。

`containment:legacy_deliveries` 一次性接管旧账本明确标记的 `pending_shell_spawn` 和 `pending_recovery_drop`。仅处理无实体 UUID、有最后位置、版本与状态一致的记录。带期限的野生卵壳要求区域槽位版本和到期时间一致。未加载区块不强制加载，已有或已消费的记录不重复发放。无明确待发标记的迁移中标本仍保留原数据，不推测实体去向。

独立版在创造模式的功能方块栏提供收容核心、隔离门、设施连接器、工作终端、总控台、报警灯和 E.G.O 研发台。安装旧 `lobecorp` 时仍由旧宿主接管。迁移请使用世界副本。

1. 建造内部宽、长各 5 至 15 格，高 4 至 10 格的封闭房间。用完整碰撞方块围住地面、顶面和四壁。站在房外朝室内放置墙上的核心和气密门，门内外两格高度留空。一个房间只放一个朝向室内的核心。门打开 20 刻后自动关闭，门口有活体时延后。
2. 放置者为主管。用连接器右击核心，再右击同维度 32 格内的工作终端。对总控台、研发台分别重复。若要共用账本，用连接器选已有核心，再点还没打开面板或分配账本的新核心。已建账的核心不能合并。拆除核心会使站点连接失效，拆除最后一个核心后无法从站点访问该账本。
3. 房间中只留一个有工作方案的非玩家活体，关门后空手右击核心登记。方案 ID 必须与实体类型 ID 相同。安装异想体后可用 `lobecorp:der_freischutz` 测试。只装前置和收容时，可在数据包的 `data/minecraft/containment/work_programs/cow.json` 使用下文的工作方案，并在室内放一头牛。
4. 在总控台输入正整数能源目标并开班。在门外 6 格内操作工作终端，选择工作类型，600 游戏刻内进门并关门。等待入室和开门暂停期间不产箱。离室只结算已产箱，标本死亡、离室或房间失效时取消任务。要更换标本，先在核心解除登记。
5. 达到目标后在总控台结算。紧急结束需输入 `STOP`，会放弃本班暂存能源。工作终端按顺序消耗研究点解锁阶段，研发台用已结算能源和背包材料制作已解锁且产物已安装的蓝图。

操作使用原版对话框。每个面板只可提交一次，有效期 600 游戏刻。离开站点 8 格、重新绑定、替换方块或标本、开启新班次和成功重载均可使先前操作失效。工作时逐刻检查区块、核心、标本和门，每 10 刻核对房间结构，提前离室和完成前再核对一次。检查不会主动加载区块。

## 高阶收容

原版双层门可配合自定义门控节点使用。节点朝向室内，在其顺时针侧放置两格高的门，使用未选中目标的连接器右击节点绑定。节点控制红石输出，房间同时检查真实门体两半。报警灯可空手切换，绑定核心后每秒根据突破或融毁状态更新并输出红石。

重型液压防爆门与逆卡巴拉能量闸门均占两列三层，面对室内放置，第二列在主控顺时针方向。完整门组用主控统一开闭，关门检查整个门洞。气密门评级为 2，液压门为 4，能量闸门顶部供电时由 4 升至 5，可阻断已登记室内标本的 NeoForge 越界传送。单向防爆观测窗朝向放置者，工作观察只允许从正面穿过；两侧均保留碰撞。

核心显示的稳定度以最弱边界计算，墙体取硬度和一半抗爆值中的较小值，再与门的最低评级合并并除以方案的 `risk.rating`（1 至 5）。未指定时按 1 计算。边界上有供电抑止器时，单元可抵消一次工作或融毁引起的计数下降，共享 200 刻冷却并随核心保存。

## 员工派遣

主管可在总控台招募员工，每人 8 颗绿宝石。仅在台侧有可站立的空位且生成成功后收费。工作终端按距离列出 64 格内最多 16 名同设施的空闲员工。派遣后员工前往最近的门，进入室内并等待关门后与玩家共用工作队列。取消、超时、重载或完成后员工尝试原路出门。已加入指挥家队伍的员工不能同时派工。

用连接器选核心再点门即可绑定。两扇门绑定同一核心并关闭后，依次选择两扇门建立互锁；连续选择同一扇门可解绑。员工按外门、内门顺序进入，按相反顺序退出，两门应同向朝室内。关联门未加载、已打开或身份不符时拒绝开门。登记后从外侧进入需要主管本人预约，室内向外通行仍受互锁约束。

## 独立设施工作与研究

从服务端线程调用 `FacilityService.find(server)` 获取光之种定义的接口。独立模式才注册该服务，原 `lobecorp` 在场时不创建第二本台账。使用 `create` 创建设施后由调用方保管 UUID，只有创建时的主管有权开班、派工、研究和制作。持久状态保存在主世界的 `containment:facilities`。

### 旧设施导入

先备份整个世界。独立模式下，旧方块首次加载时只读 `lobecorp:containment_facilities`，按位置、维度和单元 UUID 匹配。导入主管、班次、已结算和待结算能源、研究点、阶段、蓝图、融毁时间及抑止器冷却，保留在室活体 UUID 和占用版本。已有账户不覆盖、不重复入账。工作终端按单元恢复；其他站点只有在 32 格内唯一匹配时自动连接。无法确定目标时由原主管重新绑定。

导入覆盖空核心、`CONTAINED`、有明确实体的 `BREACHED`、提取候选和可核验的休眠卵凭证。`REVIVING` 等到期、封闭且空间可用时恢复。`RELOCATING` 只接回已核实 UUID、物种、版本和位置的原实体，不凭空补发。恢复中禁止重复登记或放卵。无法核实的旧核心保留旧字段，不自动认领。旧连接器坐标不作为有效授权，请重新选择。单元内的互锁、门体耐久和报警灯随已加载端点恢复，不覆盖新绑定。正在进行的旧遭遇和未完成的工作不自动接管。先在副本核对注册缺失清单、主管、账本和标本，回滚应还原完整备份。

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

## 休眠卵和档案

总控台提供 16 颗绿宝石或一个痕迹载体兑换随机休眠卵，也可以支付 30 已结算能源抽取最多三项候选，再次打开总控台选择。候选及已付费用保存到账本；候选缺失时重新打开总控台退费。未注册实体或没有工作、工具方案的物种不进入候选池。用卵右击签发设施的空核心，验证房间和空间后才消耗。签发记录按 UUID 与版本核销，复制的同一物品不能再次生成标本。

镇压已突破的标本可获得回响碎片；两个碎片和一张纸合成痕迹载体。特殊档案终端连接后显示设施已解锁的阶段。回忆挑战要求已有解锁历史，痕迹挑战在成功生成首名清道夫后扣一个痕迹载体，镜世界挑战不消耗材料。每座设施同一时间只能启动一个档案挑战。路线必须已加载且在世界边界内，参与者与增援计时随世界保存。客户端有 GeckoLib 时加载清道夫原模型和移动动画，没有时使用原版模型。

`ChallengeWaves` 每秒按玩家位置收集同维度最近的至多八条有效路线，仅变更时向该玩家同步。原生渲染客户端使用光之种 `HordeBatch` 绘制清道夫浪潮，按实际成员与玩家位置留出避让区域。未安装 GeckoLib、检测到 Iris 或绘制失败时保留真实参战实体。视觉实例不参与攻击、掉落或配额计算。

`data/lobecorp/containment/challenges/special_archive/{memory,trace,mirror}.json` 分别配置三种挑战。`data/lobecorp/containment/challenges/midnight_cleanup.json` 配置融毁考验，默认关闭。以下示例启用第三次融毁触发的考验，每班仅成功启动一次，结算或终止后清理。`quota` 为每波数量，整场最多生成 `quota × multiplier` 名，`echo_shards` 为每名参与者的额外掉落数，默认 0。重载仅影响下一次启动。Java 默认值入口为光之种 `ChallengeRules.Configure`。

```json
{"enabled":true,"duration":6000,"width":128,"quota":1,"multiplier":10,"reinforce_ticks":100,"meltdown_threshold":3,"echo_shards":1}
```

班次结束后，持封存迁移具右击有活体标本的密闭核心，背包须有空位。服务端保存实体快照，玩家只持有对应的卵凭证。到同设施的空核心使用，成功后恢复实体 UUID 和数据，递增占用版本，1200 刻后才能再次封存。不能封存骑乘或载有乘客的标本。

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

`INSTANT` 时限必须为 0。`CHANNELLED` 和 `BORROWED` 必须指定正时限，在到期前再次操作终端归还。驻留须在房内，可在室内另设终端。借用需要背包空位，发放绑定本次使用的工具凭证。归还、超时或凭证离开主背包时结束借用，旧凭证不能用于下一次归还。正常完成才治疗、增加观察，每种工具每个设施最多两点，消费后不重置。工具不产箱；转化工具仅在实际消耗生命或吸收值时增加能源。断线、换班、重载、核心或标本失效均可中断使用。

通过光之种的 `GatherToolProgramsEvent` 发布方案和按使用模式注册的 Java 效果。数据包可用 `effect` 引用注册 ID，例如 `lobecorp:research_notes`。未知效果或使用模式不匹配时方案不可用。`enabled: false` 关闭同 ID 的默认方案。常规工作与工具不得共用同一个实体 ID，冲突时终端优先常规工作。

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

奖励池重载时只解析已注册物品和数量，抽中后使用原版物品模板创建新栈。实际堆叠上限由绑定后的物品组件决定，超限时原版记录警告并跳过该次发放。

## 指挥家

独立模式通过 `ConductorData.get(server)` 管理队伍、成员和待交付指令；`putTeam`、`join`、`update`、`remove` 在服务端线程调用。基础移动、返回和目标指令使用实体导航及公共阵营关系。与旧整合项目同装时，由原指挥家持有存档与实体附件，禁止双写。

按 `K` 切换俯视指挥，`Shift+K` 保留按视线选取的对话框入口。俯视模式下 `WASD` 平移、`Q/E` 旋转、滚轮缩放、空格回到自身，点击左侧成员可多选，点击标题全选，双击或 `F` 跟随。底栏按 `1` 至 `6` 选择移动、攻击、停止、返回、编入或释放；右键地面快捷移动。界面不暂停游戏。

可指挥同维度 64 格内最多 32 个成员。只有主管能编入自己的空闲员工，非员工单位需要管理员权限。服务端核验一次性凭据、成员集合、目标距离、视线、阵营、维度、区块及边界。普通生物执行目标指令需要自身 AI 支持。

单选实现光之种 `CommandSkills` 的成员，右侧显示当前技能及冷却，可滚轮翻页。自身技能直接点击，目标技能选中后左键指定敌方生物，右键取消瞄准。服务器按最新技能表重新校验，不信任客户端冷却。新指挥协议为 2，客户端和服务器须使用同版收容。
