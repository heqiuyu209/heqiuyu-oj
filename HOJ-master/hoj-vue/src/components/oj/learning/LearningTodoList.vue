<template>
  <section class="learning-todos" aria-label="待办事项">
    <h3 v-if="uid" class="todo-heading">账户待办</h3>
    <form class="todo-add" @submit.prevent="add">
      <el-input v-model="draft" size="small" aria-label="新待办" placeholder="添加一项待办" maxlength="200" :disabled="saving" />
      <el-button type="primary" size="small" native-type="submit" :disabled="!draft.trim() || saving">添加</el-button>
    </form>
    <el-button v-if="uid && legacy.length" class="todo-import" type="text" size="mini" :disabled="saving" @click="importLegacy">
      导入本机待办（{{ legacy.length }}）
    </el-button>
    <p v-if="loading && !items.length" class="todo-empty" role="status">正在读取待办</p>
    <p v-else-if="!items.length && !error" class="todo-empty">还没有待办</p>
    <ul v-else class="todo-items">
      <li v-for="item in items" :key="item.id" class="todo-row">
        <form v-if="editingId === item.id" class="todo-edit" @submit.prevent="rename" @keydown.esc.stop.prevent="cancelEdit">
          <el-input v-if="item.kind !== 'PROBLEM' && !editingSlot" v-model="editingTitle" type="textarea" maxlength="240"
            :autosize="{ minRows: 1, maxRows: 4 }" aria-label="编辑待办内容" />
          <div v-if="uid" class="todo-date-fields">
            <label v-if="editingSlot">现有时段
              <select v-model="editingSlot"><option v-for="slot in item.slots" :key="slot.date">{{ slot.date }}</option></select>
            </label>
            <label>日期<input v-model="editingDate" type="date" :required="!!editingItem.planId && !!editingItem.currentDueAt" /></label>
            <label v-if="!editingSlot">分钟<input v-model="editingMinutes" type="number" min="0" max="480" /></label>
          </div>
          <div class="todo-actions">
            <el-button size="mini" :disabled="saving" @click="cancelEdit">取消</el-button>
            <el-button size="mini" type="primary" native-type="submit" :disabled="!editingTitle.trim() || saving">保存</el-button>
          </div>
        </form>
        <template v-else>
          <label class="todo-task" :class="{ completed: item.completed }">
            <input type="checkbox" :checked="item.completed" :disabled="saving || item.kind === 'PROBLEM'" @change="toggle(item, $event)" />
            <span class="todo-content">
              <router-link v-if="item.displayId" class="todo-title" :to="'/problem/' + encodeURIComponent(item.displayId)">{{ item.title }}</router-link>
              <span v-else class="todo-title">{{ item.title || '题目已不可用' }}</span>
              <small v-if="item.currentDueAt || item.minutes || item.kind === 'PROBLEM'" class="todo-meta">
                {{ [item.currentDueAt, item.minutes ? item.minutes + ' 分钟' : '', item.kind === 'PROBLEM' ? '按判题更新' : ''].filter(Boolean).join(' · ') }}
              </small>
            </span>
          </label>
          <div class="todo-actions">
            <button v-if="item.title" type="button" class="todo-icon" title="编辑待办" aria-label="编辑待办" :disabled="saving" @click="edit(item)">
              <i class="el-icon-edit" aria-hidden="true"></i>
            </button>
            <button v-if="!item.planId" type="button" class="todo-icon" title="删除待办" aria-label="删除待办" :disabled="saving" @click="remove(item)">
              <i class="el-icon-delete" aria-hidden="true"></i>
            </button>
          </div>
        </template>
      </li>
    </ul>
    <div v-if="uid && (page > 1 || more)" class="todo-actions todo-pagination">
      <el-button size="mini" :disabled="loading || saving || page <= 1" @click="load(page - 1)">上一页</el-button>
      <el-button size="mini" :disabled="loading || saving || !more" @click="load(page + 1)">下一页</el-button>
    </div>
    <p v-if="error" class="todo-error" role="alert">{{ error }} <el-button type="text" size="mini" :disabled="loading || saving" @click="load(page)">刷新</el-button></p>
    <p v-if="!saved" class="todo-error" role="status">待办未保存，请检查浏览器的存储权限或空间。</p>
  </section>
</template>

<script>
import api from '@/common/api';
import { readPreference, savePreference } from '@/common/appearance';
import { responseData, errorMessage } from '@/common/objective';

