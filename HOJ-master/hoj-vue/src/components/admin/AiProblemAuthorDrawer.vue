<template>
  <el-drawer
    title="AI 出题助手（C++ 算法编程题）"
    :visible="visible"
    size="min(760px, 94vw)"
    :destroy-on-close="false"
    append-to-body
    @close="$emit('update:visible', false)"
  >
    <div class="author-drawer-body">
      <el-alert
        v-if="error"
        :title="error"
        type="error"
        :closable="true"
        show-icon
        class="author-alert"
        @close="error = ''"
      />

      <!-- 1. 构思与查重 -->
      <section class="author-section">
        <div class="section-title">
          <strong>1. 出题需求与站内查重</strong>
          <small>优先使用你个人配置的 AI 模型，未配置时回退团队公共模型池</small>
        </div>
        <el-input
          v-model="brief.idea"
          type="textarea"
          :rows="3"
          maxlength="800"
          show-word-limit
          placeholder="描述出题想法，例如：设计一道结合二分答案与前缀和的网格路径/区间调度题，考察单调性建模，避免原题模板。"
          :disabled="busy"
        />
        <div class="brief-grid">
          <div class="brief-field">
            <label>目标标签（逗号分隔）</label>
            <el-input v-model="brief.tagsText" size="small" placeholder="二分, 前缀和, 贪心" :disabled="busy" />
          </div>
          <div class="brief-field">
            <label>目标 Rating</label>
            <el-input-number v-model="brief.targetRating" size="small" :min="800" :max="3200" :step="100" :disabled="busy" />
          </div>
          <div class="brief-field">
            <label>赛制</label>
            <el-radio-group v-model="brief.type" size="small" :disabled="busy">
              <el-radio-button :label="0">ACM</el-radio-button>
              <el-radio-button :label="1">OI</el-radio-button>
            </el-radio-group>
          </div>
        </div>
        <div class="section-actions">
          <el-button size="small" icon="el-icon-search" :loading="searchingSimilar" :disabled="busy && !searchingSimilar" @click="checkSimilar">
            站内相似题查重
          </el-button>
          <el-button type="primary" size="small" icon="el-icon-magic-stick" :loading="drafting" :disabled="busy && !drafting" @click="generateDraft">
            {{ draft ? '重新起草题目' : '起草题面与代码' }}
          </el-button>
        </div>

        <div v-if="similarChecked" class="similar-box">
          <div class="similar-head">
            <span>站内相似题（{{ similarList.length }}）</span>
            <small v-if="similarList.length">勾选后将在起草时提示模型避开雷同</small>
          </div>
          <p v-if="!similarList.length" class="muted-text">未检索到明显相似的站内题目。</p>
          <el-checkbox-group v-else v-model="avoidProblemIds" class="similar-list">
            <el-checkbox v-for="item in similarList" :key="item.id" :label="item.problemId">
              <span class="sim-pid">{{ item.problemId }}</span>
              <span class="sim-title">{{ item.title }}</span>
              <el-tag v-if="item.rating" size="mini" effect="plain">{{ item.rating }}</el-tag>
            </el-checkbox>
          </el-checkbox-group>
        </div>
      </section>

      <!-- 2. 草稿预览、编辑与微调 -->
      <section v-if="draft" class="author-section">
        <div class="section-title">
          <strong>2. 草稿预览与配套代码</strong>
          <small v-if="modelUsed">当前模型：{{ modelUsed }}</small>
        </div>

        <el-tabs v-model="previewTab" type="border-card" class="draft-tabs">
          <el-tab-pane label="题面与样例" name="statement">
            <div class="statement-meta">
              <el-tag size="small">{{ draft.type === 1 ? 'OI' : 'ACM' }}</el-tag>
              <el-tag size="small" type="info">Rating {{ draft.rating }}</el-tag>
              <el-tag size="small" type="info">{{ draft.timeLimit }}ms / {{ draft.memoryLimit }}MB</el-tag>
              <el-tag v-for="tag in draft.tags || []" :key="tag" size="small" effect="plain">{{ tag }}</el-tag>
            </div>
            <h3 class="draft-title">{{ draft.title }}</h3>
            <div class="draft-block"><strong>题目描述</strong><pre class="prose-pre">{{ draft.description }}</pre></div>
            <div class="draft-block"><strong>输入格式</strong><pre class="prose-pre">{{ draft.input }}</pre></div>
            <div class="draft-block"><strong>输出格式</strong><pre class="prose-pre">{{ draft.output }}</pre></div>
            <div v-if="draft.hint" class="draft-block"><strong>提示/样例解释</strong><pre class="prose-pre">{{ draft.hint }}</pre></div>
            <div class="draft-block">
              <strong>样例（{{ (draft.examples || []).length }} 组{{ generatedCases ? ' · 已由标程实跑校准' : ' · 建议下方沙箱实跑验证' }}）</strong>
              <div v-for="(ex, idx) in draft.examples || []" :key="idx" class="example-row">
                <div><small>输入 #{{ idx + 1 }}</small><pre class="code-pre">{{ ex.input }}</pre></div>
                <div><small>输出 #{{ idx + 1 }}</small><pre class="code-pre">{{ ex.output }}</pre></div>
              </div>
            </div>
          </el-tab-pane>

          <el-tab-pane label="标程 (std)" name="std">
            <el-input v-model="draft.stdCode" type="textarea" :rows="14" class="mono-textarea" />
          </el-tab-pane>

          <el-tab-pane label="暴力 (brute)" name="brute">
            <el-input v-model="draft.bruteCode" type="textarea" :rows="14" class="mono-textarea" />
          </el-tab-pane>

          <el-tab-pane label="生成器 (gen)" name="gen">
            <small class="muted-text gen-note">约定：从标准输入读取 <code>seed maxN mode</code>，输出一组严格合法的测试输入。</small>
            <el-input v-model="draft.genCode" type="textarea" :rows="13" class="mono-textarea" />
          </el-tab-pane>

          <el-tab-pane :label="'数据梯度 (' + (draft.casePlan || []).length + ')'" name="plan">
            <el-table :data="draft.casePlan || []" size="mini" border>
              <el-table-column prop="name" label="编号" width="70" />
              <el-table-column prop="kind" label="类型" width="110" />
              <el-table-column label="生成器参数 (seed maxN mode)">
                <template slot-scope="{ row }">
                  <el-input v-model="row.args" size="mini" />
                </template>
              </el-table-column>
              <el-table-column label="作样例" width="75" align="center">
                <template slot-scope="{ row }">
                  <el-checkbox v-model="row.isSample" />
                </template>
              </el-table-column>
            </el-table>
          </el-tab-pane>
        </el-tabs>

        <div class="refine-row">
          <el-input
            v-model="refineFeedback"
            size="small"
            placeholder="输入修改意见，例如：把数据范围降到 1e5、把题面改成校园竞赛背景、增加多组测试"
            :disabled="busy"
            @keyup.enter.native="refineDraft"
          />
          <el-button size="small" :loading="drafting" :disabled="busy || !refineFeedback.trim()" @click="refineDraft">
            按意见微调
          </el-button>
        </div>
      </section>

      <!-- 3. V2 受控沙箱对拍与测试点打包 -->
      <section v-if="draft" class="author-section">
        <div class="section-title">
          <strong>3. 受控沙箱验题与测试点打包</strong>
          <small>正式判题队列繁忙时会自动让路；单次编译、多组复用</small>
        </div>

        <div class="sandbox-controls">
          <div class="sandbox-param">
            <span>对拍轮数</span>
            <el-input-number v-model="stressRounds" size="mini" :min="3" :max="30" :step="5" :disabled="busy" />
          </div>
          <el-button size="small" type="warning" plain icon="el-icon-video-play" :loading="stressing" :disabled="busy" @click="runStress">
            沙箱对拍验题 (brute vs std)
          </el-button>
          <el-button size="small" type="success" plain icon="el-icon-files" :loading="generatingCases" :disabled="busy" @click="runGenerateCases">
            生成正式测试点包
          </el-button>
        </div>

        <div v-if="stressResult" class="sandbox-result" :class="stressResult.ok ? 'is-ok' : 'is-fail'">
          <div class="sandbox-result-head">
            <strong v-if="stressResult.ok">
              <i class="el-icon-circle-check" /> 对拍通过：{{ stressResult.passed }} / {{ stressResult.total }} 组完全一致（std 最大耗时 {{ stressResult.maxStdTimeMs }}ms）
            </strong>
            <strong v-else>
              <i class="el-icon-warning-outline" /> 验题发现异常：{{ stressResult.message || '输出不一致或运行异常' }}
            </strong>
            <el-button
              v-if="!stressResult.ok"
              type="primary"
              size="mini"
              :loading="repairing"
              :disabled="busy"
              @click="repairFromStress"
            >
              让 AI 根据反例修复
            </el-button>
          </div>
          <pre v-if="stressResult.compileErrors" class="code-pre fail-pre">{{ stressResult.compileErrors }}</pre>
          <div v-if="stressResult.mismatch" class="mismatch-grid">
            <div><small>反例输入 ({{ stressResult.mismatch.seed }})</small><pre class="code-pre">{{ stressResult.mismatch.input }}</pre></div>
            <div><small>暴力输出 (brute)</small><pre class="code-pre">{{ stressResult.mismatch.bruteOutput }}</pre></div>
            <div><small>标程输出 (std)</small><pre class="code-pre">{{ stressResult.mismatch.stdOutput }}</pre></div>
          </div>
        </div>

        <div v-if="generatedCases" class="sandbox-result is-ok">
          <div class="sandbox-result-head">
            <strong>
              <i class="el-icon-folder-checked" /> 已生成 {{ generatedCases.fileList.length }} 组测试点
            </strong>
            <small>
              std 最大耗时 {{ generatedCases.maxTimeMs }}ms · 建议时限 {{ generatedCases.recommendedTimeLimitMs }}ms
            </small>
          </div>
          <p class="muted-text">点击下方「一键填入建题表单」将自动绑定该测试点包并用标程实跑结果覆盖题面样例。</p>
        </div>
      </section>

      <!-- 底部动作栏 -->
      <footer class="drawer-footer">
        <el-button size="small" @click="$emit('update:visible', false)">关闭</el-button>
        <el-button
          type="primary"
          size="small"
          icon="el-icon-check"
          :disabled="!draft || busy"
          @click="applyToForm"
        >
          一键填入建题表单{{ generatedCases ? '（含测试点包）' : '' }}
        </el-button>
      </footer>
    </div>
  </el-drawer>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

