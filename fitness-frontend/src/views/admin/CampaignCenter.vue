<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'
import WorkspaceHero from '@/components/WorkspaceHero.vue'
import CampaignPanel from '@/components/CampaignPanel.vue'
import type { AudienceRule } from '@/api/modules/campaign'

/**
 * 营销活动（独立页面）。
 *
 * 真正的列表/新建/发放都在 CampaignPanel 里，「会籍与商业 → 营销活动」标签页复用的也是它。
 * 这里只负责页面外壳和跨页跳转带来的筛选条件。
 */
const panel = ref<InstanceType<typeof CampaignPanel> | null>(null)
const route = useRoute()
const router = useRouter()

const refreshing = ref(false)
async function refresh() {
  refreshing.value = true
  try {
    await panel.value?.refresh()
  } finally {
    refreshing.value = false
  }
}

onMounted(() => {
  // 从会员画像页带着筛选条件跳过来：预填人群并直接预览，省掉重复筛选
  const q = route.query
  if (q.stage || q.tag || q.minScore || q.inactiveDays) {
    const audience: AudienceRule = {
      stage: (q.stage as string) || null,
      tag: (q.tag as string) || null,
      minScore: q.minScore ? Number(q.minScore) : null,
      minRisk: null,
      inactiveDays: q.inactiveDays ? Number(q.inactiveDays) : null
    }
    panel.value?.importAudience(audience)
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
        <el-button :loading="refreshing" @click="refresh"><el-icon><Refresh /></el-icon> 刷新</el-button>
        <el-button type="primary" @click="panel?.openCreate()">新建活动</el-button>
      </template>
      <template #footer>
        <div class="hero-footer"><span>发券前必须预览人群；重复发放会被唯一约束挡下，不会重复送券。</span></div>
      </template>
    </WorkspaceHero>

    <el-card shadow="never">
      <CampaignPanel ref="panel" compact />
    </el-card>
  </div>
</template>

<style scoped>
.campaign-page { display: flex; flex-direction: column; gap: 16px; }
</style>
