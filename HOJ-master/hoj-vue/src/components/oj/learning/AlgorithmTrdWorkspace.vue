<template>
  <section class="trd-workspace" aria-label="TRD 算法模板库">
    <div class="trd-toolbar">
      <el-radio-group v-model="scope" size="small" @change="load">
        <el-radio-button label="ALL">全部</el-radio-button>
        <el-radio-button label="MINE">我的私有</el-radio-button>
        <el-radio-button label="TEAM">队内共享</el-radio-button>
      </el-radio-group>

      <el-select v-model="domainFilter" size="small" clearable placeholder="全部领域" class="trd-select" @change="load">
        <el-option v-for="dom in domains" :key="dom.code" :label="dom.name" :value="dom.code" />
      </el-select>

      <el-select v-model="languageFilter" size="small" clearable placeholder="全部语言" class="trd-select-sm" @change="load">
        <el-option label="C++" value="cpp" />
        <el-option label="C" value="c" />
        <el-option label="Python" value="python" />
        <el-option label="Java" value="java" />
      </el-select>

      <el-input
        v-model="keyword"
        size="small"
        clearable
        placeholder="搜索标题 / 代码 / 备注"
        prefix-icon="el-icon-search"
        class="trd-search"
        @clear="load"
        @keyup.enter.native="load"
      />

      <div class="trd-toolbar-right">
        <el-button size="small" icon="el-icon-printer" :disabled="!selectedIds.length" @click="openBookletDialog">
          生成纸质模板册（{{ selectedIds.length }}）
        </el-button>
        <el-button type="primary" size="small" icon="el-icon-plus" @click="openCreate">新建模板</el-button>
      </div>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" class="trd-alert">
      <el-button type="text" @click="load">重试</el-button>
    </el-alert>

    <div v-loading="loading" class="trd-list">
      <div v-if="!loading && !items.length && !error" class="trd-empty">
        <i class="el-icon-document-copy" aria-hidden="true" />
        <p>还没有匹配的算法模板。可以点击右上角「新建模板」，或在站内讲义代码块点击「收藏到 TRD」。</p>
      </div>

      <article v-for="item in items" :key="item.id" class="trd-card">
        <header class="trd-card-head">
          <div class="trd-card-title-row">
            <el-checkbox :value="selectedIds.includes(item.id)" @change="toggleSelect(item.id, $event)" />
            <i v-if="item.pinned" class="el-icon-paperclip trd-pin-icon" />
            <h3>{{ item.title }}</h3>
            <el-tag size="mini" :type="item.visibility === 'TEAM' ? 'success' : 'info'">
              {{ item.visibility === 'TEAM' ? '队内共享' : '个人私有' }}
            </el-tag>
            <el-tag size="mini" effect="plain">{{ domainName(item.domainCode) }}</el-tag>
            <el-tag size="mini" type="warning" effect="plain">{{ langLabel(item.language) }}</el-tag>
            <el-tag v-if="item.complexity" size="mini" type="info" effect="plain">{{ item.complexity }}</el-tag>
          </div>
          <div class="trd-card-ops">
            <span class="trd-author">{{ item.authorName }}</span>
            <el-button type="text" size="mini" @click="copyCode(item)">复制代码</el-button>
            <el-button v-if="!item.mine" type="text" size="mini" @click="forkItem(item)">收藏到我的</el-button>
            <el-button v-if="item.mine || isAdmin" type="text" size="mini" @click="openEdit(item)">编辑</el-button>
            <el-button v-if="item.mine || isAdmin" type="text" size="mini" class="danger-text" @click="deleteItem(item)">删除</el-button>
          </div>
        </header>

        <p v-if="item.notesMd" class="trd-notes">{{ item.notesMd }}</p>
        <pre class="trd-code"><code>{{ item.code }}</code></pre>
      </article>
    </div>

    <el-dialog
      :title="editor.id ? '编辑算法模板' : '新建算法模板'"
      :visible.sync="editorVisible"
      width="740px"
      append-to-body
    >
      <div class="trd-form">
        <div class="trd-form-row">
          <el-input v-model="editor.title" placeholder="模板标题，例如：Dijkstra 堆优化最短路" maxlength="160" />
          <el-select v-model="editor.domainCode" placeholder="选择领域">
            <el-option v-for="dom in domains" :key="dom.code" :label="dom.name" :value="dom.code" />
          </el-select>
        </div>
        <div class="trd-form-row trd-form-row-3">
          <el-select v-model="editor.language">
            <el-option label="C++" value="cpp" />
            <el-option label="C" value="c" />
            <el-option label="Python" value="python" />
            <el-option label="Java" value="java" />
            <el-option label="Text" value="text" />
          </el-select>
          <el-select v-model="editor.visibility">
            <el-option label="个人私有" value="PRIVATE" />
            <el-option label="队内共享" value="TEAM" />
          </el-select>
          <el-input v-model="editor.complexity" placeholder="复杂度，如 O((n+m)log n)" maxlength="120" />
        </div>
        <el-input v-model="editor.notesMd" type="textarea" :rows="2" placeholder="使用说明 / 边界易错提醒（可选）" />
        <el-input v-model="editor.code" type="textarea" :rows="14" class="trd-code-input" placeholder="粘贴可运行模板代码" />
        <div class="trd-form-foot">
          <el-checkbox v-model="editor.pinned">置顶</el-checkbox>
          <span v-if="editorError" class="trd-error">{{ editorError }}</span>
        </div>
      </div>
      <div slot="footer">
        <el-button size="small" @click="editorVisible = false">取消</el-button>
        <el-button type="primary" size="small" :loading="saving" @click="saveItem">保存模板</el-button>
      </div>
    </el-dialog>

    <el-dialog
      title="生成比赛纸质模板册（TRD Booklet）"
      :visible.sync="bookletVisible"
      width="760px"
      append-to-body
    >
      <div class="booklet-controls">
        <el-input v-model="bookletTitle" size="small" placeholder="模板册封面标题" class="booklet-title-input" />
        <el-select v-model="bookletColumns" size="small" class="booklet-opt">
          <el-option label="双栏（推荐）" :value="2" />
          <el-option label="单栏" :value="1" />
        </el-select>
        <el-select v-model="bookletFontPt" size="small" class="booklet-opt">
          <el-option label="紧凑 8pt" :value="8" />
          <el-option label="标准 9pt" :value="9" />
          <el-option label="舒适 10pt" :value="10" />
        </el-select>
      </div>
      <div class="booklet-toc-preview">
        <h4>自动目录预览（共 {{ selectedItems.length }} 个模板）</h4>
        <div v-for="group in groupedSelected" :key="group.code" class="booklet-toc-group">
          <strong>{{ group.name }}</strong>
          <ul>
            <li v-for="sn in group.items" :key="sn.id">{{ sn.title }}（{{ langLabel(sn.language) }}<span v-if="sn.complexity"> · {{ sn.complexity }}</span>）</li>
          </ul>
        </div>
      </div>
      <div slot="footer">
        <el-button size="small" @click="bookletVisible = false">关闭</el-button>
        <el-button type="primary" size="small" icon="el-icon-printer" @click="printBooklet">打开打印 / 导出 PDF</el-button>
      </div>
    </el-dialog>
  </section>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

