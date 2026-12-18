const FORBIDDEN_SELECTOR = '.katex, .katex-display, .MathJax, .mjx-container, pre, code, script, style, button, textarea, input, .copy, .statement-hl-popover, .sample-visualize-entry, .cbm-cloud-layer';
const BLOCK_SELECTOR = 'p, li, dd, blockquote, td, .md-content > div';

export const CBM_CATEGORY_LABELS = {
  MODULO: '取模约束',
  DATA_RANGE_OVERFLOW: '数据范围',
  GRAPH_DIRECTION: '图方向',
  MULTI_TEST: '多测清空',
  PRECISION: '输出精度',
  OUTPUT_FORMAT: '输出格式',
  COMPLEXITY_RISK: '复杂度预警',
  RECURRING_MISTAKE: '易错复发',
  STATEMENT: '题意核对',
};

function isForbidden(node) {
  const el = node && node.nodeType === 1 ? node : node && node.parentElement;
  return !!(el && el.closest && el.closest(FORBIDDEN_SELECTOR));
}

function collectProseNodes(root) {
  const nodes = [];
  if (!root || typeof document === 'undefined') return nodes;
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
    acceptNode(node) {
      if (!node.nodeValue) return NodeFilter.FILTER_REJECT;
      if (isForbidden(node)) return NodeFilter.FILTER_REJECT;
      return NodeFilter.FILTER_ACCEPT;
    },
  });
  let current;
  while ((current = walker.nextNode())) {
    nodes.push(current);
  }
  return nodes;
}

function normalizeProse(text) {
  return String(text || '')
    .replace(/[\u200B-\u200D\uFEFF]/g, '')
    .replace(/\s+/g, ' ')
    .trim();
}

function normalizeTex(tex) {
  return String(tex || '')
    .replace(/^\$+|\$+$/g, '')
    .replace(/\\(?:left|right)\s*/g, '')
    .replace(/\{([^{}])\}/g, '$1')
    .replace(/\s+/g, '');
}

function owningBlock(el, root) {
  if (!el) return root || null;
  if (el.closest) {
    const block = el.closest(BLOCK_SELECTOR);
    if (block && (!root || root.contains(block))) return block;
  }
  return el.nodeType === 1 ? el : (el.parentElement || root || null);
}

function findBestTextMatch(fullText, exact, prefix, suffix) {
  if (!fullText || !exact) return -1;
  const hits = [];
  let idx = 0;
  while ((idx = fullText.indexOf(exact, idx)) !== -1) {
    hits.push(idx);
    idx += Math.max(1, exact.length);
  }
  if (!hits.length) return -1;
  if (hits.length === 1 || (!prefix && !suffix)) return hits[0];
  let bestIdx = hits[0];
  let bestScore = -1;
  for (let i = 0; i < hits.length; i++) {
    const pos = hits[i];
    let score = 0;
    if (prefix) {
      const before = fullText.slice(Math.max(0, pos - prefix.length), pos);
      if (before === prefix) score += 2;
      else if (before.includes(prefix.slice(-6))) score += 1;
    }
    if (suffix) {
      const after = fullText.slice(pos + exact.length, pos + exact.length + suffix.length);
      if (after === suffix) score += 2;
      else if (after.includes(suffix.slice(0, 6))) score += 1;
    }
    if (score > bestScore) {
      bestScore = score;
      bestIdx = pos;
    }
  }
  return bestIdx;
}

function locateNodeAtOffset(nodes, offset) {
  let cursor = 0;
  for (let i = 0; i < nodes.length; i++) {
    const len = nodes[i].nodeValue.length;
    if (cursor + len > offset) {
      return nodes[i];
    }
    cursor += len;
  }
  return nodes.length ? nodes[nodes.length - 1] : null;
}

function matchKatexNode(hostEl, anchor) {
  const candidates = [];
  if (anchor.texSnippet) candidates.push(normalizeTex(anchor.texSnippet));
  if (anchor.exact) candidates.push(normalizeTex(anchor.exact));
  const filtered = candidates.filter(Boolean);
  if (!filtered.length || !hostEl.querySelectorAll) return null;

  const katexList = Array.from(hostEl.querySelectorAll('.katex'));
  const contextNorm = normalizeProse(anchor.contextProse || '');
  let best = null;
  let bestScore = -1;

  for (let i = 0; i < katexList.length; i++) {
    const el = katexList[i];
    const ann = el.querySelector('annotation[encoding="application/x-tex"]') || el.querySelector('annotation');
    if (!ann || !ann.textContent) continue;
    const normAnn = normalizeTex(ann.textContent);
    const matched = filtered.some(target => normAnn === target || normAnn.includes(target) || target.includes(normAnn));
    if (!matched) continue;
    const block = owningBlock(el, hostEl);
    const blockText = normalizeProse(block ? block.textContent : '');
    let score = 1;
    if (contextNorm && blockText && (blockText.includes(contextNorm) || contextNorm.split(' ').some(tok => tok.length >= 2 && blockText.includes(tok)))) {
      score += 3;
    }
    if (score > bestScore) {
      bestScore = score;
      best = { katexEl: el, blockEl: block };
    }
  }
  return best;
}

export function resolveCbmAnchor(hostEl, anchor) {
  if (!hostEl || !anchor) return null;
  const nodes = collectProseNodes(hostEl);
  const fullText = nodes.map(n => n.nodeValue).join('');

  if (anchor.exact) {
    const exactIdx = findBestTextMatch(fullText, anchor.exact, anchor.prefix, anchor.suffix);
    if (exactIdx >= 0) {
      const targetNode = locateNodeAtOffset(nodes, exactIdx);
      const blockEl = owningBlock(targetNode && targetNode.parentElement, hostEl);
      if (blockEl) return { strategy: 'exact-text', blockEl };
    }

    const normExact = normalizeProse(anchor.exact);
    if (normExact.length >= 2) {
      const blocks = Array.from(hostEl.querySelectorAll(BLOCK_SELECTOR));
      for (let i = 0; i < blocks.length; i++) {
        const blockProse = collectProseNodes(blocks[i]).map(n => n.nodeValue).join('');
        if (normalizeProse(blockProse).includes(normExact)) {
          return { strategy: 'normalized-text', blockEl: blocks[i] };
        }
      }
    }
  }

  const katexMatch = matchKatexNode(hostEl, anchor);
  if (katexMatch && katexMatch.blockEl) {
    return { strategy: 'katex-block', blockEl: katexMatch.blockEl };
  }

  const normCtx = normalizeProse(anchor.contextProse || '');
  if (normCtx.length >= 2 && hostEl.querySelectorAll) {
    const blocks = Array.from(hostEl.querySelectorAll(BLOCK_SELECTOR));
    for (let i = 0; i < blocks.length; i++) {
      if (normalizeProse(blocks[i].textContent).includes(normCtx)) {
        return { strategy: 'context-block', blockEl: blocks[i] };
      }
    }
  }

  return null;
}

export function computeRightMarginTop(hostEl, blockEl) {
  if (!hostEl || !blockEl || typeof hostEl.getBoundingClientRect !== 'function' || typeof blockEl.getBoundingClientRect !== 'function') {
    return 6;
  }
  const hostRect = hostEl.getBoundingClientRect();
  const blockRect = blockEl.getBoundingClientRect();
  return Math.max(4, Math.round(blockRect.top - hostRect.top + 2));
}
