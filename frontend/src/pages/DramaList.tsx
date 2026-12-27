import { useState } from 'react'
import {
  Button,
  Form,
  Input,
  Modal,
  Select,
  Space,
  Table,
  Tag,
  Typography,
  message,
} from 'antd'
import { PlusOutlined, RocketOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { dramaApi } from '../api/services'
import type { Drama } from '../api/types'

const STATUS_COLOR: Record<string, string> = {
  DRAFT: 'default',
  WRITING: 'blue',
  PRODUCING: 'purple',
  LAUNCHED: 'green',
}
const STATUS_LABEL: Record<string, string> = {
  DRAFT: '草稿',
  WRITING: '编剧',
  PRODUCING: '制作中',
  LAUNCHED: '已上线',
}

export default function DramaList() {
  const [page, setPage] = useState(1)
  const [keyword, setKeyword] = useState('')
  const [open, setOpen] = useState(false)
  const [form] = Form.useForm()
  const navigate = useNavigate()
  const qc = useQueryClient()

  const { data, isLoading } = useQuery({
    queryKey: ['dramas', page, keyword],
    queryFn: () => dramaApi.page({ page, size: 8, keyword: keyword || undefined }),
  })

  const createMutation = useMutation({
    mutationFn: dramaApi.create,
    onSuccess: (d: Drama) => {
      message.success(`《${d.title}》创建成功`)
      setOpen(false)
      form.resetFields()
      qc.invalidateQueries({ queryKey: ['dramas'] })
      navigate(`/dramas/${d.id}`)
    },
    onError: (e: Error) => message.error(e.message),
  })

  const columns = [
    {
      title: '剧名',
      dataIndex: 'title',
      render: (title: string, row: Drama) => (
        <Space>
          <img
            src={row.coverUrl}
            alt=""
            style={{ width: 34, height: 46, objectFit: 'cover', borderRadius: 6 }}
          />
          <a onClick={() => navigate(`/dramas/${row.id}`)}>{title}</a>
        </Space>
      ),
    },
    { title: '题材', dataIndex: 'genre', width: 90 },
    { title: '画风', dataIndex: 'style', width: 130 },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (s: string) => <Tag color={STATUS_COLOR[s]}>{STATUS_LABEL[s] ?? s}</Tag>,
    },
    { title: '剧本版本', dataIndex: 'scriptCount', width: 90 },
    { title: '生产任务', dataIndex: 'taskCount', width: 90 },
    { title: '更新时间', dataIndex: 'updatedAt', width: 170 },
    {
      title: '操作',
      width: 140,
      render: (_: unknown, row: Drama) => (
        <Button
          type="link"
          size="small"
          icon={<RocketOutlined />}
          onClick={() => navigate(`/dramas/${row.id}`)}
        >
          进工作台
        </Button>
      ),
    },
  ]

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={4} style={{ margin: 0 }}>
          漫剧项目
        </Typography.Title>
        <Space>
          <Input.Search
            allowClear
            placeholder="搜索剧名"
            style={{ width: 220 }}
            onSearch={(v) => {
              setPage(1)
              setKeyword(v)
            }}
          />
          <Button type="primary" icon={<PlusOutlined />} onClick={() => setOpen(true)}>
            新建漫剧
          </Button>
        </Space>
      </Space>

      <div className="panel">
        <Table<Drama>
          rowKey="id"
          loading={isLoading}
          columns={columns as any}
          dataSource={data?.records ?? []}
          scroll={{ x: 1000 }}
          pagination={{
            current: page,
            pageSize: 8,
            total: data?.total ?? 0,
            onChange: setPage,
          }}
        />
      </div>

      <Modal
        title="新建漫剧"
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => form.submit()}
        confirmLoading={createMutation.isPending}
        okText="创建并进入工作台"
      >
        <Form
          form={form}
          layout="vertical"
          initialValues={{ genre: '都市', style: '国漫赛璐璐' }}
          onFinish={(v) => createMutation.mutate(v)}
        >
          <Form.Item name="title" label="剧名" rules={[{ required: true, message: '请输入剧名' }]}>
            <Input placeholder="例如：重生之我在顶楼签合同" maxLength={60} />
          </Form.Item>
          <Form.Item name="genre" label="题材">
            <Select
              options={['都市', '玄幻', '悬疑', '甜宠', '逆袭'].map((g) => ({ value: g, label: g }))}
            />
          </Form.Item>
          <Form.Item name="style" label="画风">
            <Select
              options={['国漫赛璐璐', '韩系厚涂', '日系线稿'].map((g) => ({ value: g, label: g }))}
            />
          </Form.Item>
          <Form.Item name="synopsis" label="一句话梗概">
            <Input.TextArea rows={3} placeholder="主角是谁、遇到什么冲突、钩子是什么" />
          </Form.Item>
        </Form>
      </Modal>
    </Space>
  )
}
