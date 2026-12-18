<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { formatCell } from '@/utils/format'

const props = withDefaults(
  defineProps<{
    columns: string[] | null | undefined
    rows: Record<string, unknown>[] | null | undefined
    rowCount?: number
    truncated?: boolean
    previewTruncated?: boolean
    rowLimit?: number
    byteLimit?: number
    pageSize?: number
    loading?: boolean
    emptyText?: string
  }>(),
  {
    rowCount: 0,
    truncated: false,
    previewTruncated: false,
    rowLimit: 0,
    byteLimit: 0,
    pageSize: 50,
    loading: false,
    emptyText: '暂无结果数据',
  },
)

const page = ref(1)

const effectiveColumns = computed<string[]>(() => {
  const cols = props.columns ?? []
  if (cols.length > 0) return cols
  const first = (props.rows ?? [])[0]
  return first ? Object.keys(first) : []
})

const total = computed(() => Math.max(props.rows?.length ?? 0, 0))
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / props.pageSize)))
const pagedRows = computed(() => {
  const rows = props.rows ?? []
  const start = (page.value - 1) * props.pageSize
  return rows.slice(start, start + props.pageSize)
})

const truncatedFlag = computed(() => props.truncated || props.previewTruncated)

watch(
  () => props.rows,
  () => {
    page.value = 1
  },
)

function handlePageChange(next: number): void {
  page.value = next
}

function cell(row: Record<string, unknown>, col: string): unknown {
  return row[col]
}

function rowNumber(index: number): number {
  return (page.value - 1) * props.pageSize + index + 1
}
</script>

<template>
  <div v-loading="loading" class="result-table">
    <div class="result-summary">
      <div class="summary-left">
        <span v-if="rowCount > 0">返回行数：<strong>{{ rowCount }}</strong></span>
        <span v-if="total > 0">当前页展示 {{ pagedRows.length }} / {{ total }} 行（前端分页，每页 {{ pageSize }} 行）</span>
        <span v-if="truncatedFlag" class="truncated-flag" title="结果超出平台预览/收集上限，仅展示部分数据">
          结果已截断
          <template v-if="rowLimit > 0">（行上限 {{ rowLimit }}）</template>
          <template v-if="byteLimit > 0">（字节上限 {{ byteLimit }}）</template>
          ：仅展示已返回的部分数据，请缩小查询范围或改用聚合查询
        </span>
      </div>
    </div>

    <el-table
      v-if="effectiveColumns.length > 0"
      :data="pagedRows"
      size="small"
      border
      stripe
      max-height="480"
      :empty-text="emptyText"
    >
      <el-table-column type="index" label="#" width="62" :index="rowNumber" />
      <el-table-column v-for="col in effectiveColumns" :key="col" :label="col" min-width="140">
        <template #default="scope">
          <span
            class="cell-value"
            :class="{ 'cell-null': cell(scope.row, col) === null || cell(scope.row, col) === undefined }"
          >
            {{ formatCell(cell(scope.row, col)) }}
          </span>
        </template>
      </el-table-column>
    </el-table>
    <el-empty v-else :description="emptyText" :image-size="60" />

    <div v-if="totalPages > 1" class="pager">
      <el-pagination
        layout="prev, pager, next, jumper"
        :current-page="page"
        :page-size="pageSize"
        :total="total"
        background
        small
        @current-change="handlePageChange"
      />
    </div>
  </div>
</template>

<style scoped>
.result-table {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.result-summary {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  font-size: 12.5px;
  color: var(--dwm-text-secondary);
}

.summary-left {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}

.truncated-flag {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 4px;
  background: #fff7e0;
  border: 1px dashed #f59e0b;
  color: #a15c00;
  font-weight: 600;
}

.cell-value {
  white-space: pre-wrap;
  word-break: break-all;
}

.cell-null {
  color: var(--dwm-text-muted);
  font-style: italic;
}

.pager {
  display: flex;
  justify-content: flex-end;
}
</style>
