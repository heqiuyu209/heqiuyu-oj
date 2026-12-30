import api from '@/common/api';

const TTL_MS = 60 * 1000;
const uidCache = new Map();
const usernameCache = new Map();

function readFresh(cache, key) {
  const entry = cache.get(key);
  if (!entry) return undefined;
  if (Date.now() - entry.at > TTL_MS) {
    cache.delete(key);
    return undefined;
  }
  return entry.value;
}

export function setHonorCache(uid, username, badge) {
  const now = Date.now();
  if (uid) uidCache.set(uid, { at: now, value: badge || null });
  if (username) usernameCache.set(username, { at: now, value: badge || null });
}

export function invalidateHonorCache(uid, username) {
  if (uid) uidCache.delete(uid);
  if (username) usernameCache.delete(username);
}

export function clearHonorCache() {
  uidCache.clear();
  usernameCache.clear();
}

export async function fetchUserHonors({ uids = [], usernames = [] } = {}) {
  const missingUids = [];
  const missingUsernames = [];
  const byUid = {};
  const byUsername = {};

  const uniqUids = Array.from(new Set(uids.filter(Boolean)));
  const uniqUsernames = Array.from(new Set(usernames.filter(Boolean)));

  uniqUids.forEach((uid) => {
    const cached = readFresh(uidCache, uid);
    if (cached !== undefined) {
      if (cached) byUid[uid] = cached;
    } else {
      missingUids.push(uid);
    }
  });

  uniqUsernames.forEach((uname) => {
    const cached = readFresh(usernameCache, uname);
    if (cached !== undefined) {
      if (cached) byUsername[uname] = cached;
    } else {
      missingUsernames.push(uname);
    }
  });

  if (missingUids.length || missingUsernames.length) {
    try {
      const res = await api.batchGetUserHonors({
        uids: missingUids.slice(0, 200),
        usernames: missingUsernames.slice(0, 200),
      });
      const data = (res && res.data && res.data.data) || {};
      const respByUid = data.byUid || {};
      const respByUsername = data.byUsername || {};
      const now = Date.now();

      missingUids.forEach((uid) => {
        const val = respByUid[uid] || null;
        uidCache.set(uid, { at: now, value: val });
        if (val) {
          byUid[uid] = val;
          if (val.username) usernameCache.set(val.username, { at: now, value: val });
        }
      });
      missingUsernames.forEach((uname) => {
        const val = respByUsername[uname] || null;
        usernameCache.set(uname, { at: now, value: val });
        if (val) {
          byUsername[uname] = val;
          if (val.uid) uidCache.set(val.uid, { at: now, value: val });
        }
      });
    } catch (e) {
      // leave cache untouched on transient network error
    }
  }

  return { byUid, byUsername };
}
