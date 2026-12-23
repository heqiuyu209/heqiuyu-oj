<template>
  <section class="knowledge-page">
    <header class="knowledge-heading"><h1>知识库</h1><router-link v-if="canMaintain" to="/admin/knowledge"><el-button icon="el-icon-folder-opened">维护资料</el-button></router-link></header>
    <el-alert v-if="contestBlocked" title="你正在参赛，比赛结束后恢复知识库访问。" type="info" :closable="false" show-icon />
    <el-alert v-else-if="accessError" :title="accessError" type="error" :closable="false"><el-button type="text" @click="loadKnowledgeAccess">重新核对</el-button></el-alert>
    <div v-else-if="!accessReady" class="knowledge-empty" role="status"><i class="el-icon-loading" />正在核对访问权限</div>
    <nav v-if="knowledgeAllowed" class="knowledge-tabs" aria-label="知识库导航">
      <router-link v-for="tab in tabs" :key="tab.id" :to="tab.to" :class="{ 'active-tab': view === tab.id }"
        :aria-current="view === tab.id ? 'page' : null">{{ tab.label }}</router-link>
    </nav>
    <KnowledgeLearningRoute v-if="knowledgeAllowed && view === 'learn'" :key="knowledgeIdentity" @denied="handleDenied" />
    <SkillTreeCanvas v-else-if="knowledgeAllowed && view === 'tree'" :key="knowledgeIdentity + ':tree'" :uid="currentUid" />
    <AlgorithmTrdWorkspace v-else-if="knowledgeAllowed && view === 'trd'" :key="knowledgeIdentity + ':trd'" />
    <div v-else-if="knowledgeAllowed" :class="['knowledge-layout', { 'directory-only': view === 'library' || (view === 'search' && !restrictDocuments) }]">
      <aside v-if="view === 'library' || restrictDocuments" class="knowledge-surface knowledge-library" aria-label="已发布资料">
        <div class="knowledge-library-heading"><h2>{{ view === 'search' ? '勾选限定资料' : '已发布资料' }}</h2><el-button type="text" icon="el-icon-refresh" :disabled="directoryLoading" @click="loadDirectory">刷新</el-button></div>
        <form class="knowledge-toolbar" @submit.prevent="page=1;loadDirectory()"><el-input v-model="keyword" placeholder="查找资料标题" aria-label="资料标题" maxlength="200" clearable /><el-button native-type="submit" icon="el-icon-search" aria-label="筛选资料" /></form>
        <el-button v-if="view === 'search' && (documents.length || restrictDocuments)" class="knowledge-filter" type="text" :disabled="pending"
          :aria-expanded="String(restrictDocuments)" @click="toggleFilter">{{ restrictDocuments ? '取消限定资料' : '限定检索资料' }}</el-button>
        <p v-if="directoryError" class="knowledge-error" role="alert">{{ directoryError }}<el-button type="text" @click="loadDirectory">重试</el-button></p>
        <div v-if="directoryLoading" class="knowledge-muted" role="status"><i class="el-icon-loading" /> 正在读取资料</div>
        <div v-else-if="!documents.length && !directoryError" class="knowledge-empty"><i class="el-icon-reading" /><h3>{{ keyword ? '没有匹配的资料' : '还没有已发布资料' }}</h3><p>{{ keyword ? '换个标题关键词试试。' : '管理员发布资料后，就能在这里阅读和检索。' }}</p></div>
        <ul v-else-if="documents.length" class="knowledge-documents">
          <li v-for="doc in documents" :key="doc.id">
            <el-checkbox v-if="view === 'search' && restrictDocuments" :value="selectedIds.includes(doc.id)" :disabled="pending" :aria-label="'选择资料：'+doc.title" @change="toggleDocument(doc, $event)" />
            <div>
              <router-link :to="{ name: 'KnowledgeDocument', params: { documentID: doc.id }, query: { version: doc.version, view } }">{{ doc.title }}</router-link>
              <small>{{ { pdf: 'PDF', markdown: 'Markdown', text: '文本', video: '视频' }[doc.format] }} · {{ doc.reviewedLecture ? '原资料上传者' : '上传者' }} {{ (doc.reviewedLecture ? doc.sourceUploaderName : doc.uploaderName) || '历史管理员（账号已移除）' }} · v{{ doc.version }}</small>
              <small v-if="doc.reviewedLecture">AI 辅助编写，管理员已审核</small>
            </div>
          </li>
        </ul>
        <el-pagination v-if="total > 20" small layout="prev, pager, next" :total="total" :page-size="20" :current-page="page" @current-change="page=$event;loadDirectory()" />
      </aside>
      <main v-if="view === 'search'" class="knowledge-work">
        <form class="knowledge-surface knowledge-query" @submit.prevent="submit">
          <h2>想查什么？</h2><el-input ref="question" v-model="question" type="textarea" :rows="3" :maxlength="2000" :disabled="pending" placeholder="比如，二分是什么？" aria-label="知识库问题" @keydown.ctrl.enter.native.prevent="submit" />
          <div class="knowledge-query-action">
            <div class="knowledge-query-meta">
              <small v-if="pending && !explaining" role="status">正在查询站内资料</small>
              <small v-else-if="restrictDocuments">{{ selectedIds.length ? '已限定 ' + selectedIds.length + ' 份资料' : '请在左侧勾选要查的资料' }}</small>
              <small v-else>查询站内全部可见资料，无需配置模型</small>
              <el-button v-if="documents.length || restrictDocuments" class="knowledge-filter-inline" type="text" size="mini" :disabled="pending"
                :aria-expanded="String(restrictDocuments)" @click="toggleFilter">{{ restrictDocuments ? '取消限定资料' : '限定检索资料' }}</el-button>
            </div>
            <el-button native-type="submit" type="primary" icon="el-icon-search" :loading="pending && !explaining"
              :disabled="pending || !question.trim() || indexConfigured === false || restrictDocuments && !selectedIds.length">查知识</el-button>
          </div>
          <p v-if="indexConfigured === false" class="knowledge-muted" role="status">讲义检索暂未就绪，可以直接打开已发布资料。</p>
        </form>
        <p v-if="error" class="knowledge-error knowledge-surface" role="alert">
          {{ error }}
          <el-button v-if="modelSettingsError" type="text" @click="openModelSettings">打开模型设置</el-button>
        </p>
        <section v-if="result" class="knowledge-surface knowledge-results" aria-live="polite">
          <p class="knowledge-muted knowledge-submitted">{{ submittedQuestion }}</p>
          <el-alert v-if="result.generationFailed" title="模型回答未完成，已保留检索资料" :description="result.generationError" type="warning" :closable="false" show-icon />
          <p v-if="result.generationFailed && result.excerptsSent" class="knowledge-muted">本次已尝试向你选择的模型发送资料片段，未获得有效回答。可以继续阅读下方片段和原文。</p>
          <template v-if="result.content">
            <h2>{{ result.answerable === false ? '资料依据不足' : result.answerCoverage === 'partial' ? '部分问题的回答' : result.modelUsed ? '结合资料的回答' : '检索结果' }}</h2>
            <KnowledgeAnswer v-if="Array.isArray(result.claims) && result.claims.length" :claims="result.claims" :citations="result.citations" :citation-route="citationRoute" />
            <template v-else><KnowledgeText :content="result.content" :format="result.modelUsed ? 'markdown' : 'text'" /><div v-if="result.citations && result.citations.length" class="knowledge-cited"><span>回答依据</span><router-link v-for="item in result.citations" :key="item.citationId" :to="citationRoute(item)">{{ item.citationId }} · {{ item.title }}</router-link></div></template>
          </template>
          <aside v-if="unansweredQuestions.length" class="knowledge-unanswered" aria-labelledby="knowledge-unanswered-title">
            <h3 id="knowledge-unanswered-title">暂缺依据的问题</h3>
            <ul><li v-for="(question, index) in unansweredQuestions" :key="index">{{ question }}</li></ul>
            <p>可以补充相关资料，或缩小问题范围后再问。</p>
          </aside>
          <h2 class="knowledge-results-title">参考片段 <span>{{ result.items.length }}</span></h2>
          <div v-if="!result.items.length" class="knowledge-empty"><i class="el-icon-search" /><h3>当前没有可用的参考片段</h3><p>{{ restrictDocuments ? '换个问题，或扩大所选资料范围。' : '试试更具体的算法名称。' }}</p></div>
          <article v-for="item in result.items" :key="item.chunkId" class="knowledge-excerpt"><header><span class="knowledge-citation-id">{{ item.citationId }}</span><router-link :to="citationRoute(item)">{{ item.title }}</router-link><small>版本 {{ item.version }}</small></header><p v-if="item.headingPath" class="knowledge-muted">{{ item.headingPath }}</p><p class="knowledge-excerpt-body">{{ item.excerpt }}</p><router-link :to="citationRoute(item)" class="knowledge-original">查看原文 <i class="el-icon-arrow-right" /></router-link></article>
          <div v-if="result.items.length && !result.modelUsed" class="knowledge-explain">
            <el-button size="small" :loading="explaining" :disabled="pending" @click="explain">用我的模型继续解释</el-button>
            <small>此操作会把本次问题和参考片段发送给你在助教中配置的模型。</small>
          </div>
        </section>
      </main>
    </div>
  </section>
