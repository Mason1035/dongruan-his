/**
 * 东软云医疗 3.0 · 管理端运营大屏数据契约
 *
 * 单位与空值约定：
 * - 所有金额字段均以「整数分（Fen）」传入（例如 22880 表示 ¥228.80，退款/净额可为负）。
 * - 所有时长字段均以「分钟（Minutes）」传入（无法计算或无样本时传 null）。
 * - 到诊率、爽约率、完诊率、异常占比等比率统一由组件根据分子/分母计数字段实时计算，
 *   分母为 0 时 UI 展示「—」，不出现 NaN 或 Infinity。
 * - 本模块不依赖 Pinia / Axios，示例 JSON 仅位于交付目录 samples/ 下，严禁打包进业务运行路径。
 */

export type AnomalySeverity = 'HIGH' | 'MEDIUM' | 'LOW'

export type AnomalyCategory =
  | 'HIGH_FREQUENCY'
  | 'DUPLICATE_REFUND'
  | 'LARGE_AMOUNT'
  | 'POST_DISPENSE_RETURN'
  | 'NO_SHOW_EXPIRED_REFUND'
  | 'OTHER'

/** 顶层汇总指标 */
export interface OperationsSummary {
  /** 门诊总人次（含已预约/候诊/接诊/结诊，不含已退号；用于显示规模） */
  totalVisits: number
  /** 已结诊人次 */
  finishedVisits: number
  /** 应到诊总人次（到诊率与爽约率的统一分母；可能为 0） */
  scheduledVisits: number
  /** 实际到诊人次（已报到/叫号/接诊/结诊；用于计算到诊率 = arrivedVisits / scheduledVisits） */
  arrivedVisits: number
  /** 爽约人次（NO_SHOW；用于计算爽约率 = noShowVisits / scheduledVisits） */
  noShowVisits: number
  /** 已退号人次 */
  cancelledVisits: number
  /** 总收款（整数分，>= 0） */
  grossRevenueFen: number
  /** 总退款（整数分，>= 0，绝对值） */
  refundTotalFen: number
  /** 净收金额（整数分 = grossRevenueFen - refundTotalFen，可为负） */
  netRevenueFen: number
  /** 挂号与医嘱总交易笔数（供退款异常占比参考，可为 0） */
  totalTransactions: number
  /** 较上一周期的门诊人次变化率（可选，百分比数值如 8.5 表示 +8.5%，不可比时传 null） */
  visitDeltaPct?: number | null
  /** 较上一周期的净收变化率（可选，百分比数值如 -3.2 表示 -3.2%，不可比时传 null） */
  revenueDeltaPct?: number | null
}

/** 候诊时长分布桶 */
export interface WaitBucket {
  /** 区间标签，例如 "0–15 分钟"、"15–30 分钟"、"30–60 分钟"、"60 分钟以上" */
  label: string
  /** 落入该区间的患者人次 */
  count: number
}

/** 候诊时长统计（单位：分钟） */
export interface WaitTimeStats {
  /** 参与统计的有效候诊样本数（为 0 时各项时长应显示「—」） */
  sampleCount: number
  /** 平均候诊时长（分钟），无样本传 null */
  avgMinutes: number | null
  /** P90 候诊时长（分钟），无样本传 null */
  p90Minutes: number | null
  /** 中位数候诊时长（分钟，可选），无样本传 null */
  medianMinutes?: number | null
  /** 最长候诊时长（分钟，可选），无样本传 null */
  maxMinutes?: number | null
  /** 候诊时长分布（可选） */
  buckets?: WaitBucket[]
}

/** 每日趋势数据点 */
export interface DailyOperationPoint {
  /** 日期 ISO 字符串，如 "2026-12-26" */
  day: string
  /** 当日门诊人次 */
  visits: number
  /** 当日实到人次 */
  arrivedVisits: number
  /** 当日爽约人次 */
  noShowVisits: number
  /** 当日净收（整数分，可为负） */
  netRevenueFen: number
  /** 当日平均候诊时长（分钟），无样本传 null */
  avgWaitMinutes: number | null
}

/** 科室运营指标 */
export interface DepartmentMetric {
  departmentId: number | string
  departmentName: string
  visits: number
  /** 应到诊分母 */
  scheduledVisits: number
  arrivedVisits: number
  noShowVisits: number
  finishedVisits: number
  /** 科室净收（整数分） */
  netRevenueFen: number
  /** 科室退款（整数分，>= 0） */
  refundTotalFen: number
  /** 平均候诊时长（分钟），无样本传 null */
  avgWaitMinutes: number | null
}

/** 医生工作量明细 */
export interface DoctorWorkload {
  doctorId: number | string
  doctorName: string
  departmentName: string
  title?: string
  /** 接诊/挂号人次 */
  visits: number
  /** 已结诊人次（完诊率分子） */
  finishedVisits: number
  /** 应到诊分母（用于完诊率/到诊率，可能为 0） */
  scheduledVisits: number
  /** 爽约人次 */
  noShowVisits: number
  /** 平均候诊时长（分钟），无样本传 null */
  avgWaitMinutes: number | null
  /** 关联净收（整数分） */
  netRevenueFen: number
}

/** 药品消耗明细 */
export interface DrugConsumptionItem {
  drugId: number | string
  drugCode?: string
  drugName: string
  /** 规格，如 "12 片/盒" */
  spec?: string
  /** 包装单位，如 "盒"、"瓶" */
  unit: string
  /** 发放数量（>= 0） */
  dispensedQty: number
  /** 退药数量（>= 0） */
  returnedQty: number
  /** 净消耗数量（dispensedQty - returnedQty，可为负或 0） */
  netQty: number
  /** 净消耗金额（整数分） */
  netAmountFen: number
  /** 当前可用库存（可选） */
  availableQty?: number
  /** 预警标记（可选）：低库存或近效期 */
  stockAlert?: 'LOW_STOCK' | 'EXPIRING_SOON' | 'EXPIRED' | null
}

/** 退款汇总 */
export interface RefundSummary {
  /** 退款总笔数 */
  refundCount: number
  /** 退款总金额（整数分，>= 0） */
  refundTotalFen: number
  /** 被标记为异常的退款笔数 */
  anomalyCount: number
  /** 异常退款总金额（整数分，>= 0） */
  anomalyTotalFen: number
}

/** 单条退款异常记录（脱敏运营视角，不含患者隐私姓名或病历正文） */
export interface RefundAnomalyItem {
  id: string
  category: AnomalyCategory
  severity: AnomalySeverity
  /** 简洁标题，如 "单笔大额退费" */
  title: string
  /** 涉及科室或岗位 */
  unitName: string
  /** 发生日期时间（ISO 或可读字符串） */
  occurredAt: string
  /** 异常涉及笔数 */
  count: number
  /** 异常涉及金额（整数分，>= 0） */
  amountFen: number
  /** 简要脱敏说明 */
  reason: string
}

/** 运营大屏唯一输入契约 */
export interface OperationsReport {
  /** 报表标题（可选，默认「门诊运营分析」） */
  title?: string
  /** 统计周期起止（ISO 日期，如 "2026-12-20"） */
  periodStart: string
  periodEnd: string
  /** 报表生成时间（ISO 字符串） */
  generatedAt: string
  /** 可选院区/数据范围提示 */
  scopeLabel?: string
  summary: OperationsSummary
  waitTime: WaitTimeStats
  dailyTrend: DailyOperationPoint[]
  departments: DepartmentMetric[]
  doctors: DoctorWorkload[]
  drugs: DrugConsumptionItem[]
  refunds: RefundSummary
  refundAnomalies: RefundAnomalyItem[]
}
