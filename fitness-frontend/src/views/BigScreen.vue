<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getBigScreen, type BigScreenView } from '@/api/modules/bigscreen'

const router = useRouter()
const data = ref<BigScreenView | null>(null)
const loading = ref(false)
const error = ref('')
const venueId = ref<number>(0)
const isFullscreen = ref(false)
const clock = ref('')

let clockTimer: number | undefined
let refreshTimer: number | undefined

const pad2 = (n: number) => String(n).padStart(2, '0')

function tick() {
  const d = new Date()
  const week = ['日', '一', '二', '三', '四', '五', '六'][d.getDay()]
  clock.value = `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}  星期${week}  ${pad2(d.getHours())}:${pad2(d.getMinutes())}:${pad2(d.getSeconds())}`
}

async function load() {
  if (loading.value) return
  loading.value = true
  try {
    data.value = await getBigScreen(venueId.value || null)
    error.value = ''
  } catch (e: any) {
    error.value = e?.message || '大屏数据加载失败'
  } finally {
    loading.value = false
  }
}

function changeVenue(e: Event) {
  venueId.value = Number((e.target as HTMLSelectElement).value)
  void load()
}

function onFsChange() {
  isFullscreen.value = !!document.fullscreenElement
}

const fsTip = ref('')

async function toggleFullscreen() {
  try {
    if (!document.fullscreenElement) await document.documentElement.requestFullscreen()
    else await document.exitFullscreen()
  } catch {
    // 浏览器可能因策略/非用户手势拒绝，给一句明确提示而不是静默失败
    fsTip.value = '浏览器未允许自动全屏，请按 F11（或 F 键）手动切换'
    window.setTimeout(() => { fsTip.value = '' }, 4000)
  }
}

function goBack() {
  router.push('/dashboard')
}

function onKey(e: KeyboardEvent) {
  if (e.key === 'f' || e.key === 'F') void toggleFullscreen()
}

onMounted(() => {
  tick()
  clockTimer = window.setInterval(tick, 1000)
  void load()
  refreshTimer = window.setInterval(() => {
    if (!loading.value) void load()
  }, 30000)
  document.addEventListener('fullscreenchange', onFsChange)
  window.addEventListener('keydown', onKey)
})

onBeforeUnmount(() => {
  window.clearInterval(clockTimer)
  window.clearInterval(refreshTimer)
  document.removeEventListener('fullscreenchange', onFsChange)
  window.removeEventListener('keydown', onKey)
})

const kpi = computed(() => data.value?.kpi)

/* ---------- 画像环形图 ---------- */
const STAGE_COLORS: Record<string, string> = {
  STABLE: '#38bdf8', GROWING: '#34d399', NEW: '#a78bfa', DECLINING: '#fbbf24',
  AT_RISK: '#fb7185', CHURNED: '#64748b', PROSPECT: '#22d3ee', UNKNOWN: '#475569'
}
const donut = computed(() => {
  const list = (data.value?.stages || []).filter(s => s.count > 0)
  const total = list.reduce((a, s) => a + s.count, 0)
  const C = 2 * Math.PI * 50
  let acc = 0
  const segs = list.map(s => {
    const frac = total ? s.count / total : 0
    const seg = {
      ...s,
      color: STAGE_COLORS[s.stage] || '#60a5fa',
      dash: `${(frac * C).toFixed(2)} ${(C - frac * C).toFixed(2)}`,
      offset: (-acc * C).toFixed(2),
      pct: (frac * 100).toFixed(1)
    }
    acc += frac
    return seg
  })
  return { total, segs, C }
})

/* ---------- 营收趋势折线面积图 ---------- */
const revChart = computed(() => {
  const rows = data.value?.revenueTrend || []
  const n = Math.max(1, rows.length)
  const W = 560
  const H = 148
  const padL = 8
  const padR = 8
  const padT = 18
  const padB = 22
  const vals = rows.map(r => Number(r.revenue) || 0)
  const max = Math.max(1, ...vals)
  const x = (i: number) => padL + (i * (W - padL - padR)) / Math.max(1, n - 1)
  const y = (v: number) => padT + (1 - v / max) * (H - padT - padB)
  const pts = vals.map((v, i) => `${x(i).toFixed(1)},${y(v).toFixed(1)}`).join(' ')
  const line = rows.length ? `M ${pts.split(' ').join(' L ')}` : ''
  const area = rows.length
    ? `M ${x(0).toFixed(1)},${H - padB} L ${pts.split(' ').join(' L ')} L ${x(n - 1).toFixed(1)},${H - padB} Z`
    : ''
  const dots = rows.map((_, i) => ({ x: x(i), y: y(vals[i]), v: vals[i] }))
  const labels = rows.map((r, i) => ({ x: x(i), text: r.month.slice(5) + '月' }))
  return { W, H, line, area, dots, labels, padB }
})

