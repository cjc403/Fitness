import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const read = p => readFileSync(new URL('../src/' + p, import.meta.url), 'utf8')

/**
 * 体检修复的 UI 回归：
 *  - F13：SALES 打开商业页不能自动请求无权限的提成/月结接口；
 *  - F16：活动草稿必须有编辑/取消入口，且已开始活动不显示编辑；
 *  - F07：名单变化时必须先重新确认，不能静默发放。
 */

test('F13 私教面板按权限加载提成/月结，SALES 不会自动越权请求', () => {
  const panel = read('components/TrainingPanel.vue')
  assert.match(panel, /canReadSettlements/)
  assert.match(panel, /permissions\.value\.includes\('COACH_PERFORMANCE_READ'\)/)
  assert.match(panel, /permissions\.value\.includes\('FINANCE_READ'\)/)
  assert.match(panel, /if\(canReadSettlements\.value\)\{/, '只有有权限时才请求两个接口')
  assert.match(panel, /v-if="canReadSettlements"/, '无权限时隐藏提成/月结标签页与指标')
  assert.doesNotMatch(panel, /const \[ruleRes,setRes,readyRes\]=await Promise\.all\(\[listCommissionRules\(\),listCoachSettlements\(\)/,
    '不能再对“所有非会员”无条件请求提成和月结')
})

test('F16 活动草稿可编辑/取消，已开始活动不出现编辑入口', () => {
  const panel = read('components/CampaignPanel.vue')
  assert.match(panel, /function openEdit\(/)
  assert.match(panel, /async function cancelDraft/)
  assert.match(panel, /await updateCampaign\(editingId\.value, body\)/)
  assert.match(panel, /await cancelCampaign\(row\.id\)/)
  assert.match(panel, /row\.status === 'DRAFT'/)
  assert.match(panel, /row\.status === 'ACTIVE'/)
})

test('F07 名单变化时前端要求重新确认，不静默发放', () => {
  const panel = read('components/CampaignPanel.vue')
  assert.match(panel, /人群自上次确认后已变化/)
  assert.match(panel, /await reconfirmCampaign\(row\.id\)/)
  const api = read('api/modules/campaign.ts')
  assert.match(api, /export const reconfirmCampaign/)
  assert.match(api, /export const updateCampaign/)
  assert.match(api, /export const cancelCampaign/)
})
