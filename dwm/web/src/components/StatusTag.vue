<script setup lang="ts">
import { computed } from 'vue'
import { dagNodeStatusMeta, dagRunStatusMeta, taskStatusMeta } from '@/utils/labels'
import type { StatusMeta } from '@/utils/labels'

const props = withDefaults(
  defineProps<{
    status: string | null | undefined
    /** task | run | node */
    kind?: 'task' | 'run' | 'node'
    size?: 'small' | 'default'
  }>(),
  { kind: 'task', size: 'default' },
)

const meta = computed<StatusMeta>(() => {
  if (props.kind === 'run') return dagRunStatusMeta(props.status)
  if (props.kind === 'node') return dagNodeStatusMeta(props.status)
  return taskStatusMeta(props.status)
})

const isPartial = computed(() => props.kind === 'run' && (props.status ?? '').toUpperCase() === 'PARTIAL_SUCCESS')
</script>

<template>
  <span
    class="status-tag"
    :class="[`tone-${meta.tone}`, { 'partial-success': isPartial }]"
    :title="meta.hint ?? meta.label"
    :style="size === 'small' ? 'font-size: 11px; line-height: 18px; padding: 0 8px' : undefined"
  >
    {{ meta.label }}
  </span>
</template>
