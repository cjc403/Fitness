<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh, Search, User } from '@element-plus/icons-vue'
import WorkspaceHero from '@/components/WorkspaceHero.vue'
import PersonaDetail from '@/components/PersonaDetail.vue'
import {
  getPersonaOverview, rebuildPersonas, searchPersonas,
  type PersonaCard, type PersonaOverview
} from '@/api/modules/persona'

const loading = ref(false)
const rebuilding = ref(false)
const router = useRouter()
const overview = ref<PersonaOverview | null>(null)
const rows = ref<PersonaCard[]>([])
const total = ref(0)
const page = ref(1)
const size = 20

const filters = ref({
  stage: '' as string,
  tag: '' as string,
  minScore: null as number | null,
  inactiveDays: null as number | null
})

const drawer = ref(false)
const detailMemberId = ref<number | null>(null)

const STAGE_COLORS: Record<string, string> = {
  STABLE: '#20ad7d', GROWING: '#2768ff', NEW: '#12a3b8',
  DECLINING: '#f38335', AT_RISK: '#e0932f', CHURNED: '#98a2b3', PROSPECT: '#8452d6'
}
const STAGE_TAG_TYPE: Record<string, string> = {
  STABLE: 'success', GROWING: 'primary', NEW: 'info',
  DECLINING: 'warning', AT_RISK: 'danger', CHURNED: 'info', PROSPECT: 'primary'
}

const stageOptions = [
  { value: '', label: '全部阶段' },
  { value: 'STABLE', label: '稳定期' },
  { value: 'GROWING', label: '成长期' },
  { value: 'NEW', label: '新客' },
  { value: 'DECLINING', label: '衰退期' },
  { value: 'AT_RISK', label: '流失预警' },
  { value: 'CHURNED', label: '已流失' }
]
const tagOptions = [
  { value: '', label: '全部标签' },
  { value: 'HIGH_VALUE', label: '高价值' },
  { value: 'HIGH_VALUE_SILENT', label: '高价值沉默' },
  { value: 'EXPIRING', label: '权益将到期' },
  { value: 'NO_SHOW_RISK', label: '爽约偏高' },
  { value: 'HIGH_FREQUENCY', label: '高频到店' },
  { value: 'BODY_STALLED', label: '体测停滞' }
]

const stageTotal = computed(() => overview.value?.stages.reduce((s, x) => s + x.count, 0) || 0)

const money = (cents: number) => '¥' + (cents / 100).toFixed(2)

async function loadOverview() {
  try {
    overview.value = await getPersonaOverview()
  } catch {
    overview.value = null
  }
}

