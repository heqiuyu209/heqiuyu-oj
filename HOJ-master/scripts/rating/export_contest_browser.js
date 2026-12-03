// 在已登录的比赛页面开发者工具 Console 运行。只读同站接口，下载一个不含登录令牌的 JSON。
(async () => {
  "use strict";
  const allowedHosts = new Set(["www.cdutetcoj.xyz", "cdutetcoj.xyz"]);
  const match = location.pathname.match(/^\/contest\/(\d+)(?:\/|$)/);
  if (location.protocol !== "https:" || !allowedHosts.has(location.hostname) || !match) {
    throw new Error("请在 https://www.cdutetcoj.xyz/contest/比赛ID/ 的已登录页面运行。");
  }
  const cid = Number(match[1]);
  const token = localStorage.getItem("token");
  if (!token) throw new Error("请先登录网站，再运行导出脚本。");
  const headers = { "Authorization": token, "Url-Type": "general", "Accept": "application/json" };
  async function request(path, data) {
    const response = await fetch(path, {
      method: data === undefined ? "GET" : "POST", credentials: "same-origin",
      headers: data === undefined ? headers : { ...headers, "Content-Type": "application/json" },
      ...(data === undefined ? {} : { body: JSON.stringify(data) }),
    });
    if (!response.ok) throw new Error(`读取 ${path.split("?")[0]} 失败：HTTP ${response.status}`);
    const body = await response.json();
    if (body.status !== 200) throw new Error(`读取失败：${body.msg || body.status}`);
    return body;
  }
  const before = await request(`/api/get-contest-info?cid=${cid}`);
  const info = before.data;
  if (Number(info.id) !== cid || info.type !== 0) throw new Error("首版导出仅支持指定比赛的 ACM 个人赛。");
  const start = Date.parse(info.startTime), now = Date.parse(info.now), end = Date.parse(info.endTime);
  if (![start, now, end].every(Number.isFinite) || end <= start) throw new Error("比赛时间字段无效。");
  const configuredMinutes = (end - start) / 60000;
  const defaultMinutes = cid === 1258 ? "150" : configuredMinutes > 0 && configuredMinutes <= 10080 ? String(configuredMinutes) : "";
  const input = prompt("请输入这场比赛原正式时长（分钟）。延长补题的比赛请填延长前时长；1258 已确认为 150 分钟。", defaultMinutes);
  if (input === null) { console.info("已取消导出。"); return; }
  const durationMs = Math.round(Number(input.trim()) * 60000);
  if (!Number.isSafeInteger(durationMs) || durationMs <= 0) throw new Error("正式时长必须是正数。");
  const cutoff = start + durationMs;
  if (cutoff > end) throw new Error("原正式截止不能晚于比赛配置的结束时间。");
  if (cutoff > now) throw new Error("原正式截止尚未到达，请在结束后导出。");
  function checkRankVisibility(snapshot) {
    if (snapshot.sealRank !== true) return;
    const sealStart = Date.parse(snapshot.sealRankTime);
    if ((!Number.isFinite(sealStart) || sealStart < cutoff) &&
        !(snapshot.autoRealRank === true && Date.parse(snapshot.now) > end)) {
      throw new Error("接口可能隐藏正赛提交。请使用已确认完整的服务端数据，或在确认解封后导出。");
    }
  }
  checkRankVisibility(info);
  const officialCutoff = {
    contest_id: cid, authority: "user-confirmed original duration entered in browser exporter",
    start: new Date(start).toISOString(), official_duration_seconds: durationMs / 1000,
    official_cutoff: new Date(cutoff).toISOString(), configured_end: new Date(end).toISOString(),
    server_configuration_changed: false,
  };
  async function readPages(load, allowedFields, { allowSingleDuplicate = false } = {}) {
    const result = [], ids = new Set(), seenRows = new Map();
    const currentUser = allowSingleDuplicate ? JSON.parse(localStorage.getItem("userInfo") || "null") : null;
    const currentUid = currentUser?.uid;
    let pinnedUid = null, pinnedRecord = null, retainedPinnedRecord = false;
    let expectedTotal, expectedPages, expectedSize;
    for (let page = 1; ; page++) {
      if (page > 1000) throw new Error("分页过多，请改为服务器数据库导出。");
      const response = await load(page), data = response.data;
      if (!Array.isArray(data.records) || !Number.isInteger(data.total) || !Number.isInteger(data.pages)
          || !Number.isInteger(data.size) || data.total < 0 || data.size < 1 || data.pages < 1 || data.current !== page
          || data.pages !== Math.max(1, Math.ceil(data.total / data.size))) throw new Error("接口分页字段不一致。");
      if (page === 1) { expectedTotal = data.total; expectedPages = data.pages; expectedSize = data.size; }
      if (data.total !== expectedTotal || data.pages !== expectedPages || data.size !== expectedSize) {
        throw new Error("导出期间数据变化，请稍后重新导出。");
      }
      const expectedRecordCount = Math.min(data.size, data.total - (page - 1) * data.size);
      if (data.records.length !== expectedRecordCount) throw new Error("接口返回了不完整分页。");
      const records = [];
      for (const [index, row] of data.records.entries()) {
        const id = allowedFields.includes("submitId") ? row.submitId : row.uid;
        if (id === undefined || id === null) throw new Error("分页包含空记录标识，请重新导出。");
        const selected = {};
        for (const field of allowedFields) if (Object.hasOwn(row, field)) selected[field] = row[field];
        if (allowSingleDuplicate && page === 1 && index === 0 && id === currentUid) {
          pinnedUid = id;
          pinnedRecord = selected;
          continue;
        }
        if (ids.has(id)) throw new Error("分页包含重复记录，请重新导出。");
        if (allowSingleDuplicate && id === pinnedUid) {
          if (JSON.stringify(pinnedRecord) !== JSON.stringify(selected)) {
            throw new Error("置顶选手与正式排名记录不一致，请重新导出。");
          }
          retainedPinnedRecord = true;
        }
        ids.add(id);
        seenRows.set(id, selected);
        records.push(selected);
      }
      result.push({ status: 200, data: { records, total: data.total, size: data.size, current: page, pages: data.pages } });
      console.info(`比赛 ${cid}：已读取第 ${page}/${data.pages} 页`);
      if (page === data.pages) {
        if (!allowSingleDuplicate) return result;
        const uniqueRecords = result.flatMap(item => item.data.records);
        if (pinnedUid !== null && (!retainedPinnedRecord || !ids.has(pinnedUid)
            || uniqueRecords.length !== expectedTotal - 1)) {
          throw new Error("榜单置顶记录未能与正式排名对应，请重新导出。");
        }
        const total = uniqueRecords.length;
        const pages = Math.max(1, Math.ceil(total / expectedSize));
        return Array.from({ length: pages }, (_, index) => ({ status: 200, data: {
          records: uniqueRecords.slice(index * expectedSize, (index + 1) * expectedSize),
          total, size: expectedSize, current: index + 1, pages,
        } }));
      }
    }
  }
  const submissionPages = await readPages(page => request("/api/contest-submissions?" + new URLSearchParams({
    contestID: String(cid), beforeContestSubmit: "false", containsEnd: "true", onlyMine: "false",
    currentPage: String(page), limit: "100",
  })), ["submitId", "uid", "username", "pid", "displayPid", "title", "displayId", "submitTime", "status", "cid", "cpid"]);
  const rankPages = await readPages(page => request("/api/get-contest-rank", {
    cid, currentPage: page, limit: 500, removeStar: true, forceRefresh: false,
    concernedList: [], keyword: null, containsEnd: true,
  }), ["rank", "uid", "username", "totalTime", "total", "ac", "submissionInfo"], { allowSingleDuplicate: true });
  const after = await request(`/api/get-contest-info?cid=${cid}`);
  for (const key of ["id", "type", "startTime", "endTime", "sealRank", "sealRankTime", "autoRealRank", "allowEndSubmit"]) {
    if (after.data[key] !== info[key]) throw new Error("导出期间比赛配置发生变化，请重新导出。");
  }
  checkRankVisibility(after.data);
  const infoFields = ["id", "title", "author", "type", "status", "startTime", "endTime", "duration", "now", "count", "gid", "rated",
    "sealRank", "sealRankTime", "autoRealRank", "allowEndSubmit"];
  const selectedInfo = {};
  for (const key of infoFields) if (Object.hasOwn(after.data, key)) selectedInfo[key] = after.data[key];
  const payload = {
    schema_version: 1, bundle_type: "hoj-contest-rating-data", source_origin: location.origin,
    captured_at: new Date().toISOString(), contest_id: cid, official_cutoff: officialCutoff,
    contest_info: { status: 200, data: selectedInfo }, rank_pages: rankPages, submission_pages: submissionPages,
    scope: { only_mine: false, remove_star: true, contains_end: true, keyword: null },
  };
  const blob = new Blob([JSON.stringify(payload, null, 2)], { type: "application/json;charset=utf-8" });
  const objectUrl = URL.createObjectURL(blob), anchor = document.createElement("a");
  anchor.href = objectUrl; anchor.download = `hoj-rating-contest-${cid}.json`;
  document.body.appendChild(anchor); anchor.click(); anchor.remove();
  setTimeout(() => URL.revokeObjectURL(objectUrl), 30000);
  console.info(`导出完成：${anchor.download}。发送该 JSON 文件即可，无需逐页复制；导出不含登录令牌。`);
})().catch(error => { console.error("Rating 导出停止：" + error.message); });
