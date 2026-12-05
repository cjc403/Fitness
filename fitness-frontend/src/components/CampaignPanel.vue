<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { listCouponTemplates, type CouponTemplate } from '@/api/modules/coupon'
import {
  activateCampaign, cancelCampaign, createCampaign, endCampaign, getCampaign, issueCampaign,
  listCampaignIssues, listCampaigns, previewAudience, reconfirmCampaign, updateCampaign,
  type AudiencePreview, type AudienceRule, type CampaignView, type IssueRow
} from '@/api/modules/campaign'

/**
 * 营销活动面板：列表 + 新建 + 发放 + 发放名单。
 *
 * 独立页面（/campaigns）和「会籍与商业 → 营销活动」标签页共用这一份，
 * 不复制两套逻辑——否则改一处、坏一处，迟早对不上账。
 */
defineProps<{ compact?: boolean }>()

const loading = ref(false)
const rows = ref<CampaignView[]>([])
const templates = ref<CouponTemplate[]>([])

const dialog = ref(false)
const saving = ref(false)
const preview = ref<AudiencePreview | null>(null)
const previewing = ref(false)
/** 编辑草稿时记录活动 ID 与版本，用于乐观锁。 */
const editingId = ref<number | null>(null)
const editingVersion = ref<number | null>(null)

const form = ref({
  name: '',
  type: 'HOLIDAY',
  range: [] as string[],
  couponTemplateId: null as number | null,
  audience: { stage: '', tag: '', minScore: null, minRisk: null, inactiveDays: null } as {
    stage: string; tag: string; minScore: number | null; minRisk: number | null; inactiveDays: number | null
  }
})

const TYPES = [
  { value: 'HOLIDAY', label: '节假日' },
  { value: 'ANNIVERSARY', label: '周年庆' },
  { value: 'REFERRAL', label: '转介绍' },
  { value: 'CLEARANCE', label: '清库存' },
  { value: 'CUSTOM', label: '自定义' }
]
const STAGES = [
  { value: '', label: '不限阶段' }, { value: 'STABLE', label: '稳定期' },
  { value: 'GROWING', label: '成长期' }, { value: 'NEW', label: '新客' },
  { value: 'DECLINING', label: '衰退期' }, { value: 'AT_RISK', label: '流失预警' },
  { value: 'CHURNED', label: '已流失' }
]
const TAGS = [
  { value: '', label: '不限标签' }, { value: 'HIGH_VALUE', label: '高价值' },
  { value: 'HIGH_VALUE_SILENT', label: '高价值沉默' }, { value: 'EXPIRING', label: '权益将到期' },
  { value: 'NO_SHOW_RISK', label: '爽约偏高' }
]
const STATUS_TYPE: Record<string, string> = { DRAFT: 'info', ACTIVE: 'success', ENDED: 'warning', CANCELLED: 'danger' }

const money = (cents: number) => '¥' + (cents / 100).toFixed(2)
const rule = computed<AudienceRule>(() => ({
  stage: form.value.audience.stage || null,
  tag: form.value.audience.tag || null,
  minScore: form.value.audience.minScore,
  minRisk: form.value.audience.minRisk,
  inactiveDays: form.value.audience.inactiveDays
}))

async function load() {
  loading.value = true
  try {
    rows.value = await listCampaigns()
  } catch {
    rows.value = []
  } finally {
    loading.value = false
  }
}

async function loadTemplates() {
  try {
    // 拦截器返回的是信封，券模板数组在 .data 里
    const res = await listCouponTemplates() as unknown as { data?: CouponTemplate[] }
    templates.value = Array.isArray(res?.data) ? res.data : []
  } catch {
    templates.value = []
  }
}

function openCreate() {
  form.value = {
    name: '', type: 'HOLIDAY', range: [], couponTemplateId: null,
    audience: { stage: '', tag: '', minScore: null, minRisk: null, inactiveDays: null }
  }
  editingId.value = null
  editingVersion.value = null
  preview.value = null
  dialog.value = true
}

