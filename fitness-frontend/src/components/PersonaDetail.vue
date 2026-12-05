<script setup lang="ts">
import { ref, watch } from 'vue'
import PersonaRadar from '@/components/PersonaRadar.vue'
import { getPersona, type PersonaView } from '@/api/modules/persona'

/**
 * 会员画像详情：雷达图 + 标签 + 关键事实 + 逐维度依据 + 建议动作。
 * 画像中心与会员档案共用同一份展示，避免两处口径不一致。
 */
const props = defineProps<{ memberId: number | null }>()

/**
 * 单次读取的超时上限。
 * 不设上限的话，请求一旦卡在无响应的连接上（比如后端正好在重启），
 * 抽屉就会一直转圈：既看不到内容，也不知道到底怎么了。
 */
const LOAD_TIMEOUT_MS = 12000

const loading = ref(false)
const detail = ref<PersonaView | null>(null)
const failed = ref(false)
/** 递增序号：连续点开多个人时，只认最后一次请求的结果。 */
let seq = 0

const money = (cents: number) => '¥' + (cents / 100).toFixed(2)

async function load(id: number | null) {
  const mine = ++seq
  if (!id) {
    loading.value = false
    detail.value = null
    failed.value = false
    return
  }
  loading.value = true
  failed.value = false
  let settled = false
  const timer = setTimeout(() => {
    if (settled || mine !== seq) return
    settled = true
    loading.value = false
    failed.value = true
  }, LOAD_TIMEOUT_MS)
  try {
    const value = await getPersona(id)
    if (!settled && mine === seq) {
      detail.value = value
      failed.value = false
    }
  } catch {
    if (!settled && mine === seq) {
      detail.value = null
      failed.value = true
    }
  } finally {
    settled = true
    clearTimeout(timer)
    if (mine === seq) loading.value = false
  }
}

watch(() => props.memberId, load, { immediate: true })
</script>

<template>
  <div v-loading="loading" class="persona-detail">
    <el-empty v-if="failed" description="没能读到这位会员的画像" :image-size="84">
      <p class="hint">可能是网络中断，或后端刚好在重启。重试一次通常就好了。</p>
      <el-button type="primary" @click="load(props.memberId)">重试</el-button>
    </el-empty>
    <template v-else-if="detail">
      <div class="head">
        <div>
          <h2>{{ detail.memberName || '未填姓名' }}</h2>
          <p>{{ detail.memberNo }} · 在训 {{ detail.tenureDays }} 天 · 有效权益 {{ detail.activeEntitlements }} 项</p>
        </div>
        <div class="score-badge">
          <strong>{{ detail.compositeScore }}</strong>
          <span>{{ detail.stageLabel }}</span>
        </div>
      </div>

      <el-alert v-if="!detail.fresh" type="warning" :closable="false" class="fresh-alert"
                :title="`当前展示的是旧画像：${detail.staleReason || '需要重算'}`">
        <template #default>
          <p class="hint">计算时间 {{ detail.computedAt?.replace('T', ' ').slice(0, 16) || '未知' }}，
            算法版本 {{ detail.algorithmVersion }}。下一次打开或点击「重建画像」会重新计算。</p>
          <p v-if="detail.lastRefreshError" class="hint">上次重算失败：{{ detail.lastRefreshError }}</p>
        </template>
      </el-alert>

      <PersonaRadar :value="detail.valueScore" :active="detail.activeScore" :sticky="detail.stickyScore"
                    :fulfillment="detail.fulfillmentScore" :risk="detail.churnRisk" />

      <div class="tag-cloud">
        <el-tag v-for="t in detail.tags" :key="t.code" size="small" effect="light">{{ t.label }}</el-tag>
        <span v-if="!detail.tags.length" class="muted">暂无标签</span>
      </div>

      <div class="facts">
        <div><span>累计实付</span><strong>{{ money(detail.netPaidCents) }}</strong></div>
        <div><span>近 30 天到店</span><strong>{{ detail.visitCount30d }} 天</strong></div>
        <div><span>距上次到店</span><strong>{{ detail.daysSinceLastVisit == null ? '从未' : detail.daysSinceLastVisit + ' 天' }}</strong></div>
        <div><span>出勤率</span><strong>{{ detail.attendanceRate == null ? '—' : detail.attendanceRate + '%' }}</strong></div>
        <div><span>流失风险</span><strong>{{ detail.churnRisk }} 分</strong></div>
        <div><span>权益到期</span><strong>{{ detail.nextExpiryDate || '—' }}</strong></div>
        <div><span>计算时间</span><strong>{{ detail.computedAt?.replace('T', ' ').slice(0, 16) || '—' }}</strong></div>
        <div><span>算法版本</span><strong>{{ detail.algorithmVersion }}</strong></div>
        <div><span>数据状态</span><strong>{{ detail.fresh ? '最新' : '已过期' }}</strong></div>
      </div>

      <h3 class="section-title">分数是怎么来的</h3>
      <div v-for="r in detail.reasons" :key="r.dimension" class="reason">
        <div class="reason-head">
          <span>{{ r.title }}</span>
          <div class="reason-bar"><i :style="{ width: r.score + '%' }" /></div>
          <strong>{{ r.score }}</strong>
        </div>
        <ul>
          <li v-for="(line, i) in r.reasons" :key="i">{{ line }}</li>
        </ul>
      </div>

      <h3 class="section-title">建议动作</h3>
      <ul class="suggestions">
        <li v-for="(s, i) in detail.suggestions" :key="i">{{ s }}</li>
      </ul>
    </template>
  </div>
