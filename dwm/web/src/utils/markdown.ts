/**
 * 轻量、安全的 Markdown 渲染：
 * 先对全部输入做 HTML 转义，再按行解析常见语法（标题、列表、引用、代码块、分隔线、段落），
 * 行内仅支持 **粗体**、`行内代码` 与 [文本](https://...) 链接，绝不透传原始 HTML，避免 XSS。
 */

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

function renderInline(escapedLine: string): string {
  let out = escapedLine
  // 行内代码（内容已转义）
  out = out.replace(/`([^`]+)`/g, '<code>$1</code>')
  // 粗体
  out = out.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
  // 安全链接：仅允许 http/https，文本已转义
  out = out.replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, '<a href="$2" target="_blank" rel="noopener noreferrer">$1</a>')
  return out
}

export function renderMarkdown(source: string): string {
  const lines = (source ?? '').replace(/\r\n?/g, '\n').split('\n')
  const html: string[] = []
  let inCode = false
  let codeLines: string[] = []
  let listType: 'ul' | 'ol' | null = null

  const closeList = () => {
    if (listType) {
      html.push(`</${listType}>`)
      listType = null
    }
  }

  for (const rawLine of lines) {
    const line = rawLine
    const fence = line.match(/^\s*```/)
    if (fence) {
      if (inCode) {
        html.push(`<pre class="md-code"><code>${escapeHtml(codeLines.join('\n'))}</code></pre>`)
        codeLines = []
        inCode = false
      } else {
        closeList()
        inCode = true
      }
      continue
    }
    if (inCode) {
      codeLines.push(line)
      continue
    }

    const trimmed = line.trim()

    if (trimmed === '') {
      closeList()
      continue
    }

    const heading = trimmed.match(/^(#{1,6})\s+(.*)$/)
    if (heading) {
      closeList()
      const level = Math.min(heading[1].length + 1, 6)
      html.push(`<h${level}>${renderInline(escapeHtml(heading[2]))}</h${level}>`)
      continue
    }

    if (/^(-{3,}|\*{3,}|_{3,})$/.test(trimmed)) {
      closeList()
      html.push('<hr />')
      continue
    }

    const quote = trimmed.match(/^>\s?(.*)$/)
    if (quote) {
      closeList()
      html.push(`<blockquote>${renderInline(escapeHtml(quote[1]))}</blockquote>`)
      continue
    }

    const ul = trimmed.match(/^[-*+]\s+(.*)$/)
    if (ul) {
      if (listType !== 'ul') {
        closeList()
        html.push('<ul>')
        listType = 'ul'
      }
      html.push(`<li>${renderInline(escapeHtml(ul[1]))}</li>`)
      continue
    }

    const ol = trimmed.match(/^\d+[.)]\s+(.*)$/)
    if (ol) {
      if (listType !== 'ol') {
        closeList()
        html.push('<ol>')
        listType = 'ol'
      }
      html.push(`<li>${renderInline(escapeHtml(ol[1]))}</li>`)
      continue
    }

    closeList()
    html.push(`<p>${renderInline(escapeHtml(trimmed))}</p>`)
  }

  if (inCode) {
    html.push(`<pre class="md-code"><code>${escapeHtml(codeLines.join('\n'))}</code></pre>`)
  }
  closeList()
  return html.join('\n')
}