export default {
  name: 'AiProblemAuthorDrawer',
  props: {
    visible: { type: Boolean, default: false },
    problemType: { type: Number, default: 0 },
  },
  data() {
    return {
      brief: {
        idea: '',
        tagsText: '',
        targetRating: 1500,
        type: this.problemType === 1 ? 1 : 0,
      },
      searchingSimilar: false,
      similarChecked: false,
      similarList: [],
      avoidProblemIds: [],
      drafting: false,
      draft: null,
      modelUsed: '',
      previewTab: 'statement',
      refineFeedback: '',
      stressRounds: 15,
      stressing: false,
      stressResult: null,
      repairing: false,
      generatingCases: false,
      generatedCases: null,
      error: '',
    };
  },
  computed: {
    busy() {
      return this.searchingSimilar || this.drafting || this.stressing || this.repairing || this.generatingCases;
    },
  },
  methods: {
    parsedTags() {
      return (this.brief.tagsText || '')
        .split(/[,，、\s]+/)
        .map(s => s.trim())
        .filter(Boolean);
    },
    async checkSimilar() {
      if (!this.brief.idea.trim() && !this.parsedTags().length) {
        this.error = '请先填写出题想法或目标标签';
        return;
      }
      this.searchingSimilar = true;
      this.error = '';
      try {
        const data = responseData(await api.adminAiAuthorSimilar({
          idea: this.brief.idea,
          keyword: this.brief.idea.slice(0, 60),
          tags: this.parsedTags(),
        }));
        this.similarList = Array.isArray(data && data.candidates) ? data.candidates : [];
        this.similarChecked = true;
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.searchingSimilar = false;
      }
    },
    async generateDraft() {
      if (!this.brief.idea.trim()) {
        this.error = '请先填写出题想法';
        return;
      }
      this.drafting = true;
      this.error = '';
      this.stressResult = null;
      this.generatedCases = null;
      try {
        const data = responseData(await api.adminAiAuthorDraft({
          idea: this.brief.idea,
          tags: this.parsedTags(),
          targetRating: this.brief.targetRating,
          type: this.brief.type,
          language: 'C++ 17 With O2',
          avoidProblemIds: this.avoidProblemIds,
          mode: 'NEW',
        }));
        this.draft = data.draft;
        this.modelUsed = data.model || '';
        this.previewTab = 'statement';
        this.$message.success('题目草稿已生成');
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.drafting = false;
      }
    },
    async refineDraft() {
      if (!this.draft || !this.refineFeedback.trim()) return;
      this.drafting = true;
      this.error = '';
      this.stressResult = null;
      this.generatedCases = null;
      try {
        const data = responseData(await api.adminAiAuthorDraft({
          mode: 'REFINE',
          existingDraft: this.draft,
          feedback: this.refineFeedback.trim(),
          targetRating: this.draft.rating,
          type: this.draft.type,
        }));
        this.draft = data.draft;
        this.modelUsed = data.model || this.modelUsed;
        this.refineFeedback = '';
        this.$message.success('草稿已按意见更新');
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.drafting = false;
      }
    },
    async runStress() {
      if (!this.draft) return;
      this.stressing = true;
      this.error = '';
      this.stressResult = null;
      try {
        const data = responseData(await api.adminAiAuthorStress({
          language: this.draft.stdLanguage || 'C++ 17 With O2',
          stdCode: this.draft.stdCode,
          bruteCode: this.draft.bruteCode,
          genCode: this.draft.genCode,
          rounds: this.stressRounds,
          timeLimitMs: this.draft.timeLimit || 1000,
          memoryLimitMb: this.draft.memoryLimit || 256,
          startSeed: 1001,
        }));
        this.stressResult = data;
        if (data.ok) {
          this.$message.success('沙箱对拍全部通过');
        }
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.stressing = false;
      }
    },
    async repairFromStress() {
      if (!this.draft || !this.stressResult) return;
      this.repairing = true;
      this.error = '';
      try {
        const mismatch = this.stressResult.mismatch || {};
        const data = responseData(await api.adminAiAuthorRepair({
          draft: this.draft,
          compileErrors: this.stressResult.compileErrors || this.stressResult.message || '',
          mismatchSeed: mismatch.seed || '',
          mismatchInput: mismatch.input || '',
          bruteOutput: mismatch.bruteOutput || '',
          stdOutput: mismatch.stdOutput || '',
        }));
        this.draft = data.draft;
        this.stressResult = null;
        this.generatedCases = null;
        this.$message.success('AI 已修复草稿，可再次点击对拍验题');
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.repairing = false;
      }
    },
    async runGenerateCases() {
      if (!this.draft) return;
      this.generatingCases = true;
      this.error = '';
      try {
        const data = responseData(await api.adminAiAuthorGenerateCases({
          language: this.draft.stdLanguage || 'C++ 17 With O2',
          stdCode: this.draft.stdCode,
          genCode: this.draft.genCode,
          caseSpecs: this.draft.casePlan || [],
          timeLimitMs: this.draft.timeLimit || 1000,
          memoryLimitMb: this.draft.memoryLimit || 256,
          problemType: this.draft.type || 0,
        }));
        this.generatedCases = data;
        if (Array.isArray(data.samples) && data.samples.length) {
          this.draft.examples = data.samples;
        }
        if (data.recommendedTimeLimitMs) {
          this.draft.timeLimit = data.recommendedTimeLimitMs;
        }
        this.$message.success('已生成 ' + data.fileList.length + ' 组正式测试点');
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.generatingCases = false;
      }
    },
    applyToForm() {
      if (!this.draft) return;
      this.$emit('apply', {
        draft: JSON.parse(JSON.stringify(this.draft)),
        generatedCases: this.generatedCases ? JSON.parse(JSON.stringify(this.generatedCases)) : null,
      });
      this.$emit('update:visible', false);
    },
  },
};
</script>

