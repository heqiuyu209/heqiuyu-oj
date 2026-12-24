<template>
  <div>
    <el-card shadow class="training-header">
      <div slot="header">
        <span class="panel-title">{{ training.title }}</span>
      </div>
      <template v-if="isAuthenticated">
        <div>
          <el-tooltip
            effect="dark"
            :content="training.acCount + '/' + training.problemCount"
            placement="top"
          >
            <el-progress
              :text-inside="true"
              :stroke-width="20"
              :percentage="getAcProblemPercent()"
              :color="customColors"
            ></el-progress>
          </el-tooltip>
        </div>
        <div class="count">
          {{ training.acCount + ' / ' + training.problemCount }}
        </div>
      </template>
      <ProgrammingVirtualEntry kind="training" :target-id="$route.params.trainingID" :eligible="!!training.id && !trainingMenuDisabled" />
    </el-card>
    <div class="card-top">
      <el-tabs @tab-click="tabClick" v-model="route_name">
        <el-tab-pane :name="groupID?'GroupTrainingDetails':'TrainingDetails'" lazy>
          <span slot="label"
            ><i class="el-icon-s-home"></i>&nbsp;{{
              $t('m.Training_Introduction')
            }}</span
          >
          <el-row :gutter="30">
            <el-col :sm="24" :md="7">
              <el-card
                v-if="trainingPasswordFormVisible"
                class="password-form-card"
              >
                <div slot="header">
                  <span class="panel-title" style="color: #e6a23c;"
                    ><i class="el-icon-warning">
                      {{ $t('m.Password_Required') }}</i
                    ></span
                  >
                </div>
                <h3>
                  {{ $t('m.To_Enter_Training_Need_Password') }}
                </h3>
                <el-form>
                  <el-input
                    v-model="trainingPassword"
                    type="password"
                    :placeholder="$t('m.Enter_the_training_password')"
                    @keydown.enter.native="checkPassword"
                    style="width:70%"
                  />
                  <el-button
                    type="primary"
                    @click="checkPassword"
                    :loading="btnLoading"
                    style="margin:5px"
                    >{{ $t('m.OK') }}</el-button
                  >
                </el-form>
              </el-card>
              <el-alert
                v-else-if="trainingAccessReason === 'REGISTRATION_DISABLED'"
                class="password-form-card"
                :title="$t('m.Training_Registration_Disabled')"
                type="warning"
                :closable="false"
              />
              <el-card>
                <div class="info-rows">
                  <div>
                    <span>
                      <span>{{ $t('m.Training_Number') }}</span>
                    </span>
                    <span>
                      <span>{{ training.rank }}</span>
                    </span>
                  </div>
                  <div>
                    <span>
                      <span>{{ $t('m.Training_Auth') }}</span>
                    </span>
                    <span v-if="training.auth">
                      <el-tag
                        :type="TRAINING_TYPE[training.auth]['color']"
                        effect="dark"
                      >
                        {{ $t('m.Training_' + training.auth) }}
                      </el-tag>
                    </span>
                  </div>
                  <div>
                    <span>
                      <span>{{ $t('m.Training_Category') }}</span>
                    </span>
                    <span>
                      <el-tag
                        size="medium"
                        class="category-item"
                        :type="training.categoryColor ? '' : 'info'"
                        :style="training.categoryColor ? { color: '#fff', backgroundColor: training.categoryColor } : null"
                      >
                        {{ training.categoryName || $t('m.Unclassified') }}
                      </el-tag>
                    </span>
                  </div>

                  <div>
                    <span>
                      <span>{{ $t('m.Training_Total_Problems') }}</span>
                    </span>
                    <span>
                      <span>{{ training.problemCount }}</span>
                    </span>
                  </div>
                  <div>
                    <span>
                      <span>{{ $t('m.Author') }}</span>
                    </span>
                    <span>
                      <span
                        ><el-link
                          type="info"
                          @click="goUserHome(training.author)"
                          >{{ training.author }}</el-link
                        ></span
                      >
                    </span>
                  </div>
                  <div>
                    <span>
                      <span>{{ $t('m.Recent_Update') }}</span>
                    </span>
                    <span>
                      <span>{{ training.gmtModified | localtime }}</span>
                    </span>
                  </div>
                </div>
              </el-card>
            </el-col>
            <el-col :sm="24" :md="17">
              <el-card>
                <div slot="header">
                  <span class="panel-title">{{
                    $t('m.Training_Introduction')
                  }}</span>
                </div>
                <Markdown 
                  :isAvoidXss="groupID" 
                  :content="training.description">
                </Markdown>
              </el-card>
            </el-col>
          </el-row>
        </el-tab-pane>

        <el-tab-pane
          :name="groupID?'GroupTrainingProblemList':'TrainingProblemList'"
          lazy
          :disabled="trainingMenuDisabled"
        >
          <span slot="label"
            ><i class="fa fa-list" aria-hidden="true"></i>&nbsp;{{
              $t('m.Problem_List')
            }}</span
          >
          <transition name="el-zoom-in-bottom">
            <router-view
              v-if="!trainingMenuDisabled && (route_name === 'TrainingProblemList' || route_name === 'GroupTrainingProblemList')"
            ></router-view>
          </transition>
        </el-tab-pane>

        <el-tab-pane
          :name="groupID?'GroupTrainingRank':'TrainingRank'"
          lazy
          :disabled="trainingMenuDisabled"
          v-if="isPrivateTraining"
        >
          <span slot="label"
            ><i class="fa fa-bar-chart" aria-hidden="true"></i>&nbsp;{{
              $t('m.Record_List')
            }}</span
          >
          <transition name="el-zoom-in-bottom">
            <router-view v-if="!trainingMenuDisabled && (route_name === 'TrainingRank' || route_name === 'GroupTrainingRank')"></router-view>
          </transition>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<script>
