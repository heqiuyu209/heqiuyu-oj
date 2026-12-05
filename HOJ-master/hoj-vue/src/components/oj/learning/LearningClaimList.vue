<template>
  <section class="learning-claims">
    <div class="bar">
      <span class="label">我的学习卡点</span>
      <el-select v-model="status" size="mini" clearable placeholder="全部状态" class="filter"
        :disabled="!signedIn || loading" @change="load">
        <el-option v-for="item in filters" :key="item.value" :label="item.label" :value="item.value" />
      </el-select>
      <el-button size="mini" :disabled="!signedIn" :loading="loading" @click="load">刷新</el-button>
    </div>

    <p v-if="!signedIn" class="hint">
      登录后才能查看自己的学习卡点。
      <el-button type="text" size="mini" @click="login">去登录</el-button>
    </p>

    <template v-else>
      <p v-if="error" role="alert" class="error">{{ error }}</p>

      <!-- 单条卡点详情：只读展示，不提供任何推进状态的入口 -->
      <div v-if="detail && detail.claim" class="detail">
        <div class="detail-head">
          <el-button type="text" size="mini" @click="close">返回列表</el-button>
        </div>
        <div class="head">
          <span class="title">{{ detail.claim.title }}</span>
          <span class="status" :class="statusClass(detail.claim.status)">{{ detail.claim.status_name }}</span>
        </div>
        <p class="meta">适用范围 {{ scopeText(detail.claim) }}</p>
        <p v-if="detail.claim.scope_note" class="meta">限定细节 {{ detail.claim.scope_note }}</p>
        <p class="meta">事件时间 {{ timeText(detail.claim.event_at) }}</p>
        <p class="meta">记录时间 {{ timeText(detail.claim.recorded_at) }}</p>
        <p class="meta">诊断覆盖范围 {{ detail.claim.diagnostic_coverage || '未记录' }}</p>
        <p v-if="detail.claim.next_review_at" class="meta">约定复验 {{ timeText(detail.claim.next_review_at) }}</p>
        <p class="meta">
          证据 {{ detail.evidence_count || 0 }} 条（支持 {{ detail.supported || 0 }} · 反驳 {{ detail.refuted || 0 }}）
        </p>
        <ul v-if="detail.evidence && detail.evidence.length" class="evidence">
          <li v-for="(item, index) in detail.evidence" :key="index" class="evidence-item">
            <span class="kind">{{ kindText(item.evidence_kind) }}</span>
            <span class="dir" :class="item.supports === 1 ? 'up' : 'down'">{{ item.supports === 1 ? '支持' : '反驳' }}</span>
            <span class="ref">#{{ item.evidence_ref }}</span>
            <span v-if="item.verdict_revision != null" class="rev">裁决修订 {{ item.verdict_revision }}</span>
            <span v-if="item.scope_note" class="note">{{ item.scope_note }}</span>
            <el-button v-if="item.evidence_kind === 1 && isId(item.evidence_ref)" type="text" size="mini"
              @click="goSubmit(item.evidence_ref)">查看提交</el-button>
          </li>
        </ul>
        <p v-else class="meta">这条卡点还没有挂上证据。</p>
        <p v-if="detail.groups && detail.groups.length" class="meta">已归组 {{ groupText(detail.groups) }}</p>
      </div>

      <template v-else>
        <p v-if="loading" class="hint">正在读取学习卡点…</p>
        <p v-else-if="!claims.length && !error" class="hint">
          当前账号还没有记录到学习卡点。做完一次提交后，可核验的卡点会出现在这里。
        </p>
        <ul v-else class="rows">
          <li v-for="claim in claims" :key="claim.id" class="row" @click="open(claim)">
            <div class="row-head">
              <span class="title">{{ claim.title }}</span>
              <span class="status" :class="statusClass(claim.status)">{{ claim.status_name }}</span>
            </div>
            <p class="meta">适用范围 {{ scopeText(claim) }} · {{ timeText(claim.event_at) }}</p>
            <p class="meta">诊断覆盖范围 {{ claim.diagnostic_coverage || '未记录' }}</p>
          </li>
        </ul>
        <p v-if="claims.length && total > claims.length" class="hint">
          共 {{ total }} 条，这里显示最近 {{ claims.length }} 条。
        </p>
      </template>
    </template>
  </section>
</template>

<script>
/**
 * 学习卡点（语义记忆）只读视图。
 *
 * 只调用 memoryClaims / memoryClaim 两个读接口：列当前账号的卡点、看单条卡点的证据。
 * 首版不提供状态推进、证据挂载、合并归组等写入口，避免页面替学生做诊断判断（D3/D19）。
 * 本地没有卡点时也要能正常打开，空列表只给说明，不回退到续学状态。
 */
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

const STATUS_FILTERS = [
  { value: 10, label: '待验证' },
  { value: 20, label: '已复现' },
  { value: 30, label: '已复验通过' },
  { value: 40, label: '待复核' },
  { value: 50, label: '证据冲突·待复验' },
  { value: 60, label: '已解决' },
  { value: 70, label: '待归类' },
];
const SCOPE_NAMES = { 1: '知识点', 2: '单题', 3: '专题' };
const EVIDENCE_NAMES = { 1: '提交裁决', 2: '专项检查', 3: '待办操作', 4: '展示回执' };
const STATUS_CLASSES = { 10: 'gray', 20: 'blue', 30: 'green', 40: 'yellow', 50: 'red', 60: 'green', 70: 'purple' };
const ID_PATTERN = /^[1-9][0-9]{0,17}$/;

