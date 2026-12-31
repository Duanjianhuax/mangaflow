import { useState } from 'react'
import {
  Button,
  Drawer,
  Empty,
  Form,
  Image,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Select,
  Space,
  Spin,
  Table,
  Tag,
  Timeline,
  Typography,
  message,
} from 'antd'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { dramaApi, taskApi } from '../api/services'
import type { GenTask, TaskAttempt } from '../api/types'

const STATUS_COLOR: Record<string, string> = {
  PENDING: 'default',
  RUNNING: 'processing',
  SUCCESS: 'success',
  FAILED: 'error',
  CANCELLED: 'warning',
}
const STATUS_LABEL: Record<string, string> = {
  PENDING: '排队中',
  RUNNING: '生成中',
  SUCCESS: '已完成',
  FAILED: '失败',
  CANCELLED: '已取消',
}

/** 错误码 → 中文提示 / 是否可重试（与后端 GenErrorCode 字典一致） */
const DIAGNOSIS: Record<string, { hint: string; retryable: boolean }> = {
  AI_AUTH: { hint: '模型服务鉴权失败，检查密钥或网关配置', retryable: false },
  AI_RATE_LIMIT: { hint: '上游限流，稍后自动重试或手动重试', retryable: true },
  AI_TIMEOUT: { hint: '上游超时，可重试', retryable: true },
  AI_UPSTREAM_4XX: { hint: '请求被上游拒绝，检查 prompt 或参数', retryable: false },
  AI_UPSTREAM_5XX: { hint: '上游故障，可重试', retryable: true },
  AI_CONTENT_BLOCKED: { hint: '内容被审核拦截，改 prompt 再来', retryable: false },
  AI_QUOTA_EXCEEDED: { hint: '额度不足', retryable: false },
  AI_STALE_RECOVERED: { hint: '执行中断已回收，可重试', retryable: true },
}

function diagnosisOf(code: string): { hint: string; retryable: boolean } {
  return DIAGNOSIS[code] ?? { hint: code, retryable: false }
}

