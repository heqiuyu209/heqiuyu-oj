<template>
  <el-card ref="rootCard" shadow="never" class="panel ds-ai-panel">
    <div class="panel-title-row">
      <h3 class="panel-title">
        <span class="title-accent" />
        {{ $t('m.DS_Ai_Title') }}
        <span class="title-badge">{{ scopeSummary }}</span>
      </h3>
      <div class="ds-ai-header-actions">
        <span class="ds-ai-model-chip" :title="settings.model || ''">
          <i class="el-icon-cpu" aria-hidden="true" />
          {{ modelBadge }}
        </span>
        <el-button
          v-if="messages.length"
          size="mini"
          type="text"
          :disabled="pending"
          @click="clearChat"
        >{{ $t('m.DS_Ai_Clear') }}</el-button>
      </div>
    </div>

    <div v-if="!ready" class="ds-ai-loading">
      <i class="el-icon-loading" aria-hidden="true" />
      <span>{{ $t('m.DS_Ai_Loading_Settings') }}</span>
    </div>

    <div v-else-if="!settings.configured" class="ds-ai-unconfigured">
      <p>{{ $t('m.DS_Ai_Not_Configured') }}</p>
      <router-link to="/admin/ai-model" class="el-button el-button--primary el-button--mini">
        {{ $t('m.DS_Ai_Go_Config') }}
      </router-link>
    </div>

    <template v-else>
      <div class="ds-ai-chips">
        <button
          v-for="chip in quickChips"
          :key="chip.id"
          type="button"
          class="ds-ai-chip"
          :disabled="pending"
          @click="applyPrompt(chip.question)"
        >
          <span class="ds-ai-chip-label">{{ chip.label }}</span>
        </button>
      </div>

      <div v-if="messages.length" ref="history" class="ds-ai-history scroll-thin" role="log" aria-live="polite">
        <article
          v-for="(msg, idx) in messages"
          :key="idx"
          class="ds-ai-msg"
          :class="'is-' + msg.role"
        >
          <div class="ds-ai-msg-role">
            {{ msg.role === 'user' ? $t('m.DS_Ai_Role_Admin') : $t('m.DS_Ai_Role_Coach') }}
          </div>
          <p v-if="msg.role === 'user'" class="ds-ai-user-text">{{ msg.content }}</p>
          <KnowledgeText v-else class="ds-ai-prose" :content="msg.content" format="markdown" />
        </article>
        <div v-if="pending" class="ds-ai-pending">
          <i class="el-icon-loading" aria-hidden="true" />
          <span>{{ pendingText }}</span>
          <el-button v-if="streamAbort" size="mini" type="text" @click="stopStream">{{ $t('m.DS_Ai_Stop') }}</el-button>
        </div>
      </div>

      <el-alert v-if="error" class="ds-ai-error" :title="error" type="error" :closable="true" show-icon @close="error = ''" />

      <form class="ds-ai-compose" @submit.prevent="send">
        <div class="ds-ai-input-wrap">
          <div v-if="!question && ghostPrompt && !pending" class="ds-ai-ghost" aria-hidden="true">
            <span class="ds-ai-ghost-text">{{ ghostPrompt.question }}</span>
            <kbd class="ds-ai-tab-hint">Tab {{ $t('m.DS_Ai_Tab_Fill') }}</kbd>
          </div>
          <el-input
            ref="input"
            v-model="question"
            type="textarea"
            :rows="2"
            resize="none"
            :maxlength="4000"
            :disabled="pending"
            :placeholder="ghostPrompt ? '' : $t('m.DS_Ai_Input_PH')"
            @keydown.tab.native="completeGhost"
            @keydown.ctrl.enter.native.prevent="send"
          />
        </div>
        <div class="ds-ai-send-col">
          <el-button
            native-type="submit"
            type="primary"
            size="small"
            :loading="pending"
            :disabled="pending || !question.trim()"
          >{{ $t('m.DS_Ai_Send') }}</el-button>
          <small class="ds-ai-shortcut-note">Ctrl+Enter</small>
        </div>
      </form>
    </template>
  </el-card>
</template>

<script>
import api from '@/common/api'
import KnowledgeText from '@/components/oj/learning/KnowledgeText'
import { responseData, errorMessage } from '@/common/objective'

