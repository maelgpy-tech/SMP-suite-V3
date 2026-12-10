'use strict';
const { contextBridge, ipcRenderer } = require('electron');

// Seuls ces canaux existent côté page : rien d'autre n'est accessible.
const INVOKE = new Set([
  'state:get', 'settings:save', 'config:save', 'apikey:set', 'account:login', 'account:cancel', 'account:logout',
  'game:play', 'game:stop', 'java:detect', 'folder:open',
]);
const EVENTS = new Set(['log', 'progress', 'login-code', 'game-state']);

contextBridge.exposeInMainWorld('smp', {
  invoke: (channel, payload) => {
    if (!INVOKE.has(channel)) return Promise.reject(new Error('Canal refusé : ' + channel));
    return ipcRenderer.invoke(channel, payload);
  },
  on: (channel, cb) => {
    if (!EVENTS.has(channel)) return;
    ipcRenderer.on(channel, (_e, payload) => cb(payload));
  },
});
