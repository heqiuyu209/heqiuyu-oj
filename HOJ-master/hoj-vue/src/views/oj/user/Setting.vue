<template>
  <el-card class="box-card">
    <el-collapse v-model="activeName" accordion>
      <el-collapse-item name="Account">
        <template slot="title">
          <i class="fa fa-gear"> {{ $t('m.Account_Setting') }}</i>
        </template>
        <component :is="Account"></component>
      </el-collapse-item>
      <el-collapse-item name="UserInfo">
        <template slot="title">
          <i class="fa fa-gear"> {{ $t('m.UserInfo_Setting') }}</i>
        </template>
        <component :is="UserInfo"></component>
      </el-collapse-item>
      <el-collapse-item name="Shortcuts">
        <template slot="title"><i class="el-icon-key" /> 快捷键设置</template>
        <div class="shortcut-settings">
          <label class="shortcut-row">
            <span>草稿板画布缩放</span>
            <el-select v-model="canvasZoom" size="small" aria-label="画布缩放快捷键">
              <el-option v-for="option in canvasZoomOptions" :key="option.value" :label="option.label" :value="option.value" />
            </el-select>
          </label>
          <small class="muted">鼠标位于绘图区时生效。</small>
          <small v-if="!shortcutSaved" class="shortcut-error" role="status">当前浏览器无法保存快捷键。</small>
        </div>
      </el-collapse-item>
      <el-collapse-item name="Platforms"><template slot="title"><i class="el-icon-connection" /> 跨平台账号关联</template><ExternalAccounts v-if="activeName === 'Platforms' && currentUid" :uid="currentUid" /></el-collapse-item>
      <el-collapse-item name="Capture">
        <template slot="title"><i class="el-icon-collection" /> 浏览器题面采集</template>
        <CaptureConnection v-if="activeName === 'Capture' && currentUid" :key="currentUid + ':' + $store.getters.authEpoch" />
      </el-collapse-item>
    </el-collapse>
  </el-card>
</template>
<script>
import ExternalAccounts from '@/components/oj/learning/ExternalAccounts';
import CaptureConnection from '@/components/oj/setting/CaptureConnection';
import { canvasZoomOptions, learningShortcuts, setCanvasZoomShortcut } from '@/common/learningShortcuts';
const Account = () => import('@/components/oj/setting/Account');
const UserInfo = () => import('@/components/oj/setting/UserInfo');
export default {
  components: {
    CaptureConnection,
    ExternalAccounts,
    Account,
    UserInfo,
  },
  computed: {
    canvasZoom: {
      get() { return learningShortcuts.canvasZoom; },
      set(value) { this.shortcutSaved = setCanvasZoomShortcut(value); },
    },
    currentUid() {
      return this.$store.getters.isAuthenticated ? this.$store.getters.userInfo.uid || '' : '';
    },
  },
  data() {
    return {
      Account: 'Account',
      UserInfo: 'UserInfo',
      activeName: 'Account',
      canvasZoomOptions,
      shortcutSaved: true,
    };
  },
};
</script>
<style scoped>
.shortcut-settings { display: grid; gap: 6px; }
.shortcut-row { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.shortcut-row .el-select { width: 152px; }
.shortcut-error { color: #e15b5b; }
@media screen and (min-width: 1200px) {
  .box-card {
    margin-left: 10%;
    margin-right: 10%;
  }
}
/deep/ .el-collapse-item__header {
  border-radius: 4px;
  font-size: 18px;
  color: #409eff;
}
</style>