/* ---------- 近 14 天到店 / 预约柱状图 ---------- */
const visitChart = computed(() => {
  const rows = data.value?.visitTrend || []
  const W = 560
  const H = 140
  const padT = 14
  const padB = 20
  const n = Math.max(1, rows.length)
  const max = Math.max(1, ...rows.flatMap(r => [r.visits, r.bookings]))
  const slot = (W - 10) / n
  const bars = rows.map((r, i) => {
    const baseX = 5 + i * slot
    const bw = Math.min(8, Math.max(4, slot * 0.28))
    const h1 = (r.visits / max) * (H - padT - padB)
    const h2 = (r.bookings / max) * (H - padT - padB)
    return {
      x1: baseX + slot / 2 - bw - 1,
      y1: H - padB - h1,
      h1: r.visits ? Math.max(2, h1) : 0,
      x2: baseX + slot / 2 + 1,
      y2: H - padB - h2,
      h2: r.bookings ? Math.max(2, h2) : 0,
      label: i % 2 === 0 ? r.date : '',
      lx: baseX + slot / 2
    }
  })
  return { W, H, bars, baseY: H - padB }
})

const courseMax = computed(() => Math.max(1, ...(data.value?.courseRanking || []).map(c => c.bookings)))
const ageMax = computed(() => Math.max(1, ...(data.value?.ageBuckets || []).map(a => a.count)))

const genderPct = computed(() => {
  const g = data.value?.gender || { male: 0, female: 0, other: 0 }
  const total = Math.max(1, g.male + g.female + g.other)
  return {
    male: ((g.male / total) * 100).toFixed(1),
    female: ((g.female / total) * 100).toFixed(1),
    other: ((g.other / total) * 100).toFixed(1),
    maleN: g.male, femaleN: g.female, otherN: g.other
  }
})

const maxVenue = computed(() => Math.max(1, ...(data.value?.venueCompare || []).map(v => v.members || 0)))

const money = (n: number) => {
  const v = Number(n) || 0
  return v >= 10000 ? '¥' + (v / 10000).toFixed(1) + '万' : '¥' + v.toFixed(0)
}

const stars = (rating: number) => {
  const r = Math.max(0, Math.min(5, Math.round(rating || 0)))
  return '★'.repeat(r) + '☆'.repeat(5 - r)
}

const STATUS_CLASS: Record<string, string> = { DRAFT: 'st-draft', ACTIVE: 'st-active', ENDED: 'st-ended', CANCELLED: 'st-cancelled' }
</script>

