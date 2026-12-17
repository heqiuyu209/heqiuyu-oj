const assert = require('assert').strict;
const path = require('path');
const { pathToFileURL } = require('url');

(async () => {
  const mod = await import(pathToFileURL(path.resolve(__dirname, '../src/common/codeQuickHints.js')));
  const { stripCommentsAndStrings, inspectCppCodeHints, buildVerdictPrompts } = mod;

  const badFor = [
    '#include <iostream>',
    'using namespace std;',
    'int main() {',
    '  for (int i = 0; i < 10; i--) {',
    '    cout << i;',
    '  }',
    '}',
  ].join('\n');
  const h1 = inspectCppCodeHints(badFor, 'C++17');
  assert(h1.some(h => h.rule === 'LOOP_WRONG_DIR' && h.line === 4), 'Expected LOOP_WRONG_DIR on line 4');

  const badSemi = [
    'int main() {',
    '  for (int i = 0; i < 5; i++); {',
    '    x++;',
    '  }',
    '  do { x--; } while (x > 0); {',
    '    int ok = 1;',
    '  }',
    '}',
  ].join('\n');
  const h2 = inspectCppCodeHints(badSemi, 'GNU G++20');
  assert.equal(h2.filter(h => h.rule === 'SEMICOLON_AFTER_LOOP').length, 1);
  assert.equal(h2.find(h => h.rule === 'SEMICOLON_AFTER_LOOP').line, 2);

  const badWhile = [
    'int main() {',
    '  int l = 0, r = 10;',
    '  while (l <= r) {',
    '    int mid = (l + r) >> 1;',
    '    if (mid > 5) {}',
    '  }',
    '  int t = 3;',
    '  while (t--) { int y = 1; }',
    '  while (l < r) { if (l == 2) break; }',
    '}',
  ].join('\n');
  const h3 = inspectCppCodeHints(badWhile, 'C++');
  assert.equal(h3.filter(h => h.rule === 'WHILE_UNMODIFIED_COND').length, 1);
  assert.equal(h3.find(h => h.rule === 'WHILE_UNMODIFIED_COND').line, 3);

  const badIf = [
    'int main() {',
    '  int a = 1, b = 2;',
    '  if (a = b) { return 0; }',
    '  if (int x = a; x == b) { return 1; }',
    '  if ((a = b)) { return 2; }',
    '}',
  ].join('\n');
  const h4 = inspectCppCodeHints(badIf, 'C++');
  assert.equal(h4.filter(h => h.rule === 'ASSIGN_IN_IF').length, 1);
  assert.equal(h4.find(h => h.rule === 'ASSIGN_IN_IF').line, 3);

  const badStack = [
    'int globalArr[1000005];',
    'int main() {',
    '  static int staticArr[1000005];',
    '  int localHuge[100005];',
    '  int small[100];',
    '}',
  ].join('\n');
  const h5 = inspectCppCodeHints(badStack, 'C++17');
  assert.equal(h5.filter(h => h.rule === 'STACK_LARGE_ARRAY').length, 1);
  assert.equal(h5.find(h => h.rule === 'STACK_LARGE_ARRAY').line, 4);

  const badIo = [
    'int main() {',
    '  for (int i = 0; i < 10; i++) {',
    '    int x; cin >> x; cout << x << endl;',
    '  }',
    '}',
  ].join('\n');
  const h6 = inspectCppCodeHints(badIo, 'C++');
  assert(h6.some(h => h.rule === 'UNSYNCED_CIN_ENDL'));

  const commentedFake = [
    'int main() {',
    '  ios::sync_with_stdio(false);',
    '  // for (int i = 0; i < 10; i--) {}',
    '  const char* s = "if (a = b) while (x > 0) { }";',
    '}',
  ].join('\n');
  assert.equal(inspectCppCodeHints(commentedFake, 'C++').length, 0);
  assert.equal(inspectCppCodeHints(badFor, 'Python3').length, 0);
  assert.equal(stripCommentsAndStrings('a\n// b\nc').split('\n').length, 3);

  const vPrompts = buildVerdictPrompts(
    [{ submitId: 1, status: -1 }, { submitId: 2, status: -1 }],
    { status: -2, stderr: 'main.cpp:5: error: undeclared', ts: 123 }
  );
  assert.equal(vPrompts.length, 2);
  assert(vPrompts[0].label.includes('连续 2 次 WA'));
  assert(vPrompts[1].label.includes('自测编译失败'));

  console.log('code-quick-hints-ok');
})();
