import { readPreference, savePreference } from '@/common/appearance';

export const HIGHLIGHT_COLORS = [
  { id: 'yellow', label: '黄色', swatch: '#f6d55c' },
  { id: 'green', label: '绿色', swatch: '#6fcf97' },
  { id: 'blue', label: '蓝色', swatch: '#64b5f6' },
  { id: 'pink', label: '粉色', swatch: '#f48fb1' },
];

const COLOR_SET = new Set(HIGHLIGHT_COLORS.map(c => c.id));
const FORBIDDEN_SELECTOR = '.katex, .katex-display, .MathJax, .mjx-container, pre, code, script, style, button, textarea, input, .copy, .statement-hl-popover, .sample-visualize-entry, .cbm-cloud-layer';
const MAX_MARKS = 100;
const MAX_TEXT = 2000;
const MAX_NOTE = 300;

function isForbidden(node) {
  const el = node && node.nodeType === 1 ? node : node && node.parentElement;
  return !!(el && el.closest && el.closest(FORBIDDEN_SELECTOR));
}

export function collectTextNodes(root) {
  const nodes = [];
  if (!root) return nodes;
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

function pointOffset(nodes, container, offset) {
  let total = 0;
  if (container.nodeType === 3) {
    for (const node of nodes) {
      if (node === container) return total + Math.max(0, Math.min(offset, node.nodeValue.length));
      total += node.nodeValue.length;
    }
    return -1;
  }
  const children = container.childNodes || [];
  const boundary = children[offset] || null;
  for (const node of nodes) {
    if (boundary) {
      const rel = boundary.compareDocumentPosition(node);
      if ((rel & Node.DOCUMENT_POSITION_FOLLOWING) || boundary.contains(node)) return total;
    } else {
      const rel = container.compareDocumentPosition(node);
      if ((rel & Node.DOCUMENT_POSITION_FOLLOWING) && !(rel & Node.DOCUMENT_POSITION_CONTAINED_BY)) return total;
    }
    total += node.nodeValue.length;
  }
  return total;
}

export function rangeToOffsets(root, range) {
  if (!root || !range || range.collapsed) return null;
  if (!root.contains(range.startContainer) || !root.contains(range.endContainer)) return null;
  if (isForbidden(range.startContainer) || isForbidden(range.endContainer)) return null;

  const nodes = collectTextNodes(root);
  if (!nodes.length) return null;
  const start = pointOffset(nodes, range.startContainer, range.startOffset);
  const end = pointOffset(nodes, range.endContainer, range.endOffset);
  if (start < 0 || end <= start) return null;

  const fullText = nodes.map(n => n.nodeValue).join('');
  const text = fullText.slice(start, end);
  if (!text.trim() || text.length > MAX_TEXT) return null;
  return { start, end, text };
}

export function clearMarks(root) {
  if (!root) return;
  const marks = root.querySelectorAll('mark.hoj-stmt-mark');
  marks.forEach(mark => {
    const parent = mark.parentNode;
    if (!parent) return;
    while (mark.firstChild) {
      parent.insertBefore(mark.firstChild, mark);
    }
    parent.removeChild(mark);
    parent.normalize();
  });
}

function wrapSegment(textNode, from, to, mark) {
  let target = textNode;
  if (to < target.nodeValue.length) {
    target.splitText(to);
  }
  if (from > 0) {
    target = target.splitText(from);
  }
  const el = document.createElement('mark');
  el.className = 'hoj-stmt-mark hoj-stmt-mark--' + mark.color + (mark.note ? ' is-noted' : '');
  el.dataset.hlId = mark.id;
  if (mark.note) el.title = mark.note;
  target.parentNode.insertBefore(el, target);
  el.appendChild(target);
}

export function applyMarks(root, rawMarks) {
  if (!root) return;
  clearMarks(root);
  const marks = sanitizeMarks(rawMarks).sort((a, b) => a.start - b.start || a.end - b.end);
  if (!marks.length) return;

  const nodes = collectTextNodes(root);
  const fullText = nodes.map(n => n.nodeValue).join('');
  if (!fullText) return;

  let cursor = 0;
  const valid = [];
  for (const mark of marks) {
    if (mark.start < cursor || mark.end > fullText.length) continue;
    if (fullText.slice(mark.start, mark.end) !== mark.text) continue;
    valid.push(mark);
    cursor = mark.end;
  }

  // Apply from back to front so earlier text-node offsets stay valid while splitting.
  for (let i = valid.length - 1; i >= 0; i--) {
    const mark = valid[i];
    const currentNodes = collectTextNodes(root);
    let pos = 0;
    const slices = [];
    for (const node of currentNodes) {
      const len = node.nodeValue.length;
      const nodeStart = pos;
      const nodeEnd = pos + len;
      if (nodeEnd > mark.start && nodeStart < mark.end) {
        slices.push({
          node,
          from: Math.max(0, mark.start - nodeStart),
          to: Math.min(len, mark.end - nodeStart),
        });
      }
      pos = nodeEnd;
      if (pos >= mark.end) break;
    }
    for (let j = slices.length - 1; j >= 0; j--) {
      wrapSegment(slices[j].node, slices[j].from, slices[j].to, mark);
    }
  }
}

export function sanitizeMarks(list) {
  if (!Array.isArray(list)) return [];
  const seen = new Set();
  const out = [];
  for (const item of list) {
    if (!item || typeof item !== 'object') continue;
    const id = typeof item.id === 'string' && item.id ? item.id : '';
    const start = Number(item.start);
    const end = Number(item.end);
    const text = typeof item.text === 'string' ? item.text : '';
    if (!id || seen.has(id) || !Number.isInteger(start) || !Number.isInteger(end) || start < 0 || end <= start) continue;
    if (!text.trim() || text.length > MAX_TEXT) continue;
    seen.add(id);
    out.push({
      id,
      start,
      end,
      text,
      color: COLOR_SET.has(item.color) ? item.color : 'yellow',
      note: typeof item.note === 'string' ? item.note.trim().slice(0, MAX_NOTE) : '',
      createdAt: Number(item.createdAt) || Date.now(),
    });
    if (out.length >= MAX_MARKS) break;
  }
  return out;
}

export function readHighlights(scopeKey) {
  if (!scopeKey) return [];
  return sanitizeMarks(readPreference(scopeKey, []));
}

export function saveHighlights(scopeKey, marks) {
  if (!scopeKey) return false;
  return savePreference(scopeKey, sanitizeMarks(marks));
}
