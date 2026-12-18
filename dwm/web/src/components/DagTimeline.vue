<script setup lang="ts">
import { computed } from 'vue'
import type { TimelineView } from '@/types/api'
import { formatDurationMs, formatTime, formatTimeShort, parseTime } from '@/utils/format'
import { dagNodeStatusMeta } from '@/utils/labels'

const props = defineProps<{
  timeline: TimelineView | null
  nowMs?: number
}>()

interface TimelineRow {
  nodeId: number
  name: string
  status: string
  statusLabel: string
  attempt: number
  taskId: number | null
  error: string | null
  skipReason: string | null
  barColor: string
  queuedStyle: Record<string, string> | null
  runningStyle: Record<string, string> | null
  queuedText: string
  runningText: string
  totalText: string
}

const TICKS = 5

function statusColor(status: string): string {
  switch (status.toUpperCase()) {
    case 'SUCCESS':
      return '#16a34a'
    case 'FAILED':
      return '#dc2626'
    case 'RUNNING':
      return '#2563eb'
    case 'QUEUED':
      return '#d97706'
    case 'INTERRUPTED':
      return '#7c3aed'
    case 'CANCELLED':
      return '#64748b'
    case 'SKIPPED':
      return '#94a3b8'
    case 'BLOCKED':
      return '#d97706'
    default:
      return '#cbd5e1'
  }
}

const model = computed(() => {
  const view = props.timeline
  const entries = view?.entries ?? []
  const now = props.nowMs ?? Date.now()
  const activeStatuses = new Set(['QUEUED', 'RUNNING', 'PENDING', 'BLOCKED'])

  let min = Number.POSITIVE_INFINITY
  let max = Number.NEGATIVE_INFINITY
  const consider = (value: string | null | undefined): number | null => {
    const date = parseTime(value)
    if (!date) return null
    const ms = date.getTime()
    if (ms < min) min = ms
    if (ms > max) max = ms
    return ms
  }

  consider(view?.startedAt)
  consider(view?.finishedAt)
  for (const entry of entries) {
    consider(entry.queuedAt)
    consider(entry.startedAt)
    consider(entry.finishedAt)
  }
  const hasActive = entries.some((e) => activeStatuses.has((e.status ?? '').toUpperCase())) || view?.status === 'PAUSED'
  if (hasActive) max = Math.max(max, now)
  if (!Number.isFinite(min) || !Number.isFinite(max)) {
    min = now - 1000
    max = now
  }
  if (max <= min) max = min + 1000
  const span = max - min

  const pct = (ms: number): number => Math.min(100, Math.max(0, ((ms - min) / span) * 100))
  const style = (startMs: number, endMs: number): Record<string, string> => {
    const left = pct(startMs)
    const width = Math.max(0.6, pct(endMs) - left)
    return { left: `${left}%`, width: `${Math.min(width, 100 - left)}%` }
  }

  const rows: TimelineRow[] = entries.map((entry) => {
    const queued = parseTime(entry.queuedAt)?.getTime() ?? null
    const started = parseTime(entry.startedAt)?.getTime() ?? null
    const finishedRaw = parseTime(entry.finishedAt)?.getTime() ?? null
    const status = (entry.status ?? '').toUpperCase()
    const isActive = status === 'QUEUED' || status === 'RUNNING'
    const finished = finishedRaw ?? (isActive ? now : null)

    let queuedStyle: Record<string, string> | null = null
    let queuedText = ''
    if (queued !== null) {
      const queuedEnd = started ?? finished ?? queued
      if (queuedEnd > queued) {
        queuedStyle = style(queued, queuedEnd)
        queuedText = `排队 ${formatDurationMs(queuedEnd - queued)}`
      }
    }

    let runningStyle: Record<string, string> | null = null
    let runningText = ''
    if (started !== null) {
      const runningEnd = finished ?? now
      if (runningEnd >= started) {
        runningStyle = style(started, runningEnd)
        runningText = `${status === 'RUNNING' ? '执行中' : '执行'} ${formatDurationMs(runningEnd - started)}`
      }
    } else if (status !== 'PENDING' && status !== 'BLOCKED' && queued !== null && finished !== null && finished > queued) {
      // 未真正启动（例如排队中被取消/跳过）：用状态色展示整段等待
      runningStyle = style(queued, finished)
      runningText = `等待 ${formatDurationMs(finished - queued)}`
    }

    const totalStart = queued ?? started
    const totalText =
      totalStart !== null && finished !== null && finished >= totalStart ? formatDurationMs(finished - totalStart) : '—'

    return {
      nodeId: entry.nodeId,
      name: entry.name,
      status,
      statusLabel: dagNodeStatusMeta(status).label,
      attempt: entry.attempt,
      taskId: entry.taskId,
      error: entry.error,
      skipReason: entry.skipReason,
      barColor: statusColor(status),
      queuedStyle,
      runningStyle,
      queuedText,
      runningText,
      totalText,
    }
  })

  const ticks = Array.from({ length: TICKS }, (_, i) => {
    const ms = min + (span * i) / (TICKS - 1)
    return { left: `${(i / (TICKS - 1)) * 100}%`, label: formatTimeShort(new Date(ms).toISOString()) }
  })

  return {
    rows,
    ticks,
    rangeText: `${formatTime(new Date(min).toISOString())} ~ ${formatTime(new Date(max).toISOString())}`,
    hasEntries: entries.length > 0,
  }
})
</script>

