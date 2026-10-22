<script setup lang="ts">
import { ref, watch } from 'vue'
import PersonaRadar from '@/components/PersonaRadar.vue'
import { getPersona, type PersonaView } from '@/api/modules/persona'

/**
 * 会员画像详情：雷达图 + 标签 + 关键事实 + 逐维度依据 + 建议动作。
 * 画像中心与会员档案共用同一份展示，避免两处口径不一致。
 */
const props = defineProps<{ memberId: number | null }>()

const loading = ref(false)
const detail = ref<PersonaView | null>(null)
const failed = ref(false)

const money = (cents: number) => '¥' + (cents / 100).toFixed(2)

async function load(id: number | null) {
  if (!id) {
    detail.value = null
    return
  }
  loading.value = true
  failed.value = false
  try {
    detail.value = await getPersona(id)
  } catch {
    detail.value = null
    failed.value = true
  } finally {
    loading.value = false
  }
}

watch(() => props.memberId, load, { immediate: true })
</script>

<template>
  <div v-loading="loading" class="persona-detail">
    <el-empty v-if="failed" description="暂时读不到这位会员的画像" />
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

      <PersonaRadar :value="detail.valueScore" :active="detail.activeScore" :sticky="detail.stickyScore"
                    :fulfillment="detail.fulfillmentScore" :risk="detail.churnRisk" />

      <div class="tag-cloud">
        <el-tag v-for="t in detail.tags" :key="t.code" size="small" effect="light">{{ t.label }}</el-tag>
        <span v-if="!detail.tags.length" class="muted">暂无标签</span>
      </div>

      <div class="facts">
        <div><span>累计实付</span><strong>{{ money(detail.netPaidCents) }}</strong></div>
        <div><span>近 30 天到店</span><strong>{{ detail.visitCount30d }} 次</strong></div>
        <div><span>距上次到店</span><strong>{{ detail.daysSinceLastVisit == null ? '从未' : detail.daysSinceLastVisit + ' 天' }}</strong></div>
        <div><span>出勤率</span><strong>{{ detail.attendanceRate == null ? '—' : detail.attendanceRate + '%' }}</strong></div>
        <div><span>流失风险</span><strong>{{ detail.churnRisk }} 分</strong></div>
        <div><span>权益到期</span><strong>{{ detail.nextExpiryDate || '—' }}</strong></div>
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
</style>
