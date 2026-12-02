<template>
  <el-popover v-model="open" trigger="click" placement="top-start" popper-class="knowledge-document-picker"
    :disabled="disabled" @show="load">
    <div class="document-picker-search">
      <el-input v-model="keyword" size="small" maxlength="200" placeholder="查找资料标题" aria-label="查找资料标题"
        @keydown.enter.native.prevent.stop="find" />
      <el-button size="small" native-type="button" icon="el-icon-search" aria-label="筛选资料" @click="find" />
    </div>
    <p v-if="error" class="document-picker-status" role="alert">
      {{ error }}
      <el-button type="text" size="mini" native-type="button" @click="load">重试</el-button>
    </p>
    <p v-else-if="loading" class="document-picker-status" role="status">正在读取资料</p>
    <p v-else-if="!documents.length" class="document-picker-status">未找到已发布资料。</p>
    <ul v-else class="document-picker-list" aria-label="可选资料">
      <li v-for="doc in documents" :key="doc.id">
        <el-checkbox :value="value.includes(doc.id)" :disabled="disabled" @change="toggle(doc.id, $event)">
          {{ doc.title }}
        </el-checkbox>
      </li>
    </ul>
    <el-pagination v-if="total > pageSize" small layout="prev, pager, next" :pager-count="5"
      :total="total" :page-size="pageSize" :current-page="page" @current-change="changePage" />
    <div class="document-picker-footer">
      <span>{{ value.length ? '已选 ' + value.length + ' 份资料' : '当前范围为全部可见资料' }}</span>
      <el-button v-if="value.length" type="text" size="mini" native-type="button" @click="$emit('input', [])">清除</el-button>
    </div>
    <el-button slot="reference" size="mini" native-type="button" :disabled="disabled">
      {{ value.length ? '资料范围（' + value.length + '）' : '资料范围' }}
    </el-button>
  </el-popover>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

const PAGE_SIZE = 20;
const MAX_DOCUMENTS = 100;

export default {
  props: {
    value: { type: Array, required: true },
    disabled: Boolean,
  },
  data: () => ({
    open: false, keyword: '', page: 1, pageSize: PAGE_SIZE,
    documents: [], total: 0, loading: false, error: '', request: 0,
  }),
  watch: {
    disabled(value) {
      if (value) {
        this.open = false;
        this.request++;
        this.loading = false;
      }
    },
  },
  beforeDestroy() { this.request++; },
  methods: {
    find() {
      this.page = 1;
      return this.load();
    },
    changePage(page) {
      this.page = page;
      return this.load();
    },
    async load() {
      if (this.disabled) return;
      const request = ++this.request;
      this.error = '';
      this.loading = true;
      try {
        const data = responseData(await api.knowledgeDirectory({ page: this.page, keyword: this.keyword.trim() }));
        if (request !== this.request) return;
        this.documents = data.items;
        this.total = data.total;
      } catch (error) {
        if (request !== this.request) return;
        this.error = errorMessage(error);
        this.documents = [];
        this.total = 0;
      } finally {
        if (request === this.request) this.loading = false;
      }
    },
    toggle(id, checked) {
      if (this.disabled || checked === this.value.includes(id)) return;
      if (checked && this.value.length >= MAX_DOCUMENTS) {
        this.$message.info('一次最多选择 100 份资料。');
        return;
      }
      this.$emit('input', checked ? [...this.value, id] : this.value.filter(selected => selected !== id));
    },
  },
};
</script>

<style>
.knowledge-document-picker.el-popover { width: min(340px, calc(100vw - 32px)); }
</style>

<style scoped>
.document-picker-search, .document-picker-footer { display: flex; align-items: center; gap: 8px; }
.document-picker-footer { justify-content: space-between; min-height: 30px; }
.document-picker-list { list-style: none; padding: 0; margin: 8px 0; max-height: 210px; overflow: auto; }
.document-picker-list li { padding: 4px 0; }
.document-picker-list ::v-deep .el-checkbox__label { white-space: normal; overflow-wrap: anywhere; }
.document-picker-status { margin: 8px 0; }
</style>