<template>
  <div class="timeline">
    <div v-if="!model.hasEntries" class="timeline-empty">暂无节点时间线数据</div>
    <template v-else>
      <div class="timeline-range">
        <span>时间范围：{{ model.rangeText }}</span>
        <span class="legend">
          <span class="lg"><i class="lg-box lg-queued" /> 排队区间</span>
          <span class="lg"><i class="lg-box lg-running" /> 执行区间（按状态着色）</span>
        </span>
      </div>
      <div class="timeline-axis">
        <div class="axis-label-col" />
        <div class="axis-track">
          <span v-for="tick in model.ticks" :key="tick.left" class="axis-tick" :style="{ left: tick.left }">{{ tick.label }}</span>
        </div>
      </div>
      <div v-for="row in model.rows" :key="row.nodeId" class="timeline-row">
        <div class="row-label">
          <div class="row-name" :title="row.name">{{ row.name }}</div>
          <div class="row-meta">
            <span class="row-status" :style="{ color: row.barColor }">{{ row.statusLabel }}</span>
            <span v-if="row.attempt > 0">· attempt {{ row.attempt }}</span>
            <span v-if="row.taskId">· #{{ row.taskId }}</span>
          </div>
        </div>
        <div class="row-track">
          <span v-for="tick in model.ticks" :key="tick.left" class="grid-line" :style="{ left: tick.left }" />
          <el-tooltip
            v-if="row.queuedStyle"
            :content="`${row.name} · ${row.queuedText}`"
            placement="top"
            :show-after="120"
          >
            <div class="bar bar-queued" :style="row.queuedStyle" />
          </el-tooltip>
          <el-tooltip
            v-if="row.runningStyle"
            :content="`${row.name} · ${row.runningText} · 状态 ${row.statusLabel}`"
            placement="top"
            :show-after="120"
          >
            <div class="bar bar-running" :style="{ ...row.runningStyle, background: row.barColor }" />
          </el-tooltip>
        </div>
        <div class="row-duration">{{ row.totalText }}</div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.timeline {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12.5px;
}

.timeline-empty {
  padding: 24px;
  text-align: center;
  color: var(--dwm-text-muted);
}

.timeline-range {
  display: flex;
  justify-content: space-between;
  color: var(--dwm-text-secondary);
  font-size: 12px;
  margin-bottom: 2px;
}

.legend {
  display: inline-flex;
  gap: 12px;
}

.lg {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.lg-box {
  width: 16px;
  height: 8px;
  border-radius: 2px;
  display: inline-block;
}

.lg-queued {
  background: #fde68a;
}

.lg-running {
  background: linear-gradient(90deg, #16a34a, #2563eb);
}

.timeline-axis {
  display: flex;
  align-items: flex-end;
  height: 20px;
}

.axis-label-col {
  flex: 0 0 196px;
}

.axis-track {
  position: relative;
  flex: 1;
  height: 100%;
  border-bottom: 1px solid var(--dwm-border-strong);
  margin-right: 70px;
}

.axis-tick {
  position: absolute;
  bottom: 3px;
  transform: translateX(-50%);
  font-size: 11px;
  color: var(--dwm-text-muted);
  white-space: nowrap;
}

.axis-tick:first-child {
  transform: translateX(0);
}

.axis-tick:last-child {
  transform: translateX(-100%);
}

.timeline-row {
  display: flex;
  align-items: center;
  min-height: 36px;
  border-bottom: 1px dashed var(--dwm-border);
}

.row-label {
  flex: 0 0 196px;
  padding-right: 10px;
  overflow: hidden;
}

.row-name {
  font-weight: 600;
  font-size: 12.5px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.row-meta {
  font-size: 11px;
  color: var(--dwm-text-muted);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.row-status {
  font-weight: 700;
}

.row-track {
  position: relative;
  flex: 1;
  height: 28px;
  margin-right: 70px;
}

.grid-line {
  position: absolute;
  top: 0;
  bottom: 0;
  width: 1px;
  background: #eef2f7;
}

.bar {
  position: absolute;
  top: 7px;
  height: 14px;
  border-radius: 4px;
  min-width: 3px;
  transition: filter 0.12s ease;
  cursor: default;
}

.bar:hover {
  filter: brightness(1.08);
}

.bar-queued {
  top: 11px;
  height: 6px;
  background: #fde68a;
  border: 1px solid #f59e0b;
  opacity: 0.9;
}

.bar-running {
  box-shadow: inset 0 0 0 1px rgba(0, 0, 0, 0.08);
}

.row-duration {
  flex: 0 0 64px;
  text-align: right;
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: 11.5px;
  color: var(--dwm-text-secondary);
  white-space: nowrap;
}
</style>
