import { useRef, useState } from 'react'
import { Button, Col, Empty, Input, Row, Space, Spin, Tag, Typography } from 'antd'
import { BulbOutlined, SendOutlined } from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { kbApi } from '../api/services'
import type { Ref } from '../api/types'

interface Msg {
  role: 'user' | 'assistant'
  content: string
  refs?: Ref[]
  model?: string
}

const PRESETS = [
  '抖音冷启动预算怎么控？完播率低怎么办',
  '抖音和快手的投放打法有什么差异',
  'AI 漫剧怎么保证角色前后一致',
  '单集 1 分钟漫剧需要多少分镜、成本怎么算',
]

export default function Assistant() {
  const [messages, setMessages] = useState<Msg[]>([
    {
      role: 'assistant',
      content:
        '你好，我是投流与漫剧运营助手。我的回答只基于平台知识库（运营 SOP、平台规则、生产流程），并会标注引用来源。',
    },
  ])
  const [input, setInput] = useState('')
  const [loading, setLoading] = useState(false)
  const bottomRef = useRef<HTMLDivElement>(null)

  const { data: docs } = useQuery({ queryKey: ['kb-docs'], queryFn: kbApi.docs })

  const ask = async (question?: string) => {
    const q = (question ?? input).trim()
    if (!q || loading) return
    setInput('')
    setMessages((prev) => [...prev, { role: 'user', content: q }])
    setLoading(true)
    try {
      const resp = await kbApi.chat(q)
      setMessages((prev) => [
        ...prev,
        { role: 'assistant', content: resp.answer, refs: resp.references, model: resp.model },
      ])
    } catch (e: any) {
      setMessages((prev) => [...prev, { role: 'assistant', content: `出错了：${e.message}` }])
    } finally {
      setLoading(false)
      setTimeout(() => bottomRef.current?.scrollIntoView({ behavior: 'smooth' }), 50)
    }
  }

  return (
    <Row gutter={16}>
      <Col xs={24} lg={17}>
        <div className="panel" style={{ display: 'flex', flexDirection: 'column', minHeight: 620 }}>
          <Space style={{ justifyContent: 'space-between', width: '100%' }}>
            <Typography.Text strong>
              <BulbOutlined /> AI 运营助手（RAG）
            </Typography.Text>
            <Tag color="blue">检索增强 · 带引用</Tag>
          </Space>

          <div style={{ flex: 1, overflow: 'auto', margin: '16px 0', maxHeight: 460 }}>
            {messages.map((m, i) => (
              <div className="chat-item" key={i} style={{ justifyContent: m.role === 'user' ? 'flex-end' : 'flex-start' }}>
                <div className={`chat-bubble ${m.role === 'user' ? 'user' : ''}`}>
                  {m.content}
                  {m.refs && m.refs.length > 0 && (
                    <div style={{ marginTop: 10 }}>
                      {m.refs.map((r, idx) => (
                        <div className="ref-item" key={idx}>
                          [资料{idx + 1}] {r.title} · 相似度 {r.score.toFixed(3)}
                        </div>
                      ))}
                    </div>
                  )}
                  {m.model && (
                    <div style={{ marginTop: 8 }}>
                      <Typography.Text type="secondary" style={{ fontSize: 11 }}>
                        by {m.model}
                      </Typography.Text>
                    </div>
                  )}
                </div>
              </div>
            ))}
            {loading && <Spin size="small" />}
            <div ref={bottomRef} />
          </div>

          <Space.Compact style={{ width: '100%' }}>
            <Input
              value={input}
              onChange={(e) => setInput(e.target.value)}
              onPressEnter={() => ask()}
              placeholder="问点什么，例如：ROI 低于多少应该停计划？"
              disabled={loading}
            />
            <Button type="primary" icon={<SendOutlined />} onClick={() => ask()} loading={loading}>
              提问
            </Button>
          </Space.Compact>

          <Space wrap style={{ marginTop: 12 }}>
            {PRESETS.map((p) => (
              <Tag key={p} style={{ cursor: 'pointer', padding: '4px 10px' }} onClick={() => ask(p)}>
                {p}
              </Tag>
            ))}
          </Space>
        </div>
      </Col>

      <Col xs={24} lg={7}>
        <div className="panel">
          <Typography.Text strong>知识库文档</Typography.Text>
          <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginTop: 4 }}>
            切分 300 字 / 重叠 60 字，向量化后余弦召回 Top4
          </Typography.Paragraph>
          {docs && docs.length > 0 ? (
            docs.map((d) => (
              <div
                key={d.id}
                style={{
                  border: '1px solid #e8ecf4',
                  borderRadius: 10,
                  padding: '10px 12px',
                  marginBottom: 10,
                }}
              >
                <Typography.Text style={{ fontSize: 13 }}>{d.title}</Typography.Text>
                <div style={{ marginTop: 6 }}>
                  <Tag>{d.source}</Tag>
                  <Tag color="blue">{d.chunks} chunks</Tag>
                </div>
              </div>
            ))
          ) : (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无文档" />
          )}
        </div>
      </Col>
    </Row>
  )
}