/** 编辑草稿：成员数量、优惠券和时间都可以改；已开始的活动不提供此入口。 */
function openEdit(row: CampaignView) {
  if (row.status !== 'DRAFT') {
    ElMessage.warning('只有草稿可以编辑；已开始的活动请先结束')
    return
  }
  editingId.value = row.id
  editingVersion.value = row.version
  form.value = {
    name: row.name,
    type: row.type || 'CUSTOM',
    range: [row.startAt, row.endAt],
    couponTemplateId: row.couponTemplateId,
    audience: {
      stage: row.audience?.stage || '',
      tag: row.audience?.tag || '',
      minScore: row.audience?.minScore ?? null,
      minRisk: row.audience?.minRisk ?? null,
      inactiveDays: row.audience?.inactiveDays ?? null
    }
  }
  preview.value = null
  dialog.value = true
  doPreview()
}

/** 从会员画像页带着筛选条件跳过来：预填人群并直接预览命中人数。 */
async function importAudience(audience: AudienceRule) {
  openCreate()
  form.value.audience.stage = audience.stage || ''
  form.value.audience.tag = audience.tag || ''
  form.value.audience.minScore = audience.minScore ?? null
  form.value.audience.minRisk = audience.minRisk ?? null
  form.value.audience.inactiveDays = audience.inactiveDays ?? null
  await doPreview()
}

async function doPreview() {
  previewing.value = true
  try {
    preview.value = await previewAudience(rule.value)
  } catch {
    preview.value = null
    ElMessage.error('预览失败')
  } finally {
    previewing.value = false
  }
}

async function save() {
  if (!form.value.name.trim()) return ElMessage.warning('请填写活动名称')
  if (form.value.range.length !== 2) return ElMessage.warning('请选择活动起止时间')
  saving.value = true
  try {
    const body = {
      name: form.value.name.trim(),
      type: form.value.type,
      startAt: form.value.range[0],
      endAt: form.value.range[1],
      audience: rule.value,
      couponTemplateId: form.value.couponTemplateId,
      version: editingVersion.value
    }
    if (editingId.value) {
      await updateCampaign(editingId.value, body)
      ElMessage.success('草稿已更新')
    } else {
      await createCampaign(body)
      ElMessage.success('活动已创建（草稿）')
    }
    dialog.value = false
    editingId.value = null
    editingVersion.value = null
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || (editingId.value ? '更新失败' : '创建失败'))
  } finally {
    saving.value = false
  }
}

async function activate(row: CampaignView) {
  try {
    await activateCampaign(row.id)
    ElMessage.success('活动已开始')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '开启失败')
  }
}

async function issue(row: CampaignView) {
  try {
    await ElMessageBox.confirm(
      `将按当前人群向「${row.name}」的会员发放优惠券，已发过的人不会重复发放。确认继续？`,
      '发放确认', { type: 'warning', confirmButtonText: '确认发放' }
    )
  } catch {
    return
  }
  try {
    const res = await issueCampaign(row.id)
    ElMessage.success(res.message || `已发放 ${res.issued} 张`)
    await load()
  } catch (e: any) {
    // 名单自人工确认后发生变化（人数相同也可能换了人）时，必须重新确认再发放。
    if (String(e?.message || '').includes('人群自上次确认后已变化')) {
      try {
        await ElMessageBox.confirm(
          `${e.message}。是否按当前人群重新确认并发放？`,
          '人群已变化', { type: 'warning', confirmButtonText: '重新确认并发放' }
        )
      } catch {
        return
      }
      try {
        await reconfirmCampaign(row.id)
        const res = await issueCampaign(row.id)
        ElMessage.success(res.message || `已发放 ${res.issued} 张`)
        await load()
      } catch (retryError: any) {
        ElMessage.error(retryError?.message || '重新确认后发放失败')
      }
      return
    }
    ElMessage.error(e?.message || '发放失败')
  }
}

