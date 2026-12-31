<template>
  <div class="ai-assistant">
    <button
      ref="launcher"
      type="button"
      class="ai-launcher"
      :class="{ 'is-open': open }"
      :title="open ? '收起 AI 助教' : (activeAlertHint ? activeAlertHint.tooltip : 'AI 助教')"
      :aria-label="open ? '收起 AI 助教' : '打开 AI 助教'"
      @click="open ? close() : show()"
    >
      <span class="ai-launcher-icon ai-launcher-sparkle" aria-hidden="true">
        <svg viewBox="0 0 24 24" width="22" height="22" fill="none">
          <path d="M12 2.75l1.92 5.33a2 2 0 0 0 1.25 1.25L20.5 11.25l-5.33 1.92a2 2 0 0 0-1.25 1.25L12 19.75l-1.92-5.33a2 2 0 0 0-1.25-1.25L3.5 11.25l5.33-1.92a2 2 0 0 0 1.25-1.25L12 2.75z" fill="currentColor" />
          <path d="M18.6 3.6l.65 1.8.65-1.8 1.8-.65-1.8-.65-.65-1.8-.65 1.8-1.8.65 1.8.65z" fill="currentColor" opacity="0.85" />
        </svg>
      </span>
      <span class="ai-launcher-icon ai-launcher-close" aria-hidden="true">
        <i class="el-icon-close" />
      </span>
      <span v-if="!open && activeAlertHint" class="ai-launcher-dot" :class="'is-' + activeAlertHint.tone" aria-hidden="true" />
    </button>
    <section v-if="open" ref="panel" class="ai-popup" :class="{ 'is-expanded': expanded }" role="dialog" aria-label="AI 助教" tabindex="-1" @keydown.esc.stop="escapePanel">
      <header class="ai-header">
        <div class="ai-header-brand">
          <h2>AI 助教</h2>
          <span
            v-if="authenticated && ready"
            class="ai-header-model-badge"
            :title="knowledgeOnly ? '站内知识检索' : (settings.model || currentModelBadge)"
          >{{ currentModelBadge }}</span>
        </div>
        <div class="ai-header-actions">
          <button
            type="button"
            class="ai-header-icon-btn ai-expand-btn"
            :title="expanded ? '切换标准宽度' : '宽屏展开'"
            :aria-label="expanded ? '切换标准宽度' : '宽屏展开'"
            @click="expanded = !expanded"
          >
            <i :class="expanded ? 'el-icon-copy-document' : 'el-icon-full-screen'" aria-hidden="true" />
          </button>
          <button
            v-if="authenticated && ready"
            type="button"
            class="ai-header-icon-btn"
            :title="tab === 'settings' ? '返回对话' : '模型设置'"
            :aria-label="tab === 'settings' ? '返回对话' : '模型设置'"
            :disabled="saving || testing"
            @click="selectTab(tab === 'settings' ? 'chat' : 'settings')"
          >
            <i :class="tab === 'settings' ? 'el-icon-chat-dot-round' : 'el-icon-setting'" aria-hidden="true" />
          </button>
          <button class="ai-header-icon-btn ai-close" type="button" aria-label="关闭 AI 助教" title="关闭" @click="close">
            <i class="el-icon-close" aria-hidden="true" />
          </button>
        </div>
      </header>
      <div v-if="!authenticated" class="ai-panel-state">
        <h3>登录后向助教提问</h3>
        <el-button type="primary" size="small" @click="login">登录</el-button>
      </div>
      <div v-else-if="!ready" class="ai-panel-state">
        <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon>
          <el-button type="text" @click="loadSettings()">重新加载</el-button>
        </el-alert>
        <p v-else role="status"><i class="el-icon-loading" aria-hidden="true" /> 正在读取模型设置</p>
      </div>
      <template v-else>
        <el-alert v-if="settings.contestBlocked" class="ai-contest-alert" title="比赛结束后恢复 AI 助教"
          type="info" :closable="false" show-icon />
        <form v-if="tab === 'settings'" class="ai-settings" @submit.prevent="saveSettings">
          <div v-if="settings.sharedAvailable" class="ai-shared-banner">
            <strong>团队公共模型已就绪：{{ settings.sharedModel }}</strong>
            <small>
              <template v-if="settings.hasPersonalKey">当前优先使用你的个人 API Key（不消耗公共额度）。</template>
              <template v-else-if="settings.sharedRemainingToday < 0">今日公共额度不限，无需填写 Key 即可直接使用。</template>
              <template v-else>今日剩余公共额度：{{ settings.sharedRemainingToday }} / {{ settings.sharedDailyLimit }} 次；也可在下方配置个人 Key 优先使用。</template>
            </small>
          </div>
          <p class="ai-settings-intro">
            配置个人 OpenAI 兼容服务（可选，保存后优先于团队公共模型）。
            <router-link v-if="isAdminRole" to="/admin/ai-model" class="ai-admin-pool-link" @click.native="close">管理员配置公共模型池</router-link>
          </p>
          <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
          <label for="ai-base-url">API 基础地址</label>
          <el-input id="ai-base-url" v-model="form.baseUrl" :disabled="saving || pending || fetchingModels"
            placeholder="https://服务域名/v1" autocomplete="off" :maxlength="512" />
          <small>使用 HTTPS 基础地址及端口 443 或 8443，省略 chat/completions。</small>
          <label for="ai-key">API Key</label>
          <el-input id="ai-key" v-model="form.apiKey" type="password" :disabled="saving || pending || fetchingModels"
            :placeholder="settings.hasPersonalKey ? '已保存个人密钥，留空保留' : '填写你的 API Key'" autocomplete="new-password" :maxlength="4096" />
          <small>密钥由后端加密保存。更换地址时请填写对应的密钥。</small>
          <label for="ai-model">模型名称</label>
          <div class="ai-model-picker">
            <el-select
              id="ai-model"
              v-model="form.model"
              filterable
              :disabled="saving || pending || fetchingModels"
              :placeholder="modelOptions.length ? '请选择上游模型' : '点击右侧获取模型列表'"
              no-data-text="请先点击右侧「获取模型」"
              class="ai-model-select"
            >
              <el-option v-for="item in modelOptions" :key="item" :label="item" :value="item" />
            </el-select>
            <el-button
              size="small"
              icon="el-icon-refresh"
              :loading="fetchingModels"
              :disabled="saving || pending || !form.baseUrl.trim()"
              @click="fetchModels(false)"
            >获取模型</el-button>
          </div>
          <small>由后端从上游 <code>/models</code> 拉取可用模型，无需手动输入。</small>
          <div class="ai-settings-actions">
            <el-button native-type="submit" type="primary" size="small" :loading="saving" :disabled="pending || fetchingModels || !form.model">保存个人设置</el-button>
            <el-button v-if="settings.hasPersonalKey" size="small" :loading="testing"
              :disabled="blocked || saving || pending || settingsDirty" @click="testSettings">测试连接</el-button>
            <el-button v-if="settings.hasPersonalKey" type="text" size="small" :disabled="saving || pending" @click="removeSettings">删除个人配置</el-button>
          </div>
          <small v-if="settings.hasPersonalKey">测试会发送一条短消息，可能产生少量费用。</small>
          <el-alert v-if="diagnostic && !settingsDirty" :title="diagnostic.text" :type="diagnostic.ok ? 'success' : 'error'" :closable="false" show-icon />
        </form>
        <div v-else class="ai-chat">
          <div v-if="availableProblem && !knowledgeOnly || messages.length" class="ai-context">
            <div v-if="availableProblem && !knowledgeOnly" class="ai-topic">
              <span>当前题</span>
              <strong :title="problemTitle">{{ problemTitle }}</strong>
            </div>
            <button v-if="messages.length" class="ai-text-button ai-clear" type="button" :disabled="pending" @click="clearChat()">
              清空对话
            </button>
          </div>
            <div v-if="onKnowledgeRoute && !settings.configured && !tutoringProblem" class="ai-panel-state ai-knowledge-guide">
              <p>当前页面已内置站内知识检索；配置模型后可在此进行对话辅导、规划待办与讲义解释。</p>
              <div class="ai-settings-actions">
                <el-button type="primary" size="small" @click="selectTab('settings')">打开模型设置</el-button>
                <router-link v-if="$route.query.view !== 'search'" :to="{ name: 'Knowledge', query: { view: 'search' } }"
                  class="el-button el-button--default el-button--small" @click.native="close">前往查知识</router-link>
              </div>
            </div>
            <template v-else>
            <div ref="history" class="ai-history" role="log" aria-live="polite" aria-label="学习对话" tabindex="0">
              <div v-if="!messages.length && !blocked" class="ai-empty ai-welcome">
                <div class="ai-welcome-emblem" aria-hidden="true">
                  <svg viewBox="0 0 24 24" width="24" height="24" fill="none">
                    <path d="M12 2.75l1.92 5.33a2 2 0 0 0 1.25 1.25L20.5 11.25l-5.33 1.92a2 2 0 0 0-1.25 1.25L12 19.75l-1.92-5.33a2 2 0 0 0-1.25-1.25L3.5 11.25l5.33-1.92a2 2 0 0 0 1.25-1.25L12 2.75z" fill="currentColor" />
                  </svg>
                </div>
                <h3>{{ knowledgeOnly ? '想查什么？' : '你卡在哪一步？' }}</h3>
                <p class="ai-welcome-sub">{{ knowledgeOnly ? '搜索站内讲义与模板，精确定位相关内容' : '粘贴代码、描述思路或直接询问题意' }}</p>
                <div v-if="!knowledgeOnly" class="ai-prompts ai-welcome-prompts">
                  <div v-for="(prompt, pIdx) in mergedEmptyPrompts.slice(0, 3)" :key="prompt.id || prompt.label" class="ai-welcome-prompt-row" :class="prompt.badge ? 'is-' + prompt.badge : ''">
                    <button type="button" class="ai-welcome-prompt-btn" :disabled="pending"
                      @click="applyQuickPrompt(prompt.question)">
                      <span class="ai-welcome-prompt-icon" aria-hidden="true">
                        <i :class="promptIcon(prompt, pIdx)" />
                      </span>
                      <span class="ai-welcome-prompt-label">{{ prompt.label }}</span>
                      <i class="el-icon-arrow-right ai-welcome-prompt-arrow" aria-hidden="true" />
                    </button>
                    <button v-if="prompt.id" type="button" class="ai-hint-dismiss" aria-label="忽略提示" @click.stop="dismissHint(prompt.id)">×</button>
                  </div>
                </div>
              </div>
              <article v-for="(message, index) in messages" :key="index" class="ai-message" :class="'ai-message-' + message.role">
                <strong class="ai-message-speaker">{{ message.role === 'user' ? '你' : '助教' }}</strong>
                <p v-if="message.role === 'user'" class="ai-user-text">{{ message.content }}</p>
                <template v-else>
                  <div v-if="message.knowledge && message.knowledge.generationFailed" role="alert" class="ai-reply-error">
                    {{ message.knowledge.generationError || message.content || '模型回答未完成，可查看检索到的原文。' }}
                  </div>
                  <KnowledgeAnswer v-if="message.knowledge && message.knowledge.claims && message.knowledge.claims.length"
                    :claims="message.knowledge.claims" :citations="message.knowledge.citations" :citation-route="citationRoute" />
                  <KnowledgeText v-else-if="message.content && !message.diagram" class="ai-message-prose" :content="message.content"
                    :format="message.todo || message.knowledgeSearch && !message.knowledge.modelUsed ? 'text' : 'markdown'" />
                  <section v-if="message.contestImportDraft" class="ai-contest-import-card" aria-label="导入比赛或训练确认">
                    <div class="ai-import-head">
                      <strong>{{ message.contestImportDraft.title }}</strong>
                      <span class="ai-import-meta">{{ message.contestImportDraft.source }} · {{ message.contestImportDraft.problemCount }} 题 · 默认 {{ Math.round((message.contestImportDraft.durationSeconds || 18000) / 60) }} 分钟</span>
                    </div>
                    <template v-if="message.contestImportDraft.importedResult">
                      <p class="ai-import-done">
                        已成功导入：
                        <router-link v-if="message.contestImportDraft.importedResult.contestId" :to="'/contest/' + message.contestImportDraft.importedResult.contestId" @click.native="close">
                          查看比赛 #{{ message.contestImportDraft.importedResult.contestId }}
                        </router-link>
                        <router-link v-else-if="message.contestImportDraft.importedResult.trainingId" :to="'/training/' + message.contestImportDraft.importedResult.trainingId" @click.native="close">
                          查看训练 #{{ message.contestImportDraft.importedResult.trainingId }}
                        </router-link>
                        <span v-if="message.contestImportDraft.importedResult.ghostTeamCount != null">
                          （正式赛 {{ message.contestImportDraft.importedResult.ghostTeamCount }} 队 / {{ message.contestImportDraft.importedResult.ghostSubmissionCount }} 条提交）
                        </span>
                      </p>
                    </template>
                    <div v-else class="ai-import-form">
                      <el-select
                        v-if="message.contestImportDraft.candidates && message.contestImportDraft.candidates.length > 1"
                        v-model="message.contestImportDraft.contestKey"
                        size="mini"
                        style="width: 100%"
                        :disabled="message.contestImportDraft.importing"
                        @change="refreshContestImportCandidate(message.contestImportDraft)"
                      >
                        <el-option
                          v-for="item in message.contestImportDraft.candidates"
                          :key="item.contestKey"
                          :label="item.title + ' (' + item.contestKey + ')'"
                          :value="item.contestKey"
                        />
                      </el-select>
                      <div class="ai-import-row">
                        <el-radio-group v-model="message.contestImportDraft.targetType" size="mini" :disabled="message.contestImportDraft.importing">
                          <el-radio-button label="CONTEST">比赛</el-radio-button>
                          <el-radio-button label="TRAINING">训练</el-radio-button>
                        </el-radio-group>
                        <el-switch
                          v-if="message.contestImportDraft.hasGhostBoard && message.contestImportDraft.targetType === 'CONTEST'"
                          v-model="message.contestImportDraft.includeGhostBoard"
                          :disabled="message.contestImportDraft.importing"
                          active-text="含正式赛榜"
                        />
                      </div>
                      <el-input v-model="message.contestImportDraft.title" size="mini" placeholder="名称" :disabled="message.contestImportDraft.importing" />
                      <div v-if="message.contestImportDraft.targetType === 'CONTEST'" class="ai-import-times">
                        <el-date-picker
                          v-model="message.contestImportDraft.startTime"
                          type="datetime"
                          size="mini"
                          value-format="yyyy-MM-ddTHH:mm:ss"
                          placeholder="开始时间"
                          :disabled="message.contestImportDraft.importing"
                          style="width: 100%"
                        />
                        <el-date-picker
                          v-model="message.contestImportDraft.endTime"
                          type="datetime"
                          size="mini"
                          value-format="yyyy-MM-ddTHH:mm:ss"
                          placeholder="结束时间"
                          :disabled="message.contestImportDraft.importing"
                          style="width: 100%"
                        />
                      </div>
                      <p v-if="message.contestImportDraft.importError" class="ai-import-error">{{ message.contestImportDraft.importError }}</p>
                      <el-button type="primary" size="mini" :loading="message.contestImportDraft.importing" @click="confirmContestImport(message.contestImportDraft)">确认导入</el-button>
                    </div>
                  </section>
                  <section v-if="message.studyPlan" class="ai-study-plan" aria-label="学习方案">
                    <strong>学习方案</strong>
                    <ul>
                      <li v-for="slot in message.studyPlan.slots" :key="slot.slotId">
                        <time :datetime="slot.date">{{ slot.date }}</time>
                        <span>{{ slot.title }}</span>
                        <small>{{ slot.minutes }} 分钟</small>
                      </li>
                    </ul>
                    <el-button v-if="isCurrentStudyPlan(message.studyPlan)" size="small" type="primary"
                      :disabled="blocked || pending" @click="saveStudyPlan">保存到待办</el-button>
                  </section>
                  <section v-if="message.diagram && !blocked" class="ai-diagram-result">
                    <KnowledgeDiagram :diagram="message.diagram" />
                    <div v-if="message.diagramRunId === activeDiagramRunId" class="ai-diagram-actions">
                      <small v-if="message.diagramSaved" role="status">{{ message.diagramSaved }}</small>
                      <template v-else>
                        <select v-if="!message.diagramOrigin && message.diagram.nodes.length > 1" v-model="message.diagramNode"
                          :disabled="pending" aria-label="选择续画节点">
                          <option value="">按描述选择起点</option>
                          <option v-for="node in message.diagram.nodes" :key="node.id" :value="node.id">{{ node.label }}</option>
                        </select>
                        <el-button size="small" :disabled="pending" @click="extendPreview(message)">续画</el-button>
                        <el-button v-if="destinationForDiagram(message)" size="small" type="primary" :disabled="pending"
                          @click="saveDiagram(message)">{{ diagramSaveLabel(message) }}</el-button>
                      </template>
                    </div>
                  </section>
                  <LearningPomodoro v-if="message === latestPomodoro && !blocked" :storage-key="timerKey" />
                  <router-link v-if="message.trainingPlan" :to="trainingListRoute" @click.native="close">查看我的训练清单</router-link>
                  <template v-if="message.knowledge">
                    <div v-if="message.knowledge.unansweredQuestions && message.knowledge.unansweredQuestions.length" class="ai-unanswered">
                      <strong>暂缺依据的问题</strong>
                      <ul><li v-for="(item, n) in message.knowledge.unansweredQuestions" :key="n">{{ item }}</li></ul>
                    </div>
                    <details v-if="message.knowledge.items && message.knowledge.items.length" class="ai-reply-sources">
                      <summary>站内讲义（{{ message.knowledge.items.length }} 条）</summary>
                      <div v-for="item in message.knowledge.items" :key="item.chunkId" class="ai-source">
                        <router-link :to="citationRoute(item)">{{ item.title }}</router-link>
                        <p>{{ item.excerpt }}</p>
                      </div>
                    </details>
                    <div v-if="message.knowledgeSearch && message.knowledge.items.length && !message.knowledge.modelUsed"
                      class="ai-source-actions">
                      <small v-if="settings.configured">仅发送本次问题和参考片段。</small>
                      <el-button type="text" :disabled="blocked || pending" @click="explainKnowledge(message, index)">
                        {{ settings.configured ? '用我的模型继续解释' : '配置模型以继续解释' }}
                      </el-button>
                    </div>
                  </template>
                  <small v-if="message.codeReceipt" class="ai-code-receipt">
                    <i class="el-icon-document" aria-hidden="true" />{{ message.codeReceipt }}
                  </small>
                  <div v-if="message.toolTrace && message.toolTrace.length" class="ai-tool-trace" aria-label="站内工具调用记录">
                    <span v-for="(step, sIdx) in message.toolTrace" :key="sIdx" class="ai-tool-chip">
                      {{ step.label }}<template v-if="step.summary"> · {{ step.summary }}</template>
                    </span>
                  </div>
                  <details v-if="message.sampleRuns && message.sampleRuns.length" class="ai-sample-runs">
                    <summary>沙箱试跑结果（{{ message.sampleRuns.length }} 组）</summary>
                    <div v-for="(run, rIdx) in message.sampleRuns" :key="rIdx" class="ai-sample-run-item">
                      <div class="ai-sample-run-head">
                        <strong>{{ run.label || ('样例 ' + (rIdx + 1)) }}</strong>
                        <span class="ai-sample-verdict" :class="{ 'is-ok': run.matched === true, 'is-fail': run.matched === false }">{{ run.verdict }}</span>
                        <small v-if="run.timeMs !== null && run.timeMs !== undefined">{{ run.timeMs }} ms / {{ run.memoryKb || 0 }} KB</small>
                      </div>
                      <pre v-if="run.input">{{ '输入:\n' + run.input }}</pre>
                      <pre v-if="run.expectedSource === 'statement'">{{ '题面预期输出\n' + run.expectedOutput }}</pre>
                      <pre v-else-if="run.modelPrediction">{{ '模型推测（未核验）\n' + run.modelPrediction }}</pre>
                      <pre v-if="run.actualOutput">{{ '实际:\n' + run.actualOutput }}</pre>
                      <pre v-if="run.stderr" class="ai-sample-stderr">{{ '诊断:\n' + run.stderr }}</pre>
                    </div>
                  </details>
                  <div v-if="canSaveClaim(message)" class="ai-memory-action">
                    <small v-if="message.claimSaved" class="ai-claim-saved">
                      <i class="el-icon-check" aria-hidden="true" /> 已记入学习卡点
                    </small>
                    <form v-else-if="savingClaimIndex === index" class="ai-claim-form" @submit.prevent="confirmSaveClaim(message)">
                      <el-input v-model="claimDraft" size="mini" :maxlength="200" :disabled="savingClaim"
                        placeholder="提炼这条错因或卡点…" />
                      <el-button native-type="submit" size="mini" type="primary" :loading="savingClaim"
                        :disabled="!claimDraft.trim()">保存</el-button>
                      <button type="button" class="ai-text-button" :disabled="savingClaim" @click="cancelSaveClaim">取消</button>
                    </form>
                    <button v-else type="button" class="ai-text-button ai-claim-btn" :disabled="savingClaim"
                      @click="startSaveClaim(message, index)">记为学习卡点</button>
                  </div>
                </template>
              </article>
              <p v-if="pending && !testing" class="ai-pending" role="status">
                <i class="el-icon-loading" aria-hidden="true" /> {{ pendingText }}
                <button v-if="streamAbort" type="button" class="ai-text-button ai-stop-stream" @click="stopStream">停止</button>
              </p>
            </div>
            <form class="ai-compose" @submit.prevent="send">
              <div v-if="messages.length && contextualQuickPrompts.length && !blocked && !knowledgeOnly" class="ai-proactive-strip">
                <div v-for="prompt in contextualQuickPrompts" :key="'strip-' + prompt.id" class="ai-prompt-pill is-compact" :class="prompt.badge ? 'is-' + prompt.badge : ''">
                  <button type="button" class="ai-prompt-btn" :disabled="pending" @click="applyQuickPrompt(prompt.question)">
                    {{ prompt.label }}
                  </button>
                  <button type="button" class="ai-hint-dismiss" aria-label="忽略提示" @click.stop="dismissHint(prompt.id)">×</button>
                </div>
              </div>
              <el-alert v-if="error" class="ai-compose-error" :title="error" type="error" :closable="false" show-icon>
                <el-button v-if="modelSettingsError" type="text" @click="selectTab('settings')">打开模型设置</el-button>
              </el-alert>
              <div v-if="diagramTarget && !knowledgeOnly" class="ai-diagram-target">
                <span>续画 {{ diagramTarget.source.title }}<template v-if="diagramTargetLabel"> · {{ diagramTargetLabel }}</template></span>
                <button type="button" class="ai-text-button" :disabled="pending" @click="diagramTarget = null">取消</button>
              </div>
              <div class="ai-sender-box" :class="{ 'is-disabled': blocked }">
                <div class="ai-compose-input-wrap">
                  <div v-if="!question && ghostPrompt && !blocked && !pending && !knowledgeOnly" class="ai-compose-ghost" aria-hidden="true">
                    <span class="ai-compose-ghost-text">{{ ghostPrompt.question }}</span>
                    <kbd class="ai-tab-kbd">Tab 补全</kbd>
                  </div>
                  <el-input ref="input" v-model="question" type="textarea" :rows="2" :autosize="{ minRows: 2, maxRows: 5 }" resize="none"
                    :disabled="blocked || pending" :maxlength="knowledgeOnly ? 2000 : 8000"
                    :placeholder="knowledgeOnly ? '比如，二分是什么？' : diagramTarget ? '描述想补充的知识点…' : (ghostPrompt && !blocked ? '' : '提问，或请助教画一张知识图…')"
                    aria-label="向 AI 助教提问" @focus="closeScope" @keydown.tab.native="completeGhostPrompt" @keydown.ctrl.enter.native.prevent="send" />
                </div>
                <div class="ai-compose-tools">
                  <div class="ai-compose-tools-left">
                    <details v-if="!knowledgeOnly" ref="scope" class="ai-scope">
                      <summary><i class="el-icon-connection" aria-hidden="true" /><span>范围</span></summary>
                      <div class="ai-scope-content">
                        <div v-if="availableProblem && !knowledgeOnly" class="ai-problem-context">
                          <p v-if="programmingProblem">
                            {{ tutoringProblem ? '自动使用当前题面。需要分析代码时，使用点击发送时的编辑器内容。' : '自动核验并附带当前题面。' }}
                          </p>
                          <template v-else>
                            <el-checkbox :value="includeProblem" :disabled="blocked || pending" @change="setIncludeProblem">附带当前题面</el-checkbox>
                            <el-button v-if="includeProblem" class="ai-context-refresh" type="text" size="mini"
                              :disabled="blocked || pending || contextLoading" @click="setIncludeProblem(true)">刷新题面</el-button>
                            <p v-if="contextLoading" role="status"><i class="el-icon-loading" aria-hidden="true" /> 正在核验题面</p>
                            <details v-if="contextPreview" class="ai-context-preview">
                              <summary>查看将发送的题面</summary>
                              <strong>{{ contextPreview.material.title }}</strong>
                              <p>{{ contextPreview.material.source }}</p>
                              <div v-for="field in ['stem', 'input', 'output', 'examples']" v-show="contextPreview.material[field]" :key="field">
                                <small>{{ { stem: '题干', input: '输入', output: '输出', examples: '样例' }[field] }}</small>
                                <pre>{{ contextPreview.material[field] }}</pre>
                              </div>
                              <p v-for="option in contextPreview.material.options || []" :key="'option-'+option.id">{{ option.id }}. {{ option.text }}</p>
                              <p v-for="blank in contextPreview.material.blanks || []" :key="'blank-'+blank.id">填空 {{ blank.id }}　{{ blank.label }}</p>
                            </details>
                          </template>
                        </div>
                        <div v-if="tutoringProblem" class="ai-scope-option">
                          <el-checkbox :value="useKnowledge" :disabled="blocked || pending || !settings.configured" @change="setKnowledge">
                            允许把命中的讲义片段发给回答模型
                          </el-checkbox>
                          <small>助教会自动检索可见的讲义。</small>
                        </div>
                        <div v-if="tutoringProblem" class="ai-scope-option">
                          <el-checkbox v-model="allowSampleRun" :disabled="blocked || pending || !settings.configured">
                            允许助教在沙箱中试跑当前代码样例
                          </el-checkbox>
                          <small>仅针对编程题使用公开样例或小数据验证输出，不消耗正式提交。</small>
                        </div>
                        <el-checkbox v-if="!knowledgeOnly" v-model="includeProfile" :disabled="blocked || pending">附带我的站内能力画像</el-checkbox>
                        <el-checkbox v-if="includeProfile && !tutoringProblem" v-model="includeExternalProfile" :disabled="blocked || pending">同时附带已验证的外部画像</el-checkbox>
                        <small v-if="includeProfile && settings.configured">创建训练清单时，会向模型发送按所选画像范围筛出的题目标题、分类和难度。</small>
                      </div>
                    </details>
                    <KnowledgeDocumentPicker v-if="knowledgeOnly && !onKnowledgeRoute" :key="identity" v-model="knowledgeDocumentIds"
                      :disabled="blocked || pending" />
                    <button v-if="!onKnowledgeRoute && (settings.configured || tutoringProblem)" class="ai-tool-pill" type="button"
                      :disabled="blocked || pending" @click="toggleKnowledgeLookup">
                      <i :class="knowledgeOnly ? 'el-icon-chat-dot-round' : 'el-icon-reading'" aria-hidden="true" />
                      <span>{{ knowledgeOnly ? '返回对话' : '查知识' }}</span>
                    </button>
                    <el-dropdown v-if="!knowledgeOnly && !blocked" trigger="click" placement="top-start" @command="handleQuickToolCommand">
                      <button type="button" class="ai-tool-pill ai-tool-more" :disabled="pending" aria-label="更多工具" title="更多工具">
                        <i class="el-icon-plus" aria-hidden="true" />
                      </button>
                      <el-dropdown-menu slot="dropdown">
                        <el-dropdown-item command="diagram" icon="el-icon-share">画知识图</el-dropdown-item>
                        <el-dropdown-item command="todo" icon="el-icon-date">安排待办</el-dropdown-item>
                      </el-dropdown-menu>
                    </el-dropdown>
                  </div>
                  <button
                    type="submit"
                    class="ai-send-circle"
                    :class="{ 'is-ready': canSend }"
                    :disabled="!canSend"
                    :aria-label="knowledgeOnly ? '查知识' : '发送'"
                    :title="knowledgeOnly ? '查知识' : '发送 (Ctrl+Enter)'"
                  >
                    <i v-if="pending" class="el-icon-loading" aria-hidden="true" />
                    <svg v-else viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <path d="M12 19V5" />
                      <path d="M5 12l7-7 7 7" />
                    </svg>
                  </button>
                </div>
              </div>
            </form>
          </template>
        </div>
      </template>
    </section>
  </div>
