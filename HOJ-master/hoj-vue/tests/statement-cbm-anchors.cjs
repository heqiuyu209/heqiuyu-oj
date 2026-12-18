const assert = require('assert').strict;
const fs = require('fs');
const path = require('path');

function buildMockNode(opts) {
  return {
    nodeType: opts.nodeType || 1,
    tagName: (opts.tagName || 'DIV').toUpperCase(),
    nodeValue: opts.nodeValue || '',
    classList: new Set(opts.classes || []),
    attributes: opts.attributes || {},
    children: [],
    parentElement: null,
    get textContent() {
      if (this.nodeType === 3) return this.nodeValue;
      return this.children.map(c => c.textContent).join('');
    },
    matches(selector) {
      return selector.split(',').some(raw => {
        const sel = raw.trim();
        if (!sel) return false;
        if (sel.startsWith('.')) return this.classList.has(sel.slice(1));
        if (sel.includes('[')) {
          const tag = sel.slice(0, sel.indexOf('[')).toUpperCase();
          const m = /\[([^=\]]+)="([^"]*)"\]/.exec(sel);
          if (tag && this.tagName !== tag) return false;
          return !m || this.attributes[m[1]] === m[2];
        }
        return this.tagName === sel.toUpperCase();
      });
    },
    closest(selector) {
      let cur = this;
      while (cur) {
        if (cur.nodeType === 1 && cur.matches(selector)) return cur;
        cur = cur.parentElement;
      }
      return null;
    },
    contains(other) {
      if (other === this) return true;
      return this.children.some(ch => ch.contains && ch.contains(other));
    },
    querySelectorAll(selector) {
      const out = [];
      const visit = node => {
        for (const ch of node.children) {
          if (ch.nodeType === 1) {
            if (ch.matches(selector)) out.push(ch);
            visit(ch);
          }
        }
      };
      visit(this);
      return out;
    },
    querySelector(selector) {
      return this.querySelectorAll(selector)[0] || null;
    },
    getBoundingClientRect() {
      return opts.rect || { top: 0, left: 0, width: 500, height: 24 };
    },
  };
}

function append(parent, child) {
  child.parentElement = parent;
  parent.children.push(child);
  return child;
}

(async () => {
  const source = fs.readFileSync(
    path.join(__dirname, '../src/common/statementCbmAnchors.js'),
    'utf8'
  );
  const hlSource = fs.readFileSync(
    path.join(__dirname, '../src/common/statementHighlights.js'),
    'utf8'
  );
  assert.ok(hlSource.includes('.cbm-cloud-layer'), 'statementHighlights.js should exclude .cbm-cloud-layer');

  const { CBM_CATEGORY_LABELS, resolveCbmAnchor, computeRightMarginTop } = await import(
    'data:text/javascript;base64,' + Buffer.from(source).toString('base64')
  );

  global.NodeFilter = { SHOW_TEXT: 4, FILTER_ACCEPT: 1, FILTER_REJECT: 2 };
  global.document = {
    createTreeWalker(root, _mask, filter) {
      const list = [];
      const walk = node => {
        for (const ch of node.children) {
          if (ch.nodeType === 3) {
            if (filter.acceptNode(ch) === 1) list.push(ch);
          } else {
            walk(ch);
          }
        }
      };
      walk(root);
      let idx = -1;
      return {
        nextNode() {
          idx += 1;
          return idx < list.length ? list[idx] : null;
        },
      };
    },
  };

  const host = buildMockNode({ tagName: 'DIV', classes: ['statement-highlighter'], rect: { top: 100, left: 0, width: 680, height: 400 } });
  const pProse = append(host, buildMockNode({ tagName: 'P', rect: { top: 132, left: 0, width: 600, height: 26 } }));
  append(pProse, buildMockNode({ nodeType: 3, nodeValue: '第一行包含两个整数 n 和 m，保证给定的是无向图。' }));

  const pMath = append(host, buildMockNode({ tagName: 'P', rect: { top: 210, left: 0, width: 600, height: 28 } }));
  append(pMath, buildMockNode({ nodeType: 3, nodeValue: '其中权值满足 ' }));
  const katexWrap = append(pMath, buildMockNode({ tagName: 'SPAN', classes: ['katex'] }));
  const mathml = append(katexWrap, buildMockNode({ tagName: 'SPAN', classes: ['katex-mathml'] }));
  const ann = append(mathml, buildMockNode({
    tagName: 'ANNOTATION',
    attributes: { encoding: 'application/x-tex' },
  }));
  append(ann, buildMockNode({ nodeType: 3, nodeValue: '1 \\le a_i \\le 10^{18}' }));
  append(pMath, buildMockNode({ nodeType: 3, nodeValue: '，请输出答案。' }));

  const rProse = resolveCbmAnchor(host, {
    exact: '无向图',
    prefix: '保证给定的是',
    suffix: '。',
    texSnippet: '',
    contextProse: '保证给定的是无向图',
  });
  assert.equal(rProse.strategy, 'exact-text');
  assert.equal(rProse.blockEl, pProse);
  assert.equal(computeRightMarginTop(host, rProse.blockEl), 34);

  const rMath = resolveCbmAnchor(host, {
    exact: '10^{18}',
    prefix: '',
    suffix: '',
    texSnippet: '10^{18}',
    contextProse: '权值满足 请输出答案',
  });
  assert.equal(rMath.strategy, 'katex-block');
  assert.equal(rMath.blockEl, pMath);
  assert.equal(computeRightMarginTop(host, rMath.blockEl), 112);

  assert.equal(CBM_CATEGORY_LABELS.COMPLEXITY_RISK, '复杂度预警');
  assert.equal(CBM_CATEGORY_LABELS.RECURRING_MISTAKE, '易错复发');

  const pSize = append(host, buildMockNode({ tagName: 'P', rect: { top: 270, left: 0, width: 600, height: 24 } }));
  append(pSize, buildMockNode({ nodeType: 3, nodeValue: '数据范围满足 ' }));
  const kSize = append(pSize, buildMockNode({ tagName: 'SPAN', classes: ['katex'] }));
  const kSizeMathml = append(kSize, buildMockNode({ tagName: 'SPAN', classes: ['katex-mathml'] }));
  const kSizeAnn = append(kSizeMathml, buildMockNode({ tagName: 'ANNOTATION', attributes: { encoding: 'application/x-tex' } }));
  append(kSizeAnn, buildMockNode({ nodeType: 3, nodeValue: '1 \\le n \\le 10^5' }));

  const rSize = resolveCbmAnchor(host, {
    exact: 'n <= 10^5',
    texSnippet: 'n \\le 10^5',
    contextProse: '数据范围满足',
  });
  assert.equal(rSize.strategy, 'katex-block');
  assert.equal(rSize.blockEl, pSize);

  const rFallback = resolveCbmAnchor(host, {
    exact: '已改写词句',
    texSnippet: '',
    contextProse: '两个整数',
  });
  assert.equal(rFallback.strategy, 'context-block');
  assert.equal(rFallback.blockEl, pProse);

  console.log('CBM statement anchor checks passed (exact-text, katex-block, context-block, multi-signal labels, highlight isolation).');
})().catch(err => {
  console.error(err);
  process.exitCode = 1;
});
