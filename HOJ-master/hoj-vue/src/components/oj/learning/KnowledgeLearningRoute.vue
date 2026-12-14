<template>
  <section class="learning-route" aria-label="学习路线">
    <div v-if="loading" class="knowledge-surface knowledge-empty" role="status">
      <i class="el-icon-loading" />正在读取学习路线
    </div>
    <div v-else-if="loadError" class="knowledge-surface knowledge-empty" role="alert">
      <p>{{ loadError }}</p>
      <el-button @click="load">重新读取</el-button>
    </div>
    <template v-else-if="lesson">
      <header class="route-overview">
        <div>
          <h2>编程与算法入门</h2>
          <div class="route-progress">
            <progress :value="finishedCount" :max="lessons.length" aria-label="路线完成进度" />
            <span>已完成 {{ finishedCount }} / {{ lessons.length }} 节</span>
          </div>
        </div>
        <el-button v-if="resumeLesson && lesson && resumeLesson.id !== lesson.id" type="primary" plain size="small" @click="start">回到当前进度 <i class="el-icon-arrow-right" /></el-button>
      </header>
      <nav class="route-stages" aria-label="学习阶段">
        <router-link v-for="(section, index) in stages" :key="section.id"
          :to="lessonRoute(stageEntry(section))" :class="{ 'active-stage': stage.id === section.id }"
          :aria-current="stage.id === section.id ? 'step' : null">
          <span class="stage-number">{{ index + 1 }}</span>
          <div>
            <strong>{{ section.title }}</strong>
            <small>{{ section.lessons.length }} 节 · 已完成 {{ stageFinished(section) }}</small>
          </div>
          <i class="el-icon-arrow-right stage-arrow" aria-hidden="true" />
        </router-link>
      </nav>
      <div class="route-layout">
        <nav class="route-chapters knowledge-surface" aria-label="当前阶段目录">
          <p class="chapter-label">章节目录</p>
          <button class="chapter-toggle" type="button" :aria-expanded="String(showChapters)" aria-controls="learning-chapters" @click="showChapters = !showChapters">
            章节目录 <i :class="showChapters ? 'el-icon-arrow-up' : 'el-icon-arrow-down'" aria-hidden="true" />
          </button>
          <ol id="learning-chapters" :class="{ 'chapters-open': showChapters }">
            <li v-for="(item, index) in stage.lessons" :key="item.id">
              <router-link :to="lessonRoute(item.id)" :class="{ 'active-lesson': item.id === lesson.id }"
                :aria-current="item.id === lesson.id ? 'page' : null">
                <span class="lesson-index">{{ String(index + 1).padStart(2, '0') }}</span>
                <span>{{ item.title }}</span>
                <i v-if="finished(item)" class="el-icon-circle-check" title="已完成" role="img" aria-label="已完成" />
              </router-link>
            </li>
          </ol>
        </nav>
        <article ref="reader" class="route-reader knowledge-surface" aria-labelledby="learning-lesson-title" tabindex="-1">
          <header class="lesson-header">
            <p>{{ stage.title }} <span aria-hidden="true">/</span> 第 {{ stage.lessons.indexOf(lesson) + 1 }} 节</p>
            <h2 id="learning-lesson-title">{{ lesson.title }}</h2>
          </header>
          <div class="lesson-goal">
            <i class="el-icon-aim" aria-hidden="true" />
            <div><strong>本节目标</strong><p>{{ lesson.goal }}</p></div>
          </div>
          <KnowledgeText :content="lesson.content" format="markdown" />
          <section v-if="lesson.materials.length" class="lesson-resources" aria-label="课内资料">
            <h3>课内资料</h3>
            <ul>
              <li v-for="(material, index) in lesson.materials" :key="material.id + ':' + index">
                <router-link :to="materialRoute(material)"><i class="el-icon-document" aria-hidden="true" /> {{ material.title }}</router-link>
                <small v-if="material.page">第 {{ material.page }} 页</small>
              </li>
            </ul>
          </section>
          <section v-if="lesson.exercises.length" class="lesson-resources" aria-label="上机练习">
            <h3>上机练习</h3>
            <ul>
              <li v-for="exercise in lesson.exercises" :key="exercise.id">
                <router-link :to="{ name: 'ProblemDetails', params: { problemID: exercise.id }, query: { learningLesson: lesson.id } }">
                  <i class="el-icon-edit-outline" aria-hidden="true" /> {{ exercise.title }}
                </router-link>
                <small :class="{ 'exercise-solved': exercise.solved }">{{ exercise.solved ? '已通过' : '待通过' }}</small>
              </li>
            </ul>
          </section>
          <footer class="lesson-footer">
            <div>
              <el-button size="small" :type="readLessons.includes(lesson.id) ? 'success' : 'primary'"
                :plain="readLessons.includes(lesson.id)" :loading="markingLesson === lesson.id" :disabled="readLessons.includes(lesson.id) || !!markingLesson"
                :icon="readLessons.includes(lesson.id) ? 'el-icon-check' : ''" @click="record(lesson.id, true)">
                {{ readLessons.includes(lesson.id) ? '已读' : '标记已读' }}
              </el-button>
              <small v-if="readLessons.includes(lesson.id) && !finished(lesson)">通过本节练习后计入完成进度</small>
            </div>
            <div class="lesson-navigation">
              <router-link v-if="previousLesson" :to="lessonRoute(previousLesson.id)"><i class="el-icon-arrow-left" aria-hidden="true" /> 上一节</router-link>
              <router-link v-if="nextLesson" :to="lessonRoute(nextLesson.id)">下一节 <i class="el-icon-arrow-right" aria-hidden="true" /></router-link>
            </div>
          </footer>
          <p v-if="saveError" class="knowledge-error save-error" role="alert">{{ saveError }} <el-button type="text" @click="retrySave">重试</el-button></p>
        </article>
      </div>
    </template>
  </section>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';
