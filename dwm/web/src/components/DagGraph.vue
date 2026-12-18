<script setup lang="ts">
import { computed } from 'vue'
import type { GraphEdgeView, GraphNodeView } from '@/types/api'
import { dagNodeStatusMeta } from '@/utils/labels'

const props = withDefaults(
  defineProps<{
    nodes: GraphNodeView[]
    edges: GraphEdgeView[]
    selectedNodeId?: number | null
  }>(),
  { selectedNodeId: null },
)

const emit = defineEmits<{
  (e: 'select', nodeId: number): void
}>()

const NODE_W = 178
const NODE_H = 70
const GAP_X = 70
const GAP_Y = 26
const PAD = 24

interface PositionedNode {
  node: GraphNodeView
  x: number
  y: number
  layer: number
}

interface PositionedEdge {
  key: string
  path: string
  dimmed: boolean
}

function statusColors(status: string): { fill: string; stroke: string; text: string; dashed: boolean } {
  switch (status.toUpperCase()) {
    case 'SUCCESS':
      return { fill: '#e8f8ee', stroke: '#16a34a', text: '#166534', dashed: false }
    case 'FAILED':
      return { fill: '#fdeceb', stroke: '#dc2626', text: '#991b1b', dashed: false }
    case 'RUNNING':
      return { fill: '#e8f1ff', stroke: '#2563eb', text: '#1e40af', dashed: false }
    case 'QUEUED':
      return { fill: '#fff7e0', stroke: '#d97706', text: '#92400e', dashed: false }
    case 'BLOCKED':
      return { fill: '#fff7e0', stroke: '#d97706', text: '#92400e', dashed: true }
    case 'SKIPPED':
      return { fill: '#f1f3f6', stroke: '#94a3b8', text: '#64748b', dashed: true }
    case 'CANCELLED':
      return { fill: '#f1f3f6', stroke: '#64748b', text: '#475569', dashed: true }
    case 'INTERRUPTED':
      return { fill: '#f3ecff', stroke: '#7c3aed', text: '#5b21b6', dashed: false }
    default:
      return { fill: '#ffffff', stroke: '#94a3b8', text: '#475467', dashed: false }
  }
}