/** 进行中活动也可主动重新确认一次人群，之后按新名单发放。 */
async function reconfirm(row: CampaignView) {
  try {
    await ElMessageBox.confirm(
      `将重新统计「${row.name}」的当前人群并覆盖上次确认的名单。已发过券的会员不会重复发放。`,
      '重新确认人群', { type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await reconfirmCampaign(row.id)
    ElMessage.success('人群已重新确认')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '重新确认失败')
  }
}

/** 取消未开始的草稿；记录保留，不物理删除。 */
async function cancelDraft(row: CampaignView) {
  try {
    await ElMessageBox.confirm(
      `确定取消草稿「${row.name}」？取消后保留记录，但不能再开始或发放。`,
      '取消草稿', { type: 'warning', confirmButtonText: '确认取消' }
    )
  } catch {
    return
  }
  try {
    await cancelCampaign(row.id)
    ElMessage.success('草稿已取消')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '取消失败')
  }
}

async function finish(row: CampaignView) {
  try {
    await endCampaign(row.id)
    ElMessage.success('活动已结束')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '操作失败')
  }
}

/* ==================== 活动详情（所有状态都能看） ====================
 * 以前只有「草稿」有编辑入口，进行中/已结束的活动整行只有发放类按钮，
 * 店长根本看不到这个活动配了什么券、圈的是谁——复盘时无从对账。
 * 现在每行都有「查看」：配置 + 效果 + 发放名单，一个抽屉里看全。
 */
const detailDrawer = ref(false)
const detailTab = ref<'profile' | 'issues'>('profile')
const detailLoading = ref(false)
const detail = ref<CampaignView | null>(null)
const issuesLoading = ref(false)
const issuesRows = ref<IssueRow[]>([])
/** 名单按活动缓存，切标签页不用重复请求；换了活动才重新拉。 */
const issuesLoadedFor = ref<number | null>(null)

const templatesById = computed(() => {
  const map = new Map<number, CouponTemplate>()
  for (const t of templates.value) map.set(t.id, t)
  return map
})

/** 活动绑的券模板（可能不在当前可见范围，取不到就返回 null） */
const detailCoupon = computed<CouponTemplate | null>(() => {
  const id = detail.value?.couponTemplateId
  if (id == null) return null
  return templatesById.value.get(id) ?? null
})

function labelOf(options: { value: string; label: string }[], value: string) {
  return options.find(o => o.value === value)?.label || value
}

/** 券值的一句话描述：满减 / 折扣。 */
function couponDesc(t: CouponTemplate) {
  if (t.couponType === 'DISCOUNT') {
    const zhe = Math.round((t.discountRate ?? 1) * 100) / 10
    return `${Number.isInteger(zhe) ? zhe : zhe.toFixed(1)} 折`
  }
  return t.thresholdCents > 0
    ? `满 ${money(t.thresholdCents)} 减 ${money(t.discountCents)}`
    : `无门槛减 ${money(t.discountCents)}`
}

/** 绑的哪张券：下拉里取名字，取不到也要说清楚，别显示成空白。 */
function couponText(id: number | null) {
  if (id == null) return '未绑定优惠券'
  const t = templatesById.value.get(id)
  if (!t) return `券模板 #${id}（不在当前可见范围或已停用）`
  return `${t.name}（${couponDesc(t)}）`
}

/** 人群条件翻成人话，和新建时的表单一一对应。 */
function audienceText(rule?: AudienceRule | null) {
  const parts: string[] = []
  if (rule?.stage) parts.push(`生命周期 = ${labelOf(STAGES, rule.stage)}`)
  if (rule?.tag) parts.push(`标签 = ${labelOf(TAGS, rule.tag)}`)
  if (rule?.minScore != null) parts.push(`综合分 ≥ ${rule.minScore}`)
  if (rule?.minRisk != null) parts.push(`流失风险 ≥ ${rule.minRisk}`)
  if (rule?.inactiveDays != null) parts.push(`未到店 ≥ ${rule.inactiveDays} 天`)
  return parts.length ? parts.join(' 且 ') : '未设置条件（本店全部已建画像会员）'
}

const timeText = (v?: string | null) => (v ? v.replace('T', ' ').slice(0, 16) : '—')