export default {
  name: 'DataScreenAiPanel',
  components: { KnowledgeText },
  props: {
    viewMode: { type: String, default: 'single' },
    selectedGrade: { type: [Number, String], default: null },
    compareGrades: { type: Array, default: () => [] },
    includeSiteAvg: { type: Boolean, default: true },
    days: { type: Number, default: 7 },
    focusGroupCode: { type: String, default: '' },
    focusGroupName: { type: String, default: '' },
    weakTopics: { type: Array, default: () => [] },
  },
  data() {
    return {
      ready: false,
      settings: { configured: false, model: '', source: 'NONE', sharedRemainingToday: 0 },
      question: '',
      messages: [],
      pending: false,
      pendingText: '',
      error: '',
      streamAbort: null,
      requestSeq: 0,
    }
  },
  computed: {
    scopeSummary() {
      if (this.viewMode === 'compare') {
        const grades = (this.compareGrades || []).map(g => g + '级').join(' vs ')
        return (grades || '多届对比') + ' · ' + this.days + '天'
      }
      const g = this.selectedGrade != null && this.selectedGrade !== '' ? this.selectedGrade + '级' : '全站'
      return g + ' · ' + this.days + '天'
    },
    modelBadge() {
      if (!this.settings.configured || !this.settings.model) return this.$t('m.DS_Ai_Unset')
      if (this.settings.source === 'SHARED') {
        return this.settings.sharedRemainingToday < 0
          ? '公共 · ' + this.settings.model
          : '公共 · ' + this.settings.model + ' (余' + this.settings.sharedRemainingToday + ')'
      }
      return this.settings.model
    },
    topWeakNames() {
      return (this.weakTopics || [])
        .filter(t => t && t.status && t.status !== 'NO_PROBLEMS' && t.status !== 'OK')
        .slice(0, 3)
        .map(t => t.name)
    },
    quickChips() {
      const target = this.viewMode === 'compare'
        ? ((this.compareGrades || []).map(g => g + '级').join('与') || '各年级')
        : (this.selectedGrade ? this.selectedGrade + '级' : '全站')
      const chips = []
      if (this.focusGroupCode && this.focusGroupName) {
        chips.push({
          id: 'focus-' + this.focusGroupCode,
          label: '诊断「' + this.focusGroupName + '」细分掌握度',
          question: '请重点结合当前「' + this.focusGroupName + '」方向的二级细分知识点数据，分析' + target + '的覆盖盲区与卡点，并区分题库缺题与学生未掌握部分，给出专题训练建议。',
        })
      }
      chips.push({
        id: 'diagnose-weak',
        label: '分析' + target + '薄弱细分知识点',
        question: '请结合当前数据大屏中' + target + '的细分知识点覆盖率、通过率与题库可用题量'
          + (this.topWeakNames.length ? '（尤其是 ' + this.topWeakNames.join('、') + ' 等）' : '')
          + '，诊断哪些是高卡点、哪些是尚未练习，给出针对性训练排序建议。',
      })
      chips.push({
        id: 'contest-blueprint',
        label: '生成新生赛 / 训练赛配题蓝图',
        question: '假设我要面向' + target + '筹备一场 6 至 8 题的新生赛/摸底训练赛，请结合当前大屏学情（细分知识点弱项、人均 AC 与通过率），给出每道题的推荐知识点、难度梯度、考察意图与预期通过率。',
      })
      if (this.viewMode === 'compare') {
        chips.push({
          id: 'cohort-gap',
          label: '对比各届学情差距',
          question: '请对比当前选中的' + target + '在活跃率、各梯度人数与 8 大算法方向上的差距，给出下一阶段分层带训建议。',
        })
      }
      return chips
    },
    ghostPrompt() {
      return this.quickChips.length ? this.quickChips[0] : null
    },
  },
  mounted() {
    this.loadSettings()
  },
  beforeDestroy() {
    this.stopStream()
  },
  methods: {
    async loadSettings() {
      try {
        const res = await api.aiSettings({ hojInlineError: true })
        this.settings = responseData(res) || { configured: false }
      } catch (_) {
        this.settings = { configured: false }
      } finally {
        this.ready = true
      }
    },
    applyPrompt(text) {
      this.question = text
      this.focusInput()
    },
    completeGhost(event) {
      if (!this.question && this.ghostPrompt && !this.pending) {
        event.preventDefault()
        this.question = this.ghostPrompt.question
        this.focusInput()
      }
    },
    focusInput() {
      this.$nextTick(() => {
        const comp = this.$refs.input
        const el = comp && comp.$refs ? comp.$refs.textarea : null
        if (el && typeof el.focus === 'function') {
          el.focus()
          const len = (this.question || '').length
          if (typeof el.setSelectionRange === 'function') {
            el.setSelectionRange(len, len)
          }
        }
      })
    },
    focusPanel() {
      const card = this.$refs.rootCard && this.$refs.rootCard.$el
      if (card && typeof card.scrollIntoView === 'function') {
        card.scrollIntoView({ behavior: 'smooth', block: 'center' })
      }
      this.focusInput()
    },
    clearChat() {
      if (this.pending) return
      this.messages = []
      this.error = ''
    },
    stopStream() {
      if (this.streamAbort) {
        this.streamAbort.abort()
        this.streamAbort = null
      }
      this.pending = false
    },
    scrollHistory() {
      this.$nextTick(() => {
        const box = this.$refs.history
        if (box) box.scrollTop = box.scrollHeight
      })
    },
    async send() {
      const text = (this.question || '').trim()
      if (!text || this.pending || !this.settings.configured) return
      if (!this.settings.fingerprint) {
        await this.loadSettings()
        if (!this.settings.fingerprint) {
          this.error = '当前模型配置未就绪，请检查模型设置。'
          return
        }
      }
      this.error = ''
      const historyTurns = this.messages.slice(-12).map(m => ({ role: m.role, content: m.content }))
      const userMsg = { role: 'user', content: text }
      const assistantMsg = { role: 'assistant', content: '' }
      this.messages.push(userMsg, assistantMsg)
      this.question = ''
      this.pending = true
      this.pendingText = '正在读取权威学情并分析...'
      this.scrollHistory()

      const seq = ++this.requestSeq
      const controller = typeof AbortController === 'function' ? new AbortController() : null
      this.streamAbort = controller
      let streamed = ''

      const payload = {
        viewMode: this.viewMode,
        grade: this.selectedGrade != null && this.selectedGrade !== '' ? Number(this.selectedGrade) : null,
        compareGrades: (this.compareGrades || []).map(Number),
        includeSiteAvg: !!this.includeSiteAvg,
        days: Number(this.days) || 7,
        focusGroupCode: this.focusGroupCode || null,
        messages: historyTurns.concat([userMsg]),
        modelFingerprint: this.settings.fingerprint,
      }

      try {
        const res = await api.adminDataScreenAiStream(payload, {
          signal: controller ? controller.signal : undefined,
          onStatus: msg => {
            if (seq === this.requestSeq) this.pendingText = msg
          },
          onDelta: delta => {
            if (seq !== this.requestSeq) return
            streamed += delta
            assistantMsg.content = streamed
            this.scrollHistory()
          },
        })
        if (seq !== this.requestSeq) return
        const data = responseData(res) || {}
        assistantMsg.content = data.content || streamed || '未生成分析内容。'
        this.loadSettings()
      } catch (err) {
        if (seq !== this.requestSeq) return
        if (err && err.name === 'AbortError') {
          if (!assistantMsg.content) {
            this.messages.splice(this.messages.length - 2, 2)
          }
          return
        }
        this.messages.splice(this.messages.length - 2, 2)
        this.question = text
        this.error = errorMessage(err) || '数据大屏 AI 分析失败，请稍后重试。'
      } finally {
        if (seq === this.requestSeq) {
          this.pending = false
          this.streamAbort = null
          this.scrollHistory()
        }
      }
    },
  },
}
</script>

