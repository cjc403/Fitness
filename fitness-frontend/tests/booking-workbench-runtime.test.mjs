import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse, compileScript, compileTemplate } from '@vue/compiler-sfc'
import { transformSync } from 'esbuild'
import * as vue from 'vue'

const deferred = () => { let resolve, reject; const promise = new Promise((a,b) => { resolve=a; reject=b }); return {promise,resolve,reject} }
const rows = Array.from({length:125},(_,i)=>({id:i+1,memberId:i+1,scheduleId:1,member:{id:i+1,realName:'会员'+i,memberNo:'M'+i},schedule:{id:1,course:{id:1,name:'力量'},coachName:'教练',scheduledStartTime:'2026-11-01T10:00:00'},status:'ATTENDED'}))
const result = (page=1) => ({records:rows.slice((page-1)*20,page*20),total:125,page,size:20,summary:{booked:15,waitlisted:0,attended:80,leave:0,noShow:0,cancelled:30,total:125}})

function execute(path,deps) {
  let source=readFileSync(new URL('../src/'+path,import.meta.url),'utf8')
  if(path.endsWith('.vue'))source=compileScript(parse(source).descriptor,{id:'booking-runtime'}).content
  const module={exports:{}}
  new Function('require','module','exports',transformSync(source,{loader:'ts',format:'cjs'}).code)(name=>{
    if(name.startsWith('@/components/'))return {}
    assert.ok(name in deps,'Unhandled dependency '+name);return deps[name]
  },module,module.exports)
  return module.exports
}
function runtime(overrides={}) {
  const calls=[],mounted=[],unmounted=[]
  const auth=vue.reactive({sessionGeneration:1,userInfo:{role:'SUPER_ADMIN'}})
  const deps={vue:{...vue,onMounted:fn=>mounted.push(fn),onUnmounted:fn=>unmounted.push(fn)},
    'element-plus':{ElMessage:{warning(){},success(){},error(){}},ElMessageBox:{}},
    '@element-plus/icons-vue':{},'@/utils/auth':{hasPermission:()=>true},
    '@/store/modules/auth':{useAuthStore:()=>auth},
    '@/api/modules/member':{listMembers:async()=>{calls.push({url:'members'});return {data:{items:[]}}}},
    '@/api/modules/course':{listSchedules:async()=>{calls.push({url:'schedules'});return {data:[]}}},
    '@/api/modules/commercial':{listEntitlements:async()=>({data:[]})},
    '@/utils/request':{__esModule:true,default:{get:async(url,config={})=>{
      calls.push({url,params:config.params})
      if(url.endsWith('/overdue'))return {data:[]}
      if(url.endsWith('/workbench'))return {data:await(overrides.page?.(config.params)??result(config.params.page))}
      return {data:rows}
    }}}}
  deps['@/api/modules/booking']=execute('api/modules/booking.ts',deps)
  const scope=vue.effectScope()
  const page=scope.run(()=>execute('views/admin/BookingList.vue',deps).default.setup({}, {expose(){}}))
  return {...page,calls,auth,mount:()=>Promise.all(mounted.map(fn=>fn())),unmount:()=>{unmounted.forEach(fn=>fn());scope.stop()}}
}

test('bookings: initial load renders one page, preserves global totals and defers creation options',async()=>{
  const r=runtime();try{
    await r.load()
    assert.equal(r.bookings.value.length,20)
    assert.equal(r.total.value,125)
    assert.equal(r.counts.value.ATTENDED,80)
    assert.equal(r.calls.some(x=>x.url==='members'||x.url==='schedules'),false)
    const d=parse(readFileSync(new URL('../src/views/admin/BookingList.vue',import.meta.url),'utf8')).descriptor
    assert.deepEqual(compileTemplate({source:d.template.content,id:'booking-runtime'}).errors,[])
  }finally{r.unmount()}
})
test('bookings: older page responses cannot overwrite a newly selected page',async()=>{
  const d=deferred(),r=runtime({page:p=>p.page===1?d.promise:result(p.page)})
  try{
    const old=r.load();r.page.value=2;await r.load();d.resolve(result(1));await old
    assert.equal(r.bookings.value[0].id,21)
    assert.equal(r.loading.value,false)
  }finally{r.unmount()}
})
test('bookings: a failed read ends loading and exposes a retryable page error',async()=>{
  const r=runtime({page:()=>Promise.reject(Error('offline'))})
  try{await r.load();assert.equal(r.loading.value,false);assert.ok(r.loadError.value);assert.equal(r.bookings.value.length,0)}finally{r.unmount()}
})
test('bookings: leaving the page prevents an old response from publishing rows',async()=>{
  const d=deferred(),r=runtime({page:()=>d.promise});const pending=r.load();r.unmount();d.resolve(result());await pending
  assert.equal(r.bookings.value.length,0)
})