async function openDetail(row: CampaignView, tab: 'profile' | 'issues' = 'profile') {
  detail.value = row           // 先用列表数据渲染，避免抽屉空白
  detailTab.value = tab
  issuesRows.value = []
  issuesLoadedFor.value = null
  detailDrawer.value = true
  detailLoading.value = true
  if (!templates.value.length) await loadTemplates()
  try {
    detail.value = await getCampaign(row.id)   // 拿最新状态（别人刚发过券也能看到）
  } catch {
    detail.value = row                          // 详情失败就退回列表数据，不留白屏
  } finally {
    detailLoading.value = false
  }
  // 重置过 issuesLoadedFor，这里 ensureIssues 会真的去拉
  if (tab === 'issues') ensureIssues()
}

async function loadIssues(id: number) {
  issuesLoading.value = true
  try {
    issuesRows.value = await listCampaignIssues(id)
    issuesLoadedFor.value = id
  } catch {
    issuesRows.value = []
    ElMessage.error('读取发放名单失败')
  } finally {
    issuesLoading.value = false
  }
}

/** 切到名单页才拉；同一活动已经拉过就不重复请求。 */
function ensureIssues() {
  const current = detail.value
  if (!current) return
  if (issuesLoadedFor.value === current.id) return
  loadIssues(current.id)
}

function onTabChange(name: string | number) {
  if (name === 'issues') ensureIssues()
}

/** 详情里点「编辑草稿」：关掉抽屉再进编辑弹窗，避免两层遮罩叠着。 */
function editFromDetail() {
  const current = detail.value
  if (!current) return
  detailDrawer.value = false
  openEdit(current)
}

onMounted(() => {
  load()
  loadTemplates()
})

defineExpose({ openCreate, refresh: load, importAudience })
</script>