</template>
<script>
import { citationRoute } from '@/common/knowledgeCitation';
import { readAiModel } from '@/common/aiModelConsent';
import { needsAiModelSettings } from '@/common/aiDiagnostics';
import api from '@/common/api';
import knowledgeAccess from '@/common/knowledgeAccess';
import { responseData, errorMessage } from '@/common/objective';
import KnowledgeText from '@/components/oj/learning/KnowledgeText';
import KnowledgeAnswer from '@/components/oj/learning/KnowledgeAnswer';
import KnowledgeLearningRoute from '@/components/oj/learning/KnowledgeLearningRoute';
import SkillTreeCanvas from '@/components/oj/learning/SkillTreeCanvas';
import AlgorithmTrdWorkspace from '@/components/oj/learning/AlgorithmTrdWorkspace';
import '@/styles/knowledge.css';
export default {
  name: 'Knowledge', mixins: [knowledgeAccess], components: { KnowledgeText, KnowledgeAnswer, KnowledgeLearningRoute, SkillTreeCanvas, AlgorithmTrdWorkspace },
  data: () => ({
    documents: [], total: 0, page: 1, keyword: '', directoryLoading: false, directoryError: '', directoryRequest: 0,
    indexConfigured: null, question: '', restrictDocuments: false, selectedIds: [], pending: false, explaining: false,
    result: null, error: '', modelSettingsError: false, submittedSearch: null, searchRequest: 0,
  }),
  computed: {
    view() {
      const view = this.$route.query.view;
      return view === 'library' || view === 'search' || view === 'tree' || view === 'trd' ? view : 'learn';
    },
    currentUid() {
      return (this.$store.getters.userInfo && this.$store.getters.userInfo.uid) || '';
    },
    tabs() {
      return [
        { id: 'learn', label: '学习路线', to: { name: 'Knowledge' } },
        { id: 'tree', label: '技能树', to: { name: 'Knowledge', query: { view: 'tree' } } },
        { id: 'trd', label: 'TRD 模板库', to: { name: 'Knowledge', query: { view: 'trd' } } },
        { id: 'library', label: '资料库', to: { name: 'Knowledge', query: { view: 'library' } } },
        { id: 'search', label: '查知识', to: { name: 'Knowledge', query: { view: 'search' } } },
      ];
    },
    canMaintain() { return (this.$store.getters.userInfo.roleList || []).some(role => role === 'root' || role === 'admin'); },
    submittedQuestion() { return this.submittedSearch ? this.submittedSearch.query : ''; },
    unansweredQuestions() {
      if (!this.result || this.result.generationFailed || !['partial', 'insufficient'].includes(this.result.answerCoverage)) return [];
      const questions = this.result.unansweredQuestions;
      return Array.isArray(questions) && questions.every(question => typeof question === 'string' && question.trim()) ? questions : [];
    },
  },
  watch: { view(view) { if (view === 'library' || view === 'search') this.loadDirectory(); } },
  methods: {
    clearResult() {
      this.searchRequest++; this.pending = false; this.explaining = false; this.result = null;
      this.error = ''; this.modelSettingsError = false; this.submittedSearch = null;
    },
    clearKnowledgeData() { this.clearResult(); this.directoryRequest++; this.documents = []; this.total = 0; this.directoryLoading = false; this.directoryError = ''; this.indexConfigured = null; this.question = ''; this.restrictDocuments = false; this.selectedIds = []; this.page = 1; this.keyword = ''; },
    onKnowledgeReady() { if (this.view === 'library' || this.view === 'search') this.loadDirectory(); },
    async loadDirectory() {
      if (!this.knowledgeAllowed) return;
      const epoch = this.knowledgeEpoch, request = ++this.directoryRequest; this.directoryLoading = true; this.directoryError = '';
      try { const data = responseData(await api.knowledgeDirectory({ page: this.page, keyword: this.keyword })); if (!this.knowledgeCurrent(epoch) || request !== this.directoryRequest) return; this.documents = data.items; this.total = data.total; this.indexConfigured = data.indexConfigured; }
      catch (error) { if (!this.knowledgeCurrent(epoch) || request !== this.directoryRequest) return; this.directoryError = errorMessage(error); this.documents = []; this.handleDenied(error); }
      finally { if (epoch === this.knowledgeEpoch && request === this.directoryRequest) this.directoryLoading = false; }
    },
    toggleFilter() {
      this.restrictDocuments = !this.restrictDocuments;
      this.selectedIds = [];
      this.clearResult();
    },
    toggleDocument(doc, checked) {
      if (this.pending) return;
      if (checked && this.selectedIds.length >= 100) { this.$message.info('一次最多选择 100 份资料。'); return; }
      this.selectedIds = checked ? [...this.selectedIds, doc.id] : this.selectedIds.filter(id => id !== doc.id);
      this.clearResult();
    },
    citationRoute(item) {
      const route = citationRoute(item);
      return { ...route, query: { ...route.query, view: 'search' } };
    },
    openModelSettings() { window.dispatchEvent(new CustomEvent('hoj-ai-open-settings')); },
    handleDenied(error) {
      const status = error && ((error.data && error.data.status) || (error.response && error.response.data && error.response.data.status));
      if (status === 401 || status === 403) { const message = errorMessage(error); this.invalidateKnowledge(); this.accessError = message; }
    },
    submit() {
      if (!this.knowledgeAllowed || this.pending || !this.question.trim() || this.indexConfigured === false
          || this.restrictDocuments && !this.selectedIds.length) return;
      const search = { query: this.question.trim(), topK: 5 };
      if (this.restrictDocuments) search.documentIds = this.selectedIds.slice();
      this.clearResult();
      return this.requestAnswer(search, false);
    },
    explain() {
      if (!this.knowledgeAllowed || this.pending || !this.submittedSearch || !this.result || !this.result.items.length) return;
      return this.requestAnswer(this.submittedSearch, true);
    },
    async requestAnswer(search, consent) {
      const epoch = this.knowledgeEpoch, request = ++this.searchRequest;
      const current = () => this.knowledgeCurrent(epoch) && request === this.searchRequest;
      const evidenceFingerprint = consent ? this.result.evidenceFingerprint : undefined;
      this.pending = true;
      this.explaining = consent;
      this.error = '';
      this.modelSettingsError = false;
      try {
        const modelFingerprint = consent ? await readAiModel(current) : undefined;
        if (!current() || consent && !modelFingerprint) return;
        const result = responseData(await api.knowledgeAnswer({ search, allowModelExcerpts: consent, modelFingerprint, evidenceFingerprint }));
        if (!current()) return;
        this.result = result;
        this.submittedSearch = search;
      } catch (error) {
        if (!current()) return;
        this.error = errorMessage(error);
        this.modelSettingsError = consent && needsAiModelSettings(error);
        this.handleDenied(error);
      } finally {
        if (epoch === this.knowledgeEpoch && request === this.searchRequest) {
          this.pending = false;
          this.explaining = false;
        }
      }
    },
  },
};
</script>
<style scoped>
.knowledge-tabs { display: flex; gap: clamp(16px, 4vw, 34px); border-bottom: 1px solid var(--line); margin-bottom: 24px; }
.knowledge-tabs a { color: var(--muted); padding: 10px 3px 12px; border-bottom: 2px solid transparent; font-size: 15px; font-weight: 600; text-decoration: none; }
.knowledge-tabs a:hover, .knowledge-tabs .active-tab { color: var(--accent); }
.knowledge-tabs .active-tab { border-color: var(--accent); }
.knowledge-layout { display: grid; grid-template-columns: minmax(255px, 310px) minmax(0, 1fr); gap: 24px; align-items: start; }
.directory-only { grid-template-columns: minmax(0, 1fr); }
.knowledge-work { display: grid; gap: 24px; min-width: 0; }
h2 { font-size: 19px; margin: 0 0 18px; color: var(--text); }
.knowledge-library-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.knowledge-library-heading h2 { margin: 0; }
.knowledge-library .knowledge-toolbar { margin: 15px 0 12px; flex-wrap: nowrap; gap: 8px; }
.knowledge-documents { padding: 0; list-style: none; margin: 0; }
.knowledge-documents li { display: flex; gap: 12px; padding: 17px 0; border-bottom: 1px solid var(--line); }
.knowledge-documents li:last-child { border-bottom: 0; }
.knowledge-documents li div { min-width: 0; }
.knowledge-documents a { display: block; color: var(--text); line-height: 1.7; overflow-wrap: anywhere; }
.knowledge-documents small { display: block; color: var(--muted); margin-top: 6px; }
.knowledge-filter { padding: 4px 0; }
.knowledge-query .knowledge-muted { margin: 10px 0 0; }
.knowledge-query-action, .knowledge-explain { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px; margin-top: 16px; }
.knowledge-query-meta { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.knowledge-filter-inline { padding: 0; }
.knowledge-query-action small, .knowledge-explain small { color: var(--muted); }
.knowledge-explain { justify-content: flex-start; padding-top: 16px; border-top: 1px solid var(--line); }
.knowledge-submitted { padding-bottom: 16px; border-bottom: 1px solid var(--line); overflow-wrap: anywhere; }
.knowledge-results-title { margin: 28px 0 0; }
.knowledge-results-title span { font-size: 13px; color: var(--muted); padding-left: 8px; }
.knowledge-unanswered { margin-top: 22px; padding: 18px 20px; border: 1px solid var(--line); border-radius: 12px; background: var(--soft); overflow-wrap: anywhere; }
.knowledge-unanswered h3 { margin: 0 0 10px; font-size: 15px; color: var(--text); }
.knowledge-unanswered ul { margin: 0; padding-left: 22px; line-height: 1.9; }
.knowledge-unanswered p { margin: 12px 0 0; color: var(--muted); font-size: 13px; line-height: 1.8; }
.knowledge-excerpt { padding: 24px 0; border-bottom: 1px solid var(--line); }
.knowledge-excerpt:last-child { border: 0; padding-bottom: 0; }
.knowledge-excerpt header { display: flex; align-items: baseline; flex-wrap: wrap; gap: 10px; }
.knowledge-excerpt header a { color: var(--text); font-weight: 600; }
.knowledge-excerpt header small { color: var(--muted); }
.knowledge-citation-id { font-size: 12px; color: var(--accent); border: 1px solid var(--line); border-radius: 5px; padding: 2px 6px; }
.knowledge-excerpt-body { white-space: pre-wrap; line-height: 1.9; overflow-wrap: anywhere; margin: 12px 0; }
.knowledge-original { font-size: 13px; }
.knowledge-cited { display: flex; flex-wrap: wrap; gap: 8px 16px; border-top: 1px solid var(--line); margin-top: 20px; padding-top: 16px; font-size: 13px; }
.knowledge-cited span { color: var(--muted); }
@media (max-width: 900px) { .knowledge-layout { grid-template-columns: 1fr; } .knowledge-work { grid-row: 1; } .knowledge-query-action { flex-wrap: wrap; } }
</style>