async function loadList() {
  loading.value = true
  try {
    const res = await searchPersonas({
      stage: filters.value.stage || undefined,
      tag: filters.value.tag || undefined,
      minScore: filters.value.minScore ?? undefined,
      inactiveDays: filters.value.inactiveDays ?? undefined,
      page: page.value - 1,
      size
    })
    rows.value = res.content
    total.value = res.totalElements
  } catch {
    rows.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function openDetail(row: PersonaCard) {
  detailMemberId.value = row.memberId
  drawer.value = true
}

async function rebuild() {
  rebuilding.value = true
  try {
    const res = await rebuildPersonas()
    ElMessage.success(`画像已重建：成功 ${res.processed} 人，跳过 ${res.skipped} 人`)
    await Promise.all([loadOverview(), loadList()])
  } catch (e) {
    ElMessage.error('重建失败，请稍后重试')
  } finally {
    rebuilding.value = false
  }
}

function reset() {
  filters.value = { stage: '', tag: '', minScore: null, inactiveDays: null }
  page.value = 1
  loadList()
}

/**
 * 把当前筛选条件带到活动页，避免店长「先记住这批人是谁、再去活动页重选一遍」。
 * 条件通过 query 传递，活动页打开新建窗口时会自动回填并预览。
 */
function createCampaignForAudience() {
  if (!total.value) {
    ElMessage.warning('当前筛选没有命中会员，先调整条件')
    return
  }
  router.push({
    path: '/campaigns',
    query: {
      stage: filters.value.stage || undefined,
      tag: filters.value.tag || undefined,
      minScore: filters.value.minScore ?? undefined,
      inactiveDays: filters.value.inactiveDays ?? undefined
    }
  })
}

onMounted(async () => {
  await Promise.all([loadOverview(), loadList()])
})
</script>

<template>
  <div class="persona-page">
    <WorkspaceHero compact>
      <template #heading>
        <span>MEMBER PERSONA</span>
        <h1>会员画像</h1>
        <p>用真实行为数据描述每一位会员：价值、活跃、粘性、履约与流失风险，并给出可执行的动作建议。</p>
      </template>
      <template #actions>
        <el-button :loading="loading" @click="loadList"><el-icon><Refresh /></el-icon> 刷新</el-button>
        <el-button type="primary" :loading="rebuilding" @click="rebuild">重建画像</el-button>
      </template>
      <template #footer>
        <div class="hero-footer">
          <span>分数由明确规则计算，可逐项核对；不依赖模型判断，同一份数据任何时候算出来都一样。</span>
        </div>
      </template>
    </WorkspaceHero>

    <div class="metric-grid">
      <article>
        <span>已建档会员</span>
        <strong>{{ overview?.total ?? 0 }}</strong>
        <small>本店已生成画像的会员</small>
      </article>
      <article>
        <span>平均综合分</span>
        <strong>{{ overview?.averageScore ?? 0 }}</strong>
        <small>价值 30 · 活跃 25 · 粘性 20 · 履约 15 · 风险 10</small>
      </article>
      <article class="risk">
        <span>流失预警</span>
        <strong>{{ overview?.atRisk ?? 0 }}</strong>
        <small>风险 ≥ 70 分，建议人工回访</small>
      </article>
      <article class="attention">
        <span>高价值沉默</span>
        <strong>{{ overview?.highValueSilent ?? 0 }}</strong>
        <small>高价值且 30 天未到店</small>
      </article>
    </div>

    <el-alert v-if="overview?.staleCount" type="warning" :closable="false" show-icon
              title="有部分画像已过期"
              :description="`当前 ${overview.staleCount} 位会员的画像因业务变化、跨日或算法升级需要重算；列表会明确标注，圈人与活动会先按统一规则刷新。`" />

    <el-card shadow="never" class="stage-card">
      <template #header>
        <div class="card-head"><h3>生命周期分布</h3><span>共 {{ stageTotal }} 人</span></div>
      </template>
      <div class="stage-bar">
        <div v-for="s in overview?.stages || []" :key="s.stage" class="stage-seg"
             :style="{ flexGrow: s.count, background: STAGE_COLORS[s.stage] || '#c9d4e3' }"
             :title="`${s.label} ${s.count} 人`">
          <span v-if="s.count">{{ s.count }}</span>
        </div>
      </div>
      <div class="stage-legend">
        <span v-for="s in overview?.stages || []" :key="'l' + s.stage">
          <i :style="{ background: STAGE_COLORS[s.stage] || '#c9d4e3' }" />{{ s.label }} {{ s.count }}
        </span>
      </div>
    </el-card>

    <el-card shadow="never" class="list-card">
      <div class="filters">
        <el-select v-model="filters.stage" style="width: 140px" aria-label="阶段">
          <el-option v-for="o in stageOptions" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-select v-model="filters.tag" style="width: 160px" aria-label="标签">
          <el-option v-for="o in tagOptions" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-input-number v-model="filters.minScore" :min="0" :max="100" :controls="false"
                         placeholder="最低分" style="width: 110px" aria-label="最低综合分" />
        <el-input-number v-model="filters.inactiveDays" :min="0" :max="365" :controls="false"
                         placeholder="未到店天数" style="width: 130px" aria-label="未到店天数" />
        <el-button type="primary" :icon="Search" @click="page = 1; loadList()">筛选</el-button>
        <el-button @click="reset">重置</el-button>
        <el-button type="success" plain @click="createCampaignForAudience">用这批人做活动</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" style="width: 100%" empty-text="暂无符合条件的会员">
        <el-table-column label="会员" min-width="150">
          <template #default="{ row }">
            <div class="member-cell"><strong>{{ row.memberName || '未填姓名' }}</strong><span>{{ row.memberNo }}</span></div>
          </template>
        </el-table-column>
        <el-table-column label="生命周期" width="110">
          <template #default="{ row }">
            <el-tag :type="STAGE_TAG_TYPE[row.stage] as any" effect="plain" size="small">{{ row.stageLabel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="综合分" width="90" sortable :sort-by="'compositeScore'">
          <template #default="{ row }"><strong>{{ row.compositeScore }}</strong></template>
        </el-table-column>
        <el-table-column label="流失风险" width="100">
          <template #default="{ row }">
            <span :class="['risk-dot', row.churnRisk >= 70 ? 'high' : row.churnRisk >= 50 ? 'mid' : 'low']" />
            {{ row.churnRisk }}
          </template>
        </el-table-column>
        <el-table-column label="未到店" width="90">
          <template #default="{ row }">{{ row.daysSinceLastVisit == null ? '—' : row.daysSinceLastVisit + ' 天' }}</template>
        </el-table-column>
        <el-table-column label="累计实付" width="120">
          <template #default="{ row }">{{ money(row.netPaidCents) }}</template>
        </el-table-column>
        <el-table-column label="数据时间" width="140">
          <template #default="{ row }">
            <el-tag :type="row.fresh ? 'success' : 'warning'" size="small" effect="plain">
              {{ row.fresh ? '最新' : '待重算' }}
            </el-tag>
            <small class="computed-at">{{ row.computedAt?.replace('T', ' ').slice(0, 16) }}</small>
          </template>
        </el-table-column>
        <el-table-column label="标签" min-width="200">
          <template #default="{ row }">
            <el-tag v-for="t in row.tags" :key="t.code" size="small" effect="light" class="tag">{{ t.label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :icon="User" @click="openDetail(row)">画像</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination background layout="prev, pager, next, total" :total="total"
                       :page-size="size" v-model:current-page="page" @current-change="loadList" />
      </div>
    </el-card>

    <el-drawer v-model="drawer" size="640px" title="会员画像">
      <PersonaDetail :member-id="detailMemberId" />
    </el-drawer>
  </div>
</template>

<style scoped>
.persona-page { display: flex; flex-direction: column; gap: 16px; }
.metric-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 16px; }
.metric-grid article { padding: 18px; background: #fff; border: 1px solid #e8edf5; border-radius: 16px; box-shadow: 0 5px 20px rgba(30, 44, 70, .04); }
.metric-grid article span { color: #7f8a9f; font-size: 13px; }
.metric-grid article strong { display: block; margin: 6px 0 4px; color: #172033; font-size: 28px; }
.metric-grid article small { color: #9aa3b2; font-size: 12px; }
.metric-grid article.risk strong { color: #d9534f; }
.computed-at { display: block; margin-top: 2px; color: #9aa3b2; font-size: 11px; }
.metric-grid article.attention strong { color: #e0932f; }
.card-head { display: flex; align-items: center; justify-content: space-between; }
.card-head h3 { color: #202a3d; font-size: 15px; }
.card-head span { color: #8b97a8; font-size: 12px; }
.stage-bar { display: flex; height: 26px; border-radius: 8px; overflow: hidden; gap: 2px; }
.stage-seg { min-width: 4px; display: grid; place-items: center; color: #fff; font-size: 11px; font-weight: 700; }
.stage-legend { display: flex; flex-wrap: wrap; gap: 14px; margin-top: 12px; color: #5b667a; font-size: 12px; }
.stage-legend i { display: inline-block; width: 8px; height: 8px; border-radius: 50%; margin-right: 5px; }
.filters { display: flex; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.member-cell { display: flex; flex-direction: column; }
.member-cell span { color: #9aa3b2; font-size: 12px; }
.risk-dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; margin-right: 5px; }
.risk-dot.high { background: #d9534f; }
.risk-dot.mid { background: #f0a13b; }
.risk-dot.low { background: #20ad7d; }
.tag { margin: 2px 4px 2px 0; }
.pager { display: flex; justify-content: flex-end; margin-top: 14px; }
@media (max-width: 1100px) {
  .metric-grid { grid-template-columns: repeat(2, 1fr); }
}
</style>
