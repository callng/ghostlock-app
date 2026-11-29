# Host v2 replacement design：保留迁移资产，重做业务接线

## 0. Authority与当前状态

本设计依赖[P-BACKEND-X-002/决策06](../plugin-architecture/design.md#p-backend-x-002-decision-06)。原Decision06 Host输入及H1–H5历史批次曾获批准并已产生实现；该批准只证明历史基线，不授权2026-11-28 replacement合同、caller migration或任何新的production source。

用户在H6批准前取代了旧`Backend + PreparationTool + Host typed JSON + primary Operation terminal + no RunTransport`目标。旧H3–H6 exact正文从现行authority移除，由Git历史和[跨计划取代矩阵](../plugin-architecture/design.md#cross-plan-supersession-audit)保留沿革。当前`diagnostic-v1`仍是唯一production truth；replacement exact design、source、AIDL cutover、AVD与真机均未获授权或执行。

## 1. 已实现且可复用的Host资产

### 1.1 H1/H2/H2.5

- expanded installed directories、filesystem scan、selection/disabled state、固定PluginSet和safe mode；
- required/optional dependency、module loader、ExtensionArea、ServiceContainer、PersistentStateStore；
- format-2 exact plugin/module/extension identity、Operation/KSP基础和plugin-owned native path。

### 1.2 H3

- Android/JVM共享的KMP Compose宿主；
- PluginContext、UI_SESSION owner、统一i18n/message基础和精确generation retention；
- Composition detach后逆序关闭session的物理生命周期。

旧Backend/Custom顶层枚举、Tool页面和固定Host攻击结果布局不是未来合同。

### 1.3 H4

- 受控文件目录、package resource projection、metadata catalog、artifact大字节文件、staging、digest和atomic commit；
- immutable snapshot/lease、卸载后package unavailable和活动snapshot继续可读的物理能力。

旧Host generated serializer、typed JSON内容authority、Host通用CRUD、Preparation直接发布Document及独立Importer/Exporter所有权不是未来合同。

### 1.4 H5

- exact dependency closure、verified materializer、PluginPaths、独立PluginRunRuntime和module loaders；
- RunResources、OperationRegistry、RUN_SESSION service、有限stop和逆序cleanup；
- 平台中立`HOST`与Android专用`SHIZUKU_SHELL`执行身份。

旧JSON ConfigurationSnapshot、Backend primary outcome即产品结果、OperationFacts充当产品模型、Payload/Finish排除和“不需要RunTransport”不是未来合同。

## 2. Host当前职责

Host只承担平台和物理owner：

- 安装、PluginSet、ClassLoader、Extension/Service/State生命周期；
- KMP Compose环境、navigation、platform adapter、MessageRegistry和UI session controller；
- configuration受控文件、package roots、metadata DB/catalog transaction、picker、staging、digest和atomic commit；
- Artifact文件存储与immutable snapshot；
- frozen run、Payload/Finish、RunAttempt、RunTransport、Android carrier、workspace和终态持久化；
- 成熟logging library的plugin/run/session、IPC、native/shell、Compose、Logcat和diagnostics薄adapter。

Host不承担configuration字段语义、bytes与Document转换、插件页面布局、插件native binding、脚本反射后门或攻击核心编排。

## 3. Plugin接入目标

Host拥有backend选择、Load Configuration行/source picker、existing/import入口、统一Run按钮和大型runtime modal。Consumer只贡献配置类型、CPU/尝试次数等options UI、可选modal内容及带注解root Operation；可选择的外部Provider通常必须在Host Load Configuration流程贡献自己的Compose UI并产出typed Document或受管Artifact，负责输出正确性。仅自动生成/core-hosted和Host builtin source可省自定义UI。Tool无UI。Core不枚举或调用Provider，Host按type/domain在exact PluginSet发现它。UI插件代码在主进程，攻击/native在worker；不跨进程传Compose对象。

只有需要耐久结构化配置的type贡献唯一repository，负责CRUD、bytes/Document转换、验证、导入/导出、编辑/fork及metadata。Host提供受控文件、catalog transaction和picker。插件可显式选择SDK简单持久化/序列化默认实现，语义owner仍为type插件；不引入强制StorageCodec插件或Host第二份typed JSON authority。Artifact-only output走ArtifactManager。

## 4. UI与配置选择

Host在统一页面装配Consumer options与选定Provider source UI。43499 `AUTO`先查同一精确target fingerprint的READY compatible verified/preferred record；无候选才展示兼容source。`PINNED`固定exact ref缺失即阻断。Provider Complete经repository保存，warning先确认、partial只可DRAFT、failed/cancelled零发布。用户导入经Host picker及repository.import保留被接受原bytes；既有配置是Host内置source入口。该选择规则只约束其真实43499 caller，不要求所有Consumer执行43499流程。

## 5. Attack run目标

Load Configuration按root request schema中生成的多个source slot选择或产生输入，临时选择以slot identity映射给Consumer assembler；由此组装出的Q仍是唯一运行ref authority。Provider生产、提取、下载与Document/Artifact提交均须在Load Configuration完成。Run只读取已完成的slot引用和Consumer options，经assembler构造Q、由generated binder校验编码并冻结；Run不得启动Provider生产、提取或下载。`Q`内含ConfigurationRef、ArtifactRef与选项；KSP现有`EncodedOperationRequest`收集refs，Host校验并冻结，不另存`ConsumerLaunch`/`OperationInvocation` ref列表。worker用同一生成binder在单参数`method(request)`调用前从冻结文件预解码并注入typed Document，owner/type/digest错在service/native构造前拒绝。Host冻结exact closure、Payload/Finish与locale/domain；接受后独立run lease和modal存活到terminal/UNKNOWN disposition及cleanup。Android现有物理`IRunHost.prepare`保持资源准备含义，不引入通用插件prepare。43284当前build-time `.incbin` KO仍嵌在native，Host不将它冻结为外部ArtifactRef；只有另行批准未来外部KO选择迁移时，才经Load Configuration产出并提交ArtifactRef，也不强制ByteArray/Document。root Operation可被Custom调用，但产品成功由实际Payload/Finish与cleanup事实决定。

## 6. RunTransport与RunAttempt

`RunTransport`只承载取消/终止、correlated typed decision request/response、必要phase/progress和唯一terminal。configuration/artifact大字节走workspace/PFD，日志走logging adapter，不在Transport复制。

Host modal可显示progress、日志组件和retry decision dialog。UI不可用或deadline结束时使用冻结的保守fallback，不让worker无限等待。确切事件集、超时、correlation和Android wire仍待H6 exact design。

Host在危险entry前持久化`RunAttempt STARTED`。合法terminal只在必要产品事实与cleanup之后持久化；只有同一精确target的durable legal terminal可更新last-known-success/preferred。process death、panic、reboot或缺失terminal恢复为`ABRUPT_END_UNKNOWN`，不得推断配置有效性或自动retry。

## 7. Platform carrier

Android保留现有App UID与Shizuku `IRunHost`的bind/prepare/start/cancel/close/destroy/death物理生命周期。两个domain必须使用同一typed metadata、read-only PFD、private workspace copy/hash/re-admission和PluginRunRuntime，不建立App UID direct-path捷径。

Desktop只暴露平台中立`HOST`；本地线程或child JVM由Desktop平台私下决定，不新增`DESKTOP_CHILD`执行身份，也不把Desktop topology塞进Android wire。

## 8. Diagnose cutover

Diagnose最终是普通trusted builtin attack Consumer，走同一安装目录、descriptor、dependency、extension/service、repository、Host运行页、OperationRegistry、plugin-owned JNA/native、Payload/Finish、RunTransport、RunAttempt和logging adapter路径。Builtin差异只在seed/update/removal政策。

在全部replacement合同、Host caller migration、Android carrier测试及适用门通过前，`diagnostic-v1`保持唯一production runtime。最终只允许一次原子cutover，不保留v1/v2双production authority。

<a id="host-h6-exact-slice"></a>

## 9. H6重新进入exact design的前置

H6必须等待：

1. Tool/Provider/Consumer、适用repository和Host page/Consumer options的SDK exact contract完成作者自检、critic与用户认可；
2. H3–H5受影响caller迁移设计明确且不留双API/双authority；
3. RunTransport、Payload/Finish产品终态、RunAttempt和Android request/wire exact design完成；
4. logging library完成真实兼容性研究并冻结最薄adapter边界；
5. AUTO/PINNED候选排序、decision timeout/fallback与repository transaction签名冻结；
6. Diagnose cutover、v1删除、App presentation及回归/AVD/真机矩阵获得单独批准。

## 10. 串行批次

1. 跨批需求账本、取代矩阵、作者自检、独立critic、用户认可；
2. SDK business contracts原子替换，更新schema/KSP/API dump/testkit；
3. H3 Consumer/Middleware UI caller迁移；
4. H4 repository/file authority caller迁移；
5. 选择logging library并实现薄adapter；
6. H5 frozen run加入configuration files、Payload/Finish、RunAttempt和RunTransport；
7. H6 Android App UID/Shizuku wire与PFD workspace exact implementation；
8. Diagnose v2 builtin Consumer和App单线cutover，同批删除`diagnostic-v1`；
9. AVD验证后按攻击关键路径执行批准真机门；
10. 43499纵向完成后，再扩展43284、98260与Custom Consumer。

每批只在上一批适用门通过后进入下一批。本文不把任何未来批次标成已批准、已实现或设备通过。

## 11. 验收矩阵

- Plugin/Module/Dependency/Extension/Service/State、builtin/external同路及活动generation retention；
- Host统一运行页、Provider source UI、Consumer options/modal slot、Tool无UI和统一i18n；
- repository独占配置语义，Host只提供物理transaction，且无typed JSON第二authority；
- package/import/extract/fork统一查询，AUTO/PINNED/warning/partial/failure分支符合第4节；
- exact frozen closure、configuration/artifact files、Payload/Finish、locale/domain与loader order；
- public Operation typed/dynamic同实现，Custom可调用公开NativeBinding/JNA方法但无反射后门；
- RunTransport只含控制/decision/progress/terminal，文件与日志不进入；
- RunAttempt STARTED、durable terminal、process death/panic/reboot与cleanup failure保持保守事实；
- App UID/Shizuku共用PFD materializer、re-admission与runtime，无direct path或第二production service；
- Diagnose走普通builtin Consumer路径并一次cutover；
- OpenSpec/API/KSP/Host unit/fixture/architecture门通过后才进入AVD，攻击成功仍须目标真机。
