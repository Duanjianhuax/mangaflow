#!/usr/bin/env node
/**
 * MangaFlow MCP Server
 *
 * 作用：把平台已有 REST 能力暴露成 MCP 工具，让 Cursor / Claude Code 这类 AI 编码工具
 * 在开发或运营时能直接「读平台真实数据」，而不是靠人复制粘贴。
 *
 * 为什么值得单独做一个 MCP Server：
 *  1) MCP 让 AI 编码工具从「只会写代码」变成「能操作业务系统」，是 AI 驱动工作流的落地点；
 *  2) 工具描述（description）写得好不好直接决定模型能不能选对工具 —— 这本身就是提示词工程；
 *  3) 面向真实业务数据，比给 AI 贴 CSV 更符合“数据驱动”的日常协作方式。
 *
 * 启动：MANGAFLOW_API=http://127.0.0.1:8081/api/v1 node server.js
 */
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js'
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js'
import { z } from 'zod'

const API = process.env.MANGAFLOW_API || 'http://127.0.0.1:8081/api/v1'
const USERNAME = process.env.MANGAFLOW_USER || 'admin'
const PASSWORD = process.env.MANGAFLOW_PASSWORD || '123456'

let cachedToken = null

async function login() {
  const resp = await fetch(`${API}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: USERNAME, password: PASSWORD }),
  })
  const body = await resp.json()
  if (!resp.ok || body.code !== 0) {
    throw new Error(`MangaFlow 登录失败: ${body?.message || resp.status}`)
  }
  cachedToken = body.data.token
  return cachedToken
}

async function call(path, { method = 'GET', body, retry = true } = {}) {
  if (!cachedToken) await login()
  const resp = await fetch(`${API}${path}`, {
    method,
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${cachedToken}`,
    },
    body: body ? JSON.stringify(body) : undefined,
  })
  if (resp.status === 401 && retry) {
    cachedToken = null
    return call(path, { method, body, retry: false })
  }
  const json = await resp.json()
  if (json.code !== 0) {
    throw new Error(`接口返回错误: ${json.message}`)
  }
  return json.data
}

/** 剧本接口是 SSE，MCP 工具里把它聚合成一次性结果 */
async function generateScript(dramaId, extraRequirement) {
  if (!cachedToken) await login()
  const resp = await fetch(`${API}/dramas/${dramaId}/scripts/generate`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${cachedToken}`,
    },
    body: JSON.stringify({ extraRequirement }),
  })
  if (!resp.ok) throw new Error(`生成失败 HTTP ${resp.status}`)
  const reader = resp.body.getReader()
  const decoder = new TextDecoder()
  let carry = ''
  let text = ''
  let done = null
  while (true) {
    const chunk = await reader.read()
    if (chunk.done) break
    carry += decoder.decode(chunk.value, { stream: true })
    const frames = carry.split('\n\n')
    carry = frames.pop() || ''
    for (const frame of frames) {
      const dataLine = frame.split('\n').find((l) => l.startsWith('data:'))
      if (!dataLine) continue
      const payload = JSON.parse(dataLine.slice(5))
      if (frame.includes('event:delta')) text += payload.t || ''
      if (frame.includes('event:done')) done = payload
    }
    if (done) break
  }
  await reader.cancel().catch(() => {})
  return { versionNo: done?.versionNo, model: done?.model, tokens: done?.tokens, script: text }
}

const server = new McpServer({ name: 'mangaflow', version: '1.0.0' })

server.tool(
  'list_dramas',
  '列出 MangaFlow 平台上的漫剧项目（含状态、剧本版本数、生产任务数）。当用户问「有哪些剧」「某部剧进展」时使用。',
  { keyword: z.string().optional().describe('剧名关键词，可省略') },
  async ({ keyword }) => {
    const data = await call(`/dramas?page=1&size=20${keyword ? `&keyword=${encodeURIComponent(keyword)}` : ''}`)
    return { content: [{ type: 'text', text: JSON.stringify(data.records, null, 2) }] }
  },
)

server.tool(
  'get_ad_dashboard',
  '查询短剧投流 ROI 看板：总消耗、回收、ROI、转化成本、按天趋势与各平台对比。当用户问「投流效果怎么样」「ROI 多少」时使用。',
  { days: z.number().int().min(1).max(90).default(7).describe('统计天数') },
  async ({ days }) => {
    const data = await call(`/ad/dashboard?days=${days}`)
    return { content: [{ type: 'text', text: JSON.stringify(data, null, 2) }] }
  },
)

server.tool(
  'search_knowledge_base',
  '在运营知识库（投流 SOP、平台规则、漫剧生产流程）中做语义检索，返回最相关的片段。适合在回答运营问题前先取事实依据。',
  {
    query: z.string().describe('检索内容'),
    topK: z.number().int().min(1).max(10).default(4).describe('返回片段数'),
  },
  async ({ query, topK }) => {
    const data = await call(`/kb/search?q=${encodeURIComponent(query)}&topK=${topK}`)
    return { content: [{ type: 'text', text: JSON.stringify(data, null, 2) }] }
  },
)

server.tool(
  'generate_storyboard',
  '为指定漫剧生成一版分镜剧本（8 个分镜的 JSON），会真实落库成新版本。写分镜、拆分镜、做前期预演时使用。',
  {
    dramaId: z.number().int().describe('漫剧 ID'),
    extraRequirement: z.string().optional().describe('额外要求，例如「开头更狠一点」'),
  },
  async ({ dramaId, extraRequirement }) => {
    const data = await generateScript(dramaId, extraRequirement)
    return { content: [{ type: 'text', text: JSON.stringify(data, null, 2) }] }
  },
)

server.tool(
  'create_generation_task',
  '创建图片/视频生成任务（异步排队，返回任务 ID）。批量出图、批量出片时使用。',
  {
    dramaId: z.number().int(),
    type: z.enum(['IMAGE', 'VIDEO']),
    prompt: z.string().describe('画面提示词'),
    count: z.number().int().min(1).max(10).default(1),
  },
  async ({ dramaId, type, prompt, count }) => {
    const data = await call('/tasks', { method: 'POST', body: { dramaId, type, prompt, count } })
    return { content: [{ type: 'text', text: JSON.stringify(data, null, 2) }] }
  },
)

const transport = new StdioServerTransport()
await server.connect(transport)
console.error('[mangaflow-mcp] ready, api =', API)
