export interface User {
  id: number
  username: string
  nickname: string
  role: 'ADMIN' | 'PRODUCER' | 'BUYER'
  workspaceId: number
}

export interface LoginResp {
  token: string
  expiresInSeconds: number
  user: User
}

export interface Drama {
  id: number
  title: string
  genre: string
  style: string
  status: string
  synopsis?: string
  coverUrl?: string
  episodeCount: number
  scriptCount: number
  taskCount: number
  createdAt: string
  updatedAt: string
}

export interface CharacterAsset {
  id: number
  dramaId: number
  name: string
  description?: string
  prompt?: string
  refImageUrl?: string
  seed?: number
}

export interface ScriptVersion {
  id: number
  dramaId: number
  versionNo: number
  content: string
  prompt: string
  model: string
  tokens: number
  tokensEstimated: boolean
  createdAt: string
}

export interface Shot {
  shot: number
  shotType: string
  scene: string
  visual: string
  dialogue: string
  durationSec: number
  characters: string[]
}

export interface ScriptDoc {
  title: string
  logline: string
  hook: string
  shots: Shot[]
}

export type TaskStatus = 'PENDING' | 'RUNNING' | 'SUCCESS' | 'FAILED' | 'CANCELLED'

export interface GenTask {
  id: number
  dramaId: number
  episodeNo: number
  type: 'IMAGE' | 'VIDEO'
  status: TaskStatus
  prompt: string
  resultUrl?: string
  provider?: string
  errorMsg?: string
  creditCost: number
  retryCount: number
  createdAt: string
  finishedAt?: string
}

export interface TaskAttempt {
  attemptNo: number
  provider?: string
  requestId?: string
  status: 'RUNNING' | 'SUCCEEDED' | 'FAILED'
  errorCode?: string
  httpStatus?: number
  latencyMs?: number
  startedAt?: string
  finishedAt?: string
}

export interface TaskDiagnosis {
  taskId: number
  status: TaskStatus
  errorCode?: string | null
  hint?: string | null
  retryable: boolean
  lastAttemptNo?: number | null
}

export interface PageResult<T> {
  records: T[]
  total: number
  page: number
  size: number
}

export interface Kpi {
  spend: number
  revenue: number
  roi: number
  conversions: number
  cpa: number
  ctr: number
  cpm: number
}

export interface DayPoint {
  date: string
  spend: number
  revenue: number
  roi: number
  conversions: number
}

export interface PlatformStat {
  platform: string
  spend: number
  revenue: number
  roi: number
  impressions: number
  clicks: number
  conversions: number
  ctr: number
  cvr: number
}

export interface Dashboard {
  kpi: Kpi
  trend: DayPoint[]
  platforms: PlatformStat[]
}

export interface KbDoc {
  id: number
  title: string
  source?: string
  chunks: number
  createdAt: string
}

export interface Ref {
  title: string
  snippet: string
  score: number
}

export interface ChatResp {
  answer: string
  references: Ref[]
  model: string
}
