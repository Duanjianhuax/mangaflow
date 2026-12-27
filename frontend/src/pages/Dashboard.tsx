import { useMemo, useState } from 'react'
import { Col, Row, Segmented, Space, Spin, Table, Tag, Typography } from 'antd'
import { useQuery } from '@tanstack/react-query'
import { adApi } from '../api/services'
import Chart from '../components/Chart'
import type { PlatformStat } from '../api/types'

const money = (v?: number) => `¥${(v ?? 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`

export default function Dashboard() {
  const [days, setDays] = useState(7)
  const { data, isLoading } = useQuery({
    queryKey: ['dashboard', days],
    queryFn: () => adApi.dashboard(days),
  })

  const trendOption = useMemo(() => {
    const rows = data?.trend ?? []
    return {
      // 关闭入场动画：避免切页瞬间图表空白闪烁，也便于截图与低性能设备
      animation: false,
      tooltip: { trigger: 'axis' },
      legend: { data: ['消耗', '回收'], top: 0 },
      grid: { left: 8, right: 16, top: 36, bottom: 4, containLabel: true },
      xAxis: { type: 'category', data: rows.map((r) => r.date.slice(5)) },
      yAxis: { type: 'value', name: '元' },
      series: [
        {
          name: '消耗',
          type: 'line',
          smooth: true,
          areaStyle: { opacity: 0.12 },
          data: rows.map((r) => r.spend),
          itemStyle: { color: '#5b8def' },
        },
        {
          name: '回收',
          type: 'line',
          smooth: true,
          data: rows.map((r) => r.revenue),
          itemStyle: { color: '#2fb67c' },
        },
      ],
    } as any
  }, [data])

  const platformOption = useMemo(() => {
    const rows = data?.platforms ?? []
    return {
      animation: false,
      tooltip: { trigger: 'axis' },
      grid: { left: 8, right: 16, top: 24, bottom: 4, containLabel: true },
      xAxis: { type: 'category', data: rows.map((r) => r.platform) },
      yAxis: { type: 'value', name: 'ROI' },
      series: [
        {
          type: 'bar',
          barWidth: 34,
          data: rows.map((r) => r.roi),
          itemStyle: { color: '#7aa5f7', borderRadius: [6, 6, 0, 0] },
          label: { show: true, position: 'top', formatter: '{c}' },
        },
      ],
    } as any
  }, [data])

  const columns = [
    { title: '平台', dataIndex: 'platform' },
    { title: '消耗', dataIndex: 'spend', render: (v: number) => money(v) },
    { title: '回收', dataIndex: 'revenue', render: (v: number) => money(v) },
    {
      title: 'ROI',
      dataIndex: 'roi',
      render: (v: number) => <Tag color={v >= 1 ? 'green' : 'red'}>{v}</Tag>,
    },
    { title: '点击率', dataIndex: 'ctr', render: (v: number) => `${v}%` },
    { title: '转化率', dataIndex: 'cvr', render: (v: number) => `${v}%` },
    { title: '转化数', dataIndex: 'conversions' },
  ]

  if (isLoading || !data) {
    return (
      <div style={{ padding: 80, textAlign: 'center' }}>
        <Spin />
      </div>
    )
  }

  const kpi = data.kpi
  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={4} style={{ margin: 0 }}>
          投流数据看板
        </Typography.Title>
        <Segmented
          value={days}
          onChange={(v) => setDays(v as number)}
          options={[
            { label: '近 7 天', value: 7 },
            { label: '近 14 天', value: 14 },
            { label: '近 30 天', value: 30 },
          ]}
        />
      </Space>

      <div className="kpi-grid">
        <div className="kpi-card">
          <div className="label">消耗</div>
          <div className="value">{money(kpi.spend)}</div>
          <div className="extra">账户总花费</div>
        </div>
        <div className="kpi-card">
          <div className="label">回收</div>
          <div className="value">{money(kpi.revenue)}</div>
          <div className="extra">短剧付费 + 分账</div>
        </div>
        <div className="kpi-card">
          <div className="label">ROI</div>
          <div className="value" style={{ color: kpi.roi >= 1 ? '#2fb67c' : '#e05252' }}>
            {kpi.roi}
          </div>
          <div className="extra">回收 / 消耗</div>
        </div>
        <div className="kpi-card">
          <div className="label">转化数</div>
          <div className="value">{kpi.conversions.toLocaleString()}</div>
          <div className="extra">付费 / 激活</div>
        </div>
        <div className="kpi-card">
          <div className="label">转化成本</div>
          <div className="value">{money(kpi.cpa)}</div>
          <div className="extra">CPA</div>
        </div>
        <div className="kpi-card">
          <div className="label">点击率 / CPM</div>
          <div className="value">{kpi.ctr}%</div>
          <div className="extra">CPM {money(kpi.cpm)}</div>
        </div>
      </div>

      <Row gutter={16}>
        <Col xs={24} lg={14}>
          <div className="panel">
            <Typography.Text strong>消耗 vs 回收趋势</Typography.Text>
            <Chart option={trendOption} height={300} />
          </div>
        </Col>
        <Col xs={24} lg={10}>
          <div className="panel">
            <Typography.Text strong>平台 ROI 对比</Typography.Text>
            <Chart option={platformOption} height={300} />
          </div>
        </Col>
      </Row>

      <div className="panel">
        <Typography.Text strong style={{ display: 'block', marginBottom: 12 }}>
          渠道明细
        </Typography.Text>
        <Table<PlatformStat>
          rowKey="platform"
          size="small"
          pagination={false}
          scroll={{ x: 860 }}
          columns={columns as any}
          dataSource={data.platforms}
        />
      </div>
    </Space>
  )
}