import KnowledgeText from './KnowledgeText';

export default {
  name: 'KnowledgeLearningRoute',
  components: { KnowledgeText },
  data: () => ({
    stages: [], resumeLesson: null, readLessons: [],
    loading: true, loadError: '', saveError: '', failedSave: null,
    markingLesson: null, showChapters: false, active: true, writeQueue: Promise.resolve(),
  }),
  computed: {
    lessons() { return this.stages.reduce((all, stage) => all.concat(stage.lessons), []); },
    requestedLesson() { return this.lessons.find(item => item.id === this.$route.query.lesson); },
    lesson() { return this.requestedLesson || this.lessons.find(item => item.id === this.resumeLesson) || this.lessons[0]; },
    stage() { return this.lesson && this.stages.find(section => section.lessons.includes(this.lesson)); },
    lessonIndex() { return this.lessons.indexOf(this.lesson); },
    previousLesson() { return this.lessons[this.lessonIndex - 1]; },
    nextLesson() { return this.lessons[this.lessonIndex + 1]; },
    finishedCount() { return this.lessons.filter(this.finished).length; },
  },
  watch: {
    '$route.query.lesson'() {
      if (this.$route.name !== 'Knowledge' || ['library', 'search'].includes(this.$route.query.view) || !this.requestedLesson) return;
      this.showChapters = false;
      this.record(this.requestedLesson.id);
      this.focusReader();
    },
  },
  mounted() { this.load(); },
  beforeDestroy() { this.active = false; },
  methods: {
    async load() {
      this.loading = true;
      this.loadError = '';
      try {
        const data = responseData(await api.knowledgeLearningPath());
        if (!this.active) return;
        this.stages = data.stages;
        this.applyProgress(data);
        if (this.requestedLesson) this.record(this.requestedLesson.id);
      } catch (error) {
        if (!this.active) return;
        this.loadError = errorMessage(error);
        this.$emit('denied', error);
      } finally {
        if (this.active) this.loading = false;
      }
    },
    applyProgress(data) {
      this.resumeLesson = data.resumeLesson;
      this.readLessons = data.readLessons;
    },
    finished(lesson) {
      return this.readLessons.includes(lesson.id) && lesson.exercises.every(exercise => exercise.solved);
    },
    stageFinished(stage) { return stage.lessons.filter(this.finished).length; },
    stageEntry(stage) {
      if (this.stage === stage) return this.lesson.id;
      const firstPending = stage.lessons.find(lesson => !this.finished(lesson));
      return (firstPending || stage.lessons[0]).id;
    },
    lessonRoute(lesson) { return { name: 'Knowledge', query: { lesson } }; },
    materialRoute(material) {
      const query = { version: material.version, lesson: this.lesson.id };
      if (material.page) query.page = material.page;
      if (material.heading) query.heading = material.heading;
      return { name: 'KnowledgeDocument', params: { documentID: material.id }, query };
    },
    start() {
      const target = this.lessons.find(item => item.id === this.resumeLesson) || this.lessons[0];
      if (this.requestedLesson && this.requestedLesson.id === target.id) {
        this.record(target.id);
        this.focusReader();
      } else {
        this.$router.push(this.lessonRoute(target.id));
      }
    },
    focusReader() {
      this.$nextTick(() => {
        if (!this.active || !this.$refs.reader) return;
        this.$refs.reader.focus({ preventScroll: true });
        this.$refs.reader.scrollIntoView({ block: 'start' });
      });
    },
    retrySave() {
      if (this.failedSave) this.record(this.failedSave.id, this.failedSave.read);
    },
    record(id, read = false) {
      if (read) this.markingLesson = id;
      this.writeQueue = this.writeQueue.then(async () => {
        if (!this.active) return;
        try {
          const data = responseData(await api.recordKnowledgeLesson(id, read));
          if (!this.active) return;
          this.applyProgress(data);
          if (this.failedSave && (!this.failedSave.read || read && this.failedSave.id === id)) {
            this.saveError = '';
            this.failedSave = null;
          }
        } catch (error) {
          if (!this.active) return;
          if (read || !this.failedSave || !this.failedSave.read) {
            this.saveError = '学习进度未保存。' + errorMessage(error);
            this.failedSave = { id, read };
          }
          this.$emit('denied', error);
        } finally {
          if (this.active && read) this.markingLesson = null;
        }
      });
    },
  },
};
</script>