</template>

<style scoped>
.persona-detail { min-height: 160px; padding: 0 6px 24px; }
.head { display: flex; align-items: flex-start; justify-content: space-between; margin-bottom: 8px; }
.head h2 { color: var(--wb-ink); font-size: 22px; }
.head p { margin-top: 6px; color: var(--wb-ink-3); font-size: 12px; }
.score-badge { text-align: right; }
.score-badge strong { display: block; color: #2768ff; font-size: 34px; line-height: 1; }
.score-badge span { color: var(--wb-ink-3); font-size: 12px; }
.tag-cloud { display: flex; flex-wrap: wrap; gap: 6px; margin: 10px 0 4px; }
.muted { color: var(--wb-ink-3); font-size: 12px; }
.facts { display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px; margin: 16px 0; }
.facts div { padding: 12px; background: #f7f9fc; border-radius: 12px; }
.facts span { display: block; color: var(--wb-ink-3); font-size: 12px; }
.facts strong { color: var(--wb-ink); font-size: 15px; }
.section-title { margin: 18px 0 10px; color: var(--wb-ink); font-size: 14px; }
.reason { margin-bottom: 12px; }
.reason-head { display: flex; align-items: center; gap: 10px; }
.reason-head span { width: 40px; color: var(--wb-ink-2); font-size: 12px; }
.reason-bar { flex: 1; height: 6px; background: #eef3fa; border-radius: 4px; overflow: hidden; }
.reason-bar i { display: block; height: 100%; background: linear-gradient(90deg, #6aa8ff, #2768ff); }
.reason-head strong { width: 30px; text-align: right; color: var(--wb-ink); font-size: 13px; }
.reason ul { margin: 6px 0 0 50px; padding: 0; color: var(--wb-ink-2); font-size: 12px; line-height: 1.7; }
.suggestions { margin: 0; padding-left: 18px; color: var(--wb-ink-2); font-size: 13px; line-height: 1.8; }
.hint { margin: -6px 0 12px; color: var(--wb-ink-3); font-size: 12px; }
.fresh-alert { margin: 10px 0 4px; }
.fresh-alert .hint { margin: 4px 0 0; }
</style>