<template>
  <div class="bs-root">
    <div class="bs-bg" aria-hidden="true"></div>

    <header class="bs-header">
      <div class="bs-head-side">
        <span class="bs-live-dot" aria-hidden="true"></span>
        <span class="bs-venue">{{ data?.venueName || '全部门店' }}</span>
        <span class="bs-divider"></span>
        <span class="bs-sub">FitChain 智慧健身运营中心</span>
      </div>

      <h1 class="bs-title">
        <span class="bs-title-ornament" aria-hidden="true"></span>
        FitChain 数据大屏
        <span class="bs-title-ornament" aria-hidden="true"></span>
      </h1>

      <div class="bs-head-side bs-head-right">
        <select v-if="(data?.venueOptions || []).length" class="bs-select" :value="venueId" @change="changeVenue" aria-label="切换门店">
          <option :value="0">全部门店</option>
          <option v-for="v in data?.venueOptions || []" :key="v.id" :value="v.id">{{ v.name }}</option>
        </select>
        <span class="bs-clock">{{ clock }}</span>
        <button class="bs-btn" type="button" :title="isFullscreen ? '退出全屏 (Esc)' : '全屏 (F)'" @click="toggleFullscreen">
          {{ isFullscreen ? '退出全屏' : '全屏' }}
        </button>
        <button class="bs-btn" type="button" title="返回后台" @click="goBack">返回</button>
      </div>
    </header>

    <div v-if="fsTip" class="bs-tip" role="status">{{ fsTip }}</div>

    <div v-if="error && !data" class="bs-error">
      <p>{{ error }}</p>
      <button class="bs-btn" type="button" @click="load">重试</button>
    </div>

    <main v-else class="bs-main">
      <!-- 左列 -->
      <section class="bs-col bs-col-left">
        <div class="bs-panel bs-panel-kpi">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>会员总览</span><em>MEMBERS</em></div>
          <div class="bs-kpi-grid">
            <div class="bs-kpi"><span>在册会员</span><strong class="bs-num">{{ kpi?.totalMembers ?? 0 }}</strong><em>人</em></div>
            <div class="bs-kpi"><span>近 30 天活跃</span><strong class="bs-num cyan">{{ kpi?.activeMembers ?? 0 }}</strong><em>人</em></div>
            <div class="bs-kpi"><span>本月新增</span><strong class="bs-num green">{{ kpi?.newThisMonth ?? 0 }}</strong><em>人</em></div>
            <div class="bs-kpi"><span>高价值会员</span><strong class="bs-num gold">{{ kpi?.highValueMembers ?? 0 }}</strong><em>人</em></div>
            <div class="bs-kpi wide">
              <span>平均综合分 <b>{{ kpi?.avgScore ?? 0 }}</b> · 本月私教课 <b>{{ kpi?.privateLessonsThisMonth ?? 0 }}</b> · 累计预约 <b>{{ kpi?.totalBookings ?? 0 }}</b></span>
            </div>
          </div>
        </div>

        <div class="bs-panel bs-panel-donut">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>会员画像分布</span><em>PERSONA</em></div>
          <div class="bs-donut-wrap">
            <svg viewBox="0 0 140 140" class="bs-donut" role="img" aria-label="会员画像阶段分布环形图">
              <defs>
                <filter id="bsGlow"><feGaussianBlur stdDeviation="2.2" result="b" /><feMerge><feMergeNode in="b" /><feMergeNode in="SourceGraphic" /></feMerge></filter>
              </defs>
              <circle cx="70" cy="70" r="50" fill="none" stroke="rgba(56,189,248,.12)" stroke-width="14" />
              <g transform="rotate(-90 70 70)" filter="url(#bsGlow)">
                <circle v-for="s in donut.segs" :key="s.stage" cx="70" cy="70" r="50" fill="none"
                        :stroke="s.color" stroke-width="14" :stroke-dasharray="s.dash" :stroke-dashoffset="s.offset" />
              </g>
              <text x="70" y="66" text-anchor="middle" class="bs-donut-num">{{ donut.total }}</text>
              <text x="70" y="84" text-anchor="middle" class="bs-donut-cap">已画像会员</text>
            </svg>
            <ul class="bs-legend">
              <li v-for="s in donut.segs" :key="s.stage">
                <i :style="{ background: s.color }"></i>
                <span>{{ s.label }}</span>
                <b>{{ s.count }}</b>
                <em>{{ s.pct }}%</em>
              </li>
              <li v-if="!donut.segs.length" class="empty">暂无画像数据</li>
            </ul>
          </div>
        </div>

        <div class="bs-panel bs-panel-gender">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>性别与年龄</span><em>PROFILE</em></div>
          <div class="bs-gender">
            <div class="bs-gender-item male">
              <svg viewBox="0 0 24 24" class="bs-person" aria-hidden="true"><circle cx="12" cy="6" r="3.6" /><path d="M6 21v-7a6 6 0 0 1 12 0v7z" /></svg>
              <div><span>男</span><b>{{ genderPct.maleN }}</b><em>{{ genderPct.male }}%</em></div>
            </div>
            <div class="bs-gender-item female">
              <svg viewBox="0 0 24 24" class="bs-person" aria-hidden="true"><circle cx="12" cy="6" r="3.6" /><path d="M8 21l2-6-3-3h10l-3 3 2 6z" /></svg>
              <div><span>女</span><b>{{ genderPct.femaleN }}</b><em>{{ genderPct.female }}%</em></div>
            </div>
          </div>
          <div class="bs-gender-bar">
            <i class="male" :style="{ width: genderPct.male + '%' }"></i>
            <i class="female" :style="{ width: genderPct.female + '%' }"></i>
          </div>
          <div class="bs-ages">
            <div v-for="a in data?.ageBuckets || []" :key="a.label" class="bs-age-row">
              <span class="bs-age-label">{{ a.label }}</span>
              <div class="bs-age-track"><i :style="{ width: Math.max(2, (a.count / ageMax) * 100) + '%' }"></i></div>
              <b>{{ a.count }}</b>
            </div>
          </div>
        </div>
      </section>

      <!-- 中列 -->
      <section class="bs-col bs-col-center">
        <div class="bs-panel bs-panel-hero">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>今日实时</span><em>TODAY LIVE</em></div>
          <div class="bs-hero-grid">
            <div class="bs-hero-item">
              <span>今日到场</span>
              <strong class="bs-hero-num">{{ kpi?.todayVisits ?? 0 }}</strong>
              <em>人次</em>
            </div>
            <div class="bs-hero-item">
              <span>今日预约</span>
              <strong class="bs-hero-num">{{ kpi?.todayBookings ?? 0 }}</strong>
              <em>人次</em>
            </div>
            <div class="bs-hero-item">
              <span>今日排课</span>
              <strong class="bs-hero-num">{{ kpi?.todaySchedules ?? 0 }}</strong>
              <em>节</em>
            </div>
            <div class="bs-hero-item">
              <span>今日营收</span>
              <strong class="bs-hero-num gold">{{ money(kpi?.todayRevenue ?? 0) }}</strong>
              <em>本月 {{ money(kpi?.monthRevenue ?? 0) }}</em>
            </div>
          </div>
          <div class="bs-hero-foot">
            <span>近 30 天出勤率 <b>{{ kpi?.attendanceRate ?? 0 }}%</b></span>
            <span>累计营收 <b>{{ money(kpi?.totalRevenue ?? 0) }}</b></span>
          </div>
        </div>

        <div class="bs-panel bs-panel-rev">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>近 12 个月营收趋势</span><em>REVENUE</em></div>
          <svg :viewBox="`0 0 ${revChart.W} ${revChart.H}`" class="bs-chart" preserveAspectRatio="none" role="img" aria-label="近12个月营收趋势">
            <defs>
              <linearGradient id="bsRevFill" x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stop-color="#22d3ee" stop-opacity="0.42" />
                <stop offset="100%" stop-color="#22d3ee" stop-opacity="0.02" />
              </linearGradient>
              <linearGradient id="bsRevLine" x1="0" y1="0" x2="1" y2="0">
                <stop offset="0%" stop-color="#38bdf8" />
                <stop offset="55%" stop-color="#22d3ee" />
                <stop offset="100%" stop-color="#a78bfa" />
              </linearGradient>
            </defs>
            <line v-for="k in 4" :key="'g' + k" x1="0" :y1="18 + (k - 1) * 26" :x2="revChart.W" :y2="18 + (k - 1) * 26"
                  stroke="rgba(148,197,255,.10)" stroke-width="1" />
            <path v-if="revChart.area" :d="revChart.area" fill="url(#bsRevFill)" />
            <path v-if="revChart.line" :d="revChart.line" fill="none" stroke="url(#bsRevLine)" stroke-width="2.2"
                  stroke-linejoin="round" stroke-linecap="round" />
            <circle v-for="(d, i) in revChart.dots" :key="'d' + i" :cx="d.x" :cy="d.y" r="2.6" fill="#e0f2fe" stroke="#22d3ee" stroke-width="1.4" />
            <text v-for="(l, i) in revChart.labels" :key="'l' + i" :x="l.x" :y="revChart.H - 4" class="bs-axis"
                  text-anchor="middle">{{ l.text }}</text>
          </svg>
        </div>

        <div class="bs-panel bs-panel-visit">
          <div class="bs-panel-head">
            <i class="bs-dot"></i><span>近 14 天到店 / 预约趋势</span><em>VISITS</em>
            <span class="bs-legend-inline"><i class="v1"></i>到场<i class="v2"></i>预约</span>
          </div>
          <svg :viewBox="`0 0 ${visitChart.W} ${visitChart.H}`" class="bs-chart" role="img" aria-label="近14天到店与预约">
            <line :x1="0" :y1="visitChart.baseY" :x2="visitChart.W" :y2="visitChart.baseY" stroke="rgba(148,197,255,.22)" stroke-width="1" />
            <template v-for="(b, i) in visitChart.bars" :key="i">
              <rect :x="b.x1" :y="b.y1" :width="7" :height="b.h1" fill="url(#barVisit)" rx="1.5" />
              <rect :x="b.x2" :y="b.y2" :width="7" :height="b.h2" fill="rgba(99,102,241,.55)" rx="1.5" />
              <text v-if="b.label" :x="b.lx" :y="visitChart.H - 4" class="bs-axis" text-anchor="middle">{{ b.label }}</text>
            </template>
            <defs>
              <linearGradient id="barVisit" x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stop-color="#67e8f9" />
                <stop offset="100%" stop-color="#0ea5e9" stop-opacity="0.55" />
              </linearGradient>
            </defs>
          </svg>
        </div>

        <div v-if="(data?.venueCompare || []).length" class="bs-panel bs-panel-venue">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>门店对比</span><em>VENUES</em></div>
          <div class="bs-venue-list">
            <div v-for="v in data?.venueCompare || []" :key="v.name" class="bs-venue-item">
              <span class="bs-venue-name">{{ v.name }}</span>
              <div class="bs-venue-track"><i :style="{ width: Math.max(4, (v.members / maxVenue) * 100) + '%' }"></i></div>
              <b>{{ v.members }} 人</b>
              <em>{{ money(v.revenue) }}</em>
            </div>
          </div>
        </div>
      </section>

      <!-- 右列 -->
      <section class="bs-col bs-col-right">
        <div class="bs-panel bs-panel-course">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>课程热度 TOP</span><em>COURSES</em></div>
          <div class="bs-rank-list">
            <div v-for="(c, i) in data?.courseRanking || []" :key="c.name" class="bs-rank-row">
              <span class="bs-rank-no" :class="{ top: i < 3 }">{{ i + 1 }}</span>
              <span class="bs-rank-name">{{ c.name }}</span>
              <div class="bs-rank-track"><i :style="{ width: Math.max(6, (c.bookings / courseMax) * 100) + '%' }"></i></div>
              <b>{{ c.bookings }}</b>
            </div>
            <p v-if="!(data?.courseRanking || []).length" class="bs-empty">暂无课程数据</p>
          </div>
        </div>

        <div class="bs-panel bs-panel-coach">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>教练排行</span><em>COACHES</em></div>
          <div class="bs-coach-list">
            <div v-for="(c, i) in data?.coachRanking || []" :key="c.name + i" class="bs-coach-row">
              <span class="bs-coach-no" :class="{ gold: i === 0, silver: i === 1, bronze: i === 2 }">{{ i + 1 }}</span>
              <div class="bs-coach-info">
                <span class="bs-coach-name">{{ c.name }}</span>
                <span class="bs-coach-stars">{{ stars(c.rating) }}<em> {{ c.rating || '—' }}</em></span>
              </div>
              <div class="bs-coach-stats">
                <span>课时 <b>{{ c.scheduleCount }}</b></span>
                <span>私教 <b>{{ c.privateLessons }}</b></span>
              </div>
            </div>
            <p v-if="!(data?.coachRanking || []).length" class="bs-empty">暂无教练数据</p>
          </div>
        </div>

        <div class="bs-panel bs-panel-campaign">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>营销活动</span><em>CAMPAIGNS</em></div>
          <div class="bs-camp-list">
            <div v-for="c in data?.campaigns || []" :key="c.name" class="bs-camp-row">
              <div class="bs-camp-name">{{ c.name }}</div>
              <span class="bs-camp-status" :class="STATUS_CLASS[c.status] || ''">{{ c.statusLabel }}</span>
              <span class="bs-camp-num">已发 <b>{{ c.issued }}</b> / 人群 {{ c.audience }}</span>
            </div>
            <p v-if="!(data?.campaigns || []).length" class="bs-empty">暂无活动</p>
          </div>
        </div>

        <div class="bs-panel bs-panel-feed">
          <div class="bs-panel-head"><i class="bs-dot"></i><span>实时动态</span><em>LIVE FEED</em></div>
          <div class="bs-feed-list">
            <div v-for="(f, i) in data?.liveFeed || []" :key="i" class="bs-feed-row">
              <span class="bs-feed-time">{{ f.time }}</span>
              <span class="bs-feed-type" :class="'t' + i % 3">{{ f.type }}</span>
              <span class="bs-feed-text">{{ f.text }}</span>
            </div>
            <p v-if="!(data?.liveFeed || []).length" class="bs-empty">暂无动态</p>
          </div>
        </div>
      </section>
    </main>

    <footer class="bs-footer">
      <div class="bs-ticker">
        <span v-for="c in data?.channels || []" :key="c.source" class="bs-tick-item">{{ c.label }} <b>{{ c.count }}</b></span>
        <span class="bs-tick-muted">数据每 30 秒自动刷新 · 数据来源：FitChain 运营数据库</span>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.bs-root {
  position: relative;
  height: 100vh;
  min-width: 1180px;
  display: flex;
  flex-direction: column;
  padding: 14px 22px 10px;
  background: #030916;
  color: #dbeafe;
  font-family: 'Microsoft YaHei', 'PingFang SC', sans-serif;
  overflow: hidden;
  box-sizing: border-box;
}