<style scoped>
.author-drawer-body {
  padding: 0 20px 24px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.author-alert {
  margin-bottom: 4px;
}
.author-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px 16px;
  border-radius: 10px;
  border: 1px solid var(--line, #e4ecf1);
  background: var(--surface, #ffffff);
}
.section-title {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}
.section-title strong {
  font-size: 14.5px;
  color: var(--text, #233e4c);
}
.section-title small,
.muted-text {
  font-size: 12px;
  color: var(--muted, #657c88);
  margin: 0;
}
.brief-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) auto auto;
  gap: 10px;
  align-items: end;
}
.brief-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.brief-field label {
  font-size: 12px;
  color: var(--muted, #657c88);
}
.section-actions,
.sandbox-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.sandbox-param {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--muted, #657c88);
}
.similar-box {
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
}
.similar-head {
  display: flex;
  justify-content: space-between;
  font-size: 12.5px;
  font-weight: 600;
  margin-bottom: 6px;
}
.similar-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.sim-pid {
  font-weight: 600;
  margin-right: 6px;
  color: var(--accent, #217c9e);
}
.sim-title {
  margin-right: 6px;
}
.statement-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}
.draft-title {
  margin: 4px 0 10px;
  font-size: 17px;
  color: var(--text, #233e4c);
}
.draft-block {
  margin-bottom: 10px;
}
.draft-block strong {
  display: block;
  font-size: 13px;
  color: var(--accent, #217c9e);
  margin-bottom: 4px;
}
.prose-pre,
.code-pre {
  margin: 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 12.5px;
  line-height: 1.55;
  max-height: 220px;
  overflow: auto;
}
.code-pre {
  font-family: Consolas, Menlo, monospace;
}
.example-row,
.mismatch-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-top: 6px;
}
.mismatch-grid {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.mono-textarea /deep/ textarea {
  font-family: Consolas, Menlo, monospace;
  font-size: 12.5px;
  line-height: 1.5;
}
.gen-note {
  display: block;
  margin-bottom: 6px;
}
.refine-row {
  display: flex;
  gap: 8px;
}
.sandbox-result {
  padding: 10px 12px;
  border-radius: 8px;
  border: 1px solid var(--line, #d8e5eb);
  background: var(--soft, #f4f8fa);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.sandbox-result.is-ok {
  border-color: rgba(43, 138, 91, .35);
}
.sandbox-result.is-fail {
  border-color: rgba(207, 82, 78, .4);
}
.sandbox-result-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 13px;
}
.fail-pre {
  color: #b64141;
}
.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 8px;
  border-top: 1px solid var(--line, #d8e5eb);
}
@media (max-width: 640px) {
  .brief-grid,
  .example-row,
  .mismatch-grid {
    grid-template-columns: 1fr;
  }
}
</style>
