<template>
  <div class="lp-admin" v-loading="loading">
    <el-card>
      <div slot="header" class="lp-header">
        <div>
          <span class="panel-title">知识库学习路线管理</span>
          <span v-if="updatedBy" class="lp-meta">上次修改：{{ updatedBy }} · {{ gmtModified | localtime }}</span>
        </div>
        <div class="lp-actions">
          <el-button size="small" @click="load">重新加载</el-button>
          <el-button type="primary" size="small" :loading="saving" @click="save">保存并发布</el-button>
        </div>
      </div>

      <el-alert
        type="info"
        :closable="false"
        style="margin-bottom: 14px;"
        title="保留已有小节 ID 可兼容学生已记录的学习进度；每个小节最多关联 3 道公开题号，讲义支持 Markdown。"
      />

      <el-row :gutter="18">
        <el-col :md="9" :xs="24">
          <div class="lp-tree-head">
            <strong>阶段与小节</strong>
            <el-button type="primary" size="mini" plain icon="el-icon-plus" @click="addStage">新增阶段</el-button>
          </div>
          <div v-for="(stage, si) in stages" :key="si" class="lp-stage-box">
            <div class="lp-stage-bar">
              <span class="lp-stage-name">{{ stage.title || '未命名阶段' }} <small>({{ stage.id }})</small></span>
              <div class="lp-stage-ops">
                <el-button type="text" size="mini" icon="el-icon-top" :disabled="si === 0" @click="moveStage(si, -1)" />
                <el-button type="text" size="mini" icon="el-icon-bottom" :disabled="si === stages.length - 1" @click="moveStage(si, 1)" />
                <el-button type="text" size="mini" icon="el-icon-plus" @click="addLesson(si)">小节</el-button>
                <el-button type="text" size="mini" icon="el-icon-delete" style="color:#d9534f;" @click="removeStage(si)" />
              </div>
            </div>
            <div class="lp-stage-inputs">
              <el-input v-model="stage.id" size="mini" placeholder="阶段 ID (如 cpp)" style="width: 42%;" />
              <el-input v-model="stage.title" size="mini" placeholder="阶段标题" style="width: 56%;" />
            </div>
            <div
              v-for="(lesson, li) in stage.lessons"
              :key="li"
              class="lp-lesson-item"
              :class="{ active: selectedStage === si && selectedLesson === li }"
              @click="selectLesson(si, li)"
            >
              <span>{{ li + 1 }}. {{ lesson.title || '未命名小节' }}</span>
              <span class="lp-lesson-ops" @click.stop>
                <el-button type="text" size="mini" icon="el-icon-top" :disabled="li === 0" @click="moveLesson(si, li, -1)" />
                <el-button type="text" size="mini" icon="el-icon-bottom" :disabled="li === stage.lessons.length - 1" @click="moveLesson(si, li, 1)" />
                <el-button type="text" size="mini" icon="el-icon-delete" style="color:#d9534f;" @click="removeLesson(si, li)" />
              </span>
            </div>
          </div>
        </el-col>

        <el-col :md="15" :xs="24">
          <div v-if="currentLesson" class="lp-editor">
            <el-form label-position="top" size="small">
              <el-row :gutter="12">
                <el-col :md="10" :xs="24">
                  <el-form-item label="小节 ID（小写字母/数字/连字符）" required>
                    <el-input v-model="currentLesson.id" placeholder="如 cpp-stl-vector" />
                  </el-form-item>
                </el-col>
                <el-col :md="14" :xs="24">
                  <el-form-item label="小节标题" required>
                    <el-input v-model="currentLesson.title" placeholder="例如：STL 容器与迭代器" />
                  </el-form-item>
                </el-col>
              </el-row>
              <el-form-item label="学习目标">
                <el-input v-model="currentLesson.goal" placeholder="一句话说明本节掌握目标" />
              </el-form-item>
              <el-form-item label="讲义内容（Markdown，每行自动保存）" required>
                <el-input
                  v-model="notesText"
                  type="textarea"
                  :rows="10"
                  placeholder="输入学习讲义内容，支持 Markdown 语法"
                />
              </el-form-item>
              <el-form-item label="关联练习题号（英文逗号分隔，最多 3 道公开题）">
                <el-input v-model="problemsInput" placeholder="如 1, 1001, CF-1A" @blur="commitProblems" />
              </el-form-item>
              <el-form-item label="关联知识库资料（可选）">
                <div v-for="(mat, mi) in currentLesson.materials" :key="mi" class="lp-mat-row">
                  <el-input v-model="mat.documentId" size="mini" placeholder="32 位资料 ID" style="width: 44%;" />
                  <el-input-number v-model="mat.page" size="mini" :min="1" placeholder="页码" style="width: 110px;" />
                  <el-input v-model="mat.heading" size="mini" placeholder="章节提示" style="flex: 1;" />
                  <el-button type="text" size="mini" icon="el-icon-delete" style="color:#d9534f;" @click="currentLesson.materials.splice(mi, 1)" />
                </div>
                <el-button size="mini" plain icon="el-icon-plus" @click="addMaterial">添加资料引用</el-button>
              </el-form-item>
            </el-form>
          </div>
          <el-empty v-else description="请在左侧选择一个小节进行编辑" />
        </el-col>
      </el-row>
    </el-card>
  </div>
