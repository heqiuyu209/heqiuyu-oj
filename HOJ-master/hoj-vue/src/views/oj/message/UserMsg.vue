<template>
  <div class="msg-wrap" v-loading="loading">
    <div class="msg-list-header">
      <h2 class="msg-list-title">{{ $t('m.' + route_name) }}</h2>
      <div class="msg-list-meta">
        <span>{{ $t('m.Msg_Total') + ' ' + total + ' ' + $t('m.Msg_Messages') }}</span>
        <button
          v-if="total > 0"
          type="button"
          class="clear-all"
          @click="deleteMsg()"
        >{{ $t('m.Clean_All') }}</button>
      </div>
    </div>
    <template v-if="dataList.length > 0">
      <el-card shadow="never" class="box-card" v-for="(item, index) in dataList" :key="item.id || index">
        <div class="msg-list-item">
          <span class="svg-lt" v-if="!item.state">
            <svg
              t="1633158277197"
              class="icon"
              viewBox="0 0 1024 1024"
              version="1.1"
              xmlns="http://www.w3.org/2000/svg"
              p-id="4745"
              width="32"
              height="32"
            >
              <path
                d="M512 322c-104.92 0-190 85.08-190 190s85.08 190 190 190 190-85.06 190-190-85.08-190-190-190z"
                p-id="4746"
                fill="#d81e06"
              ></path>
            </svg>
          </span>
          <span
            @click="getInfoByUsername(item.senderId, item.senderUsername)"
            style="cursor: pointer;"
          >
            <avatar
              :username="item.senderUsername"
              :inline="true"
              :size="40"
              color="#FFF"
              :src="item.senderAvatar"
              :title="item.senderUsername"
            ></avatar>
          </span>
          <div class="title">
            <div>
              <span
                style="margin-right:3px;"
                class="user-name"
                @click="getInfoByUsername(item.senderId, item.senderUsername)"
                :title="item.senderUsername"
                >{{ item.senderUsername }}</span
              >
              <span class="msg-action">
                {{ $t('m.Action_' + item.action) }}
              </span>
            </div>
            <div @click="goMsgSourceUrl(item.url)" style="cursor: pointer;">
              <div
                class="content"
                v-if="item.sourceContent != null"
                v-dompurify-html="item.sourceContent"
              ></div>

              <div
                class="orginal-reply"
                v-if="item.quoteContent != null"
                v-dompurify-html="item.quoteContent"
              ></div>
            </div>
            <div class="extra-info">
              <span
                ><i class="el-icon-time">
                  <el-tooltip
                    :content="item.gmtCreate | localtime"
                    placement="top"
                  >
                    <span>&nbsp;{{ item.gmtCreate | fromNow }}</span>
                  </el-tooltip></i
                ></span
              >
              <span class="delete" @click="deleteMsg(item.id)"
                ><i class="el-icon-delete"> {{ $t('m.Delete') }}</i></span
              >
            </div>
          </div>
        </div>
        <div class="link-discussion">
          <span
            >{{
              item.sourceType == 'Discussion'
                ? $t('m.From_Discussion_Post')
                : $t('m.From_the_Contest')
            }}
            <span class="title" @click="goMsgSourceUrl(item.url)"
              >“{{ item.sourceTitle }}”</span
            ></span
          >
        </div>
      </el-card>
    </template>
    <template v-else
      ><el-empty :description="$t('m.No_Data')"></el-empty>
    </template>
    <Pagination
      :total="total"
      :page-size="query.limit"
      @on-change="changeRoute"
      :current.sync="query.currentPage"
    ></Pagination>
  </div>
