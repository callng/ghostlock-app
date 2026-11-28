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

业务角色只有Tool、Middleware与Consumer：

- Tool无UI，只公开Operation和必要目录；
- Middleware可调用Tool，把外部输入/设备信息/Document转换为Consumer需要的configuration；
- Consumer拥有完整Compose任务UI并选择位置嵌入自己contract匹配的Middleware UI。

每个configuration type owner贡献唯一repository，注入CRUD、持久化策略、bytes与Document转换、validation、import/export、structured edit/fork和metadata projection。Host只向它提供第2节的物理storage/catalog原语。

package-backed、用户导入、Middleware输出与编辑fork进入同一typed query view，但不强制同一物理目录。package record只读，编辑先fork；卸载不删除Host-owned records。

## 4. UI与配置选择

Consumer UI负责把配置选择、导入、提取、微调、导出、运行和结果呈现为一个任务体验，普通用户不拼插件流水线。Tool没有UI；Middleware UI只能由兼容Consumer嵌入。

最低选择语义为：

- `PINNED`只解析固定exact ref，缺失或unavailable即阻断；
- `AUTO`先查同一精确target fingerprint的compatible verified/preferred record；无匹配才调用Middleware/Tool；
- complete valid保存、选择并继续；
- complete with warnings由Consumer确认后才保存/选择，拒绝则零提交；
- recoverable partial只保存为attack-ineligible draft，不选择、不攻击；
- total failure不创建正常record或draft。

候选排序/平局、repository精确接口和warning确认UI签名留给下一轮exact design。

## 5. Attack run目标

Host冻结：

- Consumer request；
- authoritative configuration/artifact文件snapshot；
- Host-owned Payload/Finish；
- canonical locale、execution domain；
- 当前PluginSet解析的精确plugin/module closure、digests与loader order。

攻击Consumer的root Operation是正式公开能力，可由Custom调用，但不单独代表产品成功。攻击协调器到达root execution point后执行冻结Payload，再按公共合同执行Finish；合法产品terminal必须包含幸存产品事实和cleanup结果。

Plugin Kotlin/JNA独占native mapping/load/call/close；Host只提供verified workspace path，不绑定symbol、不持有pointer。

## 6. RunTransport与RunAttempt

`RunTransport`只承载取消/终止、correlated typed decision request/response、必要phase/progress和唯一terminal。configuration/artifact大字节走workspace/PFD，日志走logging adapter，不在Transport复制。

Consumer UI可显示progress、可嵌日志组件和retry decision dialog。UI不可用或deadline结束时使用冻结的保守fallback，不让worker无限等待。确切事件集、超时、correlation和Android wire仍待H6 exact design。

Host在危险entry前持久化`RunAttempt STARTED`。合法terminal只在必要产品事实与cleanup之后持久化；只有同一精确target的durable legal terminal可更新last-known-success/preferred。process death、panic、reboot或缺失terminal恢复为`ABRUPT_END_UNKNOWN`，不得推断配置有效性或自动retry。

## 7. Platform carrier

Android保留现有App UID与Shizuku `IRunHost`的bind/prepare/start/cancel/close/destroy/death物理生命周期。两个domain必须使用同一typed metadata、read-only PFD、private workspace copy/hash/re-admission和PluginRunRuntime，不建立App UID direct-path捷径。

Desktop只暴露平台中立`HOST`；本地线程或child JVM由Desktop平台私下决定，不新增`DESKTOP_CHILD`执行身份，也不把Desktop topology塞进Android wire。

## 8. Diagnose cutover

Diagnose最终是普通trusted builtin attack Consumer，走同一安装目录、descriptor、dependency、extension/service、repository、Consumer UI、OperationRegistry、plugin-owned JNA/native、Payload/Finish、RunTransport、RunAttempt和logging adapter路径。Builtin差异只在seed/update/removal政策。

在全部replacement合同、Host caller migration、Android carrier测试及适用门通过前，`diagnostic-v1`保持唯一production runtime。最终只允许一次原子cutover，不保留v1/v2双production authority。

<a id="host-h6-exact-slice"></a>

## 9. H6重新进入exact design的前置

H6必须等待：

1. Tool/Middleware/Consumer、repository和Consumer UI的SDK exact contract完成作者自检、critic与用户认可；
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
- Consumer完整Compose UI、Middleware嵌入、Tool无UI和统一i18n；
- repository独占配置语义，Host只提供物理transaction，且无typed JSON第二authority；
- package/import/extract/fork统一查询，AUTO/PINNED/warning/partial/failure分支符合第4节；
- exact frozen closure、configuration/artifact files、Payload/Finish、locale/domain与loader order；
- public Operation typed/dynamic同实现，Custom可调用公开NativeBinding/JNA方法但无反射后门；
- RunTransport只含控制/decision/progress/terminal，文件与日志不进入；
- RunAttempt STARTED、durable terminal、process death/panic/reboot与cleanup failure保持保守事实；
- App UID/Shizuku共用PFD materializer、re-admission与runtime，无direct path或第二production service；
- Diagnose走普通builtin Consumer路径并一次cutover；
- OpenSpec/API/KSP/Host unit/fixture/architecture门通过后才进入AVD，攻击成功仍须目标真机。