import { TRAINING_TYPE } from '@/common/constants';
import { mapState, mapGetters, mapActions } from 'vuex';
import myMessage from '@/common/message';
import api from '@/common/api';
import Markdown from '@/components/oj/common/Markdown';
import ProgrammingVirtualEntry from '@/components/oj/contest/ProgrammingVirtualEntry';
export default {
  components: { 
    Markdown, ProgrammingVirtualEntry
  },
  data() {
    return {
      route_name: 'TrainingDetails',
      TRAINING_TYPE: {},
      trainingPassword: '',
      btnLoading: false,
      customColors: [
        { color: '#909399', percentage: 20 },
        { color: '#f56c6c', percentage: 40 },
        { color: '#e6a23c', percentage: 60 },
        { color: '#1989fa', percentage: 80 },
        { color: '#67c23a', percentage: 100 },
      ],
      groupID:null,
    };
  },
  created() {
    this.TRAINING_TYPE = Object.assign({}, TRAINING_TYPE);
    this.updateRouteTab(this.$route);
    this.loadTraining();
  },
  methods: {
    ...mapActions(['changeDomTitle']),
    updateRouteTab(route) {
      this.groupID = route.params.groupID || null;
      if (route.name === 'GroupTrainingProblemDetails') {
        this.route_name = 'GroupTrainingProblemList';
      } else if (route.name === 'TrainingProblemDetails') {
        this.route_name = 'TrainingProblemList';
      } else {
        this.route_name = route.name;
      }
    },
    async loadTraining() {
      this.trainingPassword = '';
      this.btnLoading = false;
      try {
        const res = await this.$store.dispatch('getTraining');
        if (!res) return;
        this.changeDomTitle({ title: res.data.data.title });
        const details = this.groupID ? 'GroupTrainingDetails' : 'TrainingDetails';
        if (this.trainingAccessReason && this.$route.name !== details) {
          await this.$router.replace({ name: details });
        }
      } catch (err) {
        // API errors are displayed by the request interceptor.
      }
    },
    tabClick(tab) {
      let name = tab.name;
      if (name !== this.$route.name) {
        this.$router.push({ name: name });
      }
    },
    async checkPassword() {
      if (this.btnLoading || !this.trainingPasswordFormVisible) return;
      if (this.trainingPassword === '') {
        myMessage.warning(this.$i18n.t('m.Enter_the_training_password'));
        return;
      }
      this.btnLoading = true;
      const requestId = this.trainingRequestId;
      try {
        await api.registerTraining(String(this.training.id), this.trainingPassword);
        if (requestId !== this.trainingRequestId) return;
        const result = await this.$store.dispatch('getTrainingAccess');
        if (result && result.data.data.access) {
          this.trainingPassword = '';
          myMessage.success(this.$i18n.t('m.Register_training_successfully'));
        }
      } catch (err) {
        // API errors are displayed by the request interceptor.
      } finally {
        if (requestId === this.trainingRequestId) {
          this.btnLoading = false;
        }
      }
    },
    goUserHome(username) {
      this.$router.push({
        name: 'UserHome',
        query: { username: username },
      });
    },
    getAcProblemPercent() {
      if (!this.training.problemCount) {
        return 100;
      }
      if (this.training.acCount == null) {
        this.training.acCount = 0;
      }
      return (
        (this.training.acCount / this.training.problemCount) *
        100
      ).toFixed(2);
    },
  },
  computed: {
    ...mapState({
      training: (state) => state.training.training,
      trainingAccessReason: (state) => state.training.accessReason,
      trainingRequestId: (state) => state.training.requestId,
    }),
    ...mapGetters([
      'trainingPasswordFormVisible',
      'trainingMenuDisabled',
      'isPrivateTraining',
      'isAuthenticated',
    ]),
  },
  watch: {
    $route(newVal, oldVal) {
      this.updateRouteTab(newVal);
      if (newVal.params.trainingID !== oldVal.params.trainingID || newVal.params.groupID !== oldVal.params.groupID) {
        this.loadTraining();
      } else {
        this.changeDomTitle({ title: this.training.title });
      }
    },
  },
  beforeDestroy() {
    this.$store.commit('clearTraining');
  },
};
</script>

<style scoped>
.card-top {
  margin-top: 15px;
}
.training-header {
  text-align: center;
}
.count {
  margin-top: 10px;
  font-size: 18px;
  font-weight: 700;
}
.password-form-card {
  text-align: center;
  margin-bottom: 15px;
}

.info-rows > * {
  margin-bottom: var(--info-row-margin-bottom, 1em);
  display: flex;
  align-items: center;
  font-size: 16px;
  line-height: 1.5;
  color: var(--text);
}
.info-rows > * > *:first-child {
  flex: 1 0 auto;
  text-align: left;
}
.info-rows > :last-child {
  margin-bottom: 0;
}
/deep/ .el-card__header {
  border-bottom: 0px;
  padding-bottom: 0px;
}
/deep/.el-tabs__nav-wrap {
  background: var(--surface);
  border-radius: 3px;
}
/deep/.el-tabs--top .el-tabs__item.is-top:nth-child(2) {
  padding-left: 20px;
}
</style>