</template>
<script>
import Avatar from 'vue-avatar';
import api from '@/common/api';
import myMessage from '@/common/message';
import Pagination from '@/components/oj/common/Pagination';
export default {
  components: { Avatar, Pagination },
  data() {
    return {
      dataList: [],
      query: {
        currentPage: 1,
        limit: 6,
      },
      loading: false,
      total: 0,
      route_name: 'DiscussMsg',
    };
  },
  created() {
    this.route_name = this.$route.name;
  },
  mounted() {
    let query = this.$route.query;
    this.query.currentPage = parseInt(query.currentPage) || 1;
    if (this.query.currentPage < 1) {
      this.query.currentPage = 1;
    }
    this.getMsgList();
  },
  methods: {
    getMsgList() {
      let queryParams = Object.assign({}, this.query);
      this.loading = true;
      api.getMsgList(this.route_name, queryParams).then(
        (res) => {
          this.total = res.data.data.total;
          this.dataList = res.data.data.records;
          this.loading = false;
          this.substractUnreadMsgNum();
        },
        (err) => {
          this.loading = false;
        }
      );
    },
    changeRoute(page) {
      this.query.currentPage = page;
      this.getMsgList();
    },
    goMsgSourceUrl(url) {
      this.$router.push({
        path: url,
      });
    },
    getInfoByUsername(uid, username) {
      this.$router.push({
        path: '/user-home',
        query: { uid, username },
      });
    },
    deleteMsg(id = undefined) {
      this.$confirm(this.$i18n.t('m.Delete_Msg_Tips'), 'Tips', {
        confirmButtonText: this.$i18n.t('m.OK'),
        cancelButtonText: this.$i18n.t('m.Cancel'),
        type: 'warning',
      }).then(() => {
        api.cleanMsg(this.route_name, id).then(() => {
          myMessage.success(this.$i18n.t('m.Delete_successfully'));
          this.getMsgList();
        });
      }).catch(() => {});
    },
    substractUnreadMsgNum() {
      let countName;
      switch (this.route_name) {
        case 'DiscussMsg':
          countName = 'comment';
          break;
        case 'ReplyMsg':
          countName = 'reply';
          break;
        case 'LikeMsg':
          countName = 'like';
          break;
      }
      let needSubstractMsg = {
        name: countName,
        num: this.query.limit,
      };
      this.$store.dispatch('substractUnreadMessageCount', needSubstractMsg);
    },
  },
};
</script>
<style scoped>
.box-card {
  margin-bottom: 12px;
  position: relative;
  border-radius: 10px;
  border: 1px solid var(--line, #d8e5eb);
  background: var(--soft, #f4f8fa);
  transition: border-color 180ms ease;
}
.box-card:hover {
  border-color: rgba(33, 124, 158, 0.35);
}
.box-card /deep/ .el-card__body {
  padding: 14px 16px;
}
.msg-wrap {
  min-width: 0;
}
.msg-list-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding-bottom: 14px;
  margin-bottom: 16px;
  border-bottom: 1px solid var(--line, #d8e5eb);
}
.msg-list-title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  color: var(--text, #233e4c);
}
.msg-list-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 13px;
  color: var(--muted, #657c88);
}
.clear-all {
  padding: 0;
  border: 0;
  background: transparent;
  cursor: pointer;
  font: inherit;
  font-weight: 600;
  color: var(--accent, #217c9e);
}
.clear-all:hover {
  color: #cf524e;
}
.svg-lt {
  position: absolute;
  top: 4px;
  right: 4px;
}
.msg-list-item {
  display: flex;
  align-items: flex-start;
}
.msg-list-item .title {
  color: var(--muted, #657c88);
  font-size: 14px;
  margin-left: 13px;
  flex: 1 1 auto;
  min-width: 0;
}
.msg-list-item .title .content {
  color: var(--text, #233e4c);
  word-break: break-word;
  margin: 8px 0;
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  line-height: 20px;
  max-height: 2.6em;
}
.user-name {
  color: var(--text, #233e4c);
  font-weight: 600;
}
.user-name:hover {
  cursor: pointer;
  color: var(--accent, #217c9e);
}
.msg-action {
  font-size: 14px;
  margin-left: 5px;
  color: var(--muted, #657c88);
}
.msg-list-item .orginal-reply {
  color: var(--muted, #657c88);
  border-left: 2px solid var(--line, #d8e5eb);
  margin: 6px 0 4px;
  padding-left: 8px;
  font-size: 12px;
  line-height: 16px;
  overflow: hidden;
  text-overflow: ellipsis;
  word-break: break-word;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  max-height: 2.6em;
}
.msg-list-item .extra-info {
  color: var(--muted, #657c88);
  font-size: 12px;
  line-height: 24px;
}
.msg-list-item .extra-info span {
  margin-right: 12px;
}
.msg-list-item .extra-info .delete:hover {
  cursor: pointer;
  color: #cf524e;
}
.link-discussion {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--line, #d8e5eb);
  color: var(--muted, #657c88);
  font-size: 13px;
}
.link-discussion .title {
  color: var(--accent, #217c9e);
  font-weight: 600;
  cursor: pointer;
}
.link-discussion .title:hover {
  text-decoration: underline;
}
@media only screen and (max-width: 767px) {
  .msg-action {
    font-size: 13px;
    margin-left: 0;
    display: block;
  }
  .msg-list-item .title .content,
  .msg-list-item .extra-info,
  .msg-list-item .orginal-reply {
    margin-left: -47px;
  }
}
</style>