<style scoped>
.ds-ai-panel {
  border: 1px solid var(--line, #d8e5eb);
  border-radius: 12px;
  background: var(--surface, #ffffff);
}
.ds-ai-header-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}
.ds-ai-model-chip {
  font-size: 12px;
  color: var(--muted, #657c88);
  padding: 2px 9px;
  border-radius: 999px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
}
.ds-ai-loading,
.ds-ai-unconfigured {
  padding: 14px;
  border-radius: 8px;
  background: var(--soft, #f4f8fa);
  color: var(--muted, #657c88);
  font-size: 13px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.ds-ai-unconfigured p {
  margin: 0;
}
.ds-ai-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}
.ds-ai-chip {
  border: 1px solid var(--line, #d8e5eb);
  background: var(--soft, #f4f8fa);
  color: var(--text, #233e4c);
  border-radius: 999px;
  padding: 5px 12px;
  font-size: 12.5px;
  cursor: pointer;
  transition: border-color 0.15s, color 0.15s, background 0.15s;
}
.ds-ai-chip:hover:not(:disabled) {
  border-color: var(--accent, #217c9e);
  color: var(--accent, #217c9e);
}
.ds-ai-chip:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
.ds-ai-history {
  max-height: 360px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  margin-bottom: 10px;
  border-radius: 8px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
}
.ds-ai-msg {
  padding: 8px 12px;
  border-radius: 8px;
  background: var(--surface, #ffffff);
  border: 1px solid var(--line, #d8e5eb);
}
.ds-ai-msg.is-user {
  border-color: rgba(33, 124, 158, 0.35);
}
.ds-ai-msg-role {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--accent, #217c9e);
  margin-bottom: 4px;
}
.ds-ai-user-text {
  margin: 0;
  font-size: 13px;
  white-space: pre-wrap;
  color: var(--text, #233e4c);
}
.ds-ai-prose {
  font-size: 13px;
  line-height: 1.65;
}
.ds-ai-pending {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  color: var(--muted, #657c88);
}
.ds-ai-error {
  margin-bottom: 10px;
}
.ds-ai-compose {
  display: flex;
  align-items: flex-end;
  gap: 10px;
}
.ds-ai-input-wrap {
  position: relative;
  flex: 1;
  min-width: 0;
}
.ds-ai-ghost {
  position: absolute;
  inset: 7px 14px;
  z-index: 2;
  pointer-events: none;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
  line-height: 1.5;
  color: var(--muted, #657c88);
  opacity: 0.72;
  overflow: hidden;
}
.ds-ai-ghost-text {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.ds-ai-tab-hint {
  flex-shrink: 0;
  font-family: inherit;
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
  border: 1px solid var(--line, #d8e5eb);
  background: var(--surface, #ffffff);
  color: var(--accent, #217c9e);
}
.ds-ai-send-col {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
}
.ds-ai-shortcut-note {
  font-size: 11px;
  color: var(--muted, #657c88);
}
</style>
