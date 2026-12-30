<template>
  <section class="admin-data-screen" v-loading="loading">
    <header class="screen-header">
      <div class="header-copy">
        <h1>{{ $t('m.Data_Screen') }}</h1>
        <p>{{ $t('m.DS_Subtitle') }}</p>
      </div>
      <div class="header-actions">
        <span class="refresh-chip" v-if="viewMode === 'single'">
          <i class="el-icon-refresh dot" aria-hidden="true" />
          {{ $t('m.DS_Auto_Refresh', { s: countdown }) }}
        </span>
        <span v-if="now" class="clock">{{ now }}</span>
        <el-button size="mini" type="primary" plain icon="el-icon-chat-dot-round" @click="scrollToAiPanel">{{ $t('m.DS_Ai_Scroll_Btn') }}</el-button>
        <el-button size="mini" plain icon="el-icon-refresh" :loading="refreshing" @click="refreshActiveView">{{ $t('m.DS_Refresh_Now') }}</el-button>
      </div>
    </header>

    <div class="filter-bar">
      <div class="filter-group">
        <span class="filter-label">{{ $t('m.DS_Mode_Label') }}</span>
        <el-radio-group v-model="viewMode" size="mini" @change="onModeChange">
          <el-radio-button label="single">{{ $t('m.DS_Mode_Single') }}</el-radio-button>
          <el-radio-button label="compare">{{ $t('m.DS_Mode_Compare') }}</el-radio-button>
        </el-radio-group>
      </div>
      <div class="filter-group">
        <span class="filter-label">{{ $t('m.DS_Range_Label') }}</span>
        <el-radio-group v-model="days" size="mini" @change="onFilterChange">
          <el-radio-button :label="7">{{ $t('m.DS_Days_7') }}</el-radio-button>
          <el-radio-button :label="30">{{ $t('m.DS_Days_30') }}</el-radio-button>
          <el-radio-button :label="90">{{ $t('m.DS_Days_90') }}</el-radio-button>
        </el-radio-group>
      </div>
      <div class="filter-group" v-if="viewMode === 'single'">
        <span class="filter-label">{{ $t('m.DS_Grade_Label') }}</span>
        <el-select v-model="selectedGrade" size="mini" clearable :placeholder="$t('m.DS_All_Grades')" class="grade-select" @change="fetchData">
          <el-option v-for="g in availableGrades" :key="g" :label="$t('m.DS_Grade_Suffix', { g })" :value="g" />
        </el-select>
      </div>
      <div class="filter-group" v-else>
        <span class="filter-label">{{ $t('m.DS_Compare_Grades_Label') }}</span>
        <el-select
          v-model="compareGrades"
          size="mini"
          multiple
          :multiple-limit="4"
          collapse-tags
          :placeholder="$t('m.DS_Compare_Grades_PH')"
          class="grade-multi-select"
        >
          <el-option v-for="g in availableGrades" :key="'m-' + g" :label="$t('m.DS_Grade_Suffix', { g })" :value="g" />
        </el-select>
        <el-checkbox v-model="includeSiteAvg">{{ $t('m.DS_Include_Site_Avg') }}</el-checkbox>
        <el-button size="mini" type="primary" :loading="compareLoading" :disabled="!canCompare" @click="fetchCompare">{{ $t('m.DS_Start_Compare') }}</el-button>
      </div>
    </div>

    <template v-if="viewMode === 'compare'">
      <el-alert v-if="compareError" :title="compareError" type="warning" :closable="false" show-icon />
      <div v-else-if="!availableGrades.length" class="chart-empty panel">
        <i class="el-icon-data-analysis" aria-hidden="true" />
        <p>{{ $t('m.DS_No_Grade_Data') }}</p>
        <span>{{ $t('m.DS_No_Grade_Hint') }}</span>
      </div>
      <template v-else-if="compareCohorts.length">
        <div class="compare-kpi-grid" :style="{ gridTemplateColumns: 'repeat(' + Math.min(compareCohorts.length, 3) + ', minmax(0, 1fr))' }">
          <el-card shadow="never" class="panel" v-for="(cohort, idx) in compareCohorts" :key="cohort.label">
            <h3 class="panel-title">
              <span class="cohort-dot" :style="{ background: cohortColor(idx, cohort.isSiteAvg) }" />
              {{ cohort.label }} · {{ $t('m.DS_Cohort_Days', { d: compareResult.days }) }}
              <span class="title-badge">{{ $t('m.DS_Users_Unit', { n: fmt(cohort.totalUsers) }) }}</span>
            </h3>
            <div class="compare-metrics">
              <div class="compare-metric"><span>{{ $t('m.DS_Active_Rate') }}</span><strong class="tone-primary">{{ cohort.activeRate }}%</strong></div>
              <div class="compare-metric"><span>{{ $t('m.DS_Avg_Ac') }}</span><strong class="tone-success">{{ cohort.avgAcPerUser }}</strong></div>
              <div class="compare-metric"><span>{{ $t('m.DS_Median_P75') }}</span><strong>{{ cohort.medianAc }} / {{ cohort.p75Ac }}</strong></div>
              <div class="compare-metric"><span>{{ $t('m.DS_Active_Avg_Ac') }}</span><strong class="tone-success">{{ cohort.avgAcPerActive }}</strong></div>
              <div class="compare-metric"><span>{{ $t('m.DS_Active_Users') }}</span><strong>{{ fmt(cohort.activeUsers) }}</strong></div>
              <div class="compare-metric"><span>{{ $t('m.DS_Ac_Rate') }}</span><strong>{{ cohort.acRate }}%</strong></div>
            </div>
          </el-card>
        </div>

        <el-card shadow="never" class="panel">
          <div class="panel-title-row">
            <h3 class="panel-title"><span class="title-accent" />{{ $t('m.DS_Trend_Compare') }}</h3>
            <el-radio-group v-model="compareMetric" size="mini">
              <el-radio-button label="avgAc">{{ $t('m.DS_Metric_Avg_Ac') }}</el-radio-button>
              <el-radio-button label="activeRate">{{ $t('m.DS_Metric_Active_Rate') }}</el-radio-button>
              <el-radio-button label="cumAvgAc">{{ $t('m.DS_Metric_Cum_Ac') }}</el-radio-button>
            </el-radio-group>
          </div>
          <ECharts :options="compareTrendOptions" :autoresize="true" class="chart" />
        </el-card>

        <div class="screen-grid">
          <el-card shadow="never" class="panel">
            <h3 class="panel-title"><span class="title-accent" />{{ $t('m.DS_Tier_Dist') }}</h3>
            <ECharts :options="compareTierOptions" :autoresize="true" class="chart chart-problem" />
          </el-card>
          <el-card shadow="never" class="panel">
            <h3 class="panel-title"><span class="title-accent" />{{ $t('m.DS_Direction_Radar') }}</h3>
            <ECharts :options="compareRadarOptions" :autoresize="true" class="chart chart-problem" />
          </el-card>
        </div>

        <div class="screen-grid" v-if="gradeCohorts.length">
          <el-card shadow="never" class="panel">
            <h3 class="panel-title"><span class="title-accent" />{{ $t('m.DS_Rising_Stars') }}</h3>
            <div class="insight-groups">
              <div v-for="cohort in gradeCohorts" :key="'star-' + cohort.grade" class="insight-block">
                <div class="insight-grade">{{ cohort.label }}</div>
                <p v-if="!cohort.risingStars || !cohort.risingStars.length" class="insight-empty">{{ $t('m.DS_No_Rising') }}</p>
                <div v-else v-for="u in cohort.risingStars" :key="u.uid" class="insight-row">
                  <a class="insight-user" @click="goUserHome(u.uid)">{{ u.nickname || u.username }}</a>
                  <span class="insight-stat tone-success">+{{ $t('m.DS_Solved_Unit', { n: u.recent7dAc }) }}</span>
                  <span class="insight-sub">{{ $t('m.DS_Total_Short', { n: u.totalAc }) }}</span>
                  <el-button size="mini" type="text" :disabled="followedSet[u.uid]" @click="quickFollow(u.uid)">
                    {{ followedSet[u.uid] ? $t('m.DS_Followed') : $t('m.DS_Follow_Btn') }}
                  </el-button>
                </div>
              </div>
            </div>
          </el-card>

          <el-card shadow="never" class="panel">
            <h3 class="panel-title"><span class="title-accent" />{{ $t('m.DS_At_Risk') }}</h3>
            <div class="insight-groups">
              <div v-for="cohort in gradeCohorts" :key="'risk-' + cohort.grade" class="insight-block">
                <div class="insight-grade">{{ cohort.label }}</div>
                <p v-if="!cohort.atRiskUsers || !cohort.atRiskUsers.length" class="insight-empty">{{ $t('m.DS_No_At_Risk') }}</p>
                <div v-else v-for="u in cohort.atRiskUsers" :key="u.uid" class="insight-row">
                  <a class="insight-user" @click="goUserHome(u.uid)">{{ u.nickname || u.username }}</a>
                  <span class="insight-stat tone-warn">{{ $t('m.DS_Inactive_Days', { d: u.inactiveDays }) }}</span>
                  <span class="insight-sub">{{ $t('m.DS_Hist_Solved', { n: u.totalAc }) }}</span>
                  <el-button size="mini" type="text" :disabled="followedSet[u.uid]" @click="quickFollow(u.uid)">
                    {{ followedSet[u.uid] ? $t('m.DS_Followed') : $t('m.DS_Follow_Btn') }}
                  </el-button>
                </div>
              </div>
            </div>
          </el-card>
        </div>
      </template>
    </template>

    <template v-else>
    <div class="stat-grid">
      <div class="stat-card" v-for="card in statCards" :key="card.label">
        <span class="stat-label">{{ card.label }}</span>
        <strong class="stat-value" :class="'tone-' + card.tone">{{ card.value }}</strong>
      </div>
    </div>

    <el-card v-if="canViewOps" shadow="never" class="panel ops-panel">
      <div class="panel-title-row">
        <h3 class="panel-title">
          <span class="title-accent" />
          {{ $t('m.DS_Ops_Title', { d: days }) }}
        </h3>
        <div class="ops-actions">
          <el-button
            v-if="opsByScene.length"
            size="mini"
            plain
            :icon="opsSceneExpanded ? 'el-icon-arrow-up' : 'el-icon-arrow-down'"
            @click="opsSceneExpanded = !opsSceneExpanded"
          >
            {{ opsSceneExpanded ? $t('m.DS_Ops_Scene_Hide') : $t('m.DS_Ops_Scene_Show', { n: opsByScene.length }) }}
          </el-button>
          <el-button size="mini" plain icon="el-icon-refresh" :loading="opsLoading" @click="fetchOpsMetrics(true)">
            {{ $t('m.DS_Ops_Refresh') }}
          </el-button>
        </div>
      </div>
      <p v-if="opsError && !opsMetrics" class="insight-empty">{{ $t('m.DS_Ops_Error') }}</p>
      <template v-else>
        <div class="ops-grid">
          <div class="ops-card" v-for="card in opsCards" :key="card.key">
            <span class="ops-label">{{ card.label }}</span>
            <strong class="ops-value" :class="'tone-' + card.tone">{{ card.value }}</strong>
            <span class="ops-sub">{{ card.sub }}</span>
          </div>
        </div>
        <div v-if="opsSceneExpanded && opsByScene.length" class="ops-scene-wrap scroll-thin">
          <table class="ops-scene-table">
            <thead>
              <tr>
                <th>{{ $t('m.DS_Ops_Scene_Col_Scene') }}</th>
                <th>{{ $t('m.DS_Ops_Scene_Col_Calls') }}</th>
                <th>{{ $t('m.DS_Ops_Scene_Col_Fail') }}</th>
                <th>{{ $t('m.DS_Ops_Scene_Col_Latency') }}</th>
                <th>{{ $t('m.DS_Ops_Scene_Col_Tokens') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in opsByScene" :key="row.scene">
                <td class="ops-scene-name">{{ opsSceneLabel(row.scene) }}</td>
                <td class="ops-scene-num">{{ fmt(row.okCalls) }} / {{ fmt(row.totalCalls) }}</td>
                <td class="ops-scene-num" :class="{ 'tone-warn': row.failureRate >= 0.1 }">{{ (row.failureRate * 100).toFixed(1) }}%</td>
                <td class="ops-scene-num">{{ fmtMs(row.p50Ms) }} / {{ fmtMs(row.p95Ms) }}</td>
                <td class="ops-scene-num">{{ fmt(row.promptTokens) }} / {{ fmt(row.completionTokens) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </el-card>

    <div class="screen-grid">
      <el-card shadow="never" class="panel">
        <h3 class="panel-title">
          <span class="title-accent" />
          {{ $t('m.DS_Hourly_Title') }}
          <span class="title-badge" v-if="hourlyEmpty">{{ $t('m.DS_Hourly_Empty_Badge') }}</span>
        </h3>
        <div v-if="hourlyEmpty" class="chart-empty">
          <i class="el-icon-time" aria-hidden="true" />
          <p>{{ $t('m.DS_Hourly_Empty') }}</p>
          <span>{{ $t('m.DS_Hourly_Empty_Hint') }}</span>
        </div>
        <ECharts v-else :options="hourlyOptions" :autoresize="true" class="chart" />
      </el-card>

      <el-card shadow="never" class="panel">
        <h3 class="panel-title">
          <span class="title-accent" />
          {{ $t('m.DS_Daily_Title', { d: days }) }}
        </h3>
        <ECharts :options="dailyOptions" :autoresize="true" class="chart" />
      </el-card>

      <el-card shadow="never" class="panel">
        <h3 class="panel-title">
          <span class="title-accent" />
          {{ $t('m.DS_Problem_Rank', { n: problemRank.length }) }}
        </h3>
        <div v-if="!problemRank.length" class="chart-empty">
          <i class="el-icon-document" aria-hidden="true" />
          <p>{{ $t('m.DS_No_Problem_Submit') }}</p>
        </div>
        <ECharts v-else :options="problemOptions" :autoresize="true" class="chart chart-problem" />
      </el-card>

      <el-card shadow="never" class="panel">
        <h3 class="panel-title">
          <span class="title-accent" />
          {{ $t('m.DS_Champion_Rank') }}
        </h3>
        <div v-if="!groupRanks.length" class="chart-empty">
          <i class="el-icon-trophy" aria-hidden="true" />
          <p>{{ $t('m.DS_No_Groups') }}</p>
        </div>
        <template v-else>
          <div class="group-tabs scroll-thin">
            <button
              v-for="group in groupRanks"
              :key="group.groupCode"
              type="button"
              class="group-tab"
              :class="{ active: activeGroup === group.groupCode }"
              @click="activeGroup = group.groupCode"
            >
              {{ group.groupName }}
            </button>
          </div>
          <div class="group-champions-row" v-if="currentGroup">
            <div class="champion" v-for="user in currentGroup.top" :key="user.uid" :class="'champion-' + user.rank">
              <span class="champion-medal">{{ user.rank }}</span>
              <a class="champion-name link" @click="goUserHome(user.uid)">{{ user.nickname || user.username }}</a>
              <UserTitleBadge v-if="user.title" :title-text="user.title" :badge-type="user.badgeType" :badge-color="user.badgeColor" size="xs" />
              <span class="champion-solved">{{ $t('m.DS_Solved_Unit', { n: user.solved }) }}</span>
            </div>
          </div>
          <div class="group-members scroll-thin" v-if="currentGroup">
            <div class="member-row" v-for="m in currentGroup.members" :key="m.uid" @click="goUserHome(m.uid)">
              <span class="member-rank">{{ m.rank }}</span>
              <img class="avatar" :src="m.avatar" onerror="this.style.display='none'" alt="">
              <span class="member-name">{{ m.nickname || m.username }}<UserTitleBadge v-if="m.title" :title-text="m.title" :badge-type="m.badgeType" :badge-color="m.badgeColor" size="xs" /></span>
              <span class="member-username">{{ m.username }}</span>
              <span class="member-solved">{{ $t('m.DS_Solved_Unit', { n: m.solved }) }}</span>
            </div>
          </div>
        </template>
      </el-card>

      <el-card v-if="schoolComparison.length" shadow="never" class="panel">
        <h3 class="panel-title">
          <span class="title-accent" />
          双校周榜对比
        </h3>
        <div class="school-compare-grid">
          <div v-for="school in schoolComparison" :key="school.alias" class="school-compare-card">
            <div class="school-compare-head">
              <strong>{{ school.alias }}</strong>
              <small>{{ school.schoolName }}</small>
            </div>
            <div class="school-compare-metrics">
              <div><span>注册人数</span><strong>{{ school.totalUsers }}</strong></div>
              <div><span>近 7 天活跃</span><strong>{{ school.weeklyActiveUsers }}</strong></div>
              <div><span>近 7 天 AC</span><strong>{{ school.weeklyAcCount }}</strong></div>
              <div><span>方向榜首</span><strong>{{ school.championCount }}</strong></div>
            </div>
            <div v-if="school.tierCounts" class="school-tier-pills">
              <span v-for="tp in nonZeroTiers(school.tierCounts)" :key="tp.name" class="school-tier-pill">
                {{ tp.name }} {{ tp.count }}
              </span>
            </div>
          </div>
        </div>
      </el-card>

      <el-card v-if="learningEngagement" shadow="never" class="panel engagement-panel">
        <h3 class="panel-title">
          <span class="title-accent" />
          资料、模板库与学习路线活跃度（近 {{ days }} 天）
        </h3>
        <div class="engagement-kpi-grid">
          <div class="engagement-kpi">
            <span>资料阅读</span>
            <strong>{{ fmt(learningEngagementSummary.docViewCount) }} 次</strong>
            <small>{{ fmt(learningEngagementSummary.docViewUsers) }} 人 · 均读 {{ fmtReadDuration(learningEngagementSummary.avgReadSeconds) }}</small>
          </div>
          <div class="engagement-kpi">
            <span>PDF 原件下载</span>
            <strong>{{ fmt(learningEngagementSummary.docDownloadCount) }} 次</strong>
            <small>{{ fmt(learningEngagementSummary.docDownloadUsers) }} 人下载</small>
          </div>
          <div class="engagement-kpi">
            <span>TRD 模板复制</span>
            <strong>{{ fmt(learningEngagementSummary.trdCopyCount) }} 次</strong>
            <small>{{ fmt(learningEngagementSummary.trdCopyUsers) }} 人使用 · 共 {{ fmt(learningEngagementSummary.trdTotalSnippets) }} 条模板</small>
          </div>
          <div class="engagement-kpi">
            <span>学习路线进度</span>
            <strong>{{ fmt(learningEngagementSummary.pathCompletedLessons) }} 节</strong>
            <small>{{ fmt(learningEngagementSummary.pathActiveUsers) }} 人活跃</small>
          </div>
        </div>

        <el-tabs v-model="engagementTab" class="engagement-tabs">
          <el-tab-pane label="热门资料与 PDF" name="docs">
            <div v-if="!learningEngagement.topDocuments || !learningEngagement.topDocuments.length" class="chart-empty">
              <i class="el-icon-document" aria-hidden="true" />
              <p>近 {{ days }} 天暂无资料阅读或下载记录</p>
            </div>
            <div v-else class="scroll-wrap scroll-thin">
              <table class="rank-table">
                <thead>
                  <tr><th>资料标题</th><th>类型</th><th>阅读</th><th>下载</th><th>人数</th><th>均读时长</th></tr>
                </thead>
                <tbody>
                  <tr v-for="doc in learningEngagement.topDocuments" :key="doc.targetId">
                    <td>{{ doc.title }}</td>
                    <td class="muted">{{ doc.format || '-' }}</td>
                    <td class="ac-num">{{ doc.views }}</td>
                    <td class="muted">{{ doc.downloads }}</td>
                    <td class="muted">{{ doc.uniqueUsers }}</td>
                    <td class="muted">{{ fmtReadDuration(doc.avgDurationSec) }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </el-tab-pane>

          <el-tab-pane label="模板库使用" name="templates">
            <div v-if="!learningEngagement.topTemplates || !learningEngagement.topTemplates.length" class="chart-empty">
              <i class="el-icon-document-copy" aria-hidden="true" />
              <p>近 {{ days }} 天暂无模板复制记录</p>
            </div>
            <div v-else class="scroll-wrap scroll-thin">
              <table class="rank-table">
                <thead>
                  <tr><th>模板名称</th><th>复制/查看次数</th><th>使用人数</th></tr>
                </thead>
                <tbody>
                  <tr v-for="tpl in learningEngagement.topTemplates" :key="tpl.targetId">
                    <td>{{ tpl.title }}</td>
                    <td class="ac-num">{{ tpl.uses }}</td>
                    <td class="muted">{{ tpl.uniqueUsers }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </el-tab-pane>

          <el-tab-pane label="学习路线与活跃队员" name="learners">
            <div class="engagement-dual-grid">
              <div>
                <h4 class="engagement-sub-title">热门小节</h4>
                <p v-if="!learningEngagement.topLessons || !learningEngagement.topLessons.length" class="insight-empty">暂无学习路线进度记录</p>
                <table v-else class="rank-table">
                  <thead><tr><th>小节 ID</th><th>打开人数</th><th>完成人数</th></tr></thead>
                  <tbody>
                    <tr v-for="lesson in learningEngagement.topLessons" :key="lesson.lessonId">
                      <td>{{ lesson.lessonId }}</td>
                      <td class="muted">{{ lesson.openedUsers }}</td>
                      <td class="ac-num">{{ lesson.completedUsers }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <div>
                <h4 class="engagement-sub-title">活跃学习队员</h4>
                <p v-if="!learningEngagement.recentLearners || !learningEngagement.recentLearners.length" class="insight-empty">暂无活跃学习队员</p>
                <table v-else class="rank-table">
                  <thead><tr><th>队员</th><th>读资料</th><th>下载</th><th>用模板</th><th>完小节</th></tr></thead>
                  <tbody>
                    <tr v-for="learner in learningEngagement.recentLearners" :key="learner.uid" class="clickable" @click="goUserHome(learner.uid)">
                      <td>{{ learner.nickname || learner.username }}</td>
                      <td class="muted">{{ learner.docViews }}</td>
                      <td class="muted">{{ learner.downloads }}</td>
                      <td class="muted">{{ learner.trdUses }}</td>
                      <td class="ac-num">{{ learner.lessonsCompleted }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </div>
          </el-tab-pane>
        </el-tabs>
      </el-card>

      <el-card shadow="never" class="panel">
        <h3 class="panel-title">
          <span class="title-accent" />
          {{ $t('m.DS_Member_Rank', { n: userRank.length }) }}
        </h3>
        <div v-if="!userRank.length" class="chart-empty">
          <i class="el-icon-user" aria-hidden="true" />
          <p>{{ $t('m.DS_No_Member_Submit') }}</p>
        </div>
        <div v-else class="scroll-wrap scroll-thin">
          <table class="rank-table">
            <thead>
              <tr><th>#</th><th>{{ $t('m.DS_Col_Member') }}</th><th>AC</th><th>{{ $t('m.DS_Col_Submit') }}</th><th>{{ $t('m.DS_Ac_Rate') }}</th></tr>
            </thead>
            <tbody>
              <tr v-for="(item, idx) in userRank" :key="item.uid" class="clickable" @click="goUserHome(item.uid)">
                <td><span class="rank-medal" :class="'medal-' + (idx < 3 ? idx + 1 : 'other')">{{ idx + 1 }}</span></td>
                <td class="user-cell">
                  <img class="avatar" :src="item.avatar" onerror="this.style.display='none'" alt="">
                  <div class="user-names">
                    <span class="nickname">{{ item.nickname || item.username }}</span>
                    <span class="username">{{ item.username }}</span>
                  </div>
                </td>
                <td class="ac-num">{{ item.acCount }}</td>
                <td class="muted">{{ item.submitCount }}</td>
                <td class="muted">{{ item.acRate }}%</td>
              </tr>
            </tbody>
          </table>
        </div>
      </el-card>

      <el-card shadow="never" class="panel">
        <h3 class="panel-title">
          <span class="title-accent" />
          {{ $t('m.DS_Recent_Submissions') }}
        </h3>
        <div v-if="!recentSubmissions.length" class="chart-empty">
          <i class="el-icon-tickets" aria-hidden="true" />
          <p>{{ $t('m.DS_No_Recent') }}</p>
        </div>
        <div v-else class="scroll-wrap scroll-thin feed-wrap">
          <div class="scroll-inner" :class="{ scrolling: recentSubmissions.length > 8 }">
            <div class="submission-item" v-for="sub in recentSubmissions" :key="sub.submitId">
              <span class="sub-user">{{ sub.nickname || sub.username }}</span>
              <span class="sub-problem">{{ sub.displayPid }}</span>
              <span class="sub-status" :style="{ color: statusColor(sub.status) }">{{ statusName(sub.status) }}</span>
              <span class="sub-time">{{ sub.submitTime }}</span>
            </div>
          </div>
        </div>
      </el-card>
    </div>
    </template>

    <el-card shadow="never" class="panel" v-if="activeTopicBreakdown.length || activeWeakTopics.length">
      <div class="panel-title-row">
        <h3 class="panel-title">
          <span class="title-accent" />
          {{ $t('m.DS_Topic_Drill_Title') }}
          <span v-if="viewMode === 'compare' && activeDrillCohortLabel" class="title-badge">{{ activeDrillCohortLabel }}</span>
        </h3>
        <div v-if="viewMode === 'compare' && compareCohorts.length > 1" class="topic-cohort-switch">
          <el-radio-group v-model="topicDrillCohortIndex" size="mini">
            <el-radio-button v-for="(c, idx) in compareCohorts" :key="c.label" :label="idx">{{ c.label }}</el-radio-button>
          </el-radio-group>
        </div>
      </div>
      <div class="group-tabs scroll-thin">
        <button
          type="button"
          class="group-tab"
          :class="{ active: activeTopicTab === 'weak' }"
          @click="selectTopicTab('weak')"
        >
          {{ $t('m.DS_Topic_Weak_Tab', { n: activeWeakTopics.length }) }}
        </button>
        <button
          v-for="grp in activeTopicBreakdown"
          :key="'td-' + grp.groupCode"
          type="button"
          class="group-tab"
          :class="{ active: activeTopicTab === grp.groupCode }"
          @click="selectTopicTab(grp.groupCode)"
        >
          {{ grp.groupName }}
          <span v-if="grp.weakCount > 0" class="topic-weak-dot">{{ grp.weakCount }}</span>
        </button>
      </div>
      <div v-if="!displayedTopics.length" class="chart-empty">
        <i class="el-icon-reading" aria-hidden="true" />
        <p>{{ $t('m.DS_Topic_Empty') }}</p>
      </div>
      <div v-else class="scroll-wrap scroll-thin">
        <table class="rank-table topic-table">
          <thead>
            <tr>
              <th>{{ $t('m.DS_Topic_Col_Name') }}</th>
              <th>{{ $t('m.DS_Topic_Col_Available') }}</th>
              <th>{{ $t('m.DS_Topic_Col_Coverage') }}</th>
              <th>{{ $t('m.DS_Topic_Col_Avg') }}</th>
              <th>{{ $t('m.DS_Topic_Col_AcRate') }}</th>
              <th>{{ $t('m.DS_Topic_Col_Recent', { d: days }) }}</th>
              <th>{{ $t('m.DS_Topic_Col_Status') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="t in displayedTopics" :key="t.code">
              <td>
                <span class="topic-name">{{ t.name }}</span>
                <span v-if="activeTopicTab === 'weak'" class="topic-group-sub">{{ t.groupName }}</span>
              </td>
              <td class="muted">{{ t.availableProblems }}</td>
              <td>
                <span class="ac-num">{{ t.coveragePct }}%</span>
                <span class="muted"> ({{ t.solvedUsers }})</span>
              </td>
              <td class="muted">{{ t.avgSolved }}</td>
              <td class="muted">{{ t.totalSubmissions ? t.acRate + '%' : '-' }}</td>
              <td class="muted">{{ t.recentActiveUsers }}</td>
              <td>
                <span class="topic-status-pill" :class="'is-' + (t.status || 'OK').toLowerCase()">
                  {{ topicStatusLabel(t.status) }}
                </span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </el-card>

    <DataScreenAiPanel
      ref="aiPanel"
      :view-mode="viewMode"
      :selected-grade="selectedGrade"
      :compare-grades="compareGrades"
      :include-site-avg="includeSiteAvg"
      :days="days"
      :focus-group-code="focusGroupCode"
      :focus-group-name="focusGroupName"
      :weak-topics="activeWeakTopics"
    />
  </section>
</template>

<script>
import api from '@/common/api'
import { JUDGE_STATUS } from '@/common/constants'
import { appearanceRuntime } from '@/common/appearance'
import DataScreenAiPanel from '@/components/admin/DataScreenAiPanel'
import UserTitleBadge from '@/components/oj/common/UserTitleBadge'

export default {
  name: 'DataScreen',
  components: { DataScreenAiPanel, UserTitleBadge },
  data() {
    return {
      REFRESH_INTERVAL: 20000,
      loading: true,
      refreshing: false,
      countdown: 20,
      now: '',
      timer: null,
      clockTimer: null,
      overview: {},
      dailyTrend: [],
      hourlyTrend: [],
      problemRank: [],
      userRank: [],
      recentSubmissions: [],
      groupRanks: [],
      schoolComparison: [],
      learningEngagement: null,
      engagementTab: 'docs',
      topicBreakdown: [],
      weakTopics: [],
      activeTopicTab: 'weak',
      topicDrillCohortIndex: 0,
      activeGroup: '',
      availableGrades: [],
      viewMode: 'single',
      days: 7,
      selectedGrade: null,
      compareGrades: [],
      includeSiteAvg: true,
      compareMetric: 'avgAc',
      compareLoading: false,
      compareError: '',
      compareResult: null,
      followedSet: {},
      opsMetrics: null,
      opsLoading: false,
      opsError: false,
      opsSceneExpanded: false
    }
  },
  computed: {
    canViewOps() {
      const roles = (this.$store.getters.userInfo && this.$store.getters.userInfo.roleList) || []
      return roles.includes('root') || roles.includes('admin')
    },
    canCompare() {
      const total = this.compareGrades.length + (this.includeSiteAvg ? 1 : 0)
      return this.compareGrades.length >= 1 && total >= 2
    },
    compareCohorts() {
      return (this.compareResult && Array.isArray(this.compareResult.cohorts)) ? this.compareResult.cohorts : []
    },
    gradeCohorts() {
      return this.compareCohorts.filter(c => !c.isSiteAvg)
    },
    statCards() {
      const o = this.overview || {}
      return [
        { label: this.$t('m.DS_Card_Total_Submit'), value: this.fmt(o.totalSubmit), tone: 'primary' },
        { label: this.$t('m.DS_Card_Total_Ac'), value: this.fmt(o.totalAc), tone: 'success' },
        { label: this.$t('m.DS_Card_Ac_Rate'), value: (o.acRate || 0) + '%', tone: 'primary' },
        { label: this.$t('m.DS_Card_Today_Submit'), value: this.fmt(o.todaySubmit), tone: 'primary' },
        { label: this.$t('m.DS_Card_Today_Ac'), value: this.fmt(o.todayAc), tone: 'success' },
        { label: this.$t('m.DS_Card_Active_Users'), value: this.fmt(o.activeUser), tone: 'primary' }
      ]
    },
    opsByScene() {
      const ai = (this.opsMetrics && this.opsMetrics.aiLatency) || {}
      const list = Array.isArray(ai.byScene) ? ai.byScene : []
      const order = { KNOWLEDGE: 0, CBM: 1, MCP: 2 }
      return list
        .filter(item => item && item.scene)
        .map(item => ({
          scene: String(item.scene),
          totalCalls: Number(item.totalCalls || 0),
          okCalls: Number(item.okCalls || 0),
          failureRate: Number(item.failureRate || 0),
          p50Ms: Number(item.p50Ms || 0),
          p95Ms: Number(item.p95Ms || 0),
          promptTokens: Number(item.promptTokens || 0),
          completionTokens: Number(item.completionTokens || 0)
        }))
        .sort((a, b) => {
          const oa = Object.prototype.hasOwnProperty.call(order, a.scene) ? order[a.scene] : 99
          const ob = Object.prototype.hasOwnProperty.call(order, b.scene) ? order[b.scene] : 99
          return oa !== ob ? oa - ob : a.scene.localeCompare(b.scene)
        })
    },
    opsCards() {
      const m = this.opsMetrics || {}
      const rag = m.rag || {}
      const cbm = m.cbm || {}
      const ai = m.aiLatency || {}
      const judge = m.judge || {}
      const pool = m.dbPool || {}
      const tagged = Number(rag.taggedSearches || 0)
      const zeroRate = Number(rag.zeroHitRate || 0)
      const failPct = (Number(ai.failureRate || 0) * 100).toFixed(1)
      const poolActive = Number(pool.activeCount || 0)
      const poolMax = Number(pool.maxActive || 0)
      const poolWarn = Number(pool.waitThreadCount || 0) > 0 || (poolMax > 0 && poolActive / poolMax >= 0.7)
      return [
        {
          key: 'rag',
          label: this.$t('m.DS_Ops_Rag_Zero'),
          value: this.pct(zeroRate),
          sub: this.$t('m.DS_Ops_Rag_Sub', {
            zero: this.fmt(rag.zeroHitSearches || 0),
            tagged: this.fmt(tagged),
            ms: this.fmt(rag.avgRagMs || 0)
          }),
          tone: tagged > 0 && zeroRate >= 0.3 ? 'warn' : 'primary'
        },
        {
          key: 'cbm',
          label: this.$t('m.DS_Ops_Cbm_Rate'),
          value: this.pct(cbm.clickRate) + ' / ' + this.pct(cbm.dismissRate),
          sub: this.$t('m.DS_Ops_Cbm_Sub', {
            shown: this.fmt(cbm.shown || 0),
            mute: this.fmt(cbm.muteToday || 0)
          }),
          tone: 'primary'
        },
        {
          key: 'ai',
          label: this.$t('m.DS_Ops_Ai_Latency'),
          value: this.fmtMs(ai.p50Ms) + ' / ' + this.fmtMs(ai.p95Ms),
          sub: this.$t('m.DS_Ops_Ai_Sub', {
            calls: this.fmt(ai.totalCalls || 0),
            fail: failPct
          }),
          tone: Number(ai.failureRate || 0) >= 0.1 ? 'warn' : 'primary'
        },
        {
          key: 'judge',
          label: this.$t('m.DS_Ops_Judge_Latency'),
          value: this.fmtMs(judge.p50WallMs) + ' / ' + this.fmtMs(judge.p95WallMs),
          sub: this.$t('m.DS_Ops_Judge_Sub', {
            done: this.fmt(judge.finishedSubmissions || 0),
            total: this.fmt(judge.totalSubmissions || 0),
            run: this.fmt(judge.avgRunMs || 0)
          }),
          tone: 'success'
        },
        {
          key: 'pool',
          label: this.$t('m.DS_Ops_Db_Pool'),
          value: pool.available ? (this.fmt(poolActive) + ' / ' + this.fmt(poolMax)) : '-',
          sub: pool.available
            ? this.$t('m.DS_Ops_Db_Sub', {
              peak: this.fmt(pool.activePeak || 0),
              idle: this.fmt(pool.poolingCount || 0),
              wait: this.fmt(pool.waitThreadCount || 0)
            })
            : this.$t('m.DS_Ops_Db_Unavailable'),
          tone: pool.available ? (poolWarn ? 'warn' : 'success') : 'primary'
        }
      ]
    },
    hourlyEmpty() {
      return !(this.hourlyTrend && this.hourlyTrend.length)
    },
    currentGroup() {
      if (!this.groupRanks.length) return null
      return this.groupRanks.find(g => g.groupCode === this.activeGroup) || this.groupRanks[0]
    },
    learningEngagementSummary() {
      return (this.learningEngagement && this.learningEngagement.summary) || {}
    },
    activeDrillCohort() {
      if (this.viewMode !== 'compare' || !this.compareCohorts.length) return null
      return this.compareCohorts[this.topicDrillCohortIndex] || this.compareCohorts[0]
    },
    activeDrillCohortLabel() {
      return this.activeDrillCohort ? this.activeDrillCohort.label : ''
    },
    activeTopicBreakdown() {
      if (this.viewMode === 'compare') {
        return (this.activeDrillCohort && Array.isArray(this.activeDrillCohort.topicBreakdown))
          ? this.activeDrillCohort.topicBreakdown
          : []
      }
      return Array.isArray(this.topicBreakdown) ? this.topicBreakdown : []
    },
    activeWeakTopics() {
      if (this.viewMode === 'compare') {
        return (this.activeDrillCohort && Array.isArray(this.activeDrillCohort.weakTopics))
          ? this.activeDrillCohort.weakTopics
          : []
      }
      return Array.isArray(this.weakTopics) ? this.weakTopics : []
    },
    focusGroupCode() {
      return this.activeTopicTab === 'weak' ? '' : this.activeTopicTab
    },
    focusGroupName() {
      if (!this.focusGroupCode) return ''
      const found = this.activeTopicBreakdown.find(g => g.groupCode === this.focusGroupCode)
      return found ? found.groupName : ''
    },
    displayedTopics() {
      if (this.activeTopicTab === 'weak') {
        return this.activeWeakTopics
      }
      const found = this.activeTopicBreakdown.find(g => g.groupCode === this.activeTopicTab)
      return found && Array.isArray(found.topics) ? found.topics : []
    },
    isDark() {
      return !!appearanceRuntime.dark
    },
    chartInk() {
      return this.isDark ? '#a5bdc9' : '#657c88'
    },
    chartLine() {
      return this.isDark ? 'rgba(122, 203, 229, 0.16)' : 'rgba(33, 124, 158, 0.12)'
    },
    colors() {
      return {
        primary: this.isDark ? '#5ab0cc' : '#217c9e',
        primarySoft: this.isDark ? 'rgba(90, 176, 204, 0.28)' : 'rgba(33, 124, 158, 0.24)',
        success: this.isDark ? '#4db884' : '#2b8a5b',
        successSoft: this.isDark ? 'rgba(77, 184, 132, 0.24)' : 'rgba(43, 138, 91, 0.22)'
      }
    },
    hourlyOptions() {
      const list = this.hourlyTrend || []
      const c = this.colors
      const ink = this.chartInk
      const line = this.chartLine
      const submitLabel = this.$t('m.DS_Series_Submit')
      return {
        tooltip: { trigger: 'axis', backgroundColor: 'rgba(16, 32, 44, 0.92)', borderWidth: 0, textStyle: { color: '#deedf4', fontSize: 12 } },
        grid: { left: 36, right: 12, top: 34, bottom: 22 },
        legend: { data: [submitLabel, 'AC'], textStyle: { color: ink, fontSize: 11 }, top: 0, itemWidth: 14, itemHeight: 8, icon: 'roundRect' },
        xAxis: {
          type: 'category',
          data: list.map(i => i.hour + ':00'),
          boundaryGap: false,
          axisLine: { show: false },
          axisTick: { show: false },
          axisLabel: { color: ink, fontSize: 10, interval: 3 }
        },
        yAxis: { type: 'value', splitLine: { lineStyle: { color: line } }, axisLabel: { color: ink, fontSize: 10 } },
        series: [
          {
            name: submitLabel,
            type: 'line',
            smooth: true,
            symbol: 'circle',
            symbolSize: 5,
            showSymbol: false,
            data: list.map(i => i.total),
            lineStyle: { width: 2.2, color: c.primary },
            itemStyle: { color: c.primary },
            areaStyle: {
              color: {
                type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
                colorStops: [{ offset: 0, color: c.primarySoft }, { offset: 1, color: 'rgba(33, 124, 158, 0)' }]
              }
            }
          },
          {
            name: 'AC',
            type: 'line',
            smooth: true,
            symbol: 'circle',
            symbolSize: 5,
            showSymbol: false,
            data: list.map(i => i.ac),
            lineStyle: { width: 2.2, color: c.success },
            itemStyle: { color: c.success },
            areaStyle: {
              color: {
                type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
                colorStops: [{ offset: 0, color: c.successSoft }, { offset: 1, color: 'rgba(43, 138, 91, 0)' }]
              }
            }
          }
        ]
      }
    },
    dailyOptions() {
      const list = this.dailyTrend || []
      const c = this.colors
      const ink = this.chartInk
      const line = this.chartLine
      const submitLabel = this.$t('m.DS_Series_Submit')
      return {
        tooltip: { trigger: 'axis', backgroundColor: 'rgba(16, 32, 44, 0.92)', borderWidth: 0, textStyle: { color: '#deedf4', fontSize: 12 } },
        grid: { left: 36, right: 12, top: 34, bottom: 22 },
        legend: { data: [submitLabel, 'AC'], textStyle: { color: ink, fontSize: 11 }, top: 0, itemWidth: 14, itemHeight: 8, icon: 'roundRect' },
        xAxis: {
          type: 'category',
          data: list.map(i => i.date),
          axisLine: { show: false },
          axisTick: { show: false },
          axisLabel: { color: ink, fontSize: 10 }
        },
        yAxis: { type: 'value', splitLine: { lineStyle: { color: line } }, axisLabel: { color: ink, fontSize: 10 } },
        series: [
          {
            name: submitLabel,
            type: 'bar',
            barMaxWidth: 14,
            itemStyle: { borderRadius: [5, 5, 0, 0], color: c.primary },
            data: list.map(i => i.total)
          },
          {
            name: 'AC',
            type: 'bar',
            barMaxWidth: 14,
            itemStyle: { borderRadius: [5, 5, 0, 0], color: c.success },
            data: list.map(i => i.ac)
          }
        ]
      }
    },
    problemOptions() {
      const list = (this.problemRank || []).slice().reverse()
      const c = this.colors
      const ink = this.chartInk
      return {
        tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' }, backgroundColor: 'rgba(16, 32, 44, 0.92)', borderWidth: 0, textStyle: { color: '#deedf4', fontSize: 12 } },
        grid: { left: 56, right: 20, top: 8, bottom: 18 },
        xAxis: { type: 'value', splitLine: { show: false }, axisLabel: { show: false }, axisLine: { show: false } },
        yAxis: {
          type: 'category',
          data: list.map(i => i.displayPid),
          axisLine: { show: false },
          axisTick: { show: false },
          axisLabel: { color: ink, fontSize: 11 }
        },
        series: [
          {
            name: this.$t('m.DS_Series_Ac_Count'),
            type: 'bar',
            stack: 'total',
            barMaxWidth: 10,
            data: list.map(i => i.acCount),
            itemStyle: { borderRadius: [0, 4, 4, 0], color: c.primary }
          },
          {
            name: this.$t('m.DS_Series_Unaccepted'),
            type: 'bar',
            stack: 'total',
            barMaxWidth: 10,
            data: list.map(i => Math.max(i.submitCount - i.acCount, 0)),
            itemStyle: { borderRadius: [0, 4, 4, 0], color: this.isDark ? 'rgba(165, 189, 201, 0.22)' : 'rgba(101, 124, 136, 0.18)' }
          }
        ]
      }
    },
    compareTrendOptions() {
      const cohorts = this.compareCohorts
      const dateSet = Array.from(new Set(
        cohorts.reduce((acc, c) => acc.concat((c.dailyTrend || []).map(i => i.date)), [])
      )).sort()
      const ink = this.chartInk
      const line = this.chartLine
      const metric = this.compareMetric
      return {
        tooltip: { trigger: 'axis', backgroundColor: 'rgba(16, 32, 44, 0.92)', borderWidth: 0, textStyle: { color: '#deedf4', fontSize: 12 } },
        grid: { left: 42, right: 16, top: 34, bottom: 22 },
        legend: { data: cohorts.map(c => c.label), textStyle: { color: ink, fontSize: 11 }, top: 0 },
        xAxis: { type: 'category', data: dateSet, axisLine: { show: false }, axisTick: { show: false }, axisLabel: { color: ink, fontSize: 10 } },
        yAxis: { type: 'value', splitLine: { lineStyle: { color: line } }, axisLabel: { color: ink, fontSize: 10 } },
        series: cohorts.map((cohort, idx) => {
          const map = Object.fromEntries((cohort.dailyTrend || []).map(i => [i.date, i[metric] || 0]))
          const color = this.cohortColor(idx, cohort.isSiteAvg)
          return {
            name: cohort.label,
            type: 'line',
            smooth: true,
            symbolSize: 5,
            data: dateSet.map(d => map[d] || 0),
            lineStyle: { width: cohort.isSiteAvg ? 1.8 : 2.3, type: cohort.isSiteAvg ? 'dashed' : 'solid', color },
            itemStyle: { color }
          }
        })
      }
    },
    compareTierOptions() {
      const cohorts = this.compareCohorts
      const labels = cohorts.length && cohorts[0].tiers ? cohorts[0].tiers.map(t => t.label) : ['0 题', '1-10 题', '11-30 题', '31-80 题', '80+ 题']
      const ink = this.chartInk
      const line = this.chartLine
      return {
        tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' }, backgroundColor: 'rgba(16, 32, 44, 0.92)', borderWidth: 0, textStyle: { color: '#deedf4', fontSize: 12 } },
        grid: { left: 42, right: 12, top: 34, bottom: 24 },
        legend: { data: cohorts.map(c => c.label), textStyle: { color: ink, fontSize: 11 }, top: 0 },
        xAxis: { type: 'category', data: labels, axisLine: { show: false }, axisTick: { show: false }, axisLabel: { color: ink, fontSize: 11 } },
        yAxis: { type: 'value', max: 100, splitLine: { lineStyle: { color: line } }, axisLabel: { color: ink, fontSize: 10, formatter: '{value}%' } },
        series: cohorts.map((cohort, idx) => {
          const color = this.cohortColor(idx, cohort.isSiteAvg)
          return {
            name: cohort.label,
            type: 'bar',
            barMaxWidth: 16,
            data: (cohort.tiers || []).map(t => t.pct || 0),
            itemStyle: { borderRadius: [4, 4, 0, 0], color }
          }
        })
      }
    },
    compareRadarOptions() {
      const cohorts = this.compareCohorts
      const baseGroups = cohorts.length && cohorts[0].groupAvgSolved ? cohorts[0].groupAvgSolved : []
      const maxVal = Math.max(
        1,
        ...cohorts.reduce((acc, c) => acc.concat((c.groupAvgSolved || []).map(g => g.avgSolved || 0)), [])
      )
      const indicator = baseGroups.map(g => ({ name: g.groupName, max: Math.ceil(maxVal * 1.2) }))
      const ink = this.chartInk
      const line = this.chartLine
      return {
        tooltip: { backgroundColor: 'rgba(16, 32, 44, 0.92)', borderWidth: 0, textStyle: { color: '#deedf4', fontSize: 12 } },
        legend: { data: cohorts.map(c => c.label), textStyle: { color: ink, fontSize: 11 }, bottom: 0 },
        radar: {
          center: ['50%', '46%'],
          radius: '62%',
          indicator,
          name: { textStyle: { color: ink, fontSize: 11 } },
          splitLine: { lineStyle: { color: line } },
          splitArea: { areaStyle: { color: ['transparent'] } },
          axisLine: { lineStyle: { color: line } }
        },
        series: [{
          type: 'radar',
          data: cohorts.map((cohort, idx) => {
            const map = Object.fromEntries((cohort.groupAvgSolved || []).map(g => [g.groupCode, g.avgSolved || 0]))
            const color = this.cohortColor(idx, cohort.isSiteAvg)
            return {
              name: cohort.label,
              value: baseGroups.map(g => map[g.groupCode] || 0),
              lineStyle: { width: 2, type: cohort.isSiteAvg ? 'dashed' : 'solid', color },
              itemStyle: { color },
              areaStyle: { opacity: cohort.isSiteAvg ? 0.05 : 0.14, color }
            }
          })
        }]
      }
    }
  },
  mounted() {
    this.now = new Date().toLocaleString('zh-CN', { hour12: false })
    this.fetchData()
    this.clockTimer = setInterval(() => {
      this.now = new Date().toLocaleString('zh-CN', { hour12: false })
    }, 1000)
  },
  beforeDestroy() {
    clearInterval(this.timer)
    clearInterval(this.clockTimer)
  },
  methods: {
    fmt(num) {
      return num == null ? '-' : Number(num).toLocaleString()
    },
    pct(rate) {
      return rate == null ? '0.0%' : (Number(rate) * 100).toFixed(1) + '%'
    },
    fmtMs(ms) {
      if (ms == null) return '-'
      const num = Number(ms)
      return num >= 1000 ? (num / 1000).toFixed(2) + 's' : Math.round(num) + 'ms'
    },
    opsSceneLabel(scene) {
      const key = 'm.DS_Ops_Scene_' + scene
      const translated = this.$t(key)
      return translated === key ? scene : translated
    },
    fetchOpsMetrics(fresh = false) {
      if (!this.canViewOps) return
      this.opsLoading = true
      this.opsError = false
      api.admin_getDataScreenOpsMetrics({ days: this.days, fresh }).then(res => {
        if (this._isDestroyed) return
        this.opsMetrics = (res && res.data && res.data.data) || null
      }).catch(() => {
        if (this._isDestroyed) return
        this.opsError = true
      }).finally(() => {
        if (this._isDestroyed) return
        this.opsLoading = false
      })
    },
    statusName(status) {
      return (JUDGE_STATUS[status] || {}).name || 'Unknown'
    },
    statusColor(status) {
      const color = (JUDGE_STATUS[status] || {}).color
      const map = {
        green: this.isDark ? '#4db884' : '#2b8a5b',
        red: '#cf524e',
        yellow: '#d97706',
        purple: '#7c5cbf',
        blue: this.isDark ? '#5ab0cc' : '#217c9e',
        gray: '#657c88'
      }
      return map[color] || '#657c88'
    },
    goUserHome(uid) {
      this.$router.push({ path: '/user-home', query: { uid } })
    },
    cohortColor(idx, isSiteAvg) {
      if (isSiteAvg) return '#657c88'
      const palette = this.isDark
        ? ['#5ab0cc', '#4db884', '#e5a336', '#9b82db']
        : ['#217c9e', '#2b8a5b', '#d97706', '#7c5cbf']
      return palette[idx % palette.length]
    },
    selectTopicTab(code) {
      this.activeTopicTab = code
    },
    topicStatusLabel(status) {
      const key = 'm.DS_Topic_Status_' + (status || 'OK')
      return this.$t(key)
    },
    scrollToAiPanel() {
      if (this.$refs.aiPanel && typeof this.$refs.aiPanel.focusPanel === 'function') {
        this.$refs.aiPanel.focusPanel()
      }
    },
    quickFollow(uid) {
      api.followUser(uid).then(() => {
        this.$set(this.followedSet, uid, true)
        if (this.$message) this.$message.success(this.$t('m.DS_Follow_Success'))
      }).catch(() => {})
    },
    refreshActiveView() {
      if (this.viewMode === 'compare') {
        this.fetchCompare()
      } else {
        this.fetchData()
      }
    },
    onModeChange() {
      if (this.viewMode === 'compare') {
        clearInterval(this.timer)
        if (!this.compareGrades.length && this.availableGrades.length) {
          this.compareGrades = this.availableGrades.slice(0, Math.min(3, this.availableGrades.length))
        }
        if (this.canCompare) this.fetchCompare()
      } else {
        this.fetchData()
      }
    },
    onFilterChange() {
      this.refreshActiveView()
    },
    fetchCompare() {
      if (!this.canCompare) return
      this.compareLoading = true
      this.refreshing = true
      this.compareError = ''
      api.admin_compareDataScreenGrades({
        grades: this.compareGrades.join(','),
        includeSiteAvg: this.includeSiteAvg,
        days: this.days
      }).then(res => {
        this.compareResult = res.data.data || null
        this.topicDrillCohortIndex = 0
      }).catch(err => {
        this.compareError = (err && err.data && err.data.msg) || '加载年级对比失败'
      }).finally(() => {
        this.compareLoading = false
        this.refreshing = false
      })
    },
    scheduleNextRefresh() {
      this.countdown = this.REFRESH_INTERVAL / 1000
      clearInterval(this.timer)
      this.timer = null
      if (!this._isDestroyed && this.viewMode === 'single') {
        this.timer = setInterval(() => {
          this.countdown--
          if (this.countdown <= 0) this.fetchData()
        }, 1000)
      }
    },
    fmtReadDuration(sec) {
      const s = Number(sec) || 0
      if (s <= 0) return '0s'
      if (s < 60) return s + 's'
      const m = Math.floor(s / 60)
      const rem = s % 60
      return rem > 0 ? m + 'm ' + rem + 's' : m + 'm'
    },
    nonZeroTiers(tierCounts) {
      if (!tierCounts) return []
      return Object.keys(tierCounts)
        .filter(k => Number(tierCounts[k]) > 0)
        .map(k => ({ name: k, count: Number(tierCounts[k]) }))
    },
    fetchData() {
      clearInterval(this.timer)
      this.timer = null
      this.refreshing = true
      const params = { days: this.days }
      if (this.selectedGrade != null && this.selectedGrade !== '') params.grade = this.selectedGrade
      this.fetchOpsMetrics(false)
      api.admin_getDataScreenInfo(params).then(res => {
        if (this._isDestroyed) return
        const data = res.data.data || {}
        this.overview = data.overview || {}
        this.availableGrades = Array.isArray(data.availableGrades) ? data.availableGrades : []
        this.dailyTrend = data.dailyTrend || []
        this.hourlyTrend = data.hourlyTrend || []
        this.problemRank = data.problemRank || []
        this.userRank = data.userRank || []
        this.recentSubmissions = data.recentSubmissions || []
        this.groupRanks = data.groupRanks || []
        this.schoolComparison = Array.isArray(data.schoolComparison) ? data.schoolComparison : []
        this.learningEngagement = data.learningEngagement || null
        this.topicBreakdown = Array.isArray(data.topicBreakdown) ? data.topicBreakdown : []
        this.weakTopics = Array.isArray(data.weakTopics) ? data.weakTopics : []
        if (!this.groupRanks.some(g => g.groupCode === this.activeGroup)) {
          this.activeGroup = this.groupRanks.length ? this.groupRanks[0].groupCode : ''
        }
        this.loading = false
        this.refreshing = false
        this.scheduleNextRefresh()
      }).catch(() => {
        if (this._isDestroyed) return
        this.loading = false
        this.refreshing = false
        this.scheduleNextRefresh()
      })
    }
  }
}
</script>

<style scoped>
.admin-data-screen {
  display: flex;
  flex-direction: column;
  gap: 16px;
  color: var(--text, #233e4c);
}
.school-compare-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 12px;
}
.school-compare-card {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--soft, rgba(33, 124, 158, 0.06));
  border: 1px solid var(--line, rgba(33, 124, 158, 0.14));
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.school-compare-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
}
.school-compare-head strong {
  font-size: 16px;
  color: var(--accent, #217c9e);
}
.school-compare-head small {
  color: var(--muted, #657c88);
  font-size: 12px;
}
.school-compare-metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  font-size: 12px;
}
.school-compare-metrics span {
  display: block;
  color: var(--muted, #657c88);
}
.school-compare-metrics strong {
  font-size: 16px;
  font-variant-numeric: tabular-nums;
}
.school-tier-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.school-tier-pill {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  background: rgba(33, 124, 158, 0.1);
  color: var(--accent, #217c9e);
}
.engagement-panel {
  grid-column: 1 / -1;
}
.engagement-kpi-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}
.engagement-kpi {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--soft, rgba(33, 124, 158, 0.06));
  border: 1px solid var(--line, rgba(33, 124, 158, 0.14));
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.engagement-kpi span {
  font-size: 12px;
  color: var(--muted, #657c88);
}
.engagement-kpi strong {
  font-size: 20px;
  color: var(--accent, #217c9e);
  font-variant-numeric: tabular-nums;
}
.engagement-kpi small {
  font-size: 11.5px;
  color: var(--muted, #657c88);
}
.engagement-dual-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.engagement-sub-title {
  margin: 0 0 8px;
  font-size: 13px;
  color: var(--muted, #657c88);
}
@media (max-width: 900px) {
  .engagement-dual-grid {
    grid-template-columns: 1fr;
  }
}
.screen-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 16px 20px;
  background: var(--surface, #ffffff);
  border: 1px solid var(--line, #d8e5eb);
  border-radius: 12px;
}
.header-copy h1 {
  margin: 0 0 4px;
  font-size: 20px;
  font-weight: 650;
  color: var(--text, #233e4c);
}
.header-copy p {
  margin: 0;
  font-size: 13px;
  color: var(--muted, #657c88);
}
.header-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.refresh-chip {
  font-size: 12px;
  color: var(--muted, #657c88);
  padding: 4px 10px;
  border-radius: 999px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
}
.refresh-chip .dot {
  color: var(--accent, #217c9e);
  margin-right: 4px;
}
.clock {
  color: var(--muted, #657c88);
  font-size: 12.5px;
  font-variant-numeric: tabular-nums;
}
.filter-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 14px 20px;
  padding: 12px 16px;
  background: var(--surface, #ffffff);
  border: 1px solid var(--line, #d8e5eb);
  border-radius: 12px;
}
.filter-group {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.filter-label {
  font-size: 12.5px;
  color: var(--muted, #657c88);
}
.grade-select {
  width: 112px;
}
.grade-multi-select {
  width: 210px;
}
.cohort-dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  flex-shrink: 0;
}
.panel-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}
.panel-title-row .panel-title {
  margin-bottom: 0;
}
.insight-groups {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.insight-block {
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
}
.insight-grade {
  font-size: 12px;
  font-weight: 600;
  color: var(--accent, #217c9e);
  margin-bottom: 6px;
}
.insight-empty {
  margin: 0;
  font-size: 12px;
  color: var(--muted, #657c88);
}
.insight-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 0;
  font-size: 12.5px;
  border-top: 1px dashed var(--line, #d8e5eb);
}
.insight-row:first-of-type {
  border-top: 0;
}
.insight-user {
  color: var(--text, #233e4c);
  font-weight: 500;
  cursor: pointer;
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.insight-user:hover {
  color: var(--accent, #217c9e);
  text-decoration: underline;
}
.insight-stat {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.insight-stat.tone-success {
  color: #2b8a5b;
}
.insight-stat.tone-warn {
  color: #d97706;
}
.insight-sub {
  font-size: 11.5px;
  color: var(--muted, #657c88);
}
.compare-kpi-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.compare-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.compare-metric {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
}
.compare-metric span {
  font-size: 12px;
  color: var(--muted, #657c88);
}
.compare-metric strong {
  font-size: 20px;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}
.compare-metric strong.tone-primary {
  color: var(--accent, #217c9e);
}
.compare-metric strong.tone-success {
  color: #2b8a5b;
}
html[data-theme='dark'] .compare-metric strong.tone-success {
  color: #4db884;
}
.stat-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 12px;
}
.stat-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 14px 16px;
  background: var(--surface, #ffffff);
  border: 1px solid var(--line, #d8e5eb);
  border-radius: 12px;
}
.stat-label {
  font-size: 12px;
  color: var(--muted, #657c88);
}
.stat-value {
  font-size: 24px;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}
.stat-value.tone-primary {
  color: var(--accent, #217c9e);
}
.stat-value.tone-success {
  color: #2b8a5b;
}
html[data-theme='dark'] .stat-value.tone-success {
  color: #4db884;
}
.ops-panel {
  padding-bottom: 4px;
}
.ops-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.ops-scene-wrap {
  margin-top: 10px;
  overflow-x: auto;
  border: 1px solid var(--line, #d8e5eb);
  border-radius: 8px;
  background: var(--soft, #f4f8fa);
}
.ops-scene-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}
.ops-scene-table th,
.ops-scene-table td {
  padding: 7px 10px;
  text-align: left;
  border-bottom: 1px solid var(--line, #d8e5eb);
  white-space: nowrap;
}
.ops-scene-table tbody tr:last-child td {
  border-bottom: 0;
}
.ops-scene-table th {
  font-weight: 600;
  color: var(--muted, #657c88);
}
.ops-scene-name {
  font-weight: 600;
  color: var(--text, #233e4c);
}
.ops-scene-num {
  font-variant-numeric: tabular-nums;
  color: var(--text, #233e4c);
}
.ops-scene-num.tone-warn {
  color: #d97706;
  font-weight: 600;
}
html[data-theme='dark'] .ops-scene-num.tone-warn {
  color: #e5a336;
}
.ops-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
}
.ops-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
  min-width: 0;
}
.ops-label {
  font-size: 12px;
  color: var(--muted, #657c88);
}
.ops-value {
  font-size: 18px;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  line-height: 1.25;
  color: var(--text, #233e4c);
}
.ops-value.tone-primary {
  color: var(--accent, #217c9e);
}
.ops-value.tone-success {
  color: #2b8a5b;
}
.ops-value.tone-warn {
  color: #d97706;
}
html[data-theme='dark'] .ops-value.tone-success {
  color: #4db884;
}
html[data-theme='dark'] .ops-value.tone-warn {
  color: #e5a336;
}
.ops-sub {
  font-size: 11.5px;
  color: var(--muted, #657c88);
  font-variant-numeric: tabular-nums;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
@media (max-width: 1200px) {
  .ops-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 768px) {
  .ops-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 520px) {
  .ops-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
.screen-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  align-items: stretch;
}
.panel {
  border-radius: 12px;
  border: 1px solid var(--line, #d8e5eb);
  background: var(--surface, #ffffff);
  min-width: 0;
}
.panel /deep/ .el-card__body {
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.panel-title {
  margin: 0 0 12px;
  font-size: 14px;
  font-weight: 600;
  color: var(--text, #233e4c);
  display: flex;
  align-items: center;
  gap: 8px;
}
.title-accent {
  width: 3px;
  height: 14px;
  border-radius: 2px;
  background: var(--primary, #217c9e);
  flex-shrink: 0;
}
.title-badge {
  margin-left: auto;
  font-size: 11px;
  font-weight: 400;
  color: var(--muted, #657c88);
  padding: 2px 10px;
  border-radius: 999px;
  background: var(--soft, #f4f8fa);
  border: 1px dashed var(--line, #d8e5eb);
}
.chart {
  width: 100%;
  height: 240px;
}
.chart-problem {
  height: 290px;
}
.chart-empty {
  height: 220px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  color: var(--muted, #657c88);
  gap: 6px;
}
.chart-empty i {
  font-size: 30px;
  color: var(--accent, #217c9e);
  opacity: 0.45;
}
.chart-empty p {
  margin: 0;
  font-size: 13px;
  color: var(--text, #233e4c);
}
.chart-empty span {
  font-size: 12px;
}
.group-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 10px;
}
.group-tab {
  font: inherit;
  font-size: 12px;
  padding: 4px 12px;
  border-radius: 999px;
  cursor: pointer;
  color: var(--muted, #657c88);
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
  transition: color 0.18s, background-color 0.18s, border-color 0.18s;
}
.group-tab:hover {
  color: var(--accent, #217c9e);
  border-color: rgba(33, 124, 158, 0.35);
}
.group-tab.active {
  color: var(--on-primary, #ffffff);
  background: var(--primary, #217c9e);
  border-color: transparent;
  font-weight: 600;
}
.group-champions-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 10px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
}
.champion {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  min-width: 0;
}
.champion-medal {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
  font-size: 10px;
  flex-shrink: 0;
  background: var(--line, #d8e5eb);
  color: var(--muted, #657c88);
}
.champion-1 .champion-medal {
  background: #d97706;
  color: #ffffff;
}
.champion-2 .champion-medal {
  background: #64748b;
  color: #ffffff;
}
.champion-3 .champion-medal {
  background: #b45309;
  color: #ffffff;
}
.champion-name {
  color: var(--text, #233e4c);
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 120px;
}
.champion-name.link {
  cursor: pointer;
}
.champion-name.link:hover {
  color: var(--accent, #217c9e);
  text-decoration: underline;
}
.champion-solved {
  color: var(--muted, #657c88);
  font-size: 11.5px;
  flex-shrink: 0;
}
.champion-title {
  margin-left: auto;
  font-size: 11px;
  line-height: 1;
  padding: 4px 9px;
  border-radius: 999px;
  white-space: nowrap;
  flex-shrink: 0;
  color: var(--accent, #217c9e);
  background: var(--primary-soft, rgba(33, 124, 158, 0.1));
  border: 1px solid rgba(33, 124, 158, 0.25);
}
.champion-1 .champion-title {
  color: var(--on-primary, #ffffff);
  background: var(--primary, #217c9e);
  border-color: transparent;
}
.group-members {
  max-height: 210px;
  overflow-y: auto;
}
.member-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  font-size: 12.5px;
  border-radius: 8px;
  cursor: pointer;
  border-bottom: 1px solid var(--line, #d8e5eb);
  transition: background-color 0.15s;
}
.member-row:hover {
  background: var(--soft, #f4f8fa);
}
.member-row:last-child {
  border-bottom: 0;
}
.member-rank {
  width: 22px;
  color: var(--muted, #657c88);
  font-weight: 600;
  flex-shrink: 0;
  font-size: 11.5px;
}
.member-row .avatar {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  object-fit: cover;
  flex-shrink: 0;
}
.member-name {
  color: var(--text, #233e4c);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 110px;
}
.member-username {
  color: var(--muted, #657c88);
  font-size: 11.5px;
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.member-solved {
  color: var(--accent, #217c9e);
  font-weight: 600;
  flex-shrink: 0;
  font-variant-numeric: tabular-nums;
}
.scroll-wrap {
  overflow-y: auto;
  flex: 1;
  min-height: 0;
  max-height: 300px;
  padding-right: 4px;
}
.feed-wrap {
  max-height: 300px;
}
.rank-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.rank-table th {
  color: var(--muted, #657c88);
  text-align: left;
  padding: 4px 6px 8px;
  border-bottom: 1px solid var(--line, #d8e5eb);
  font-weight: 500;
  font-size: 12px;
}
.rank-table td {
  padding: 7px 6px;
  border-bottom: 1px solid var(--line, #d8e5eb);
}
.rank-table tr:last-child td {
  border-bottom: 0;
}
.rank-medal {
  font-weight: 700;
  font-size: 12px;
}
.medal-1 { color: #d97706; }
.medal-2 { color: #64748b; }
.medal-3 { color: #b45309; }
.medal-other { color: var(--muted, #657c88); }
.user-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}
.avatar {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  object-fit: cover;
}
.user-names {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
  min-width: 0;
}
.nickname {
  color: var(--text, #233e4c);
  font-size: 13px;
}
.username {
  color: var(--muted, #657c88);
  font-size: 11px;
}
.ac-num {
  color: var(--accent, #217c9e);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.rank-table tbody tr.clickable {
  cursor: pointer;
}
.rank-table tbody tr.clickable:hover td {
  background: var(--soft, #f4f8fa);
}
.muted {
  color: var(--muted, #657c88);
  font-variant-numeric: tabular-nums;
}
.submission-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 4px;
  font-size: 12.5px;
  border-bottom: 1px dashed var(--line, #d8e5eb);
}
.submission-item:last-child {
  border-bottom: 0;
}
.sub-user {
  width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text, #233e4c);
}
.sub-problem {
  color: var(--accent, #217c9e);
  font-weight: 500;
  flex-shrink: 0;
}
.sub-status {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sub-time {
  color: var(--muted, #657c88);
  font-size: 11.5px;
  flex-shrink: 0;
}
.scroll-inner.scrolling {
  animation: scroll-up 24s linear infinite;
}
.scroll-inner.scrolling:hover {
  animation-play-state: paused;
}
@keyframes scroll-up {
  0% { transform: translateY(0); }
  100% { transform: translateY(-50%); }
}
.scroll-thin {
  scrollbar-width: thin;
  scrollbar-color: rgba(101, 124, 136, 0.35) transparent;
}
.scroll-thin::-webkit-scrollbar {
  width: 4px;
  height: 4px;
}
.scroll-thin::-webkit-scrollbar-track {
  background: transparent;
}
.scroll-thin::-webkit-scrollbar-thumb {
  background: rgba(101, 124, 136, 0.3);
  border-radius: 999px;
}
.scroll-thin::-webkit-scrollbar-thumb:hover {
  background: rgba(101, 124, 136, 0.55);
}
@media (max-width: 1200px) {
  .stat-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 960px) {
  .screen-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 600px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.topic-weak-dot {
  display: inline-block;
  margin-left: 4px;
  padding: 0 5px;
  border-radius: 999px;
  font-size: 11px;
  background: rgba(217, 119, 6, 0.16);
  color: #d97706;
}
.topic-group-sub {
  margin-left: 6px;
  font-size: 11px;
  color: var(--muted, #657c88);
}
.topic-status-pill {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 500;
}
.topic-status-pill.is-stuck {
  background: rgba(207, 82, 78, 0.14);
  color: #cf524e;
}
.topic-status-pill.is-untapped {
  background: rgba(124, 92, 191, 0.14);
  color: #7c5cbf;
}
.topic-status-pill.is-weak {
  background: rgba(217, 119, 6, 0.14);
  color: #d97706;
}
.topic-status-pill.is-ok {
  background: rgba(43, 138, 91, 0.14);
  color: #2b8a5b;
}
.topic-status-pill.is-no_problems {
  background: var(--soft, #f4f8fa);
  color: var(--muted, #657c88);
}
</style>
