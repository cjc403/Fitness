import request from '@/utils/request'

export interface BigScreenKpi {
  totalMembers: number
  activeMembers: number
  newThisMonth: number
  todayVisits: number
  todayBookings: number
  todaySchedules: number
  todayRevenue: number
  monthRevenue: number
  totalRevenue: number
  attendanceRate: number
  privateLessonsThisMonth: number
  totalBookings: number
  avgScore: number
  highValueMembers: number
}

export interface StageCount {
  stage: string
  label: string
  count: number
}

export interface GenderSplit {
  male: number
  female: number
  other: number
}

export interface AgeBucket {
  label: string
  count: number
}

export interface MonthlyRevenue {
  month: string
  revenue: number
}

export interface DailyVisits {
  date: string
  visits: number
  bookings: number
}

export interface CourseHeat {
  name: string
  bookings: number
  fillRate: number
}

export interface CoachBoard {
  name: string
  scheduleCount: number
  privateLessons: number
  rating: number
}

export interface ChannelCount {
  source: string
  label: string
  count: number
}

export interface CampaignBoard {
  name: string
  status: string
  statusLabel: string
  audience: number
  issued: number
}

export interface LiveEvent {
  time: string
  type: string
  text: string
}

export interface VenueCompare {
  name: string
  members: number
  revenue: number
}

export interface VenueOption {
  id: number
  name: string
}

export interface BigScreenView {
  venueName: string
  venueId: number | null
  venueOptions: VenueOption[]
  generatedAt: string
  kpi: BigScreenKpi
  stages: StageCount[]
  gender: GenderSplit
  ageBuckets: AgeBucket[]
  revenueTrend: MonthlyRevenue[]
  visitTrend: DailyVisits[]
  courseRanking: CourseHeat[]
  coachRanking: CoachBoard[]
  channels: ChannelCount[]
  campaigns: CampaignBoard[]
  liveFeed: LiveEvent[]
  venueCompare: VenueCompare[]
}

/** 请求拦截器返回的是整个信封 `{ code, message, data }`，这里必须真取 `.data`。 */
const unwrap = <T>(p: Promise<unknown>) => p.then(response => (response as { data: T }).data)

export const getBigScreen = (venueId?: number | null) =>
  unwrap<BigScreenView>(request.get('/v1/admin/analytics/bigscreen', {
    params: venueId != null && venueId !== 0 ? { venueId } : {}
  }))
