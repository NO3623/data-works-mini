<script setup lang="ts">
import { computed } from 'vue'

const props = withDefaults(
  defineProps<{
    modelValue: string
    placeholder?: string
    rows?: number
    readonly?: boolean
    disabled?: boolean
    minHeight?: number
    showMeta?: boolean
  }>(),
  {
    placeholder: '输入 HQL，例如：SELECT * FROM db.table LIMIT 100',
    rows: 16,
    readonly: false,
    disabled: false,
    minHeight: 320,
    showMeta: true,
  },
)

const emit = defineEmits<{
  (e: 'update:modelValue', value: string): void
}>()

const lineCount = computed(() => (props.modelValue ? props.modelValue.split('\n').length : 1))
const charCount = computed(() => props.modelValue.length)

const gutter = computed(() => {
  const count = lineCount.value
  const lines: number[] = []
  for (let i = 1; i <= count; i += 1) lines.push(i)
  return lines
})

function onInput(event: Event): void {
  const target = event.target as HTMLTextAreaElement
  emit('update:modelValue', target.value)
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key !== 'Tab') return
  event.preventDefault()
  const target = event.target as HTMLTextAreaElement
  if (props.readonly || props.disabled) return
  const start = target.selectionStart
  const end = target.selectionEnd
  const value = props.modelValue
  const next = `${value.slice(0, start)}  ${value.slice(end)}`
  emit('update:modelValue', next)
  requestAnimationFrame(() => {
    target.selectionStart = start + 2
    target.selectionEnd = start + 2
  })
}
</script>

<template>
  <div class="sql-editor" :class="{ disabled }">
    <div class="editor-body" :style="{ minHeight: `${minHeight}px` }">
      <div class="gutter" aria-hidden="true">
        <div v-for="n in gutter" :key="n" class="gutter-line">{{ n }}</div>
      </div>
      <textarea
        class="editor-textarea"
        :value="modelValue"
        :placeholder="placeholder"
        :rows="rows"
        :readonly="readonly"
        :disabled="disabled"
        spellcheck="false"
        autocomplete="off"
        autocapitalize="off"
        wrap="off"
        @input="onInput"
        @keydown="onKeydown"
      />
    </div>
    <div v-if="showMeta" class="editor-meta">
      <span>等宽字体 · Tab 插入两个空格</span>
      <span>{{ lineCount }} 行 · {{ charCount }} 字符</span>
    </div>
  </div>
</template>

<style scoped>
.sql-editor {
  border: 1px solid var(--dwm-border-strong);
  border-radius: 8px;
  overflow: hidden;
  background: #0f172a;
}

.sql-editor:focus-within {
  border-color: #3b82f6;
  box-shadow: 0 0 0 2px rgba(59, 130, 246, 0.18);
}

.editor-body {
  display: flex;
  align-items: stretch;
  max-height: 560px;
}

.gutter {
  flex: 0 0 46px;
  padding: 10px 8px 10px 0;
  text-align: right;
  color: #64748b;
  background: #0b1222;
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, 'Courier New', monospace;
  font-size: 12.5px;
  line-height: 21px;
  user-select: none;
  overflow: hidden;
}

.gutter-line {
  height: 21px;
}

.editor-textarea {
  flex: 1;
  min-width: 0;
  min-height: inherit;
  padding: 10px 12px;
  border: none;
  outline: none;
  resize: vertical;
  background: transparent;
  color: #e2e8f0;
  caret-color: #93c5fd;
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, 'Courier New', monospace;
  font-size: 13px;
  line-height: 21px;
  white-space: pre;
  overflow: auto;
  tab-size: 2;
}

.editor-textarea::placeholder {
  color: #64748b;
}

.sql-editor.disabled {
  opacity: 0.75;
}

.editor-meta {
  display: flex;
  justify-content: space-between;
  padding: 5px 10px;
  background: #0b1222;
  color: #7c8aa0;
  font-size: 11px;
  border-top: 1px solid rgba(148, 163, 184, 0.15);
}
</style>
