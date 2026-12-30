<template>
  <span class="remote-contest-import-trigger">
    <el-button size="small" type="primary" icon="el-icon-download" @click="open">一键导入比赛 / 训练</el-button>
    <el-dialog
      title="一键导入远程比赛 / 训练"
      width="680px"
      :visible.sync="visible"
      append-to-body
      :close-on-click-modal="false"
    >
      <el-form label-position="top" size="small">
        <el-form-item label="1. 选择来源并搜索比赛">
          <div class="search-row">
            <el-select v-model="source" style="width: 150px" @change="onSourceChange">
              <el-option label="XCPCIO 正式赛" value="XCPCIO" />
              <el-option label="AtCoder" value="ATCODER" />
              <el-option label="Codeforces" value="CODEFORCES" />
              <el-option label="QOJ" value="QOJ" />
            </el-select>
            <el-input
              v-model="keyword"
              :placeholder="searchPlaceholder"
              clearable
              style="flex: 1"
              @keyup.enter.native="doSearch"
            />
            <el-button :loading="searching" icon="el-icon-search" @click="doSearch">搜索</el-button>
          </div>
          <div v-if="candidates.length" class="candidate-list">
            <button
              v-for="item in candidates"
              :key="item.contestKey"
              type="button"
              class="candidate-item"
              :class="{ active: selectedKey === item.contestKey }"
              @click="selectCandidate(item)"
            >
              <span class="candidate-title">{{ item.title }}</span>
              <span class="candidate-meta">
                <code>{{ item.contestKey }}</code>
                <span v-if="item.problemCount"> · {{ item.problemCount }} 题</span>
                <span v-if="item.hasGhostBoard"> · 含正式赛榜单</span>
              </span>
            </button>
          </div>
        </el-form-item>

        <el-form-item v-if="source === 'QOJ'" label="QOJ 题目编号或链接（每行一个，可选）">
          <el-input
            v-model="qojProblemsText"
            type="textarea"
            :rows="3"
            placeholder="https://qoj.ac/contest/1800/problem/9401&#10;9402"
          />
        </el-form-item>

        <el-form-item label="2. 比赛标识与预览">
          <div class="preview-row">
            <el-input v-model="selectedKey" placeholder="例如 icpc/50th/xian 或 abc489" style="flex: 1" />
            <el-button :loading="previewing" :disabled="!selectedKey.trim()" @click="doPreview">预览</el-button>
          </div>
          <div v-if="previewData" class="preview-box">
            <strong>{{ previewData.title }}</strong>
            <span>{{ previewData.problemCount }} 题 · 默认时长 {{ Math.round(previewData.durationSeconds / 60) }} 分钟</span>
            <span v-if="previewData.hasGhostBoard" class="tag-ok">支持正式赛 Ghost 榜单</span>
            <span v-if="previewData.directFetchSupported" class="tag-ok">支持自动拉取题面</span>
          </div>
        </el-form-item>

        <el-form-item label="3. 导入目标与自定义设置">
          <div class="target-row">
            <el-radio-group v-model="targetType">
              <el-radio-button label="CONTEST">导入为比赛</el-radio-button>
              <el-radio-button label="TRAINING">导入为训练</el-radio-button>
            </el-radio-group>
            <el-switch
              v-if="source === 'XCPCIO' && targetType === 'CONTEST'"
              v-model="includeGhostBoard"
              active-text="同步正式赛 Ghost 榜"
            />
          </div>
        </el-form-item>

        <el-form-item label="名称">
          <el-input v-model="title" placeholder="留空使用源站标题" maxlength="255" />
        </el-form-item>

        <div v-if="targetType === 'CONTEST'" class="time-grid">
          <el-form-item label="开始时间">
            <el-date-picker
              v-model="startTime"
              type="datetime"
              value-format="yyyy-MM-ddTHH:mm:ss"
              placeholder="选择开赛时间"
              style="width: 100%"
            />
          </el-form-item>
          <el-form-item label="结束时间">
            <el-date-picker
              v-model="endTime"
              type="datetime"
              value-format="yyyy-MM-ddTHH:mm:ss"
              placeholder="选择结束时间"
              style="width: 100%"
            />
          </el-form-item>
        </div>
      </el-form>
      <span slot="footer">
        <el-button size="small" :disabled="importing" @click="visible = false">取消</el-button>
        <el-button
          type="primary"
          size="small"
          :loading="importing"
          :disabled="!selectedKey.trim()"
          @click="doImport"
        >一键导入</el-button>
      </span>
    </el-dialog>
  </span>
</template>
<script>
import api from '@/common/api';

