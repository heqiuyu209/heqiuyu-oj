<template>
  <div class="cf-round-import">
    <el-button size="small" icon="el-icon-download" @click="open">导入 CF 整场</el-button>
    <el-dialog title="导入 Codeforces 比赛" :visible.sync="visible" width="640px" append-to-body
      custom-class="cf-round-import-dialog" :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy">
      <div class="cf-round-controls">
        <el-input v-model.trim="contestInput" size="small" placeholder="CF 比赛链接或编号"
          aria-label="CF 比赛链接或编号" :disabled="busy" @keyup.enter.native="readPreview" />
        <el-button size="small" :disabled="busy || !contestInput" @click="readPreview">读取题单</el-button>
      </div>
      <el-select v-model="recentId" filterable clearable size="small" placeholder="选择最近结束的公开比赛"
        class="cf-round-recent" :loading="loadingRecent" :disabled="busy" @change="selectRound">
        <el-option v-for="round in recent" :key="round.id" :label="round.name" :value="round.id" />
      </el-select>
      <small v-if="stale" class="cf-round-note">CF 比赛目录暂未更新，可输入比赛链接重试。</small>

      <div v-if="preview" class="cf-round-preview">
        <div class="cf-round-heading">
          <strong>{{ preview.title }}</strong>
          <a :href="preview.sourceUrl" target="_blank" rel="noopener noreferrer">CF 整场题面 ↗</a>
        </div>
        <p v-if="preview.trainingId" class="cf-round-note" role="status">该场比赛已有训练。</p>
        <p v-else-if="preview.cataloguePending" class="cf-round-note" role="status">题目目录正在更新，稍后可重新读取。</p>
        <template v-else>
          <el-table :data="preview.problems" row-key="problemId" size="small" max-height="260">
            <el-table-column prop="problemId" label="题号" width="112" />
            <el-table-column prop="title" label="题目" min-width="144" />
            <el-table-column label="题面" min-width="116">
              <template slot-scope="{ row }">
                <span>{{ statuses[row.status] }}</span>
                <small v-if="row.message" class="cf-round-note">{{ row.message }}</small>
              </template>
            </el-table-column>
          </el-table>
          <p v-if="hasMissing && !preview.captureEnabled" class="cf-round-note">题面采集已暂停，补齐题面后可创建草稿。</p>
          <div class="cf-round-heading cf-round-options">
            <el-select v-model="categoryId" filterable size="small" placeholder="选择训练分类" :disabled="busy">
              <el-option v-for="item in categories" :key="item.id" :label="item.name" :value="item.id" />
            </el-select>
            <el-button v-if="canCollect" type="text" size="small" :disabled="busy" @click="$refs.file.click()">
              导入整场 HTML
            </el-button>
            <input ref="file" type="file" accept=".html,.htm,text/html" hidden @change="readFile" />
          </div>
        </template>
      </div>
      <p v-if="progress" class="cf-round-note" role="status">{{ progress }}</p>
      <p v-if="error" class="cf-round-error" role="alert">{{ error }}</p>
      <span slot="footer">
        <el-button size="small" :disabled="busy" @click="visible = false">关闭</el-button>
        <el-button v-if="preview && preview.trainingId" size="small" type="primary" @click="edit(preview.trainingId)">
          打开已有训练
        </el-button>
        <el-button v-else-if="preview && !preview.cataloguePending" size="small" type="primary"
          data-hoj-cf-contest :loading="busy" :disabled="!categoryId || (!preview.ready && !canCollect)" @click="importRound">
          {{ preview.ready ? '创建训练草稿' : '采集并创建草稿' }}
        </el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import api from '@/common/api';

const CHANNEL = 'hoj-codeforces-round-v1';
const LIMIT = 4 * 1024 * 1024;
const STATUSES = { REUSE: '复用题库', READY: '题面就绪', MISSING: '待采集', BLOCKED: '需检查题库' };
const OPEN_SOURCE = '请打开上方的「CF 整场题面」，等题面显示后再点采集。';
const CAPTURE_ERRORS = {
  HOJ_NOT_CONNECTED: '请先在 CDUTETC Kit 连接当前 CDUTETC OJ 站点。',
  EXTENSION_UNAVAILABLE: 'CDUTETC Kit 后台暂未就绪。重新加载本地扩展后，请刷新这页。',
  SOURCE_UNAVAILABLE: 'Codeforces 未显示整场题面。' + OPEN_SOURCE,
  STATEMENT_TOO_LARGE: '整场题面超过 4 MiB。',
  USER_CLICK_REQUIRED: '请重新点击「采集并创建草稿」。',
};

function contestId(input) {
  const value = input.trim();
  if (/^[1-9]\d{0,9}$/.test(value)) return Number(value);
  try {
    const url = new URL(value);
    const match = /^\/contest\/([1-9]\d{0,9})(?:\/problems)?\/?$/.exec(url.pathname);
    if (url.origin === 'https://codeforces.com' && !url.username && !url.password && match) return Number(match[1]);
  } catch (error) {
    return 0;
  }
  return 0;
}

