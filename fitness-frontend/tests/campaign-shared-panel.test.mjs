import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const read = p => readFileSync(new URL('../src/' + p, import.meta.url), 'utf8')

/**
 * 营销活动有两个入口（独立页面 /campaigns、会籍与商业 → 营销活动），
 * 但**只允许一份实现**。复制两份的代价是改一处、坏一处，最后两边数据对不上。
 * 这个用例守着「共用面板」这件事，防止以后又分叉。
 */
test('营销活动只有一个实现，两个入口共用 CampaignPanel', () => {
  const panel = read('components/CampaignPanel.vue')
  const page = read('views/admin/CampaignCenter.vue')
  const commercial = read('views/admin/CommercialCenter.vue')

  // 面板对外暴露入口，宿主页面靠它触发新建
  assert.match(panel, /defineExpose\(\{\s*openCreate/)
  assert.match(panel, /async function importAudience/, '画像页带条件跳转要靠它')

  // 独立页面：外壳 + 面板，不再自带表格
  assert.match(page, /<CampaignPanel/)
  assert.doesNotMatch(page, /<el-table/, '独立页面不该再自带一份活动表格')

  // 会籍与商业：导入同一个面板并挂成标签页
  assert.match(commercial, /import CampaignPanel from '@\/components\/CampaignPanel\.vue'/)
  assert.match(commercial, /label="营销活动"/)
  assert.match(commercial, /<CampaignPanel\s*\/>/)
})
