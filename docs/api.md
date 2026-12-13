# Java API

[返回模组首页](../README.md)

## 独立设施工作与研究

从服务端线程调用 `FacilityService.find(server)` 获取光之种定义的接口。独立模式才注册该服务，原 `lobecorp` 在场时不创建第二本台账。使用 `create` 创建设施后由调用方保管 UUID，只有创建时的主管有权开班、派工、研究和制作。持久状态保存在主世界的 `containment:facilities`。

`start` 接受由服务端站点创建的 `Assignment` 和 `Site`。宿主负责校验房间、标本和员工权限，必须在 `validate` 中检查 `unit` 和 `claimVersion`。每名工作者和每个单元同一时刻只运行一个任务。工作持续 200 至 360 刻，基准 280 刻，速度变化保留进度。`status` 返回正负箱格和暂停状态。提前离开只结算已产生的箱格，失效和取消则完全不结算。完整工作从队列移除后才发奖，员工礼物交给主管，剩余物品在工作者位置按主管 UUID 保护掉落。

`progress` 返回独立的能源与研究余额。`settleShift` 要求达到目标；`terminateShift` 清空暂存能源并扣除不超过现有余额的惩罚。二者都终止本设施的工作。`unlock` 逐阶段扣研究点；`manufacture` 比较 `available` 给出的原始报价，检查材料、产物空间和已结算能源后才扣费。服务器重启或成功重载会取消运行中的任务，不清除已入账的进度。

## 野生标本

`WildClaims.reserve(supervisor, facility, subject)` 允许 Java 扩展在服务端关联已加载的野生实体。按维度、物种和 256 格分区限制占用，每区每物种一个。野生卵壳 12000 刻后失效。旧账本中的野生记录与卵壳按占用版本和实体身份校验，独立账本已消费的记录不从旧存档重复导入。未开启自动野外刷怪。

## 工具效果

通过光之种的 `GatherToolProgramsEvent` 发布方案和按使用模式注册的 Java 效果。数据包可用 `effect` 引用注册 ID，例如 `lobecorp:research_notes`。未知效果或使用模式不匹配时方案不可用。`enabled: false` 关闭同 ID 的默认方案。常规工作与工具不得共用同一个实体 ID，冲突时终端优先常规工作。

## 指挥家

独立模式通过 `ConductorData.get(server)` 管理队伍、成员和待交付指令；`putTeam`、`join`、`update`、`remove` 在服务端线程调用。基础移动、返回和目标指令使用实体导航及公共阵营关系。与旧整合项目同装时，由原指挥家持有存档与实体附件，禁止双写。
