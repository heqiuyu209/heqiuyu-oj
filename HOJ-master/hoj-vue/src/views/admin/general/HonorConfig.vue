<template>
  <div class="honor-config-page">
    <el-card shadow="never" v-loading="loading">
      <div slot="header" class="card-header">
        <div>
          <span class="header-title">荣誉体系与学校简称配置</span>
          <small v-if="form.updatedAt" class="header-meta">
            最近修改：{{ form.updatedAt }} {{ form.updatedBy ? '(' + form.updatedBy + ')' : '' }}
          </small>
        </div>
        <div class="header-actions">
          <el-button type="warning" size="small" icon="el-icon-refresh" :loading="rebuilding" @click="rebuildNow">
            立即重算荣誉榜
          </el-button>
          <el-button type="primary" size="small" icon="el-icon-check" :loading="saving" @click="saveConfig">
            保存配置
          </el-button>
        </div>
      </div>

      <el-tabs v-model="activeTab">
        <el-tab-pane label="学校简称管理" name="schools">
          <div class="section-toolbar">
            <span class="section-hint">默认仅保留 2 所合作学校，其他或未填写学校统一回退为默认简称。</span>
            <el-button size="mini" type="primary" plain icon="el-icon-plus" @click="addSchool">新增学校</el-button>
          </div>
          <el-table :data="form.schools" border size="small">
            <el-table-column label="学校全称" min-width="220">
              <template slot-scope="{ row }">
                <el-input v-model="row.name" size="small" placeholder="例如：成都理工大学工程技术学院" />
              </template>
            </el-table-column>
            <el-table-column label="简称（称号前缀）" width="150">
              <template slot-scope="{ row }">
                <el-input v-model="row.alias" size="small" maxlength="12" placeholder="例如：理工" />
              </template>
            </el-table-column>
            <el-table-column label="匹配关键词（逗号分隔）" min-width="220">
              <template slot-scope="{ row }">
                <el-input v-model="row.keywordsText" size="small" placeholder="例如：成都理工大学工程技术学院,工程技术学院" />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="90" align="center">
              <template slot-scope="{ $index }">
                <el-button type="text" style="color:#f56c6c" @click="removeSchool($index)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-form label-width="140px" size="small" style="margin-top: 16px; max-width: 420px;">
            <el-form-item label="未匹配学校默认简称">
              <el-input v-model="form.defaultSchoolAlias" maxlength="12" placeholder="本站" />
            </el-form-item>
          </el-form>
        </el-tab-pane>

        <el-tab-pane label="段位阶梯配置" name="tiers">
          <div class="section-toolbar">
            <span class="section-hint">按综合分从高到低匹配，保存后会自动排序。修改门槛后建议点击“立即重算荣誉榜”。</span>
            <el-button size="mini" type="primary" plain icon="el-icon-plus" @click="addTier">新增段位</el-button>
          </div>
          <el-table :data="form.tiers" border size="small">
            <el-table-column label="编码" width="130">
              <template slot-scope="{ row }">
                <el-input v-model="row.code" size="small" placeholder="diamond" />
              </template>
            </el-table-column>
            <el-table-column label="名称" width="130">
              <template slot-scope="{ row }">
                <el-input v-model="row.name" size="small" placeholder="钻石" />
              </template>
            </el-table-column>
            <el-table-column label="最低综合分" width="140">
              <template slot-scope="{ row }">
                <el-input-number v-model="row.minScore" :min="0" :step="50" size="small" controls-position="right" style="width:100%" />
              </template>
            </el-table-column>
            <el-table-column label="颜色" width="190">
              <template slot-scope="{ row }">
                <div style="display:flex;align-items:center;gap:8px">
                  <el-color-picker v-model="row.color" size="small" />
                  <el-input v-model="row.color" size="small" maxlength="7" />
                </div>
              </template>
            </el-table-column>
            <el-table-column label="预览" width="120" align="center">
              <template slot-scope="{ row }">
                <UserTitleBadge :title-text="row.name || '预览'" badge-type="TIER" :badge-color="row.color" size="sm" />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="80" align="center">
              <template slot-scope="{ $index }">
                <el-button type="text" style="color:#f56c6c" :disabled="form.tiers.length <= 1" @click="removeTier($index)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="计分公式与周榜" name="rules">
          <el-form label-width="170px" size="small" style="max-width: 560px;">
            <el-form-item label="每道独立 AC 题分数">
              <el-input-number v-model="form.scorePerSolved" :min="0" :max="1000" />
            </el-form-item>
            <el-form-item label="每个活跃方向奖励分">
              <el-input-number v-model="form.scorePerGroup" :min="0" :max="1000" />
            </el-form-item>
            <el-form-item label="Rating 计分基准线">
              <el-input-number v-model="form.ratingBase" :min="0" :max="3000" :step="50" />
              <div class="field-hint">综合分中计入 max(0, 比赛 Rating - 基准线)</div>
            </el-form-item>
            <el-form-item label="方向榜首徽章颜色">
              <div style="display:flex;align-items:center;gap:8px">
                <el-color-picker v-model="form.championColor" size="small" />
                <el-input v-model="form.championColor" style="width:120px" maxlength="7" />
              </div>
            </el-form-item>
            <el-form-item label="启用每周动态勋章">
              <el-switch v-model="form.weeklyBadgesEnabled" />
              <div class="field-hint">包含：本周卷王、本周涨分王、连胜达人</div>
            </el-form-item>
            <el-form-item label="连胜达人天数门槛">
              <el-input-number v-model="form.streakDaysThreshold" :min="2" :max="365" />
            </el-form-item>
          </el-form>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<script>