<template>
  <div class="campaign-panel" :class="{ compact }">
    <div class="panel-bar">
      <span class="hint">用画像圈人 → 预览命中 → 绑券发放；重复发放会被唯一约束挡下，不会重复送券。</span>
      <div>
        <el-button :loading="loading" @click="load"><el-icon><Refresh /></el-icon> 刷新</el-button>
        <el-button type="primary" @click="openCreate">新建活动</el-button>
      </div>
    </div>

    <el-table v-loading="loading" :data="rows" style="width: 100%" empty-text="还没有活动，点右上角新建">
      <el-table-column label="活动" min-width="180">
        <template #default="{ row }">
          <div class="cell"><strong>{{ row.name }}</strong><span>{{ row.typeLabel }} · {{ row.startAt?.slice(0, 10) }} ~ {{ row.endAt?.slice(0, 10) }}</span></div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="STATUS_TYPE[row.status] as any" effect="plain" size="small">{{ row.statusLabel }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="人群" width="90">
        <template #default="{ row }">{{ row.audienceCount }} 人</template>
      </el-table-column>
      <el-table-column label="已发" width="110">
        <template #default="{ row }">
          {{ row.issuedCount }}
          <small v-if="row.unattributedIssued" class="unattributed">
            历史未归因 {{ row.unattributedIssued }}
          </small>
        </template>
      </el-table-column>
      <el-table-column label="已用" width="80">
        <template #default="{ row }">{{ row.usedCount }}</template>
      </el-table-column>
      <el-table-column label="带来净收" width="120">
        <template #default="{ row }">{{ money(row.revenueCents) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="380" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row)">查看</el-button>
          <el-button v-if="row.status === 'DRAFT'" link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button v-if="row.status === 'DRAFT'" link type="primary" @click="activate(row)">开始活动</el-button>
          <el-button v-if="row.status === 'DRAFT'" link type="danger" @click="cancelDraft(row)">取消</el-button>
          <el-button v-if="row.status === 'ACTIVE'" link type="primary" @click="issue(row)">发放</el-button>
          <el-button v-if="row.status === 'ACTIVE'" link @click="reconfirm(row)">重新确认人群</el-button>
          <el-button v-if="row.status === 'ACTIVE'" link type="warning" @click="finish(row)">结束</el-button>
          <el-button link @click="openDetail(row, 'issues')">发放名单</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialog" :title="editingId ? '编辑活动草稿' : '新建活动'" width="640px" append-to-body>
      <el-form label-width="96px">
        <el-form-item label="活动名称" required>
          <el-input v-model="form.name" maxlength="40" placeholder="例如：国庆会员回馈" />
        </el-form-item>
        <el-form-item label="活动类型">
          <el-select v-model="form.type" style="width: 200px">
            <el-option v-for="t in TYPES" :key="t.value" :label="t.label" :value="t.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="活动时间" required>
          <el-date-picker v-model="form.range" type="datetimerange" value-format="YYYY-MM-DDTHH:mm:ss"
                          start-placeholder="开始" end-placeholder="结束" style="width: 100%" />
        </el-form-item>
        <el-form-item label="优惠券">
          <el-select v-model="form.couponTemplateId" clearable placeholder="选择要发放的券模板" style="width: 100%">
            <el-option v-for="t in templates" :key="t.id" :label="`${t.name}（${t.couponType}）`" :value="t.id" />
          </el-select>
        </el-form-item>

        <el-divider content-position="left">人群条件（来自会员画像）</el-divider>
        <el-form-item label="生命周期">
          <el-select v-model="form.audience.stage" style="width: 180px">
            <el-option v-for="s in STAGES" :key="s.value" :label="s.label" :value="s.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="标签">
          <el-select v-model="form.audience.tag" style="width: 180px">
            <el-option v-for="t in TAGS" :key="t.value" :label="t.label" :value="t.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="综合分≥">
          <el-input-number v-model="form.audience.minScore" :min="0" :max="100" :controls="false" style="width: 120px" />
        </el-form-item>
        <el-form-item label="未到店≥">
          <el-input-number v-model="form.audience.inactiveDays" :min="0" :max="365" :controls="false" style="width: 120px" />
          <span class="unit">天</span>
        </el-form-item>

        <el-form-item label="人群预览">
          <el-button :loading="previewing" @click="doPreview">预览命中人群</el-button>
        </el-form-item>
        <el-alert v-if="preview" :closable="false" type="info" show-icon>
          <template #title>命中 <strong>{{ preview.matched }}</strong> 人 · {{ preview.explanation }}</template>
          <div class="preview-list">
            <span v-for="m in preview.sample.slice(0, 8)" :key="m.memberId">
              {{ m.memberName }}（{{ m.stageLabel }} · {{ m.compositeScore }} 分）
            </span>
          </div>
        </el-alert>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存为草稿</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="detailDrawer" :title="detail ? `${detail.name} · 活动详情` : '活动详情'"
               size="680px" append-to-body>
      <div v-loading="detailLoading" class="detail-body">
        <template v-if="detail">
          <el-tabs v-model="detailTab" @tab-change="onTabChange">
            <el-tab-pane label="活动配置" name="profile">
              <el-descriptions :column="1" border size="small">
                <el-descriptions-item label="状态">
                  <el-tag :type="STATUS_TYPE[detail.status] as any" effect="plain" size="small">
                    {{ detail.statusLabel }}
                  </el-tag>
                </el-descriptions-item>
                <el-descriptions-item label="活动类型">{{ detail.typeLabel }}</el-descriptions-item>
                <el-descriptions-item label="活动时间">
                  {{ timeText(detail.startAt) }} ~ {{ timeText(detail.endAt) }}
                </el-descriptions-item>
                <el-descriptions-item label="优惠券">{{ couponText(detail.couponTemplateId) }}</el-descriptions-item>
                <el-descriptions-item v-if="detailCoupon" label="券有效期">
                  {{ detailCoupon.validFrom?.slice(0, 10) }} ~ {{ detailCoupon.validUntil?.slice(0, 10) }}
                </el-descriptions-item>
                <el-descriptions-item label="人群条件">{{ audienceText(detail.audience) }}</el-descriptions-item>
                <el-descriptions-item label="确认人数">{{ detail.audienceCount }} 人</el-descriptions-item>
                <el-descriptions-item label="创建时间">{{ timeText(detail.createdAt) }}</el-descriptions-item>
              </el-descriptions>

              <div class="stat-row">
                <div class="stat"><span>已发</span><strong>{{ detail.issuedCount }}</strong></div>
                <div class="stat"><span>已核销</span><strong>{{ detail.usedCount }}</strong></div>
                <div class="stat"><span>带来净收</span><strong>{{ money(detail.revenueCents) }}</strong></div>
              </div>

              <el-alert v-if="detail.unattributedIssued" type="warning" :closable="false" show-icon
                        :title="`已发数量包含 ${detail.unattributedIssued} 条历史发放记录；对应券的来源尚未核实，未计入本活动的核销与净收`" />

              <div class="detail-actions">
                <el-button @click="detailTab = 'issues'">看发放名单</el-button>
                <el-button v-if="detail.status === 'DRAFT'" type="primary" @click="editFromDetail">编辑草稿</el-button>
              </div>
            </el-tab-pane>

            <el-tab-pane label="发放名单" name="issues">
              <div v-loading="issuesLoading">
                <el-alert v-if="!issuesLoading && !issuesRows.length" type="info" :closable="false"
                          title="还没有发放记录。活动开始后点「发放」才会生成名单。" />
                <template v-else>
                  <div class="issues-summary">
                    <span>共 {{ issuesRows.length }} 人</span>
                    <span>已核销 {{ issuesRows.filter(r => r.couponStatus === 'USED').length }} 人</span>
                    <span>未使用 {{ issuesRows.filter(r => r.couponStatus === 'UNUSED').length }} 人</span>
                  </div>
                  <el-table :data="issuesRows" style="width: 100%" max-height="540">
                    <el-table-column label="会员" min-width="150">
                      <template #default="{ row }">
                        <div class="cell"><strong>{{ row.memberName || '未填姓名' }}</strong><span>{{ row.memberNo }}</span></div>
                      </template>
                    </el-table-column>
                    <el-table-column label="券状态" width="100">
                      <template #default="{ row }">
                        <el-tag size="small" :type="row.couponStatus === 'USED' ? 'success' : 'info'" effect="plain">
                          {{ row.couponStatusLabel }}
                        </el-tag>
                      </template>
                    </el-table-column>
                    <el-table-column label="核销时间" min-width="160">
                      <template #default="{ row }">{{ row.usedAt ? row.usedAt.replace('T', ' ').slice(0, 16) : '—' }}</template>
                    </el-table-column>
                  </el-table>
                </template>
              </div>
            </el-tab-pane>
          </el-tabs>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.campaign-panel { display: flex; flex-direction: column; gap: 12px; }
.panel-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.panel-bar .hint { color: #7b8798; font-size: 12px; }
.compact .panel-bar .hint { display: none; }
.cell { display: flex; flex-direction: column; }
.cell span { color: #9aa3b2; font-size: 12px; }
.unattributed { display: block; margin-top: 2px; color: #b26a00; font-size: 11px; }
.unit { margin-left: 6px; color: #8b97a8; font-size: 12px; }
.preview-list { margin-top: 8px; display: flex; flex-wrap: wrap; gap: 8px; color: #5b667a; font-size: 12px; }
.detail-body { padding: 0 4px; }
.stat-row { display: flex; gap: 12px; margin: 16px 0 12px; }
.stat-row .stat {
  flex: 1; display: flex; flex-direction: column; gap: 4px;
  padding: 12px 14px; border-radius: 10px;
  background: linear-gradient(135deg, rgba(99, 132, 255, 0.08), rgba(99, 132, 255, 0.02));
  border: 1px solid rgba(99, 132, 255, 0.14);
}
.stat-row .stat span { color: #7b8798; font-size: 12px; }
.stat-row .stat strong { color: #1f2d3d; font-size: 20px; font-weight: 600; }
.detail-actions { margin-top: 16px; display: flex; gap: 8px; }
.issues-summary { display: flex; gap: 16px; margin-bottom: 12px; color: var(--wb-ink-2); font-size: 13px; }
</style>
