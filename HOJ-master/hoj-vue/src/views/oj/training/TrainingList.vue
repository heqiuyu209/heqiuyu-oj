<template>
  <div class="collection-page training-page glass-collection-page">
    <div class="oj-ambient-bg" aria-hidden="true">
      <span class="oj-ambient-orb orb-1" />
      <span class="oj-ambient-orb orb-2" />
      <span class="oj-ambient-orb orb-3" />
    </div>
    <header class="collection-heading">
      <h1>{{ $t('m.NavBar_Training') }}</h1>
      <span class="collection-count">{{ total }} 份训练</span>
    </header>
    <el-card class="collection-filters" shadow="never">
      <nav class="training-sources segmented-sources filter-chips" aria-label="训练来源">
        <button type="button" class="filter-chip" :aria-pressed="String(!query.sourcePlatform)"
          @click="selectSource(null)">全部训练</button>
        <button v-for="source in sources" :key="source.code" type="button" class="filter-chip"
          :aria-pressed="String(query.sourcePlatform === source.code)" @click="selectSource(source.code)">{{ source.name }}</button>
        <el-button v-if="filterError" type="text" @click="getTrainingFilters">重新加载筛选项</el-button>
      </nav>
      <div class="collection-search">
        <vxe-input v-model="query.keyword" :placeholder="$t('m.Search_Training')" type="search" size="medium"
          @keyup.enter.native="filterByKeyword" @search-click="filterByKeyword" />
        <el-select v-if="tagOptions.length && query.auth !== 'Private'" class="training-tag-filter"
          :value="selectedTagId" size="small" filterable clearable :placeholder="$t('m.Algorithm_Tags')"
          :aria-label="$t('m.Algorithm_Tags')" :filter-method="searchTags" @visible-change="tagSearch = ''"
          @change="setFilter('tagId', $event)">
          <el-option v-for="tag in visibleTagOptions" :key="tag.id" :label="tag.label" :value="String(tag.id)" />
        </el-select>
        <div class="filter-chips" :aria-label="$t('m.Training_Auth')">
          <button class="filter-chip" :aria-pressed="String(!query.auth)" @click="setFilter('auth', null)">{{ $t('m.All') }}</button>
          <button v-for="item in TRAINING_TYPE" :key="item.name" class="filter-chip" :aria-pressed="String(query.auth === item.name)"
            @click="setFilter('auth', item.name)">{{ $t('m.Training_' + item.name) }}</button>
        </div>
      </div>
      <section class="collection-filter-row">
        <b>{{ $t('m.Training_Category') }}</b>
        <div class="filter-chips">
          <button class="filter-chip" :aria-pressed="String(!query.course && !query.categoryId)"
            @click="setFilter('course', null)">{{ $t('m.All') }}</button>
          <button v-for="course in courses" :key="course.code" class="filter-chip" :aria-pressed="String(query.course === course.code)"
            @click="setFilter('course', course.code)">{{ course.name }}</button>
          <span v-if="query.categoryId" class="training-legacy-category">{{ legacyCategoryName }}</span>
        </div>
      </section>
    </el-card>
    <section class="collection-results" v-loading="loading" :aria-busy="String(loading)" aria-label="训练列表">
      <ListFeedback :error="loadError" :loading="loading" :empty="!trainingList.length" :has-filters="hasActiveFilters" @retry="getTrainingList" @reset="resetFilters" />
      <div v-if="!loadError" class="collection-grid">
        <article
          v-spotlight
          v-for="(training, idx) in trainingList"
          :key="training.id"
          class="collection-card training-card"
          :class="[platformClass(training), { 'is-staggered': idx < 6 }]"
          :style="idx < 6 ? { '--stagger-i': idx } : null"
        >
          <div class="collection-card-top">
            <span class="collection-hint" v-if="training.rank != null">#{{ training.rank }}</span>
            <el-tag size="small" :type="(TRAINING_TYPE[training.auth] || {}).color" effect="plain">{{ $t('m.Training_' + training.auth) }}</el-tag>
          </div>
          <h2><button class="collection-title" :title="training.title" @click="toTraining(training.id)">{{ training.title }}</button></h2>
          <div class="collection-meta">
            <span v-if="training.sourcePlatform !== 'HOJ' && sourceNames[training.sourcePlatform]" class="training-platform-badge">{{ sourceNames[training.sourcePlatform] }}</span>
            <span v-if="dedupCourseLabel(training)">{{ dedupCourseLabel(training) }}</span>
            <span>{{ training.problemCount }} 道题</span>
          </div>
          <div v-if="training.algorithmTags && training.algorithmTags.length" class="training-algorithm-tags" :aria-label="$t('m.Algorithm_Tags')">
            <button v-for="tag in training.algorithmTags.slice(0, 3)" :key="tag.id" type="button" class="collection-tag"
              :aria-pressed="String(selectedTagId === String(tag.id))"
              @click="setFilter('tagId', selectedTagId === String(tag.id) ? null : String(tag.id))">{{ algorithmTagLabel(tag.name, $i18n.locale) }}</button>
            <span v-if="training.algorithmTags.length > 3" class="collection-hint">+{{ training.algorithmTags.length - 3 }}</span>
          </div>
          <div class="training-card-bottom">
            <div v-if="isAuthenticated" class="training-progress">
              <div><span>{{ $t('m.Progress') }}</span><span>{{ training.acCount || 0 }} / {{ training.problemCount }}</span></div>
              <el-progress :percentage="getPassingRate(training.acCount, training.problemCount)" :show-text="false" :stroke-width="5" />
            </div>
            <p v-else class="collection-hint">登录后记录你的训练进度</p>
            <footer class="collection-card-footer">
              <div class="collection-author"><button class="collection-text-link" @click="goUserHome(training.author)">{{ training.author }}</button><small v-if="training.gmtModified" :title="training.gmtModified | localtime">{{ training.gmtModified | fromNow }}</small></div>
              <el-button size="small" @click="toTraining(training.id)">进入训练</el-button>
            </footer>
          </div>
        </article>
      </div>
    </section>
    <Pagination :total="total" :pageSize="limit" @on-change="filterByPage" :current.sync="currentPage" />
  </div>
