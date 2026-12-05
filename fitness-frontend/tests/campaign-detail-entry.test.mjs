import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const panel = readFileSync(new URL('../src/components/CampaignPanel.vue', import.meta.url), 'utf8')

/**
 * 事故复盘：活动列表原来只有「草稿」有编辑按钮，
 * 进行中/已结束的活动整行只剩发放类按钮，店长点不进任何地方，
 * 看不到这个活动绑了哪张券、圈的是谁——复盘时无从对账。
 * 这个用例守着「任何状态都能点开看配置」。
 */
test('每一行活动都能查看配置，不再只有草稿有入口', () => {
  // 查看按钮不能挂状态条件，否则又退化成"只有某个状态能点"
  assert.match(panel, /<el-button link type="primary" @click="openDetail\(row\)">查看<\/el-button>/)
  // 编辑仍只对草稿开放：已发券的活动改人群/券会破坏已发记录
  assert.match(panel, /v-if="row\.status === 'DRAFT'" link type="primary" @click="openEdit\(row\)"/)
})

test('详情要能回答"这个活动配了什么"', () => {
  assert.match(panel, /couponText\(detail\.couponTemplateId\)/, '必须显示绑的哪张券')
  assert.match(panel, /audienceText\(detail\.audience\)/, '必须显示人群条件')
  assert.match(panel, /detail\.audienceCount/, '必须显示确认人数')
  assert.match(panel, /detail\.issuedCount/, '必须显示已发')
  assert.match(panel, /detail\.revenueCents/, '必须显示带来净收')
  // 券模板取不到时也不能留白
  assert.match(panel, /不在当前可见范围或已停用/)
  // 折扣券要显示折数，满减券要显示金额
  assert.match(panel, /折/)
  assert.match(panel, /无门槛减/)
})

test('详情优先取后端最新数据，失败时退回列表数据而不是白屏', () => {
  assert.match(panel, /detail\.value = await getCampaign\(row\.id\)/)
  assert.match(panel, /detail\.value = row\s*\/\/ 详情失败就退回列表数据/)
})

test('发放名单并进同一个详情抽屉，不再单开一个', () => {
  assert.match(panel, /openDetail\(row, 'issues'\)/)
  assert.doesNotMatch(panel, /issuesDrawer/, '旧的独立名单抽屉应当已经合并')
})