const layout = computed(() => {
  const nodes = props.nodes ?? []
  const edges = props.edges ?? []
  const layerByNode = new Map<number, number>()
  const idSet = new Set(nodes.map((n) => n.nodeId))

  for (const node of nodes) layerByNode.set(node.nodeId, 0)

  // Kahn 拓扑排序 + 最长路径分层；若存在环（理论上后端已校验）剩余节点按 topoSeq 兜底
  const indegree = new Map<number, number>()
  const outgoing = new Map<number, number[]>()
  for (const node of nodes) {
    indegree.set(node.nodeId, 0)
    outgoing.set(node.nodeId, [])
  }
  for (const edge of edges) {
    if (!idSet.has(edge.fromNodeId) || !idSet.has(edge.toNodeId)) continue
    outgoing.get(edge.fromNodeId)?.push(edge.toNodeId)
    indegree.set(edge.toNodeId, (indegree.get(edge.toNodeId) ?? 0) + 1)
  }
  const queue: number[] = nodes
    .filter((n) => (indegree.get(n.nodeId) ?? 0) === 0)
    .sort((a, b) => a.topoSeq - b.topoSeq || a.orderIndex - b.orderIndex)
    .map((n) => n.nodeId)
  const visited = new Set<number>()
  while (queue.length > 0) {
    const current = queue.shift() as number
    if (visited.has(current)) continue
    visited.add(current)
    const base = layerByNode.get(current) ?? 0
    for (const next of outgoing.get(current) ?? []) {
      layerByNode.set(next, Math.max(layerByNode.get(next) ?? 0, base + 1))
      indegree.set(next, (indegree.get(next) ?? 0) - 1)
      if ((indegree.get(next) ?? 0) === 0) queue.push(next)
    }
  }
  for (const node of nodes) {
    if (!visited.has(node.nodeId)) {
      layerByNode.set(node.nodeId, node.topoSeq)
    }
  }

  const columns = new Map<number, GraphNodeView[]>()
  for (const node of nodes) {
    const layer = layerByNode.get(node.nodeId) ?? 0
    const list = columns.get(layer) ?? []
    list.push(node)
    columns.set(layer, list)
  }
  const layers = Array.from(columns.keys()).sort((a, b) => a - b)
  const maxRows = Math.max(1, ...Array.from(columns.values()).map((list) => list.length))
  const contentHeight = maxRows * NODE_H + (maxRows - 1) * GAP_Y
  const width = PAD * 2 + Math.max(1, layers.length) * NODE_W + Math.max(0, layers.length - 1) * GAP_X
  const height = PAD * 2 + contentHeight

  const positioned: PositionedNode[] = []
  const posById = new Map<number, PositionedNode>()
  layers.forEach((layer, layerIndex) => {
    const list = (columns.get(layer) ?? [])
      .slice()
      .sort((a, b) => a.topoSeq - b.topoSeq || a.orderIndex - b.orderIndex || a.nodeId - b.nodeId)
    const columnHeight = list.length * NODE_H + Math.max(0, list.length - 1) * GAP_Y
    const startY = PAD + (contentHeight - columnHeight) / 2
    list.forEach((node, rowIndex) => {
      const item: PositionedNode = {
        node,
        x: PAD + layerIndex * (NODE_W + GAP_X),
        y: startY + rowIndex * (NODE_H + GAP_Y),
        layer: layerIndex,
      }
      positioned.push(item)
      posById.set(node.nodeId, item)
    })
  })

  const positionedEdges: PositionedEdge[] = []
  edges.forEach((edge: GraphEdgeView, index: number) => {
    const from = posById.get(edge.fromNodeId)
    const to = posById.get(edge.toNodeId)
    if (!from || !to) return
    const x1 = from.x + NODE_W
    const y1 = from.y + NODE_H / 2
    const x2 = to.x
    const y2 = to.y + NODE_H / 2
    const dx = Math.max(36, Math.abs(x2 - x1) / 2)
    const path = `M ${x1} ${y1} C ${x1 + dx} ${y1}, ${x2 - dx} ${y2}, ${x2} ${y2}`
    const dimmed = props.selectedNodeId !== null && props.selectedNodeId !== edge.fromNodeId && props.selectedNodeId !== edge.toNodeId
    positionedEdges.push({ key: `${edge.fromNodeId}-${edge.toNodeId}-${index}`, path, dimmed })
  })

  return { positioned, positionedEdges, width, height }
})

function shortName(name: string): string {
  if (name.length <= 18) return name
  return `${name.slice(0, 17)}…`
}

function nodeAria(node: GraphNodeView): string {
  return `节点 ${node.name}，状态 ${dagNodeStatusMeta(node.status).label}`
}
</script>

