# 编译与隔离测试

[返回模组首页](../README.md)

Minecraft 26.1.2，NeoForge 26.1.2.130，JDK 25。唯一项目内依赖为 `org.unitego:SeedOfLight:<seedVersion>`，版本见 [gradle.properties](../gradle.properties)。可通过同级源码或 Maven Local 接入。独立入口为 `./gradlew classes test`、`runClient`、`runServer`。

## 无头世界

显式授权后可在同级检出 Lobecorp 时运行 `./gradlew -PheadlessGame=true test`。该模式只跑无头世界用例，复用测试服务器源码，不加载旧宿主。可选 `-PlegacyWorldCopy=<离线世界副本的绝对路径>` 再复制到临时目录验证旧版主世界收容核心，要求账本非空且对应核心仍存在。普通 `test` 不启动服务器。检查 `build/minecraft-junit/logs/latest.log` 中的缺失注册项和存档警告，核心验证通过不表示可安全从原世界移除 Mod。

## 双人专用服

接受 Minecraft EULA 并授权隔离测试后，在同级联调仓用 Windows PowerShell 7、`JAVA_HOME` 指向 JDK 25，执行 `./tools/VerifyIndependentMods.ps1 -Suite Peers -Offline`。需要本机已有游戏资产和 Gradle 缓存。最小组合与五模组组合各使用全新的 `build/server-smoke/<批次>-<组合>`。`Host` 是仅监听 `127.0.0.1` 随机端口的离线测试服，关闭 LAN 广播和远程管理。不要把该配置用于正式服。

`PeerOne` 和 `PeerTwo` 各在独立游戏目录隐藏启动。两个客户端同时在线后，服务端为各自主管创建独立设施和员工，核对不能开启或终止对方的班次。客户端通过指挥面板回包核对名下员工 UUID。检查三个目录各自的 `logs/latest.log` 中的 `PEERS` 记录及服务端存盘结果。测试不使用正式账户，不覆盖公网或在线认证。

## 隐藏客户端

已授权的隐藏客户端测试使用 `./gradlew -PclientSmokeBatch=<全新批次名> runSmokeClient`。新目录位于 `build/client-smoke/<批次>/game`，不复用个人设置、存档或端口。测试模组仅在专用运行中加载，隐藏窗口、禁止抓取鼠标，在新世界内用游戏按键映射打开指挥家，验证服务端回包及相机，保存后自动退出。普通入口不加载该夹具。检查 `logs/latest.log` 中的 `SMOKE` 和资源错误，不以流程完成替代画面验收。

联调仓的 `-Suite Clients` 还会运行五模组组合。在新玩家的真实 Curios 槽位依次验证魔弹未佩戴、佩戴、卸下的同刻数值，随后穿戴理解背饰、触发接触、进入俯视、单选女皇施放加护，再验证切割体提交一次。Curios 只在该夹具的编译类路径上显式声明，正式收容不依赖饰品或 Curios。

`-Suite Photon` 在单独的五模组隐藏客户端中启用 `-PsmokePhoton=true`，依赖联调仓的 `resources/ldlib2/assets/photon/fx/first_effect.fx`。测试资源仅进入 `clientSmoke`，验证光之种的特效启动与缺失回退，不进入正式资源。自定义运行配置与主游戏类路径对齐版本，避免加载间接依赖的旧 fastutil。
