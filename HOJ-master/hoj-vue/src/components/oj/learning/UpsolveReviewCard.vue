<template>
  <el-card v-if="review || loading || error" shadow="never" class="upsolve-review-card">
    <div slot="header" class="upsolve-head">
      <div>
        <strong><i class="el-icon-document-checked" aria-hidden="true" /> 赛后补题复盘单</strong>
        <small>自动筛出赛时卡住未过与高罚时题目，并关联对应站内讲义与学习路线。</small>
      </div>
      <el-button type="text" icon="el-icon-refresh" :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-alert v-if="error" :title="error" type="warning" :closable="false" show-icon />
    <div v-else-if="loading && !review" class="upsolve-loading" role="status">
      <i class="el-icon-loading" /> 正在整理本场复盘清单...
    </div>
    <template v-else-if="review">
      <div class="upsolve-summary">
        <el-tag size="small" type="success">赛内通过 {{ review.summary.solvedInRun }} / {{ review.summary.total }}</el-tag>
        <el-tag v-if="review.summary.unsolvedAttempted" size="small" type="danger">赛时卡住未过 {{ review.summary.unsolvedAttempted }}</el-tag>
        <el-tag v-if="review.summary.highPenaltySolved" size="small" type="warning">高罚时待复盘 {{ review.summary.highPenaltySolved }}</el-tag>
        <el-tag v-if="review.summary.upsolvedAfter" size="small" type="primary">赛后已补题 {{ review.summary.upsolvedAfter }}</el-tag>
        <el-tag v-if="review.summary.unsolvedUntouched" size="small" type="info">未尝试 {{ review.summary.unsolvedUntouched }}</el-tag>
      </div>

      <el-table :data="review.items" size="small" row-key="pid" class="upsolve-table">
        <el-table-column width="44" align="center">
          <template slot="header">
            <el-checkbox :value="allSelected" :indeterminate="indeterminate" @change="toggleAll" />
          </template>
          <template slot-scope="{ row }">
            <el-checkbox
              :value="selectedPids.includes(row.pid)"
              :disabled="row.alreadyInTodo"
              @change="toggleRow(row.pid, $event)"
            />
          </template>
        </el-table-column>
        <el-table-column prop="displayId" label="题号" width="76" />
        <el-table-column label="题目" min-width="180">
          <template slot-scope="{ row }">
            <router-link :to="problemRoute(row)" class="upsolve-problem-link">{{ row.title }}</router-link>
            <el-tag v-if="row.alreadyInTodo" size="mini" type="info" class="upsolve-inline-tag">已在待办</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="复盘分类" width="136">
          <template slot-scope="{ row }">
            <el-tag size="mini" :type="categoryType(row.category)">{{ categoryLabel(row) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="关联知识点与讲义" min-width="220">
          <template slot-scope="{ row }">
            <div v-if="row.tags && row.tags.length" class="upsolve-tags">
              <el-tag v-for="tag in row.tags.slice(0, 4)" :key="tag" size="mini" effect="plain">{{ tag }}</el-tag>
            </div>
            <div v-if="row.lesson || (row.lectures && row.lectures.length)" class="upsolve-links">
              <router-link v-if="row.lesson" :to="{ name: 'Knowledge', query: { lesson: row.lesson.lessonId } }">
                <i class="el-icon-guide" aria-hidden="true" /> {{ row.lesson.title }}
              </router-link>
              <router-link
                v-for="doc in row.lectures"
                :key="doc.documentId"
                :to="{ name: 'KnowledgeDocument', params: { documentID: doc.documentId }, query: { version: doc.version } }"
              >
                <i class="el-icon-reading" aria-hidden="true" /> {{ doc.title }}
              </router-link>
            </div>
            <span v-else-if="!row.tags || !row.tags.length" class="upsolve-muted">—</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="upsolve-footer">
        <div class="upsolve-due">
          <span>计划补题截止</span>
          <el-date-picker
            v-model="dueDate"
            type="date"
            size="mini"
            value-format="yyyy-MM-dd"
            :picker-options="pickerOptions"
            placeholder="默认 7 天后"
          />
        </div>
        <div class="upsolve-actions">
          <el-button
            type="primary"
            size="small"
            icon="el-icon-plus"
            :loading="adding"
            :disabled="!selectedPids.length"
            @click="addSelectedToTodo"
          >
            一键加入待补题待办（{{ selectedPids.length }}）
          </el-button>
          <el-button
            size="small"
            icon="el-icon-notebook-2"
            :loading="creatingNote"
            @click="generateReviewNote"
          >
            生成赛后复盘笔记
          </el-button>
          <router-link to="/learning" class="upsolve-workbench-link">去学习工作台查看</router-link>
        </div>
      </div>
    </template>
  </el-card>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

export default {
  name: 'UpsolveReviewCard',
  props: {
    sourceType: { type: String, required: true },
    sourceId: { type: [Number, String], required: true },
  },
  data: () => ({
    loading: false,
    adding: false,
    creatingNote: false,
    error: '',
    review: null,
    selectedPids: [],
    dueDate: '',
    pickerOptions: {
      disabledDate(time) {
        const today = new Date();
        today.setHours(0, 0, 0, 0);
        return time.getTime() < today.getTime();
      },
    },
  }),
  computed: {
    uid() {
      return (this.$store.getters.userInfo && this.$store.getters.userInfo.uid) || '';
    },
    selectablePids() {
      if (!this.review || !this.review.items) return [];
      return this.review.items.filter(item => !item.alreadyInTodo).map(item => item.pid);
    },
    allSelected() {
      return this.selectablePids.length > 0 && this.selectablePids.every(pid => this.selectedPids.includes(pid));
    },
    indeterminate() {
      return this.selectedPids.length > 0 && !this.allSelected;
    },
  },
  watch: {
    sourceId() {
      this.load();
    },
  },
  mounted() {
    this.load();
  },
  methods: {
    async load() {
      if (!this.uid || !this.sourceId) return;
      this.loading = true;
      this.error = '';
      try {
        const req = this.sourceType === 'VP'
          ? api.vpUpsolveReview(this.sourceId)
          : api.contestUpsolveReview(this.sourceId);
        const data = responseData(await req);
        this.review = data;
        this.selectedPids = (data.items || [])
          .filter(item => item.recommended && !item.alreadyInTodo)
          .map(item => item.pid);
      } catch (e) {
        this.review = null;
        this.error = errorMessage(e);
      } finally {
        this.loading = false;
      }
    },
    toggleRow(pid, checked) {
      if (checked) {
        if (!this.selectedPids.includes(pid)) this.selectedPids = [...this.selectedPids, pid];
      } else {
        this.selectedPids = this.selectedPids.filter(id => id !== pid);
      }
    },
    toggleAll(checked) {
      this.selectedPids = checked ? this.selectablePids.slice() : [];
    },
    problemRoute(row) {
      if (row.publicPractice && row.problemId) {
        return { name: 'ProblemDetails', params: { problemID: String(row.problemId) } };
      }
      if (this.sourceType === 'CONTEST') {
        return { name: 'ContestProblemDetails', params: { contestID: String(this.sourceId), problemID: String(row.displayId) } };
      }
      if (this.review && this.review.contestId) {
        return { name: 'ContestProblemDetails', params: { contestID: String(this.review.contestId), problemID: String(row.displayId) } };
      }
      if (this.review && this.review.trainingId) {
        return { name: 'TrainingProblemDetails', params: { trainingID: String(this.review.trainingId), problemID: String(row.problemId) } };
      }
      return { name: 'ProblemDetails', params: { problemID: String(row.problemId) } };
    },
    categoryLabel(row) {
      if (row.category === 'UNSOLVED_ATTEMPTED') return '未过 · 罚时 ' + row.inRunWrongAttempts + ' 次';
      if (row.category === 'HIGH_PENALTY_SOLVED') return '高罚时 · 错 ' + row.inRunWrongAttempts + ' 次';
      if (row.category === 'UNSOLVED_UNTOUCHED') return '赛时未尝试';
      if (row.category === 'UPSOLVED') return '赛后已补题';
      return '赛内已通过';
    },
    categoryType(category) {
      if (category === 'UNSOLVED_ATTEMPTED') return 'danger';
      if (category === 'HIGH_PENALTY_SOLVED') return 'warning';
      if (category === 'UPSOLVED') return 'primary';
      if (category === 'SOLVED') return 'success';
      return 'info';
    },
    async generateReviewNote() {
      if (!this.review || this.creatingNote) return;
      this.creatingNote = true;
      try {
        const isVp = this.sourceType === 'VP';
        const lines = [];
        if (isVp) {
          lines.push('## VP 赛后复盘 @vp:' + this.sourceId);
        } else {
          lines.push('## 比赛赛后复盘 #' + this.sourceId);
        }
        lines.push('');
        lines.push('#赛后复盘 ' + (isVp ? '#VP复盘' : '#补题清单'));
        lines.push('');
        const focusItems = (this.review.items || []).filter(item =>
          ['UNSOLVED_ATTEMPTED', 'HIGH_PENALTY_SOLVED', 'UNSOLVED_UNTOUCHED'].includes(item.category)
        );
        const links = isVp ? [{ type: 'vp', ref: String(this.sourceId), label: 'VP #' + this.sourceId }] : [];
        if (focusItems.length) {
          lines.push('### 待复盘与补题列表');
          focusItems.forEach(item => {
            const ref = item.problemId ? String(item.problemId) : String(item.displayId);
            lines.push('- @problem:' + ref + ' ' + item.title + '（' + this.categoryLabel(item) + '）');
            links.push({ type: 'problem', ref, label: ref });
            if (item.lectures && item.lectures.length) {
              item.lectures.forEach(doc => {
                lines.push('  - 参考讲义：@doc:' + doc.documentId + ' ' + doc.title);
                links.push({ type: 'doc', ref: String(doc.documentId), label: doc.title });
              });
            }
          });
        } else {
          lines.push('### 总结');
          lines.push('- 本场题目已全部通过，记录关键解题技巧与优化点。');
        }
        await api.createReviewNote({
          title: (isVp ? 'VP #' : '比赛 #') + this.sourceId + ' 赛后复盘',
          contentMd: lines.join('\n'),
          sourceKind: isVp ? 'VP' : 'CONTEST',
          sourceRef: String(this.sourceId),
          tags: isVp ? ['赛后复盘', 'VP复盘'] : ['赛后复盘'],
          links,
        });
        this.$message.success('已生成赛后复盘笔记，可在学习工作台查看');
      } catch (e) {
        this.$message.error(errorMessage(e));
      } finally {
        this.creatingNote = false;
      }
    },
    async addSelectedToTodo() {
      if (!this.selectedPids.length || this.adding) return;
      this.adding = true;
      try {
        const res = responseData(await api.addUpsolveTodos({
          sourceType: this.sourceType,
          sourceId: Number(this.sourceId),
          problemIds: this.selectedPids,
          dueDate: this.dueDate || undefined,
        }));
        this.$message.success(
          '已加入 ' + res.addedCount + ' 道补题待办'
            + (res.skippedCount ? '（跳过已存在 ' + res.skippedCount + ' 道）' : '')
        );
        this.$root.$emit('hoj:account-tasks-changed', this.uid);
        await this.load();
      } catch (e) {
        this.$message.error(errorMessage(e));
      } finally {
        this.adding = false;
      }
    },
  },
};
</script>

<style scoped>
.upsolve-review-card { margin-top: 16px; margin-bottom: 16px; border-radius: 8px; }
.upsolve-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
.upsolve-head strong { display: block; font-size: 15px; color: var(--text, #303133); }
.upsolve-head small { display: block; margin-top: 4px; color: var(--muted, #606266); font-size: 12px; }
.upsolve-loading { padding: 14px 0; color: var(--muted, #606266); font-size: 13px; }
.upsolve-summary { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.upsolve-problem-link { color: var(--accent, #2d8cf0); text-decoration: none; font-weight: 500; }
.upsolve-problem-link:hover { text-decoration: underline; }
.upsolve-inline-tag { margin-left: 6px; }
.upsolve-tags { display: flex; flex-wrap: wrap; gap: 4px; margin-bottom: 4px; }
.upsolve-links { display: flex; flex-wrap: wrap; gap: 8px; font-size: 12px; }
.upsolve-links a { color: var(--accent, #2d8cf0); text-decoration: none; }
.upsolve-links a:hover { text-decoration: underline; }
.upsolve-muted { color: var(--muted, #909399); }
.upsolve-footer { margin-top: 14px; display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; }
.upsolve-due { display: flex; align-items: center; gap: 8px; font-size: 13px; color: var(--muted, #606266); }
.upsolve-actions { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.upsolve-workbench-link { font-size: 13px; color: var(--accent, #2d8cf0); text-decoration: none; }
.upsolve-workbench-link:hover { text-decoration: underline; }
</style>
