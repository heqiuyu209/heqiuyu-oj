<template>
  <div :class="[bodyClass, 'cdutetc-problem']">
    <nav v-if="learningLesson" class="learning-problem-back" aria-label="学习小节">
      <router-link :to="{ name: 'Knowledge', query: { lesson: learningLesson } }"><i class="el-icon-arrow-left" /> 返回学习小节</router-link>
    </nav>
    <el-alert v-if="virtualRunId" class="legacy-draft-notice" type="info" :closable="false" :title="virtualTitle">
      <router-link :to="{ name: 'ProgrammingVirtualRun', params: { runID: virtualRunId } }">本轮 VP</router-link>
    </el-alert>
    <el-alert v-if="legacyDraft" class="legacy-draft-notice" type="info" :closable="false">
      检测到旧版本地草稿，尚未导入当前账号。
      <el-button size="mini" type="text" @click="importLegacyDraft">导入旧版草稿</el-button>
    </el-alert>
    <div id="problem-main">
      <!--problem main-->
      <WorkspaceLayout ref="workspaceLayout" :editor-title="isObjective ? '作答区' : '编程与自测'"
        learning-title="学习工具" :match-panel-heights="!isObjective" :custom-cards="workspaceCards" @resize="refreshWorkspaceEditor">
        <template #statement>
        <div class="problem-left">
          <el-tabs
            v-model="activeName"
            type="border-card"
            @tab-click="handleClickTab"
          >
            <el-tab-pane
              name="problemDetail"
              v-loading="loading"
            >
              <span slot="label"><i class="fa fa-list-alt">
                  {{ $t('m.Problem_Description') }}</i>
              </span>
              <div
                :padding="10"
                shadow
                :id="'js-left'+'-'+ $route.name"
                class="js-left"
              >
                <div
                  slot="header"
                  class="panel-title"
                >
                  <div class="problem-title-row">
                    <span>{{ problemData.problem.title }}</span>
                    <span v-if="problemTitleStatus" class="problem-status-badge"
                      :class="{ 'is-accepted': problemTitleStatus !== 'Problem_Status_Submitted' }" role="status">
                      {{ $t('m.' + problemTitleStatus) }}
                    </span>
                    <ContestUpsolveMarks v-if="contestID && !virtualRunId" :progress="problemData.upsolve" />
                  </div>
                  <ProblemMeta :problem="problemData.problem" :source-url="codeforcesSourceUrl"
                    :hide-spoilers="!!virtualRunId || (!!contestID && !contestEnded)"
                    :tags="(contestID || trainingID) ? [] : problemData.tags" detail>
                    <span v-if="problemData.problem.isFileIO"
                      style="padding-right: 10px">
                      <el-popover
                        placement="bottom"
                        trigger="hover"
                      >
                      <el-tag
                          slot="reference"
                          size="medium"
                          type="warning"
                          style="cursor: pointer;"
                          effect="dark"
                      ><i class="el-icon-document"> {{ $t('m.File_IO') }}</i>
                      </el-tag>
                      <table style="white-space: nowrap;">
                        <tbody>
                          <tr>
                            <td align="right" style="padding-right: 10px">
                            <strong>{{ $t('m.Input_File') }}</strong>
                            </td>
                            <td>{{ problemData.problem.ioReadFileName }}</td>
                          </tr>
                          <tr>
                            <td align="right" style="padding-right: 10px">
                              <strong>{{ $t('m.Output_File') }}</strong>
                            </td>
                            <td>{{ problemData.problem.ioWriteFileName }}</td>
                          </tr>
                        </tbody>
                      </table>
                      </el-popover>
                    </span>
                    <span v-if="contestID && !contestEnded">
                      <el-tag
                        effect="plain"
                        size="medium"
                      >{{
                        $t('m.Contest_Problem')
                      }}</el-tag>
                    </span>
                  </ProblemMeta>
                  <AiProblemHelp
                    v-if="!loading && problemData.problem.id"
                    context-only
                    :reference="{ kind: 'PROGRAMMING', problemId: String(problemID), ...(groupID ? { groupId: Number(groupID) } : {}), ...(contestID ? { contestId: Number(contestID) } : {}) }"
                    :title="problemData.problem.title"
                    :read-editor="!contestID && !virtualRunId && problemData.problem.auth === 1 ? readProblemEditor : undefined"
                  />
                  
                  <div class="problem-menu">
                    <span v-if="isShowProblemDiscussion">
                      <el-link
                        type="primary"
                        :underline="false"
                        @click="goProblemDiscussion"
                      ><i
                          class="fa fa-comments"
                          aria-hidden="true"
                        ></i>
                        {{ $t('m.Problem_Discussion') }}</el-link>
                    </span>
                    <span>
                      <el-link
                        type="primary"
                        :underline="false"
                        @click="graphVisible = !graphVisible"
                      ><i
                          class="fa fa-pie-chart"
                          aria-hidden="true"
                        ></i>
                        {{ $t('m.Statistic') }}</el-link>
                    </span>
                    <span>
                      <el-link
                        type="primary"
                        :underline="false"
                        @click="goProblemSubmission"
                      ><i
                          class="fa fa-bars"
                          aria-hidden="true"
                        ></i>
                        {{ $t('m.Solutions') }}</el-link>
                    </span>
                  </div>
                  <div v-if="!isObjective" class="question-intr">
                    <template v-if="!problemData.problem.isRemote">
                      <span>{{ $t('m.Time_Limit') }}：C/C++
                        {{ problemData.problem.timeLimit }}MS，{{
                          $t('m.Other')
                        }}
                        {{ problemData.problem.timeLimit * 2 }}MS</span><br />
                      <span>{{ $t('m.Memory_Limit') }}：C/C++
                        {{ problemData.problem.memoryLimit }}MB，{{
                          $t('m.Other')
                        }}
                        {{ problemData.problem.memoryLimit * 2 }}MB</span><br />
                    </template>

                    <template v-else>
                      <span>{{ $t('m.Time_Limit') }}：{{
                          problemData.problem.timeLimit
                        }} ms</span>
                      <br />
                      <span>{{ $t('m.Memory_Limit') }}：{{
                          problemData.problem.memoryLimit
                        }} MB</span><br />
                    </template>
                    <template v-if="problemData.problem.type == 1">
                      <span>{{ $t('m.Score') }}：{{ problemData.problem.ioScore }}
                      </span>
                      <br />
                    </template>

                    <template v-if="!problemData.problem.isRemote && problemData.problem.author">
                      <span>{{ $t('m.Created') }}：<el-link
                          type="info"
                          class="author-name"
                          @click="goUserHome(problemData.problem.author)"
                        >{{ problemData.problem.author }}</el-link></span><br />
                    </template>
                  </div>
                </div>

                <RemoteLanguageSwitch
                  v-if="!contestID && !groupID && problemData.problem.isRemote && /^(CF|AC|NC|QOJ)-/.test(problemData.problem.problemId || '') && problemData.problem.id"
                  :key="problemData.problem.id" :pid="problemData.problem.id"
                  :show-source-link="!codeforcesSourceUrl" @change="changeRemoteLanguage" />
                <StatementHighlighter
                  :scope-key="statementHighlightKey"
                  :notes-key="problemNotesKey"
                  :content-signature="statementSignature"
                  :cbm-clouds="cbmClouds"
                  :cbm-disabled="cbmDisabled"
                  @cbm-shown="onCbmShown"
                  @cbm-ask="onCbmAsk"
                  @cbm-dismiss="onCbmDismiss"
                  @cbm-mute-today="onCbmMuteToday">
                <div id="problem-content">
                  <template v-if="problemData.problem.description">
                    <p class="title">{{ $t('m.Description') }}</p>
                    <Markdown 
                      class="md-content"
                      :isAvoidXss="problemData.problem.gid != null" 
                      :content="problemData.problem.description">
                    </Markdown>
                  </template>

                  <template v-if="!isObjective && problemData.problem.input">
                    <p class="title">{{ $t('m.Input') }}</p>
                    <Markdown 
                      class="md-content"
                      :isAvoidXss="problemData.problem.gid != null" 
                      :content="problemData.problem.input">
                    </Markdown>
                  </template>

                  <template v-if="!isObjective && problemData.problem.output">
                    <p class="title">{{ $t('m.Output') }}</p>
                    <Markdown 
                      class="md-content"
                      :isAvoidXss="problemData.problem.gid != null" 
                      :content="problemData.problem.output">
                    </Markdown>
                  </template>

                  <template v-if="!isObjective && problemData.problem.examples">
                    <div class="sample-visualize-entry" v-if="problemData.problem.examples.length">
                      <el-button size="mini" type="text" icon="el-icon-share" @click="openSampleVisualizer">可视化样例</el-button>
                    </div>
                    <div
                      v-for="(example, index) of problemData.problem.examples"
                      :key="index"
                    >
                      <div class="flex-container example">
                        <div class="example-input">
                          <p class="title">
                            {{ $t('m.Sample_Input') }} {{ index + 1 }}
                            <a
                              class="copy"
                              v-clipboard:copy="example.input"
                              v-clipboard:success="onCopy"
                              v-clipboard:error="onCopyError"
                            >
                              <i class="el-icon-document-copy"></i>
                            </a>
                          </p>
                          <pre>{{ example.input }}</pre>
                        </div>
                        <div class="example-output">
                          <p class="title">
                            {{ $t('m.Sample_Output') }} {{ index + 1 }}
                            <a
                              class="copy"
                              v-clipboard:copy="example.output"
                              v-clipboard:success="onCopy"
                              v-clipboard:error="onCopyError"
                            >
                              <i class="el-icon-document-copy"></i>
                            </a>
                          </p>
                          <pre>{{ example.output }}</pre>
                        </div>
                      </div>
                    </div>
                  </template>

                  <template v-if="!isObjective && problemData.problem.hint">
                    <p class="title">{{ $t('m.Hint') }}</p>
                    <el-card dis-hover>
                      <Markdown 
                      class="hint-content"
                      :isAvoidXss="problemData.problem.gid != null" 
                      :content="problemData.problem.hint">
                    </Markdown>
                    </el-card>
                  </template>

                  <template v-if="showStatementSource">
                    <p class="title">{{ $t('m.Source') }}</p>
                    <template v-if="problemData.problem.gid != null">
                      <p
                      class="md-content"
                      v-dompurify-html="problemData.problem.source"
                      ></p>
                    </template>
                    <template v-else>
                      <p
                      class="md-content"
                      v-html="problemData.problem.source"
                      ></p>
                    </template>
                  </template>
                </div>
                </StatementHighlighter>
              </div>
            </el-tab-pane>
            <el-tab-pane v-if="!virtualRunId" name="mySubmission">
              <span slot="label"><i class="el-icon-time"></i> {{ $t('m.My_Submission') }}</span>
              <template v-if="!isAuthenticated">
                <div
                  style="margin:20px 0px;margin-left:-20px;"
                  id="js-submission"
                >
                  <el-alert
                    :title="$t('m.Please_login_first')"
                    type="warning"
                    center
                    :closable="false"
                    :description="$t('m.Login_to_view_your_submission_history')"
                    show-icon
                  >
                  </el-alert>
                </div>
              </template>
              <template v-else>
                <div
                  style="margin-right:10px;"
                  id="js-submission"
                >
                  <vxe-table
                    align="center"
                    :data="mySubmissions"
                    stripe
                    auto-resize
                    border="inner"
                    :loading="loadingTable"
                  >
                    <vxe-table-column
                      :title="$t('m.Submit_Time')"
                      min-width="96"
                    >
                      <template v-slot="{ row }">
                        <span>
                          <el-tooltip
                            :content="row.submitTime | localtime"
                            placement="top"
                          >
                            <span>{{ row.submitTime | fromNow }}</span>
                          </el-tooltip>
                        </span>
                      </template>
                    </vxe-table-column>
                    <vxe-table-column
                      field="status"
                      :title="$t('m.Status')"
                      min-width="160"
                    >
                      <template v-slot="{ row }">
                        <span :class="getStatusColor(row.status)">{{
                          JUDGE_STATUS[row.status].name
                        }}</span>
                      </template>
                    </vxe-table-column>
                    <vxe-table-column
                      :title="$t('m.Time')"
                      min-width="96"
                    >
                      <template v-slot="{ row }">
                        <span>{{ submissionTimeFormat(row.time) }}</span>
                      </template>
                    </vxe-table-column>
                    <vxe-table-column
                      :title="$t('m.Memory')"
                      min-width="96"
                    >
                      <template v-slot="{ row }">
                        <span>{{ submissionMemoryFormat(row.memory) }}</span>
                      </template>
                    </vxe-table-column>
                    <vxe-table-column
                      :title="$t('m.Score')"
                      min-width="64"
                      v-if="problemData.problem.type == 1"
                    >
                      <template v-slot="{ row }">
                        <template v-if="contestID && row.score != null">
                          <el-tag
                            effect="plain"
                            size="medium"
                            :type="JUDGE_STATUS[row.status]['type']"
                          >{{ row.score }}</el-tag>
                        </template>
                        <template v-else-if="row.score != null">
                          <el-tooltip placement="top">
                            <div slot="content">
                              {{ $t('m.Problem_Score') }}：{{
                                row.score != null ? row.score : $t('m.Unknown')
                              }}
                            </div>
                            <el-tag
                              effect="plain"
                              size="medium"
                              :type="JUDGE_STATUS[row.status]['type']"
                            >{{ row.score }}</el-tag>
                          </el-tooltip>
                        </template>
                        <template v-else-if="
                            row.status == JUDGE_STATUS_RESERVE['Pending'] ||
                              row.status == JUDGE_STATUS_RESERVE['Compiling'] ||
                              row.status == JUDGE_STATUS_RESERVE['Judging']
                          ">
                          <el-tag
                            effect="plain"
                            size="medium"
                            :type="JUDGE_STATUS[row.status]['type']"
                          >
                            <i class="el-icon-loading"></i>
                          </el-tag>
                        </template>
                        <template v-else>
                          <el-tag
                            effect="plain"
                            size="medium"
                            :type="JUDGE_STATUS[row.status]['type']"
                          >--</el-tag>
                        </template>
                      </template>
                    </vxe-table-column>
                    <vxe-table-column
                      field="language"
                      :title="$t('m.Language')"
                      show-overflow
                      min-width="130"
                    >
                      <template v-slot="{ row }">
                        <el-tooltip
                          class="item"
                          effect="dark"
                          :content="$t('m.View_submission_details')"
                          placement="top"
                        >
                          <el-button
                            type="text"
                            @click="showSubmitDetail(row)"
                          >{{ row.language || '—' }}</el-button>
                        </el-tooltip>
                      </template>
                    </vxe-table-column>
                  </vxe-table>
                  <Pagination
                    :total="mySubmission_total"
                    :page-size="mySubmission_limit"
                    @on-change="getMySubmission"
                    :current.sync="mySubmission_currentPage"
                  ></Pagination>
                </div>
              </template>
            </el-tab-pane>

            <el-tab-pane
              name="extraFile"
              v-if="userExtraFile"
            >
              <span slot="label"><i class="fa fa-file-code-o"> {{ $t('m.Problem_Annex') }}</i>
              </span>
              <div id="js-extraFile">
                <el-divider></el-divider>
                <div>
                  <el-tag
                    :key="index"
                    v-for="(value, key, index) in userExtraFile"
                    class="extra-file"
                    :disable-transitions="false"
                    @click="showExtraFileContent(key, value)"
                  >
                    <i class="fa fa-file-code-o"> {{ key }}</i>
                  </el-tag>
                </div>
                <el-divider></el-divider>

                <div
                  class="markdown-body"
                  v-if="fileContent"
                >
                  <h3>
                    {{ fileName }}
                    <el-button
                      type="primary"
                      icon="el-icon-download"
                      size="small"
                      circle
                      @click="downloadExtraFile"
                      class="file-download"
                    ></el-button>
                  </h3>
                  <pre v-highlight="fileContent"><code class="c++"></code></pre>
                </div>
              </div>
            </el-tab-pane>
          </el-tabs>
        </div>
        </template>
        <template #editor>
        <ObjectiveAnswer v-if="isObjective" :problem="problemData.problem" />
        <div v-else class="problem-right">
          <el-card
            :padding="10"
            id="submit-code"
            shadow="always"
            class="submit-detail"
          >
            <PersonalRemoteSubmit
              v-if="supportsPersonalRemote && !contestUpsolveCodeforces"
              :key="'remote:' + draftIdentity"
              :scope="{ pid: problemID, cid: contestID, tid: trainingID, gid: groupID, virtualRunId: virtualRunId }"
              :source-problem="problemData.problem.problemId || ''"
              :code="code"
              :language="language"
              :disabled="(virtualRunId ? virtualRemaining <= 0 : problemSubmitDisabled) || submitDisabled"
              @active="personalRemoteActive = $event"
              @synced="refreshSubmissionState"
              @finished="refreshSubmissionState"
            />
            <CodeMirror
              ref="codeEditor"
              :key="draftIdentity"
              :value.sync="code"
              :languages="problemData.languages"
              :language.sync="language"
              :theme.sync="theme"
              :height.sync="height"
              :fontSize.sync="fontSize"
              :tabSize.sync="tabSize"
              @resetCode="onResetToTemplate"
              @changeTheme="onChangeTheme"
              @changeLang="onChangeLang"
              @getUserLastAccepetedCode="getUserLastAccepetedCode"
              @switchFocusMode="switchFocusMode"
              :openFocusMode.sync="openFocusMode"
              :openTestCaseDrawer.sync="openTestCaseDrawer"
              :problemTestCase="problemData.problem.examples"
              :pid="problemData.problem.id"
              :type="problemType"
              :isAuthenticated="isAuthenticated"
              :showPassedCode="!virtualRunId"
              :isRemoteJudge="problemData.problem.isRemote"
              :submitDisabled="submitDisabled"
              :proctoring="isProctoredContest"
              @proctor-paste="onProctorPaste"
              @test-judge-finished="onTestJudgeFinished"
            ></CodeMirror>
            <div id="js-right-bottom">
              <el-row>
                <el-col
                  :sm="24"
                  :md="10"
                  :lg="10"
                  style="margin-top:4px;"
                >
                  <div v-if="!isAuthenticated">
                    <el-alert
                      type="info"
                      show-icon
                      effect="dark"
                      :closable="false"
                    >{{ $t('m.Please_login_first') }}</el-alert>
                  </div>
                  <div
                    class="status"
                    v-if="statusVisible"
                  >
                    <template v-if="result.status == JUDGE_STATUS_RESERVE['sf']">
                      <span>{{ $t('m.Status') }}:</span>
                      <el-tag
                        effect="dark"
                        :color="submissionStatus.color"
                        @click.native="reSubmit(submissionId)"
                      >
                        <i class="el-icon-refresh"></i>
                        {{ submissionStatus.text }}
                      </el-tag>
                    </template>
                    <template v-else-if="result.status == JUDGE_STATUS_RESERVE['snr']">
                      <el-alert
                        type="warning"
                        show-icon
                        effect="dark"
                        :closable="false"
                      >{{ $t('m.Submitted_Not_Result') }}</el-alert>
                    </template>
                    <template v-else-if="
                        !contestID ||
                          (contestID &&
                            ContestRealTimePermission &&
                            contestRuleType == RULE_TYPE.OI) ||
                          (contestID &&
                            contestRuleType == RULE_TYPE.ACM)
                      ">
                      <span style="font-size: 14px;font-weight: bolder;">{{ $t('m.Status') }}:</span>
                      <el-tooltip
                        class="item"
                        effect="dark"
                        :content="$t('m.View_submission_details')"
                        placement="top"
                      >
                        <el-tag
                          effect="dark"
                          class="submission-status"
                          :color="submissionStatus.color"
                          @click.native="submissionRoute"
                        >
                          <template v-if="result.status == JUDGE_STATUS_RESERVE['Pending']
                          || result.status == JUDGE_STATUS_RESERVE['Compiling']
                          || result.status == JUDGE_STATUS_RESERVE['Judging']
                          || result.status == JUDGE_STATUS_RESERVE['Submitting']">
                            <i class="el-icon-loading"></i> {{ submissionStatus.text }}
                          </template>
                          <template v-else-if="result.status == JUDGE_STATUS_RESERVE.ac">
                            <i class="el-icon-success"> {{ submissionStatus.text }}</i>
                          </template>
                          <template v-else-if="result.status == JUDGE_STATUS_RESERVE.pa">
                            <i class="el-icon-remove"> {{ submissionStatus.text }}</i>
                          </template>
                          <template v-else>
                            <i class="el-icon-error"> {{ submissionStatus.text }}</i>
                          </template>
                        </el-tag>
                      </el-tooltip>
                    </template>
                  </div>
                  <div v-if="contestID && contestEnded && !virtualRunId && !statusVisible">
                    <el-alert
                      :type="contestUpsolveOpen && !contestUpsolveCodeforces ? 'info' : 'warning'"
                      show-icon
                      effect="dark"
                      :closable="false"
                    >{{ contestEndMessage }}</el-alert>
                  </div>
                </el-col>

                <el-col
                  :sm="24"
                  :md="14"
                  :lg="14"
                  style="margin-top:4px;"
                >
                  <template v-if="captchaRequired">
                    <div class="captcha-container">
                      <el-tooltip
                        v-if="captchaRequired"
                        content="Click to refresh"
                        placement="top"
                      >
                        <img
                          :src="captchaSrc"
                          @click="getCaptchaSrc"
                        />
                      </el-tooltip>
                      <el-input
                        v-model="captchaCode"
                        class="captcha-code"
                      />
                    </div>
                  </template>
                  <el-link v-if="virtualRun && virtualRun.cfContestId && codeforcesSourceUrl && (!supportsPersonalRemote || !personalRemoteActive)"
                    class="fl-right" type="primary" :href="codeforcesSourceUrl" target="_blank" rel="noopener noreferrer">
                    去 CF 提交 ↗
                  </el-link>
                  <el-button
                    v-else-if="!contestUpsolveCodeforces && (!supportsPersonalRemote || !personalRemoteActive)"
                    type="primary"
                    icon="el-icon-edit-outline"
                    size="small"
                    :loading="submitting"
                    @click.native="submitCode"
                    :disabled="(virtualRunId ? !virtualCanSubmit : problemSubmitDisabled) || submitted || submitDisabled"
                    class="fl-right"
                  >
                    <span v-if="submitting">{{ $t('m.Submitting') }}</span>
                    <span v-else>{{ $t(contestID && contestUpsolveOpen && !virtualRunId ? 'm.Submit_Upsolve' : 'm.Submit') }}</span>
                  </el-button>
                  <el-button
                    v-if="!submitDisabled"
                    size="small"
                    :type="openTestCaseDrawer ? 'primary' : 'default'"
                    plain
                    icon="el-icon-cpu"
                    class="fl-right"
                    style="margin-right: 10px;"
                    @click="openTestJudgeDrawer"
                  >
                    {{ $t('m.Online_Test') }}
                  </el-button>
                </el-col>
              </el-row>
            </div>
          </el-card>
        </div>
        </template>
        <template #learning>
          <LearningPanel ref="learningPanel" :show-recommendations="!$route.params.contestID" :show-visualizer="!isObjective"
            :export-problem="loading ? null : problemData.problem" :read-code="!isObjective ? readProblemEditor : null" />
        </template>
        <template v-for="card in workspaceCards" v-slot:[card.id]="{ tiled }">
          <LearningTool :key="card.id" :kind="card.id" :tiled="tiled" standalone active
            :export-problem="loading ? null : problemData.problem" :read-code="!isObjective ? readProblemEditor : null" />
        </template>
      </WorkspaceLayout>
    </div>
    <ProblemHorizontalMenu
      v-if="showProblemHorizontalMenu"
      :pid.sync="problemData.problem.id" 
      :cid="contestID"
      :tid="trainingID"
      ref="problemHorizontalMenu"
      :gid="groupID">
    </ProblemHorizontalMenu>

    <el-dialog
      :visible.sync="graphVisible"
      width="min(420px, 92vw)"
    >
      <div id="pieChart-detail">
        <ECharts
          :options="largePie"
          :initOptions="largePieInitOpts"
        ></ECharts>
      </div>
      <div slot="footer">
        <el-button
          @click="graphVisible = false"
          size="small"
        >{{
          $t('m.Close')
        }}</el-button>
      </div>
    </el-dialog>

    <el-dialog
      :visible.sync="submitPwdVisible"
      width="340px"
    >
      <el-form>
        <el-form-item
          :label="$t('m.Enter_the_contest_password')"
          required
        >
          <el-input
            :placeholder="$t('m.Enter_the_contest_password')"
            v-model="submitPwd"
            show-password
          ></el-input>
        </el-form-item>
        <el-button
          type="primary"
          round
          style="margin-left:130px"
          @click="checkContestPassword"
        >
          {{ $t('m.Submit') }}
        </el-button>
      </el-form>
    </el-dialog>
  </div>