export default {
  name: 'RemoteContestImportDialog',
  data() {
    return {
      visible: false,
      source: 'XCPCIO',
      keyword: '',
      searching: false,
      candidates: [],
      selectedKey: '',
      qojProblemsText: '',
      previewing: false,
      previewData: null,
      targetType: 'CONTEST',
      includeGhostBoard: true,
      title: '',
      startTime: '',
      endTime: '',
      importing: false,
    };
  },
  computed: {
    searchPlaceholder() {
      if (this.source === 'XCPCIO') return '例如 2025 西安 或 50th/xian';
      if (this.source === 'ATCODER') return '例如 abc489';
      if (this.source === 'CODEFORCES') return '例如 2290 或 Educational';
      return '例如 1800';
    },
  },
  methods: {
    open() {
      this.visible = true;
      this.previewData = null;
      this.candidates = [];
    },
    onSourceChange() {
      this.candidates = [];
      this.selectedKey = '';
      this.previewData = null;
      this.targetType = this.source === 'XCPCIO' ? 'CONTEST' : 'TRAINING';
    },
    parseQojProblems() {
      return (this.qojProblemsText || '')
        .split(/[\n,;]+/)
        .map(s => s.trim())
        .filter(Boolean);
    },
    async doSearch() {
      this.searching = true;
      try {
        const res = await api.searchRemoteContests(this.source, this.keyword || '');
        this.candidates = (res.data && res.data.data && res.data.data.items) || [];
        if (!this.candidates.length) {
          this.$message.info('未找到匹配比赛，可换个关键词重试');
        }
      } catch (_) {
      } finally {
        this.searching = false;
      }
    },
    selectCandidate(item) {
      this.selectedKey = item.contestKey;
      this.title = item.title || '';
      this.doPreview();
    },
    async doPreview() {
      if (!this.selectedKey.trim()) return;
      this.previewing = true;
      try {
        const res = await api.previewRemoteContest({
          source: this.source,
          contestKey: this.selectedKey.trim(),
          qojProblems: this.source === 'QOJ' ? this.parseQojProblems() : [],
        });
        this.previewData = (res.data && res.data.data) || null;
        if (this.previewData && !this.title) {
          this.title = this.previewData.title;
        }
      } catch (_) {
      } finally {
        this.previewing = false;
      }
    },
    async doImport() {
      this.importing = true;
      try {
        const payload = {
          source: this.source,
          contestKey: this.selectedKey.trim(),
          targetType: this.targetType,
          title: (this.title || '').trim(),
          includeGhostBoard: this.includeGhostBoard,
          qojProblems: this.source === 'QOJ' ? this.parseQojProblems() : [],
        };
        if (this.targetType === 'CONTEST') {
          if (this.startTime) payload.startTime = this.startTime;
          if (this.endTime) payload.endTime = this.endTime;
        }
        const res = await api.importRemoteContest(payload);
        const data = (res.data && res.data.data) || {};
        const summary = this.targetType === 'CONTEST'
          ? '已导入比赛 #' + data.contestId + '（' + (data.problemCount || 0) + ' 题'
            + (data.ghostTeamCount != null ? '，正式赛 ' + data.ghostTeamCount + ' 队 / ' + data.ghostSubmissionCount + ' 条提交' : '')
            + '）'
          : '已导入训练 #' + data.trainingId + '（' + (data.problemCount || 0) + ' 题）';
        this.$message.success(summary);
        this.visible = false;
        this.$emit('imported', data);
      } catch (_) {
      } finally {
        this.importing = false;
      }
    },
  },
};
</script>
<style scoped>
.remote-contest-import-trigger { display: inline-flex; }
.search-row, .preview-row, .target-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.candidate-list { margin-top: 8px; max-height: 180px; overflow-y: auto; border: 1px solid var(--line, #e1e8ee); border-radius: 8px; }
.candidate-item { width: 100%; display: flex; justify-content: space-between; align-items: center; gap: 10px; padding: 8px 12px; border: 0; border-bottom: 1px solid var(--line, #eef2f5); background: transparent; cursor: pointer; text-align: left; }
.candidate-item:last-child { border-bottom: 0; }
.candidate-item:hover, .candidate-item.active { background: rgba(33, 124, 158, 0.08); }
.candidate-title { font-weight: 600; color: var(--text, #1f2d3d); font-size: 13px; }
.candidate-meta { color: var(--muted, #6b7c93); font-size: 12px; white-space: nowrap; }
.preview-box { margin-top: 8px; padding: 8px 12px; border-radius: 8px; background: var(--soft, #f7fafc); border: 1px solid var(--line, #e1e8ee); display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: center; font-size: 12px; }
.tag-ok { color: #2b8a3e; background: #ebfbee; border-radius: 4px; padding: 1px 6px; }
.time-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
@media (max-width: 640px) { .time-grid { grid-template-columns: 1fr; } }
</style>
