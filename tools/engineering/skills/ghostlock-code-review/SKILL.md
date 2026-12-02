---
name: ghostlock-code-review
description: 由非作者审查 GhostLock 的实际代码或测试差异，判断实现及验收证据是否支持约定行为。用于编码审查，不用于计划定稿、作者自检或机械核对。
---

# GhostLock 独立编码审查

从本次 diff、适用的行为合同及已有测试证据开始。有设计时按原任务的 OpenSpec 引用定位；普通小改直接对照用户要求，不补建计划。按[职责边界中的编码审查行](../../../../docs/development/design-review-principles.md#review-task-boundaries)核对实际行为；给出位置、触发场景、影响，区分已观察的结果和推断。原证据不足不报 PASS，门禁仍按[原验证要求](../../../../AGENTS.md#agents-gates)。

实现偏差交作者修代码；需要改变已批准决定或原 finding 的关闭条件、对其证据解释有争议时，只将该差异交[原计划审查者](../ghostlock-design-critic/SKILL.md)。复用原审查记录；[可选优化](../../../../docs/development/design-review-principles.md#review-code-optional-ideas)只记读 diff 时自然看见的想法，不专门找、不展开、不阻断。
