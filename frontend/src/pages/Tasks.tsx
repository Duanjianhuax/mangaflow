import { useState } from 'react'
import {
  Button,
  Form,
  Image,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
  Typography,
  message,
} from 'antd'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { dramaApi, taskApi } from '../api/services'
import type { GenTask } from '../api/types'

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

export default function Tasks() {
  const [page, setPage] = useState(1)
  const [status, setStatus] = useState<string | undefined>()
  const [open, setOpen] = useState(false)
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
      width: 180,
      ellipsis: true,
      render: (v: string) => (v ? <Typography.Text type="danger">{v}</Typography.Text> : '-'),
    },
    {
      title: '操作',
      width: 150,
      render: (_: unknown, row: GenTask) => (
        <Space size={4}>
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
          scroll={{ x: 1200 }}
          pagination={{ current: page, pageSize: 10, total: data?.total ?? 0, onChange: setPage }}
        />
      </div>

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