</template>
<script>
import api from '@/common/api';
import ListFeedback from '@/components/oj/common/ListFeedback';
import utils from '@/common/utils';
import { TRAINING_TYPE } from '@/common/constants';
import myMessage from '@/common/message';
import { algorithmTagLabel, matchesAlgorithmTag } from '@/i18n/algorithmTags';
import { mapGetters } from 'vuex';
import '@/styles/collection-glass.css';
const Pagination = () => import('@/components/oj/common/Pagination');
export default {
  name: 'TrainingList',
  components: {
    Pagination,
    ListFeedback,
  },
  data() {
    return {
      query: {
        keyword: '',
        categoryId: null,
        auth: null,
        sourcePlatform: null,
        course: null,
        tagId: null,
      },
      total: 0,
      currentPage: 1,
      limit: 15,
      sources: [],
      courses: [],
      tags: [],
      tagSearch: '',
      trainingList: [],
      TRAINING_TYPE: {},
      loading: false,
      loadError: false,
      filterError: false,
      listRequest: 0,
    };
  },
  created() {
    this.TRAINING_TYPE = Object.assign({}, TRAINING_TYPE);
    this.getTrainingFilters();
  },
  mounted() {
    this.init();
  },
  methods: {
    algorithmTagLabel,
    searchTags(query) {
      this.tagSearch = query;
    },

    init() {
      const route = this.$route.query;
      this.query = {
        keyword: route.keyword || '',
        categoryId: route.categoryId || null,
        auth: route.auth || null,
        sourcePlatform: route.sourcePlatform || null,
        course: route.course || null,
        tagId: route.auth === 'Private' ? null : route.tagId || null,
      };
      this.currentPage = parseInt(route.currentPage) || 1;
      this.getTrainingList();
    },

    filterByPage(page) {
      this.currentPage = page;
      this.filterByChange();
    },

    selectSource(sourcePlatform) {
      if (this.query.sourcePlatform === sourcePlatform) return;
      this.query.sourcePlatform = sourcePlatform;
      this.query.course = null;
      this.query.categoryId = null;
      this.query.tagId = null;
      this.currentPage = 1;
      this.filterByChange();
    },

    setFilter(key, value) {
      this.query[key] = value || null;
      if (key === 'course') this.query.categoryId = null;
      if (key === 'auth' && value === 'Private') this.query.tagId = null;
      this.currentPage = 1;
      this.filterByChange();
    },

    filterByKeyword() {
      this.currentPage = 1;
      this.filterByChange();
    },

    resetFilters() {
      this.query = {
        keyword: '',
        categoryId: null,
        auth: null,
        sourcePlatform: null,
        course: null,
        tagId: null,
      };
      this.currentPage = 1;
      this.filterByChange();
    },

    filterByChange() {
      let query = Object.assign({}, this.query);
      query.currentPage = this.currentPage;
      this.$router.push({
        path: '/training',
        query: utils.filterEmptyValue(query),
      });
    },
    getTrainingList() {
      const request = ++this.listRequest;
      this.loading = true;
      this.loadError = false;
      api.getTrainingList(this.currentPage, this.limit, this.query)
        .then(({ data }) => {
          if (request !== this.listRequest) return;
          this.trainingList = data.data.records;
          this.total = data.data.total;
        })
        .catch(() => {
          if (request === this.listRequest) this.loadError = true;
        })
        .finally(() => {
          if (request === this.listRequest) this.loading = false;
        });
    },
    getTrainingFilters() {
      this.filterError = false;
      api.getTrainingFilters().then(({ data }) => {
        this.sources = data.data.sources;
        this.courses = data.data.courses;
        this.tags = data.data.tags;
      }).catch(() => {
        this.filterError = true;
      });
    },
    courseLabel(training) {
      const label = training.course === 'other'
        ? training.categoryName
        : this.courseNames[training.course] || training.categoryName;
      return label || this.$t('m.Unclassified');
    },
    dedupCourseLabel(training) {
      const course = this.courseLabel(training);
      const source = training.sourcePlatform !== 'HOJ' ? this.sourceNames[training.sourcePlatform] : '';
      if (!course || (source && course.trim().toLowerCase() === source.trim().toLowerCase())) {
        return '';
      }
      return course;
    },
    platformClass(training) {
      const p = String((training && training.sourcePlatform) || 'HOJ').toLowerCase();
      if (p.includes('atcoder') || p === 'atc') return 'platform-atcoder';
      if (p.includes('codeforces') || p === 'cf') return 'platform-codeforces';
      if (p.includes('nowcoder') || p === 'nc') return 'platform-nowcoder';
      if (p.includes('qoj')) return 'platform-qoj';
      return 'platform-hoj';
    },

    toTraining(trainingID) {
      if (!this.isAuthenticated) {
        myMessage.warning(this.$i18n.t('m.Please_login_first'));
        this.$store.dispatch('changeModalStatus', { visible: true });
      } else {
        this.$router.push({
          name: 'TrainingDetails',
          params: { trainingID: trainingID },
        });
      }
    },
    goUserHome(username) {
      this.$router.push({
        path: '/user-home',
        query: { username },
      });
    },

    getPassingRate(ac, total) {
      if (!total) {
        return 0;
      }
      return Math.min(100, Math.max(0, Math.round((Number(ac) || 0) / total * 100)));
    },
  },
  computed: {
    ...mapGetters(['isAuthenticated']),
    sourceNames() {
      return Object.fromEntries(this.sources.map(source => [source.code, source.name]));
    },
    courseNames() {
      return Object.fromEntries(this.courses.map(course => [course.code, course.name]));
    },
    tagOptions() {
      return this.tags.map(tag => ({
        ...tag,
        label: algorithmTagLabel(tag.name, this.$i18n.locale),
      }));
    },
    selectedTagId() {
      if (!this.query.tagId) return null;
      const id = String(this.query.tagId);
      const tag = this.tags.find(item => (item.legacyIds || []).some(oldId => String(oldId) === id));
      return tag ? String(tag.id) : id;
    },
    visibleTagOptions() {
      if (!this.tagSearch) return this.tagOptions;
      return this.tagOptions.filter(tag => [tag.name, tag.label, ...(tag.aliases || [])]
        .some(name => matchesAlgorithmTag(name, this.tagSearch)));
    },
    legacyCategoryName() {
      return this.trainingList[0]?.categoryName || '原分类';
    },
    hasActiveFilters() {
      const q = this.query || {};
      return !!(q.keyword || q.categoryId || q.auth || q.sourcePlatform || q.course || q.tagId);
    },
  },
  watch: {
    $route(newVal, oldVal) {
      if (newVal !== oldVal) {
        this.init();
      }
    },
    isAuthenticated() {
      this.getTrainingList();
    },
  },
};
</script>

<style scoped>
.training-sources {
  padding-bottom: 14px;
  margin-bottom: 16px;
  border-bottom: 1px solid var(--line);
}

.training-tag-filter {
  width: 210px;
  max-width: 100%;
}

.training-legacy-category {
  color: var(--accent);
  font-size: 13px;
  padding: 6px 12px;
}

.training-algorithm-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.training-algorithm-tags [aria-pressed='true'] {
  border-color: var(--accent) !important;
}
</style>
