<script setup lang="ts">
import { computed } from 'vue'
import { renderMarkdown } from '@/utils/markdown'

const props = withDefaults(
  defineProps<{
    source: string
    emptyText?: string
  }>(),
  { emptyText: '暂无内容' },
)

const html = computed(() => renderMarkdown(props.source ?? ''))
</script>

<template>
  <div v-if="source && source.trim()" class="markdown-body" v-html="html" />
  <div v-else class="markdown-empty">{{ emptyText }}</div>
</template>

<style scoped>
.markdown-body {
  font-size: 14px;
  line-height: 1.75;
  color: var(--dwm-text);
  word-break: break-word;
}

.markdown-body :deep(h1),
.markdown-body :deep(h2),
.markdown-body :deep(h3),
.markdown-body :deep(h4) {
  margin: 14px 0 8px;
  font-family: var(--dwm-font-display);
  font-weight: 700;
  line-height: 1.4;
  color: var(--dwm-text);
}

.markdown-body :deep(h1) {
  font-size: 20px;
  border-bottom: 1px solid var(--dwm-border);
  padding-bottom: 6px;
}

.markdown-body :deep(h2) {
  font-size: 17px;
}

.markdown-body :deep(h3) {
  font-size: 15px;
}

.markdown-body :deep(p) {
  margin: 8px 0;
}

.markdown-body :deep(ul),
.markdown-body :deep(ol) {
  margin: 8px 0;
  padding-left: 22px;
}

.markdown-body :deep(li) {
  margin: 3px 0;
}

.markdown-body :deep(blockquote) {
  margin: 8px 0;
  padding: 6px 12px;
  border-left: 3px solid var(--dwm-primary);
  background: var(--dwm-panel-alt);
  color: var(--dwm-text-secondary);
}

.markdown-body :deep(code) {
  padding: 1px 5px;
  border-radius: 3px;
  background: #efe9dc;
  font-family: var(--dwm-font-mono);
  font-size: 12.5px;
}

.markdown-body :deep(pre.md-code) {
  margin: 10px 0;
  padding: 12px 14px;
  border-left: 3px solid var(--dwm-primary);
  border-radius: 4px;
  background: var(--dwm-ink);
  color: #e8e3d8;
  font-family: var(--dwm-font-mono);
  overflow: auto;
}

.markdown-body :deep(pre.md-code code) {
  background: transparent;
  padding: 0;
  color: inherit;
}

.markdown-body :deep(hr) {
  border: none;
  border-top: 1px solid var(--dwm-border);
  margin: 14px 0;
}

.markdown-empty {
  padding: 28px 0;
  text-align: center;
  color: var(--dwm-text-muted);
}
</style>