import api from '@/common/api';
import UserTitleBadge from '@/components/oj/common/UserTitleBadge';

export default {
  name: 'HonorConfig',
  components: { UserTitleBadge },
  data() {
    return {
      loading: false,
      saving: false,
      rebuilding: false,
      activeTab: 'schools',
      form: {
        schools: [],
        defaultSchoolAlias: '本站',
        tiers: [],
        scorePerSolved: 15,
        scorePerGroup: 25,
        ratingBase: 1400,
        championColor: '#d93025',
        weeklyBadgesEnabled: true,
        streakDaysThreshold: 7,
        shortGroupNames: {},
        updatedBy: '',
        updatedAt: '',
      },
    };
  },
  mounted() {
    this.loadConfig();
  },
  methods: {
    applyConfig(data) {
      const d = data || {};
      this.form = {
        schools: (d.schools || []).map((s) => ({
          name: s.name || '',
          alias: s.alias || '',
          keywordsText: Array.isArray(s.keywords) ? s.keywords.join(',') : (s.name || ''),
        })),
        defaultSchoolAlias: d.defaultSchoolAlias || '本站',
        tiers: (d.tiers || []).map((t) => ({
          code: t.code || '',
          name: t.name || '',
          color: t.color || '#64748b',
          minScore: Number(t.minScore) || 0,
        })),
        scorePerSolved: d.scorePerSolved != null ? Number(d.scorePerSolved) : 15,
        scorePerGroup: d.scorePerGroup != null ? Number(d.scorePerGroup) : 25,
        ratingBase: d.ratingBase != null ? Number(d.ratingBase) : 1400,
        championColor: d.championColor || '#d93025',
        weeklyBadgesEnabled: d.weeklyBadgesEnabled !== false,
        streakDaysThreshold: d.streakDaysThreshold != null ? Number(d.streakDaysThreshold) : 7,
        shortGroupNames: Object.assign({}, d.shortGroupNames || {}),
        updatedBy: d.updatedBy || '',
        updatedAt: d.updatedAt || '',
      };
    },
    async loadConfig() {
      this.loading = true;
      try {
        const res = await api.admin_getHonorConfig();
        this.applyConfig(res && res.data && res.data.data);
      } catch (e) {
        this.$message.error('加载荣誉配置失败');
      } finally {
        this.loading = false;
      }
    },
    addSchool() {
      this.form.schools.push({ name: '', alias: '', keywordsText: '' });
    },
    removeSchool(idx) {
      this.form.schools.splice(idx, 1);
    },
    addTier() {
      this.form.tiers.push({ code: 'custom_' + (this.form.tiers.length + 1), name: '新段位', color: '#2563eb', minScore: 0 });
    },
    removeTier(idx) {
      this.form.tiers.splice(idx, 1);
    },
    async saveConfig() {
      this.saving = true;
      try {
        const payload = {
          schools: this.form.schools.map((s) => ({
            name: s.name,
            alias: s.alias,
            keywords: (s.keywordsText || '').split(/[,，]/).map((k) => k.trim()).filter(Boolean),
          })),
          defaultSchoolAlias: this.form.defaultSchoolAlias,
          tiers: this.form.tiers,
          scorePerSolved: this.form.scorePerSolved,
          scorePerGroup: this.form.scorePerGroup,
          ratingBase: this.form.ratingBase,
          championColor: this.form.championColor,
          weeklyBadgesEnabled: this.form.weeklyBadgesEnabled,
          streakDaysThreshold: this.form.streakDaysThreshold,
          shortGroupNames: this.form.shortGroupNames,
        };
        const res = await api.admin_saveHonorConfig(payload);
        this.applyConfig(res && res.data && res.data.data);
        this.$message.success('荣誉配置已保存');
      } catch (e) {
        const msg = (e && e.data && e.data.msg) || '保存失败，请检查输入格式';
        this.$message.error(msg);
      } finally {
        this.saving = false;
      }
    },
    async rebuildNow() {
      this.rebuilding = true;
      try {
        const res = await api.admin_rebuildHonors();
        const summary = (res && res.data && res.data.data) || {};
        this.$message.success(`重算完成：共处理 ${summary.rebuiltUsers || 0} 名用户`);
      } catch (e) {
        this.$message.error('重算荣誉榜失败');
      } finally {
        this.rebuilding = false;
      }
    },
  },
};
</script>

<style scoped>
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.header-title {
  font-size: 16px;
  font-weight: 700;
}
.header-meta {
  display: block;
  color: #909399;
  margin-top: 2px;
}
.header-actions {
  display: flex;
  gap: 8px;
}
.section-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
  gap: 12px;
}
.section-hint {
  font-size: 13px;
  color: #606266;
}
.field-hint {
  font-size: 12px;
  color: #909399;
  line-height: 1.4;
  margin-top: 4px;
}
</style>
