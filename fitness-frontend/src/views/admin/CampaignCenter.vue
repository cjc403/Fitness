<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import WorkspaceHero from '@/components/WorkspaceHero.vue'
import { listCouponTemplates, type CouponTemplate } from '@/api/modules/coupon'
import {
  activateCampaign, createCampaign, endCampaign, issueCampaign, listCampaignIssues, listCampaigns,
  previewAudience, type AudiencePreview, type AudienceRule, type CampaignView, type IssueRow
} from '@/api/modules/campaign'

const loading = ref(false)
const rows = ref<CampaignView[]>([])
const templates = ref<CouponTemplate[]>([])
const route = useRoute()
const router = useRouter()

const dialog = ref(false)
const saving = ref(false)
const preview = ref<AudiencePreview | null>(null)
const previewing = ref(false)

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
    templates.value = (await listCouponTemplates()) as unknown as CouponTemplate[]
  } catch {
    templates.value = []
  }
}

function openCreate() {
  form.value = {
    name: '', type: 'HOLIDAY', range: [], couponTemplateId: null,
    audience: { stage: '', tag: '', minScore: null, minRisk: null, inactiveDays: null }
  }
  preview.value = null
  dialog.value = true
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
    await createCampaign({
      name: form.value.name.trim(),
      type: form.value.type,
      startAt: form.value.range[0],
      endAt: form.value.range[1],
      audience: rule.value,
      couponTemplateId: form.value.couponTemplateId
    })
    ElMessage.success('活动已创建（草稿）')
    dialog.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '创建失败')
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
    ElMessage.error(e?.message || '发放失败')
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

/* 发放名单：回答"发给了谁、谁真的用了" */
const issuesDrawer = ref(false)
const issuesLoading = ref(false)
const issuesCampaign = ref<CampaignView | null>(null)
const issuesRows = ref<IssueRow[]>([])

async function openIssues(row: CampaignView) {
  issuesCampaign.value = row
  issuesDrawer.value = true
  issuesLoading.value = true
  try {
    issuesRows.value = await listCampaignIssues(row.id)
  } catch {
    issuesRows.value = []
    ElMessage.error('读取发放名单失败')
  } finally {
    issuesLoading.value = false
  }
}

onMounted(async () => {
  await Promise.all([load(), loadTemplates()])
  // 从会员画像页带条件跳过来：直接开新建窗口并预览，省掉重复筛选
  const q = route.query
  if (q.stage || q.tag || q.minScore || q.inactiveDays) {
    openCreate()
    form.value.audience.stage = (q.stage as string) || ''
    form.value.audience.tag = (q.tag as string) || ''
    form.value.audience.minScore = q.minScore ? Number(q.minScore) : null
    form.value.audience.inactiveDays = q.inactiveDays ? Number(q.inactiveDays) : null
    await doPreview()
    router.replace({ path: '/campaigns' })
  }
})
</script>

<template>
  <div class="campaign-page">
    <WorkspaceHero compact>
      <template #heading>
        <span>CAMPAIGNS</span>
        <h1>营销活动</h1>
        <p>用会员画像圈定人群，复用优惠券发券，再用真实核销数据复盘效果。</p>
      </template>
      <template #actions>
        <el-button :loading="loading" @click="load"><el-icon><Refresh /></el-icon> 刷新</el-button>
        <el-button type="primary" @click="openCreate">新建活动</el-button>
      </template>
      <template #footer>
        <div class="hero-footer"><span>发券前必须预览人群；重复发放会被唯一约束挡下，不会重复送券。</span></div>
      </template>
    </WorkspaceHero>

    <el-card shadow="never">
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
        <el-table-column label="已发" width="80">
          <template #default="{ row }">{{ row.issuedCount }}</template>
        </el-table-column>
        <el-table-column label="已用" width="80">
          <template #default="{ row }">{{ row.usedCount }}</template>
        </el-table-column>
        <el-table-column label="带来净收" width="120">
          <template #default="{ row }">{{ money(row.revenueCents) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="260" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.status === 'DRAFT'" link type="primary" @click="activate(row)">开始活动</el-button>
            <el-button v-if="row.status === 'ACTIVE'" link type="primary" @click="issue(row)">发放</el-button>
            <el-button v-if="row.status === 'ACTIVE'" link type="warning" @click="finish(row)">结束</el-button>
            <el-button link @click="openIssues(row)">发放名单</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="dialog" title="新建活动" width="640px">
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

    <el-drawer v-model="issuesDrawer" :title="`${issuesCampaign?.name || ''} · 发放名单`" size="620px">
      <div v-loading="issuesLoading" class="issues-body">
        <el-alert v-if="!issuesLoading && !issuesRows.length" type="info" :closable="false"
                  title="还没有发放记录。活动开始后点「发放」才会生成名单。" />
        <template v-else>
          <div class="issues-summary">
            <span>共 {{ issuesRows.length }} 人</span>
            <span>已核销 {{ issuesRows.filter(r => r.couponStatus === 'USED').length }} 人</span>
            <span>未使用 {{ issuesRows.filter(r => r.couponStatus === 'UNUSED').length }} 人</span>
          </div>
          <el-table :data="issuesRows" style="width: 100%" max-height="520">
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
    </el-drawer>
  </div>
</template>

<style scoped>
.campaign-page { display: flex; flex-direction: column; gap: 16px; }
.cell { display: flex; flex-direction: column; }
.cell span { color: #9aa3b2; font-size: 12px; }
.unit { margin-left: 6px; color: #8b97a8; font-size: 12px; }
.preview-list { margin-top: 8px; display: flex; flex-wrap: wrap; gap: 8px; color: #5b667a; font-size: 12px; }
.issues-body { padding: 0 4px; }
.issues-summary { display: flex; gap: 16px; margin-bottom: 12px; color: var(--wb-ink-2); font-size: 13px; }
</style>
