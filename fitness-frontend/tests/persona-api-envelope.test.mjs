import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { transformSync } from 'esbuild'

/**
 * 守住一个曾经踩过的坑：请求拦截器返回的是整个响应信封 `{ code, message, data }`，
 * 不是 data 本身。api 模块必须真的取 `.data`，否则调用方拿到的字段全是 undefined，
 * 模板一访问 `xxx.length` 就会抛错——表现是"抽屉一直转圈、什么都看不到"。
 */
function loadApiModule(path, transport) {
  const source = readFileSync(new URL('../src/' + path, import.meta.url), 'utf8')
  const code = transformSync(source, { loader: 'ts', format: 'cjs' }).code
  const module = { exports: {} }
  new Function('require', 'module', 'exports', code)(name => {
    if (name === '@/utils/request') return transport
    throw new Error('Uncontrolled import: ' + name)
  }, module, module.exports)
  return module.exports
}

const envelope = payload => ({ code: 0, message: '操作成功', data: payload, success: true })

test('persona 接口必须把信封里的 data 交出来', async () => {
  const api = loadApiModule('api/modules/persona.ts', {
    get: async () => envelope({ memberId: 339, memberName: '何菲', tags: [], reasons: [], suggestions: [] })
  })
  const view = await api.getPersona(339)
  assert.equal(view.memberId, 339)
  assert.deepEqual(view.tags, [])
  assert.equal(view.code, undefined, '不该把信封本身透出去')
})

test('campaign 列表必须把信封里的数组交出来', async () => {
  const api = loadApiModule('api/modules/campaign.ts', {
    get: async () => envelope([{ id: 1, name: '流失唤醒' }])
  })
  const rows = await api.listCampaigns()
  assert.ok(Array.isArray(rows), '列表接口必须返回数组，不能是信封对象')
  assert.equal(rows[0].name, '流失唤醒')
})