function escapeHtml(value) {
  return String(value == null ? '' : value)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

export default {
  name: 'AlgorithmTrdWorkspace',
  data() {
    return {
      loading: false,
      error: '',
      items: [],
      domains: [],
      scope: 'ALL',
      domainFilter: '',
      languageFilter: '',
      keyword: '',
      selectedIds: [],
      editorVisible: false,
      saving: false,
      editorError: '',
      editor: {
        id: null,
        title: '',
        domainCode: 'basics',
        topicCode: '',
        language: 'cpp',
        visibility: 'PRIVATE',
        complexity: '',
        notesMd: '',
        code: '',
        pinned: false,
      },
      bookletVisible: false,
      bookletTitle: 'CDUTETC Team Reference Document',
      bookletColumns: 2,
      bookletFontPt: 9,
    };
  },
  computed: {
    isAdmin() {
      const roles = (this.$store.getters.userInfo && this.$store.getters.userInfo.roleList) || [];
      return roles.some(r => r === 'root' || r === 'admin');
    },
    selectedItems() {
      return this.items.filter(item => this.selectedIds.includes(item.id));
    },
    groupedSelected() {
      const map = {};
      const order = [];
      this.selectedItems.forEach(item => {
        const code = item.domainCode || 'other';
        if (!map[code]) {
          map[code] = { code, name: this.domainName(code), items: [] };
          order.push(map[code]);
        }
        map[code].items.push(item);
      });
      return order;
    },
  },
  mounted() {
    this.load();
  },
  methods: {
    async load() {
      this.loading = true;
      this.error = '';
      try {
        const data = responseData(await api.trdSnippets({
          scope: this.scope,
          domainCode: this.domainFilter || undefined,
          language: this.languageFilter || undefined,
          keyword: this.keyword.trim() || undefined,
        }));
        this.items = data.items || [];
        this.domains = data.domains || [];
        const validSet = {};
        this.items.forEach(it => { validSet[it.id] = true; });
        this.selectedIds = this.selectedIds.filter(id => validSet[id]);
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.loading = false;
      }
    },
    domainName(code) {
      const hit = this.domains.find(d => d.code === code);
      return hit ? hit.name : code;
    },
    langLabel(lang) {
      return { cpp: 'C++', c: 'C', python: 'Python', java: 'Java', text: 'Text' }[lang] || lang;
    },
    toggleSelect(id, checked) {
      if (checked) {
        if (!this.selectedIds.includes(id)) this.selectedIds = [...this.selectedIds, id];
      } else {
        this.selectedIds = this.selectedIds.filter(x => x !== id);
      }
    },
    openCreate() {
      this.editorError = '';
      this.editor = {
        id: null,
        title: '',
        domainCode: (this.domains[0] && this.domains[0].code) || 'basics',
        topicCode: '',
        language: 'cpp',
        visibility: 'PRIVATE',
        complexity: '',
        notesMd: '',
        code: '',
        pinned: false,
      };
      this.editorVisible = true;
    },
    openEdit(item) {
      this.editorError = '';
      this.editor = {
        id: item.id,
        title: item.title,
        domainCode: item.domainCode,
        topicCode: item.topicCode || '',
        language: item.language || 'cpp',
        visibility: item.visibility || 'PRIVATE',
        complexity: item.complexity || '',
        notesMd: item.notesMd || '',
        code: item.code || '',
        pinned: !!item.pinned,
      };
      this.editorVisible = true;
    },
    async saveItem() {
      if (!this.editor.title.trim() || !this.editor.code.trim()) {
        this.editorError = '请填写模板标题与代码';
        return;
      }
      this.saving = true;
      this.editorError = '';
      try {
        if (this.editor.id) {
          await api.updateTrdSnippet(this.editor.id, this.editor);
          this.$message.success('模板已更新');
        } else {
          await api.createTrdSnippet(this.editor);
          this.$message.success('模板已保存');
        }
        this.editorVisible = false;
        await this.load();
      } catch (e) {
        this.editorError = errorMessage(e);
      } finally {
        this.saving = false;
      }
    },
    async deleteItem(item) {
      try {
        await this.$confirm('确认删除模板「' + item.title + '」吗？', '删除确认', { type: 'warning' });
        await api.deleteTrdSnippet(item.id);
        this.$message.success('已删除');
        await this.load();
      } catch (_) {
        return;
      }
    },
    async forkItem(item) {
      try {
        await api.forkTrdSnippet(item.id);
        this.$message.success('已收藏到个人私有 TRD');
        await this.load();
      } catch (e) {
        this.$message.error(errorMessage(e));
      }
    },
    async copyCode(item) {
      const code = typeof item === 'string' ? item : (item && item.code) || '';
      try {
        if (navigator.clipboard && navigator.clipboard.writeText) {
          await navigator.clipboard.writeText(code);
        }
        this.$message.success('代码已复制');
        if (item && item.id) {
          api.recordLearningActivity({
            eventType: 'TRD_COPY',
            targetId: String(item.id),
            targetTitle: item.title || String(item.id),
            format: 'trd',
          }).catch(() => {});
        }
      } catch (_) {
        this.$message.error('复制失败，请手动选中复制');
      }
    },
    openBookletDialog() {
      this.bookletVisible = true;
    },
    printBooklet() {
      const tocLines = this.groupedSelected.map((group, gi) => (
        '<div class="toc-group"><strong>' + (gi + 1) + '. ' + escapeHtml(group.name) + '</strong><ul>'
        + group.items.map((sn, si) => (
          '<li>' + (gi + 1) + '.' + (si + 1) + ' ' + escapeHtml(sn.title)
          + ' <span class="meta">[' + escapeHtml(this.langLabel(sn.language))
          + (sn.complexity ? ' · ' + escapeHtml(sn.complexity) : '') + ']</span></li>'
        )).join('') + '</ul></div>'
      )).join('');

      const sections = this.groupedSelected.map((group, gi) => (
        '<h2 class="domain-head">' + (gi + 1) + '. ' + escapeHtml(group.name) + '</h2>'
        + group.items.map((sn, si) => (
          '<section class="snippet">'
          + '<h3>' + (gi + 1) + '.' + (si + 1) + ' ' + escapeHtml(sn.title)
          + ' <span class="meta">' + escapeHtml(this.langLabel(sn.language))
          + (sn.complexity ? ' · ' + escapeHtml(sn.complexity) : '') + '</span></h3>'
          + (sn.notesMd ? '<p class="note">' + escapeHtml(sn.notesMd) + '</p>' : '')
          + '<pre><code>' + escapeHtml(sn.code) + '</code></pre>'
          + '</section>'
        )).join('')
      )).join('');

      const html = '<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">'
        + '<title>' + escapeHtml(this.bookletTitle) + '</title>'
        + '<style>'
        + '@page{size:A4 landscape;margin:10mm;}'
        + 'body{font-family:"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif;color:#111;margin:0;font-size:' + Number(this.bookletFontPt) + 'pt;line-height:1.35;}'
        + '.cover{border-bottom:2px solid #111;padding-bottom:6px;margin-bottom:10px;display:flex;justify-content:space-between;align-items:baseline;}'
        + '.cover h1{margin:0;font-size:16pt;}'
        + '.toc{columns:3;column-gap:14px;border:1px solid #cbd5e1;padding:8px 10px;margin-bottom:12px;break-inside:avoid;}'
        + '.toc-group{break-inside:avoid;margin-bottom:6px;}'
        + '.toc ul{margin:2px 0 0 14px;padding:0;}'
        + '.content{column-count:' + Number(this.bookletColumns) + ';column-gap:12px;column-rule:1px solid #e2e8f0;}'
        + '.domain-head{margin:8px 0 4px;padding-bottom:2px;border-bottom:1.5px solid #334155;font-size:11pt;break-after:avoid;}'
        + '.snippet{break-inside:avoid;margin-bottom:8px;}'
        + '.snippet h3{margin:0 0 2px;font-size:9.5pt;}'
        + '.meta{color:#475569;font-weight:normal;font-size:8pt;}'
        + '.note{margin:0 0 3px;color:#334155;font-size:8pt;}'
        + 'pre{margin:0;padding:5px 6px;background:#f8fafc;border:1px solid #cbd5e1;border-radius:3px;white-space:pre-wrap;word-break:break-word;font-family:Consolas,"JetBrains Mono",monospace;font-size:' + Math.max(7, Number(this.bookletFontPt) - 1) + 'pt;}'
        + '</style></head><body>'
        + '<header class="cover"><h1>' + escapeHtml(this.bookletTitle) + '</h1><span>共 ' + this.selectedItems.length + ' 份模板</span></header>'
        + '<nav class="toc">' + tocLines + '</nav>'
        + '<main class="content">' + sections + '</main>'
        + '</body></html>';

      const win = window.open('', '_blank', 'width=1100,height=760');
      if (!win) {
        this.$message.warning('请允许浏览器弹窗后再导出 PDF');
        return;
      }
      win.document.open();
      win.document.write(html);
      win.document.close();
      win.focus();
      win.print();
    },
  },
};
</script>

<style scoped>
.trd-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
}
.trd-select { width: 140px; }
.trd-select-sm { width: 112px; }
.trd-search { width: 210px; }
.trd-toolbar-right {
  margin-left: auto;
  display: flex;
  gap: 8px;
}
.trd-alert { margin-bottom: 12px; }
.trd-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-height: 160px;
}
.trd-empty {
  text-align: center;
  padding: 36px 16px;
  color: var(--muted, #6b7280);
  border: 1px dashed var(--line, #d1d5db);
  border-radius: 10px;
}
.trd-empty i {
  font-size: 28px;
  color: var(--accent, #217e9d);
  display: block;
  margin-bottom: 8px;
}
.trd-card {
  border: 1px solid var(--line, #e5e7eb);
  border-radius: 10px;
  padding: 14px 16px;
  background: var(--panel, #fff);
}
.trd-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}
.trd-card-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.trd-card-title-row h3 {
  margin: 0;
  font-size: 15px;
  color: var(--text, #111827);
}
.trd-pin-icon { color: var(--accent, #217e9d); }
.trd-card-ops {
  display: flex;
  align-items: center;
  gap: 8px;
}
.trd-author {
  font-size: 12px;
  color: var(--muted, #9ca3af);
}
.danger-text { color: #dc2626; }
.trd-notes {
  margin: 0 0 8px;
  font-size: 13px;
  color: var(--muted, #4b5563);
}
.trd-code {
  margin: 0;
  padding: 12px 14px;
  background: #f8fafc;
  border: 1px solid var(--line, #e2e8f0);
  border-radius: 8px;
  font-family: Consolas, Monaco, monospace;
  font-size: 12.5px;
  line-height: 1.6;
  overflow-x: auto;
  max-height: 360px;
}
.trd-form {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.trd-form-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 180px;
  gap: 10px;
}
.trd-form-row-3 {
  grid-template-columns: 120px 140px minmax(0, 1fr);
}
.trd-code-input >>> textarea {
  font-family: Consolas, Monaco, monospace;
  font-size: 12.5px;
}
.trd-form-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.trd-error { color: #dc2626; font-size: 12px; }
.booklet-controls {
  display: flex;
  gap: 10px;
  margin-bottom: 12px;
}
.booklet-title-input { flex: 1; }
.booklet-opt { width: 135px; }
.booklet-toc-preview {
  max-height: 300px;
  overflow-y: auto;
  padding: 12px 14px;
  border: 1px solid var(--line, #e5e7eb);
  border-radius: 8px;
  background: #f9fafb;
}
.booklet-toc-preview h4 { margin: 0 0 8px; font-size: 13px; }
.booklet-toc-group { margin-bottom: 8px; font-size: 13px; }
.booklet-toc-group ul { margin: 4px 0 0 18px; padding: 0; }
</style>
