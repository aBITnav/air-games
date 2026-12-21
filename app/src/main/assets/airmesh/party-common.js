/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function (global) {
  'use strict';

  function parseQuery() {
    var out = {};
    var qs = (global.location && global.location.search) ? global.location.search.slice(1) : '';
    if (!qs) return out;
    var parts = qs.split('&');
    for (var i = 0; i < parts.length; i++) {
      if (!parts[i]) continue;
      var eq = parts[i].indexOf('=');
      var k = eq >= 0 ? parts[i].slice(0, eq) : parts[i];
      var v = eq >= 0 ? parts[i].slice(eq + 1) : '';
      try {
        out[decodeURIComponent(k.replace(/\+/g, ' '))] = decodeURIComponent(v.replace(/\+/g, ' '));
      } catch (_e) {}
    }
    return out;
  }

  function escapeHtml(str) {
    return String(str == null ? '' : str)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function randomPeerId() {
    var chars = 'abcdefghijklmnopqrstuvwxyz0123456789';
    var s = 'pty-';
    for (var i = 0; i < 8; i++) s += chars.charAt(Math.floor(Math.random() * chars.length));
    return s;
  }

  function detectParentBridge() {
    try {
      if (global.AirMeshBridge) return global.AirMeshBridge;
      if (global.parent && global.parent !== global && global.parent.AirMeshBridge) {
        return global.parent.AirMeshBridge;
      }
    } catch (_e) {}
    return null;
  }

  var query = parseQuery();
  var isEmbeddedFrame = false;
  try { isEmbeddedFrame = Boolean(global.parent && global.parent !== global); } catch (_e) {}

  var ctx = {
    initialized: false,
    gameId: query.gameId || '',
    title: 'AirMesh Party',
    minPlayers: 2,
    maxPlayers: 10,
    nativeMode: query.native === '1' || Boolean(global.AirGamesNative),
    difficulty: Math.max(0, Math.min(3, parseInt(query.diff || '1', 10) || 1)),
    wsPort: parseInt(query.wsPort || '8081', 10) || 8081,
    requestedRoomId: query.roomId || '',
    peerId: randomPeerId(),
    playerName: (query.name || '').trim() || ('Flyer-' + Math.floor(100 + Math.random() * 900)),
    bridge: null,
    useStandaloneWs: false,
    ws: null,
    wsConnected: false,
    reconnectDelay: 1000,
    reconnectTimer: null,
    room: null,
    gameState: null,
    privateState: null,
    roomCreatedSent: false,
    difficultySyncedRoomId: null,
    unsubMsg: null,
    unsubRoom: null,
    stateListeners: new Set(),
    privateListeners: new Set(),
    chatListeners: new Set(),
    eventListeners: new Set(),
    roomListeners: new Set(),
    ui: null,
    toastTimer: null,
    audioCtx: null
  };

  function getAudioCtx() {
    if (ctx.audioCtx) return ctx.audioCtx;
    var AC = global.AudioContext || global.webkitAudioContext;
    if (!AC) return null;
    try { ctx.audioCtx = new AC(); } catch (_e) {}
    return ctx.audioCtx;
  }

  function playWebAudioFallback(name) {
    var ac = getAudioCtx();
    if (!ac) return;
    try {
      if (ac.state === 'suspended') ac.resume();
      var osc = ac.createOscillator();
      var gain = ac.createGain();
      var now = ac.currentTime;
      var f1 = 520, f2 = 360, dur = 0.08, type = 'sine';
      if (name === 'coin' || name === 'perfect') { f1 = 780; f2 = 1240; dur = 0.14; type = 'triangle'; }
      else if (name === 'win' || name === 'cheer') { f1 = 523; f2 = 1046; dur = 0.28; type = 'triangle'; }
      else if (name === 'explode' || name === 'boom' || name === 'hit') { f1 = 160; f2 = 48; dur = 0.22; type = 'sawtooth'; }
      osc.type = type;
      osc.frequency.setValueAtTime(f1, now);
      osc.frequency.exponentialRampToValueAtTime(Math.max(30, f2), now + dur);
      gain.gain.setValueAtTime(0.08, now);
      gain.gain.exponentialRampToValueAtTime(0.001, now + dur);
      osc.connect(gain);
      gain.connect(ac.destination);
      osc.start(now);
      osc.stop(now + dur);
    } catch (_e) {}
  }

  // ---------------------------------------------------------------------------
  // Built-in Standalone Topbar & Lobby UI
  // ---------------------------------------------------------------------------
  function ensureSharedUi() {
    if (ctx.ui) return ctx.ui;

    var shell = document.querySelector('.am-shell') || document.body;
    var topbar = document.getElementById('am-topbar');
    if (!topbar) {
      topbar = document.createElement('header');
      topbar.id = 'am-topbar';
      topbar.className = 'am-topbar' + (isEmbeddedFrame && !ctx.nativeMode && !ctx.useStandaloneWs ? ' hidden' : '');
      topbar.innerHTML = [
        '<div class="am-topbar-left">',
        '  <span id="am-top-title" class="am-topbar-title">' + escapeHtml(ctx.title) + '</span>',
        '  <span id="am-top-room-badge" class="am-chip am-chip-blue">Connecting…</span>',
        '</div>',
        '<div class="am-topbar-right">',
        '  <button id="am-top-bots-btn" class="am-btn am-btn-ghost am-btn-sm hidden" type="button">+ Bots</button>',
        '  <button id="am-top-restart-btn" class="am-btn am-btn-warn am-btn-sm hidden" type="button">New Round</button>',
        '  <button id="am-top-exit-btn" class="am-btn am-btn-danger am-btn-sm" type="button">Exit</button>',
        '</div>'
      ].join('');
      if (shell.firstChild) shell.insertBefore(topbar, shell.firstChild);
      else shell.appendChild(topbar);
    }

    var lobby = document.getElementById('am-lobby-overlay');
    if (!lobby) {
      lobby = document.createElement('div');
      lobby.id = 'am-lobby-overlay';
      lobby.className = 'am-lobby-overlay hidden';
      lobby.innerHTML = [
        '<div class="am-lobby-card">',
        '  <div class="am-lobby-head">',
        '    <div>',
        '      <h2 id="am-lobby-title" class="am-lobby-title">' + escapeHtml(ctx.title) + '</h2>',
        '      <div id="am-lobby-sub" class="am-lobby-sub">AirMesh Party Room</div>',
        '    </div>',
        '    <span id="am-lobby-room-pill" class="am-chip am-chip-mint">Room</span>',
        '  </div>',
        '  <div class="am-row-between">',
        '    <span id="am-lobby-count" class="am-chip am-chip-blue">0 Players</span>',
        '    <span id="am-lobby-conn" class="am-chip am-chip-muted">Mesh</span>',
        '  </div>',
        '  <ul id="am-lobby-players" class="am-player-chips"></ul>',
        '  <div id="am-lobby-hint" class="am-lobby-sub">Waiting in lobby. Friends on your Wi-Fi/Hotspot can join in Safari/Chrome, or start right away with AI bots!</div>',
        '  <div class="am-lobby-actions">',
        '    <button id="am-lobby-bots-btn" class="am-btn am-btn-ghost" type="button">Add AI Bots</button>',
        '    <button id="am-lobby-start-btn" class="am-btn am-btn-mint" type="button">Fill Bots &amp; Start</button>',
        '    <button id="am-lobby-exit-btn" class="am-btn am-btn-danger" type="button">Exit</button>',
        '  </div>',
        '</div>'
      ].join('');
      document.body.appendChild(lobby);
    }

    var toast = document.getElementById('am-toast');
    if (!toast) {
      toast = document.createElement('div');
      toast.id = 'am-toast';
      toast.className = 'am-toast hidden';
      document.body.appendChild(toast);
    }

    var refs = {
      topbar: topbar,
      topTitle: topbar.querySelector('#am-top-title'),
      topBadge: topbar.querySelector('#am-top-room-badge'),
      topBotsBtn: topbar.querySelector('#am-top-bots-btn'),
      topRestartBtn: topbar.querySelector('#am-top-restart-btn'),
      topExitBtn: topbar.querySelector('#am-top-exit-btn'),
      lobby: lobby,
      lobbyTitle: lobby.querySelector('#am-lobby-title'),
      lobbySub: lobby.querySelector('#am-lobby-sub'),
      lobbyRoomPill: lobby.querySelector('#am-lobby-room-pill'),
      lobbyCount: lobby.querySelector('#am-lobby-count'),
      lobbyConn: lobby.querySelector('#am-lobby-conn'),
      lobbyPlayers: lobby.querySelector('#am-lobby-players'),
      lobbyStartBtn: lobby.querySelector('#am-lobby-start-btn'),
      lobbyBotsBtn: lobby.querySelector('#am-lobby-bots-btn'),
      lobbyExitBtn: lobby.querySelector('#am-lobby-exit-btn'),
      toast: toast
    };

    refs.topExitBtn.addEventListener('click', function () { AirMeshParty.exitGame(); });
    refs.lobbyExitBtn.addEventListener('click', function () { AirMeshParty.exitGame(); });
    refs.topBotsBtn.addEventListener('click', function () { AirMeshParty.addBots(); });
    refs.lobbyBotsBtn.addEventListener('click', function () { AirMeshParty.addBots(); });
    refs.topRestartBtn.addEventListener('click', function () { AirMeshParty.restartGame(); });
    refs.lobbyStartBtn.addEventListener('click', function () {
      AirMeshParty.startRoom();
    });

    ctx.ui = refs;
    return refs;
  }

  function renderSharedUi() {
    var ui = ensureSharedUi();
    var room = ctx.room;
    var st = ctx.gameState;
    var players = (st && Array.isArray(st.players)) ? st.players : (room && Array.isArray(room.players) ? room.players : []);
    var amHost = AirMeshParty.isHost();

    // Show topbar in native/standalone mode (hidden inside portal.js iframe which already has its own bar)
    var showTopbar = ctx.nativeMode || !isEmbeddedFrame || ctx.useStandaloneWs;
    ui.topbar.classList.toggle('hidden', !showTopbar);
    ui.topTitle.textContent = ctx.title;

    if (room) {
      var rid = room.roomId || room.id || '';
      ui.topBadge.textContent = '#' + rid + ' · ' + players.length + 'P';
      ui.lobbyRoomPill.textContent = 'Room #' + rid;
      ui.lobbySub.textContent = room.title || (ctx.title + ' Room');
    } else {
      ui.topBadge.textContent = ctx.wsConnected ? 'Mesh Online' : 'Connecting…';
      ui.lobbyRoomPill.textContent = 'Joining…';
    }

    ui.lobbyConn.textContent = (ctx.wsConnected || (ctx.bridge && ctx.bridge.isConnected())) ? 'Connected' : 'Connecting…';
    ui.lobbyCount.textContent = players.length + '/' + ctx.maxPlayers + ' Players';

    var inWaiting = (!st || st.phase === 'waiting') && (!room || room.status !== 'playing');
    var showLobbyOverlay = (ctx.nativeMode || ctx.useStandaloneWs || !isEmbeddedFrame) && inWaiting && !ctx.hideLobbyOverlay;
    ui.lobby.classList.toggle('hidden', !showLobbyOverlay);

    ui.topBotsBtn.classList.toggle('hidden', !(amHost && inWaiting));
    ui.topRestartBtn.classList.toggle('hidden', !(st && st.phase === 'gameover' && (amHost || ctx.nativeMode)));
    ui.lobbyBotsBtn.classList.toggle('hidden', !amHost);
    ui.lobbyStartBtn.disabled = !amHost;
    ui.lobbyStartBtn.textContent = players.length < ctx.minPlayers ? 'Fill Bots & Start' : 'Start Game';

    if (showLobbyOverlay) {
      var html = '';
      for (var i = 0; i < players.length; i++) {
        var p = players[i];
        var pid = p.id || p.peerId;
        var cls = 'am-player-chip' + (p.isBot ? ' is-bot' : '');
        var tag = p.isHost ? ' ★' : (p.isBot ? ' 🤖' : (pid === ctx.peerId ? ' (You)' : ''));
        html += '<li class="' + cls + '">' + escapeHtml(p.name || pid) + escapeHtml(tag) + '</li>';
      }
      ui.lobbyPlayers.innerHTML = html || '<li class="am-player-chip">Waiting for players…</li>';
    }
  }

  // ---------------------------------------------------------------------------
  // Incoming Message Dispatch
  // ---------------------------------------------------------------------------
  function handleRoomUpdate(room) {
    if (!room) return;
    ctx.room = room;
    var b = ctx.bridge || detectParentBridge();
    if (b) {
      ctx.bridge = b;
      if (typeof b.getPeerId === 'function') {
        var bPid = b.getPeerId();
        if (bPid) ctx.peerId = bPid;
      }
    }
    var players = Array.isArray(room.players) ? room.players : [];
    for (var i = 0; i < players.length; i++) {
      var pid = players[i].peerId || players[i].id;
      if (pid === ctx.peerId && players[i].name) {
        ctx.playerName = players[i].name;
      }
    }
    var rid = room.roomId || room.id || '';
    if (rid && AirMeshParty.isHost() && ctx.difficulty !== 1 && ctx.difficultySyncedRoomId !== rid && (!ctx.gameState || ctx.gameState.phase === 'waiting')) {
      ctx.difficultySyncedRoomId = rid;
      AirMeshParty.sendAction('set_difficulty', { difficulty: ctx.difficulty });
    }
    renderSharedUi();
    ctx.roomListeners.forEach(function (cb) { try { cb(room); } catch (_e) {} });
  }

  function handleGameMsg(msg) {
    var payload = msg && msg.payload ? msg.payload : msg;
    if (!payload || typeof payload !== 'object') return;
    var kind = payload.kind;

    if (kind === 'state') {
      ctx.gameState = payload;
      renderSharedUi();
      ctx.stateListeners.forEach(function (cb) { try { cb(payload, ctx.room); } catch (_e) {} });
    } else if (kind === 'private') {
      ctx.privateState = payload;
      ctx.privateListeners.forEach(function (cb) { try { cb(payload); } catch (_e) {} });
    } else if (kind === 'chat') {
      var entry = payload.message || payload;
      ctx.chatListeners.forEach(function (cb) { try { cb(entry); } catch (_e) {} });
      ctx.eventListeners.forEach(function (cb) { try { cb(payload, msg); } catch (_e) {} });
    } else if (kind === 'toast') {
      AirMeshParty.showToast(payload.message || '');
      ctx.eventListeners.forEach(function (cb) { try { cb(payload, msg); } catch (_e) {} });
    } else if (kind === 'sfx') {
      AirMeshParty.playSfx(payload.name || 'tap');
      ctx.eventListeners.forEach(function (cb) { try { cb(payload, msg); } catch (_e) {} });
    } else {
      ctx.eventListeners.forEach(function (cb) { try { cb(payload, msg); } catch (_e) {} });
    }
  }

  // ---------------------------------------------------------------------------
  // Standalone WebSocket Client (:8081)
  // ---------------------------------------------------------------------------
  function wsSend(obj) {
    if (ctx.ws && ctx.ws.readyState === 1) {
      try {
        ctx.ws.send(JSON.stringify(obj));
        return true;
      } catch (_e) {}
    }
    return false;
  }

  function connectStandaloneWs() {
    if (ctx.ws && (ctx.ws.readyState === 0 || ctx.ws.readyState === 1)) return;
    var host = (global.location && global.location.hostname) ? global.location.hostname : '127.0.0.1';
    var url = 'ws://' + host + ':' + ctx.wsPort;
    var ws;
    try {
      ws = new WebSocket(url);
    } catch (_e) {
      scheduleWsReconnect();
      return;
    }
    ctx.ws = ws;

    ws.onopen = function () {
      ctx.wsConnected = true;
      ctx.reconnectDelay = 1000;
      wsSend({
        type: 'hello',
        peerId: ctx.peerId,
        name: ctx.playerName,
        isNative: ctx.nativeMode,
        webrtcCapable: false
      });
      renderSharedUi();
    };

    ws.onmessage = function (ev) {
      var msg;
      try { msg = JSON.parse(ev.data); } catch (_e) { return; }
      if (!msg || !msg.type) return;
      switch (msg.type) {
        case 'welcome':
          if (msg.peerId) ctx.peerId = msg.peerId;
          if (!ctx.room) {
            if (ctx.requestedRoomId) {
              wsSend({ type: 'room_join', roomId: ctx.requestedRoomId, name: ctx.playerName });
            } else if (!ctx.roomCreatedSent && ctx.gameId) {
              ctx.roomCreatedSent = true;
              wsSend({
                type: 'room_create',
                gameId: ctx.gameId,
                title: ctx.playerName + "'s " + ctx.title,
                maxPlayers: ctx.maxPlayers
              });
            }
          } else if (ctx.room.roomId) {
            wsSend({ type: 'room_join', roomId: ctx.room.roomId, name: ctx.playerName });
          }
          break;

        case 'room_state':
          if (msg.room) {
            var prevStatus = ctx.room ? ctx.room.status : null;
            handleRoomUpdate(msg.room);
            if (msg.room.status === 'playing' && (!ctx.gameState || prevStatus !== 'playing')) {
              AirMeshParty.sync();
            }
          }
          break;

        case 'game_msg':
          handleGameMsg(msg);
          break;

        case 'error':
          AirMeshParty.showToast(msg.message || msg.code || 'Connection error');
          break;
      }
    };

    ws.onclose = function () {
      ctx.wsConnected = false;
      renderSharedUi();
      scheduleWsReconnect();
    };

    ws.onerror = function () {
      ctx.wsConnected = false;
    };
  }

  function scheduleWsReconnect() {
    if (ctx.reconnectTimer) return;
    var delay = ctx.reconnectDelay;
    ctx.reconnectDelay = Math.min(6000, Math.round(ctx.reconnectDelay * 1.5));
    ctx.reconnectTimer = setTimeout(function () {
      ctx.reconnectTimer = null;
      connectStandaloneWs();
    }, delay);
  }

  // ---------------------------------------------------------------------------
  // Embedded Bridge Attachment (inside portal.js #game-frame)
  // ---------------------------------------------------------------------------
  function attachEmbeddedBridge() {
    var b = detectParentBridge();
    ctx.bridge = b;
    if (b) {
      ctx.peerId = b.getPeerId();
      var pl = b.getPlayer();
      if (pl && pl.name) ctx.playerName = pl.name;
      var activeRoom = b.getRoom();
      if (activeRoom) {
        ctx.useStandaloneWs = false;
        handleRoomUpdate(activeRoom);
        ctx.unsubMsg = b.onMessage(handleGameMsg);
        ctx.unsubRoom = b.onRoomState(handleRoomUpdate);
        if (activeRoom.status === 'playing') {
          AirMeshParty.sync();
        }
        return true;
      }
      // Launched solo directly from portal card with no active room -> spin up a standalone WS room!
      ctx.useStandaloneWs = true;
      connectStandaloneWs();
      return true;
    }

    // Fallback to postMessage bridge if parent AirMeshBridge isn't directly reachable
    global.addEventListener('message', function (ev) {
      var d = ev.data;
      if (!d || !d.airmeshBridge) return;
      var parentB = detectParentBridge();
      if (parentB && typeof parentB.getPeerId === 'function') {
        var pid = parentB.getPeerId();
        if (pid) ctx.peerId = pid;
      }
      if (d.event === 'room_state' && d.data) {
        handleRoomUpdate(d.data);
      } else if (d.event === 'game_msg' && d.data) {
        handleGameMsg(d.data);
      }
    });
    return false;
  }

  // ---------------------------------------------------------------------------
  // Public API: window.AirMeshParty
  // ---------------------------------------------------------------------------
  var AirMeshParty = {
    init: function (opts) {
      opts = opts || {};
      if (opts.gameId) ctx.gameId = opts.gameId;
      if (opts.title) ctx.title = opts.title;
      if (opts.minPlayers) ctx.minPlayers = opts.minPlayers;
      if (opts.maxPlayers) ctx.maxPlayers = opts.maxPlayers;
      ctx.hideLobbyOverlay = Boolean(opts.hideLobbyOverlay);

      ensureSharedUi();

      if (!ctx.initialized) {
        ctx.initialized = true;
        if (isEmbeddedFrame && !ctx.nativeMode) {
          attachEmbeddedBridge();
        } else {
          ctx.useStandaloneWs = true;
          connectStandaloneWs();
        }
        global.addEventListener('pagehide', function () {
          if (typeof ctx.unsubMsg === 'function') ctx.unsubMsg();
          if (typeof ctx.unsubRoom === 'function') ctx.unsubRoom();
        });
      }
      renderSharedUi();
      return this;
    },

    getGameId: function () { return ctx.gameId; },
    getPeerId: function () { return ctx.peerId; },
    getDifficulty: function () { return ctx.difficulty; },
    isNative: function () { return ctx.nativeMode; },
    getRoom: function () { return ctx.room; },
    getState: function () { return ctx.gameState; },
    getPrivate: function () { return ctx.privateState; },

    getPlayer: function () {
      return {
        peerId: ctx.peerId,
        id: ctx.peerId,
        name: ctx.playerName,
        isHost: this.isHost(),
        isNative: ctx.nativeMode
      };
    },

    isHost: function () {
      if (ctx.room && ctx.room.hostPeerId) {
        return ctx.room.hostPeerId === ctx.peerId;
      }
      return Boolean(ctx.nativeMode);
    },

    sendAction: function (action, data) {
      var payload = {};
      if (data && typeof data === 'object') {
        var keys = Object.keys(data);
        for (var i = 0; i < keys.length; i++) payload[keys[i]] = data[keys[i]];
      }
      payload.action = action;

      if (!ctx.useStandaloneWs && ctx.bridge && ctx.room) {
        return ctx.bridge.sendGameMsg(payload);
      }
      if (ctx.useStandaloneWs) {
        var rid = ctx.room && (ctx.room.roomId || ctx.room.id);
        if (!rid) return false;
        return wsSend({ type: 'game_msg', roomId: rid, payload: payload });
      }
      if (isEmbeddedFrame && global.parent) {
        global.parent.postMessage({ airmeshBridgeRequest: true, action: 'sendGameMsg', payload: payload }, global.location.origin);
        return true;
      }
      return false;
    },

    startRoom: function () {
      if (!ctx.room) return false;
      var rid = ctx.room.roomId || ctx.room.id;
      if (ctx.useStandaloneWs) {
        return wsSend({ type: 'room_start', roomId: rid });
      }
      return this.sendAction('add_bots', { start: true });
    },

    addBots: function (count) {
      return this.sendAction('add_bots', count ? { count: count } : {});
    },

    restartGame: function () {
      return this.sendAction('restart');
    },

    sync: function () {
      return this.sendAction('sync');
    },

    onState: function (cb) {
      if (typeof cb === 'function') {
        ctx.stateListeners.add(cb);
        if (ctx.gameState) cb(ctx.gameState, ctx.room);
      }
      return function () { ctx.stateListeners.delete(cb); };
    },

    onPrivate: function (cb) {
      if (typeof cb === 'function') {
        ctx.privateListeners.add(cb);
        if (ctx.privateState) cb(ctx.privateState);
      }
      return function () { ctx.privateListeners.delete(cb); };
    },

    onChat: function (cb) {
      if (typeof cb === 'function') ctx.chatListeners.add(cb);
      return function () { ctx.chatListeners.delete(cb); };
    },

    onEvent: function (cb) {
      if (typeof cb === 'function') ctx.eventListeners.add(cb);
      return function () { ctx.eventListeners.delete(cb); };
    },

    onRoom: function (cb) {
      if (typeof cb === 'function') {
        ctx.roomListeners.add(cb);
        if (ctx.room) cb(ctx.room);
      }
      return function () { ctx.roomListeners.delete(cb); };
    },

    playSfx: function (name) {
      if (global.AirGamesNative && typeof global.AirGamesNative.playSfx === 'function') {
        try { global.AirGamesNative.playSfx(String(name || 'tap')); return; } catch (_e) {}
      }
      if (ctx.bridge && typeof ctx.bridge.playSfx === 'function') {
        try { ctx.bridge.playSfx(name); } catch (_e) {}
      }
      if (!ctx.nativeMode) {
        playWebAudioFallback(String(name || 'tap'));
      }
    },

    haptic: function (heavy) {
      if (global.AirGamesNative && typeof global.AirGamesNative.haptic === 'function') {
        try { global.AirGamesNative.haptic(Boolean(heavy)); return; } catch (_e) {}
      }
      if (ctx.bridge && typeof ctx.bridge.haptic === 'function') {
        try { ctx.bridge.haptic(Boolean(heavy)); } catch (_e) {}
      }
      if (global.navigator && typeof global.navigator.vibrate === 'function') {
        try { global.navigator.vibrate(heavy ? 35 : 14); } catch (_e) {}
      }
    },

    recordResult: function (score, won) {
      var s = Math.max(0, Math.round(Number(score) || 0));
      var w = Boolean(won);
      if (global.AirGamesNative && typeof global.AirGamesNative.recordResult === 'function') {
        try { global.AirGamesNative.recordResult(s, w); return; } catch (_e) {}
      }
      if (ctx.bridge && typeof ctx.bridge.recordResult === 'function') {
        try { ctx.bridge.recordResult(s, w); } catch (_e) {}
      }
    },

    exitGame: function () {
      if (ctx.useStandaloneWs && ctx.room) {
        var rid = ctx.room.roomId || ctx.room.id;
        wsSend({ type: 'room_leave', roomId: rid });
      }
      if (global.AirGamesNative && typeof global.AirGamesNative.exitGame === 'function') {
        try { global.AirGamesNative.exitGame(); return; } catch (_e) {}
      }
      if (ctx.bridge && typeof ctx.bridge.exitGame === 'function') {
        try { ctx.bridge.exitGame(); return; } catch (_e) {}
      }
      if (isEmbeddedFrame && global.parent) {
        global.parent.postMessage({ airmeshBridgeRequest: true, action: 'exitGame' }, global.location.origin);
        return;
      }
      if (global.history && global.history.length > 1) {
        global.history.back();
      } else {
        global.location.href = '/';
      }
    },

    showToast: function (msg) {
      var ui = ensureSharedUi();
      if (!msg) return;
      ui.toast.textContent = String(msg);
      ui.toast.classList.remove('hidden');
      if (ctx.toastTimer) clearTimeout(ctx.toastTimer);
      ctx.toastTimer = setTimeout(function () {
        ui.toast.classList.add('hidden');
      }, 2800);
    },

    escapeHtml: escapeHtml
  };

  global.AirMeshParty = AirMeshParty;
})(window);
