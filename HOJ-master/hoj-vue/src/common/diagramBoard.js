import Vue from 'vue';

const state = Vue.observable({ destinations: [], notePreviews: null });
let previewOwner;
let database;

export function registerDiagramDestination(destination) {
  state.destinations = [...state.destinations, destination];
  return () => { state.destinations = state.destinations.filter(item => item !== destination); };
}

export function diagramDestination(key) {
  return state.destinations.find(destination => destination.key() === key && destination.available());
}

export function publishNoteDiagramPreview(owner, key, preview) {
  if (preview) {
    previewOwner = owner;
    const previous = state.notePreviews && state.notePreviews.key === key ? state.notePreviews.items : [];
    state.notePreviews = { key, items: [preview, ...previous.filter(item => item.runId !== preview.runId)].slice(0, 6) };
  } else if (previewOwner === owner) {
    previewOwner = null;
    state.notePreviews = null;
  }
}

export function noteDiagramPreviews(key) {
  return state.notePreviews && state.notePreviews.key === key
    ? state.notePreviews.items.filter(item => item.expiresAt > Date.now())
    : [];
}

export function withLearningWorkspaceWrite(key, write) {
  if (navigator.locks) return navigator.locks.request('hoj:' + key, write);
  if (!database) {
    database = new Promise((resolve, reject) => {
      const request = indexedDB.open('hoj-scratchpad-writes', 1);
      request.onupgradeneeded = () => request.result.createObjectStore('boards');
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error);
    }).catch(error => {
      database = null;
      throw error;
    });
  }
  return database.then(db => new Promise((resolve, reject) => {
    const transaction = db.transaction('boards', 'readwrite');
    const gate = transaction.objectStore('boards').get(key);
    let value;
    gate.onsuccess = () => {
      try {
        value = write();
      } catch (error) {
        reject(error);
        transaction.abort();
      }
    };
    transaction.oncomplete = () => resolve(value);
    transaction.onabort = () => reject(transaction.error || new Error('本地保存中断，请重试。'));
  }));
}