.bs-bg {
  position: absolute;
  inset: 0;
  background:
    radial-gradient(1100px 520px at 50% -8%, rgba(37, 99, 235, .30), transparent 62%),
    radial-gradient(760px 420px at 8% 104%, rgba(34, 211, 238, .14), transparent 60%),
    radial-gradient(760px 420px at 94% 100%, rgba(139, 92, 246, .14), transparent 60%),
    linear-gradient(180deg, #051024 0%, #030a1a 48%, #02060f 100%);
  pointer-events: none;
}

.bs-bg::after {
  content: '';
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(56, 189, 248, .05) 1px, transparent 1px),
    linear-gradient(90deg, rgba(56, 189, 248, .05) 1px, transparent 1px);
  background-size: 44px 44px;
  mask-image: radial-gradient(ellipse at 50% 40%, #000 30%, transparent 78%);
}

/* ---------------- 头部 ---------------- */
.bs-header {
  position: relative;
  z-index: 2;
  height: 62px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex: none;
}

.bs-head-side {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 34%;
  font-size: 13px;
  color: #9fc3ef;
}

.bs-head-right {
  justify-content: flex-end;
}

.bs-live-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #22d3ee;
  box-shadow: 0 0 10px #22d3ee;
  animation: bs-pulse 1.8s ease-in-out infinite;
}

