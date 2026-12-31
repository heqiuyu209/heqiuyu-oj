<template>
  <div v-if="error" class="collection-feedback" role="alert">
    <i class="el-icon-warning-outline" aria-hidden="true" />
    <p>加载失败，请重试。</p>
    <el-button size="small" @click="$emit('retry')">重新加载</el-button>
  </div>
  <el-empty v-else-if="!loading && empty" class="collection-feedback collection-empty" :description="$t('m.No_Data')">
    <template slot="image">
      <svg class="collection-empty-svg" viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path d="M10 18 24 10l14 8v12l-14 8-14-8V18Z" />
        <path d="M10 18l14 8 14-8" />
        <path d="M24 26v12" />
      </svg>
    </template>
    <p class="collection-empty-sub">{{ displaySubtitle }}</p>
    <el-button v-if="hasFilters" class="empty-reset-btn" size="small" @click="$emit('reset')">重置筛选</el-button>
  </el-empty>
</template>

<script>
export default {
  props: {
    error: Boolean,
    loading: Boolean,
    empty: Boolean,
    hasFilters: Boolean,
    subtitle: {
      type: String,
      default: '',
    },
  },
  computed: {
    displaySubtitle() {
      if (this.subtitle) return this.subtitle;
      return this.hasFilters ? '当前筛选条件下暂无内容' : '暂时还没有可展示的内容';
    },
  },
};
</script>