<template>
  <div class="dag-graph-wrap">
    <div v-if="nodes.length === 0" class="dag-graph-empty">暂无节点</div>
    <div v-else class="dag-graph-scroll">
      <svg
        class="dag-graph"
        :width="layout.width"
        :height="layout.height"
        :viewBox="`0 0 ${layout.width} ${layout.height}`"
        role="img"
        aria-label="作业 DAG 拓扑图"
      >
        <defs>
          <marker id="dwm-arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
            <path d="M 0 0 L 10 5 L 0 10 z" fill="#64748b" />
          </marker>
          <marker id="dwm-arrow-active" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
            <path d="M 0 0 L 10 5 L 0 10 z" fill="#2563eb" />
          </marker>
        </defs>

        <g class="edges">
          <path
            v-for="edge in layout.positionedEdges"
            :key="edge.key"
            :d="edge.path"
            fill="none"
            :stroke="edge.dimmed ? '#cbd5e1' : '#64748b'"
            stroke-width="1.6"
            :stroke-dasharray="edge.dimmed ? '4 4' : undefined"
            :opacity="edge.dimmed ? 0.55 : 0.9"
            :marker-end="edge.dimmed ? 'url(#dwm-arrow)' : 'url(#dwm-arrow-active)'"
          />
        </g>

        <g
          v-for="item in layout.positioned"
          :key="item.node.nodeId"
          class="node-group"
          :class="{ selected: selectedNodeId === item.node.nodeId }"
          :transform="`translate(${item.x}, ${item.y})`"
          role="button"
          tabindex="0"
          :aria-label="nodeAria(item.node)"
          @click="emit('select', item.node.nodeId)"
          @keydown.enter="emit('select', item.node.nodeId)"
        >
          <rect
            v-if="selectedNodeId === item.node.nodeId"
            x="-4"
            y="-4"
            :width="NODE_W + 8"
            :height="NODE_H + 8"
            rx="12"
            fill="none"
            stroke="#2563eb"
            stroke-width="2"
            opacity="0.35"
          />
          <rect
            :width="NODE_W"
            :height="NODE_H"
            rx="9"
            :fill="statusColors(item.node.status).fill"
            :stroke="statusColors(item.node.status).stroke"
            :stroke-width="selectedNodeId === item.node.nodeId ? 2.6 : 1.6"
            :stroke-dasharray="statusColors(item.node.status).dashed ? '5 4' : undefined"
          />
          <!-- 运行中节点左侧色条 -->
          <rect
            x="0"
            y="0"
            width="6"
            :height="NODE_H"
            rx="3"
            :fill="statusColors(item.node.status).stroke"
            :opacity="item.node.status === 'RUNNING' ? 1 : 0.65"
          />
          <text x="16" y="23" class="node-name" :fill="statusColors(item.node.status).text">
            {{ shortName(item.node.name) }}
          </text>
          <text x="16" y="42" class="node-status" :fill="statusColors(item.node.status).stroke">
            {{ dagNodeStatusMeta(item.node.status).label }}
          </text>
          <text x="16" y="59" class="node-meta" fill="#64748b">
            attempt {{ item.node.attempt }} · {{ item.node.taskId ? `任务 #${item.node.taskId}` : '无任务' }}
          </text>
          <circle
            v-if="item.node.status === 'RUNNING'"
            :cx="NODE_W - 16"
            cy="16"
            r="5"
            fill="#2563eb"
            class="pulse"
          />
        </g>
      </svg>
    </div>
    <div class="dag-legend">
      <span v-for="st in ['PENDING', 'QUEUED', 'RUNNING', 'SUCCESS', 'FAILED', 'SKIPPED', 'CANCELLED']" :key="st" class="legend-item">
        <i class="legend-dot" :style="{ background: statusColors(st).stroke }" />
        {{ dagNodeStatusMeta(st).label }}
      </span>
      <span class="legend-tip">点击节点查看错误与起止时间</span>
    </div>
  </div>
</template>

<style scoped>
.dag-graph-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.dag-graph-scroll {
  overflow: auto;
  border: 1px solid var(--dwm-border);
  border-radius: 8px;
  background: #fbfcfe;
  background-image: radial-gradient(#e2e8f0 1px, transparent 1px);
  background-size: 18px 18px;
}

.dag-graph {
  display: block;
}

.node-group {
  cursor: pointer;
  outline: none;
}

.node-group:hover rect:first-of-type {
  filter: brightness(0.98);
}

.node-name {
  font-size: 13px;
  font-weight: 700;
  font-family: 'PingFang SC', 'Microsoft YaHei', sans-serif;
}

.node-status {
  font-size: 12px;
  font-weight: 600;
}

.node-meta {
  font-size: 10.5px;
  font-family: 'JetBrains Mono', Consolas, monospace;
}

.pulse {
  animation: dwm-pulse 1.2s ease-in-out infinite;
}

@keyframes dwm-pulse {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.25;
  }
}

.dag-legend {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--dwm-text-secondary);
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.legend-dot {
  width: 9px;
  height: 9px;
  border-radius: 3px;
  display: inline-block;
}

.legend-tip {
  margin-left: auto;
  color: var(--dwm-text-muted);
}

.dag-graph-empty {
  padding: 28px;
  text-align: center;
  color: var(--dwm-text-muted);
  border: 1px dashed var(--dwm-border);
  border-radius: 8px;
}
</style>