export default {
  name: 'LearningTodoList',
  props: {
    storageKey: { type: String, required: true },
    legacyPlanKey: { type: String, required: true },
    uid: String,
    active: { type: Boolean, default: true },
  },
  data: () => ({
    items: [], draft: '', editingItem: null, editingTitle: '', saved: true,
    editingDate: '', editingMinutes: '', editingSlot: '',
    legacy: [], page: 1, more: false, loading: false, saving: false, loadVersion: 0, error: '',
  }),
  computed: { editingId() { return this.editingItem && this.editingItem.id; } },
  watch: {
    storageKey: {
      immediate: true,
      handler() {
        this.draft = '';
        this.cancelEdit();
        this.load();
      },
    },
    legacyPlanKey() { this.load(this.page); },
    active(value) { if (value && this.uid) this.load(); },
  },
  mounted() {
    window.addEventListener('storage', this.syncStorage);
    this.$root.$on('hoj:account-tasks-changed', this.onAccountChange);
  },
  beforeDestroy() {
    this.loadVersion++;
    window.removeEventListener('storage', this.syncStorage);
    this.$root.$off('hoj:account-tasks-changed', this.onAccountChange);
  },
  methods: {
    onAccountChange(uid) { if (uid === this.uid && this.active) this.load(); },
    readList() {
      const stored = readPreference(this.storageKey, {});
      return {
        ...stored,
        items: Array.isArray(stored.items) ? stored.items : [],
        importedPlans: Array.isArray(stored.importedPlans) ? stored.importedPlans : [],
        accountImported: Array.isArray(stored.accountImported) ? stored.accountImported : [],
      };
    },
    async load(page = 1) {
      const list = this.readList();
      const plan = readPreference(this.legacyPlanKey, {}).plan;
      this.saved = true;
      if (typeof plan === 'string' && plan.trim() && !list.importedPlans.includes(this.legacyPlanKey)) {
        list.items.push({ id: 'plan:' + this.legacyPlanKey, title: plan.trim(), completed: false });
        list.importedPlans.push(this.legacyPlanKey);
        this.saved = savePreference(this.storageKey, list);
      }
      if (this.uid) {
        const imported = new Set(list.accountImported);
        this.legacy = list.items.filter(item => !imported.has(item.id));
        if (!this.active) return;
        const version = ++this.loadVersion;
        this.loading = true;
        this.error = '';
        try {
          const result = responseData(await api.accountTasks({ page }));
          if (version !== this.loadVersion) return;
          this.items = result.items.map(task => ({ ...task, completed: task.status === 'DONE' }));
          this.more = result.hasMore;
          this.page = page;
        } catch (error) {
          if (version === this.loadVersion) this.error = errorMessage(error);
        } finally {
          if (version === this.loadVersion) this.loading = false;
        }
        return;
      }
      this.items = list.items;
    },
    syncStorage(event) {
      if (event.key !== 'cdutetc:' + this.storageKey && event.key !== null) return;
      if (this.uid) this.load(this.page);
      else this.items = this.readList().items;
    },
    persist(list) {
      this.saved = savePreference(this.storageKey, list);
      if (this.saved) this.items = list.items;
      return this.saved;
    },
    updateItems(update) {
      const list = this.readList();
      list.items = update(list.items);
      return this.persist(list);
    },
    async add() {
      const title = this.draft.trim();
      if (!title) return;
      if (this.uid) {
        if (await this.saveAccount(() => api.addAccountTask({ title }))) this.draft = '';
        return;
      }
      const createdAt = Date.now();
      const id = createdAt.toString(36) + '-' + Math.random().toString(36).slice(2);
      if (this.updateItems(items => [...items, { id, title, completed: false, createdAt }])) this.draft = '';
    },
    edit(item) {
      this.editingItem = item;
      this.editingTitle = item.title;
      this.editingDate = item.currentDueAt || '';
      this.editingMinutes = item.minutes || '';
      this.editingSlot = item.slots && item.slots.length > 1 ? item.slots[0].date : '';
      if (this.editingSlot) this.editingDate = '';
      this.$nextTick(() => {
        const input = this.$el.querySelector('.todo-edit textarea, .todo-edit input');
        if (input) input.focus();
      });
    },
    cancelEdit() {
      this.editingItem = null;
      this.editingTitle = '';
    },
    async rename() {
      const title = this.editingTitle.trim();
      if (!title) return;
      if (this.uid) {
        const item = this.editingItem;
        if (this.editingSlot) {
          if (await this.saveAccount(() => api.editAccountTask(item.id, {
            revision: item.revision, operation: 'MOVE', fromDate: this.editingSlot, toDate: this.editingDate,
          }))) this.cancelEdit();
          return;
        }
        const patch = { revision: item.revision };
        if (item.kind !== 'PROBLEM' && title !== item.title) patch.title = title;
        if (this.editingDate !== (item.currentDueAt || '')) patch.dueDate = this.editingDate;
        if (Number(this.editingMinutes) !== item.minutes) patch.minutes = Number(this.editingMinutes);
        if (Object.keys(patch).length === 1 || await this.saveAccount(() => api.updateAccountTask(item.id, patch))) this.cancelEdit();
        return;
      }
      const saved = this.updateItems(items => items.map(item => item.id === this.editingId ? { ...item, title } : item));
      if (saved) this.cancelEdit();
    },
    toggle(item, event) {
      const completed = event.target.checked;
      if (this.uid) {
        event.target.checked = item.completed;
        this.saveAccount(() => api.updateAccountTask(item.id, { revision: item.revision, completed }));
        return;
      }
      const saved = this.updateItems(items => items.map(task => task.id === item.id ? { ...task, completed } : task));
      if (!saved) event.target.checked = item.completed;
    },
    remove(item) {
      if (this.uid) this.saveAccount(() => api.deleteAccountTask(item.id, item.revision));
      else this.updateItems(items => items.filter(task => task.id !== item.id));
    },
    async saveAccount(action) {
      if (this.saving) return false;
      this.saving = true;
      this.error = '';
      try {
        await action();
        if (!this._isDestroyed) this.$root.$emit('hoj:account-tasks-changed', this.uid);
        return true;
      } catch (error) {
        if ((error.response?.status || error.data?.status) === 409) {
          this.cancelEdit();
          await this.load(this.page);
        }
        this.error = errorMessage(error);
        return false;
      } finally { this.saving = false; }
    },
    importLegacy() {
      const epoch = this.$store.getters.authEpoch;
      const legacy = this.legacy;
      this.saveAccount(async () => {
        for (let offset = 0; offset < legacy.length; offset += 100) {
          if (this.$store.getters.authEpoch !== epoch) break;
          const batch = legacy.slice(offset, offset + 100).map(({ id, title, completed }) => ({ id, title, completed: !!completed }));
          await api.importAccountTasks(batch);
          const list = this.readList();
          list.accountImported = Array.from(new Set([...list.accountImported, ...batch.map(item => item.id)]));
          savePreference(this.storageKey, list);
        }
      });
    },
  },
};
</script>