</template>
<script>
import api from '@/common/api';
import { aiRequestError, aiErrorStatus, needsAiModelSettings } from '@/common/aiDiagnostics';
import KnowledgeAnswer from '@/components/oj/learning/KnowledgeAnswer';
import KnowledgeDocumentPicker from '@/components/oj/learning/KnowledgeDocumentPicker';
import KnowledgeText from '@/components/oj/learning/KnowledgeText';
import LearningPomodoro from '@/components/oj/learning/LearningPomodoro';
import KnowledgeDiagram from '@/components/oj/learning/KnowledgeDiagram';
import { applyPomodoroAction, pomodoroKey, readPomodoro } from '@/common/pomodoro';
import { citationRoute } from '@/common/knowledgeCitation';
import { responseData, errorMessage, requestId } from '@/common/objective';
import { currentAiProblem, subscribeAiProblem } from '@/common/aiProblemContext';
import { subscribeAiPageContext } from '@/common/aiPageContext';
import { problemWorkspaceKey } from '@/common/learning';
import { diagramDestination, publishNoteDiagramPreview } from '@/common/diagramBoard';
import { diagramSnapshot } from '@/common/knowledgeDiagram';
const emptySettings = () => ({ configured: false, hasKey: false, hasPersonalKey: false, source: 'NONE', baseUrl: '', model: '', personalBaseUrl: '', personalModel: '', sharedAvailable: false, sharedModel: '', sharedDailyLimit: 0, sharedUsedToday: 0, sharedRemainingToday: 0, contestBlocked: false });
const inlineErrors = { hojInlineError: true };
export default {
  name: 'AiAssistant',
  components: { KnowledgeAnswer, KnowledgeText, KnowledgeDocumentPicker, LearningPomodoro, KnowledgeDiagram },
  data: () => ({
    open: false, expanded: false, tab: 'chat', ready: false, settings: emptySettings(), form: { baseUrl: '', model: '', apiKey: '' },
    question: '', messages: [], hintLevel: 0, error: '', modelSettingsError: false, pending: false, pendingText: '',
    historyToken: null, lastTodoRunId: null, todoAttempt: null, activeStudyPlan: null,
    diagramTarget: null, activeDiagramRunId: null,
    knowledgeLookup: false, useKnowledge: false, allowSampleRun: true, includeProfile: false, includeExternalProfile: false, includeProblem: false,
    knowledgeDocumentIds: [],
    problemDescriptor: null, contextPreview: null, contextLoading: false, contextRequest: 0,
    saving: false, testing: false, fetchingModels: false, availableModels: [], diagnostic: null, epoch: 0, settingsRequest: 0, chatRequest: 0, streamAbort: null,
    savingClaimIndex: null, claimDraft: '', savingClaim: false,
    pageContext: null, dismissedHintIds: [],
  }),
  computed: {
    modelOptions() {
      const list = Array.isArray(this.availableModels) ? this.availableModels.slice() : [];
      if (this.form.model && !list.includes(this.form.model)) {
        list.unshift(this.form.model);
      }
      return list;
    },
    settingsDirty() { return !!this.form.apiKey || this.form.baseUrl !== (this.settings.personalBaseUrl || '') || this.form.model !== (this.settings.personalModel || ''); },
    isAdminRole() { return !!this.$store.getters.isAdminRole; },
    currentModelBadge() {
      if (this.knowledgeOnly) return '站内知识';
      if (!this.settings.model) return '本站题目提示';
      if (this.settings.source === 'SHARED') {
        return this.settings.sharedRemainingToday < 0
          ? '公共 · ' + this.settings.model
          : '公共 · ' + this.settings.model + ' (余' + this.settings.sharedRemainingToday + ')';
      }
      return this.settings.model;
    },
    authenticated() { return this.$store.getters.isAuthenticated; },
    timerKey() { return pomodoroKey(this.$store.getters.userInfo.uid); },
    latestPomodoro() { return this.messages.slice().reverse().find(message => message.pomodoro); },
    diagramWorkspace() { return 'sketch:' + problemWorkspaceKey(this.$store.getters.userInfo.uid, this.$route); },
    diagramNoteWorkspace() { return 'notes:' + problemWorkspaceKey(this.$store.getters.userInfo.uid, this.$route); },
    diagramTargetLabel() {
      const graph = this.diagramTarget && this.diagramTarget.source;
      const node = graph && graph.nodes.find(item => item.id === graph.anchorId);
      return node ? node.label : '';
    },
    trainingListRoute() {
      return { name: 'UserHome', query: { username: this.$store.getters.userInfo.username }, hash: '#saved-training-plans' };
    },
    identity() { return [(this.$store.getters.userInfo.uid || ''), this.authenticated, this.$store.getters.authEpoch, (this.$store.getters.userInfo.roleList || []).slice().sort().join(',')].join(':'); },
    blocked() { return !this.ready || this.settings.contestBlocked; },
    availableProblem() { const value=this.problemDescriptor; return value && value.route===this.$route.fullPath && value.uid===(this.$store.getters.userInfo.uid || '') && value.authEpoch===this.$store.getters.authEpoch ? value : null; },
    programmingProblem() { return this.availableProblem && this.availableProblem.reference.kind === 'PROGRAMMING' ? this.availableProblem : null; },
    tutoringProblem() { return this.settings.problemTutoring && this.programmingProblem && this.programmingProblem.hasEditor ? this.programmingProblem : null; },
    onKnowledgeRoute() { return this.$route.path === '/knowledge' || this.$route.path.startsWith('/knowledge/'); },
    knowledgeOnly() { return !this.onKnowledgeRoute && (this.knowledgeLookup || !this.settings.configured && !this.tutoringProblem); },
    dockRequested() { return this.open && !!this.programmingProblem; },
    problemTitle() {
      const { reference, title } = this.availableProblem;
      return this.programmingProblem ? '#' + reference.problemId + ' ' + title : title;
    },
    prompts() {
      if (this.tutoringProblem) return [
        { label: '帮我读题', question: '帮我理解题意' },
        { label: '看看我的代码', question: '看看我的代码，帮我找出问题' },
        { label: '试跑样例找错', question: '帮我用样例试跑当前代码并找出问题' },
        { label: '我该先学什么', question: '根据这题，我该先学什么？' },
      ];
      return ['帮我理解题意', '提示下一步思路', '分析复杂度'].map(question => ({ label: question, question }));
    },
    activePageContext() {
      if (this.blocked || this.$route.params.contestID) return null;
      if (this.availableProblem && this.availableProblem.reference && this.availableProblem.reference.runId) return null;
      const ctx = this.pageContext;
      if (!ctx || ctx.route !== this.$route.fullPath || ctx.uid !== (this.$store.getters.userInfo.uid || '') || ctx.authEpoch !== this.$store.getters.authEpoch) {
        return null;
      }
      return ctx;
    },
    contextualQuickPrompts() {
      const ctx = this.activePageContext;
      if (!ctx || !Array.isArray(ctx.quickPrompts)) return [];
      return ctx.quickPrompts.filter(item => item && (!item.id || !this.dismissedHintIds.includes(item.id))).slice(0, 3);
    },
    activeAlertHint() {
      const ctx = this.activePageContext;
      if (!ctx || !ctx.alertHint) return null;
      if (ctx.alertHint.id && this.dismissedHintIds.includes(ctx.alertHint.id)) {
        const next = this.contextualQuickPrompts.find(item => item.badge === 'error' || item.badge === 'warn');
        return next ? { id: next.id, tone: next.badge, tooltip: next.label } : null;
      }
      return ctx.alertHint;
    },
    mergedEmptyPrompts() {
      const merged = this.contextualQuickPrompts.slice();
      const seen = new Set(merged.map(p => p.label));
      for (const p of this.prompts) {
        if (!seen.has(p.label)) {
          merged.push(p);
          seen.add(p.label);
        }
      }
      return merged.slice(0, 5);
    },
    canSend() {
      return !(this.blocked || this.pending || !this.question.trim() || (!this.knowledgeOnly && this.includeProblem && (this.contextLoading || !this.contextPreview)));
    },
    ghostPrompt() {
      if (this.blocked || this.pending || this.knowledgeOnly) return null;
      return this.contextualQuickPrompts.length ? this.contextualQuickPrompts[0] : null;
    },
  },
  watch: {
    '$route.fullPath'() { this.epoch++; this.settingsRequest++; this.knowledgeLookup=false; this.dismissedHintIds=[]; this.clearChat(); this.acceptProblem(currentAiProblem()); this.saving=false; this.form.apiKey=''; if (this.open && this.authenticated) this.loadSettings(); },
    identity() { this.reset(); this.open=false; },
    'settings.contestBlocked'(value) { if (value) this.clearChat(); },
    includeProfile(value) { this.forgetHistory(); if (!value) this.includeExternalProfile=false; },
    includeExternalProfile() { this.forgetHistory(); },
    useKnowledge() { this.forgetHistory(); },
    dockRequested(value) { this.$emit('dock-change', value); },
  },
  mounted() {
    this.unsubscribeProblem = subscribeAiProblem(this.acceptProblem);
    this.unsubscribePageContext = subscribeAiPageContext(this.acceptPageContext);
    this.$root.$on('hoj:extend-knowledge-diagram', this.extendSavedDiagram);
    window.addEventListener('hoj-ai-open-problem', this.openProblem);
    window.addEventListener('hoj-ai-access-changed', this.refreshPolicy);
    window.addEventListener('hoj-ai-open-settings', this.openSettings);
    if (window.visualViewport) {
      window.visualViewport.addEventListener('resize', this.updateViewport);
      window.visualViewport.addEventListener('scroll', this.updateViewport);
    }
    this.timer = window.setInterval(() => {
      if (this.open && this.authenticated && this.ready && !this.saving) this.loadSettings(true);
    }, 20000);
  },
  beforeDestroy() {
    this.reset();
    if (this.dockRequested) this.$emit('dock-change', false);
    this.unsubscribeProblem();
    if (this.unsubscribePageContext) this.unsubscribePageContext();
    this.$root.$off('hoj:extend-knowledge-diagram', this.extendSavedDiagram);
    window.removeEventListener('hoj-ai-open-problem', this.openProblem);
    window.removeEventListener('hoj-ai-access-changed', this.refreshPolicy);
    window.removeEventListener('hoj-ai-open-settings', this.openSettings);
    if (window.visualViewport) {
      window.visualViewport.removeEventListener('resize', this.updateViewport);
      window.visualViewport.removeEventListener('scroll', this.updateViewport);
    }
    window.clearInterval(this.timer);
  },
  methods: {
    forgetHistory() {
      const token=this.historyToken;
      this.historyToken=null;
      this.activeStudyPlan=null;
      this.activeDiagramRunId=null;
      this.diagramTarget=null;
      publishNoteDiagramPreview(this);
      if(token) api.forgetAiHistory(token).catch(() => {});
    },
    isCurrentStudyPlan(plan) {
      const active=this.activeStudyPlan;
      return !!active && !!plan && active.id===plan.id && active.revision===plan.revision;
    },
    saveStudyPlan() {
      if (this.blocked || this.pending || !this.activeStudyPlan) return;
      this.question='执行';
      this.send();
    },
    async refreshContestImportCandidate(draft) {
      if (!draft || draft.importing) return;
      draft.importError = '';
      try {
        const res = await api.previewRemoteContest({ source: draft.source, contestKey: draft.contestKey });
        const pv = (res.data && res.data.data) || {};
        if (pv.title) draft.title = pv.title;
        if (pv.problemCount != null) draft.problemCount = pv.problemCount;
        if (pv.durationSeconds != null) draft.durationSeconds = pv.durationSeconds;
        draft.hasGhostBoard = !!pv.hasGhostBoard;
      } catch (_) {
        draft.importError = '预览所选场次失败，请重试';
      }
    },
    async confirmContestImport(draft) {
      if (!draft || draft.importing) return;
      draft.importing = true;
      draft.importError = '';
      try {
        const payload = {
          source: draft.source,
          contestKey: draft.contestKey,
          targetType: draft.targetType,
          title: (draft.title || '').trim(),
          includeGhostBoard: !!draft.includeGhostBoard,
        };
        if (draft.targetType === 'CONTEST') {
          if (draft.startTime) payload.startTime = draft.startTime;
          if (draft.endTime) payload.endTime = draft.endTime;
        }
        const res = await api.importRemoteContest(payload);
        const body = res.data || {};
        if (body.status !== 200) {
          draft.importError = body.msg || '导入失败';
          return;
        }
        draft.importedResult = body.data || {};
        this.$message.success('导入成功');
      } catch (_) {
        draft.importError = '导入请求失败，请检查时间设置或权限';
      } finally {
        draft.importing = false;
      }
    },
    isDiagramWorkspace(key) {
      return key === this.diagramWorkspace || key === this.diagramNoteWorkspace;
    },
    async extendSavedDiagram(target) {
      if (this.pending || !this.authenticated || !this.isDiagramWorkspace(target.key) || this.$route.params.contestID) return;
      if (this.knowledgeLookup) this.toggleKnowledgeLookup();
      this.tab = 'chat';
      const epoch = this.epoch;
      await this.show();
      if (epoch !== this.epoch || this.blocked || !this.isDiagramWorkspace(target.key)) return;
      if (!this.settings.configured) {
        this.selectTab('settings');
        return;
      }
      this.diagramTarget = { source: target.graph, origin: target };
      this.focusQuestion();
    },
    previewSource(message) {
      const origin = message.diagramOrigin;
      const anchor = origin ? origin.graph.anchorId : message.diagramNode;
      return { source: diagramSnapshot(message.diagram, anchor || null), origin };
    },
    extendPreview(message) {
      if (this.blocked || this.pending || message.diagramSaved || message.diagramRunId !== this.activeDiagramRunId) return;
      this.diagramTarget = this.previewSource(message);
      this.clearError();
      this.focusQuestion();
    },
    destinationForDiagram(message) {
      const key = message.diagramOrigin ? message.diagramOrigin.key : this.diagramWorkspace;
      return this.authenticated && !this.$route.params.contestID && this.isDiagramWorkspace(key) ? diagramDestination(key) : null;
    },
    diagramSaveLabel(message) {
      if (!message.diagramOrigin) return '加入草稿板';
      return message.diagramOrigin.key === this.diagramNoteWorkspace ? '更新笔记中的图' : '把新分支加入草稿板';
    },
    async saveDiagram(message) {
      const destination = this.destinationForDiagram(message);
      if (!destination || this.blocked || this.pending || message.diagramSaved || message.diagramRunId !== this.activeDiagramRunId) return;
      const epoch = this.epoch, request = ++this.chatRequest;
      const current = () => epoch === this.epoch && request === this.chatRequest && !this.blocked
        && destination === this.destinationForDiagram(message) && message.diagramRunId === this.activeDiagramRunId;
      this.pending = true;
      this.pendingText = '正在保存知识图';
      this.clearError();
      try {
        const status = responseData(await api.aiLearningRun(message.diagramRunId));
        if (!current()) return;
        if (status.state !== 'SUCCEEDED' || !status.diagram) throw new Error('绘图结果不可用，请重新生成。');
        const saved = await destination.apply(status.diagram, message.diagramOrigin, message.diagramRunId, current);
        if (current()) {
          message.diagramSaved = saved;
          this.diagramTarget = null;
        }
      } catch (error) {
        if (current()) this.error = aiErrorStatus(error) ? aiRequestError(error, '保存知识图') : error.message;
      } finally {
        if (epoch === this.epoch && request === this.chatRequest) {
          this.pending = false;
          this.pendingText = '';
        }
      }
    },
    acceptPageContext(ctx) {
      this.pageContext = ctx;
    },
    dismissHint(id) {
      if (id && !this.dismissedHintIds.includes(id)) {
        this.dismissedHintIds = this.dismissedHintIds.concat([id]);
      }
    },
    applyQuickPrompt(text) {
      this.question = text;
      this.focusQuestion();
      this.$nextTick(() => {
        const comp = this.$refs.input;
        const el = comp && comp.$refs ? comp.$refs.textarea : null;
        if (el && typeof el.setSelectionRange === 'function') {
          const len = (this.question || '').length;
          el.setSelectionRange(len, len);
        }
      });
    },
    promptIcon(prompt, idx) {
      if (prompt && prompt.badge === 'error') return 'el-icon-warning-outline';
      if (prompt && prompt.badge === 'warn') return 'el-icon-info';
      const icons = ['el-icon-reading', 'el-icon-sunny', 'el-icon-data-analysis'];
      return icons[idx % icons.length];
    },
    handleQuickToolCommand(command) {
      if (command === 'diagram') {
        this.applyQuickPrompt(this.availableProblem ? '请围绕当前题目和核心思路画一张知识结构图' : '请画一张算法知识点脉络图');
      } else if (command === 'todo') {
        this.applyQuickPrompt(this.availableProblem ? '帮我把这题相关的前置练习和复习安排加入待办' : '帮我规划本周的算法刷题与复习待办');
      }
    },
    completeGhostPrompt(event) {
      if (!this.question && this.ghostPrompt && !this.blocked && !this.pending && !this.knowledgeOnly) {
        event.preventDefault();
        this.applyQuickPrompt(this.ghostPrompt.question);
      }
    },
    acceptProblem(descriptor) { if(JSON.stringify(descriptor)===JSON.stringify(this.problemDescriptor))return;this.closeScope();this.clearChat();this.problemDescriptor=descriptor; },
    async openProblem(event) {
      if (this.knowledgeLookup) this.toggleKnowledgeLookup();
      this.tab = 'chat';
      await this.show();
      const prefill = event && event.detail && typeof event.detail.prefillQuestion === 'string'
        ? event.detail.prefillQuestion.trim() : '';
      if (prefill && !this.blocked && !this.pending && !this.knowledgeOnly) {
        this.applyQuickPrompt(prefill);
      }
    },
    setIncludeProblem(value) { this.clearChat(true);this.includeProblem=value===true;if(this.includeProblem)this.loadProblemContext(); },
    async loadProblemContext() {
      if(!this.availableProblem||!this.includeProblem||this.blocked)return;
      const epoch=this.epoch, request=++this.contextRequest, descriptor=this.availableProblem;this.contextLoading=true;this.clearError();
      try { const context=responseData(await api.aiProblemContext(descriptor.reference, inlineErrors));if(epoch!==this.epoch||request!==this.contextRequest||descriptor!==this.availableProblem||!this.includeProblem)return;this.contextPreview=context; }
      catch(error) { if(epoch===this.epoch&&request===this.contextRequest){this.includeProblem=false;this.contextPreview=null;this.closeScope();this.error=errorMessage(error);} }
      finally { if(epoch===this.epoch&&request===this.contextRequest)this.contextLoading=false; }
    },
    openSettings() { this.tab = 'settings'; return this.show(); },
    refreshPolicy() { this.epoch++; this.settingsRequest++; this.clearChat(); this.form.apiKey=''; this.saving=false; this.ready=false; if (this.open && this.authenticated) this.loadSettings(true); },
    reset() { this.epoch++; this.settingsRequest++; this.knowledgeLookup=false; this.knowledgeDocumentIds=[]; this.clearChat(); this.ready=false; this.settings=emptySettings(); this.form={baseUrl:'',model:'',apiKey:''}; this.error=''; this.saving=false; this.tab='chat'; },
    clearError() { this.error = ''; this.modelSettingsError = false; },
    canSaveClaim(message) {
      return !this.pending && !this.blocked && !this.knowledgeOnly
        && message && message.role === 'assistant' && !!message.content
        && !(message.knowledge && message.knowledge.generationFailed);
    },
    startSaveClaim(message, index) {
      const prevUser = index > 0 && this.messages[index - 1] && this.messages[index - 1].role === 'user'
        ? this.messages[index - 1].content : '';
      const raw = (prevUser || message.content || '')
        .replace(/[`#>*_\[\]]/g, ' ')
        .replace(/\s+/g, ' ')
        .trim();
      this.claimDraft = raw.slice(0, 80);
      this.savingClaimIndex = index;
    },
    cancelSaveClaim() {
      this.savingClaimIndex = null;
      this.claimDraft = '';
    },
    async confirmSaveClaim(message) {
      const title = this.claimDraft.trim();
      if (!title || this.savingClaim) return;
      this.savingClaim = true;
      try {
        await api.memoryCreateClaim({
          title,
          scopeKind: this.availableProblem ? 2 : 1,
          scopeNote: this.availableProblem ? this.problemTitle : '来自 AI 助教对话',
          sourceRef: 'ai-chat:' + Date.now(),
        });
        this.$set(message, 'claimSaved', true);
        this.cancelSaveClaim();
        if (this.$message) this.$message.success('已记入我的学习卡点');
      } catch (e) {
        this.error = errorMessage(e) || '保存学习卡点失败';
      } finally {
        this.savingClaim = false;
      }
    },
    stopStream() {
      if (this.streamAbort) {
        this.streamAbort.abort();
        this.streamAbort = null;
      }
    },
    clearChat(keepDraft = false) {
      this.stopStream();
      this.savingClaimIndex = null;
      this.claimDraft = '';
      this.forgetHistory();
      this.lastTodoRunId = null;
      this.todoAttempt = null;
      this.useKnowledge = false;
      this.testing = false;
      this.diagnostic = null;
      this.chatRequest++;
      this.messages = [];
      this.hintLevel = 0;
      if (!keepDraft) this.question = '';
      this.pending = false;
      this.pendingText = '';
      this.includeProfile = false;
      this.includeExternalProfile = false;
      this.contextRequest++;
      this.includeProblem = false;
      this.contextPreview = null;
      this.contextLoading = false;
      this.clearError();
    },
    login() { this.$store.commit('changeModalStatus', { mode:'Login',visible:true }); },
    async show() {
      if (!this.open) this.returnFocus = document.activeElement;
      this.open = true;
      this.$nextTick(() => {
        this.updateViewport();
        if (this.$refs.panel) this.$refs.panel.focus({ preventScroll: true });
      });
      const epoch = this.epoch;
      if (this.authenticated) await this.loadSettings();
      if (epoch === this.epoch && this.open) this.focusPanel();
    },
    close() {
      this.stopStream();
      if (this.knowledgeOnly || this.testing) this.clearChat();
      this.open = false;
      this.form.apiKey = '';
      this.$nextTick(() => {
        const previous = this.returnFocus;
        const launcher = this.$refs.launcher;
        const target = previous && previous !== document.body && previous.isConnected && previous.getClientRects().length
          ? previous : launcher && launcher.$el;
        if (target) target.focus({ preventScroll: true });
      });
    },
    closeScope() {
      if (this.$refs.scope) this.$refs.scope.open = false;
    },
    escapePanel() {
      const scope = this.$refs.scope;
      if (scope && scope.open) {
        this.closeScope();
        scope.querySelector('summary').focus();
      } else {
        this.close();
      }
    },
    selectTab(tab) {
      this.clearError();
      this.tab = tab;
      if (tab === 'settings' && this.settings.hasPersonalKey && !this.availableModels.length && this.form.baseUrl) {
        this.fetchModels(true);
      }
      this.focusPanel();
    },
    focusPanel() {
      this.$nextTick(() => {
        if (!this.$refs.panel) return;
        this.scrollHistory();
        if (this.$refs.input && !this.blocked && !this.pending && !window.matchMedia('(max-width: 600px)').matches) {
          this.$refs.input.focus();
        } else {
          this.$refs.panel.focus({ preventScroll: true });
        }
      });
    },
    focusQuestion() { this.$nextTick(() => { if (this.$refs.input && !this.blocked) this.$refs.input.focus(); }); },
    scrollHistory() {
      const history = this.$refs.history;
      if (history) history.scrollTop = history.scrollHeight;
    },
    updateViewport() {
      const panel = this.$refs.panel;
      const viewport = window.visualViewport;
      if (!panel || !viewport) return;
      const bottom = Math.max(0, window.innerHeight - viewport.height - viewport.offsetTop);
      panel.style.setProperty('--ai-visible-height', viewport.height + 'px');
      panel.style.setProperty('--ai-viewport-bottom', bottom + 'px');
    },
    async loadSettings(quiet=false) {
      const epoch=this.epoch, request=++this.settingsRequest, previous=this.settings, hadSettings=this.ready || !!this.settings.fingerprint;
      if (!quiet) { this.ready=false; this.clearError(); }
      try {
        const settings=responseData(await api.aiSettings(inlineErrors));
        if (!settings || typeof settings.contestBlocked !== 'boolean') throw new Error('Invalid model settings response');
        if (epoch!==this.epoch || request!==this.settingsRequest) return;
        const modelChanged=hadSettings && (previous.configured !== settings.configured || previous.fingerprint !== settings.fingerprint || previous.problemTutoring !== settings.problemTutoring);
        if (modelChanged) { this.clearChat(); this.error='模型配置已更新，旧对话已清空，请核对设置后重新提问'; }
        this.settings=settings; this.ready=true;
        if (!quiet || modelChanged) this.form={baseUrl:settings.personalBaseUrl||'',model:settings.personalModel||'',apiKey:''};
      } catch (error) { if (epoch===this.epoch && request===this.settingsRequest) { this.ready=false; this.clearChat(); this.error=aiRequestError(error, '读取模型设置'); } }
    },
    async saveSettings() {
      if (this.saving || this.pending) return;
      const keepKnowledge = !this.settings.configured && this.knowledgeLookup;
      const epoch=this.epoch; this.saving=true; this.clearError(); this.settingsRequest++;
      try {
        const settings=responseData(await api.saveAiSettings({...this.form}, inlineErrors));
        if (epoch!==this.epoch) return;
        this.settings = settings;
        this.form = { baseUrl: settings.personalBaseUrl || '', model: settings.personalModel || '', apiKey: '' };
        if (!keepKnowledge) this.clearChat(true);
        this.selectTab('chat');
        this.$emit('settings-changed');
        this.$message.success('模型设置已保存');
      } catch (error) { if (epoch===this.epoch) this.error=aiRequestError(error, '保存模型设置'); }
      finally { if (epoch===this.epoch) this.saving=false; }
    },
    async removeSettings() {
      const epoch=this.epoch;
      try { await this.$confirm('删除后，使用外部模型前需要重新填写 API Key。', '删除模型配置', {type:'warning'}); } catch (_) { return; }
      if (epoch!==this.epoch || this.saving || this.pending) return;
      this.saving=true; this.clearError(); this.settingsRequest++;
      try {
        const settings=responseData(await api.removeAiSettings(inlineErrors));
        if (epoch!==this.epoch) return;
        this.settings=settings; this.form={baseUrl:'',model:'',apiKey:''}; this.availableModels=[]; this.clearChat(true); this.$emit('settings-changed'); this.$message.success('模型配置已删除');
      } catch (error) { if (epoch===this.epoch) this.error=aiRequestError(error, '删除模型设置'); }
      finally { if (epoch===this.epoch) this.saving=false; }
    },
    async fetchModels(silent) {
      if (this.fetchingModels || this.saving || this.pending) return;
      const baseUrl = (this.form.baseUrl || '').trim();
      if (!baseUrl) {
        if (!silent) this.error = '请先填写 API 基础地址';
        return;
      }
      const epoch = this.epoch;
      this.fetchingModels = true;
      if (!silent) this.clearError();
      try {
        const data = responseData(await api.aiListModels({ baseUrl, apiKey: this.form.apiKey || '' }, inlineErrors));
        if (epoch !== this.epoch) return;
        const models = Array.isArray(data && data.models) ? data.models : [];
        this.availableModels = models;
        if (models.length && !models.includes(this.form.model)) {
          this.form.model = models[0];
        }
        if (!silent) this.$message.success('已获取 ' + models.length + ' 个可用模型');
      } catch (error) {
        if (epoch === this.epoch && !silent) this.error = aiRequestError(error, '获取模型列表');
      } finally {
        if (epoch === this.epoch) this.fetchingModels = false;
      }
    },
    citationRoute,
    setKnowledge(enabled) {
      this.useKnowledge = enabled;
    },
    toggleKnowledgeLookup() {
      const enabled = !this.knowledgeOnly;
      this.closeScope();
      this.clearChat(true);
      this.knowledgeLookup = enabled;
      this.focusQuestion();
    },
    knowledgeReply(search, result) {
      const fallback = result.generationFailed ? '' : result.items.length
        ? '找到了一些相关资料。' : '当前可见资料中没有找到相关内容。';
      return { role: 'assistant', content: result.content || fallback, knowledge: result, knowledgeSearch: search };
    },
    async explainKnowledge(message, index) {
      if (this.blocked || this.pending || !message.knowledgeSearch) return;
      if (!this.settings.configured) {
        this.selectTab('settings');
        return;
      }
      const epoch = this.epoch, request = ++this.chatRequest, modelFingerprint = this.settings.fingerprint;
      const current = () => epoch === this.epoch && request === this.chatRequest && !this.settings.contestBlocked;
      this.pending = true;
      this.pendingText = '正在用模型解释';
      this.clearError();
      try {
        const result = responseData(await api.knowledgeAnswer({
          search: message.knowledgeSearch, allowModelExcerpts: true, modelFingerprint,
          evidenceFingerprint: message.knowledge.evidenceFingerprint,
        }, inlineErrors));
        if (!current()) return;
        if (modelFingerprint !== this.settings.fingerprint
            || (result.modelUsed || result.excerptsSent) && result.modelFingerprint !== modelFingerprint) {
          this.error = '模型配置已变化，请重新确认后继续解释';
          this.loadSettings(true);
          return;
        }
        this.$set(this.messages, index, this.knowledgeReply(message.knowledgeSearch, result));
      } catch (error) {
        if (!current()) return;
        if ([401, 403].includes(aiErrorStatus(error))) this.clearChat();
        this.error = aiRequestError(error, '生成资料解释');
        this.modelSettingsError = needsAiModelSettings(error);
        this.loadSettings(true);
      } finally {
        if (epoch === this.epoch && request === this.chatRequest) {
          this.pending = false;
          this.pendingText = '';
          this.$nextTick(this.scrollHistory);
        }
      }
    },
    async testSettings() {
      if (!this.settings.configured || this.blocked || this.saving || this.pending || this.settingsDirty) return;
      const request = ++this.chatRequest, fingerprint = this.settings.fingerprint;
      this.pending = true; this.testing = true; this.diagnostic = null; this.clearError();
      try {
        const reply = responseData(await api.aiChat({ messages: [{ role: 'user', content: '请只回复 OK。' }], modelFingerprint: fingerprint }, inlineErrors));
        if (request !== this.chatRequest || this.blocked) return;
        const ok = reply.modelFingerprint === fingerprint && !!(reply.content || '').trim();
        this.diagnostic = { ok, text: ok ? '连接成功，已保存的模型返回了文字回复。' : '测试结果与当前配置不一致，请重新加载设置。' };
      } catch (error) {
        if (request === this.chatRequest && !this.blocked) this.diagnostic = { ok: false, text: aiRequestError(error, '测试模型连接') };
      } finally {
        if (request === this.chatRequest) { this.testing = false; this.pending = false; }
      }
    },
    async waitForLearningAction(run, current) {
      const until = Date.now() + 65000;
      while (['QUEUED', 'RUNNING', 'CANCEL_REQUESTED'].includes(run.state)) {
        await new Promise(resolve => window.setTimeout(resolve, 1200));
        if (!current()) return null;
        if (Date.now() >= until) throw new Error('学习操作等待超时。');
        run = responseData(await api.aiLearningRun(run.runId));
      }
      return current() ? run : null;
    },
    async send() {
      const content=this.question.trim(), pageProblem=this.programmingProblem, problem=this.tutoringProblem;
      const knowledge = this.knowledgeOnly, fingerprint = this.settings.fingerprint;
      if (!content || this.pending || this.blocked) return;
      if(!knowledge&&this.includeProblem&&(this.contextLoading||!this.contextPreview||!this.availableProblem))return;
      let context=!knowledge&&this.includeProblem?this.contextPreview:null;
      if (knowledge && content.length > 2000) { this.error = '知识库问题最多 2000 字符，请缩短后发送。'; return; }
      if (this.activeStudyPlan && this.activeStudyPlan.expiresAt <= Date.now()) this.activeStudyPlan=null;
      const studyPlan=this.activeStudyPlan;
      const epoch=this.epoch, request=++this.chatRequest, history=this.messages.slice(-14);
      const current = () => epoch === this.epoch && request === this.chatRequest && !this.settings.contestBlocked;
      while (history.length && history.reduce((sum,message)=>sum+message.content.length,content.length)>32000) history.splice(0,2);
      const studyPlanJustShown=!!studyPlan && history.length>0 && this.isCurrentStudyPlan(history[history.length-1].studyPlan);
      const last = history[history.length-1];
      const shownDiagram = last && last.diagram && !last.diagramSaved && last.diagramRunId === this.activeDiagramRunId;
      const diagram = this.diagramTarget || (shownDiagram ? this.previewSource(last) : null);
      const sent = [...history, { role: 'user', content }];
      this.messages = sent;
      this.pending = true;
      this.pendingText = knowledge ? '正在检索讲义' : problem ? '正在判断问题并准备回答' : '正在准备回答';
      this.clearError();
      this.closeScope();
      this.$nextTick(this.scrollHistory);
      let awaitingAction = false;
      try {
        if (knowledge) {
          this.knowledgeLookup = true;
          const search = { query: content, topK: 5 };
          if (this.knowledgeDocumentIds.length) search.documentIds = this.knowledgeDocumentIds.slice();
          const result = responseData(await api.knowledgeAnswer({ search, allowModelExcerpts: false }, inlineErrors));
          if (epoch !== this.epoch || request !== this.chatRequest || this.settings.contestBlocked) return;
          this.messages = [...sent, this.knowledgeReply(search, result)].slice(-14);
          this.question = ''; return;
        }
        const snapshot = problem ? problem.readEditor() : null;
        if (pageProblem && !problem && !context) {
          context = responseData(await api.aiProblemContext(pageProblem.reference, inlineErrors));
          if (epoch !== this.epoch || request !== this.chatRequest || pageProblem !== this.programmingProblem || this.settings.contestBlocked) return;
          if (!context || !/^[0-9a-f]{64}$/.test(context.fingerprint)) throw new Error('无法确认当前题面');
        }
        if (this.settings.configured) {
          const key = JSON.stringify([content, fingerprint, this.historyToken, this.lastTodoRunId, this.includeProfile,
            this.includeExternalProfile, studyPlan && studyPlan.id, studyPlan && studyPlan.revision, diagram,
            !!this.diagramTarget]);
          if (!this.todoAttempt || this.todoAttempt.key !== key)
            this.todoAttempt = { key, id: requestId(), timerRevision: readPomodoro(this.timerKey).revision };
        }
        const payload = {
          messages: [{ role: 'user', content }], historyToken: this.historyToken,
          todoRequestId: this.settings.configured ? this.todoAttempt.id : undefined,
          lastTodoRunId: this.lastTodoRunId || undefined,
          studyPlanId: studyPlan ? studyPlan.id : undefined,
          studyPlanRevision: studyPlan ? studyPlan.revision : undefined,
          studyPlanJustShown,
          diagramContext: diagram ? diagram.source : undefined,
          extendDiagram: !!this.diagramTarget,
          modelFingerprint: fingerprint,
          problemContext: context ? {reference:context.reference, fingerprint:context.fingerprint} : undefined,
          currentProblem: problem ? problem.reference : undefined,
          turnId: problem ? requestId().slice('obj_'.length) : undefined,
          editorHasCode: problem ? !!(snapshot && snapshot.code.trim()) : undefined,
          allowSampleRun: problem ? this.allowSampleRun : undefined,
          hintLevel: problem ? this.hintLevel + 1 : undefined,
          allowModelExcerpts: problem ? this.useKnowledge : undefined,
          includeProfile: this.includeProfile,
          includeExternalProfile: !problem && this.includeProfile && this.includeExternalProfile,
        };
        const runStream = async body => {
          const controller = typeof window.AbortController === 'function' ? new window.AbortController() : null;
          this.streamAbort = controller;
          let liveBubble = null;
          try {
            return responseData(await api.aiChatStream(body, {
              signal: controller ? controller.signal : undefined,
              onStatus: text => {
                if (current()) this.pendingText = text;
              },
              onDelta: delta => {
                if (!current()) return;
                if (!liveBubble) {
                  liveBubble = { role: 'assistant', content: '' };
                  this.messages = [...sent, liveBubble].slice(-14);
                }
                liveBubble.content += delta;
                this.$nextTick(this.scrollHistory);
              },
            }));
          } finally {
            if (this.streamAbort === controller) this.streamAbort = null;
          }
        };
        let reply = await runStream(payload);
        if (reply.studyPlanApplied) {
          if (!current()) return;
          this.activeStudyPlan=null;
          this.todoAttempt=null;
          this.historyToken=reply.historyToken || null;
          this.$root.$emit('hoj:account-tasks-changed',this.$store.getters.userInfo.uid);
          this.messages=[...sent,{ role: 'assistant', todo: true, content: reply.studyPlanApplied.message }].slice(-14);
          this.question='';
          return;
        }
        const learningRun = reply.learningRun || reply.todoRun;
        if (learningRun) {
          if (!current()) return;
          awaitingAction = true;
          this.pendingText = learningRun.purpose === 'DIAGRAM' ? '正在整理知识图'
            : learningRun.purpose === 'TRAINING_LIST' ? '正在为你选题' : '正在处理学习安排';
          const completed = await this.waitForLearningAction(learningRun, current);
          if (!completed) return;
          const timerRevision = this.todoAttempt.timerRevision;
          this.todoAttempt = null;
          this.historyToken = reply.historyToken || null;
          if (completed.state === 'SUCCEEDED') {
            this.lastTodoRunId = completed.recentTask ? completed.runId : null;
            const uid=this.$store.getters.userInfo.uid;
            const answer = { role: 'assistant', todo: true, content: completed.message };
            if (completed.timerAction) {
              const updated=applyPomodoroAction(this.timerKey,completed.timerAction,completed.runId,timerRevision);
              if (updated.error) { this.messages=history; this.error=updated.error; return; }
              answer.content=updated.message;
              answer.pomodoro=true;
            } else if (completed.diagram) {
              answer.diagramRunId = completed.runId;
              answer.diagramNode = '';
              answer.diagramOrigin = diagram && completed.diagram.id === diagram.source.id ? diagram.origin : null;
              if (answer.diagramOrigin) {
                const existing = new Set(answer.diagramOrigin.graph.nodes.map(node => node.id));
                const added = completed.diagram.nodes.filter(node => !existing.has(node.id)).map(node => node.id);
                answer.diagram = { ...completed.diagram, addedNodeIds: added };
              } else answer.diagram = completed.diagram;
              answer.diagramSaved = '';
              this.activeDiagramRunId = completed.runId;
              this.diagramTarget = null;
              publishNoteDiagramPreview(this, this.diagramNoteWorkspace, {
                runId: completed.runId,
                title: completed.diagram.title,
                expiresAt: Date.now() + 30 * 60 * 1000,
              });
            } else if (completed.studyPlan) {
              answer.studyPlan=completed.studyPlan;
              this.activeStudyPlan=completed.studyPlan.confirmed ? null : completed.studyPlan;
            } else if (completed.trainingPlanId) {
              this.$root.$emit('hoj:training-plans-changed',uid);
              answer.trainingPlan=true;
            } else this.$root.$emit('hoj:account-tasks-changed',uid);
            this.messages = [...sent,answer].slice(-14);
            this.question = '';
          } else {
            this.messages = history;
            this.error = completed.message || '学习操作未完成，请重试。';
          }
          return;
        }
        if (reply.needsEditorSnapshot) {
          if (epoch !== this.epoch || request !== this.chatRequest || this.settings.contestBlocked) return;
          if (!problem || problem !== this.tutoringProblem || reply.modelFingerprint !== this.settings.fingerprint
              || (reply.turnId != null && reply.turnId !== payload.turnId) || !/^[0-9a-f]{64}$/.test(reply.problemFingerprint)) {
            this.clearChat(); this.error='题目或模型配置已变化，请重新提问'; return;
          }
          this.pendingText = '正在等待代码分析';
          reply = await runStream({
            ...payload, editorSnapshot: { ...snapshot, problemFingerprint: reply.problemFingerprint },
          });
        }
        // A foreground settings read pauses new sends; it need not discard an already authorized reply.
        if (epoch!==this.epoch || request!==this.chatRequest || this.settings.contestBlocked) return;
        if (reply.modelUsed !== false && reply.modelFingerprint !== this.settings.fingerprint) { this.clearChat(); this.error='模型配置已变化，请核对设置后重新提问'; this.loadSettings(true); return; }
        if (context && (reply.problemFingerprint !== context.fingerprint || reply.modelUsed !== false && reply.problemContextIncluded !== true)) {
          this.clearChat(); this.error='题面已变化，请重新核验后提问'; return;
        }
        if (Number.isInteger(reply.hintLevel)) this.hintLevel = reply.hintLevel;
        this.todoAttempt = null;
        this.lastTodoRunId = null;
        this.historyToken = reply.historyToken || null;
        const answer = { role: 'assistant', content: [reply.content, reply.sourcesMessage].filter(Boolean).join('\n') };
        if (reply.sourceItems && reply.sourceItems.length) {
          const { sourceItems, claims, citations, unansweredQuestions, generationFailed } = reply;
          answer.knowledge = { items: sourceItems, claims, citations, unansweredQuestions, generationFailed };
        }
        if (reply.modelUsed && Number.isInteger(reply.codeLines) && reply.codeLines > 0 && ['EDITOR', 'SUBMISSION'].includes(reply.codeSource)) {
          const source = reply.codeSource === 'SUBMISSION' ? '本人提交' : '发送时的编辑器';
          answer.codeReceipt = `本轮已附带${source}代码（${reply.codeLines} 行）`;
        }
        if (Array.isArray(reply.toolTrace) && reply.toolTrace.length) {
          answer.toolTrace = reply.toolTrace;
        }
        if (Array.isArray(reply.sampleRuns) && reply.sampleRuns.length) {
          answer.sampleRuns = reply.sampleRuns;
        }
        if (reply.contestImportDraft) {
          answer.contestImportDraft = {
            ...reply.contestImportDraft,
            startTime: '',
            endTime: '',
            importing: false,
            importedResult: null,
            importError: '',
          };
        }
        this.messages=[...sent,answer].slice(-14); this.question='';
        if (this.settings.source === 'SHARED') this.loadSettings(true);
      } catch (error) {
        if (epoch!==this.epoch || request!==this.chatRequest) return;
        if (error && error.name === 'AbortError') {
          this.messages = history;
          this.question = content;
          return;
        }
        if (awaitingAction) {
          this.messages = history;
          this.error = aiErrorStatus(error) ? aiRequestError(error, '查询学习操作结果')
            : '暂时无法收到执行结果，重新发送这句话可查询原请求。';
          return;
        }
        const status = aiErrorStatus(error);
        if ((context || pageProblem) && [403, 404, 409].includes(status)) { this.clearChat(); this.question = content; }
        else this.messages=history;
        this.error = aiRequestError(error, knowledge ? '查询知识库' : '发送对话');
        this.modelSettingsError = needsAiModelSettings(error);
        this.loadSettings(true);
      } finally {
        this.streamAbort = null;
        if (epoch === this.epoch && request === this.chatRequest) {
          this.pending = false;
          this.pendingText = '';
          this.$nextTick(this.scrollHistory);
        }
      }
    },
  },
};
</script>
<style scoped>
.ai-launcher {
  position: fixed;
  right: 20px;
  bottom: 24px;
  z-index: 2001;
  width: 50px;
  height: 50px;
  padding: 0;
  border: 1px solid rgba(255, 255, 255, 0.22);
  border-radius: 50%;
  background-clip: padding-box;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  color: #ffffff;
  background: linear-gradient(140deg, #0e6f8d 0%, #2b8fb0 58%, #4f6fd6 100%);
  box-shadow: 0 10px 26px rgba(14, 78, 108, 0.34), 0 2px 6px rgba(14, 58, 78, 0.2), inset 0 1px 2px rgba(255, 255, 255, 0.22);
  transition: transform 240ms cubic-bezier(0.22, 1, 0.36, 1), opacity 200ms ease;
}
:root[data-theme='dark'] .ai-launcher {
  border-color: rgba(190, 226, 244, 0.26);
  box-shadow: 0 12px 28px rgba(2, 10, 18, 0.48), 0 2px 8px rgba(14, 78, 108, 0.26), inset 0 1px 2px rgba(220, 240, 252, 0.2);
}
.ai-launcher:hover {
  transform: translateY(-2px) scale(1.04);
}
.ai-launcher:active {
  transform: scale(0.96);
}
.ai-launcher-icon {
  position: absolute;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  transition: transform 220ms cubic-bezier(0.22, 1, 0.36, 1), opacity 180ms ease;
}
.ai-launcher-close {
  font-size: 20px;
  opacity: 0;
  transform: rotate(-45deg) scale(0.75);
}
.ai-launcher.is-open .ai-launcher-sparkle {
  opacity: 0;
  transform: rotate(45deg) scale(0.75);
}
.ai-launcher.is-open .ai-launcher-close {
  opacity: 1;
  transform: rotate(0) scale(1);
}
.ai-popup {
  position: fixed;
  box-sizing: border-box;
  inset: auto 20px 84px auto;
  z-index: 2002;
  display: flex;
  flex-direction: column;
  width: min(var(--ai-drawer-width, 400px), calc(100vw - 40px));
  height: min(640px, calc(100vh - 108px));
  max-height: calc(100vh - 96px);
  min-height: 0;
  overflow: hidden;
  color: var(--text);
  background: rgba(255, 255, 255, 0.82);
  border: 1px solid rgba(255, 255, 255, 0.84);
  border-radius: 20px;
  box-shadow: 0 22px 56px rgba(10, 38, 56, 0.18), 0 4px 12px rgba(10, 38, 56, 0.08), inset 0 1px 0 rgba(255, 255, 255, 0.9);
  backdrop-filter: blur(24px) saturate(180%);
  -webkit-backdrop-filter: blur(24px) saturate(180%);
  transition: width 260ms cubic-bezier(0.22, 1, 0.36, 1);
}
.ai-popup.is-expanded {
  width: min(680px, calc(100vw - 48px));
  height: min(760px, calc(100vh - 104px));
}
:root[data-theme='dark'] .ai-popup {
  background: rgba(18, 34, 46, 0.84);
  border-color: rgba(190, 226, 244, 0.18);
  box-shadow: 0 24px 60px rgba(2, 10, 18, 0.54), inset 0 1px 0 rgba(220, 240, 252, 0.14);
}
@supports not (backdrop-filter: blur(1px)) {
  .ai-popup { background: var(--surface); }
}
html[data-experience='minimal'] .ai-popup {
  background: var(--surface);
  backdrop-filter: none;
  -webkit-backdrop-filter: none;
}
html[data-motion='reduced'] .ai-launcher,
html[data-motion='reduced'] .ai-launcher-icon,
html[data-motion='reduced'] .ai-popup {
  transition: none;
}
.ai-header, .ai-header-actions, .ai-header-brand, .ai-context, .ai-topic {
  display: flex;
  align-items: center;
}
.ai-header {
  flex-shrink: 0;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 14px 12px 18px;
  border-bottom: 1px solid rgba(14, 58, 78, 0.08);
}
:root[data-theme='dark'] .ai-header {
  border-bottom-color: rgba(220, 240, 252, 0.1);
}
.ai-header-brand {
  gap: 8px;
  min-width: 0;
  flex: 1 1 auto;
}
.ai-header h2 { margin: 0; font-size: 16px; font-weight: 650; white-space: nowrap; }
.ai-header-model-badge {
  display: inline-block;
  max-width: 150px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 500;
  color: var(--accent);
  background: rgba(14, 111, 141, 0.09);
  border: 1px solid rgba(14, 111, 141, 0.18);
}
:root[data-theme='dark'] .ai-header-model-badge {
  background: rgba(122, 203, 229, 0.12);
  border-color: rgba(122, 203, 229, 0.24);
}
.ai-header-actions { gap: 4px; flex-shrink: 0; }
.ai-header-icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--muted);
  font-size: 15px;
  cursor: pointer;
  transition: background-color 160ms ease, color 160ms ease;
}
.ai-header-icon-btn:not(:disabled):hover {
  background: var(--soft);
  color: var(--text);
}
.ai-header-icon-btn:disabled {
  opacity: 0.5;
  cursor: default;
}
.ai-text-button, .ai-close, .ai-prompts button {
  color: var(--accent);
  font: inherit;
  cursor: pointer;
}
.ai-text-button { background: transparent; border: 0; border-radius: 6px; padding: 6px 8px; font-size: 13px; white-space: nowrap; }
.ai-text-button:not(:disabled):hover { background: var(--soft); }
.ai-text-button:disabled, .ai-prompts button:disabled { color: var(--muted); cursor: default; opacity: .65; }
.ai-panel-state { padding: 18px; color: var(--muted); line-height: 1.7; }
.ai-panel-state h3, .ai-empty h3 { margin: 0 0 12px; color: var(--text); font-size: 16px; font-weight: 600; }
.ai-panel-state p { margin: 0 0 12px; }
.ai-contest-alert { flex-shrink: 0; width: auto; margin: 10px 16px 0; }
.ai-chat {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  min-height: 0;
}
.ai-context {
  flex: 0 0 auto;
  justify-content: flex-end;
  min-height: 42px;
  padding: 4px 14px 4px 18px;
  gap: 8px;
  border-bottom: 1px solid var(--line);
}
.ai-topic { flex: 1 1 auto; gap: 8px; min-width: 0; font-size: 13px; }
.ai-topic span { flex-shrink: 0; color: var(--muted); }
.ai-topic strong { min-width: 0; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.ai-clear { flex-shrink: 0; font-size: 12px; }
.ai-history {
  flex: 1 1 auto;
  min-height: 0;
  overflow: auto;
  overscroll-behavior-y: contain;
  padding: 20px 18px 12px;
  font-size: 14px;
  line-height: 1.75;
}
.ai-history:focus-visible { outline-offset: -3px; }
.ai-empty.ai-welcome {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  min-height: 240px;
  padding: 20px 8px 12px;
}
.ai-welcome-emblem {
  width: 48px;
  height: 48px;
  border-radius: 16px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: #ffffff;
  background: linear-gradient(140deg, #0e6f8d, #3b82f6);
  box-shadow: 0 10px 24px rgba(14, 111, 141, 0.24), inset 0 1px 0 rgba(255, 255, 255, 0.45);
  margin-bottom: 14px;
}
.ai-welcome h3 {
  margin: 0 0 6px;
  font-size: 18px;
  font-weight: 650;
  color: var(--text);
}
.ai-welcome-sub {
  margin: 0 0 18px;
  font-size: 13px;
  color: var(--muted);
}
.ai-welcome-prompts {
  display: flex;
  flex-direction: column;
  width: 100%;
  gap: 8px;
}
.ai-welcome-prompt-row {
  display: flex;
  align-items: center;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.65);
  transition: transform 180ms cubic-bezier(0.22, 1, 0.36, 1), border-color 180ms ease, background-color 180ms ease;
}
:root[data-theme='dark'] .ai-welcome-prompt-row {
  background: rgba(255, 255, 255, 0.04);
}
.ai-welcome-prompt-row:hover {
  transform: translateY(-1px);
  border-color: rgba(14, 111, 141, 0.35);
  background: var(--surface);
}
.ai-welcome-prompt-btn {
  flex: 1 1 auto;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 0;
  background: transparent;
  color: var(--text);
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}
.ai-welcome-prompt-icon {
  width: 26px;
  height: 26px;
  border-radius: 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: var(--accent);
  background: rgba(14, 111, 141, 0.1);
}
.ai-welcome-prompt-label {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ai-welcome-prompt-arrow {
  color: var(--muted);
  font-size: 12px;
}
.ai-message { width: 100%; min-width: 0; margin: 0 0 18px; overflow-wrap: anywhere; }
.ai-message-user { box-sizing: border-box; width: fit-content; max-width: 100%; margin-left: auto; padding: 8px 12px; border-radius: 10px; background: var(--soft); }
.ai-message-speaker { display: block; margin-bottom: 3px; color: var(--muted); font-size: 12px; font-weight: 600; }
.ai-message-assistant .ai-message-speaker { color: var(--accent); }
.ai-user-text { margin: 0; white-space: pre-wrap; }
.ai-message-prose /deep/ p { margin: 0 0 .65em; }
.ai-message-prose /deep/ ul, .ai-message-prose /deep/ ol,
.ai-unanswered ul { margin: .5em 0; padding-left: 1.7em; }
.ai-message-prose /deep/ pre { margin: .6em 0; padding: 9px 11px; }
.ai-message-prose /deep/ :not(pre) > code { padding: 2px 4px; border-radius: 3px; background: var(--soft); }
.ai-reply-error { color: var(--muted); }
.ai-study-plan { padding: 12px; border: 1px solid var(--line); border-radius: 8px; }
.ai-contest-import-card { margin-top: 8px; padding: 12px; border: 1px solid var(--line); border-radius: 8px; background: var(--soft, #f7fafc); }
.ai-import-head { display: flex; flex-direction: column; gap: 4px; margin-bottom: 8px; }
.ai-import-meta { color: var(--muted); font-size: 12px; }
.ai-import-form { display: flex; flex-direction: column; gap: 8px; }
.ai-import-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.ai-import-times { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
.ai-import-done { margin: 4px 0 0; font-size: 13px; color: #2b8a3e; }
.ai-import-error { margin: 0; font-size: 12px; color: #d94848; }
.ai-study-plan ul { list-style: none; padding: 0; margin: 8px 0; }
.ai-study-plan li { display: flex; flex-wrap: wrap; align-items: baseline; gap: 3px 8px; padding: 7px 0; border-top: 1px solid var(--line); }
.ai-study-plan li span { flex: 1 1 120px; }
.ai-study-plan time, .ai-study-plan small { color: var(--muted); font-size: 12px; white-space: nowrap; }
.ai-diagram-actions, .ai-diagram-target { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 8px; }
.ai-model-picker { display: flex; align-items: center; gap: 8px; }
.ai-model-select { flex: 1 1 auto; min-width: 0; }
.ai-diagram-actions { margin-top: 8px; }
.ai-diagram-actions .el-button { margin-left: 0; }
.ai-diagram-actions select { max-width: 100%; border: 1px solid var(--line); border-radius: 6px; padding: 5px 7px; background: var(--surface); color: var(--text); }
.ai-diagram-actions small, .ai-diagram-target { color: var(--muted); font-size: 12px; }
.ai-diagram-target { margin-bottom: 6px; justify-content: space-between; }
.ai-unanswered { margin-top: 10px; font-size: 13px; }
.ai-reply-sources { margin-top: 10px; border-top: 1px solid var(--line); padding-top: 8px; }
.ai-reply-sources summary, .ai-context-preview summary { color: var(--accent); font-size: 13px; cursor: pointer; }
.ai-source { margin: 8px 0 0; padding-left: 10px; border-left: 2px solid var(--line); font-size: 13px; }
.ai-source p { margin: 1px 0 0; color: var(--muted); white-space: pre-wrap; }
.ai-code-receipt { display: flex; align-items: baseline; gap: 5px; margin-top: 8px; color: var(--muted); font-size: 12px; }
.ai-tool-trace { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.ai-tool-chip { padding: 2px 8px; border: 1px solid var(--line); border-radius: 999px; background: var(--soft); color: var(--muted); font-size: 11px; }
.ai-sample-runs { margin-top: 8px; padding: 8px 10px; border: 1px solid var(--line); border-radius: 8px; background: var(--soft); font-size: 12px; }
.ai-sample-runs summary { color: var(--accent); cursor: pointer; font-weight: 600; }
.ai-sample-run-item { margin-top: 8px; padding-top: 8px; border-top: 1px solid var(--line); }
.ai-sample-run-head { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-bottom: 4px; }
.ai-sample-verdict { padding: 1px 6px; border-radius: 4px; font-size: 11px; font-weight: 600; }
.ai-sample-verdict.is-ok { background: #e6f4ea; color: #137333; }
.ai-sample-verdict.is-fail { background: #fce8e6; color: #c5221f; }
.ai-sample-run-item pre { margin: 4px 0 0; padding: 5px 7px; border-radius: 4px; background: var(--surface); font-size: 11px; white-space: pre-wrap; overflow-wrap: anywhere; }
.ai-sample-stderr { color: #c5221f; }
.ai-pending { display: flex; align-items: center; gap: 6px; margin: 0 0 6px; color: var(--muted); font-size: 13px; }
.ai-stop-stream { margin-left: auto; padding: 2px 8px; font-size: 12px; }
.ai-compose {
  flex: 0 0 auto;
  padding: 10px 14px 12px;
  border-top: 1px solid rgba(14, 58, 78, 0.07);
  background: transparent;
}
:root[data-theme='dark'] .ai-compose {
  border-top-color: rgba(220, 240, 252, 0.08);
}
.ai-compose-error { margin-bottom: 10px; }
.ai-compose-error /deep/ .el-alert__description { margin: 3px 0 0; }
.ai-compose-error .el-button { padding: 4px 0; }
.ai-sender-box {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--line);
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.86);
  padding: 8px 10px 8px;
  box-shadow: 0 2px 10px rgba(14, 58, 78, 0.04);
  transition: border-color 180ms ease, box-shadow 180ms ease;
}
:root[data-theme='dark'] .ai-sender-box {
  background: rgba(16, 31, 41, 0.72);
  border-color: rgba(190, 226, 244, 0.16);
}
.ai-sender-box:focus-within {
  border-color: rgba(14, 111, 141, 0.36);
  box-shadow: 0 0 0 3px rgba(14, 111, 141, 0.12);
}
:root[data-theme='dark'] .ai-sender-box:focus-within {
  border-color: rgba(122, 203, 229, 0.36);
  box-shadow: 0 0 0 3px rgba(122, 203, 229, 0.14);
}
.ai-sender-box .el-textarea /deep/ .el-textarea__inner {
  border: 0 !important;
  background: transparent !important;
  box-shadow: none !important;
  min-height: 48px;
  padding: 2px 4px 6px;
  font-size: 13.5px;
  line-height: 1.55;
  color: var(--text);
}
.ai-compose-tools {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 32px;
  gap: 8px;
  margin-top: 2px;
}
.ai-compose-tools-left {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  flex-wrap: nowrap;
}
.ai-tool-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 9px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: transparent;
  color: var(--muted);
  font-size: 12px;
  white-space: nowrap;
  cursor: pointer;
  transition: color 160ms ease, border-color 160ms ease, background-color 160ms ease;
}
.ai-tool-pill:not(:disabled):hover {
  color: var(--accent);
  border-color: rgba(14, 111, 141, 0.32);
  background: var(--soft);
}
.ai-tool-pill:disabled { opacity: 0.55; cursor: default; }
.ai-tool-more {
  width: 26px;
  padding: 0;
  justify-content: center;
}
.ai-send-circle {
  width: 32px;
  height: 32px;
  border: 0;
  border-radius: 50%;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--soft);
  color: var(--muted);
  cursor: default;
  transition: transform 180ms cubic-bezier(0.22, 1, 0.36, 1), background 180ms ease, color 180ms ease;
}
:root[data-theme='dark'] .ai-send-circle:not(.is-ready) {
  background: rgba(190, 226, 244, 0.14);
  color: rgba(226, 242, 252, 0.72);
}
.ai-send-circle.is-ready {
  background: linear-gradient(135deg, #0e6f8d, #2563eb);
  color: #ffffff;
  cursor: pointer;
  box-shadow: 0 4px 12px rgba(14, 111, 141, 0.28);
}
.ai-send-circle.is-ready:hover {
  transform: translateY(-1px);
}
.ai-current-model { display: none; }
.ai-knowledge-toggle { flex-shrink: 0; color: var(--accent); font-size: 12px; }
.ai-source-actions { display: flex; align-items: baseline; flex-wrap: wrap; gap: 4px 12px; }
.ai-source-actions small { color: var(--muted); }
.ai-source-actions .el-button { padding: 8px 0; }
.ai-scope { flex-shrink: 0; }
.ai-scope > summary {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 9px;
  border: 1px solid var(--line);
  border-radius: 999px;
  list-style: none;
  color: var(--muted);
  font-size: 12px;
  white-space: nowrap;
  cursor: pointer;
  transition: color 160ms ease, border-color 160ms ease, background-color 160ms ease;
}
.ai-scope > summary::-webkit-details-marker { display: none; }
.ai-scope > summary:hover, .ai-scope[open] > summary {
  color: var(--accent);
  border-color: rgba(14, 111, 141, 0.32);
  background: var(--soft);
}
.ai-scope-content {
  position: absolute;
  z-index: 1;
  inset: auto 0 calc(100% + 7px);
  max-height: min(340px, 48dvh, calc(var(--ai-visible-height, 100dvh) - 150px));
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 12px;
  border: 1px solid var(--line);
  border-radius: 9px;
  background: var(--surface);
  box-shadow: 0 8px 24px #102a4424;
  font-size: 13px;
  line-height: 1.65;
}
.ai-scope-content > * + * { margin-top: 9px; }
.ai-scope-content .el-checkbox { display: block; margin-right: 0; white-space: normal; }
.ai-scope-content /deep/ .el-checkbox__label { padding-left: 7px; font-size: 13px; }
.ai-scope-option small { display: block; margin: 2px 0 0 21px; color: var(--muted); }
.ai-problem-context p { margin: 0; overflow-wrap: anywhere; color: var(--muted); }
.ai-context-refresh { margin: 0 0 2px 21px; padding: 2px 0; }
.ai-context-preview { margin-top: 7px; padding: 7px 8px; border: 1px solid var(--line); border-radius: 6px; }
.ai-context-preview pre { margin: 4px 0 9px; font: inherit; white-space: pre-wrap; overflow-wrap: anywhere; }
.ai-settings { flex: 1 1 auto; min-height: 0; padding: 18px; overflow-y: auto; }
.ai-settings-intro { margin: 0 0 14px; color: var(--muted); line-height: 1.65; }
.ai-settings label { display: block; margin: 16px 0 6px; font-size: 13px; font-weight: 600; }
.ai-settings small { display: block; margin-top: 5px; color: var(--muted); font-size: 12px; line-height: 1.6; }
.ai-settings-actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 18px; }
.ai-settings-actions .el-button { margin: 0; }
.ai-settings .el-alert { margin-top: 8px; }
@media (max-height: 600px) and (min-width: 601px) {
  .ai-popup { top: 80px; bottom: 12px; }
}
@media (max-width: 600px) {
  .ai-launcher { right: 16px; bottom: 18px; width: 46px; height: 46px; }
  .ai-popup {
    inset: auto 0 var(--ai-viewport-bottom, 0px);
    width: 100%;
    max-height: none;
    height: min(86dvh, calc(var(--ai-visible-height, 100dvh) - 6px));
    border-radius: 20px 20px 0 0;
  }
  .ai-expand-btn { display: none; }
  .ai-history { padding: 16px 16px 10px; }
  .ai-compose { padding-bottom: max(9px, env(safe-area-inset-bottom)); }
}
.ai-shared-banner { padding: 10px 12px; border-radius: 8px; background: var(--primary-soft, #ecf5ff); border: 1px solid var(--line, #d9ecff); margin-bottom: 10px; }
.ai-shared-banner strong { display: block; font-size: 13px; color: var(--text, #303133); }
.ai-shared-banner small { display: block; margin-top: 4px; color: var(--muted, #606266); line-height: 1.5; }
.ai-admin-pool-link { margin-left: 6px; color: var(--accent, #409eff); text-decoration: none; }
.ai-admin-pool-link:hover { text-decoration: underline; }
.ai-knowledge-guide { display: flex; flex-direction: column; align-items: center; gap: 12px; text-align: center; padding: 24px 16px; }
.ai-memory-action { margin-top: 6px; }
.ai-claim-btn { padding: 2px 6px; font-size: 12px; }
.ai-claim-saved { color: #67c23a; font-size: 12px; }
.ai-claim-form { display: flex; align-items: center; gap: 6px; margin-top: 4px; }
.ai-launcher-dot { position: absolute; top: 2px; right: 2px; width: 10px; height: 10px; border-radius: 50%; border: 2px solid #ffffff; background: #e6a23c; }
.ai-launcher-dot.is-error { background: #f56c6c; }
.ai-proactive-strip { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.ai-prompt-pill { display: inline-flex; align-items: center; border: 1px solid var(--line); border-radius: 7px; background: var(--surface); overflow: hidden; max-width: 100%; }
.ai-prompt-pill.is-error { border-color: rgba(207, 82, 78, 0.45); background: rgba(207, 82, 78, 0.06); }
.ai-prompt-pill.is-warn { border-color: rgba(217, 119, 6, 0.45); background: rgba(217, 119, 6, 0.06); }
.ai-prompt-pill .ai-prompt-btn { display: inline-flex; align-items: center; gap: 5px; border: 0; background: transparent; padding: 6px 9px; font-size: 12.5px; line-height: 1.4; color: var(--text); cursor: pointer; text-align: left; }
.ai-prompt-pill.is-compact .ai-prompt-btn { padding: 4px 8px; font-size: 12px; }
.ai-prompt-pill:hover .ai-prompt-btn:not(:disabled) { color: var(--accent); }
.ai-hint-dismiss { border: 0; background: transparent; color: var(--muted); padding: 4px 7px 4px 2px; font-size: 14px; line-height: 1; cursor: pointer; }
.ai-hint-dismiss:hover { color: var(--text); }
.ai-compose-input-wrap { position: relative; flex: 1 1 auto; min-width: 0; }
.ai-compose-ghost { position: absolute; inset: 3px 4px 6px; z-index: 2; pointer-events: none; display: flex; align-items: flex-start; justify-content: space-between; gap: 6px; font-size: 13px; line-height: 1.5; color: var(--muted); opacity: 0.72; overflow: hidden; }
.ai-compose-ghost-text { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.ai-tab-kbd { flex-shrink: 0; font-family: inherit; font-size: 10.5px; padding: 1px 5px; border-radius: 4px; border: 1px solid var(--line); background: var(--surface); color: var(--accent); }
.ai-quick-tool-btn { flex-shrink: 0; color: var(--muted); font-size: 12px; padding: 2px 6px; border-radius: 5px; }
.ai-quick-tool-btn:hover:not(:disabled) { color: var(--accent); background: var(--soft); }
</style>
