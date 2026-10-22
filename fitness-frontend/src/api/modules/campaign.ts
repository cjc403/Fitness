import request from '@/utils/request'

export interface AudienceRule {
  stage?: string | null
  minScore?: number | null
  minRisk?: number | null
  inactiveDays?: number | null
  tag?: string | null
}

export interface CampaignView {
  id: number
  name: string
  type: string
  typeLabel: string
  status: string
  statusLabel: string
  startAt: string
  endAt: string
  audience: AudienceRule
  couponTemplateId: number | null
  audienceCount: number
  issuedCount: number
  usedCount: number
  revenueCents: number
  createdAt: string
}

export interface PreviewMember {
  memberId: number
  memberName: string | null
  stage: string
  stageLabel: string
  compositeScore: number
  churnRisk: number
  daysSinceLastVisit: number | null
  netPaidCents: number
  tags: string[]
}

export interface AudiencePreview {
  matched: number
  sample: PreviewMember[]
  explanation: string
}

export interface CampaignRequest {
  name: string
  type: string
  startAt: string
  endAt: string
  audience: AudienceRule
  couponTemplateId: number | null
}

export interface IssueResult {
  issued: number
  skipped: number
  message: string
}

/** request 拦截器已把 AxiosResponse 解包成业务 data，这里只做类型对齐。 */
const unwrap = <T>(p: Promise<unknown>) => p as unknown as Promise<T>

const base = '/v1/admin/campaigns'

export const listCampaigns = () => unwrap<CampaignView[]>(request.get(base))

export const getCampaign = (id: number) => unwrap<CampaignView>(request.get(`${base}/${id}`))
export const previewAudience = (rule: AudienceRule) =>
  unwrap<AudiencePreview>(request.post(`${base}/preview`, rule))
export const createCampaign = (body: CampaignRequest) => unwrap<CampaignView>(request.post(base, body))

export const activateCampaign = (id: number) => unwrap<CampaignView>(request.post(`${base}/${id}/activate`))
export const issueCampaign = (id: number) => unwrap<IssueResult>(request.post(`${base}/${id}/issue`))
export const endCampaign = (id: number) => unwrap<CampaignView>(request.post(`${base}/${id}/end`))