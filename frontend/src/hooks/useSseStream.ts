import { useCallback, useRef, useState } from 'react'
import { useAuthStore } from '../store/auth'

export interface StreamHandlers {
  onDelta?: (text: string) => void
  onDone?: (payload: Record<string, unknown>) => void
  onError?: (message: string) => void
}

/**
 * SSE 消费 hook。
 * 不用浏览器原生 EventSource，因为它无法携带 Authorization 头；
 * 这里用 fetch + ReadableStream 手动解析 SSE 帧，顺带能做「用户中途取消」。
 */
export function useSseStream() {
  const [streaming, setStreaming] = useState(false)
  const abortRef = useRef<AbortController | null>(null)
  const bufferRef = useRef('')

  const stop = useCallback(() => {
    abortRef.current?.abort()
    abortRef.current = null
    setStreaming(false)
  }, [])

  const start = useCallback(
    async (url: string, body: unknown, handlers: StreamHandlers, idemKey?: string) => {
      const token = useAuthStore.getState().token
      const controller = new AbortController()
      abortRef.current = controller
      bufferRef.current = ''
      setStreaming(true)

      let finished = false
      const dispatch = (raw: string) => {
        // 一个 SSE 帧：event:xxx\ndata:{...}\n\n
        const lines = raw.split('\n')
        let event = 'message'
        const dataLines: string[] = []
        for (const line of lines) {
          if (line.startsWith('event:')) event = line.slice(6).trim()
          else if (line.startsWith('data:')) dataLines.push(line.slice(5))
        }
        if (dataLines.length === 0) return
        let payload: any = dataLines.join('\n')
        try {
          payload = JSON.parse(payload)
        } catch {
          /* 保留纯文本 */
        }
        if (event === 'delta') handlers.onDelta?.(payload.t ?? '')
        else if (event === 'done') {
          handlers.onDone?.(payload)
          // 收到业务结束事件就立即收尾，不要等服务端关连接
          finished = true
        } else if (event === 'error') {
          handlers.onError?.(payload.message ?? '生成失败')
          finished = true
        }
      }

      try {
        const resp = await fetch(url, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            ...(idemKey ? { 'X-Idem-Key': idemKey } : {}),
            ...(token ? { Authorization: `Bearer ${token}` } : {}),
          },
          body: JSON.stringify(body ?? {}),
          signal: controller.signal,
        })
        if (!resp.ok || !resp.body) {
          throw new Error(`连接失败 HTTP ${resp.status}`)
        }
        const reader = resp.body.getReader()
        const decoder = new TextDecoder()
        let carry = ''
        while (!finished) {
          const { done, value } = await reader.read()
          if (done) break
          carry += decoder.decode(value, { stream: true })
          const frames = carry.split('\n\n')
          carry = frames.pop() ?? ''
          for (const frame of frames) {
            if (frame.trim()) dispatch(frame)
            if (finished) break
          }
        }
        // 主动释放连接，避免服务端 SSE 保持长连接占线程
        if (finished) {
          try {
            await reader.cancel()
          } catch {
            /* 已关闭则忽略 */
          }
        }
      } catch (e: any) {
        if (e?.name !== 'AbortError') handlers.onError?.(e.message ?? '流式请求失败')
      } finally {
        setStreaming(false)
        abortRef.current = null
      }
    },
    [],
  )

  return { streaming, start, stop }
}
