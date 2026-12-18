import { ref } from 'vue'
import { defineStore } from 'pinia'
import type { QueueView, TaskView } from '@/types/api'
import * as executionApi from '@/api/execution'

export const useExecutionStore = defineStore('execution', () => {
  const tasks = ref<TaskView[]>([])
  const statusFilter = ref('')
  const loading = ref(false)
  const loaded = ref(false)
  const lastLoadedAt = ref<number | null>(null)
  const queue = ref<QueueView | null>(null)
  const queueLoading = ref(false)

  async function fetchTasks(teamId: number): Promise<void> {
    loading.value = true
    try {
      tasks.value = await executionApi.listExecutions(teamId, statusFilter.value || undefined)
      loaded.value = true
      lastLoadedAt.value = Date.now()
    } finally {
      loading.value = false
    }
  }

  async function fetchQueue(teamId: number): Promise<void> {
    queueLoading.value = true
    try {
      queue.value = await executionApi.getTeamQueue(teamId)
    } finally {
      queueLoading.value = false
    }
  }

  function reset(): void {
    tasks.value = []
    statusFilter.value = ''
    loaded.value = false
    lastLoadedAt.value = null
    queue.value = null
  }

  return {
    tasks,
    statusFilter,
    loading,
    loaded,
    lastLoadedAt,
    queue,
    queueLoading,
    fetchTasks,
    fetchQueue,
    reset,
  }
})
