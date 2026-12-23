import MarkdownIt from 'markdown-it';
import katex from 'katex';

export function plainTextToMarkdown(content) {
  const text = content.replace(/\r\n?/g, '\n');
  if (!text.trim()) return text;
  const longestFence = (text.match(/`+/g) || []).reduce((longest, run) => Math.max(longest, run.length), 0);
  const fence = '`'.repeat(Math.max(3, longestFence + 1));
  return fence + 'text\n' + text + (text.endsWith('\n') ? '' : '\n') + fence;
}

const delimiters = [
  { left: '$$', right: '$$', display: true },
  { left: '$', right: '$', display: false },
  { left: '\\[', right: '\\]', display: true },
  { left: '\\(', right: '\\)', display: false },
];

function escaped(source, at) {
  let count = 0;
  while (at > 0 && source[--at] === '\\') count++;
  return count % 2 === 1;
}

function closing(source, from, delimiter, max) {
  let at = source.indexOf(delimiter.right, from);
  while (at !== -1 && at < max) {
    const invalidDollar = delimiter.left === '$' && (/\s/.test(source[at - 1] || '') || /[0-9]/.test(source[at + 1] || ''));
    if (!escaped(source, at) && !invalidDollar && at + delimiter.right.length <= max) return at;
    at = source.indexOf(delimiter.right, at + 1);
  }
  return -1;
}

function inlineMath(state, silent) {
  const from = state.pos;
  const delimiter = delimiters.find(item => state.src.startsWith(item.left, from));
  if (!delimiter || (delimiter.left === '$' && /\s/.test(state.src[from + 1] || ''))) return false;
  const end = closing(state.src, from + delimiter.left.length, delimiter, state.posMax);
  if (end === -1) {
    // Markdown's ordinary escape rule otherwise removes an unmatched \( or \[.
    if (delimiter.left[0] !== '\\') return false;
    if (!silent) state.pending += delimiter.left;
    state.pos += delimiter.left.length;
    return true;
  }
  if (end === from + delimiter.left.length) return false;
  if (!silent) {
    const token = state.push('knowledge_math', '', 0);
    token.content = state.src.slice(from + delimiter.left.length, end);
    token.meta = { display: delimiter.display, raw: state.src.slice(from, end + delimiter.right.length) };
  }
  state.pos = end + delimiter.right.length;
  return true;
}

function blockMath(state, start, end, silent) {
  if (state.sCount[start] - state.blkIndent >= 4) return false;
  const from = state.bMarks[start] + state.tShift[start];
  const delimiter = delimiters.find(item => item.display && state.src.startsWith(item.left, from));
  if (!delimiter) return false;
  for (let line = start; line < end; line++) {
    const contentStart = line === start ? from + delimiter.left.length : state.bMarks[line] + state.tShift[line];
    const close = closing(state.src, contentStart, delimiter, state.eMarks[line]);
    if (close === -1 || state.src.slice(close + delimiter.right.length, state.eMarks[line]).trim()) continue;
    if (silent) return true;
    const first = state.src.slice(from + delimiter.left.length, state.eMarks[start]);
    const content = line === start ? state.src.slice(from + delimiter.left.length, close)
      : first + '\n' + state.getLines(start + 1, line, state.blkIndent, true) + state.src.slice(contentStart, close);
    if (!content.trim()) return false;
    const token = state.push('knowledge_math', '', 0);
    token.block = true;
    token.content = content;
    token.meta = { display: true, raw: delimiter.left + content + delimiter.right };
    token.map = [start, line + 1];
    state.line = line + 1;
    return true;
  }
  return false;
}

export function safeVideoBaseUrl(rawUrl) {
  if (typeof rawUrl !== 'string') return null;
  const trimmed = rawUrl.trim();
  if (!trimmed || trimmed.length > 2048 || /[\s\u0000-\u001F\u007F]/.test(trimmed)) return null;
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') return null;
    if (!parsed.hostname || !parsed.hostname.includes('.') || parsed.username || parsed.password) return null;
    if (parsed.port && parsed.port !== '80' && parsed.port !== '443') return null;
    return parsed.href;
  } catch (_) {
    return null;
  }
}

export function isBilibiliVideoUrl(url) {
  try {
    const parsed = new URL(url);
    return parsed.hostname === 'www.bilibili.com' && /^\/video\/BV[0-9A-Za-z]{10}\/?$/.test(parsed.pathname);
  } catch (_) {
    return false;
  }
}

export function videoTimestampUrl(baseUrl, label) {
  const safe = safeVideoBaseUrl(baseUrl);
  if (!safe || !isBilibiliVideoUrl(safe) || typeof label !== 'string') return null;
  const match = label.match(/^(?:([0-9]{1,2}):)?([0-5][0-9]):([0-5][0-9])$/);
  if (!match) return null;
  const hours = match[1] ? Number(match[1]) : 0;
  const seconds = hours * 3600 + Number(match[2]) * 60 + Number(match[3]);
  if (!Number.isFinite(seconds) || seconds < 0 || seconds > 7200) return null;
  return safe + (safe.includes('?') ? '&' : '?') + 't=' + seconds;
}

function isAllowedVideoHref(href, baseUrl) {
  if (typeof href !== 'string' || !baseUrl) return false;
  return href === baseUrl || href.startsWith(baseUrl + '?') || href.startsWith(baseUrl + '&');
}

const CODE_TAB_LABELS = { c: 'C', cpp: 'C++', python: 'Python', java: 'Java' };

export function normalizeCodeLang(raw) {
  if (typeof raw !== 'string') return '';
  const token = raw.trim().toLowerCase();
  if (token === 'c') return 'c';
  if (token === 'cpp' || token === 'c++' || token === 'cc' || token === 'cxx') return 'cpp';
  if (token === 'python' || token === 'py' || token === 'python3') return 'python';
  if (token === 'java') return 'java';
  return token;
}

function escapeAttr(value) {
  return String(value).replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

function lineRangeAttr(map, trackSourceLines) {
  if (!trackSourceLines || !Array.isArray(map) || map.length !== 2) return '';
  return ' data-knowledge-lines="' + map[0] + ':' + map[1] + '"';
}

export function renderKnowledgeDocument(content, options = {}) {
  const { allowLinks = false, trackSourceLines = false, videoJumpBaseUrl = null, allowSaveTrd = false } = options || {};
  const validVideoBase = safeVideoBaseUrl(videoJumpBaseUrl);
  const canJumpTimestamps = !!(validVideoBase && isBilibiliVideoUrl(validVideoBase));
  const parser = new MarkdownIt({ html: false, breaks: true, linkify: false, maxNesting: 64 });
  const toc = [];
  let headingSeq = 0;

  if (trackSourceLines) {
    parser.core.ruler.after('inline', 'knowledge_source_lines', state => {
      for (const token of state.tokens) {
        if (token.map && !token.hidden && token.type !== 'inline') {
          token.attrSet('data-knowledge-lines', token.map.join(':'));
        }
      }
    });
  }

  parser.core.ruler.after('block', 'knowledge_code_tabs', state => {
    const tokens = state.tokens;
    const grouped = [];
    for (let i = 0; i < tokens.length; ) {
      if (tokens[i].type === 'fence' && CODE_TAB_LABELS[normalizeCodeLang(tokens[i].info)]) {
        const run = [];
        let j = i;
        while (j < tokens.length && tokens[j].type === 'fence') {
          const lang = normalizeCodeLang(tokens[j].info);
          if (!CODE_TAB_LABELS[lang]) break;
          run.push({ lang, token: tokens[j] });
          j++;
        }
        const uniqueLangs = [];
        const deduped = [];
        for (const item of run) {
          if (!uniqueLangs.includes(item.lang)) {
            uniqueLangs.push(item.lang);
            deduped.push(item);
          }
        }
        if (deduped.length >= 2) {
          const groupToken = new state.Token('knowledge_code_tabs', 'div', 0);
          groupToken.meta = {
            items: deduped.map(item => ({
              lang: item.lang,
              label: CODE_TAB_LABELS[item.lang],
              content: item.token.content,
              map: item.token.map,
            })),
          };
          const firstMap = deduped[0].token.map;
          const lastMap = deduped[deduped.length - 1].token.map;
          if (firstMap && lastMap) groupToken.map = [firstMap[0], lastMap[1]];
          grouped.push(groupToken);
          i = j;
          continue;
        }
      }
      grouped.push(tokens[i]);
      i++;
    }
    state.tokens = grouped;
  });

  if (canJumpTimestamps) {
    parser.core.ruler.after('inline', 'knowledge_video_timestamps', state => {
      const tsPattern = /\[((?:[0-9]{1,2}:)?[0-5][0-9]:[0-5][0-9])\]/g;
      for (const blockToken of state.tokens) {
        if (blockToken.type !== 'inline' || !blockToken.children) continue;
        const nextChildren = [];
        let linkDepth = 0;
        for (const child of blockToken.children) {
          if (child.type === 'link_open') {
            linkDepth++;
            nextChildren.push(child);
            continue;
          }
          if (child.type === 'link_close') {
            linkDepth = Math.max(0, linkDepth - 1);
            nextChildren.push(child);
            continue;
          }
          if (linkDepth > 0 || child.type !== 'text' || !child.content || !child.content.includes(':')) {
            nextChildren.push(child);
            continue;
          }
          tsPattern.lastIndex = 0;
          let last = 0;
          let match;
          let replaced = false;
          while ((match = tsPattern.exec(child.content)) !== null) {
            const href = videoTimestampUrl(validVideoBase, match[1]);
            if (!href) continue;
            replaced = true;
            if (match.index > last) {
              const before = new state.Token('text', '', 0);
              before.content = child.content.slice(last, match.index);
              nextChildren.push(before);
            }
            const open = new state.Token('link_open', 'a', 1);
            open.attrSet('href', href);
            open.attrSet('class', 'knowledge-video-ts');
            open.attrSet('title', '跳转到原视频 ' + match[1]);
            const label = new state.Token('text', '', 0);
            label.content = match[0];
            const close = new state.Token('link_close', 'a', -1);
            nextChildren.push(open, label, close);
            last = match.index + match[0].length;
          }
          if (!replaced) {
            nextChildren.push(child);
          } else if (last < child.content.length) {
            const after = new state.Token('text', '', 0);
            after.content = child.content.slice(last);
            nextChildren.push(after);
          }
        }
        blockToken.children = nextChildren;
      }
    });
  }

  const macros = Object.create(null);
  let count = 0, characters = 0;
  parser.inline.ruler.before('escape', 'knowledge_math', inlineMath);
  parser.block.ruler.before('fence', 'knowledge_math', blockMath, { alt: ['paragraph', 'reference', 'blockquote', 'list'] });
  parser.renderer.rules.knowledge_math = (tokens, index) => {
    const token = tokens[index], body = token.content;
    const attrs = parser.renderer.renderAttrs(token);
    const fallback = () => '<code' + attrs + ' class="knowledge-math-fallback" title="公式未能排版，已保留原文">' + parser.utils.escapeHtml(token.meta.raw) + '</code>';
    if (body.length > 4096 || count >= 256 || characters + body.length > 32768) return fallback();
    count++; characters += body.length;
    let depth = 0;
    for (const character of body) { if (character === '{') depth++; else if (character === '}') depth--; if (depth > 64) return fallback(); }
    try {
      const math = katex.renderToString(body, { displayMode: token.meta.display, output: 'htmlAndMathml', throwOnError: true, trust: false, strict: 'ignore', maxExpand: 500, maxSize: 20, macros });
      const tag = token.block ? 'div' : 'span', mode = token.meta.display ? 'display' : 'inline';
      return '<' + tag + attrs + ' class="knowledge-math-' + mode + '"' + (token.meta.display ? ' tabindex="0" role="group" aria-label="数学公式，可横向滚动"' : '') + '>' + math + '</' + tag + '>';
    } catch (_) { return fallback(); }
  };

  parser.renderer.rules.knowledge_code_tabs = (tokens, index) => {
    const token = tokens[index];
    const items = token.meta && Array.isArray(token.meta.items) ? token.meta.items : [];
    if (!items.length) return '';
    const tabsHtml = items.map((item, i) => (
      '<button type="button" role="tab" aria-selected="' + (i === 0 ? 'true' : 'false') + '" '
      + 'class="knowledge-code-tab' + (i === 0 ? ' is-active' : '') + '" '
      + 'data-tab-lang="' + escapeAttr(item.lang) + '">' + parser.utils.escapeHtml(item.label) + '</button>'
    )).join('');
    const panelsHtml = items.map((item, i) => (
      '<pre class="knowledge-code-panel' + (i === 0 ? ' is-active' : '') + '" '
      + 'role="tabpanel" data-panel-lang="' + escapeAttr(item.lang) + '"'
      + lineRangeAttr(item.map, trackSourceLines)
      + (i === 0 ? '' : ' hidden') + '>'
      + '<code class="language-' + escapeAttr(item.lang) + '">' + parser.utils.escapeHtml(item.content) + '</code></pre>'
    )).join('');
    const actionsHtml = allowSaveTrd
      ? '<div class="knowledge-code-actions">'
        + '<button type="button" class="knowledge-code-copy knowledge-code-trd" data-save-trd>收藏到 TRD</button>'
        + '<button type="button" class="knowledge-code-copy" data-copy-code>复制代码</button>'
        + '</div>'
      : '<button type="button" class="knowledge-code-copy" data-copy-code>复制代码</button>';
    return '<div class="knowledge-code-tabs"' + lineRangeAttr(token.map, trackSourceLines) + '>'
      + '<div class="knowledge-code-tabs-bar">'
      + '<div class="knowledge-code-tablist" role="tablist" aria-label="代码语言切换">' + tabsHtml + '</div>'
      + actionsHtml
      + '</div>' + panelsHtml + '</div>';
  };

  parser.renderer.rules.fence = (tokens, index) => {
    const token = tokens[index];
    const rawInfo = (token.info || '').trim().split(/\s+/)[0] || '';
    const lang = normalizeCodeLang(rawInfo);
    const label = CODE_TAB_LABELS[lang] || (rawInfo ? rawInfo.toUpperCase() : 'TEXT');
    const langClass = lang ? 'language-' + escapeAttr(lang) : 'language-text';
    const actionsHtml = allowSaveTrd
      ? '<div class="knowledge-code-actions">'
        + '<button type="button" class="knowledge-code-copy knowledge-code-trd" data-save-trd>收藏到 TRD</button>'
        + '<button type="button" class="knowledge-code-copy" data-copy-code>复制代码</button>'
        + '</div>'
      : '<button type="button" class="knowledge-code-copy" data-copy-code>复制代码</button>';
    return '<div class="knowledge-code-block"' + lineRangeAttr(token.map, trackSourceLines) + '>'
      + '<div class="knowledge-code-tabs-bar">'
      + '<span class="knowledge-code-lang">' + parser.utils.escapeHtml(label) + '</span>'
      + actionsHtml
      + '</div>'
      + '<pre class="knowledge-code-panel is-active"' + lineRangeAttr(token.map, trackSourceLines) + '>'
      + '<code class="' + langClass + '">' + parser.utils.escapeHtml(token.content) + '</code></pre></div>';
  };

  const heading = parser.renderer.rules.heading_open;
  parser.renderer.rules.heading_open = (tokens, index, options, env, renderer) => {
    const inline = tokens[index + 1];
    const level = Number(tokens[index].tag.slice(1));
    if (inline && inline.type === 'inline') {
      tokens[index].attrSet('data-knowledge-heading', inline.content);
      if (level >= 1 && level <= 3) {
        const id = 'kh-' + (++headingSeq);
        tokens[index].attrSet('id', id);
        toc.push({ id, level, text: inline.content });
      }
    }
    return heading ? heading(tokens, index, options, env, renderer) : renderer.renderToken(tokens, index, options);
  };
  parser.renderer.rules.image = (tokens, index) => parser.utils.escapeHtml(tokens[index].content || '');
  if (!allowLinks) {
    const openStack = [];
    parser.renderer.rules.link_open = (tokens, index, options, env, renderer) => {
      const href = tokens[index].attrGet('href');
      if (validVideoBase && isAllowedVideoHref(href, validVideoBase)) {
        openStack.push(true);
        tokens[index].attrSet('target', '_blank');
        tokens[index].attrSet('rel', 'noopener noreferrer');
        if (!tokens[index].attrGet('class')) {
          tokens[index].attrSet('class', 'knowledge-video-ext-link');
        }
        return renderer.renderToken(tokens, index, options);
      }
      openStack.push(false);
      return '<span>';
    };
    parser.renderer.rules.link_close = () => (openStack.pop() ? '</a>' : '</span>');
  } else {
    parser.renderer.rules.link_open = (tokens, index, options, env, renderer) => {
      tokens[index].attrSet('target', '_blank'); tokens[index].attrSet('rel', 'noopener noreferrer');
      return renderer.renderToken(tokens, index, options);
    };
  }
  return { html: parser.render(content), toc };
}

export function renderKnowledgeMarkdown(content, allowLinks = false, trackSourceLines = false, videoJumpBaseUrl = null) {
  return renderKnowledgeDocument(content, { allowLinks, trackSourceLines, videoJumpBaseUrl }).html;
}
