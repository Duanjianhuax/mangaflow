import { Avatar, Dropdown, Layout, Menu, Space, Tag, Typography } from 'antd'
import {
  BarChartOutlined,
  BulbOutlined,
  ExperimentOutlined,
  LogoutOutlined,
  PlayCircleOutlined,
  UserOutlined,
} from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Outlet, useLocation, useNavigate } from 'react-router-dom'
import { metaApi } from '../api/services'
import { useAuthStore } from '../store/auth'

const { Sider, Header, Content } = Layout

const MENUS = [
  { key: '/dashboard', icon: <BarChartOutlined />, label: '投流看板' },
  { key: '/dramas', icon: <ExperimentOutlined />, label: '漫剧项目' },
  { key: '/tasks', icon: <PlayCircleOutlined />, label: '生产任务' },
  { key: '/assistant', icon: <BulbOutlined />, label: 'AI 运营助手' },
]

export default function AppLayout() {
  const navigate = useNavigate()
  const location = useLocation()
  const user = useAuthStore((s) => s.user)
  const logout = useAuthStore((s) => s.logout)

  // 图像链路是否 mock：读后端运行时 meta（诚实表达「文本真、图像 mock」混合态），
  // 不靠构建期 VITE_IMAGE_DEMO——否则接了真上游忘重建前端会挂假横幅。
  const { data: meta } = useQuery({ queryKey: ['meta'], queryFn: metaApi.get, staleTime: 5 * 60_000 })
  const imageDemo = meta?.imageProvider === 'mock'

  const selected = MENUS.find((m) => location.pathname.startsWith(m.key))?.key ?? '/dashboard'

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider width={208} theme="light" style={{ borderRight: '1px solid #e8ecf4' }}>
        <div style={{ padding: '22px 20px 16px' }}>
          <div className="brand">
            MangaFlow
            <small>AI 漫剧生产 · 投流一体化</small>
          </div>
        </div>
        <Menu
          mode="inline"
          selectedKeys={[selected]}
          items={MENUS}
          style={{ borderInlineEnd: 'none' }}
          onClick={({ key }) => navigate(key)}
        />
      </Sider>
      <Layout>
        <Header
          style={{
            background: '#fff',
            borderBottom: '1px solid #e8ecf4',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'flex-end',
            paddingInline: 24,
            height: 60,
          }}
        >
          <Space size={16}>
            {imageDemo && (
              <Tag color="orange" style={{ marginInlineEnd: 0 }}>
                演示模式 · 未接真实图像模型
              </Tag>
            )}
            <Tag color="blue" style={{ marginInlineEnd: 0 }}>
              {user?.role === 'ADMIN' ? '管理员' : user?.role === 'BUYER' ? '投流优化师' : '分镜制作人'}
            </Tag>
            <Dropdown
              menu={{
                items: [
                  {
                    key: 'logout',
                    icon: <LogoutOutlined />,
                    label: '退出登录',
                    onClick: () => {
                      logout()
                      navigate('/login')
                    },
                  },
                ],
              }}
            >
              <Space style={{ cursor: 'pointer' }}>
                <Avatar size="small" icon={<UserOutlined />} style={{ background: '#5b8def' }} />
                <Typography.Text>{user?.nickname ?? user?.username}</Typography.Text>
              </Space>
            </Dropdown>
          </Space>
        </Header>
        <Content style={{ padding: 24 }}>
          <Outlet />
        </Content>
      </Layout>
    </Layout>
  )
}
