import { http } from './http'
import type {
  ChatResp,
  CharacterAsset,
  Dashboard,
  Drama,
  GenTask,
  KbDoc,
  LoginResp,
  PageResult,
  ScriptVersion,
  TaskAttempt,
  TaskDiagnosis,
  User,
} from './types'

export const authApi = {
  login: (username: string, password: string) =>
    http.post<any, LoginResp>('/auth/login', { username, password }),
  me: () => http.get<any, User>('/auth/me'),
}

export const dramaApi = {
  page: (params: { page?: number; size?: number; keyword?: string; status?: string }) =>
    http.get<any, PageResult<Drama>>('/dramas', { params }),
  detail: (id: number | string) => http.get<any, Drama>(`/dramas/${id}`),
  create: (body: { title: string; genre?: string; style?: string; synopsis?: string }) =>
    http.post<any, Drama>('/dramas', body),
  updateStatus: (id: number, status: string) =>
    http.patch<any, void>(`/dramas/${id}/status`, { status }),
  characters: (id: number | string) =>
    http.get<any, CharacterAsset[]>(`/dramas/${id}/characters`),
  addCharacter: (id: number | string, body: Partial<CharacterAsset>) =>
    http.post<any, CharacterAsset>(`/dramas/${id}/characters`, body),
}

export const scriptApi = {
  versions: (dramaId: number | string) =>
    http.get<any, ScriptVersion[]>(`/dramas/${dramaId}/scripts`),
}

export const taskApi = {
  page: (params: { page?: number; size?: number; dramaId?: number; status?: string }) =>
    http.get<any, PageResult<GenTask>>('/tasks', { params }),
  create: (body: {
    dramaId: number
    type: 'IMAGE' | 'VIDEO'
    prompt: string
    episodeNo?: number
    count?: number
    paramsJson?: string
  }) => http.post<any, GenTask[]>('/tasks', body),
  retry: (id: number) => http.post<any, void>(`/tasks/${id}/retry`),
  cancel: (id: number) => http.post<any, void>(`/tasks/${id}/cancel`),
  attempts: (id: number) => http.get<any, TaskAttempt[]>(`/tasks/${id}/attempts`),
  diagnosis: (id: number) => http.get<any, TaskDiagnosis>(`/tasks/${id}/diagnosis`),
}

export const adApi = {
  dashboard: (days: number) => http.get<any, Dashboard>('/ad/dashboard', { params: { days } }),
}

export const kbApi = {
  docs: () => http.get<any, KbDoc[]>('/kb/docs'),
  chat: (question: string) => http.post<any, ChatResp>('/kb/chat', { question }),
  search: (q: string, topK = 5) => http.get<any, any[]>('/kb/search', { params: { q, topK } }),
}

export interface MetaInfo {
  textProvider: string
  textModel: string
  imageProvider: string
}

export const metaApi = {
  get: () => http.get<any, MetaInfo>('/meta'),
}

export interface CreditBalance {
  balance: number
  todaySpent: number
  todayCalls: number
}

export interface CreditLedgerItem {
  id: number
  kind: 'GRANT' | 'HOLD' | 'SETTLE' | 'REFUND'
  bizType: string
  bizNo: string
  delta: number
  tokensIn: number
  tokensOut: number
  estimated: boolean
  usdCost: number
  note?: string
  createdAt: string
}

export const creditApi = {
  balance: () => http.get<any, CreditBalance>('/credits/balance'),
  ledger: (params: { page?: number; size?: number }) =>
    http.get<any, PageResult<CreditLedgerItem>>('/credits/ledger', { params }),
}