</template>

<script>
import WorkspaceLayout from '@/components/oj/problem/WorkspaceLayout';
import ObjectiveAnswer from '@/components/oj/problem/ObjectiveAnswer';
import LearningPanel from '@/components/oj/learning/LearningPanel';
import LearningTool from '@/components/oj/learning/LearningTool';
import { learningCards } from '@/common/learning';
import ProblemMeta from '@/components/oj/learning/ProblemMeta';
import AiProblemHelp from '@/components/oj/ai/AiProblemHelp';
import RemoteLanguageSwitch from '@/components/oj/problem/RemoteLanguageSwitch';
import StatementHighlighter from '@/components/oj/problem/StatementHighlighter';
import { codeforcesProblemUrl } from '@/common/externalApi';
import problemWorkspace from '@/common/problemWorkspace';
import { readPreference } from '@/common/appearance';
import { mapGetters, mapActions } from "vuex";
import storage from "@/common/storage";
import utils from "@/common/utils";
import {
  JUDGE_STATUS,
  CONTEST_STATUS,
  JUDGE_STATUS_RESERVE,
  buildProblemCodeAndSettingKey,
  buildIndividualLanguageAndSettingKey,
  RULE_TYPE,
  PROBLEM_LEVEL,
} from "@/common/constants";
import { pie, largePie } from "./chartData";
import axios from 'axios';
import api from "@/common/api";
import aiApi from '@/common/aiApi';
import { responseData, errorMessage } from '@/common/objective';
import { publishAiPageContext } from '@/common/aiPageContext';
import { inspectCppCodeHints, buildVerdictPrompts } from '@/common/codeQuickHints';
import myMessage from "@/common/message";
import { addCodeBtn } from "@/common/codeblock";
import CodeMirror from "@/components/oj/common/CodeMirror.vue";
import PersonalRemoteSubmit from '@/components/oj/problem/PersonalRemoteSubmit.vue';
import ContestUpsolveMarks from '@/components/oj/contest/ContestUpsolveMarks.vue';
import Pagination from "@/components/oj/common/Pagination";
import ProblemHorizontalMenu from "@/components/oj/common/ProblemHorizontalMenu";
import Markdown from "@/components/oj/common/Markdown";
// 只显示这些状态的图形占用
const filtedStatus = ["wa", "ce", "ac", "pa", "tle", "mle", "re", "pe"];
const DEFAULT_CBM_POLICY = { minFailStreak: 3, cooldownSeconds: 900, mutedToday: false };

