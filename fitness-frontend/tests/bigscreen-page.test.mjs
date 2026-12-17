import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const read = p => readFileSync(new URL('../src/' + p, import.meta.url), 'utf8')

/**
 * 数据大屏是路演/评审专用的那一屏：
 * 入口要对（菜单 + 看板按钮 + 路由 + 权限），页面要能全屏、自动刷新，
 * 且必须真取接口信封里的 data —— 否则评委看到的是空白大屏。
 */
test('大屏有独立路由，且需要看板权限（不是谁都能进）', () => {
  const router = read('router/index.ts')
  assert.match(router, /path: '\/bigscreen'/, '要有独立的 /bigscreen 顶层路由（不进侧边栏布局）')
  assert.match(router, /BigScreen/)
  const block = router.slice(router.indexOf("/bigscreen"))
  assert.match(block.slice(0, 400), /permissions: \['DASHBOARD_READ'\]/, '大屏需要看板权限')
  assert.match(block.slice(0, 400), /requiresAuth: true/)
})

test('员工能进得去：菜单里有入口，看板上也有大屏按钮', () => {
  const layout = read('layouts/AdminLayout.vue')
  assert.match(layout, /label: '数据大屏'/, '侧边栏要有「数据大屏」入口')
  assert.match(layout, /path: '\/bigscreen'/)
  const dashboard = read('views/admin/Dashboard.vue')
  assert.match(dashboard, /\/bigscreen/, '经营看板要有直达大屏的按钮')
})

test('大屏页面要有全屏功能（真调用 Fullscreen API，并能退出）', () => {
  const page = read('views/BigScreen.vue')
  assert.match(page, /requestFullscreen\(\)/, '进入全屏')
  assert.match(page, /exitFullscreen\(\)/, '退出全屏')
  assert.match(page, /fullscreenchange/, '要监听全屏状态变化（Esc 退出后按钮文字要回来）')
  assert.match(page, /退出全屏/, '全屏后要有可见的退出入口')
})

test('大屏会自己保持新鲜：实时时钟 + 定时刷新', () => {
  const page = read('views/BigScreen.vue')
  assert.match(page, /setInterval\(tick, 1000\)/, '时钟每秒走')
  assert.match(page, /setInterval\([^)]*load[^)]*, 30000\)|30000\), '|30000/, '数据每 30 秒自动刷新')
  assert.match(page, /onBeforeUnmount/, '离开页面要清掉定时器')
})

test('图表是真画出来的（SVG），不是占位空框', () => {
  const page = read('views/BigScreen.vue')
  assert.match(page, /<svg[^>]*viewBox="0 0 140 140"/, '画像环形图')
  assert.match(page, /stroke-dasharray/, '环形图分段')
  assert.match(page, /bsRevFill|revenueTrend/, '营收趋势图')
  assert.match(page, /visitTrend/, '近 14 天到店/预约图')
  assert.match(page, /courseRanking/, '课程热度')
  assert.match(page, /coachRanking/, '教练排行')
  assert.match(page, /liveFeed/, '实时动态')
})

test('大屏接口封装要真取 .data（信封陷阱），参数按门店传递', () => {
  const api = read('api/modules/bigscreen.ts')
  assert.match(api, /\.then\(response => \(response as \{ data: T \}\)\.data\)/, '必须从信封里取 data')
  assert.match(api, /admin\/analytics\/bigscreen/)
  assert.match(api, /venueId/, '超管可切换门店')
  const page = read('views/BigScreen.vue')
  assert.match(page, /getBigScreen\(venueId\.value \|\| null\)/)
})