<style scoped>
.route-overview { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 20px; }
.route-overview h2 { margin: 0 0 10px; color: var(--text); font-size: clamp(21px, 2.7vw, 27px); line-height: 1.35; }
.route-progress { display: flex; align-items: center; flex-wrap: wrap; gap: 9px; color: var(--muted); font-size: 13px; }
.route-progress progress { width: 100px; height: 6px; overflow: hidden; appearance: none; border: 0; border-radius: 6px; background: var(--soft); accent-color: var(--accent); }
.route-progress progress::-webkit-progress-bar { background: var(--soft); border-radius: 6px; }
.route-progress progress::-webkit-progress-value { background: var(--accent); border-radius: 6px; }
.route-progress progress::-moz-progress-bar { background: var(--accent); border-radius: 6px; }
.route-stages { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 16px; margin-bottom: 24px; }
.route-stages a { display: flex; align-items: center; gap: 13px; min-width: 0; min-height: 85px; padding: 13px 16px; border: 1px solid var(--line); border-radius: 12px; background: var(--surface); color: var(--text); text-decoration: none; }
.route-stages a:hover { border-color: var(--accent); }
.route-stages .active-stage { background: var(--soft); border-color: var(--accent); }
.stage-number { display: inline-grid; place-items: center; flex: 0 0 32px; height: 32px; border: 1px solid var(--line); border-radius: 50%; color: var(--accent); font-weight: 700; background: var(--surface); }
.active-stage .stage-number { background: var(--accent); color: var(--surface); border-color: var(--accent); }
.route-stages strong, .route-stages small { display: block; }
.route-stages strong { font-size: 16px; line-height: 1.45; }
.route-stages small { margin-top: 5px; color: var(--muted); font-size: 12px; }
.stage-arrow { margin-left: auto; color: var(--muted); }
.route-layout { display: grid; grid-template-columns: minmax(218px, 262px) minmax(0, 1fr); align-items: start; gap: 24px; }
.route-chapters { position: sticky; top: 96px; max-height: calc(100vh - 116px); overflow: auto; padding: 18px 12px 12px; }
.chapter-label { margin: 0 8px 10px; color: var(--text); font-size: 15px; font-weight: 700; }
.chapter-toggle { display: none; }
.route-chapters ol, .lesson-resources ul { list-style: none; margin: 0; padding: 0; }
.route-chapters li + li { margin-top: 3px; }
.route-chapters a { display: grid; grid-template-columns: 19px minmax(0, 1fr) auto; align-items: baseline; gap: 8px; padding: 11px 8px; border-radius: 7px; color: var(--text); text-decoration: none; font-size: 14px; line-height: 1.55; }
.route-chapters a:hover, .route-chapters .active-lesson { background: var(--soft); color: var(--accent); }
.route-chapters .active-lesson { font-weight: 700; }
.lesson-index { color: var(--muted); font-size: 12px; font-variant-numeric: tabular-nums; }
.route-chapters i, .exercise-solved { color: var(--accent); }
.route-reader { padding: clamp(20px, 4vw, 38px); scroll-margin-top: 100px; }
.route-reader:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px; }
.lesson-header p { margin: 0 0 9px; color: var(--accent); font-size: 13px; font-weight: 600; }
.lesson-header p span { color: var(--muted); margin: 0 3px; }
.lesson-header h2 { margin: 0 0 20px; font-size: clamp(24px, 3.4vw, 33px); line-height: 1.35; color: var(--text); }
.lesson-goal { display: flex; align-items: baseline; gap: 10px; margin-bottom: 18px; padding: 12px 15px; border-left: 3px solid var(--accent); border-radius: 0 8px 8px 0; background: var(--soft); line-height: 1.65; }
.lesson-goal i { color: var(--accent); }
.lesson-goal p { margin: 3px 0 0; }
.lesson-resources { padding-top: 17px; margin-top: 24px; border-top: 1px solid var(--line); }
.lesson-resources h3 { margin: 0 0 7px; color: var(--text); font-size: 17px; }
.lesson-resources li { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 5px 14px; padding: 8px 0; }
.lesson-resources small, .lesson-footer small { color: var(--muted); font-size: 12px; }
.lesson-resources .exercise-solved { color: var(--accent); }
.lesson-footer { display: flex; flex-wrap: wrap; align-items: center; gap: 18px; padding-top: 19px; margin-top: 22px; border-top: 1px solid var(--line); }
.lesson-footer small { display: block; margin-top: 6px; }
.lesson-navigation { display: flex; gap: 17px; align-items: center; font-size: 14px; }
.save-error { margin: 10px 0 0; }
@media (max-width: 850px) {
  .route-layout { grid-template-columns: minmax(0, 1fr); gap: 14px; }
  .route-chapters { position: static; max-height: none; padding: 0 12px; }
  .chapter-label { display: none; }
  .chapter-toggle { display: flex; align-items: center; justify-content: space-between; width: 100%; border: 0; padding: 12px 4px; background: transparent; color: var(--text); cursor: pointer; font: inherit; font-weight: 600; }
  .route-chapters ol { display: none; padding-bottom: 10px; }
  .route-chapters .chapters-open { display: block; }
}
@media (max-width: 540px) {
  .route-stages { grid-template-columns: minmax(0, 1fr); gap: 7px; margin-bottom: 14px; }
  .route-stages a { min-height: 50px; padding: 6px 10px; gap: 10px; }
  .stage-number { flex-basis: 26px; height: 26px; font-size: 13px; }
  .route-stages strong { font-size: 14px; }
  .route-stages small { margin-top: 1px; }
  .route-overview { gap: 10px; margin-bottom: 14px; align-items: flex-start; }
  .route-overview .el-button { padding-inline: 9px; }
  .route-progress progress { width: 48px; }
}
</style>
