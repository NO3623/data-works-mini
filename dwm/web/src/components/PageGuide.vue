<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

type GuidePoint = string | { term: string; desc: string }

const props = withDefaults(
  defineProps<{
    /** 说明区标题（默认「页面说明」） */
    title?: string
    /** 一句话概述（折叠后仍显示在标题旁） */
    lead?: string
    /** 编号要点列表；传对象时渲染为「术语：说明」 */
    points?: GuidePoint[]
    /** 折叠状态的 localStorage 键；默认按当前路径区分 */
    storageKey?: string
  }>(),
  { title: '页面说明', lead: '', points: () => [], storageKey: '' },
)

const route = useRoute()
const storageId = computed(() => `dwm-guide-collapsed:${props.storageKey || route.path}`)
const collapsed = ref(false)

onMounted(() => {
  try {
    collapsed.value = window.localStorage.getItem(storageId.value) === '1'
  } catch {
    collapsed.value = false
  }
})

function toggle(): void {
  collapsed.value = !collapsed.value
  try {
    window.localStorage.setItem(storageId.value, collapsed.value ? '1' : '0')
  } catch {
    // 忽略无痕模式等存储限制
  }
}

function pointTerm(point: GuidePoint): string {
  return typeof point === 'string' ? '' : point.term
}

function pointDesc(point: GuidePoint): string {
  return typeof point === 'string' ? point : point.desc
}
</script>

<template>
  <section class="page-guide" :class="{ collapsed }" aria-label="页面说明">
    <div class="guide-head">
      <div class="guide-heading">
        <span class="guide-mark" aria-hidden="true"></span>
        <span class="guide-title">{{ title }}</span>
        <span v-if="collapsed && lead" class="guide-peek">{{ lead }}</span>
      </div>
      <button type="button" class="guide-toggle" :aria-expanded="!collapsed" @click="toggle">
        {{ collapsed ? '展开说明' : '收起说明' }}
      </button>
    </div>
    <div v-show="!collapsed" class="guide-body">
      <p v-if="lead" class="guide-lead">{{ lead }}</p>
      <div v-if="points.length" class="guide-grid">
        <div v-for="(point, index) in points" :key="index" class="guide-point">
          <span class="guide-num">{{ String(index + 1).padStart(2, '0') }}</span>
          <span>
            <strong v-if="pointTerm(point)">{{ pointTerm(point) }}：</strong>{{ pointDesc(point) }}
          </span>
        </div>
      </div>
      <slot />
    </div>
  </section>
</template>