export default function Tasks() {
  const [page, setPage] = useState(1)
  const [status, setStatus] = useState<string | undefined>()
  const [open, setOpen] = useState(false)
  const [detail, setDetail] = useState<GenTask | null>(null)
  const [form] = Form.useForm()
  const qc = useQueryClient()

  const { data, isLoading, isFetching } = useQuery({
    queryKey: ['tasks', page, status],
    queryFn: () => taskApi.page({ page, size: 10, status }),
    // 状态是异步推进的，2 秒轮询一次；生产可换 WebSocket / SSE 推送
    refetchInterval: 2_000,
  })

  const { data: dramas } = useQuery({
    queryKey: ['dramas-all'],
    queryFn: () => dramaApi.page({ page: 1, size: 50 }),
  })

  const detailId = detail?.id
  const { data: attempts, isLoading: attemptsLoading } = useQuery({
    queryKey: ['attempts', detailId],
    queryFn: () => taskApi.attempts(detailId as number),
    enabled: !!detailId,
  })
  // 抽屉顶部的失败诊断以服务端为准（权威值）；时间线逐行用本地字典渲染避免每行再打一次接口
  const { data: diagnosis } = useQuery({
    queryKey: ['diagnosis', detailId],
    queryFn: () => taskApi.diagnosis(detailId as number),
    enabled: !!detailId,
  })

  const createMutation = useMutation({
    mutationFn: taskApi.create,
    onSuccess: (list) => {
      message.success(`已提交 ${list.length} 个生成任务`)
      setOpen(false)
      form.resetFields()
      qc.invalidateQueries({ queryKey: ['tasks'] })
    },
    onError: (e: Error) => message.error(e.message),
  })

  const act = useMutation({
    mutationFn: async ({ id, action }: { id: number; action: 'retry' | 'cancel' }) => {
      if (action === 'retry') await taskApi.retry(id)
      else await taskApi.cancel(id)
    },
    onSuccess: () => {
      message.success('操作成功')
      qc.invalidateQueries({ queryKey: ['tasks'] })
      qc.invalidateQueries({ queryKey: ['attempts'] })
      qc.invalidateQueries({ queryKey: ['diagnosis'] })
    },
    onError: (e: Error) => message.error(e.message),
  })

  const columns = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    { title: '分集', dataIndex: 'episodeNo', width: 70, render: (v: number) => `第${v}集` },
    {
      title: '类型',
      dataIndex: 'type',
      width: 90,
      render: (t: string) => <Tag color={t === 'VIDEO' ? 'geekblue' : 'cyan'}>{t}</Tag>,
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (s: string) => <Tag color={STATUS_COLOR[s]}>{STATUS_LABEL[s] ?? s}</Tag>,
    },
    { title: '提示词', dataIndex: 'prompt', ellipsis: true },
    {
      title: '结果',
      dataIndex: 'resultUrl',
      width: 90,
      render: (url: string) =>
        url ? (
          <Image src={url} width={34} height={60} style={{ objectFit: 'cover', borderRadius: 4 }} />
        ) : (
          <Typography.Text type="secondary">-</Typography.Text>
        ),
    },
    { title: '消耗', dataIndex: 'creditCost', width: 70, render: (v: number) => `${v} cr` },
    {
      title: '失败原因',
      dataIndex: 'errorMsg',
      width: 200,
      ellipsis: true,
      render: (v: string) =>
        v ? (
          <Typography.Text type="danger">{v}</Typography.Text>
        ) : (
          <Typography.Text type="secondary">—</Typography.Text>
        ),
    },
    {
      title: '操作',
      width: 150,
      render: (_: unknown, row: GenTask) => (
        <Space size={4}>
          <Button size="small" type="link" onClick={() => setDetail(row)}>
            详情
          </Button>
          {row.status === 'FAILED' && (
            <Button size="small" type="link" onClick={() => act.mutate({ id: row.id, action: 'retry' })}>
              重试
            </Button>
          )}
          {(row.status === 'PENDING' || row.status === 'RUNNING') && (
            <Popconfirm
              title="确认取消该任务？"
              onConfirm={() => act.mutate({ id: row.id, action: 'cancel' })}
            >
              <Button size="small" type="link" danger>
                取消
              </Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Space style={{ width: '100%', justifyContent: 'space-between' }} wrap>
        <Typography.Title level={4} style={{ margin: 0, whiteSpace: 'nowrap' }}>
          生产任务中心
        </Typography.Title>
        <Space>
          <Select
            allowClear
            placeholder="按状态筛选"
            style={{ width: 150 }}
            value={status}
            onChange={(v) => {
              setPage(1)
              setStatus(v)
            }}
            options={Object.entries(STATUS_LABEL).map(([value, label]) => ({ value, label }))}
          />
          <Button icon={<ReloadOutlined />} loading={isFetching} onClick={() => qc.invalidateQueries({ queryKey: ['tasks'] })}>
            刷新
          </Button>
          <Button type="primary" icon={<PlusOutlined />} onClick={() => setOpen(true)}>
            新建任务
          </Button>
        </Space>
      </Space>

      <div className="panel">
        <Table<GenTask>
          rowKey="id"
          size="small"
          loading={isLoading}
          columns={columns as any}
          dataSource={data?.records ?? []}
          scroll={{ x: 1240 }}
          pagination={{ current: page, pageSize: 10, total: data?.total ?? 0, onChange: setPage }}
        />
      </div>

      <Drawer
        title={detail ? `任务 #${detail.id} · ${STATUS_LABEL[detail.status] ?? detail.status}` : '任务详情'}
        open={!!detail}
        onClose={() => setDetail(null)}
        width={520}
      >
        {detail && (
          <Space direction="vertical" size={16} style={{ width: '100%' }}>
            <div>
              <Typography.Text type="secondary">提示词</Typography.Text>
              <div>{detail.prompt}</div>
            </div>
            {detail.provider && (
              <div>
                <Typography.Text type="secondary">Provider </Typography.Text>
                <Typography.Text code>{detail.provider}</Typography.Text>
              </div>
            )}
            {detail.resultUrl && <Image src={detail.resultUrl} width={160} style={{ borderRadius: 6 }} />}

            {diagnosis?.errorCode && (
              <div>
                <Typography.Text type="secondary">失败诊断</Typography.Text>
                <div>
                  <Tag color="error">{diagnosis.errorCode}</Tag>
                  <Typography.Text type="danger">{diagnosis.hint}</Typography.Text>
                </div>
                <div style={{ marginTop: 4 }}>
                  {diagnosis.retryable ? (
                    <Typography.Text type="warning">可重试</Typography.Text>
                  ) : (
                    <Typography.Text type="secondary">不可重试（需调整后再试）</Typography.Text>
                  )}
                </div>
              </div>
            )}

            <div>
              <Typography.Text type="secondary">尝试记录</Typography.Text>
              <div style={{ marginTop: 8 }}>
                {attemptsLoading ? (
                  <Spin />
                ) : !attempts || attempts.length === 0 ? (
                  <Empty description="暂无尝试记录" image={Empty.PRESENTED_IMAGE_SIMPLE} />
                ) : (
                  <Timeline
                    items={attempts.map((a: TaskAttempt) => {
                      const failed = a.status === 'FAILED'
                      const d = a.errorCode ? diagnosisOf(a.errorCode) : null
                      return {
                        color: a.status === 'SUCCEEDED' ? 'green' : failed ? 'red' : 'blue',
                        children: (
                          <div>
                            <Typography.Text strong>第 {a.attemptNo} 次</Typography.Text>
                            {a.latencyMs != null && (
                              <Typography.Text type="secondary"> · 耗时 {a.latencyMs} ms</Typography.Text>
                            )}
                            {a.httpStatus != null && (
                              <Typography.Text type="secondary"> · HTTP {a.httpStatus}</Typography.Text>
                            )}
                            <div style={{ marginTop: 2 }}>
                              {a.errorCode ? (
                                <Tag color={failed ? 'error' : 'default'}>{a.errorCode}</Tag>
                              ) : (
                                <Tag color={a.status === 'SUCCEEDED' ? 'success' : 'processing'}>
                                  {a.status === 'SUCCEEDED' ? '成功' : '执行中'}
                                </Tag>
                              )}
                              {a.requestId && (
                                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                                  req {a.requestId}
                                </Typography.Text>
                              )}
                            </div>
                            {d && (
                              <Typography.Text
                                type={d.retryable ? 'warning' : 'secondary'}
                                style={{ fontSize: 12 }}
                              >
                                {d.hint} · {d.retryable ? '可重试' : '不可重试'}
                              </Typography.Text>
                            )}
                          </div>
                        ),
                      }
                    })}
                  />
                )}
              </div>
            </div>
          </Space>
        )}
      </Drawer>

      <Modal
        title="新建生成任务"
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => form.submit()}
        confirmLoading={createMutation.isPending}
      >
        <Form
          form={form}
          layout="vertical"
          initialValues={{ type: 'IMAGE', count: 1, episodeNo: 1 }}
          onFinish={(v) => createMutation.mutate(v as any)}
        >
          <Form.Item name="dramaId" label="所属漫剧" rules={[{ required: true, message: '请选择漫剧' }]}>
            <Select
              placeholder="选择漫剧"
              options={(dramas?.records ?? []).map((d) => ({ value: d.id, label: d.title }))}
            />
          </Form.Item>
          <Form.Item name="type" label="类型">
            <Select options={[{ value: 'IMAGE', label: '图片（1 credit）' }, { value: 'VIDEO', label: '视频（5 credits）' }]} />
          </Form.Item>
          <Form.Item name="prompt" label="画面提示词" rules={[{ required: true, message: '请输入提示词' }]}>
            <Input.TextArea rows={3} placeholder="[国漫赛璐璐] 雨夜霓虹街头，冷调逆光，电影感构图" />
          </Form.Item>
          <Space style={{ width: '100%' }}>
            <Form.Item name="episodeNo" label="分集" style={{ flex: 1 }}>
              <InputNumber min={1} style={{ width: '100%' }} />
            </Form.Item>
            <Form.Item name="count" label="数量" style={{ flex: 1 }}>
              <InputNumber min={1} max={10} style={{ width: '100%' }} />
            </Form.Item>
          </Space>
        </Form>
      </Modal>
    </Space>
  )
}