.bs-venue {
  font-size: 16px;
  font-weight: 700;
  color: #e0f2fe;
  text-shadow: 0 0 14px rgba(56, 189, 248, .55);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 260px;
}

.bs-divider {
  width: 1px;
  height: 14px;
  background: rgba(148, 197, 255, .35);
}

.bs-sub {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  color: #6f93c4;
}

.bs-title {
  position: relative;
  margin: 0;
  font-size: clamp(24px, 2.4vw, 38px);
  letter-spacing: 6px;
  font-weight: 800;
  font-family: 'Microsoft YaHei', sans-serif;
  background: linear-gradient(180deg, #ffffff 8%, #bfe6ff 55%, #5ad4f5 100%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  filter: drop-shadow(0 0 16px rgba(56, 189, 248, .45));
  white-space: nowrap;
  display: flex;
  align-items: center;
  gap: 18px;
}

.bs-title-ornament {
  display: inline-block;
  width: 64px;
  height: 2px;
  background: linear-gradient(90deg, transparent, #38bdf8, transparent);
  box-shadow: 0 0 10px rgba(56, 189, 248, .8);
}

.bs-clock {
  font-variant-numeric: tabular-nums;
  font-size: 14px;
  color: #7dd3fc;
  letter-spacing: .5px;
  white-space: nowrap;
}

.bs-select {
  background: rgba(8, 30, 62, .85);
  color: #cfe8ff;
  border: 1px solid rgba(56, 189, 248, .45);
  border-radius: 6px;
  padding: 5px 8px;
  font-size: 13px;
  outline: none;
  cursor: pointer;
}

.bs-select option { background: #0b1e3c; color: #cfe8ff; }

.bs-btn {
  flex: none;
  padding: 6px 12px;
  font-size: 13px;
  color: #cfe8ff;
  background: rgba(14, 42, 80, .8);
  border: 1px solid rgba(56, 189, 248, .55);
  border-radius: 6px;
  cursor: pointer;
  transition: all .18s ease;
  white-space: nowrap;
}

.bs-btn:hover {
  background: rgba(34, 211, 238, .22);
  border-color: #22d3ee;
  box-shadow: 0 0 14px rgba(34, 211, 238, .45);
}

/* ---------------- 主体三列 ---------------- */
.bs-main {
  position: relative;
  z-index: 2;
  flex: 1;
  min-height: 0;
  overflow: hidden;
  display: grid;
  grid-template-columns: 1.05fr 1.62fr 1.12fr;
  gap: 14px;
  padding-top: 4px;
}

.bs-col {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: 0;
  min-width: 0;
}

.bs-panel {
  position: relative;
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  padding: 12px 16px 12px;
  background:
    linear-gradient(180deg, rgba(16, 48, 96, .50) 0%, rgba(6, 20, 44, .62) 100%);
  border: 1px solid rgba(56, 189, 248, .24);
  border-radius: 8px;
  box-shadow: inset 0 0 28px rgba(56, 189, 248, .06), 0 8px 26px rgba(0, 0, 0, .35);
  overflow: hidden;
}

.bs-panel::before {
  content: '';
  position: absolute;
  top: -1px;
  left: -1px;
  width: 18px;
  height: 18px;
  border-top: 2px solid #22d3ee;
  border-left: 2px solid #22d3ee;
  border-top-left-radius: 8px;
  pointer-events: none;
}

.bs-panel::after {
  content: '';
  position: absolute;
  right: -1px;
  bottom: -1px;
  width: 18px;
  height: 18px;
  border-bottom: 2px solid rgba(34, 211, 238, .65);
  border-right: 2px solid rgba(34, 211, 238, .65);
  border-bottom-right-radius: 8px;
  pointer-events: none;
}

.bs-panel-head {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  padding-bottom: 8px;
  margin-bottom: 8px;
  font-size: 15px;
  font-weight: 700;
  color: #e6f4ff;
  letter-spacing: 1px;
  border-bottom: 1px solid rgba(56, 189, 248, .18);
}

.bs-panel-head em {
  margin-left: auto;
  font-style: normal;
  font-size: 10px;
  letter-spacing: 2px;
  color: #4f8bc0;
  font-family: 'Bahnschrift', 'Segoe UI', sans-serif;
}

.bs-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #22d3ee;
  box-shadow: 0 0 8px #22d3ee;
  flex: none;
}

.bs-num, .bs-hero-num, .bs-donut-num {
  font-family: 'Bahnschrift', 'DIN Alternate', 'Segoe UI', Consolas, monospace;
  font-variant-numeric: tabular-nums;
}

/* ---- KPI ---- */
.bs-panel-kpi { flex: 1.18; }

.bs-kpi-grid {
  flex: 1;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  min-height: 0;
}

.bs-kpi {
  position: relative;
  padding: 8px 10px 6px;
  border-radius: 6px;
  background: rgba(8, 26, 52, .55);
  border: 1px solid rgba(56, 189, 248, .12);
  display: flex;
  flex-direction: column;
  justify-content: center;
}

.bs-kpi span {
  font-size: 12px;
  color: #7ea7d4;
}

.bs-kpi strong {
  font-size: clamp(24px, 1.8vw, 32px);
  font-weight: 700;
  color: #7dd3fc;
  line-height: 1.15;
  text-shadow: 0 0 14px rgba(56, 189, 248, .5);
}

.bs-kpi strong.cyan { color: #5eead4; text-shadow: 0 0 14px rgba(45, 212, 191, .45); }
.bs-kpi strong.green { color: #86efac; text-shadow: 0 0 14px rgba(134, 239, 172, .45); }
.bs-kpi strong.gold { color: #fcd34d; text-shadow: 0 0 14px rgba(251, 191, 36, .45); }

.bs-kpi em {
  position: absolute;
  right: 10px;
  bottom: 8px;
  font-style: normal;
  font-size: 11px;
  color: #56729a;
}

.bs-kpi.wide {
  grid-column: 1 / -1;
  flex-direction: row;
  align-items: center;
  padding: 6px 10px;
}

.bs-kpi.wide span { font-size: 12px; color: #8fb6de; }
.bs-kpi.wide b { color: #7dd3fc; font-family: 'Bahnschrift', monospace; font-size: 14px; }

/* ---- 画像环形图 ---- */
.bs-panel-donut { flex: 1.22; }

.bs-donut-wrap {
  flex: 1;
  display: flex;
  gap: 8px;
  min-height: 0;
  align-items: center;
}

.bs-donut { height: 100%; max-height: 190px; aspect-ratio: 1 / 1; flex: none; }

.bs-donut-num {
  fill: #e0f2fe;
  font-size: 22px;
  font-weight: 700;
  text-shadow: 0 0 8px rgba(56, 189, 248, .6);
}

.bs-donut-cap { fill: #6f93c4; font-size: 9px; }

.bs-legend {
  list-style: none;
  margin: 0;
  padding: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.bs-legend li {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #9dc1e8;
  white-space: nowrap;
}

.bs-legend li i { width: 8px; height: 8px; border-radius: 2px; flex: none; }
.bs-legend li span { flex: 1; overflow: hidden; text-overflow: ellipsis; }
.bs-legend li b { color: #e0f2fe; font-variant-numeric: tabular-nums; }
.bs-legend li em { font-style: normal; width: 46px; text-align: right; color: #6f93c4; font-size: 11px; }
.bs-legend li.empty { color: #56729a; }

/* ---- 性别年龄 ---- */
.bs-panel-gender { flex: 1.15; }

.bs-gender { display: flex; gap: 14px; flex: none; }

.bs-gender-item {
  flex: 1;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border-radius: 6px;
  background: rgba(8, 26, 52, .50);
}

.bs-person { width: 26px; height: 26px; flex: none; }
.bs-gender-item.male .bs-person { fill: #22d3ee; filter: drop-shadow(0 0 4px rgba(34, 211, 238, .6)); }
.bs-gender-item.female .bs-person { fill: #f472b6; filter: drop-shadow(0 0 4px rgba(244, 114, 182, .6)); }
.bs-gender-item div { display: flex; align-items: baseline; gap: 6px; }
.bs-gender-item span { font-size: 12px; color: #8fb6de; }
.bs-gender-item b { font-size: 20px; color: #e0f2fe; font-family: 'Bahnschrift', monospace; }
.bs-gender-item em { font-style: normal; font-size: 12px; color: #6f93c4; }

.bs-gender-bar {
  display: flex;
  height: 6px;
  border-radius: 4px;
  overflow: hidden;
  margin: 8px 0 10px;
  background: rgba(56, 189, 248, .12);
  flex: none;
}

.bs-gender-bar i.male { background: linear-gradient(90deg, #0ea5e9, #22d3ee); }
.bs-gender-bar i.female { background: linear-gradient(90deg, #db2777, #f472b6); }

.bs-ages { flex: 1; min-height: 0; display: flex; flex-direction: column; justify-content: space-between; gap: 2px; }

.bs-age-row { display: flex; align-items: center; gap: 8px; font-size: 12px; }

.bs-age-label { width: 54px; color: #8fb6de; flex: none; }

.bs-age-track { flex: 1; height: 8px; border-radius: 4px; background: rgba(56, 189, 248, .10); overflow: hidden; }
.bs-age-track i { display: block; height: 100%; border-radius: 4px; background: linear-gradient(90deg, #6366f1, #22d3ee); box-shadow: 0 0 8px rgba(34, 211, 238, .5); }
.bs-age-row b { width: 34px; text-align: right; color: #e0f2fe; font-variant-numeric: tabular-nums; }

/* ---- 今日实时 ---- */
.bs-panel-hero { flex: 0.95; }

.bs-hero-grid { flex: 1; display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; min-height: 0; align-items: center; }

.bs-hero-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 8px 4px;
  border-radius: 8px;
  background: radial-gradient(circle at 50% 0%, rgba(56, 189, 248, .14), rgba(8, 26, 52, .3) 70%);
  border: 1px solid rgba(56, 189, 248, .16);
}

.bs-hero-item span { font-size: 12px; color: #8fb6de; letter-spacing: 1px; }

.bs-hero-num {
  font-size: clamp(28px, 2.7vw, 44px);
  font-weight: 700;
  line-height: 1.15;
  color: #e0f2fe;
  text-shadow: 0 0 18px rgba(56, 189, 248, .55);
}

.bs-hero-num.gold { color: #fde68a; text-shadow: 0 0 18px rgba(251, 191, 36, .5); }

.bs-hero-item em { font-style: normal; font-size: 11px; color: #5b7da8; }

.bs-hero-foot {
  flex: none;
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding-top: 8px;
  font-size: 12px;
  color: #7ea7d4;
}

.bs-hero-foot b { color: #7dd3fc; font-family: 'Bahnschrift', monospace; font-size: 14px; }

/* ---- 折线 / 柱状 ---- */
.bs-panel-rev { flex: 1.42; }
.bs-panel-visit { flex: 1.18; }

.bs-chart { flex: 1; width: 100%; min-height: 0; display: block; }

.bs-axis { fill: #5d7ea8; font-size: 9px; font-family: 'Bahnschrift', monospace; }

.bs-legend-inline { margin-left: auto; display: flex; align-items: center; gap: 4px; font-size: 11px; font-weight: 400; color: #6f93c4; }

.bs-legend-inline i { width: 8px; height: 8px; border-radius: 2px; margin-left: 6px; }
.bs-legend-inline i.v1 { background: #22d3ee; }
.bs-legend-inline i.v2 { background: rgba(99, 102, 241, .85); }

/* ---- 门店对比 ---- */
.bs-panel-venue { flex: 0.6; }

.bs-venue-list { flex: 1; display: flex; flex-direction: column; justify-content: center; gap: 6px; }

.bs-venue-item { display: flex; align-items: center; gap: 8px; font-size: 12px; }

.bs-venue-name { width: 120px; color: #9dc1e8; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.bs-venue-track { flex: 1; height: 6px; border-radius: 3px; background: rgba(56, 189, 248, .1); overflow: hidden; }
.bs-venue-track i { display: block; height: 100%; background: linear-gradient(90deg, #38bdf8, #a78bfa); }

.bs-venue-item b { width: 54px; text-align: right; color: #e0f2fe; }
.bs-venue-item em { font-style: normal; width: 60px; text-align: right; color: #7dd3fc; }

/* ---- 课程热度 ---- */
.bs-panel-course { flex: 1.04; }

.bs-rank-list { flex: 1; display: flex; flex-direction: column; justify-content: space-around; gap: 2px; min-height: 0; }

.bs-rank-row { display: flex; align-items: center; gap: 7px; font-size: 12px; }

.bs-rank-no {
  width: 18px;
  height: 18px;
  border-radius: 4px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  font-weight: 700;
  color: #6f93c4;
  background: rgba(56, 189, 248, .10);
  flex: none;
}

.bs-rank-no.top { color: #062033; background: linear-gradient(135deg, #67e8f9, #38bdf8); box-shadow: 0 0 8px rgba(56, 189, 248, .5); }

.bs-rank-name { width: 88px; color: #c8e1fa; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.bs-rank-track { flex: 1; height: 8px; border-radius: 4px; background: rgba(56, 189, 248, .10); overflow: hidden; }
.bs-rank-track i { display: block; height: 100%; border-radius: 4px; background: linear-gradient(90deg, #0ea5e9, #22d3ee); box-shadow: 0 0 6px rgba(34, 211, 238, .45); }

.bs-rank-row b { width: 30px; text-align: right; font-family: 'Bahnschrift', monospace; color: #e0f2fe; }

/* ---- 教练排行 ---- */
.bs-panel-coach { flex: 0.96; }

.bs-coach-list { flex: 1; display: flex; flex-direction: column; justify-content: space-around; gap: 2px; min-height: 0; }

.bs-coach-row { display: flex; align-items: center; gap: 8px; font-size: 12px; }

.bs-coach-no {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  font-weight: 700;
  color: #7ea7d4;
  border: 1px solid rgba(56, 189, 248, .35);
  flex: none;
}

.bs-coach-no.gold { color: #3b2a00; background: linear-gradient(135deg, #fde68a, #f59e0b); border-color: transparent; }
.bs-coach-no.silver { color: #1f2937; background: linear-gradient(135deg, #e5e7eb, #9ca3af); border-color: transparent; }
.bs-coach-no.bronze { color: #3a1c00; background: linear-gradient(135deg, #fdba74, #d97706); border-color: transparent; }

.bs-coach-info { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.bs-coach-name { color: #dbeafe; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.bs-coach-stars { font-size: 10px; color: #fbbf24; letter-spacing: 1px; }
.bs-coach-stars em { font-style: normal; color: #7ea7d4; }

.bs-coach-stats { display: flex; gap: 8px; color: #7ea7d4; font-size: 11px; white-space: nowrap; }
.bs-coach-stats b { color: #7dd3fc; font-family: 'Bahnschrift', monospace; font-size: 13px; }

/* ---- 活动 ---- */
.bs-panel-campaign { flex: 0.92; }

.bs-camp-list { flex: 1; display: flex; flex-direction: column; justify-content: space-around; gap: 2px; min-height: 0; }

.bs-camp-row { display: flex; align-items: center; gap: 6px; font-size: 12px; }

.bs-camp-name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: #c8e1fa; }

.bs-camp-status {
  flex: none;
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 20px;
  border: 1px solid rgba(56, 189, 248, .35);
  color: #7dd3fc;
  background: rgba(56, 189, 248, .10);
}

.bs-camp-status.st-active { color: #86efac; border-color: rgba(134, 239, 172, .45); background: rgba(34, 197, 94, .12); }
.bs-camp-status.st-ended { color: #cbd5e1; border-color: rgba(203, 213, 225, .3); background: rgba(148, 163, 184, .12); }
.bs-camp-status.st-draft { color: #fcd34d; border-color: rgba(252, 211, 77, .4); background: rgba(245, 158, 11, .1); }

.bs-camp-num { flex: none; color: #6f93c4; font-size: 11px; white-space: nowrap; }
.bs-camp-num b { color: #7dd3fc; }

/* ---- 实时动态 ---- */
.bs-panel-feed { flex: 1.35; }

.bs-feed-list { flex: 1; display: flex; flex-direction: column; gap: 2px; min-height: 0; overflow: hidden; }

.bs-feed-row { display: flex; align-items: center; gap: 6px; font-size: 11.5px; padding: 2px 0; }

.bs-feed-time { color: #5d7ea8; font-family: 'Bahnschrift', monospace; font-size: 11px; flex: none; width: 38px; }

.bs-feed-type {
  flex: none;
  font-size: 10px;
  padding: 0 5px;
  border-radius: 3px;
  color: #7dd3fc;
  background: rgba(56, 189, 248, .14);
}

.bs-feed-type.t1 { color: #fcd34d; background: rgba(251, 191, 36, .14); }
.bs-feed-type.t2 { color: #f9a8d4; background: rgba(244, 114, 182, .14); }

.bs-feed-text { color: #b9d6f3; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; flex: 1; }

.bs-empty { margin: auto; font-size: 12px; color: #4f6d95; }

/* ---------------- 页脚 feel ---------------- */
.bs-footer {
  position: relative;
  z-index: 2;
  flex: none;
  padding-top: 4px;
}

.bs-ticker {
  display: flex;
  align-items: center;
  gap: 18px;
  font-size: 12px;
  color: #79a3d4;
  overflow: hidden;
  white-space: nowrap;
}

.bs-tick-item b { color: #7dd3fc; font-family: 'Bahnschrift', monospace; margin-left: 4px; }
.bs-tick-muted { margin-left: auto; color: #44638b; font-size: 11px; }

/* ---------------- 状态 ---------------- */
.bs-tip {
  position: absolute;
  top: 70px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 9;
  padding: 8px 18px;
  border-radius: 6px;
  font-size: 13px;
  color: #fde68a;
  background: rgba(30, 58, 100, .92);
  border: 1px solid rgba(251, 191, 36, .5);
  box-shadow: 0 0 16px rgba(251, 191, 36, .25);
}

.bs-error {
  position: relative;
  z-index: 2;
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 14px;
  color: #fca5a5;
  font-size: 16px;
}

@keyframes bs-pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: .35; }
}

@media (max-width: 1500px) {
  .bs-root { padding: 10px 16px 8px; }
  .bs-main { gap: 10px; }
  .bs-col { gap: 10px; }
  .bs-panel { padding: 9px 12px; }
  .bs-panel-head { font-size: 13px; margin-bottom: 6px; padding-bottom: 6px; }
  .bs-venue-item em, .bs-camp-num { display: none; }
}

@media (prefers-reduced-motion: reduce) {
  .bs-live-dot { animation: none; }
}
</style>
