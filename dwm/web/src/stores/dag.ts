import { ref } from 'vue'
import { defineStore } from 'pinia'
import type { DagRunView, GraphView, RunDetailView, TimelineView } from '@/types/api'
import * as dagApi from '@/api/dag'
import type { RunListQuery } from '@/api/dag'

export const useDagStore = defineStore('dag', () => {
  const runs = ref<DagRunView[]>([])
  const runsLoading = ref(false)
  const runsLoaded = ref(false)
  const runsLastLoadedAt = ref<number | null>(null)
  const filters = ref<RunListQuery>({ status: null, dagId: null, repositoryId: null })

  const detail = ref<RunDetailView | null>(null)
  const graph = ref<GraphView | null>(null)
  const timeline = ref<TimelineView | null>(null)
  const detailLoading = ref(false)
  const detailRunId = ref<number | null>(null)
  const detailLoadedAt = ref<number | null>(null)

  async function fetchRuns(teamId: number): Promise<void> {
    runsLoading.value = true
    try {
      runs.value = await dagApi.listDagRuns(teamId, filters.value)
      runsLoaded.value = true
      runsLastLoadedAt.value = Date.now()
    } finally {
      runsLoading.value = false
    }
  }

  async function fetchDetail(teamId: number, runId: number, silent = false): Promise<void> {
    if (!silent) detailLoading.value = true
    try {
      const [detailView, graphView, timelineView] = await Promise.all([
        dagApi.getDagRun(teamId, runId),
        dagApi.getDagRunGraph(teamId, runId),
        dagApi.getDagRunTimeline(teamId, runId),
      ])
      detail.value = detailView
      graph.value = graphView
      timeline.value = timelineView
      detailRunId.value = runId
      detailLoadedAt.value = Date.now()
    } finally {
      if (!silent) detailLoading.value = false
    }
  }

  function clearDetail(): void {
    detail.value = null
    graph.value = null
    timeline.value = null
    detailRunId.value = null
    detailLoadedAt.value = null
  }

  function reset(): void {
    runs.value = []
    runsLoaded.value = false
    runsLastLoadedAt.value = null
    filters.value = { status: null, dagId: null, repositoryId: null }
    clearDetail()
  }

  return {
    runs,
    runsLoading,
    runsLoaded,
    runsLastLoadedAt,
    filters,
    detail,
    graph,
    timeline,
    detailLoading,
    detailRunId,
    detailLoadedAt,
    fetchRuns,
    fetchDetail,
    clearDetail,
    reset,
  }
})
