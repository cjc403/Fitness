<div align="center">

# FitChain · 连锁健身房管理系统

**把一家健身房的日常——会员、课程、预约、私教、收银、退款、会员画像、营销活动——装进一套真正跑得起来的系统，最后收进一块一屏看懂的数据大屏。**

[![Build](https://github.com/cjc403/Fitness/actions/workflows/build.yml/badge.svg)](https://github.com/cjc403/Fitness/actions/workflows/build.yml)
[![Tests](https://img.shields.io/badge/tests-633%20backend%20%C2%B7%20298%20frontend-brightgreen.svg)](#测试)
[![License: MIT](https://img.shields.io/badge/License-MIT-2f6bd8.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-17-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![Vue](https://img.shields.io/badge/Vue-3-42B883.svg)](https://vuejs.org/)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen.svg)](CONTRIBUTING.md)

**在线演示**：[http://101.37.18.88/login](http://101.37.18.88/login)
　演示账号（口令均为 `password`）：`demo_manager`（店长）· `demo_sales`（会籍顾问）· `demo_coach`（教练）· `demo_reception`（前台）

<img src="docs/screenshots/06-bigscreen.jpg" alt="FitChain 数据大屏" width="100%">

</div>

> **English** — A runnable, multi-venue gym operations platform: six-role RBAC, a money-exact value ledger for orders / refunds / daily cash close, rule-based member personas with campaigns, a live data wall (hand-written SVG, no chart library), and an in-page AI assistant that drives the tab you are actually looking at (DOM actions, per-write confirmation, server-side verification).

## 为什么值得一看

- **数据大屏，一屏看全店**：深蓝三列十块面板——会员总览、画像环形分布、性别与年龄、今日实时（到场 / 预约 / 排课 / 营收）、近 12 个月营收趋势、近 14 天到店与预约、课程热度、教练排行、营销活动、实时动态、门店对比。30 秒自动刷新、一键全屏、超管可切门店、店长只看本店，**全部手写 SVG，零图表库依赖**。
- **六角色权限（RBAC）**：总部管理员 / 店长 / 前台 / 教练 / 会籍顾问 / 会员。权限矩阵写在代码里（`RolePermissionCatalog`），服务端校验门店范围与对象归属——前端隐藏菜单不算安全。
- **会员画像 × 营销活动**：五维加权（价值 30 / 活跃 25 / 粘性 20 / 履约 15 / 风险 10）+ 七段生命周期 + 12 类标签，每个分数都能看到「为什么」；活动按画像圈人 → 预览 → 绑券开始 → 发放 → 复盘，同一活动同一会员不重复发券。
- **资金链路是真的**：全链路按**整数分**计算；实收按折后金额入账；退款按剩余价值核定并回冲价值账；请求幂等、并发退款受行锁/乐观锁保护，重复提交不重复入账。
- **交班与日结**：每一班按真实流水分渠道汇总系统收退款、登记实际点钞、强制填写差异说明；店长复核后才算结班。历史班次与审计事件全程可追溯。
- **教练 · 私教 · 训练计划**：教练工作台、课程与教室排课、私教消课四前置校验（私教课 / 真实教练账号 / 会员持有同店私教包 / 同门店）、训练计划与执行记录、体测档案趋势曲线。
- **AI 助手不只是聊天**：它能在**你当前打开的页面里**点击、填表、切换页签；写入前冻结真实请求让你**逐次确认**；提交后**回查数据库**核对结果——模型说「成功了」不算数。
- **工程质量**：后端 **633** 项测试（0 失败，34 项 PostgreSQL 专用在 H2 下跳过）、前端 **298** 项测试 + 类型检查构建、GitHub Actions 每次提交自动构建；Flyway 迁移 V1–V30 只增不改。
- **界面花了心思**：冰蓝主题、角色分明的欢迎区、克制的动效，并尊重系统的「减少动态效果」设置；手机 H5 复用同一套接口与权限，无需另装 App。

## 界面预览

| 登录页 | 总部经营看板 |
|---|---|
| ![登录页](docs/screenshots/00-login.jpg) | ![经营看板](docs/screenshots/01-dashboard.jpg) |

| 会员中心 | 教练工作台 |
|---|---|
| ![会员中心](docs/screenshots/02-member.jpg) | ![教练工作台](docs/screenshots/03-coach.jpg) |

| 会员管理（手机号已隐藏） | 手机端 H5 |
|---|---|
| ![会员管理](docs/screenshots/04-members.jpg) | ![手机端](docs/screenshots/05-mobile.jpg) |

<details>
<summary>展开查看数据大屏原图（1600 宽）</summary>

<img src="docs/screenshots/06-bigscreen.jpg" alt="FitChain 数据大屏" width="100%">

</details>

## 六种身份，一个入口

| 角色 | 登录后看到什么 |
|---|---|
| **总部管理员** | 全部门店：经营看板 / 数据大屏 / 经营分析 / 会员 / 课程排课 / 商品订单 / 员工账号 / 场馆管理 |
| **店长** | 本店的全部：经营看板、数据大屏（仅本店）、排课、预约签到、交班复核、训练计划、员工账号 |
| **前台** | 会员建档、办卡收银、预约签到、**交班与日结**（开班 / 提交 / 差异说明） |
| **教练** | 教练工作台、我的课、训练计划与执行记录、体测代录、私教消课 |
| **会籍顾问** | 潜客跟进、体验课、续费回访任务、会员画像、营销活动 |
| **会员** | 会员中心：我的会员卡、课表与预约、我的优惠券、体测趋势、私教确认、站内消息 |

同一网址、不同账号登录看到的菜单与数据不同——**看不到不是坏了，是权限**。

## 数据大屏

登录后在侧边栏点「数据大屏」，或在经营看板顶部点「打开数据大屏」即可进入 `/bigscreen`；支持全屏按钮（`F` 键同效，浏览器拦截时提示 F11）。

| 区域 | 面板 |
|---|---|
| 顶栏 | 当前门店（超管可切换）· 实时时钟 · 全屏 · 返回 |
| 左列 | 会员总览（在册 / 活跃 / 本月新增 / 高价值 / 平均分 / 本月私教 / 累计预约）· 会员画像环形分布 · 性别与年龄分布 |
| 中列 | 今日实时（到场 / 预约 / 排课 / 营收 + 出勤率 + 累计营收）· 近 12 个月营收趋势 · 近 14 天到店与预约 · 门店对比 |
| 右列 | 课程热度 TOP 8 · 教练排行（课时 / 私教 / 评分）· 营销活动 · 实时动态（签到 / 订单 / 评价，姓名脱敏） |

- 数据来自真实聚合接口 `GET /api/v1/admin/analytics/bigscreen`，权限 `DASHBOARD_READ`；超管看全部门店，店长被强制限定本店。
- 纯前端手写 SVG 图表（环形图 / 面积折线 / 柱状 / 条形），**不引入 ECharts 等图表库**；30 秒自动刷新、离开页面清理定时器。
- 仓库中的演示种子会生成三家门店的完整演示数据（会员、课程、排课、预约、订单、权益、评价、画像、活动、交班、体测、通知与门禁），所以每个面板都有内容。

## 技术栈

| 层 | 选型 |
|---|---|
| 后端 | Spring Boot 3.5 · Java 17 · Spring Security · Flyway · JPA |
| 前端 | Vue 3 · TypeScript · Vite · Element Plus · Pinia |
| 数据可视化 | 手写 SVG + CSS（零图表库） |
| 数据库 | PostgreSQL 18（生产）/ H2（开箱即用的演示模式） |
| 报表 | Apache POI（Excel 导出） |
| AI | DeepSeek（服务端代理调用，密钥不出后端） |

## 快速开始

**前置**：JDK 17、Node.js 20+

```bash
git clone https://github.com/cjc403/Fitness.git
cd Fitness
```

**方式一：零配置演示（H2，不需要装数据库）**

```bash
scripts\run-backend.bat          # 后端：Dev 模式，内置 H2 与演示数据
cd fitness-frontend && npm install && npm run dev   # 前端
```

打开 <http://localhost:5173/login>，演示账号口令统一为 **`password`**（例如 `admin`）。

> 该脚本优先使用开发者本机自带的 `.tools\` 工具链；从 GitHub 下载的压缩包不含 `.tools\`，
> 因此需要本机已安装 **JDK 17+ 与 Maven**，脚本会自动改用 PATH 里的 `java` / `mvn`。

**方式二：贴近生产（PostgreSQL）**

在本机 5433 端口准备 PostgreSQL 18，然后双击仓库根目录的 `start.bat`：它会检查依赖、初始化数据库、启动前后端并打开浏览器。

**端口**：后端 `8080` · 管理端点 `9091` · 前端 `5173`

> 想直接看数据最全的版本：打开上方的**在线演示**，用 `demo_manager` / `password` 登录（演示店视角，大屏、画像、活动、交班、体测都有数据）。也可以参考 [docs/数据大屏与演示数据_20261217.md](docs/数据大屏与演示数据_20261217.md) 用 `prod,demo` profile 在本地生成同一套演示数据。

## 项目结构

```
fitness-backend/                  Spring Boot 后端（二十余个业务模块）
  module/analytics/               经营分析 + 数据大屏聚合（BigScreenService）
  module/agent/                   AI 助手：意图分流、业务工具、任务账本、结果核验
  module/commercial/              会籍商品、订单、权益、优惠券、跨店分摊
  module/finance/                 退款、价值账、对账
  module/persona/ campaign/       会员画像与营销活动
  module/cashshift/               交班与日结
  src/main/resources/db/migration/  Flyway 迁移（V1–V30，只增不改）
fitness-frontend/                 Vue 3 前端
  src/views/BigScreen.vue          数据大屏（手写 SVG 图表）
  src/agent/                       页面执行器：观察 DOM → 语义动作 → 真实事件 → 回查
  src/views/                       六角色视图
  src/styles/polish.css            全局视觉层
deploy/linux/                     服务器部署与发布脚本（含 release 脚本与验收说明）
docs/                             开发、演示数据与验收文档
```

## 测试

```bash
cd fitness-backend && mvn -B clean package                         # 后端 633 项（内存 H2；34 项 PG 专用跳过）
cd fitness-frontend && npm test && npm run build                    # 前端 298 项 + 类型检查/构建
python -m unittest discover -s deploy/linux -p 'test_*.py'          # 部署脚本（Linux 上运行）
```

## 文档

- [当前功能与待办](docs/当前功能与待办.md)
- [数据大屏与全站演示数据：实现与实测](docs/数据大屏与演示数据_20261217.md)
- [六角色电脑 Agent：AI 如何在页面内操作](docs/六角色电脑Agent_20261016.md)
- [阿里云大屏版发布验收（2026-12-18）](docs/阿里云大屏版发布验收_20261218.md)
- [部署（Linux / systemd / nginx）](deploy/linux/README.md)
- [维护约定（含 AI 协作规则）](AGENTS.md)

## 已知问题

- **Linux 上的全量测试尚未适配**：`.github/workflows/ci.yml` 里的测试套件目前在 Windows 上全绿，但在 Linux runner 上仍有失败（路径与换行符等跨平台差异）。因此徽章只反映 **Build**（编译 + 构建）。欢迎 PR 帮忙把这些测试跑通——这是很好的第一个贡献。
- **AI 助手的视觉输入尚未接入**：当前通过 DOM 与文字操作页面，不读取截图。
- 在线演示站点使用 HTTP（未配置 HTTPS），仅作演示用途；演示数据为虚构数据。

## 贡献

欢迎 Issue 与 PR。动手前请看 [CONTRIBUTING.md](CONTRIBUTING.md)；
**安全问题请勿开公开 Issue**，按 [SECURITY.md](SECURITY.md) 私下联系。

## 许可

[MIT](LICENSE) © 2026 CJC

> 本项目为个人学习与科研实践项目。仓库不含任何生产口令、密钥或真实会员隐私数据；演示数据均为虚构，截图中手机号已遮挡。