<style scoped>
.learning-todos { min-width: 0; }
.todo-heading { margin: 0 0 4px; font-size: 14px; font-weight: 600; color: var(--text); }
.todo-add { display: flex; gap: 8px; }
.todo-add .el-input { flex: 1; min-width: 0; }
.todo-items { margin: 12px 0 0; padding: 0; list-style: none; }
.todo-row {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  min-height: 42px;
  padding: 5px 0;
  border-bottom: 1px solid var(--line);
}
.todo-task { display: flex; align-items: flex-start; gap: 8px; flex: 1; min-width: 0; padding: 5px 0; }
.todo-task input { flex: none; width: 16px; height: 16px; margin: 2px 0 0; accent-color: var(--accent); }
.todo-content { min-width: 0; }
.todo-title { min-width: 0; color: var(--text); line-height: 1.5; white-space: pre-wrap; overflow-wrap: anywhere; }
.todo-meta { display: block; color: var(--muted); }
.todo-task.completed .todo-title { color: var(--muted); text-decoration: line-through; }
.todo-actions { display: flex; align-items: center; justify-content: flex-end; gap: 4px; }
.todo-actions .el-button + .el-button { margin-left: 0; }
.todo-icon {
  width: 30px;
  height: 30px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--muted);
  cursor: pointer;
}
.todo-icon:hover { color: var(--accent); background: var(--soft); }
.todo-icon:disabled { opacity: .5; cursor: default; }
.todo-edit { display: grid; gap: 6px; width: 100%; min-width: 0; }
.todo-date-fields { display: flex; flex-wrap: wrap; gap: 8px; }
.todo-date-fields label { display: grid; gap: 4px; color: var(--muted); }
.todo-date-fields input, .todo-date-fields select { border: 1px solid var(--line); border-radius: 6px; background: var(--panel-bg, white); padding: 4px 6px; color: var(--text); }
.todo-date-fields input[type="number"] { width: 72px; }
.todo-pagination, .todo-import { margin-top: 6px; }
.todo-empty, .todo-error { margin: 12px 0 0; color: var(--muted); font-size: 13px; }
.todo-error { color: #e15b5b; }
</style>
