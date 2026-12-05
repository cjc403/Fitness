# F01–F16 验收残留修复 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 修复 2026-10-23 验收报告 R1–R5，保留已通过修复与预约分页，准确列出不能完成的边界。

**Architecture:** 沿用现有财务领域余额核对服务建立可验证的模拟剩余价值基准；画像使用正确事务快照和真实业务失效信号；历史不明归因保留旧候选并明确隔离。各项先写失败测试再最小修复，最终在新鲜 TEMP/独占 PG 与当前本地页面验证。

**Tech Stack:** Java17 / Spring Boot / JPA / Flyway / PostgreSQL / Vue3 / PowerShell5+7 / Python unittest。

**Spec:** 仓库外 `../FitChain_预约卡顿修复与验收报告_2026-10-23.md` §5（R1–R5）；用户 2026-10-23 已授权逐项尽力修复并列出未完成项。本计划记录执行决定，不再次要求用户批准已授权修复。

## Global Constraints

- 本地开发，不推送/上线；不调用付费模型；不改账号/口令/API key，不改写旧 Git 历史。
- 保留当前全部未提交变更和新文件；开始时文件哈希在仓库外 `.repair-20261023-191600/state.json`。
- 共享工作区编辑，新鲜 TEMP 构建，各并行任务独立 TEMP/测试文件；不在共享 target 并发构建。
- V1–V28 保持原字节；任何落库修正使用新迁移或默认关闭的显式 DEMO 修整。
- 业务试写只在已核验标记的独占 PG；日常库先备份并副本演练，修整仅 DEMO-VENUE 的可证明模拟记录，原门店/账号内容摘要必须不变。
- 保留已修复的预约 workbench 分页、权限、确认与旧接口兼容。

## Review Focus

- 已有真实资金来源/消费/退款的权益不可被模拟修整覆盖；不完整记录应可见阻断，不能假称 VERIFIED。
- 期限卡剩余日期与整数分分配，零剩余、过期和商品类型库存形态必须一致。
- 画像刷新须保留外事务未提交修改，禁止粗暴清空 EntityManager；正确暴露旧数据和失败。
- Git 默认引用与中文/空格路径须在 PowerShell5/7 实际执行，不输出假/真口令。
- 新迁移须保护当前及未来真实发券关联；不能凭唯一券数量推断历史来源；无法证明时保留候选审计信息。

### Task 1: R1 完整演示价值基准

**Files:** 新增 `config/DemoEntitlementLedger.java`；修改两个演示 Seeder、`config/DemoDataRepairRunner.java`、`module/finance/service/EntitlementValueService.java`；正式测试整合到 `DemoPersonaSeedTest.java`、`RefundFinanceIntegrationTest.java` 和 `DemoDataRepairPostgresTest.java`，未另建重复的 DemoLedgerRepairTest。

**Interfaces:** 消费 `EntitlementValueService.reconcile(Long, ReconcileRequest)`；提供只处理证明为模拟数据的 `DemoEntitlementLedger.reconcileVenue(Long)` 和单条初始化入口，结果含已核对/跳过计数及原因。

- [x] 全新种子资金来源/账户/事件相等、正余额期限段、破损来源报价阻断、已有退款证据拒绝；独占PG旧裸账修整及重复执行，真实HTTP消费/续费/退款；非演示及24项已有业务账摘要不变。
- [x] 新鲜 TEMP Java17 红灯已留 finance-red.log、refund-evidence-red.log；修复后定向及全套通过。
- [x] 现有 reconcile 创建来源、基准事件及剩余期限段；整数分模拟基准保存旧余额说明；两个种子入口共用，不补造历史现金/消费。
- [x] 定向绿灯、真实 PG 新库/旧库演练通过。未知类型/非法日期可能整笔安全回滚的Minor明示保留。

### Task 2: R2 画像新鲜度（独立代理）

**Files:** `module/persona/service/PersonaService.java`、`module/campaign/service/CampaignService.java`、`module/agent/AgentBusiness.java`、`module/booking/service/BookingService.java`；新增 `PersonaFreshnessRepairTest.java`。

**Interfaces:** 活动读取完成映射的新 DTO 快照；AI 保留 `fresh`/`computedAt` 及失败/过期信息；实际预约变化调用现有 markStale。

