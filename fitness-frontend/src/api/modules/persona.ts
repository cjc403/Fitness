import request from '@/utils/request'

export interface PersonaTag {
  code: string
  type: string
  label: string
}

export interface PersonaReason {
  dimension: string
  title: string
  score: number
  reasons: string[]
}

export interface PersonaView {
  memberId: number
  memberNo: string | null
  memberName: string | null
  stage: string
  stageLabel: string
  compositeScore: number
  valueScore: number
  activeScore: number
  stickyScore: number
  fulfillmentScore: number
  churnRisk: number
  netPaidCents: number
  orderCount: number
  visitCount30d: number
  visitCount90d: number
  daysSinceLastVisit: number | null
  attendanceRate: number | null
  cancelRate: number | null
  noShowRate: number | null
  tenureDays: number
  activeEntitlements: number
  remainingValueCents: number
  nextExpiryDate: string | null
  preferredCourseType: string | null
  tags: PersonaTag[]
  reasons: PersonaReason[]
  suggestions: string[]
  computedAt: string
}

export interface PersonaCard {
  memberId: number
  memberNo: string | null
  memberName: string | null
  gender: string | null
  stage: string
  stageLabel: string
  compositeScore: number
  churnRisk: number
  daysSinceLastVisit: number | null
  netPaidCents: number
  tags: PersonaTag[]
}

export interface PersonaPage {
  content: PersonaCard[]
  totalElements: number
  number: number
  size: number
}

export interface StageBucket {
  stage: string
  label: string
  count: number
}

export interface TagBucket {
  code: string
  label: string
  count: number
}

export interface PersonaOverview {
  total: number
  stages: StageBucket[]
  topTags: TagBucket[]
  atRisk: number
  highValueSilent: number
  averageScore: number
}

export interface PersonaQuery {
  stage?: string
  minScore?: number
  minRisk?: number
  inactiveDays?: number
  tag?: string
  page?: number
  size?: number
}

/** request 拦截器已把 AxiosResponse 解包成业务 data，这里只做类型对齐。 */
const unwrap = <T>(p: Promise<unknown>) => p as unknown as Promise<T>

const base = '/v1/persona'

export const getPersona = (memberId: number) => unwrap<PersonaView>(request.get(`${base}/${memberId}`))
export const searchPersonas = (params: PersonaQuery) =>
  unwrap<PersonaPage>(request.get(`${base}/members`, { params }))
export const getPersonaOverview = () => unwrap<PersonaOverview>(request.get(`${base}/overview`))
export const refreshPersona = (memberId: number) =>
  unwrap<PersonaView>(request.post(`${base}/${memberId}/refresh`))
export const rebuildPersonas = () =>
  unwrap<{ processed: number; skipped: number }>(request.post(`${base}/rebuild`))