function readWithExtension(id, onReceived) {
  return new Promise((resolve, reject) => {
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    const nonce = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('');
    const origin = window.location.origin;
    let received = false;
    const finish = () => {
      clearTimeout(timeout);
      window.removeEventListener('message', receive);
    };
    const receive = event => {
      const payload = event.data;
      if (event.source !== window || event.origin !== origin || !payload || payload.channel !== CHANNEL ||
          payload.direction !== 'extension' || payload.nonce !== nonce) return;
      if (payload.phase === 'received') {
        received = true;
        onReceived();
        return;
      }
      finish();
      const result = payload.result;
      if (result && result.ok && typeof result.html === 'string') resolve(result.html);
      else reject(new Error(CAPTURE_ERRORS[result?.reason] || 'CDUTETC Kit 无法采集整场题面，请更新扩展并刷新训练管理页。'));
    };
    const timeout = setTimeout(() => {
      finish();
      reject(new Error(received
        ? 'CDUTETC Kit 已响应，但题面读取超时。' + OPEN_SOURCE
        : '当前页未收到 CDUTETC Kit 响应。请在浏览器扩展管理中重新加载本地 CDUTETC Kit，再刷新这页。'));
    }, 22000);
    window.addEventListener('message', receive);
    window.postMessage({ channel: CHANNEL, direction: 'page', nonce, contestId: id, reportProgress: true }, origin);
  });
}

export default {
  name: 'CodeforcesTrainingImport',
  data: () => ({
    visible: false, contestInput: '', recentId: null, recent: [], stale: false, loadingRecent: false,
    preview: null, html: '', busy: false, error: '', progress: '', categories: [], categoryId: null,
    statuses: STATUSES,
  }),
  computed: {
    hasMissing() { return this.preview?.problems.some(problem => problem.status === 'MISSING'); },
    canCollect() {
      return this.preview?.captureEnabled && this.hasMissing &&
        !this.preview.problems.some(problem => problem.status === 'BLOCKED');
    },
  },
  watch: {
    contestInput(value) {
      if (this.recentId !== contestId(value)) this.recentId = null;
      this.preview = null;
      this.html = '';
      this.error = '';
    },
  },
  methods: {
    open() {
      this.visible = true;
      if (this.loadingRecent) return;
      this.loadingRecent = true;
      api.admin_getCodeforcesContests().then(({ data }) => {
        this.recent = data.data.contests;
        this.stale = data.data.stale;
      }).catch(() => { this.stale = true; }).finally(() => { this.loadingRecent = false; });
      api.getTrainingFilters().then(({ data }) => {
        this.categories = data.data.categories;
        if (!this.categories.some(category => category.id === this.categoryId)) {
          this.categoryId = this.categories.find(category => category.course === 'general')?.id || null;
        }
      }).catch(() => { this.error = '暂时无法读取训练分类。'; });
    },
    selectRound(id) {
      if (!id) return;
      this.contestInput = String(id);
      this.$nextTick(this.readPreview);
    },
    async fetchPreview(id, html) {
      const { data } = await api.admin_previewCodeforcesTraining({ contestId: id, html });
      this.preview = data.data;
      this.html = html;
    },
    readPreview() {
      const id = contestId(this.contestInput);
      if (!id || id > 2147483647) {
        this.error = '请输入 Codeforces 常规比赛链接或有效编号。';
        return;
      }
      return this.work('正在核对题单', () => this.fetchPreview(id, this.html));
    },
    readFile(event) {
      const file = event.target.files[0];
      event.target.value = '';
      if (!file || !this.preview) return;
      const id = this.preview.contestId;
      return this.work('正在读取整场题面', async () => {
        if (file.size > LIMIT) throw new Error('整场网页 HTML 最大为 4 MiB。');
        await this.fetchPreview(id, await file.text());
      });
    },
    importRound() {
      const id = this.preview.contestId;
      return this.work(this.preview.ready ? '正在创建训练草稿' : '正在连接 CDUTETC Kit', async () => {
        if (!this.preview.ready) {
          const html = await readWithExtension(id, () => {
            this.progress = 'CDUTETC Kit 已响应，正在读取 Codeforces 题面';
          });
          await this.fetchPreview(id, html);
        }
        if (this.preview.trainingId) {
          this.edit(this.preview.trainingId);
          return;
        }
        if (!this.preview.ready) {
          this.error = '题单还有题面需要补齐。';
          return;
        }
        this.progress = '正在创建训练草稿';
        const { data } = await api.admin_importCodeforcesTraining({
          contestId: id, categoryId: this.categoryId, html: this.html,
        });
        this.$emit('imported');
        if (data.data.created) this.$message.success('训练草稿已创建，可查看题单后发布。');
        this.edit(data.data.trainingId);
      });
    },
    async work(progress, action) {
      if (this.busy) return;
      this.busy = true;
      this.error = '';
      this.progress = progress;
      try {
        await action();
      } catch (error) {
        this.error = error?.data?.msg || error?.response?.data?.msg || error?.message || '导入暂未完成，请重试。';
      } finally {
        this.busy = false;
        this.progress = '';
      }
    },
    edit(trainingId) {
      this.visible = false;
      this.$router.push({ name: 'admin-edit-training', params: { trainingId } });
    },
  },
};
</script>

<style scoped>
.cf-round-import { display: inline-block; }
.cf-round-controls, .cf-round-heading { display: flex; align-items: center; gap: 10px; }
.cf-round-controls .el-input { flex: 1; min-width: 0; }
.cf-round-recent { width: 100%; margin-top: 10px; }
.cf-round-preview { margin-top: 20px; }
.cf-round-heading { justify-content: space-between; flex-wrap: wrap; }
.cf-round-heading a { color: var(--accent, #2086a2); }
.cf-round-options { margin-top: 14px; }
.cf-round-note { display: block; margin: 6px 0; color: var(--muted, #68828f); }
.cf-round-error { margin: 10px 0 0; color: #d64040; }
</style>
<style>
.cf-round-import-dialog.el-dialog { max-width: calc(100% - 24px); }
</style>
