<template>
  <div class="lp-admin" v-loading="loading">
    <el-card>
      <el-tabs v-model="activeTab">
        <el-tab-pane label="学习路线管理" name="path">
      <div class="lp-header" style="margin-bottom: 12px;">
        <div>
          <span class="panel-title">{{ $t('m.LP_Title') }}</span>
          <span v-if="updatedBy" class="lp-meta">{{ $t('m.LP_Last_Modified', { user: updatedBy, time: $options.filters.localtime(gmtModified) }) }}</span>
        </div>
        <div class="lp-actions">
          <el-button size="small" @click="load">{{ $t('m.LP_Reload') }}</el-button>
          <el-button type="primary" size="small" :loading="saving" @click="save">{{ $t('m.LP_Save_Publish') }}</el-button>
        </div>
      </div>

      <el-alert
        type="info"
        :closable="false"
        style="margin-bottom: 14px;"
        :title="$t('m.LP_Alert_Tip')"
      />

      <el-row :gutter="18">
        <el-col :md="9" :xs="24">
          <div class="lp-tree-head">
            <strong>{{ $t('m.LP_Stages_Title') }}</strong>
            <el-button type="primary" size="mini" plain icon="el-icon-plus" @click="addStage">{{ $t('m.LP_Add_Stage') }}</el-button>
          </div>
          <div v-for="(stage, si) in stages" :key="si" class="lp-stage-box">
            <div class="lp-stage-bar">
              <span class="lp-stage-name">{{ stage.title || $t('m.LP_Unnamed_Stage') }} <small>({{ stage.id }})</small></span>
              <div class="lp-stage-ops">
                <el-button type="text" size="mini" icon="el-icon-top" :disabled="si === 0" @click="moveStage(si, -1)" />
                <el-button type="text" size="mini" icon="el-icon-bottom" :disabled="si === stages.length - 1" @click="moveStage(si, 1)" />
                <el-button type="text" size="mini" icon="el-icon-plus" @click="addLesson(si)">{{ $t('m.LP_Add_Lesson') }}</el-button>
                <el-button type="text" size="mini" icon="el-icon-delete" style="color:#d9534f;" @click="removeStage(si)" />
              </div>
            </div>
            <div class="lp-stage-inputs">
              <el-input v-model="stage.id" size="mini" :placeholder="$t('m.LP_Stage_Id_PH')" style="width: 42%;" />
              <el-input v-model="stage.title" size="mini" :placeholder="$t('m.LP_Stage_Title_PH')" style="width: 56%;" />
            </div>
            <div
              v-for="(lesson, li) in stage.lessons"
              :key="li"
              class="lp-lesson-item"
              :class="{ active: selectedStage === si && selectedLesson === li }"
              @click="selectLesson(si, li)"
            >
              <span>{{ li + 1 }}. {{ lesson.title || $t('m.LP_Unnamed_Lesson') }}</span>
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
                  <el-form-item :label="$t('m.LP_Lesson_Id_Label')" required>
                    <el-input v-model="currentLesson.id" :placeholder="$t('m.LP_Lesson_Id_PH')" />
                  </el-form-item>
                </el-col>
                <el-col :md="14" :xs="24">
                  <el-form-item :label="$t('m.LP_Lesson_Title_Label')" required>
                    <el-input v-model="currentLesson.title" :placeholder="$t('m.LP_Lesson_Title_PH')" />
                  </el-form-item>
                </el-col>
              </el-row>
              <el-form-item :label="$t('m.LP_Goal_Label')">
                <el-input v-model="currentLesson.goal" :placeholder="$t('m.LP_Goal_PH')" />
              </el-form-item>
              <el-form-item :label="$t('m.LP_Notes_Label')" required>
                <el-input
                  v-model="notesText"
                  type="textarea"
                  :rows="10"
                  :placeholder="$t('m.LP_Notes_PH')"
                />
              </el-form-item>
              <el-form-item :label="$t('m.LP_Problems_Label')">
                <el-input v-model="problemsInput" :placeholder="$t('m.LP_Problems_PH')" @blur="commitProblems" />
              </el-form-item>
              <el-form-item :label="$t('m.LP_Materials_Label')">
                <div v-for="(mat, mi) in currentLesson.materials" :key="mi" class="lp-mat-row">
                  <el-input v-model="mat.documentId" size="mini" :placeholder="$t('m.LP_Material_Id_PH')" style="width: 44%;" />
                  <el-input-number v-model="mat.page" size="mini" :min="1" :placeholder="$t('m.LP_Material_Page_PH')" style="width: 110px;" />
                  <el-input v-model="mat.heading" size="mini" :placeholder="$t('m.LP_Material_Heading_PH')" style="flex: 1;" />
                  <el-button type="text" size="mini" icon="el-icon-delete" style="color:#d9534f;" @click="currentLesson.materials.splice(mi, 1)" />
                </div>
                <el-button size="mini" plain icon="el-icon-plus" @click="addMaterial">{{ $t('m.LP_Add_Material') }}</el-button>
              </el-form-item>
            </el-form>
          </div>
          <el-empty v-else :description="$t('m.LP_Empty_Editor')" />
        </el-col>
      </el-row>
        </el-tab-pane>
        <el-tab-pane label="技能树配置" name="skillTree">
          <div class="lp-header" style="margin-bottom: 12px;">
            <div>
              <span class="panel-title">算法技能树配置（JSON 数据驱动）</span>
              <span v-if="skillTreeMeta.isCustom && skillTreeMeta.updatedBy" class="lp-meta">
                自定义版本 · {{ skillTreeMeta.updatedBy }}
              </span>
              <span v-else class="lp-meta">当前使用系统默认 8 领域 94 节点配置</span>
            </div>
            <div class="lp-actions">
              <el-button size="small" @click="loadSkillTreeConfig">重新加载</el-button>
              <el-button type="danger" plain size="small" :loading="skillTreeSaving" @click="resetSkillTreeConfig">恢复默认</el-button>
              <el-button type="primary" size="small" :loading="skillTreeSaving" @click="saveSkillTreeConfig">保存并校验</el-button>
            </div>
          </div>
          <el-alert
            type="info"
            :closable="false"
            style="margin-bottom: 12px;"
            title="支持自由增删 domains（领域）、nodes（节点）、prerequisites（前置依赖，保存时自动执行环检测）、layer 层级与 targetSolved 目标题数。"
          />
          <el-input v-model="skillTreeDraft" type="textarea" :rows="18" class="st-config-textarea" />
          <p v-if="skillTreeError" class="st-config-error">{{ skillTreeError }}</p>
        </el-tab-pane>
      </el-tabs>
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
      activeTab: 'path',
      loading: false,
      saving: false,
      stages: [],
      updatedBy: '',
      gmtModified: null,
      selectedStage: 0,
      selectedLesson: 0,
      problemsInput: '',
      skillTreeDraft: '',
      skillTreeError: '',
      skillTreeSaving: false,
      skillTreeMeta: { isCustom: false, updatedBy: '', version: '' },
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
    this.loadSkillTreeConfig();
  },
  methods: {
    async loadSkillTreeConfig() {
      this.skillTreeError = '';
      try {
        const data = responseData(await api.skillTreeConfig());
        this.skillTreeMeta = {
          isCustom: !!data.isCustom,
          updatedBy: data.updatedBy || '',
          version: data.version || '',
        };
        this.skillTreeDraft = JSON.stringify({
          version: data.version,
          domains: data.domains,
          nodes: data.nodes,
        }, null, 2);
      } catch (e) {
        this.skillTreeError = errorMessage(e);
      }
    },
    async saveSkillTreeConfig() {
      this.skillTreeError = '';
      let parsed;
      try {
        parsed = JSON.parse(this.skillTreeDraft);
      } catch (e) {
        this.skillTreeError = 'JSON 格式错误：' + e.message;
        return;
      }
      this.skillTreeSaving = true;
      try {
        await api.saveSkillTreeConfig(parsed);
        myMessage.success('技能树配置已保存并生效');
        await this.loadSkillTreeConfig();
      } catch (e) {
        this.skillTreeError = errorMessage(e);
      } finally {
        this.skillTreeSaving = false;
      }
    },
    async resetSkillTreeConfig() {
      this.skillTreeSaving = true;
      this.skillTreeError = '';
      try {
        await api.resetSkillTreeConfig();
        myMessage.success('已恢复默认技能树配置');
        await this.loadSkillTreeConfig();
      } catch (e) {
        this.skillTreeError = errorMessage(e);
      } finally {
        this.skillTreeSaving = false;
      }
    },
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
        myMessage.success(this.$t('m.LP_Save_Success'));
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
        myMessage.warning(this.$t('m.LP_Min_One_Stage'));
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
        myMessage.warning(this.$t('m.LP_Min_One_Lesson'));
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
.st-config-textarea >>> textarea { font-family: Consolas, Monaco, monospace; font-size: 12px; }
.st-config-error { margin: 8px 0 0; color: #dc2626; font-size: 12px; }
</style>
