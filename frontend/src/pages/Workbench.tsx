import { useEffect, useMemo, useRef, useState } from 'react'
import {
  Button,
  Col,
  Divider,
  Empty,
  Form,
  Input,
  InputNumber,
  List,
  Modal,
  Row,
  Space,
  Spin,
  Table,
  Tag,
  Tooltip,
  Typography,
  message,
} from 'antd'
import {
  ArrowLeftOutlined,
  PauseCircleOutlined,
  PlusOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { creditApi, dramaApi, scriptApi } from '../api/services'
import type { ScriptDoc, Shot } from '../api/types'
import { useSseStream } from '../hooks/useSseStream'

const STATUS_LABEL: Record<string, string> = {
  DRAFT: '草稿',
  WRITING: '编剧',
  PRODUCING: '制作中',
  LAUNCHED: '已上线',
}

export default function Workbench() {
  const { id = '' } = useParams()
  const navigate = useNavigate()
  const qc = useQueryClient()
  const [streamText, setStreamText] = useState('')
  const [extra, setExtra] = useState('')
  const [charOpen, setCharOpen] = useState(false)
  const [charForm] = Form.useForm()
  const { streaming, start, stop } = useSseStream()

  // 余额徽标：余额、今日消耗、今日调用次数
  const { data: credits } = useQuery({
    queryKey: ['credits'],
    queryFn: creditApi.balance,
    refetchInterval: 30_000,
  })
  const balance = credits?.balance ?? 0

  const { data: drama, isLoading: loadingDrama } = useQuery({
    queryKey: ['drama', id],
    queryFn: () => dramaApi.detail(id),
  })

  const { data: versions } = useQuery({
    queryKey: ['versions', id],
    queryFn: () => scriptApi.versions(id),
  })

  const { data: characters } = useQuery({
    queryKey: ['characters', id],
    queryFn: () => dramaApi.characters(id),
  })

  // 首次进入用最新版本填充预览；只填一次，避免和「清空后重新生成」抢状态导致内容重复拼接
  const hydrated = useRef(false)
  useEffect(() => {
    if (!hydrated.current && versions && versions.length > 0) {
      hydrated.current = true
      setStreamText(versions[0].content)
    }
  }, [versions])

  const doc: ScriptDoc | null = useMemo(() => {
    const text = streamText.trim()
    if (!text.startsWith('{')) return null
    try {
      const parsed = JSON.parse(text)
      return parsed?.shots ? (parsed as ScriptDoc) : null
    } catch {
      return null
    }
  }, [streamText])

  // 一次点击一个幂等键；同一轮重试沿用同一个 key（换 extraRequirement 时重置）
  const idemKeyRef = useRef<string>('')
  useEffect(() => {
    idemKeyRef.current = ''
  }, [extra])

  const generate = () => {
    if (!idemKeyRef.current) {
      idemKeyRef.current =
        typeof crypto !== 'undefined' && 'randomUUID' in crypto
          ? crypto.randomUUID()
          : `mf-${Date.now()}-${Math.random().toString(16).slice(2)}`
    }
    setStreamText('')
    start(
      `/api/v1/dramas/${id}/scripts/generate`,
      { extraRequirement: extra || undefined },
      {
        onDelta: (t) => setStreamText((prev) => prev + t),
        onDone: (payload) => {
          const used = typeof payload.credits === 'number' ? payload.credits : 0
          const bal = typeof payload.balance === 'number' ? payload.balance : balance - used
          message.success(`第 ${payload.versionNo} 版生成完成，本次消耗 ${used} 积分，余额 ${bal}`)
          qc.invalidateQueries({ queryKey: ['versions', id] })
          qc.invalidateQueries({ queryKey: ['drama', id] })
          qc.invalidateQueries({ queryKey: ['credits'] })
          idemKeyRef.current = '' // 成功后下一轮换新 key
        },
        onError: (msg) => {
          message.error(msg)
          // 失败允许同 key 重试：保留 idemKeyRef.current 不清空
        },
      },
      idemKeyRef.current,
    )
  }

  const shotColumns = [
    { title: '#', dataIndex: 'shot', width: 50 },
    { title: '景别', dataIndex: 'shotType', width: 140 },
    { title: '场景', dataIndex: 'scene', width: 200 },
    { title: '画面提示词', dataIndex: 'visual' },
    { title: '台词', dataIndex: 'dialogue', width: 260 },
    { title: '时长', dataIndex: 'durationSec', width: 70, render: (v: number) => `${v}s` },
  ]

  if (loadingDrama || !drama) {
    return (
      <div style={{ padding: 80, textAlign: 'center' }}>
        <Spin />
      </div>
    )
  }

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center', justifyContent: 'space-between' }}>
        <div style={{ display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 8, minWidth: 0 }}>
          <Button type="text" icon={<ArrowLeftOutlined />} onClick={() => navigate('/dramas')} />
          <Typography.Title level={4} style={{ margin: 0, whiteSpace: 'nowrap' }}>
            {drama.title}
          </Typography.Title>
          <Tag color="purple">{STATUS_LABEL[drama.status] ?? drama.status}</Tag>
          <Tag>{drama.genre}</Tag>
          <Tag>{drama.style}</Tag>
          <Tooltip title={`今日已消耗 ${credits?.todaySpent ?? 0} 积分 · ${credits?.todayCalls ?? 0} 次生成`}>
            <Tag color={balance > 0 ? 'gold' : 'red'}>积分 {balance}</Tag>
          </Tooltip>
        </div>
        <Link to="/tasks">
          <Button>生产任务</Button>
        </Link>
      </div>
      <Typography.Text type="secondary" style={{ display: 'block', marginLeft: 40 }}>
        {drama.synopsis}
      </Typography.Text>

      <Row gutter={16}>
        <Col xs={24} lg={15}>
          <div className="panel">
            <Space style={{ width: '100%', justifyContent: 'space-between' }} align="center">
              <Typography.Text strong>AI 分镜剧本</Typography.Text>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                模型按 8 镜、25-35 秒、9:16 竖屏强约束输出 JSON
              </Typography.Text>
            </Space>
            <Divider style={{ margin: '12px 0' }} />
            <Space.Compact style={{ width: '100%' }}>
              <Input
                value={extra}
                onChange={(e) => setExtra(e.target.value)}
                placeholder="额外要求，例如：开头更狠一点 / 第 3 镜加反转"
                disabled={streaming}
              />
              {streaming ? (
                <Button danger icon={<PauseCircleOutlined />} onClick={stop}>
                  停止
                </Button>
              ) : balance <= 0 ? (
                <Tooltip title={`当前 ${balance} 积分，生成需预扣积分，余额不足`}>
                  <Button icon={<ThunderboltOutlined />} disabled>
                    积分不足
                  </Button>
                </Tooltip>
              ) : (
                <Button type="primary" icon={<ThunderboltOutlined />} onClick={generate}>
                  生成剧本
                </Button>
              )}
            </Space.Compact>

            <div style={{ marginTop: 14 }}>
              {streamText ? (
                <div className="script-preview">{streamText}</div>
              ) : (
                <Empty description="点击「生成剧本」，会通过 SSE 流式返回并自动保存版本" />
              )}
            </div>

            <Divider style={{ margin: '14px 0' }} />
            <Typography.Text strong style={{ display: 'block', marginBottom: 10 }}>
              分镜表{streaming ? '（生成中，实时渲染）' : ''}
            </Typography.Text>
            {doc ? (
              <Table<Shot>
                rowKey="shot"
                size="small"
                pagination={false}
                columns={shotColumns as any}
                dataSource={doc.shots}
                scroll={{ x: 900 }}
              />
            ) : (
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                流式内容还不是完整 JSON，生成结束后会自动解析成表格。
              </Typography.Text>
            )}
          </div>
        </Col>

        <Col xs={24} lg={9}>
          <Space direction="vertical" size={16} style={{ width: '100%' }}>
            <div className="panel">
              <Space style={{ width: '100%', justifyContent: 'space-between' }}>
                <Typography.Text strong>版本历史</Typography.Text>
                <Tag>{versions?.length ?? 0} 个版本</Tag>
              </Space>
              <Divider style={{ margin: '12px 0' }} />
              <List
                size="small"
                dataSource={versions ?? []}
                locale={{ emptyText: '还没有版本，先生成一版' }}
                renderItem={(v) => (
                  <List.Item
                    actions={[
                      <Tooltip title="载入预览" key="load">
                        <a onClick={() => setStreamText(v.content)}>载入</a>
                      </Tooltip>,
                    ]}
                  >
                    <List.Item.Meta
                      title={`v${v.versionNo} · ${v.model}`}
                      description={`${v.createdAt} · 约 ${v.tokens} tokens${v.tokensEstimated ? '（估算）' : ''}`}
                    />
                  </List.Item>
                )}
              />
            </div>

            <div className="panel">
              <Space style={{ width: '100%', justifyContent: 'space-between' }}>
                <Typography.Text strong>角色资产</Typography.Text>
                <Button size="small" icon={<PlusOutlined />} onClick={() => setCharOpen(true)}>
                  新增
                </Button>
              </Space>
              <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginTop: 6 }}>
                角色一致性 = 固定 prompt + 固定 seed + 参考图约束
              </Typography.Paragraph>
              <Divider style={{ margin: '8px 0 12px' }} />
              <List
                size="small"
                dataSource={characters ?? []}
                locale={{ emptyText: '还没有角色设定' }}
                renderItem={(c) => (
                  <List.Item>
                    <List.Item.Meta
                      avatar={
                        <img
                          src={c.refImageUrl}
                          alt={c.name}
                          style={{ width: 40, height: 40, borderRadius: 8, objectFit: 'cover' }}
                        />
                      }
                      title={
                        <Space>
                          {c.name}
                          <Tag color="blue">seed {c.seed}</Tag>
                        </Space>
                      }
                      description={
                        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                          {c.description}
                        </Typography.Text>
                      }
                    />
                  </List.Item>
                )}
              />
            </div>
          </Space>
        </Col>
      </Row>

      <Modal
        title="新增角色"
        open={charOpen}
        onCancel={() => setCharOpen(false)}
        onOk={() => charForm.submit()}
        okText="保存"
      >
        <Form
          form={charForm}
          layout="vertical"
          onFinish={async (v) => {
            try {
              await dramaApi.addCharacter(id, v)
              message.success('角色已加入资产库')
              setCharOpen(false)
              charForm.resetFields()
              qc.invalidateQueries({ queryKey: ['characters', id] })
            } catch (e: any) {
              message.error(e.message)
            }
          }}
        >
          <Form.Item name="name" label="角色名" rules={[{ required: true, message: '请输入角色名' }]}>
            <Input placeholder="林晚" />
          </Form.Item>
          <Form.Item name="description" label="人设描述">
            <Input.TextArea rows={3} placeholder="28岁，冷感精英，黑色高领+风衣，眼神克制" />
          </Form.Item>
          <Form.Item name="seed" label="固定 seed（留空自动生成）">
            <InputNumber style={{ width: '100%' }} placeholder="10203" />
          </Form.Item>
        </Form>
      </Modal>
    </Space>
  )
}
