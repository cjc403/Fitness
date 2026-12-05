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
  audienceFingerprint: string | null
  issuedCount: number
  usedCount: number
  unattributedIssued: number
  revenueCents: number
  version: number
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
  /** 编辑草稿时带上当前版本，做乐观锁；新建时不需要。 */
  version?: number | null
}

export interface IssueResult {
  issued: number
  skipped: number
  message: string
}

/** 发放名单一行：谁领了、券什么状态、什么时候核销。 */
export interface IssueRow {
  memberId: number
  memberName: string | null
  memberNo: string | null
  couponStatus: string | null
  couponStatusLabel: string
  issuedAt: string | null
  usedAt: string | null
}

/**
 * request 拦截器返回的是**整个响应信封** `{ code, message, data }`，
 * 不是 data 本身（项目里其它模块都写 `response.data.items`）。
 * 所以这里必须真的取 `.data`，只做类型断言的话调用方拿到的是信封。
 */
const unwrap = <T>(p: Promise<unknown>) => p.then(response => (response as { data: T }).data)

const base = '/v1/admin/campaigns'

export const listCampaigns = () => unwrap<CampaignView[]>(request.get(base))

export const getCampaign = (id: number) => unwrap<CampaignView>(request.get(`${base}/${id}`))
export const previewAudience = (rule: AudienceRule) =>
  unwrap<AudiencePreview>(request.post(`${base}/preview`, rule))
export const createCampaign = (body: CampaignRequest) => unwrap<CampaignView>(request.post(base, body))

/** 编辑草稿：只允许 DRAFT，带 version 做并发保护。 */
export const updateCampaign = (id: number, body: CampaignRequest) =>
  unwrap<CampaignView>(request.put(`${base}/${id}`, body))

/** 取消草稿：保留记录，不物理删除。 */
export const cancelCampaign = (id: number) => unwrap<CampaignView>(request.post(`${base}/${id}/cancel`))

/** 名单变化后由人工重新确认，再允许发放。 */
export const reconfirmCampaign = (id: number) => unwrap<CampaignView>(request.post(`${base}/${id}/reconfirm`))

export const activateCampaign = (id: number) => unwrap<CampaignView>(request.post(`${base}/${id}/activate`))
export const issueCampaign = (id: number) => unwrap<IssueResult>(request.post(`${base}/${id}/issue`))
export const endCampaign = (id: number) => unwrap<CampaignView>(request.post(`${base}/${id}/end`))
export const listCampaignIssues = (id: number) => unwrap<IssueRow[]>(request.get(`${base}/${id}/issues`))