<script setup lang="ts">
import { computed } from 'vue'
import { taskStatusMeta, waitReasonLabel, WAIT_MODE_ORDER } from '@/utils/labels'

const props = withDefaults(
  defineProps<{
    byStatus?: Record<string, number> | null
    waitReasons?: Record<string, number> | null
    activeByType?: Record<string, number> | null
    activeTotal?: number
    queueDepth?: number
    queuedByTeam?: Record<string, number> | null
    activeByTeam?: Record<string, number> | null
    teamNames?: Record<string, string> | null
    compact?: boolean
  }>(),
  {
    byStatus: () => ({}),
    waitReasons: () => ({}),
    activeByType: () => ({}),
    activeTotal: 0,
    queueDepth: 0,
    queuedByTeam: null,
    activeByTeam: null,
    teamNames: null,
    compact: false,
  },
)

const STATUS_ORDER = ['QUEUED', 'WAITING', 'RUNNING', 'SUCCESS', 'FAILED', 'TIMEOUT', 'CANCELLED', 'INTERRUPTED']

const statusRows = computed(() => {
  const map = props.byStatus ?? {}
  const keys = Array.from(new Set([...STATUS_ORDER, ...Object.keys(map)]))
  return keys.map((key) => ({ key, label: taskStatusMeta(key).label, count: map[key] ?? 0 }))
})

const maxStatus = computed(() => Math.max(1, ...statusRows.value.map((row) => row.count)))

const waitRows = computed(() => {
  const map = props.waitReasons ?? {}
  const keys = Array.from(new Set([...WAIT_MODE_ORDER, ...Object.keys(map)]))
  const rows = keys.map((key) => ({ key, label: waitReasonLabel(key), count: map[key] ?? 0 }))
  return rows.filter((row) => row.count > 0 || WAIT_MODE_ORDER.includes(row.key))
})

const maxWait = computed(() => Math.max(1, ...waitRows.value.map((row) => row.count)))

const readActive = computed(() => props.activeByType?.READ ?? 0)
const writeActive = computed(() => props.activeByType?.WRITE ?? 0)

const teamRows = computed(() => {
  const queued = props.queuedByTeam ?? {}
  const active = props.activeByTeam ?? {}
  const ids = Array.from(new Set([...Object.keys(queued), ...Object.keys(active)]))
  return ids
    .map((id) => ({
      id,
      name: props.teamNames?.[id] ?? `团队 #${id}`,
      queued: queued[id] ?? 0,
      active: active[id] ?? 0,
    }))
    .sort((a, b) => b.queued + b.active - (a.queued + a.active))
})

function barTone(key: string): string {
  const tone = taskStatusMeta(key).tone
  if (tone === 'green') return '#2f7d4f'
  if (tone === 'blue') return '#2c4a7a'
  if (tone === 'amber') return '#b7791f'
  if (tone === 'red') return '#a3221a'
  if (tone === 'purple') return '#5c3a8f'
  return '#8a8578'
}
</script>

<template>
  <div class="queue-board">
    <div class="qb-top">
      <div class="qb-metric">
        <span class="qb-metric-label">队列深度</span>
        <span class="qb-metric-value">{{ queueDepth }}</span>
      </div>
      <div class="qb-metric">
        <span class="qb-metric-label">活跃总数</span>
        <span class="qb-metric-value">{{ activeTotal }}</span>
      </div>
      <div class="qb-metric">
        <span class="qb-metric-label">READ 活跃</span>
        <span class="qb-metric-value tone-blue">{{ readActive }}</span>
      </div>
      <div class="qb-metric">
        <span class="qb-metric-label">WRITE 活跃</span>
        <span class="qb-metric-value tone-amber">{{ writeActive }}</span>
      </div>
    </div>

    <div class="qb-section">
      <div class="qb-section-title">任务状态分布</div>
      <div class="qb-bars">
        <div v-for="row in statusRows" :key="row.key" class="qb-bar-row">
          <span class="qb-bar-label">{{ row.label }}</span>
          <div class="qb-bar-track">
            <div
              class="qb-bar-fill"
              :style="{ width: `${row.count === 0 ? 0 : Math.max(4, (row.count / maxStatus) * 100)}%`, background: barTone(row.key) }"
            />
          </div>
          <span class="qb-bar-count">{{ row.count }}</span>
        </div>
      </div>
    </div>

    <div class="qb-section">
      <div class="qb-section-title">等待原因分布（仅排队中任务）</div>
      <div class="qb-bars">
        <div v-for="row in waitRows" :key="row.key" class="qb-bar-row">
          <span class="qb-bar-label">{{ row.label }}</span>
          <div class="qb-bar-track">
            <div
              class="qb-bar-fill wait"
              :style="{ width: `${row.count === 0 ? 0 : Math.max(4, (row.count / maxWait) * 100)}%` }"
            />
          </div>
          <span class="qb-bar-count">{{ row.count }}</span>
        </div>
      </div>
    </div>

    <div v-if="!compact && teamRows.length > 0" class="qb-section">
      <div class="qb-section-title">各团队排队 / 活跃</div>
      <div class="qb-team-grid">
        <div v-for="row in teamRows" :key="row.id" class="qb-team-chip">
          <span class="qb-team-name">{{ row.name }}</span>
          <span class="tag queued">排队 {{ row.queued }}</span>
          <span class="tag active">活跃 {{ row.active }}</span>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.queue-board {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.qb-top {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.qb-metric {
  padding: 8px 12px;
  border-radius: var(--dwm-radius);
  background: var(--dwm-panel-alt);
  border: 1px solid var(--dwm-border);
  display: flex;
  flex-direction: column;
}

.qb-metric-label {
  font-family: var(--dwm-font-mono);
  font-size: 11px;
  letter-spacing: 0.04em;
  color: var(--dwm-text-muted);
}

.qb-metric-value {
  font-family: var(--dwm-font-display);
  font-size: 23px;
  font-weight: 700;
  line-height: 1.3;
}

.qb-metric-value.tone-blue {
  color: #2c4a7a;
}

.qb-metric-value.tone-amber {
  color: #8a5600;
}

.qb-section-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--dwm-text-secondary);
  margin-bottom: 6px;
}

.qb-bars {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.qb-bar-row {
  display: grid;
  grid-template-columns: 92px 1fr 40px;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
}

.qb-bar-label {
  color: var(--dwm-text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.qb-bar-track {
  height: 12px;
  background: #e9e1d0;
  border-radius: 3px;
  overflow: hidden;
}

.qb-bar-fill {
  height: 100%;
  border-radius: 3px;
  transition: width 0.25s ease;
}

.qb-bar-fill.wait {
  background: repeating-linear-gradient(135deg, #b7791f 0 6px, #d9a53a 6px 12px);
}

.qb-bar-count {
  text-align: right;
  font-family: var(--dwm-font-mono);
  font-weight: 600;
}

.qb-team-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.qb-team-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 8px;
  border-radius: 5px;
  background: var(--dwm-panel-alt);
  border: 1px solid var(--dwm-border);
  font-size: 12px;
}

.qb-team-name {
  font-weight: 600;
}

.tag {
  padding: 0 6px;
  border-radius: 3px;
  font-size: 11px;
  line-height: 18px;
}

.tag.queued {
  background: #fbf1d8;
  color: #6f4a00;
}

.tag.active {
  background: #e9eef6;
  color: #22364f;
}
</style>
