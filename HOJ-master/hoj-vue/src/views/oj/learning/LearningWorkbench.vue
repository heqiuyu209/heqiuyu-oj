<template>
  <section class="learning-workbench">
    <header class="workbench-header">
      <div>
        <h1>学习工作台</h1>
        <p>集中管理续学进度、每日待办、能力画像、学习卡点与薄弱点训练推荐。</p>
      </div>
      <nav class="workbench-links" aria-label="学习快捷入口">
        <router-link to="/compare" class="workbench-link">
          <i class="el-icon-s-data" aria-hidden="true" /> 多人训练对比
        </router-link>
        <router-link :to="{ path: '/objective', query: { listTab: 'history' } }" class="workbench-link">
          <i class="el-icon-circle-check" aria-hidden="true" /> 客观题错题复习
        </router-link>
      </nav>
    </header>

    <div class="workbench-top-grid">
      <div class="workbench-resume-col">
        <StudyResumeCard standalone />
        <el-card shadow="never" class="workbench-card workbench-claims-card">
          <div slot="header" class="workbench-card-head">
            <span><i class="el-icon-warning-outline" aria-hidden="true" /> 学习卡点</span>
          </div>
          <LearningClaimList active />
        </el-card>
      </div>
      <el-card shadow="never" class="workbench-card workbench-todo-col">
        <div slot="header" class="workbench-card-head">
          <span><i class="el-icon-finished" aria-hidden="true" /> 今日待办与补题清单</span>
        </div>
        <LearningTodoList
          v-if="uid"
          :uid="uid"
          :storage-key="todoStorageKey"
          :legacy-plan-key="todoLegacyKey"
          active
        />
      </el-card>
    </div>

    <el-card v-if="uid" shadow="never" class="workbench-card workbench-tabs-card">
      <el-tabs v-model="activeInsightTab" class="workbench-tabs">
        <el-tab-pane label="薄弱点推荐" name="recommendations" lazy>
          <LearningRecommendations :uid="uid" />
        </el-tab-pane>
        <el-tab-pane label="技能树" name="skillTree" lazy>
          <SkillTreeCanvas :uid="uid" />
        </el-tab-pane>
        <el-tab-pane label="复盘时间线" name="timeline" lazy>
          <ReviewNoteTimeline />
        </el-tab-pane>
        <el-tab-pane label="TRD 模板库" name="trd" lazy>
          <AlgorithmTrdWorkspace />
        </el-tab-pane>
        <el-tab-pane label="能力画像" name="ability" lazy>
          <AbilityProfile :uid="uid" />
        </el-tab-pane>
        <el-tab-pane label="题目依据" name="history" lazy>
          <LearningProblemHistory :uid="uid" />
        </el-tab-pane>
        <el-tab-pane label="我的关注" name="following" lazy>
          <FollowingHub />
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </section>
</template>

<script>
import { draftKey } from '@/common/learning';
import StudyResumeCard from '@/components/oj/learning/StudyResumeCard';
import LearningTodoList from '@/components/oj/learning/LearningTodoList';
import LearningClaimList from '@/components/oj/learning/LearningClaimList';
import AbilityProfile from '@/components/oj/learning/AbilityProfile';
import LearningRecommendations from '@/components/oj/learning/LearningRecommendations';
import SkillTreeCanvas from '@/components/oj/learning/SkillTreeCanvas';
import ReviewNoteTimeline from '@/components/oj/learning/ReviewNoteTimeline';
import AlgorithmTrdWorkspace from '@/components/oj/learning/AlgorithmTrdWorkspace';
import LearningProblemHistory from '@/components/oj/learning/LearningProblemHistory';
import FollowingHub from '@/components/oj/learning/FollowingHub';

export default {
  name: 'LearningWorkbench',
  components: {
    StudyResumeCard,
    LearningTodoList,
    LearningClaimList,
    AbilityProfile,
    LearningRecommendations,
    SkillTreeCanvas,
    ReviewNoteTimeline,
    AlgorithmTrdWorkspace,
    LearningProblemHistory,
    FollowingHub,
  },
  data() {
    return {
      activeInsightTab: 'recommendations',
    };
  },
  computed: {
    uid() {
      return (this.$store.getters.userInfo && this.$store.getters.userInfo.uid) || '';
    },
    todoStorageKey() {
      return 'todos:' + draftKey(this.uid, {});
    },
    todoLegacyKey() {
      return 'notes:' + draftKey(this.uid, {});
    },
  },
};
</script>

<style scoped>
.learning-workbench {
  max-width: 1240px;
  margin: 0 auto;
  padding: 16px 20px 40px;
}
.workbench-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 16px;
  margin-bottom: 20px;
}
.workbench-header h1 {
  margin: 0 0 6px;
  font-size: 24px;
  color: var(--text, #303133);
}
.workbench-header p {
  margin: 0;
  color: var(--muted, #606266);
  font-size: 14px;
}
.workbench-links {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.workbench-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 14px;
  border: 1px solid var(--line, #dcdfe6);
  border-radius: 999px;
  background: var(--surface, #fff);
  color: var(--text, #303133);
  font-size: 13px;
  text-decoration: none;
  transition: border-color 0.2s, color 0.2s;
}
.workbench-link:hover {
  border-color: var(--accent, #409eff);
  color: var(--accent, #409eff);
}
.workbench-top-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.15fr);
  gap: 18px;
  align-items: start;
}
.workbench-resume-col {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}
.workbench-todo-col {
  min-width: 0;
}
.workbench-card {
  border-radius: 14px;
}
.workbench-card-head {
  font-weight: 600;
  font-size: 15px;
  display: flex;
  align-items: center;
  gap: 6px;
}
.workbench-tabs-card {
  margin-top: 18px;
}
@media (max-width: 960px) {
  .learning-workbench {
    padding: 12px 12px 32px;
  }
  .workbench-top-grid {
    grid-template-columns: 1fr;
  }
}
</style>
