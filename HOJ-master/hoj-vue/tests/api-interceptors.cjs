const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { test } = require('node:test');
const vm = require('node:vm');
const axios = require('axios');

const source = fs.readFileSync(path.join(__dirname, '../src/common/api.js'), 'utf8')
  .replace(/^import (\w+Api) from .*$/gm, 'const $1 = {};')
  .replace(/^import .*$/gm, '')
  .replace('export default api', '');

function setup(adapter) {
  const client = axios.create({ adapter });
  client.Cancel = axios.Cancel;
  const events = [];
  const store = {
    getters: { authEpoch: 1 },
    commit: name => events.push(name),
    dispatch: async name => events.push(name),
  };
  vm.runInNewContext(source, {
    axios: client, store, Blob,
    localStorage: { getItem: () => 'test-token' },
    navigator: { userAgent: 'desktop' },
    i18n: { t: key => key },
    mMessage: { error: text => events.push(['message', text]) },
    Vue: { prototype: { $notify: { error: ({ message }) => events.push(['notify', message]) } } },
    router: { push: route => events.push(route) },
  });
  return { client, events, store };
}

test('a rejected request keeps the original error and reports it once per channel', async () => {
  const { client, events } = setup(() => assert.fail('unexpected HTTP request'));
  const failure = new Error('request rejected');
  client.interceptors.request.use(config => {
    failure.response = { config, status: 500, headers: {}, data: { msg: 'request rejected' } };
    throw failure;
  });
  await assert.rejects(client.get('/api/test'), error => error === failure);
  assert.deepEqual(events, [['message', 'request rejected'], ['notify', 'request rejected']]);
});

test('inline admin errors still redirect or refresh permissions without notifications', async () => {
  const { client, events } = setup(async config => {
    const status = Number(config.url.split('/').pop());
    throw Object.assign(new Error('denied'), { response: { config, status, headers: {}, data: { msg: 'denied' } } });
  });
  await assert.rejects(client.get('/api/admin/403', { hojInlineError: true }), /denied/);
  assert.deepEqual(events, ['refreshUserAuthInfo', '/admin']);
  events.length = 0;
  await assert.rejects(client.get('/api/admin/401', { hojInlineError: true }), /denied/);
  assert.deepEqual(events, ['/admin/login', 'clearUserInfoAndToken']);
});

test('a late 401 cannot refresh the token or log out a newer session', async () => {
  const { client, events, store } = setup(async config => {
    store.getters.authEpoch++;
    const headers = { 'refresh-token': 'true', authorization: 'obsolete' };
    throw Object.assign(new Error('expired'), { response: { config, status: 401, headers, data: {} } });
  });
  await assert.rejects(client.get('/api/test'), axios.isCancel);
  assert.deepEqual(events, []);
});
