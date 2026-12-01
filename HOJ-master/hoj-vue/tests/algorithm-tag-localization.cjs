const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { test } = require('node:test');

const dictionary = fs.readFileSync(path.join(__dirname, '../src/i18n/algorithmTags.js'));
const translations = import('data:text/javascript;base64,' + dictionary.toString('base64'));
const taxonomy = require('../../hoj-springboot/DataBackup/src/main/resources/algorithm-topics.json');
const chinese = /\p{Script=Han}/u;

test('all preset labels round-trip between Chinese and English', async () => {
  const { algorithmTagLabel } = await translations;
  for (const { name, aliases } of taxonomy) {
    const english = algorithmTagLabel(name, 'en-US');
    assert.doesNotMatch(english, chinese, name);
    assert.equal(algorithmTagLabel(english, 'zh-CN'), name);

    for (const alias of aliases) {
      if (chinese.test(alias)) {
        assert.doesNotMatch(algorithmTagLabel(alias, 'en-US'), chinese, alias);
      } else if (!['2-sat', '2sat', 'kmp'].includes(alias)) {
        assert.match(algorithmTagLabel(alias, 'zh-CN'), chinese, alias);
      }
    }
  }
});

test('remote tags support both search languages and custom labels remain readable', async () => {
  const { algorithmTagLabel, matchesAlgorithmTag } = await translations;
  assert.equal(algorithmTagLabel('brute force', 'zh-CN'), '暴力枚举');
  assert.equal(algorithmTagLabel('implementation', 'zh-CN'), '模拟');
  assert.equal(algorithmTagLabel('implementation', 'zh-TW'), '模擬');
  assert.equal(algorithmTagLabel('implementation', 'en-US'), 'Implementation');
  assert.equal(algorithmTagLabel('模拟', 'en-US'), 'Simulation');
  assert.equal(algorithmTagLabel('贪心', 'en-US'), 'Greedy');
  assert.equal(algorithmTagLabel('hashing', 'zh-TW'), '雜湊');
  assert.equal(algorithmTagLabel('俱乐部自定义', 'en-US'), '俱乐部自定义');
  assert(matchesAlgorithmTag('binary search', '二分'));
  assert(matchesAlgorithmTag('implementation', '模拟'));
  assert(matchesAlgorithmTag('二分', '  binary SEARCH  '));
  assert(matchesAlgorithmTag('dp', '動態規劃'));
  assert(!matchesAlgorithmTag('greedy', '数论'));
});