function hashCodeText(lang, code) {
  const input = String(lang || '') + '\n' + String(code || '').trim();
  let h = 2166136261;
  for (let i = 0; i < input.length; i++) {
    h ^= input.charCodeAt(i);
    h = (h * 16777619) >>> 0;
  }
  return h.toString(16);
}

export default {
  name: "ProblemDetails",
  mixins: [problemWorkspace],
  components: {
    ObjectiveAnswer,
    WorkspaceLayout,
    LearningPanel,
    LearningTool,
    ProblemMeta,
    AiProblemHelp,
    RemoteLanguageSwitch,
    StatementHighlighter,
    CodeMirror,
    PersonalRemoteSubmit,
    ContestUpsolveMarks,
    Pagination,
    ProblemHorizontalMenu,
    Markdown
  },
  data() {
    return {
      statusVisible: false,
      remoteStatementLanguage: 'local',
      virtualRun: null,
      virtualError: '',
      virtualClock: 0,
      virtualReceivedAt: 0,
      captchaRequired: false,
      graphVisible: false,
      submissionExists: false,
      problemStatusRequest: 0,
      captchaCode: "",
      captchaSrc: "",
      contestID: 0,
      groupID: null,
      problemID: "",
      trainingID: null,
      submitting: false,
      personalRemoteActive: true,
      code: "",
      language: "",
      isRemote: false,
      remoteBaseProblem: null,
      theme: "solarized",
      fontSize: "14px",
      tabSize: 4,
      height: 550,
      submissionId: "",
      submitted: false,
      submitDisabled: false,
      submitPwdVisible: false,
      submitPwd: "",
      result: {
        status: 9,
      },
      aiVerdictHistory: [],
      aiLastTestJudge: null,
      aiStaticHints: [],
      aiHintTimer: null,
      cbmClouds: [],
      cbmProblemFingerprint: '',
      cbmFailStreak: 0,
      cbmLastCheckedHash: '',
      cbmDismissedIds: [],
      cbmCancelSource: null,
      cbmContestBlocked: false,
      cbmPolicy: { ...DEFAULT_CBM_POLICY },
      cbmPolicyLoaded: false,
      problemData: {
        problem: {
          difficulty: 0,
        },
        problemCount: {},
        tags: [],
        languages: [],
        codeTemplate: {},
      },
      pie: pie,
      largePie: largePie,
      // echarts 无法获取隐藏dom的大小，需手动指定
      largePieInitOpts: {
        width: "380",
        height: "380",
      },
      JUDGE_STATUS_RESERVE: {},
      JUDGE_STATUS: {},
      PROBLEM_LEVEL: {},
      RULE_TYPE: {},
      toResetWatch: false,
      toWatchProblem: false,
      activeName: "problemDetail",
      loadingTable: false,
      mySubmission_total: 0,
      mySubmission_limit: 10,
      mySubmission_currentPage: 1,
      mySubmissions: [],
      loading: false,
      bodyClass: "",
      userExtraFile: null,
      fileContent: "",
      fileName: "",
      openTestCaseDrawer: false,
      openFocusMode: false,
      showProblemHorizontalMenu: false,
    };
  },
  created() {
    this.initProblemCodeAndSetting();
    this.JUDGE_STATUS_RESERVE = Object.assign({}, JUDGE_STATUS_RESERVE);
    this.JUDGE_STATUS = Object.assign({}, JUDGE_STATUS);
    this.PROBLEM_LEVEL = Object.assign({}, PROBLEM_LEVEL);
    this.RULE_TYPE = Object.assign({}, RULE_TYPE);
    let isFocusModePage = utils.isFocusModePage(this.$route.name);
    if (
      this.$route.name === "ProblemDetails" || isFocusModePage
    ) {
      this.bodyClass = "problem-body";
    }
    if(isFocusModePage && (this.$route.params.contestID || this.$route.params.trainingID)){
      this.contestID = this.$route.params.contestID;
      this.trainingID = this.$route.params.trainingID;
      this.showProblemHorizontalMenu = true;
    }
  },

  mounted() {
    this.init();
    this.resizeWatchHeight();
    this.virtualTimer = setInterval(() => {
      if (this.virtualRun) this.virtualClock = performance.now();
      if (!this.virtualRunId && this.$route.name === 'ContestFullProblemDetails' && this.contestUpsolveOpen) {
        this.$store.commit('nowAdd1s');
      }
    }, 1000);
    this.proctorSnapshotTimer = setInterval(() => {
      this.captureProctorSnapshot('TIMER');
    }, 25000);
    window.addEventListener('hoj-ai-access-changed', this.onAiAccessChanged);
  },
  beforeDestroy() {
    clearInterval(this.virtualTimer);
    clearInterval(this.proctorSnapshotTimer);
    clearTimeout(this.aiHintTimer);
    clearTimeout(this.refreshStatus);
    window.removeEventListener('hoj-ai-access-changed', this.onAiAccessChanged);
    this.abortAndClearCbm(false);
    publishAiPageContext(this._uid, null);
  },
  methods: {
    isAiProactiveAllowed() {
      return !this.contestID
        && !this.virtualRunId
        && !this.isObjective
        && !!(this.problemData && this.problemData.problem && this.problemData.problem.auth === 1);
    },
    scheduleAiCodeInspection() {
      clearTimeout(this.aiHintTimer);
      if (!this.isAiProactiveAllowed()) {
        this.aiStaticHints = [];
        publishAiPageContext(this._uid, null);
        return;
      }
      this.aiHintTimer = setTimeout(() => {
        if (this._isDestroyed || !this.isAiProactiveAllowed()) return;
        const snapshot = this.readProblemEditor();
        this.aiStaticHints = inspectCppCodeHints(snapshot.code, snapshot.language);
        this.publishCurrentAiPageContext();
      }, 1500);
    },
    publishCurrentAiPageContext() {
      if (!this.isAiProactiveAllowed()) {
        publishAiPageContext(this._uid, null);
        return;
      }
      const verdictPrompts = buildVerdictPrompts(this.aiVerdictHistory, this.aiLastTestJudge);
      const merged = verdictPrompts.concat(this.aiStaticHints)
        .sort((a, b) => (b.priority || 0) - (a.priority || 0))
        .slice(0, 3);
      const topAlert = merged.find(item => item.badge === 'error' || item.badge === 'warn');
      const uid = (this.$store.getters.userInfo && this.$store.getters.userInfo.uid) || '';
      publishAiPageContext(this._uid, {
        pageType: 'problem',
        route: this.$route.fullPath,
        uid,
        authEpoch: this.$store.getters.authEpoch,
        meta: {
          problemId: String(this.problemID || ''),
          language: this.language || '',
          recentVerdictCount: this.aiVerdictHistory.length,
        },
        quickPrompts: merged,
        alertHint: topAlert
          ? { id: topAlert.id, tone: topAlert.badge, tooltip: topAlert.label }
          : null,
      });
    },
    onTestJudgeFinished(resData) {
      if (!this.isAiProactiveAllowed() || !resData) return;
      if (Number(resData.status) === Number(JUDGE_STATUS_RESERVE.ac)) {
        this.aiLastTestJudge = null;
        this.resetCbmOnAc();
      } else {
        this.aiLastTestJudge = { status: resData.status, stderr: resData.stderr, ts: Date.now() };
        this.recordCbmFailure('SELF_TEST', resData.status);
      }
      this.publishCurrentAiPageContext();
    },
    onAiAccessChanged() {
      this.cbmPolicyLoaded = false;
      this.cbmPolicy = { ...DEFAULT_CBM_POLICY };
      this.abortAndClearCbm(true);
    },
    abortAndClearCbm(markBlocked) {
      if (this.cbmCancelSource) {
        this.cbmCancelSource.cancel('cbm-aborted');
        this.cbmCancelSource = null;
      }
      this.cbmClouds = [];
      this.cbmProblemFingerprint = '';
      if (markBlocked) {
        this.cbmContestBlocked = true;
      }
    },
    resetCbmOnAc() {
      this.cbmFailStreak = 0;
      this.abortAndClearCbm(false);
    },
    recordCbmFailure(triggerSource, rawStatus) {
      if (this.cbmPolicy && this.cbmPolicy.mutedToday) return;
      const st = Number(rawStatus);
      if (st === Number(JUDGE_STATUS_RESERVE.ac)
        || st === Number(JUDGE_STATUS_RESERVE.ce)
        || st === Number(JUDGE_STATUS_RESERVE.ca)
        || st === Number(JUDGE_STATUS_RESERVE.se)) {
        return;
      }
      this.cbmFailStreak += 1;
      const threshold = Math.max(2, Math.min(5, Number(this.cbmPolicy && this.cbmPolicy.minFailStreak) || DEFAULT_CBM_POLICY.minFailStreak));
      if (this.cbmFailStreak >= threshold) {
        this.triggerCbmCheck(triggerSource, String(st));
      }
    },
    applyCbmPolicy(policy) {
      if (!policy || typeof policy !== 'object') return;
      const streak = Math.max(2, Math.min(5, Number(policy.minFailStreak) || DEFAULT_CBM_POLICY.minFailStreak));
      const cooldown = Math.max(60, Number(policy.cooldownSeconds) || DEFAULT_CBM_POLICY.cooldownSeconds);
      this.cbmPolicy = {
        minFailStreak: streak,
        cooldownSeconds: cooldown,
        mutedToday: policy.mutedToday === true,
      };
    },
    async loadCbmPolicyIfNeeded() {
      if (!this.isAuthenticated || !this.isAiProactiveAllowed() || this.cbmPolicyLoaded || this.cbmContestBlocked) return;
      try {
        const res = await aiApi.aiSettings({ hojInlineError: true });
        if (this._isDestroyed || !this.isAiProactiveAllowed()) return;
        const settings = res && res.data ? res.data.data : null;
        if (!settings) return;
        if (settings.contestBlocked === true) {
          this.abortAndClearCbm(true);
          return;
        }
        this.applyCbmPolicy(settings.cbmPolicy);
        this.cbmPolicyLoaded = true;
      } catch (_) {
      }
    },
    async triggerCbmCheck(triggerSource, verdict) {
      if (this.cbmDisabled || (this.cbmPolicy && this.cbmPolicy.mutedToday) || !this.problemID) return;
      const snapshot = this.readProblemEditor();
      const nonEmptyLines = String(snapshot.code || '').split(/\r?\n/).filter(line => line.trim().length > 0).length;
      if (nonEmptyLines < 15) return;
      const codeHash = hashCodeText(snapshot.language, snapshot.code);
      if (codeHash === this.cbmLastCheckedHash) return;

      if (this.cbmCancelSource) {
        this.cbmCancelSource.cancel('cbm-superseded');
      }
      const source = axios.CancelToken.source();
      this.cbmCancelSource = source;
      const targetProblemId = String(this.problemID);
      try {
        const res = await aiApi.aiProblemCbmCheck({
          reference: {
            kind: 'PROGRAMMING',
            problemId: targetProblemId,
            groupId: this.groupID ? Number(this.groupID) : null,
          },
          language: snapshot.language || '',
          code: snapshot.code || '',
          triggerSource,
          verdict,
        }, { cancelToken: source.token });
        if (this._isDestroyed || this.cbmDisabled || source !== this.cbmCancelSource || String(this.problemID || '') !== targetProblemId) {
          return;
        }
        const data = res && res.data ? res.data.data : null;
        if (!data) return;
        if (data.cbmPolicy) {
          this.applyCbmPolicy(data.cbmPolicy);
          this.cbmPolicyLoaded = true;
        }
        if (data.blocked === true) {
          this.abortAndClearCbm(true);
          return;
        }
        if (data.reason === 'MUTED_TODAY') {
          this.cbmClouds = [];
          return;
        }
        if (!data.eligible) {
          return;
        }
        this.cbmLastCheckedHash = codeHash;
        const incoming = Array.isArray(data.clouds) ? data.clouds : [];
        const visible = incoming.filter(item => item && item.constraintId && !this.cbmDismissedIds.includes(item.constraintId));
        this.cbmProblemFingerprint = data.problemFingerprint || '';
        this.cbmClouds = visible.slice(0, 1);
      } catch (err) {
        if (axios.isCancel(err)) return;
        const status = err && err.response ? err.response.status : 0;
        if (status === 403) {
          this.abortAndClearCbm(true);
        }
      } finally {
        if (this.cbmCancelSource === source) {
          this.cbmCancelSource = null;
        }
      }
    },
    sendCbmFeedback(cloud, eventType) {
      const pid = this.problemData && this.problemData.problem ? Number(this.problemData.problem.id) : 0;
      if (!pid || !this.cbmProblemFingerprint || !cloud || !cloud.constraintId || this.cbmDisabled) return;
      aiApi.aiProactiveFeedback({
        pid,
        problemFingerprint: this.cbmProblemFingerprint,
        constraintId: cloud.constraintId,
        category: cloud.category || 'STATEMENT',
        eventType,
      }).catch(() => {});
    },
    onCbmShown(cloud) {
      this.sendCbmFeedback(cloud, 'SHOWN');
    },
    onCbmDismiss(cloud) {
      if (cloud && cloud.constraintId && !this.cbmDismissedIds.includes(cloud.constraintId)) {
        this.cbmDismissedIds = this.cbmDismissedIds.concat([cloud.constraintId]);
      }
      this.cbmClouds = this.cbmClouds.filter(item => !cloud || item.constraintId !== cloud.constraintId);
      this.sendCbmFeedback(cloud, 'DISMISSED');
    },
    onCbmMuteToday(cloud) {
      this.cbmPolicy = { ...this.cbmPolicy, mutedToday: true };
      this.sendCbmFeedback(cloud, 'MUTE_TODAY');
      this.abortAndClearCbm(false);
    },
    onCbmAsk(cloud) {
      this.sendCbmFeedback(cloud, 'CLICKED');
      if (!cloud || !cloud.checkQuestion || this.cbmDisabled) return;
      window.dispatchEvent(new CustomEvent('hoj-ai-open-problem', {
        detail: {
          prefillQuestion: '关于题面约束核对：「' + cloud.checkQuestion + '」请结合我当前代码帮我排查哪里和题意不一致，先不要直接给完整代码。',
        },
      }));
    },
    readProblemEditor() {
      const component = this.$refs.codeEditor;
      const editor = component && component.editor;
      return { code: editor ? editor.getValue() : this.code, language: this.language };
    },
    onProctorPaste({ charCount, origin }) {
      if (!this.isProctoredContest || !this.contestID) return;
      if (this.contest && this.contest.allowLocalIde) return;
      api.contestProctorEvents({
        cid: Number(this.contestID),
        events: [{ displayId: String(this.problemID || ''), eventType: origin || 'PASTE', charCount: Number(charCount) || 0 }],
      }).catch(() => {});
      this.captureProctorSnapshot('PASTE');
    },
    captureProctorSnapshot(triggerType) {
      if (!this.isProctoredContest || !this.contestID || !this.problemID) return;
      if (this.contest && this.contest.allowLocalIde && triggerType !== 'SUBMIT') return;
      const currentCode = this.readProblemEditor().code || '';
      const lastLen = this._lastProctorSnapLen || 0;
      const delta = currentCode.length - lastLen;
      if (triggerType === 'TIMER' && Math.abs(delta) < 30) return;
      this._lastProctorSnapLen = currentCode.length;
      api.contestProctorSnapshot({
        cid: Number(this.contestID),
        displayId: String(this.problemID),
        language: this.language || '',
        triggerType,
        deltaChars: delta,
        codeText: currentCode,
      }).catch(() => {});
    },
    changeRemoteLanguage({ pid, language, content }) {
      if (this.contestID || this.groupID || !this.remoteBaseProblem || this.remoteBaseProblem.id !== pid || this.problemData.problem.id !== pid) return;
      const problem = { ...this.remoteBaseProblem };
      if (language !== 'local' && content) {
        ['title', 'description', 'input', 'output', 'hint', 'timeLimit', 'memoryLimit'].forEach(field => { problem[field] = content[field]; });
        problem.examples = utils.stringToExamples(content.examples || '');
      }
      this.remoteStatementLanguage = language || 'local';
      this.problemData.problem = problem;
    },
    ...mapActions(["changeDomTitle"]),
    initProblemCodeAndSetting() {
      this.code = "";
      // 获取缓存中的该题的做题代码，代码语言，代码风格
      let problemCodeAndSetting = storage.get(
        buildProblemCodeAndSettingKey(
          this.$route.params.problemID,
          this.$route.params.contestID
        )
      );
      this.legacyDraft = !this.virtualRunId && problemCodeAndSetting && problemCodeAndSetting.code ? problemCodeAndSetting : null;
      this.language = '';
      let individualLanguageAndSetting = storage.get(
        buildIndividualLanguageAndSettingKey()
      );
      if (individualLanguageAndSetting) {
        this.language = individualLanguageAndSetting.language;
        this.theme = individualLanguageAndSetting.theme;
        this.fontSize = individualLanguageAndSetting.fontSize;
        this.tabSize = individualLanguageAndSetting.tabSize;
      }
      this.restoreWorkspaceDraft();
    },
    handleClickTab({ name }) {
      if (name == "mySubmission" && this.isAuthenticated) {
        this.getMySubmission();
      }
    },
    getMySubmission() {
      let params = {
        onlyMine: true,
        currentPage: this.mySubmission_currentPage,
        problemID: this.problemID,
        contestID: this.contestID,
        completeProblemID: true,
        gid: this.groupID,
        limit: this.mySubmission_limit,
      };
      if (this.contestID) {
        if (this.contestStatus == CONTEST_STATUS.SCHEDULED) {
          params.beforeContestSubmit = true;
        } else {
          params.beforeContestSubmit = false;
        }
        params.containsEnd = true;
      }
      let func = this.contestID
        ? "getContestSubmissionList"
        : "getSubmissionList";
      this.loadingTable = true;
      api[func](this.mySubmission_limit, utils.filterEmptyValue(params))
        .then(
          (res) => {
            let data = res.data.data;
            this.mySubmissions = data.records;
            this.mySubmission_total = data.total;
            this.loadingTable = false;
          },
          (err) => {
            this.loadingTable = false;
          }
        )
        .catch(() => {
          this.loadingTable = false;
        });
    },
    async refreshProblemStatus() {
      const pid = this.problemData.problem.id;
      if (!pid || !this.isAuthenticated || this.loading) return;
      const pageRequest = this.problemRequest;
      const statusRequest = ++this.problemStatusRequest;
      const authEpoch = this.$store.getters.authEpoch;
      try {
        const response = await api.getUserProblemStatus([pid], !!this.contestID, this.contestID, this.groupID, true);
        if (this._isDestroyed || !this.isAuthenticated || pageRequest !== this.problemRequest ||
            statusRequest !== this.problemStatusRequest || authEpoch !== this.$store.getters.authEpoch) return;
        const status = response.data.data[pid];
        if (!status) return;
        this.problemData.myStatus = status.status;
        this.problemData.acceptedInContest = status.acceptedInContest === true;
        this.$set(this.problemData, 'upsolve', status.upsolve);
        this.submissionExists = status.status !== JUDGE_STATUS_RESERVE.ns;
      } catch (_) {
        // Keep the last known problem status when a refresh fails.
      }
    },
    refreshSubmissionState() {
      this.refreshProblemStatus();
      if (this.activeName === 'mySubmission' && this.isAuthenticated) this.getMySubmission();
      if (this.showProblemHorizontalMenu && this.$refs.problemHorizontalMenu) {
        this.$refs.problemHorizontalMenu.getFullScreenProblemList();
      }
    },
    getStatusColor(status) {
      return "el-tag el-tag--medium status-" + JUDGE_STATUS[status].color;
    },
    submissionTimeFormat(time) {
      return utils.submissionTimeFormat(time);
    },

    submissionMemoryFormat(memory) {
      return utils.submissionMemoryFormat(memory);
    },

    showSubmitDetail(row) {
      if (row.cid != 0) {
        // 比赛提交详情
        this.$router.push({
          name: "ContestSubmissionDetails",
          params: {
            contestID: this.$route.params.contestID,
            problemID: row.displayId,
            submitID: row.submitId,
          },
        });
      } else if (this.groupID) {
        this.$router.push({
          name: "GroupSubmissionDetails",
          params: {
            submitID: row.submitId,
          },
        });
      } else {
        this.$router.push({
          name: "SubmissionDetails",
          params: { submitID: row.submitId },
        });
      }
    },

    resizeWatchHeight() {
      const base = Math.max(320, Math.min(600, window.innerHeight - 420));
      this.height = this.openTestCaseDrawer ? Math.min(320, base) : base;
      this.refreshWorkspaceEditor();
    },
    init() {
      const request = this.problemRequest = (this.problemRequest || 0) + 1;
      this.virtualRun = null;
      this.virtualError = '';
      if (this.virtualRunId) {
        this.activeName = 'problemDetail';
        this.loadVirtualRun(request);
      }
      this.submissionExists = false;
      this.remoteBaseProblem = null;
      this.contestID = this.$route.params.contestID || 0;
      this.trainingID = this.$route.params.trainingID || null;
      this.groupID = this.$route.params.groupID || null;
      this.showProblemHorizontalMenu = !this.virtualRunId && !!(this.contestID || this.trainingID);
      this.userExtraFile = null;
      this.openTestCaseDrawer = false;
      if(this.$route.name === "ContestFullProblemDetails"){
        this.$store.dispatch('getContest');
      }
      this.openFocusMode = utils.isFocusModePage(this.$route.name);
      if (this.$route.params.contestID) {
        this.contestID = this.$route.params.contestID;
      }
      if (this.$route.params.groupID) {
        this.groupID = this.$route.params.groupID;
      }
      this.problemID = this.$route.params.problemID;
      this.remoteStatementLanguage = 'local';
      if (this.$route.params.trainingID) {
        this.trainingID = this.$route.params.trainingID;
      }
      let func =
        this.$route.name === "ContestProblemDetails" ||
        this.$route.name === "ContestFullProblemDetails"
          ? "getContestProblem"
          : "getProblem";
      this.loading = true;
      api[func](this.problemID, this.contestID, this.groupID, true).then(
        (res) => {
          if (request !== this.problemRequest) return;
          let result = res.data.data;
          this.changeDomTitle({ title: result.problem.title });
          result.myStatus = JUDGE_STATUS_RESERVE.ns;
          result.acceptedInContest = false;

          result.problem.examples = utils.stringToExamples(
            result.problem.examples
          );
          if (result.problem.userExtraFile) {
            this.userExtraFile = JSON.parse(result.problem.userExtraFile);
          }

          this.remoteBaseProblem = { ...result.problem };
          this.problemData = result;

          this.loading = false;

          this.refreshProblemStatus();
          this.loadCbmPolicyIfNeeded();

          this.isRemote = result.problem.isRemote;
          this.changePie(result.problemCount);

          if (this.problemData.languages.length && !this.problemData.languages.includes(this.language)) {
            this.language = this.problemData.languages[0];
            const draft = readPreference(this.draftIdentity + ':' + encodeURIComponent(this.language), null);
            this.code = draft ? draft.code : '';
          }
          const template = (this.problemData.codeTemplate || {})[this.language];
          const draft = readPreference(this.draftIdentity + ':' + encodeURIComponent(this.language), null);
          if (this.code === '' && !draft && template) this.code = template;
          this.$nextTick((_) => {
            addCodeBtn();
          });
        },
        (err) => {
          if (request !== this.problemRequest) return;
          this.submitDisabled = true;
          this.loading = false;
        }
      );
      
      if(this.activeName == "mySubmission"){
        this.getMySubmission();
      }
    },
    async loadVirtualRun(request) {
      try {
        const run = responseData(await api.programmingVirtualRun(this.virtualRunId));
        if (request !== this.problemRequest) return;
        const params = this.$route.params;
        const scope = run.kind === 'training' ? params.trainingID : params.contestID;
        if (String(scope) !== String(run.targetId) || !run.problems.some(problem => problem.displayId === params.problemID)) {
          this.virtualError = '该题不在本轮 VP 题单中';
          return;
        }
        this.virtualRun = run;
        this.virtualReceivedAt = this.virtualClock = performance.now();
      } catch (error) {
        if (request === this.problemRequest) this.virtualError = errorMessage(error);
      }
    },
    changePie(problemData) {
      let total = problemData.total;
      let acNum = problemData.ac;
      // 该状态结果数为0的不显示,同时一些无关参数也排除
      for (let k in problemData) {
        if (problemData[k] == 0 || filtedStatus.indexOf(k) === -1) {
          delete problemData[k];
        }
      }

      let data = [
        { name: "WA", value: total - acNum },
        { name: "AC", value: acNum },
      ];
      this.pie.series[0].data = data;
      // 只把大图的AC selected下，这里需要做一下deepcopy
      let data2 = JSON.parse(JSON.stringify(data));
      data2[1].selected = true;
      this.largePie.series[1].data = data2;

      // 根据结果设置legend,没有提交过的legend不显示
      let legend = Object.keys(problemData).map((ele) =>
        (ele + "").toUpperCase()
      );
      if (legend.length === 0) {
        legend.push("AC", "WA");
      }
      this.largePie.legend.data = legend;

      // 把ac的数据提取出来放在最后
      let acCount = problemData.ac;
      delete problemData.ac;

      let largePieData = [];
      Object.keys(problemData).forEach((ele) => {
        largePieData.push({
          name: (ele + "").toUpperCase(),
          value: problemData[ele],
        });
      });
      largePieData.push({ name: "AC", value: acCount });
      this.largePie.series[0].data = largePieData;
    },

    goProblemSubmission() {
      if (this.contestID) {
        this.$router.push({
          name: "ContestSubmissionList",
          params: { contestID: this.contestID },
          query: { problemID: this.problemID, completeProblemID: true },
        });
      } else if (this.groupID) {
        this.$router.push({
          name: "GroupSubmissionList",
          query: {
            problemID: this.problemID,
            completeProblemID: true,
            gid: this.groupID,
          },
        });
      } else {
        this.$router.push({
          name: "SubmissionList",
          query: {
            problemID: this.problemID,
            completeProblemID: true,
          },
        });
      }
    },
    goProblemDiscussion() {
      if (this.groupID) {
        this.$router.push({
          name: "GroupProblemDiscussion",
          params: { problemID: this.problemID, groupID: this.groupID },
        });
      } else {
        this.$router.push({
          name: "ProblemDiscussion",
          params: { problemID: this.problemID },
        });
      }
    },

    onChangeLang(newLang) {
      this.saveCurrentDraft();
      const saved = readPreference(this.draftIdentity + ':' + encodeURIComponent(newLang), null);
      this.code = saved && typeof saved.code === 'string' ? saved.code : (this.problemData.codeTemplate || {})[newLang] || '';
      this.language = newLang;
      this.saveCurrentDraft();
    },
    onChangeTheme(newTheme) {
      this.theme = newTheme;
    },
    onResetToTemplate() {
      const context = this.draftIdentity;
      this.$confirm(
        this.$i18n.t("m.Are_you_sure_you_want_to_reset_your_code"),
        "Tips",
        {
          cancelButtonText: this.$i18n.t("m.Cancel"),
          confirmButtonText: this.$i18n.t("m.OK"),
          type: "warning",
        }
      )
        .then(() => {
          if (this._isDestroyed || context !== this.draftIdentity) return;
          let codeTemplate = this.problemData.codeTemplate;
          if (codeTemplate && codeTemplate[this.language]) {
            this.code = codeTemplate[this.language];
          } else {
            this.code = "";
          }
        })
        .catch(() => {});
    },
    getUserLastAccepetedCode() {
      if (this.virtualRunId) return;
      const context = this.draftIdentity;
      if (this.problemData.myStatus != 0) {
        this.$notify.error({
          title: this.$i18n.t("m.Error"),
          message: this.$i18n.t(
            "m.You_havenot_passed_the_problem_so_you_cannot_get_the_code_passed_recently"
          ),
          duration: 4000,
          offset: 50,
        });
        return;
      }
      this.$confirm(
        this.$i18n.t(
          "m.Are_you_sure_you_want_to_get_your_recent_accepted_code"
        ),
        "Tips",
        {
          cancelButtonText: this.$i18n.t("m.Cancel"),
          confirmButtonText: this.$i18n.t("m.OK"),
          type: "warning",
        }
      )
        .then(() => {
          if (this._isDestroyed || context !== this.draftIdentity) return;
          api
            .getUserLastAccepetedCode(
              this.problemData.problem.id,
              this.contestID
            )
            .then((res) => {
              if (this._isDestroyed || context !== this.draftIdentity) return;
              this.code = res.data.data.code;
              let lang = res.data.data.language;
              if (lang && this.problemData.languages.includes(lang)) {
                this.language = lang;
              }
            });
        })
        .catch(() => {});
    },
    checkSubmissionStatus() {
      const context = this.draftIdentity;
      const submitId = this.submissionId;
      // 使用setTimeout避免一些问题
      if (this.refreshStatus) {
        // 如果之前的提交状态检查还没有停止,则停止,否则将会失去timeout的引用造成无限请求
        clearTimeout(this.refreshStatus);
      }
      const checkStatus = () => {
        if (this._isDestroyed || context !== this.draftIdentity || submitId !== this.submissionId) return;
        api.getSubmission(submitId).then(
          (res) => {
            if (this._isDestroyed || context !== this.draftIdentity || submitId !== this.submissionId) return;
            this.result.status = res.data.data.submission.status;
            if (Object.keys(res.data.data.submission).length !== 0) {
              // status不为判题和排队中才表示此次判题结束
              if (
                res.data.data.submission.status !=
                  JUDGE_STATUS_RESERVE["Pending"] &&
                res.data.data.submission.status !=
                  JUDGE_STATUS_RESERVE["Compiling"] &&
                res.data.data.submission.status !=
                  JUDGE_STATUS_RESERVE["Judging"]
              ) {
                this.submitting = false;
                this.submitted = false;
                clearTimeout(this.refreshStatus);
                if (this.isAiProactiveAllowed()) {
                  const sub = res.data.data.submission || {};
                  if (Number(sub.status) === Number(JUDGE_STATUS_RESERVE.ac)) {
                    this.aiVerdictHistory = [];
                    this.aiLastTestJudge = null;
                    this.resetCbmOnAc();
                  } else {
                    this.aiVerdictHistory = this.aiVerdictHistory
                      .concat([{ submitId, status: sub.status, errorMessage: sub.errorMessage }])
                      .slice(-5);
                    this.recordCbmFailure('SUBMISSION', sub.status);
                  }
                  this.publishCurrentAiPageContext();
                }
                this.init();
                if (!this.contestID && !this.groupID && !this.virtualRunId && submitId && this.problemData && this.problemData.problem && this.problemData.problem.id) {
                  this.$root.$emit("hoj:practice-submitted", { pid: this.problemData.problem.id, submitId });
                }
                if(this.showProblemHorizontalMenu){
                  this.$refs.problemHorizontalMenu.getFullScreenProblemList();
                }
              } else {
                this.refreshStatus = setTimeout(checkStatus, 2000);
              }
            } else {
              this.refreshStatus = setTimeout(checkStatus, 2000);
            }
          },
          (res) => {
            if (this._isDestroyed || context !== this.draftIdentity || submitId !== this.submissionId) return;
            this.submitting = false;
            clearTimeout(this.refreshStatus);
          }
        );
      };
      // 设置每2秒检查一下该题的提交结果
      this.refreshStatus = setTimeout(checkStatus, 2000);
    },

    checkContestPassword() {
      // 密码为空，需要重新输入
      if (!this.submitPwd) {
        myMessage.warning(this.$i18n.t("m.Enter_the_contest_password"));
        return;
      }
      api.registerContest(this.contestID + "", this.submitPwd).then(
        (res) => {
          this.$store.commit("contestSubmitAccess", { submitAccess: true });
          this.submitPwdVisible = false;
          this.submitCode();
        },
        (res) => {}
      );
    },

    submitCode() {
      const context = this.draftIdentity;
      if (this.virtualRunId && !this.virtualCanSubmit) {
        myMessage.error(this.virtualTitle);
        return;
      }
      if (this.code.trim() === "") {
        myMessage.error(this.$i18n.t("m.Code_can_not_be_empty"));
        return;
      }

      if (this.code.length > 65535) {
        myMessage.error(this.$i18n.t("m.Code_Length_can_not_exceed_65535"));
        return;
      }

      // 比赛题目需要检查是否有权限提交
      if (!this.virtualRunId && !this.canSubmit && this.$route.params.contestID) {
        this.submitPwdVisible = true;
        return;
      }

      this.submissionId = "";
      this.result = { status: 9 };
      this.submitting = true;
      let data = {
        pid: this.problemID, // 如果是比赛题目就为display_id
        language: this.language,
        code: this.code,
        cid: this.contestID,
        tid: this.trainingID,
        gid: this.groupID,
        isRemote: this.isRemote,
      };
      if (this.virtualRunId) {
        data.virtualRunId = this.virtualRunId;
        data.cid = 0;
        data.tid = null;
      }
      if (this.captchaRequired) {
        data.captcha = this.captchaCode;
      }
      const submitFunc = (data, detailsVisible) => {
        if (this._isDestroyed || context !== this.draftIdentity) return;
        this.statusVisible = true;
        api.submitCode(data).then(
          (res) => {
            if (this._isDestroyed || context !== this.draftIdentity) return;
            this.captureProctorSnapshot('SUBMIT');
            this.submissionId = res.data.data && res.data.data.submitId;
            // 定时检查状态
            this.submitting = false;
            this.submissionExists = true;
            if (!detailsVisible) {
              myMessage.success(this.$i18n.t("m.Submit_code_successfully"));
              return;
            } else {
              myMessage.success(this.$i18n.t("m.Submit_code_successfully"));
            }
            // 更新store的可提交权限
            if (!this.virtualRunId && !this.canSubmit) {
              this.$store.commit("contestIntoAccess", { access: true });
            }
            this.submitted = true;
            this.checkSubmissionStatus();
          },
          (res) => {
            if (this._isDestroyed || context !== this.draftIdentity) return;
            // this.getCaptchaSrc();
            // if (res.data.data.startsWith('Captcha is required')) {
            //   this.captchaRequired = true;
            // }
            this.submitting = false;
            this.statusVisible = false;
          }
        );
      };

      if (
        !this.virtualRunId && this.contestRuleType === RULE_TYPE.OI &&
        !this.ContestRealTimePermission
      ) {
        if (this.submissionExists) {
          this.$confirm(
            this.$i18n.t(
              "m.You_have_submission_in_this_problem_sure_to_cover_it"
            ),
            "Warning",
            {
              confirmButtonText: this.$i18n.t("m.OK"),
              cancelButtonText: this.$i18n.t("m.Cancel"),
              type: "warning",
            }
          )
            .then(() => {
              // 暂时解决对话框与后面提示对话框冲突的问题(否则一闪而过）
              setTimeout(() => {
                submitFunc(data, false);
              }, 1000);
            })
            .catch(() => {
              if (context === this.draftIdentity) this.submitting = false;
            });
        } else {
          submitFunc(data, false);
        }
      } else {
        submitFunc(data, true);
      }
    },

    reSubmit(submitId) {
      const context = this.draftIdentity;
      this.result = { status: 9 };
      this.submitting = true;
      api.reSubmitRemoteJudge(submitId).then(
        (res) => {
          if (this._isDestroyed || context !== this.draftIdentity) return;
          myMessage.success(this.$i18n.t("m.Resubmitted_Successfully"));
          this.submitted = true;
          this.checkSubmissionStatus();
        },
        (err) => {
          if (this._isDestroyed || context !== this.draftIdentity) return;
          this.submitting = false;
          this.statusVisible = false;
        }
      );
    },

    showExtraFileContent(name, content) {
      this.fileName = name;
      this.fileContent = content;
      this.$nextTick((_) => {
        addCodeBtn();
      });
    },
    downloadExtraFile() {
      utils.downloadFileByText(this.fileName, this.fileContent);
    },

    getLevelColor(difficulty) {
      return utils.getLevelColor(difficulty);
    },
    getLevelName(difficulty) {
      return utils.getLevelName(difficulty);
    },
    goUserHome(username) {
      this.$router.push({
        path: "/user-home",
        query: { username },
      });
    },
    calcOIRankScore(score, difficulty) {
      return Math.round(0.1 * score + 2 * difficulty);
    },

    onCopy(event) {
      myMessage.success(this.$i18n.t("m.Copied_successfully"));
    },
    onCopyError(e) {
      myMessage.error(this.$i18n.t("m.Copied_failed"));
    },
    openTestJudgeDrawer() {
      this.openTestCaseDrawer = !this.openTestCaseDrawer;
    },
    openSampleVisualizer() {
      if (this.$refs.workspaceLayout) this.$refs.workspaceLayout.openTool('visualizer');
      this.$nextTick(() => {
        if (this.$refs.learningPanel) this.$refs.learningPanel.openTab('visualizer');
      });
    },
    switchFocusMode(isOpen) {
      this.openFocusMode = isOpen;
      this.$router.push({
        name: utils.getSwitchFoceusModeRouteName(this.$route.name),
        query: this.virtualRunId ? { vp: this.virtualRunId } : undefined,
        params: {
          trainingID: this.trainingID,
          contestID: this.contestID,
          problemID: this.problemID,
          groupID: this.groupID,
        },
      });
    },
    beforeLeaveDo(cid){
      this.abortAndClearCbm(false);
      this.saveCurrentDraft();
      clearInterval(this.refreshStatus);
      storage.set(buildIndividualLanguageAndSettingKey(), {
        language: this.language,
        theme: this.theme,
        fontSize: this.fontSize,
        tabSize: this.tabSize,
      });
    },
    submissionRoute() {
      if (!this.submissionId) return;
      if (this.virtualRunId) {
        this.$router.push({ name: "SubmissionDetails", params: { submitID: this.submissionId } });
      } else if (this.contestID) {
        this.$router.push({
          name: "ContestSubmissionDetails",
          params: {
            contestID: this.contestID,
            problemID: this.problemID,
            submitID: this.submissionId,
          },
        });
      } else if (this.groupID) {
        this.$router.push({
          name: "GroupSubmissionDetails",
          params: { submitID: this.submissionId, gid: this.groupID },
        });
      } else {
        this.$router.push({
          name: "SubmissionDetails",
          params: { submitID: this.submissionId },
        });
      }
    },
  },
  computed: {
    learningLesson() {
      const lesson = this.$route.query.learningLesson;
      return this.$route.name === 'ProblemDetails' && !this.virtualRunId && typeof lesson === 'string' && /^[a-z][a-z0-9-]{0,48}$/.test(lesson) ? lesson : null;
    },
    virtualRunId() {
      const value = this.$route.query.vp;
      return /^[1-9][0-9]{0,17}$/.test(String(value)) ? String(value) : null;
    },
    virtualRemaining() {
      const run = this.virtualRun;
      return run ? Math.max(0, Math.ceil((run.endsAt - run.serverNow - this.virtualClock + this.virtualReceivedAt) / 1000)) : 0;
    },
    virtualCanSubmit() { return this.virtualRun && !this.virtualRun.cfContestId && this.virtualRemaining > 0; },
    virtualTitle() {
      if (this.virtualError) return this.virtualError;
      if (!this.virtualRun) return '正在读取 VP';
      if (this.virtualRemaining === 0) return '本轮 VP 已结束';
      const n = this.virtualRemaining;
      return 'VP 剩余 ' + [Math.floor(n / 3600), Math.floor(n / 60) % 60, n % 60].map(value => String(value).padStart(2, '0')).join(':');
    },
    problemNotesKey() {
      return 'notes:' + this.draftIdentity;
    },
    statementHighlightKey() {
      return 'hl:' + this.draftIdentity + ':' + this.remoteStatementLanguage;
    },
    statementSignature() {
      const p = this.problemData && this.problemData.problem ? this.problemData.problem : {};
      return [p.id || '', this.remoteStatementLanguage, (p.description || '').length, (p.input || '').length, (p.output || '').length, (p.hint || '').length].join(':');
    },
    workspaceCards() {
      return learningCards.map(card => ({
        ...card,
        available: (!card.practiceOnly || (!this.$route.params.contestID && !this.virtualRunId)) &&
          (!card.programmingOnly || !this.isObjective),
      }));
    },
    codeforcesSourceUrl() {
      const problem = this.problemData.problem;
      if (this.virtualRun && this.virtualRun.cfContestId) {
        const round = this.virtualRun.cfContestId;
        const prefix = 'CF-' + round;
        if (problem.problemId && problem.problemId.startsWith(prefix)) {
          return 'https://codeforces.com/contest/' + round + '/problem/' +
            encodeURIComponent(problem.problemId.slice(prefix.length));
        }
      }
      return problem.isRemote ? codeforcesProblemUrl(problem.problemId) : '';
    },
    showStatementSource() {
      const source = this.problemData.problem.source;
      return !this.contestID && source
        && !(this.codeforcesSourceUrl && /^codeforces$/i.test(source.replace(/<[^>]*>/g, '').trim()));
    },
    supportsPersonalRemote() {
      const problemId = this.problemData.problem.problemId || '';
      const isRemotePlatform = /^(?:(CF|GYM|AC)-|NC-[1-9][0-9]{0,11}(?:-[A-Za-z][A-Za-z0-9]{0,15})?$)/.test(problemId);
      if (this.virtualRunId) {
        return !this.isObjective && this.problemData.problem.isRemote
          && this.virtualRun && Boolean(this.virtualRun.cfContestId)
          && this.virtualRemaining > 0 && /^CF-/.test(problemId);
      }
      return !this.isObjective && this.problemData.problem.isRemote && isRemotePlatform;
    },
    isObjective() { return ['SINGLE_CHOICE', 'MULTIPLE_CHOICE', 'TRUE_FALSE', 'FILL_BLANK'].includes(this.problemData.problem.questionType); },
    cbmDisabled() {
      return !this.isAuthenticated || !this.isAiProactiveAllowed() || this.cbmContestBlocked;
    },
    problemTitleStatus() {
      if (!this.isAuthenticated || this.loading || this.isObjective) return '';
      if (this.virtualRunId) {
        const run = this.virtualRun;
        const slot = run && run.problems.find(problem => problem.displayId === this.$route.params.problemID);
        return slot && run.submissions.some(row => row.slotId === slot.slotId && row.status === JUDGE_STATUS_RESERVE.ac)
          ? 'Problem_Status_Contest_Solved' : '';
      }
      if (!this.contestID) return this.problemData.myStatus === JUDGE_STATUS_RESERVE.ac ? 'Problem_Status_Solved' : '';
      if (this.contestRuleType === RULE_TYPE.ACM) {
        return this.problemData.acceptedInContest ? 'Problem_Status_Contest_Solved' : '';
      }
      return this.contestRuleType === RULE_TYPE.OI && !this.ContestRealTimePermission && this.submissionExists
        ? 'Problem_Status_Submitted' : '';
    },
    ...mapGetters([
      "problemSubmitDisabled",
      "contestRuleType",
      "ContestRealTimePermission",
      "contestStatus",
      "contestUpsolveOpen",
      "contestUpsolveDeadline",
      "isAuthenticated",
      "canSubmit",
      "websiteConfig"
    ]),
    contest() {
      return this.$store.state.contest.contest;
    },
    isProctoredContest() {
      const c = this.contest || {};
      const isAdmin = this.$store.getters.isContestAdmin;
      return Boolean(this.contestID) && !this.virtualRunId && !this.contestEnded
        && c.status === 0 && Number(c.proctorMode) > 0 && !isAdmin;
    },
    contestEnded() {
      return this.contestStatus === CONTEST_STATUS.ENDED;
    },
    contestUpsolveCodeforces() {
      const problem = this.problemData.problem;
      return !!this.contestID && this.contestEnded && !this.virtualRunId &&
        problem.isRemote && /^(CF|GYM)-/.test(problem.problemId || '');
    },
    contestEndMessage() {
      if (this.contestUpsolveCodeforces) return this.$t('m.Upsolve_CF_Unavailable');
      if (!this.contest.allowEndSubmit) return this.$t('m.Contest_has_ended');
      return this.contestUpsolveOpen
        ? this.$t('m.Upsolve_Deadline', { deadline: this.contestUpsolveDeadline.format('YYYY-MM-DD HH:mm') })
        : this.$t('m.Upsolve_Closed');
    },
    submissionStatus() {
      return {
        text: JUDGE_STATUS[this.result.status]["name"],
        color: JUDGE_STATUS[this.result.status]["rgb"],
      };
    },
    isShowProblemDiscussion() {
      if (!this.contestID) {
        if (this.groupID) {
          if (this.websiteConfig.openGroupDiscussion) {
            return true;
          }
        } else {
          if (this.websiteConfig.openPublicDiscussion) {
            return true;
          }
        }
      }
      return false;
    },
    problemType() {
      if (this.contestID) {
        return "contest";
      } else if (this.groupID) {
        return "group";
      } else {
        return "public";
      }
    },
  },
  beforeRouteLeave(to, from, next) {
    this.beforeLeaveDo(from.params.contestID)
    if(this.$route.name === "ContestFullProblemDetails"){
      this.$store.commit('clearContest');
    }
    next();
  },
  beforeRouteUpdate (to, from, next) {
    this.beforeLeaveDo(from.params.contestID)
    next();
  },
  watch: {
    openTestCaseDrawer() { this.resizeWatchHeight(); },
    code() { this.scheduleAiCodeInspection(); },
    language() { this.scheduleAiCodeInspection(); },
    contestID() {
      this.scheduleAiCodeInspection();
      if (this.contestID) this.abortAndClearCbm(true);
    },
    virtualRunId() {
      this.scheduleAiCodeInspection();
      if (this.virtualRunId) this.abortAndClearCbm(true);
    },
    $route() {
      this.aiVerdictHistory = [];
      this.aiLastTestJudge = null;
      this.aiStaticHints = [];
      this.cbmFailStreak = 0;
      this.cbmLastCheckedHash = '';
      this.cbmDismissedIds = [];
      this.cbmContestBlocked = false;
      this.cbmPolicyLoaded = false;
      this.abortAndClearCbm(false);
      clearTimeout(this.aiHintTimer);
      publishAiPageContext(this._uid, null);
      this.initProblemCodeAndSetting();
      this.submitted = false;
      this.submitDisabled = false;
      this.submitting = false;
      this.statusVisible = false;
      this.init();
    },
    isAuthenticated(newVal) {
      this.cbmPolicyLoaded = false;
      if (!newVal) {
        this.cbmPolicy = { ...DEFAULT_CBM_POLICY };
        this.abortAndClearCbm(false);
      }
      if (newVal === true) {
        this.submitted = false;
        this.submitDisabled = false;
        this.submitting = false;
        this.statusVisible = false;
        this.init();
      }
    },
    activeName() {
      this.resizeWatchHeight();
    },
  },
};
</script>
<style>
.katex .katex-mathml {
  position: absolute;
  clip: rect(1px, 1px, 1px, 1px);
  padding: 0;
  border: 0;
  height: 1px;
  width: 1px;
  overflow: hidden;
}
</style>