function timeText(value) {
  if (value == null || value === '') return '';
  if (Array.isArray(value)) {
    const part = index => String(value[index] == null ? 0 : value[index]).padStart(2, '0');
    return value[0] + '-' + part(1) + '-' + part(2) + ' ' + part(3) + ':' + part(4);
  }
  if (typeof value === 'number') return new Date(value).toLocaleString();
  return String(value).replace('T', ' ').slice(0, 19);
}

export default {
  props: { active: Boolean },
  data: () => ({ claims: [], detail: null, total: 0, status: null, loading: false, error: '', loaded: false }),
  computed: {
    filters: () => STATUS_FILTERS,
    signedIn() {
      return !!this.$store.getters.isAuthenticated;
    },
  },
  watch: {
    active: {
      immediate: true,
      handler(visible) {
        if (visible && !this.loaded) this.load();
      },
    },
  },
  methods: {
    async load() {
      this.claims = [];
      this.detail = null;
      this.total = 0;
      this.error = '';
      if (!this.signedIn) return;
      this.loading = true;
      try {
        const params = { limit: 50 };
        if (this.status !== null && this.status !== undefined && this.status !== '') params.status = this.status;
        const data = responseData(await api.memoryClaims(params));
        const rows = data && data.claims;
        this.claims = Array.isArray(rows) ? rows : [];
        this.total = data && data.total != null ? data.total : this.claims.length;
        this.loaded = true;
      } catch (e) {
        this.error = errorMessage(e) || '读取学习卡点失败';
      } finally {
        this.loading = false;
      }
    },
    async open(claim) {
      if (!claim || claim.id == null) return;
      this.error = '';
      this.loading = true;
      try {
        const data = responseData(await api.memoryClaim(claim.id));
        this.detail = data && data.claim ? data : null;
        if (!this.detail) this.error = '这条学习卡点暂时读不到';
      } catch (e) {
        this.detail = null;
        this.error = errorMessage(e) || '读取卡点详情失败';
      } finally {
        this.loading = false;
      }
    },
    close() {
      this.detail = null;
      this.error = '';
    },
    isId(value) {
      return ID_PATTERN.test(String(value == null ? '' : value));
    },
    goSubmit(submitId) {
      if (!this.isId(submitId)) return;
      this.$router.push('/submission-detail/' + submitId);
    },
    statusClass(status) {
      return STATUS_CLASSES[status] || 'gray';
    },
    scopeText(claim) {
      const name = SCOPE_NAMES[claim && claim.scope_kind] || '范围未标注';
      const ref = claim && claim.scope_ref;
      return ref == null || ref === '' ? name : name + ' #' + ref;
    },
    kindText(kind) {
      return EVIDENCE_NAMES[kind] || '其他证据';
    },
    groupText(groups) {
      return groups.map(item => item && item.group_id).filter(id => id != null).join('、') || '无';
    },
    timeText,
    login() {
      this.$store.dispatch('changeModalStatus', { mode: 'login', visible: true });
    },
  },
};
</script>

<style scoped>
.learning-claims { min-width: 0; }
.bar { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.bar .label { font-size: 12px; color: #909399; }
.bar .filter { width: 132px; }
.hint { margin: 6px 0 0; font-size: 12px; color: #909399; }
.error { margin: 6px 0 0; font-size: 12px; color: #f56c6c; }
.rows { list-style: none; margin: 0; padding: 0; }
.row {
  padding: 8px 10px;
  margin-bottom: 6px;
  border: 1px solid #ebeef5;
  border-radius: 4px;
  background: #fff;
  cursor: pointer;
}
.row:hover { border-color: #c6e2ff; background: #fafcff; }
.row-head { display: flex; align-items: baseline; flex-wrap: wrap; gap: 8px; }
.title { font-weight: 600; word-break: break-all; }
.status { font-size: 12px; }
.status.gray { color: #909399; }
.status.blue { color: #409eff; }
.status.green { color: #67c23a; }
.status.yellow { color: #e6a23c; }
.status.red { color: #f56c6c; }
.status.purple { color: #676fc1; }
.meta { margin: 4px 0 0; font-size: 12px; color: #606266; word-break: break-all; }
.detail { padding: 0; }
.detail-head { margin-bottom: 2px; }
.head { display: flex; align-items: baseline; flex-wrap: wrap; gap: 8px; }
.evidence { list-style: none; margin: 6px 0 0; padding: 0; }
.evidence-item {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
  padding: 4px 0;
  border-top: 1px dashed #ebeef5;
  font-size: 12px;
  color: #606266;
}
.evidence-item .kind { color: #303133; }
.evidence-item .dir.up { color: #67c23a; }
.evidence-item .dir.down { color: #f56c6c; }
.evidence-item .ref { font-variant-numeric: tabular-nums; }
.evidence-item .rev { color: #909399; }
.evidence-item .note { color: #909399; word-break: break-all; }
</style>
