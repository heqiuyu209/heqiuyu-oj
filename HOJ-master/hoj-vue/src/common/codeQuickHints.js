const KB = 1024;
const STACK_LIMIT_BYTES = 256 * KB;
const MAX_INSPECT_LENGTH = 65536;

export function stripCommentsAndStrings(source) {
  const code = String(source || '');
  let out = '';
  let i = 0;
  const n = code.length;
  while (i < n) {
    const ch = code[i];
    const next = i + 1 < n ? code[i + 1] : '';
    if (ch === '/' && next === '/') {
      out += '  ';
      i += 2;
      while (i < n && code[i] !== '\n') {
        out += code[i] === '\r' ? '\r' : ' ';
        i++;
      }
      continue;
    }
    if (ch === '/' && next === '*') {
      out += '  ';
      i += 2;
      while (i < n) {
        if (code[i] === '*' && i + 1 < n && code[i + 1] === '/') {
          out += '  ';
          i += 2;
          break;
        }
        out += (code[i] === '\n' || code[i] === '\r') ? code[i] : ' ';
        i++;
      }
      continue;
    }
    if (ch === '"' || ch === "'") {
      const quote = ch;
      out += ' ';
      i++;
      while (i < n) {
        const c = code[i];
        if (c === '\\' && i + 1 < n) {
          const esc = code[i + 1];
          out += ' ';
          out += (esc === '\n' || esc === '\r') ? esc : ' ';
          i += 2;
          continue;
        }
        out += (c === '\n' || c === '\r') ? c : ' ';
        i++;
        if (c === quote) break;
      }
      continue;
    }
    out += ch;
    i++;
  }
  return out;
}

function isCppLanguage(language) {
  const lang = String(language || '').toUpperCase();
  if (!lang) return false;
  return lang === 'C' || lang.indexOf('C++') !== -1 || lang.indexOf('G++') !== -1 || lang.indexOf('GPP') !== -1 || lang.indexOf('GCC') !== -1;
}

function lineAt(code, index) {
  let line = 1;
  for (let i = 0; i < index && i < code.length; i++) {
    if (code[i] === '\n') line++;
  }
  return line;
}

function extractBalanced(code, openIndex, openChar, closeChar) {
  let depth = 0;
  for (let i = openIndex; i < code.length; i++) {
    if (code[i] === openChar) depth++;
    else if (code[i] === closeChar) {
      depth--;
      if (depth === 0) {
        return { content: code.slice(openIndex + 1, i), endIndex: i };
      }
    }
  }
  return null;
}

function splitTopLevelSemicolons(header) {
  const parts = [];
  let depth = 0;
  let start = 0;
  for (let i = 0; i < header.length; i++) {
    const c = header[i];
    if (c === '(' || c === '[' || c === '{') depth++;
    else if (c === ')' || c === ']' || c === '}') depth = Math.max(0, depth - 1);
    else if (c === ';' && depth === 0) {
      parts.push(header.slice(start, i));
      start = i + 1;
    }
  }
  parts.push(header.slice(start));
  return parts;
}

function isDoWhileClosing(code, keywordIndex) {
  let j = keywordIndex - 1;
  while (j >= 0 && /\s/.test(code[j])) j--;
  return j >= 0 && code[j] === '}';
}

function skipWs(code, idx) {
  let i = idx;
  while (i < code.length && /\s/.test(code[i])) i++;
  return i;
}

function pushHint(hints, seenKeys, item) {
  const key = item.rule + ':' + (item.line || 0);
  if (seenKeys.has(key)) return;
  seenKeys.add(key);
  hints.push(item);
}