</template>

<script>
import api from '@/common/api';
import myMessage from '@/common/message';
import { errorMessage, responseData } from '@/common/objective';

export default {
  name: 'LearningPathAdmin',
  data() {
    return {
      loading: false,
      saving: false,
      stages: [],
      updatedBy: '',
      gmtModified: null,
      selectedStage: 0,
      selectedLesson: 0,
      problemsInput: '',
    };
  },
  watch: {
    currentLesson: {
      immediate: true,
      handler(lesson) {
        this.problemsInput = lesson && Array.isArray(lesson.problems) ? lesson.problems.join(', ') : '';
      },
    },
  },
  computed: {
    currentLesson() {
      const stage = this.stages[this.selectedStage];
      if (!stage || !stage.lessons) return null;
      return stage.lessons[this.selectedLesson] || null;
    },
    notesText: {
      get() {
        return this.currentLesson && Array.isArray(this.currentLesson.notes)
          ? this.currentLesson.notes.join('\n')
          : '';
      },
      set(val) {
        if (!this.currentLesson) return;
        this.$set(this.currentLesson, 'notes', String(val || '').split(/\r?\n/));
      },
    },
  },
  mounted() {
    this.load();
  },
  methods: {
    async load() {
      this.loading = true;
      try {
        const data = responseData(await api.adminGetLearningPath());
        this.stages = (data.stages || []).map(s => ({
          id: s.id || '',
          title: s.title || '',
          lessons: (s.lessons || []).map(l => ({
            id: l.id || '',
            title: l.title || '',
            goal: l.goal || '',
            notes: Array.isArray(l.notes) ? [...l.notes] : [],
            problems: Array.isArray(l.problems) ? [...l.problems] : [],
            materials: Array.isArray(l.materials) ? l.materials.map(m => ({ ...m })) : [],
          })),
        }));
        this.updatedBy = data.updatedBy || '';
        this.gmtModified = data.gmtModified || null;
        this.selectedStage = 0;
        this.selectedLesson = 0;
      } catch (e) {
        myMessage.error(errorMessage(e));
      } finally {
        this.loading = false;
      }
    },
    commitProblems() {
      if (!this.currentLesson) return;
      const list = String(this.problemsInput || '').split(/[,，\s]+/).map(s => s.trim()).filter(Boolean).slice(0, 3);
      this.$set(this.currentLesson, 'problems', list);
      this.problemsInput = list.join(', ');
    },
    async save() {
      this.commitProblems();
      this.saving = true;
      try {
        const data = responseData(await api.adminSaveLearningPath({ stages: this.stages }));
        this.updatedBy = data.updatedBy || '';
        this.gmtModified = data.gmtModified || null;
        myMessage.success('学习路线已保存并立即生效');
      } catch (e) {
        myMessage.error(errorMessage(e));
      } finally {
        this.saving = false;
      }
    },
    selectLesson(si, li) {
      this.selectedStage = si;
      this.selectedLesson = li;
    },
    addStage() {
      const idx = this.stages.length + 1;
      this.stages.push({
        id: 'stage-' + idx,
        title: '新学习阶段 ' + idx,
        lessons: [{
          id: 'lesson-' + idx + '-1',
          title: '第 1 节',
          goal: '',
          notes: ['请编写本节讲义内容。'],
          problems: [],
          materials: [],
        }],
      });
      this.selectedStage = this.stages.length - 1;
      this.selectedLesson = 0;
    },
    removeStage(si) {
      if (this.stages.length <= 1) {
        myMessage.warning('至少保留一个阶段');
        return;
      }
      this.stages.splice(si, 1);
      this.selectedStage = Math.max(0, Math.min(this.selectedStage, this.stages.length - 1));
      this.selectedLesson = 0;
    },
    moveStage(si, delta) {
      const next = si + delta;
      if (next < 0 || next >= this.stages.length) return;
      const item = this.stages.splice(si, 1)[0];
      this.stages.splice(next, 0, item);
      this.selectedStage = next;
    },
    addLesson(si) {
      const stage = this.stages[si];
      const idx = stage.lessons.length + 1;
      stage.lessons.push({
        id: (stage.id || 'stage') + '-lesson-' + idx,
        title: '新小节 ' + idx,
        goal: '',
        notes: ['请编写本节讲义内容。'],
        problems: [],
        materials: [],
      });
      this.selectedStage = si;
      this.selectedLesson = stage.lessons.length - 1;
    },
    removeLesson(si, li) {
      const stage = this.stages[si];
      if (stage.lessons.length <= 1) {
        myMessage.warning('每个阶段至少保留一个小节');
        return;
      }
      stage.lessons.splice(li, 1);
      if (this.selectedStage === si) {
        this.selectedLesson = Math.max(0, Math.min(this.selectedLesson, stage.lessons.length - 1));
      }
    },
    moveLesson(si, li, delta) {
      const lessons = this.stages[si].lessons;
      const next = li + delta;
      if (next < 0 || next >= lessons.length) return;
      const item = lessons.splice(li, 1)[0];
      lessons.splice(next, 0, item);
      if (this.selectedStage === si) this.selectedLesson = next;
    },
    addMaterial() {
      if (!this.currentLesson) return;
      this.currentLesson.materials.push({ documentId: '', page: 1, heading: '' });
    },
  },
};
</script>

<style scoped>
.lp-header { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px; }
.lp-meta { margin-left: 12px; font-size: 12px; color: var(--muted, #657c88); }
.lp-actions { display: flex; gap: 8px; }
.lp-tree-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.lp-stage-box { border: 1px solid var(--line, #d8e5eb); border-radius: 10px; padding: 10px; margin-bottom: 10px; background: var(--soft, #f4f8fa); }
.lp-stage-bar { display: flex; align-items: center; justify-content: space-between; margin-bottom: 6px; }
.lp-stage-name { font-weight: 600; font-size: 13px; }
.lp-stage-inputs { display: flex; gap: 6px; margin-bottom: 8px; }
.lp-lesson-item { display: flex; align-items: center; justify-content: space-between; padding: 6px 10px; border-radius: 7px; cursor: pointer; font-size: 13px; margin-top: 4px; background: var(--surface, #fff); border: 1px solid transparent; }
.lp-lesson-item.active { border-color: var(--primary, #217c9e); color: var(--primary, #217c9e); font-weight: 600; }
.lp-editor { border: 1px solid var(--line, #d8e5eb); border-radius: 10px; padding: 14px; background: var(--surface, #fff); }
.lp-mat-row { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; }
</style>