<style scoped>
.learning-problem-back { margin: 0 0 14px; font-size: 14px; }
.learning-problem-back a { color: var(--accent); }
.problem-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
}
.problem-title-row > span:first-child { overflow-wrap: anywhere; }
.problem-status-badge {
  padding: 2px 7px;
  border: 1px solid var(--line, #d8e5eb);
  border-radius: 6px;
  background: var(--soft, #f4f8fa);
  color: var(--text, #233e4c);
  font-size: 12px;
  font-weight: 500;
  line-height: 1.3;
  white-space: nowrap;
}
.problem-status-badge.is-accepted {
  border-color: #c3e4cf;
  background: #eaf7ee;
  color: #256541;
}
:root[data-theme='dark'] .problem-status-badge.is-accepted {
  border-color: #376754;
  background: #203f33;
  color: #a2deba;
}
.problem-menu {
  float: left;
}
a {
  color: var(--accent, #217c9e) !important;
}
.problem-menu span {
  margin-left: 5px;
}
.el-link {
  font-size: 16px !important;
}
.author-name {
  font-size: 14px !important;
  color: var(--muted, #657c88) !important;
}
.question-intr {
  margin-top: 20px;
  border-radius: 8px;
  border: 1px solid var(--line, #d8e5eb);
  border-left: 3px solid var(--accent, #217c9e);
  background: var(--soft, #f4f8fa);
  padding: 10px 12px;
  line-height: 1.8;
  margin-bottom: 10px;
  font-size: 14px;
}

.extra-file {
  margin: 10px;
  cursor: pointer;
}
.file-download {
  vertical-align: bottom;
  float: right;
  margin-right: 5px;
}

.submit-detail {
  height: 100%;
}

/deep/.el-tabs--border-card > .el-tabs__content {
  padding-top: 0px;
  padding-right: 0px;
  padding-bottom: 0px;
}

.js-left {
  padding-right: 15px;
}
@media screen and (min-width: 992px) {
  .problem-body {
    margin-left: -2% ;
    margin-right: -2%;
  }
  .js-left {
    height: 730px !important;
    overflow-y: auto;
  }
  #js-extraFile {
    overflow-y: auto;
  }
  #js-submission {
    overflow-y: auto;
  }
  .submit-detail {
    overflow-y: auto;
  }
  .js-right {
    height: 635px !important;
  }
  #js-right-bottom {
    height: 49px;
  }
  .problem-menu {
    float: right;
  }
  .problem-menu span {
    margin-left: 10px;
  }
  .question-intr {
    margin-top: 6px;
  }
}

@media screen and (min-width: 992px) {
  .problem-box {
    width: 100%;
    height: 100%;
    overflow: hidden;
  }
  .problem-left {
    width: 50%; /*左侧初始化宽度*/
    height: 100%;
    overflow-y: auto;
    overflow-x: hidden;
    float: left;
  }
  .problem-resize {
    cursor: col-resize;
    position: absolute;
    top: 330px;
    left: 50%;
    background-color: #d6d6d6;
    border-radius: 5px;
    width: 10px;
    height: 50px;
    background-size: cover;
    background-position: center;
    font-size: 32px;
    color: white;
  }
  .problem-resize:hover .right-fold {
    display: block;
  }
  .problem-resize:hover .fold:before {
    content: "";
    position: absolute;
    display: block;
    width: 6px;
    height: 24px;
    left: -6px;
  }
  .right-fold {
    position: absolute;
    display: none;
    font-weight: bolder;
    margin-left: 15px;
    margin-top: -35px;
    cursor: pointer;
    z-index: 1000;
    text-align: center;
  }
  .left-fold {
    position: absolute;
    font-weight: bolder;
    margin-left: -40px;
    margin-top: 10px;
    cursor: pointer;
    z-index: 1000;
    text-align: center;
  }
  .fold:hover {
    color: #409eff;
    background: #fff;
  }

  /*拖拽区鼠标悬停样式*/
  .problem-resize:hover {
    color: #444444;
  }
  .problem-right {
    height: 100%;
    float: left;
    width: 50%;
  }
}

@media screen and (max-width: 992px) {
  .submit-detail {
    padding-top: 20px;
  }
  .submit-detail {
    height: 100%;
  }
}
/deep/ .el-card__header {
  border-bottom: 0px;
  padding-bottom: 0px;
}
/deep/ .el-card__body{
  padding-bottom: 5px !important;
}
#right-column {
  flex: none;
  width: 220px;
}

#problem-content {
  margin-top: -40px;
}
#problem-content .title {
  font-size: 16px;
  font-weight: 600;
  margin: 25px 0 8px 0;
  color: var(--accent, #217c9e);
}
#problem-content .copy {
  padding-left: 8px;
}

.hint-content {
  margin: 1em 0;
  font-size: 15px !important;
}

.md-content {
  margin: 1em;
  font-size: 15px;
}
.flex-container {
  display: flex;
  width: 100%;
  max-width: 100%;
  justify-content: space-around;
  align-items: flex-start;
  flex-flow: row nowrap;
}

.example {
  align-items: stretch;
  flex-wrap: wrap;
  gap: 12px;
}
.example-input,
.example-output {
  flex: 1 1 240px;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.example pre {
  flex: 1 1 auto;
  align-self: stretch;
  border-style: solid;
  background: transparent;
  padding: 5px 10px;
  white-space: pre;
  margin-top: 10px;
  margin-bottom: 10px;
  background: var(--soft, #f4f8fa);
  border: 1px dashed var(--line, #d8e5eb);
  overflow: auto;
  font-size: 1.1em;
}
#submit-code {
  height: auto;
}
#submit-code .status {
  float: left;
}
.submission-status:hover {
  cursor: pointer;
}
#submit-code .status span {
  margin-left: 10px;
}
.captcha-container {
  display: inline-block;
}
.captcha-container .captcha-code {
  width: auto;
  margin-top: -20px;
  margin-left: 20px;
}

.fl-right {
  float: right;
}
/deep/.el-dialog__body {
  padding: 10px 10px !important;
}
#pieChart .echarts {
  height: 250px;
  width: 210px;
}
#pieChart #detail {
  position: absolute;
  right: 10px;
  top: 10px;
}
/deep/.echarts {
  width: 350px;
  height: 350px;
}
#pieChart-detail {
  /* margin-top: 20px; */
  height: 350px;
}
.tj-btn {
  margin-right: 15px;
  float: right;
  cursor: pointer;
}
.tj-btn.non-active {
  border: 1px solid #32ca99;
}
.tj-btn.non-active:hover {
  background-color: #d5f1eb;
}
.tj-btn.active {
  background-color: #67c23a;
  border-color: #67c23a;
  color: #fff;
}
</style>
