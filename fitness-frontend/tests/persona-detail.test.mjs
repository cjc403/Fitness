import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { transformSync } from 'esbuild'
import * as vue from 'vue'
import { pageRequestGate } from '../src/agent/requestGate.mjs'

function execute(path, deps, names = []) {
  let source = readFileSync(new URL('../src/' + path, import.meta.url), 'utf8')
  if (path.endsWith('.vue')) source = source.match(/<script setup lang="ts">([\s\S]*?)<\/script>/)[1]
  source += names.length ? `\nexport { ${names.join(',')} }` : ''
  const code = transformSync(source, { loader: 'ts', format: 'cjs', define: { 'import.meta.env': '{}' } }).code
  const module = { exports: {} }
  new Function('require', 'module', 'exports', 'defineProps', code)(name => {
    if (name === '@/agent/requestGate.mjs') return { pageRequestGate }
    if (!(name in deps)) throw new Error('Uncontrolled import: ' + name)
    return deps[name]
  }, module, module.exports, () => ({}))
  return module.exports
}
const flush = async () => { for (let i = 0; i < 20; i++) await Promise.resolve() }

test('PersonaDetail 加载完成后 loading 必须复位', async () => {
  const mod = execute('components/PersonaDetail.vue', {
    vue,
    '@/components/PersonaRadar.vue': {},
    '@/api/modules/persona': {
      getPersona: async (id) => ({ memberId: id, memberName: '何菲', tags: [], reasons: [], suggestions: [] })
    }
  }, ['loading', 'detail', 'failed', 'load'])
  console.log('初始 loading =', mod.loading.value)
  await mod.load(339)
  await flush()
  console.log('加载后 loading =', mod.loading.value, '| failed =', mod.failed.value, '| detail =', mod.detail.value?.memberName)
  assert.equal(mod.loading.value, false)
})

test('PersonaDetail 在接口抛错时也要复位并给出失败态', async () => {
  const mod = execute('components/PersonaDetail.vue', {
    vue,
    '@/components/PersonaRadar.vue': {},
    '@/api/modules/persona': { getPersona: async () => { throw new Error('boom') } }
  }, ['loading', 'detail', 'failed', 'load'])
  await mod.load(339)
  await flush()
  console.log('抛错后 loading =', mod.loading.value, '| failed =', mod.failed.value)
  assert.equal(mod.loading.value, false)
  assert.equal(mod.failed.value, true)
})
