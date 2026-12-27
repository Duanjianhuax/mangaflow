import { create } from 'zustand'
import { persist } from 'zustand/middleware'
import type { User } from '../api/types'

interface AuthState {
  token: string | null
  user: User | null
  setAuth: (token: string, user: User) => void
  setUser: (user: User) => void
  logout: () => void
}

/**
 * 登录态放 Zustand + localStorage 持久化：刷新页面不丢登录。
 * 安全说明：localStorage 有 XSS 读取风险，生产更稳的是 httpOnly cookie + CSRF token，
 * 这里为了演示前后端分离与 CORS 配置，先用 Bearer token。
 */
export const useAuthStore = create<AuthState>()(
  persist(
    (set) => ({
      token: null,
      user: null,
      setAuth: (token, user) => set({ token, user }),
      setUser: (user) => set({ user }),
      logout: () => set({ token: null, user: null }),
    }),
    { name: 'mangaflow-auth' },
  ),
)