- [x] 原3个失败正式化，补外事务/回滚、重复取消、重约、候补、他店拒绝及最终审查4项失败保护，共14项。
- [x] 独立TEMP红→绿，保留断言/权限；独立事务映射，不清空外事务。失败元数据独立保存，门店范围新鲜度检查阻止旧stage漏选与501条尾部未刷。
- [x] 最终完整构建、AI画像元数据真实HTTP和当前浏览器只读详情通过。

### Task 3: R3 历史演示体测日期

**Files:** `config/DemoDataRepairRunner.java` 或专属演示修整服务；新增独占 PG 修整测试。

**Interfaces:** 同 Task1 显式修整开关；在真实表上仅选 DEMO-VENUE 早于入会的测量，保持数值/原非演示数据不变，留明示修整依据。

- [x] PG测试旧异常测量原值存档、原门店保护及重复执行，先红后绿；同日边界由严格 `<` 条件及新库数据检查覆盖，未另加独立同日夹具断言，不能冒称已执行该专用用例。
- [x] 选择原值JSON存档后明确退出有效趋势，未顺延测量日期，未改变测量值；新增V30，仅显式修整移数据。
- [x] PG克隆/日常15→0，存档15，78组非演示及原业务账摘要不变。

### Task 4: R4 凭据扫描脚本（独立代理）

**Files:** `scripts/check-tracked-credentials.ps1`；新增 `scripts/tests/check-tracked-credentials.test.py`。

**Interfaces:** 维持 clean=0/hit=1/private-missing=2；可靠 UTF8+NUL 文件名读取；仅输出文件与行号。

- [x] 合成随机假口令/外部交接/临时Git，中文/空格/方括号/未跟踪/忽略/删除文件/quotepath测试。
- [x] PS5/7 红→绿22通过2平台跳过，保留原退出码协议。
- [x] 当前树PS5/7真实来源检查退出0，不输出秘密；历史改写/真实轮换未实施，保留未完成说明。

### Task 5: R5 历史活动归因

**Files:** 新增 V29 或下一空闲迁移；独占 PG 迁移回归；必要的归因状态说明。

**Interfaces:** 原 `member_coupon_id` 只表示有证据的精确归因；不明历史候选另存以免丢信息，新发放仍保存本次实际ID。

- [x] 实际V28/V29资源SQL在H2先红后绿，独占PG再验证唯一旧普通券误归因和历史候选隔离/空值/新精确ID/唯一键。
- [x] V29保留所有升级前候选并清空无法证明的精确字段；未来精确发放仍原逻辑；V28不改。
- [x] H2迁移4+既有集成23通过、PG专项及新库迁移通过；保守隔离可能正确的旧关联为明确接受的取舍，不猜历史渠道。

### Task 6: 整体验证、启用与交接

- [x] 完整后端628=594通过+34跳过；另显式PG修整3通过，其余31跳过不算通过；前端292/V2 66/执行器29及构建；真实克隆HTTP25项。
- [x] 备份→隔离恢复/演练→摘要保护→日常显式修整574价值基准/15体测/320画像→普通prod恢复；78组非演示、24原权益账和账号安全字段不变。
- [x] 当前Edge预约第一页20/12678、第二页首条变化、温霆搜索3条、画像详情最新状态、活动列表/详情及历史说明通过；最终无loading/弹窗、0捕获error。日常无试退款/消费/发券，readiness UP。
- [x] 共享交接§0/§10/§12.9和AGENTS及仓库外详细报告已更新；敏感§3字节哈希不变。
- [x] QA端口/PG55470无监听，两个临时私有设置已删除，正常服务保留；源码范围/28份旧迁移和HEAD核对通过，不提交其他AI工作。

## Execution notes

- ONE最终审查0 Critical、2 Important均已补修并新增红→绿断言，结果57/57。`review-resolution.md`记录Minor与不作结论的边界。
- 旧TEMP在中断恢复后不可访问，未改ACL；新TEMP仅重新编译核对制品，954个文件内容与当前运行包完全相同。完整测试证据是此前backend-release.log，不把-DskipTests重编译当重跑测试。
- F04历史/远端凭据及真实轮换未完成；演示修整未知类型/日期整笔回滚Minor保留。最终报告清楚区分未完成与已验证范围，不写无条件“全部16项安全问题解决”。
- 浏览器发现CampaignPanel历史归因提示与已发数量口径不一致，仅修正文案；再次执行前端292项和类型检查/构建。未新增低价值镜像测试，未改统计逻辑。