function checkForLoops(stripped, hints, seen) {
  const re = /\bfor\s*\(/g;
  let match;
  while ((match = re.exec(stripped)) !== null) {
    const openIdx = stripped.indexOf('(', match.index);
    const paren = extractBalanced(stripped, openIdx, '(', ')');
    if (!paren) continue;
    const line = lineAt(stripped, match.index);

    const after = paren.endIndex + 1;
    const wsIdx = skipWs(stripped, after);
    if (stripped[wsIdx] === ';') {
      const nextIdx = skipWs(stripped, wsIdx + 1);
      if (stripped[nextIdx] === '{') {
        pushHint(hints, seen, {
          id: 'SEMICOLON_AFTER_LOOP:' + line,
          rule: 'SEMICOLON_AFTER_LOOP',
          line,
          badge: 'warn',
          priority: 80,
          label: '第 ' + line + ' 行 for 后疑似多写了分号',
          question: '第 ' + line + ' 行的 for (...) 后面紧跟了一个分号，这样循环体只会执行一次，是误写了吗？',
        });
      }
    }

    const parts = splitTopLevelSemicolons(paren.content);
    if (parts.length !== 3) continue;
    const cond = parts[1].trim();
    const step = parts[2].trim();
    if (!cond || !step || step.indexOf(',') !== -1) continue;

    const ascMatch = /^([A-Za-z_]\w*)\s*(<=?)\s*[^=]/.exec(cond);
    if (ascMatch) {
      const v = ascMatch[1];
      const decRe = new RegExp('^(?:--\\s*' + v + '|' + v + '\\s*--|' + v + '\\s*-=\\s*[1-9]\\d*)$');
      if (decRe.test(step)) {
        pushHint(hints, seen, {
          id: 'LOOP_WRONG_DIR:' + line,
          rule: 'LOOP_WRONG_DIR',
          line,
          badge: 'error',
          priority: 82,
          label: '第 ' + line + ' 行 for 方向疑似死循环',
          question: '第 ' + line + ' 行 for 循环条件和步进方向相反（' + cond + ' 但步进是 ' + step + '），帮我检查是否会导致死循环？',
        });
      }
      continue;
    }

    const descMatch = /^([A-Za-z_]\w*)\s*(>=?)\s*[^=]/.exec(cond);
    if (descMatch) {
      const v = descMatch[1];
      const incRe = new RegExp('^(?:\\+\\+\\s*' + v + '|' + v + '\\s*\\+\\+|' + v + '\\s*\\+=\\s*[1-9]\\d*)$');
      if (incRe.test(step)) {
        pushHint(hints, seen, {
          id: 'LOOP_WRONG_DIR:' + line,
          rule: 'LOOP_WRONG_DIR',
          line,
          badge: 'error',
          priority: 82,
          label: '第 ' + line + ' 行 for 方向疑似死循环',
          question: '第 ' + line + ' 行 for 循环条件和步进方向相反（' + cond + ' 但步进是 ' + step + '），帮我检查是否会导致死循环？',
        });
      }
    }
  }
}

function checkWhileLoops(stripped, hints, seen) {
  const re = /\bwhile\s*\(/g;
  let match;
  while ((match = re.exec(stripped)) !== null) {
    if (isDoWhileClosing(stripped, match.index)) continue;
    const openIdx = stripped.indexOf('(', match.index);
    const paren = extractBalanced(stripped, openIdx, '(', ')');
    if (!paren) continue;
    const line = lineAt(stripped, match.index);
    const wsIdx = skipWs(stripped, paren.endIndex + 1);

    if (stripped[wsIdx] === ';') {
      const nextIdx = skipWs(stripped, wsIdx + 1);
      if (stripped[nextIdx] === '{') {
        pushHint(hints, seen, {
          id: 'SEMICOLON_AFTER_LOOP:' + line,
          rule: 'SEMICOLON_AFTER_LOOP',
          line,
          badge: 'warn',
          priority: 80,
          label: '第 ' + line + ' 行 while 后疑似多写了分号',
          question: '第 ' + line + ' 行的 while (...) 后面紧跟了一个分号，循环体不会反复执行，帮我确认一下这里逻辑。',
        });
      }
      continue;
    }

    if (stripped[wsIdx] !== '{') continue;
    const bodyObj = extractBalanced(stripped, wsIdx, '{', '}');
    if (!bodyObj) continue;

    const cond = paren.content.trim();
    if (!cond || /(\+\+|--|>>|scanf|cin|(?<![!<>=])=(?!=))/.test(cond)) continue;

    const body = bodyObj.content;
    if (/\b(break|return|goto|exit)\b/.test(body)) continue;

    const vars = Array.from(new Set(
      (cond.match(/\b[A-Za-z_]\w*\b/g) || [])
        .filter(name => !/^(true|false|nullptr|NULL|and|or|not|int|long|bool)$/.test(name))
    ));
    if (vars.length === 0 || vars.length > 2) continue;

    const mutated = vars.some(v => {
      const patterns = [
        new RegExp('\\b' + v + '\\s*(?:\\+\\+|--|[+\\-*/%&|^]?=[^=])'),
        new RegExp('(?:\\+\\+|--)\\s*\\b' + v + '\\b'),
        new RegExp('(?:>>|&)\\s*' + v + '\\b'),
        new RegExp('\\b' + v + '\\s*\\.\\s*(?:pop|erase|clear|resize|push|insert|assign|next)'),
        new RegExp('\\bswap\\s*\\([^)]*\\b' + v + '\\b'),
      ];
      return patterns.some(p => p.test(body));
    });

    if (!mutated) {
      pushHint(hints, seen, {
        id: 'WHILE_UNMODIFIED_COND:' + line,
        rule: 'WHILE_UNMODIFIED_COND',
        line,
        badge: 'warn',
        priority: 78,
        label: '第 ' + line + ' 行 while 变量未更新？',
        question: '第 ' + line + ' 行的 while (' + cond + ') 循环体中似乎没有修改条件变量（' + vars.join('、') + '），这会导致死循环吗？',
      });
    }
  }
}

function checkAssignInIf(stripped, hints, seen) {
  const re = /\bif\s*\(/g;
  let match;
  while ((match = re.exec(stripped)) !== null) {
    const openIdx = stripped.indexOf('(', match.index);
    const paren = extractBalanced(stripped, openIdx, '(', ')');
    if (!paren) continue;
    const cond = paren.content.trim();
    if (!cond || cond.indexOf(';') !== -1) continue;
    if (cond.startsWith('(') && cond.endsWith(')')) continue;
    if (/(?<![!<>=+\-*/%&|^])=(?!=)/.test(cond)) {
      const line = lineAt(stripped, match.index);
      pushHint(hints, seen, {
        id: 'ASSIGN_IN_IF:' + line,
        rule: 'ASSIGN_IN_IF',
        line,
        badge: 'warn',
        priority: 76,
        label: '第 ' + line + ' 行 if 条件疑用成赋值 =',
        question: '第 ' + line + ' 行的 if (' + cond + ') 里好像把 == 写成了单个 =，帮我检查这里是否有误？',
      });
    }
  }
}

function elementBytes(typeStr) {
  const norm = typeStr.replace(/\s+/g, ' ').trim();
  if (norm.indexOf('long long') !== -1 || norm === 'double') return 8;
  if (norm === 'short') return 2;
  if (norm === 'char' || norm === 'bool') return 1;
  return 4;
}

function computeArrayBytes(typeStr, dimsText) {
  const dims = [];
  const re = /\[\s*(\d+)\s*\]/g;
  let m;
  while ((m = re.exec(dimsText)) !== null) {
    dims.push(Number(m[1]));
  }
  if (!dims.length) return 0;
  let count = 1;
  for (let i = 0; i < dims.length; i++) {
    if (!Number.isFinite(dims[i]) || dims[i] <= 0) return 0;
    count *= dims[i];
    if (count > 100000000) break;
  }
  return count * elementBytes(typeStr);
}

function checkStackLargeArrays(stripped, hints, seen) {
  const lines = stripped.split('\n');
  let depth = 0;
  let skipStructDepth = -1;
  const declRe = /^\s*(?:const\s+)?(unsigned\s+(?:long\s+long|int)|long\s+long|int|double|float|short|char|bool)\s+([A-Za-z_]\w*)\s*((?:\[\s*\d+\s*\])+)\s*(?:=|;)/;

  for (let i = 0; i < lines.length; i++) {
    const lineText = lines[i];
    if (skipStructDepth < 0 && /\b(struct|class|namespace|enum)\b/.test(lineText) && lineText.indexOf('{') !== -1) {
      skipStructDepth = depth;
    }
    if (depth >= 1 && skipStructDepth < 0 && !/\bstatic\b/.test(lineText)) {
      const m = declRe.exec(lineText);
      if (m) {
        const bytes = computeArrayBytes(m[1], m[3]);
        if (bytes >= STACK_LIMIT_BYTES) {
          const line = i + 1;
          const kb = Math.round(bytes / KB);
          pushHint(hints, seen, {
            id: 'STACK_LARGE_ARRAY:' + line,
            rule: 'STACK_LARGE_ARRAY',
            line,
            badge: 'warn',
            priority: 74,
            label: '第 ' + line + ' 行局部数组约 ' + kb + ' KB',
            question: '第 ' + line + ' 行在函数栈区内开了较大数组 ' + m[2] + m[3] + '（约 ' + kb + ' KB），为什么容易爆栈导致 RE，应该怎么改？',
          });
        }
      }
    }
    for (let k = 0; k < lineText.length; k++) {
      if (lineText[k] === '{') depth++;
      else if (lineText[k] === '}') {
        depth = Math.max(0, depth - 1);
        if (skipStructDepth >= 0 && depth <= skipStructDepth) {
          skipStructDepth = -1;
        }
      }
    }
  }
}

function checkUnsyncedCin(stripped, hints, seen) {
  if (/\bsync_with_stdio\b/.test(stripped)) return;
  if (!/\bcin\s*>>/.test(stripped) || !/\bendl\b/.test(stripped)) return;
  const hasLoop = /\b(for|while)\s*\(/.test(stripped);
  if (!hasLoop) return;
  pushHint(hints, seen, {
    id: 'UNSYNCED_CIN_ENDL:0',
    rule: 'UNSYNCED_CIN_ENDL',
    line: 0,
    badge: 'warn',
    priority: 70,
    label: '未关同步 cin / endl 可能慢',
    question: '当前代码循环中使用了未关闭同步的 cin 和 endl，大数据输入输出时为什么容易 TLE？该怎么优化？',
  });
}

export function inspectCppCodeHints(code, language) {
  if (!isCppLanguage(language)) return [];
  if (!code || typeof code !== 'string' || code.length > MAX_INSPECT_LENGTH) return [];
  const stripped = stripCommentsAndStrings(code);
  const hints = [];
  const seen = new Set();

  checkForLoops(stripped, hints, seen);
  checkWhileLoops(stripped, hints, seen);
  checkAssignInIf(stripped, hints, seen);
  checkStackLargeArrays(stripped, hints, seen);
  checkUnsyncedCin(stripped, hints, seen);

  hints.sort((a, b) => b.priority - a.priority || (a.line || 0) - (b.line || 0));
  return hints;
}

function firstErrorLine(raw) {
  if (!raw || typeof raw !== 'string') return '';
  const line = raw.split(/\r?\n/).map(s => s.trim()).find(Boolean) || '';
  return line.length > 60 ? line.slice(0, 57) + '...' : line;
}

export function buildVerdictPrompts(verdictHistory, lastTestJudge) {
  const prompts = [];
  const history = Array.isArray(verdictHistory) ? verdictHistory : [];
  const latest = history.length ? history[history.length - 1] : null;

  if (latest) {
    const s = Number(latest.status);
    if (s === 1) {
      prompts.push({
        id: 'VERDICT_TLE:' + (latest.submitId || history.length),
        badge: 'error',
        priority: 100,
        label: '排查 TLE / 死循环',
        question: '刚才提交超时（TLE）了，帮我检查当前代码是否存在死循环或时间复杂度过高。',
      });
    } else if (s === -2) {
      const errSnippet = firstErrorLine(latest.errorMessage);
      prompts.push({
        id: 'VERDICT_CE:' + (latest.submitId || history.length),
        badge: 'error',
        priority: 98,
        label: '解释编译错误 (CE)',
        question: errSnippet
          ? '提交编译失败（CE），报错摘要：`' + errSnippet + '`，帮我解释原因并指明修改方向。'
          : '刚才提交编译失败（CE），帮我检查当前代码的语法或头文件问题。',
      });
    } else if (s === 2 || s === 3) {
      const label = s === 2 ? 'MLE' : 'RE';
      prompts.push({
        id: 'VERDICT_' + label + ':' + (latest.submitId || history.length),
        badge: 'error',
        priority: 96,
        label: '排查 ' + label,
        question: '提交出现 ' + label + '，帮我检查当前代码的数组越界、空指针、递归栈或内存占用问题。',
      });
    } else if (s === -1) {
      let consecutiveWa = 0;
      for (let i = history.length - 1; i >= 0; i--) {
        if (Number(history[i].status) === -1) consecutiveWa++;
        else break;
      }
      if (consecutiveWa >= 2) {
        prompts.push({
          id: 'VERDICT_WA_STREAK:' + consecutiveWa + ':' + (latest.submitId || history.length),
          badge: 'warn',
          priority: 95,
          label: '连续 ' + consecutiveWa + ' 次 WA 找边界',
          question: '这题已经连续 WA 了 ' + consecutiveWa + ' 次，结合我最近的修改帮我排查遗漏的边界条件或逻辑漏洞。',
        });
      } else {
        prompts.push({
          id: 'VERDICT_WA:' + (latest.submitId || history.length),
          badge: 'warn',
          priority: 85,
          label: '为什么 WA 了',
          question: '刚才提交返回 WA，先不要直接给满分代码，帮我定位当前代码在哪个逻辑或样例上会错。',
        });
      }
    }
  }

  if (lastTestJudge && lastTestJudge.status !== undefined && lastTestJudge.status !== null) {
    const ts = Number(lastTestJudge.status);
    if (ts === -2) {
      const errSnippet = firstErrorLine(lastTestJudge.stderr);
      prompts.push({
        id: 'TEST_CE:' + (lastTestJudge.ts || 'latest'),
        badge: 'error',
        priority: 92,
        label: '自测编译失败',
        question: errSnippet
          ? '刚才在线自测编译报错：`' + errSnippet + '`，帮我看看问题出在哪里。'
          : '刚才在线自测编译失败，帮我排查一下语法或头文件问题。',
      });
    } else if (ts !== 0 && ts !== -10) {
      prompts.push({
        id: 'TEST_FAIL:' + ts + ':' + (lastTestJudge.ts || 'latest'),
        badge: 'warn',
        priority: 90,
        label: '自测结果不对',
        question: '刚才在线自测没有通过预期（或运行异常），帮我对照样例逐步追踪当前代码的执行过程。',
      });
    }
  }

  prompts.sort((a, b) => b.priority - a.priority);
  return prompts;
}
