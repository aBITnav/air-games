/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function (global) {
  'use strict';

  var STORAGE_NICKNAME = 'airmesh_nickname';
  var STORAGE_PEER_ID = 'airmesh_peer_id';

  function loadStorage(key, fallback) {
    try {
      var v = global.localStorage && global.localStorage.getItem(key);
      return v || fallback;
    } catch (_e) {
      return fallback;
    }
  }

  function saveStorage(key, val) {
    try {
      if (global.localStorage) global.localStorage.setItem(key, val);
    } catch (_e) {}
  }

  function randomId(prefix) {
    var chars = 'abcdefghijklmnopqrstuvwxyz0123456789';
    var s = prefix || 'web-';
    for (var i = 0; i < 8; i++) {
      s += chars.charAt(Math.floor(Math.random() * chars.length));
    }
    return s;
  }

  function defaultNickname() {
    var n = Math.floor(100 + Math.random() * 900);
    return 'Flyer-' + n;
  }

  function escapeHtml(str) {
    return String(str == null ? '' : str)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  // ---------------------------------------------------------------------------
  // Portal State
  // ---------------------------------------------------------------------------
  var state = {
    peerId: loadStorage(STORAGE_PEER_ID, ''),
    nickname: loadStorage(STORAGE_NICKNAME, ''),
    wsPort: 8081,
    httpOrigin: global.location ? global.location.origin : 'http://127.0.0.1:8080',
    hostInfo: null,
    games: [],
    rooms: [],
    activeRoom: null,
    activeGameId: null,
    ws: null,
    wsConnected: false,
    reconnectDelay: 1000,
    reconnectTimer: null,
    msgHandlers: new Set(),
    roomHandlers: new Set()
  };

  if (!state.peerId) {
    state.peerId = randomId('web-');
    saveStorage(STORAGE_PEER_ID, state.peerId);
  }
  if (!state.nickname) {
    state.nickname = defaultNickname();
    saveStorage(STORAGE_NICKNAME, state.nickname);
  }

  // ---------------------------------------------------------------------------
  // DOM References
  // ---------------------------------------------------------------------------
  var el = {};
  function bindDom() {
    el.hostMeta = document.getElementById('host-meta');
    el.wsStatus = document.getElementById('ws-status');
    el.wsStatusText = document.getElementById('ws-status-text');
    el.nicknameInput = document.getElementById('nickname-input');
    el.saveNicknameBtn = document.getElementById('save-nickname-btn');
    el.peerIdLabel = document.getElementById('peer-id-label');
    el.swarmStoragePill = document.getElementById('swarm-storage-pill');
    el.swarmSummary = document.getElementById('swarm-summary');
    el.swarmPeers = document.getElementById('swarm-peers');
    el.swarmSpeed = document.getElementById('swarm-speed');
    el.swarmRatio = document.getElementById('swarm-ratio');
    el.swarmProgressWrap = document.getElementById('swarm-progress-wrap');
    el.swarmProgressLabel = document.getElementById('swarm-progress-label');
    el.swarmProgressPct = document.getElementById('swarm-progress-pct');
    el.swarmProgressFill = document.getElementById('swarm-progress-fill');
    el.activeRoomCard = document.getElementById('active-room-card');
    el.activeRoomTitle = document.getElementById('active-room-title');
    el.activeRoomMeta = document.getElementById('active-room-meta');
    el.activeRoomPlayers = document.getElementById('active-room-players');
    el.leaveRoomBtn = document.getElementById('leave-room-btn');
    el.startRoomBtn = document.getElementById('start-room-btn');
    el.launchRoomBtn = document.getElementById('launch-room-btn');
    el.createRoomForm = document.getElementById('create-room-form');
    el.createGameSelect = document.getElementById('create-game-select');
    el.createTitleInput = document.getElementById('create-title-input');
    el.refreshRoomsBtn = document.getElementById('refresh-rooms-btn');
    el.roomsList = document.getElementById('rooms-list');
    el.gamesCountPill = document.getElementById('games-count-pill');
    el.gamesGrid = document.getElementById('games-grid');
    el.toastBar = document.getElementById('toast-bar');
    el.gameOverlay = document.getElementById('game-overlay');
    el.overlayGameTitle = document.getElementById('overlay-game-title');
    el.overlayRoomBadge = document.getElementById('overlay-room-badge');
    el.overlayExitBtn = document.getElementById('overlay-exit-btn');
    el.gameFrame = document.getElementById('game-frame');
  }

  var toastTimer = null;
  function showToast(msg) {
    if (!el.toastBar || !msg) return;
    el.toastBar.textContent = msg;
    el.toastBar.classList.remove('hidden');
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      el.toastBar.classList.add('hidden');
    }, 3000);
  }

  // ---------------------------------------------------------------------------
  // AirMeshBridge — Contract for M2 & M4 HTML5 Game Cartridges
  // ---------------------------------------------------------------------------
  var AirMeshBridge = {
    getPeerId: function () { return state.peerId; },
    getPlayer: function () {
      var room = state.activeRoom;
      var isHost = Boolean(room && room.hostPeerId === state.peerId);
      return { peerId: state.peerId, nickname: state.nickname, name: state.nickname, isHost: isHost };
    },
    getRoom: function () { return state.activeRoom; },
    getPlayers: function () {
      return (state.activeRoom && Array.isArray(state.activeRoom.players)) ? state.activeRoom.players : [];
    },
    isConnected: function () { return state.wsConnected; },
    sendGameMsg: function (payload, toPeerId) {
      var roomId = state.activeRoom && (state.activeRoom.roomId || state.activeRoom.id);
      if (!roomId) return false;
      var msg = {
        type: 'game_msg',
        roomId: roomId,
        payload: payload
      };
      if (toPeerId) msg.to = toPeerId;
      return wsSend(msg);
    },
    onMessage: function (cb) {
      if (typeof cb === 'function') state.msgHandlers.add(cb);
      return function () { state.msgHandlers.delete(cb); };
    },
    offMessage: function (cb) {
      state.msgHandlers.delete(cb);
    },
    onRoomState: function (cb) {
      if (typeof cb === 'function') {
        state.roomHandlers.add(cb);
        if (state.activeRoom) cb(state.activeRoom);
      }
      return function () { state.roomHandlers.delete(cb); };
    },
    playSfx: function (name) {
      if (global.AirGamesNative && typeof global.AirGamesNative.playSfx === 'function') {
        try { global.AirGamesNative.playSfx(String(name || 'tap')); } catch (_e) {}
      }
    },
    haptic: function (heavy) {
      if (global.AirGamesNative && typeof global.AirGamesNative.haptic === 'function') {
        try { global.AirGamesNative.haptic(Boolean(heavy)); } catch (_e) {}
      }
    },
    recordResult: function (score, won) {
      if (global.AirGamesNative && typeof global.AirGamesNative.recordResult === 'function') {
        try { global.AirGamesNative.recordResult(Number(score) || 0, Boolean(won)); } catch (_e) {}
      }
    },
    exitGame: function () {
      closeGameOverlay();
      if (global.AirGamesNative && typeof global.AirGamesNative.exitGame === 'function') {
        try { global.AirGamesNative.exitGame(); } catch (_e) {}
      }
    }
  };
  global.AirMeshBridge = AirMeshBridge;

  function relayToFrame(eventType, detail) {
    if (!el.gameFrame || !el.gameFrame.contentWindow) return;
    try {
      el.gameFrame.contentWindow.postMessage({
        airmeshBridge: true,
        event: eventType,
        data: detail
      }, global.location.origin);
    } catch (_e) {}
  }

  // Listen for postMessage bridge requests from sandboxed/child frames
  global.addEventListener('message', function (ev) {
    if (ev.origin !== global.location.origin) return;
    var d = ev.data;
    if (!d || !d.airmeshBridgeRequest) return;
    if (d.action === 'sendGameMsg') {
      AirMeshBridge.sendGameMsg(d.payload, d.to);
    } else if (d.action === 'exitGame') {
      AirMeshBridge.exitGame();
    } else if (d.action === 'playSfx') {
      AirMeshBridge.playSfx(d.name);
    } else if (d.action === 'haptic') {
      AirMeshBridge.haptic(d.heavy);
    } else if (d.action === 'recordResult') {
      AirMeshBridge.recordResult(d.score, d.won);
    }
  });

  // ---------------------------------------------------------------------------
  // WebSocket Client (:8081)
  // ---------------------------------------------------------------------------
  function wsSend(obj) {
    if (state.ws && state.ws.readyState === 1) {
      try {
        state.ws.send(JSON.stringify(obj));
        return true;
      } catch (_e) {
        return false;
      }
    }
    return false;
  }

  function setWsBadge(mode, text) {
    if (!el.wsStatus || !el.wsStatusText) return;
    el.wsStatus.className = 'conn-pill ' + mode;
    el.wsStatusText.textContent = text;
  }

  function connectWs() {
    if (state.ws && (state.ws.readyState === 0 || state.ws.readyState === 1)) return;
    var host = (global.location && global.location.hostname) ? global.location.hostname : '127.0.0.1';
    var url = 'ws://' + host + ':' + state.wsPort;
    setWsBadge('conn-connecting', 'Connecting');

    var ws;
    try {
      ws = new WebSocket(url);
    } catch (_err) {
      scheduleReconnect();
      return;
    }
    state.ws = ws;

    ws.onopen = function () {
      state.wsConnected = true;
      state.reconnectDelay = 1000;
      setWsBadge('conn-online', 'Mesh Online');
      if (global.AirMeshSwarm) {
        global.AirMeshSwarm.setTransport(wsSend, state.peerId);
      }
      wsSend({
        type: 'hello',
        peerId: state.peerId,
        name: state.nickname,
        isNative: Boolean(global.AirGamesNative),
        webrtcCapable: typeof RTCPeerConnection !== 'undefined'
      });
      wsSend({ type: 'room_list' });
    };

    ws.onmessage = function (ev) {
      var msg;
      try { msg = JSON.parse(ev.data); } catch (_e) { return; }
      if (!msg || !msg.type) return;
      handleWsMessage(msg);
    };

    ws.onclose = function () {
      state.wsConnected = false;
      setWsBadge('conn-offline', 'Reconnecting');
      scheduleReconnect();
    };

    ws.onerror = function () {
      state.wsConnected = false;
    };
  }

  function scheduleReconnect() {
    if (state.reconnectTimer) return;
    var delay = state.reconnectDelay;
    state.reconnectDelay = Math.min(8000, Math.round(state.reconnectDelay * 1.5));
    state.reconnectTimer = setTimeout(function () {
      state.reconnectTimer = null;
      connectWs();
    }, delay);
  }

  function handleWsMessage(msg) {
    switch (msg.type) {
      case 'welcome':
        if (msg.peerId) {
          state.peerId = msg.peerId;
          saveStorage(STORAGE_PEER_ID, state.peerId);
          if (el.peerIdLabel) el.peerIdLabel.textContent = 'Peer ID: ' + state.peerId;
          if (global.AirMeshSwarm) {
            global.AirMeshSwarm.setTransport(wsSend, state.peerId);
            global.AirMeshSwarm.setIdentity(state.peerId, state.httpOrigin);
          }
        }
        break;

      case 'rooms':
        state.rooms = Array.isArray(msg.rooms) ? msg.rooms : [];
        syncActiveRoomFromList();
        renderRooms();
        renderActiveRoom();
        break;

      case 'room_state':
        if (msg.room) {
          var roomId = msg.room.roomId || msg.room.id;
          var inRoom = Array.isArray(msg.room.players) && msg.room.players.some(function (p) {
            return (p.peerId || p.id) === state.peerId;
          });
          if (inRoom) {
            var prevStatus = state.activeRoom ? state.activeRoom.status : null;
            state.activeRoom = msg.room;
            if (msg.room.status === 'playing' && prevStatus !== 'playing' && msg.room.gameId && msg.room.gameId !== 'lobby') {
              launchCartridge(msg.room.gameId);
            }
          } else if (state.activeRoom && (state.activeRoom.roomId || state.activeRoom.id) === roomId) {
            state.activeRoom = null;
          }
          renderActiveRoom();
          state.roomHandlers.forEach(function (cb) { try { cb(state.activeRoom); } catch (_e) {} });
          relayToFrame('room_state', state.activeRoom);
        }
        break;

      case 'game_msg':
        state.msgHandlers.forEach(function (cb) { try { cb(msg); } catch (_e) {} });
        relayToFrame('game_msg', msg);
        break;

      case 'rtc_signal':
        if (global.AirMeshSwarm) global.AirMeshSwarm.handleSignal(msg);
        break;

      case 'swarm_have':
        if (global.AirMeshSwarm) global.AirMeshSwarm.handleSwarmHave(msg);
        break;

      case 'swarm_stats':
        if (global.AirMeshSwarm) global.AirMeshSwarm.handleSwarmStats(msg);
        break;

      case 'error':
        showToast(msg.message || msg.code || 'AirMesh error');
        break;
    }
  }

  function syncActiveRoomFromList() {
    if (!state.activeRoom) {
      // Also auto-detect if we are already listed in any room
      for (var i = 0; i < state.rooms.length; i++) {
        var r = state.rooms[i];
        if (Array.isArray(r.players) && r.players.some(function (p) { return (p.peerId || p.id) === state.peerId; })) {
          state.activeRoom = r;
          break;
        }
      }
      return;
    }
    var curId = state.activeRoom.roomId || state.activeRoom.id;
    var found = null;
    for (var j = 0; j < state.rooms.length; j++) {
      var room = state.rooms[j];
      if ((room.roomId || room.id) === curId) {
        found = room;
        break;
      }
    }
    if (!found) {
      state.activeRoom = null;
      return;
    }
    var stillMember = Array.isArray(found.players) && found.players.some(function (p) {
      return (p.peerId || p.id) === state.peerId;
    });
    state.activeRoom = stillMember ? found : null;
  }

  // ---------------------------------------------------------------------------
  // HTTP API Polling (/api/info, /api/games, /api/rooms)
  // ---------------------------------------------------------------------------
  function fetchJson(path) {
    return fetch(path, { cache: 'no-store' }).then(function (resp) {
      if (!resp.ok) throw new Error('http_' + resp.status);
      return resp.json();
    });
  }

  function refreshInfo() {
    return fetchJson('/api/info').then(function (info) {
      state.hostInfo = info;
      if (info.wsPort) state.wsPort = info.wsPort;
      if (el.hostMeta) {
        var ipText = Array.isArray(info.ips) && info.ips.length ? info.ips[0] : global.location.hostname;
        var modeText = info.relayOnly ? 'Relay Mode' : 'Host Active';
        el.hostMeta.textContent = (info.hostName || 'AirMesh Host') + ' · ' + ipText + ' · ' + modeText;
      }
      if (global.AirMeshSwarm && typeof info.connectedPeers === 'number') {
        global.AirMeshSwarm.setExternalPeerCount(Math.max(0, info.connectedPeers - 1));
      }
      connectWs();
    }).catch(function () {
      if (el.hostMeta) el.hostMeta.textContent = global.location.host + ' · Offline LAN';
      connectWs();
    });
  }

  function refreshGames() {
    return fetchJson('/api/games').then(function (data) {
      var list = Array.isArray(data) ? data : (data && Array.isArray(data.games) ? data.games : []);
      state.games = list;
      renderGames();
      renderGameSelect();
    }).catch(function () {
      renderGames();
    });
  }

  function refreshRooms() {
    if (wsSend({ type: 'room_list' })) return Promise.resolve();
    return fetchJson('/api/rooms').then(function (data) {
      state.rooms = Array.isArray(data) ? data : (data && Array.isArray(data.rooms) ? data.rooms : []);
      syncActiveRoomFromList();
      renderRooms();
      renderActiveRoom();
    }).catch(function () {});
  }

  // ---------------------------------------------------------------------------
  // Rendering
  // ---------------------------------------------------------------------------
  function renderSwarmStats(stats) {
    if (!el.swarmSummary) return;
    var peers = stats.peers || 0;
    var speed = Number(stats.speedMBps || 0).toFixed(1);
    var ratio = Math.round(stats.p2pRatio || 0);
    el.swarmSummary.textContent = 'Peers: ' + peers + ' · Swarm Speed: ' + speed + ' MB/s · P2P Ratio: ' + ratio + '%';
    if (el.swarmPeers) el.swarmPeers.textContent = String(peers);
    if (el.swarmSpeed) el.swarmSpeed.textContent = speed + ' MB/s';
    if (el.swarmRatio) el.swarmRatio.textContent = ratio + '%';
    if (el.swarmStoragePill) {
      el.swarmStoragePill.textContent = stats.storageMode === 'memory' ? 'Memory Cache' : 'IndexedDB';
    }
  }

  function renderGameSelect() {
    if (!el.createGameSelect) return;
    var cur = el.createGameSelect.value;
    var html = '';
    if (state.games.length === 0) {
      html = '<option value="lobby">Party Lobby</option>';
    } else {
      for (var i = 0; i < state.games.length; i++) {
        var g = state.games[i];
        html += '<option value="' + escapeHtml(g.id) + '">' + escapeHtml(g.name || g.id) + '</option>';
      }
      html += '<option value="lobby">Party Lobby</option>';
    }
    el.createGameSelect.innerHTML = html;
    if (cur) {
      for (var j = 0; j < el.createGameSelect.options.length; j++) {
        if (el.createGameSelect.options[j].value === cur) {
          el.createGameSelect.value = cur;
          break;
        }
      }
    }
  }

  function renderRooms() {
    if (!el.roomsList) return;
    if (!state.rooms.length) {
      el.roomsList.innerHTML = '<div class="empty-state">No active rooms yet — tap <strong>Create Room</strong> to start one!</div>';
      return;
    }

    var activeId = state.activeRoom ? (state.activeRoom.roomId || state.activeRoom.id) : null;
    var html = '';
    for (var i = 0; i < state.rooms.length; i++) {
      var r = state.rooms[i];
      var rid = r.roomId || r.id;
      var players = Array.isArray(r.players) ? r.players : [];
      var maxP = r.maxPlayers || 8;
      var isMine = activeId && activeId === rid;
      var statusLabel = r.status === 'playing' ? 'Playing' : 'Waiting';
      html += '<div class="room-item">';
      html += '  <div class="room-info">';
      html += '    <div class="room-title">' + escapeHtml(r.title || ('Room ' + rid)) + '</div>';
      html += '    <div class="room-meta">' + escapeHtml(findGameName(r.gameId)) + ' · ' + players.length + '/' + maxP + ' players · ' + statusLabel + '</div>';
      html += '  </div>';
      if (isMine) {
        html += '  <span class="chip chip-mint">Joined</span>';
      } else {
        html += '  <button class="btn btn-primary btn-sm join-room-btn" data-room-id="' + escapeHtml(rid) + '" type="button">Join Room</button>';
      }
      html += '</div>';
    }
    el.roomsList.innerHTML = html;

    var btns = el.roomsList.querySelectorAll('.join-room-btn');
    for (var b = 0; b < btns.length; b++) {
      btns[b].addEventListener('click', function () {
        var targetRoomId = this.getAttribute('data-room-id');
        joinRoom(targetRoomId);
      });
    }
  }

  function renderActiveRoom() {
    if (!el.activeRoomCard) return;
    var room = state.activeRoom;
    if (!room) {
      el.activeRoomCard.classList.add('hidden');
      return;
    }
    el.activeRoomCard.classList.remove('hidden');
    el.activeRoomTitle.textContent = room.title || ('Room ' + (room.roomId || room.id));
    var status = room.status || 'waiting';
    el.activeRoomMeta.textContent = 'Game: ' + findGameName(room.gameId) + ' · Status: ' + status;

    var players = Array.isArray(room.players) ? room.players : [];
    var pHtml = '';
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      var pid = p.peerId || p.id;
      var tag = p.isHost ? ' ★ Host' : (pid === state.peerId ? ' (You)' : '');
      pHtml += '<li class="player-chip">' + escapeHtml(p.name || pid) + escapeHtml(tag) + '</li>';
    }
    el.activeRoomPlayers.innerHTML = pHtml;

    var amHost = room.hostPeerId === state.peerId;
    var hasGame = Boolean(room.gameId && room.gameId !== 'lobby' && findGame(room.gameId));
    if (status === 'playing' && hasGame) {
      el.startRoomBtn.classList.add('hidden');
      el.launchRoomBtn.classList.remove('hidden');
    } else {
      el.launchRoomBtn.classList.add('hidden');
      el.startRoomBtn.classList.toggle('hidden', !amHost);
    }
  }

  function findGame(gameId) {
    for (var i = 0; i < state.games.length; i++) {
      if (state.games[i].id === gameId) return state.games[i];
    }
    return null;
  }

  function findGameName(gameId) {
    if (!gameId || gameId === 'lobby') return 'Party Lobby';
    var g = findGame(gameId);
    return g ? (g.name || g.id) : gameId;
  }

  function renderGames() {
    if (!el.gamesGrid) return;
    if (el.gamesCountPill) {
      el.gamesCountPill.textContent = state.games.length + ' Ready';
    }
    if (!state.games.length) {
      el.gamesGrid.innerHTML = [
        '<div class="empty-state ready-state">',
        '  <div class="ready-icon" aria-hidden="true">&#9992;</div>',
        '  <div class="ready-title">Ready for Party Cartridges</div>',
        '  <div class="ready-desc">',
        '    AirMesh P2P Swarm &amp; Room Relay are online. Party game cartridges installed on this host will appear here for 1-tap offline play.',
        '  </div>',
        '</div>'
      ].join('');
      return;
    }

    var html = '';
    for (var i = 0; i < state.games.length; i++) {
      var g = state.games[i];
      var kb = g.totalBytes ? Math.max(1, Math.round(g.totalBytes / 1024)) + ' KB' : 'Cartridge';
      var playersRange = (g.minPlayers || 1) + '–' + (g.maxPlayers || 8) + 'P';
      html += '<article class="game-card" data-game-id="' + escapeHtml(g.id) + '">';
      html += '  <div class="game-card-top">';
      html += '    <div class="game-badges">';
      html += '      <span class="chip chip-blue">' + escapeHtml(g.category || 'Party') + ' · ' + playersRange + '</span>';
      html += '      <span class="chip chip-muted">' + escapeHtml(kb) + '</span>';
      html += '    </div>';
      html += '    <div class="game-name">' + escapeHtml(g.name || g.id) + '</div>';
      html += '    <div class="game-tagline">' + escapeHtml(g.tagline || 'Zero-install P2P party cartridge') + '</div>';
      html += '  </div>';
      html += '  <div class="game-actions">';
      html += '    <button class="btn btn-mint play-game-btn" data-game-id="' + escapeHtml(g.id) + '" type="button">Play</button>';
      html += '    <button class="btn btn-ghost host-game-btn" data-game-id="' + escapeHtml(g.id) + '" type="button">Host Room</button>';
      html += '  </div>';
      html += '</article>';
    }
    el.gamesGrid.innerHTML = html;

    var playBtns = el.gamesGrid.querySelectorAll('.play-game-btn');
    for (var p = 0; p < playBtns.length; p++) {
      playBtns[p].addEventListener('click', function () {
        launchCartridge(this.getAttribute('data-game-id'));
      });
    }
    var hostBtns = el.gamesGrid.querySelectorAll('.host-game-btn');
    for (var h = 0; h < hostBtns.length; h++) {
      hostBtns[h].addEventListener('click', function () {
        var gid = this.getAttribute('data-game-id');
        createRoom(gid, findGameName(gid) + ' Room');
      });
    }
  }

  // ---------------------------------------------------------------------------
  // Actions: Room Lifecycle & Cartridge Launch
  // ---------------------------------------------------------------------------
  function createRoom(gameId, title) {
    var cleanTitle = (title || '').trim() || (state.nickname + "'s Room");
    if (wsSend({
      type: 'room_create',
      gameId: gameId || 'lobby',
      title: cleanTitle,
      maxPlayers: 8
    })) {
      return;
    }
    fetch('/api/rooms', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        gameId: gameId || 'lobby',
        title: cleanTitle,
        hostName: state.nickname,
        maxPlayers: 8
      })
    }).then(function (resp) {
      return resp.json();
    }).then(function () {
      refreshRooms();
    }).catch(function () {
      showToast('Unable to create room — check connection');
    });
  }

  function joinRoom(roomId) {
    if (!roomId) return;
    if (!wsSend({ type: 'room_join', roomId: roomId, name: state.nickname })) {
      showToast('Reconnecting to mesh… try again in a moment');
      connectWs();
    }
  }

  function leaveRoom() {
    if (!state.activeRoom) return;
    var rid = state.activeRoom.roomId || state.activeRoom.id;
    wsSend({ type: 'room_leave', roomId: rid });
    state.activeRoom = null;
    renderActiveRoom();
    renderRooms();
  }

  function startRoom() {
    if (!state.activeRoom) return;
    var rid = state.activeRoom.roomId || state.activeRoom.id;
    wsSend({ type: 'room_start', roomId: rid });
  }

  function showProgress(label, pct) {
    if (!el.swarmProgressWrap) return;
    el.swarmProgressWrap.classList.remove('hidden');
    el.swarmProgressLabel.textContent = label;
    el.swarmProgressPct.textContent = pct + '%';
    el.swarmProgressFill.style.width = pct + '%';
  }

  function hideProgress() {
    if (el.swarmProgressWrap) el.swarmProgressWrap.classList.add('hidden');
  }

  function launchCartridge(gameId) {
    if (!gameId || gameId === 'lobby') {
      showToast('Select a party game cartridge to launch');
      return;
    }
    var game = findGame(gameId);
    var entry = (game && game.entry) ? game.entry : 'index.html';
    var title = game ? (game.name || game.id) : gameId;

    var openFrame = function () {
      hideProgress();
      openGameOverlay(gameId, title, '/games/' + encodeURIComponent(gameId) + '/' + entry);
    };

    if (global.AirMeshSwarm) {
      showProgress('Syncing ' + title + ' via P2P Swarm…', 0);
      global.AirMeshSwarm.downloadCartridge(gameId, function (prog) {
        showProgress('Verifying ' + title + ' (' + prog.completed + '/' + prog.total + ' chunks)…', prog.percent);
      }).then(function () {
        openFrame();
      }).catch(function () {
        // Fallback to direct HTTP entry serving if manifest isn't present
        openFrame();
      });
    } else {
      openFrame();
    }
  }

  function openGameOverlay(gameId, title, src) {
    if (!el.gameOverlay || !el.gameFrame) return;
    state.activeGameId = gameId;
    el.overlayGameTitle.textContent = title;
    if (state.activeRoom) {
      var pCount = Array.isArray(state.activeRoom.players) ? state.activeRoom.players.length : 1;
      el.overlayRoomBadge.textContent = (state.activeRoom.title || 'Room') + ' · ' + pCount + 'P';
    } else {
      el.overlayRoomBadge.textContent = 'Solo / Local';
    }
    el.gameFrame.onload = function () {
      try {
        el.gameFrame.contentWindow.AirMeshBridge = AirMeshBridge;
      } catch (_e) {}
      relayToFrame('room_state', state.activeRoom);
    };
    el.gameFrame.src = src;
    el.gameOverlay.classList.remove('hidden');
    el.gameOverlay.setAttribute('aria-hidden', 'false');
  }

  function closeGameOverlay() {
    if (!el.gameOverlay || !el.gameFrame) return;
    state.activeGameId = null;
    el.gameOverlay.classList.add('hidden');
    el.gameOverlay.setAttribute('aria-hidden', 'true');
    el.gameFrame.src = 'about:blank';
  }

  // ---------------------------------------------------------------------------
  // Bootstrap
  // ---------------------------------------------------------------------------
  function init() {
    bindDom();

    if (el.nicknameInput) el.nicknameInput.value = state.nickname;
    if (el.peerIdLabel) el.peerIdLabel.textContent = 'Peer ID: ' + state.peerId;

    if (global.AirMeshSwarm) {
      global.AirMeshSwarm.setIdentity(state.peerId, state.httpOrigin);
      global.AirMeshSwarm.onStats(renderSwarmStats);
    }

    if (el.saveNicknameBtn) {
      el.saveNicknameBtn.addEventListener('click', function () {
        var val = (el.nicknameInput.value || '').trim().slice(0, 20);
        if (!val) {
          showToast('Please enter a callsign');
          return;
        }
        state.nickname = val;
        saveStorage(STORAGE_NICKNAME, val);
        wsSend({
          type: 'hello',
          peerId: state.peerId,
          name: state.nickname,
          isNative: Boolean(global.AirGamesNative),
          webrtcCapable: typeof RTCPeerConnection !== 'undefined'
        });
        showToast('Callsign updated to ' + val);
      });
    }

    if (el.createRoomForm) {
      el.createRoomForm.addEventListener('submit', function (ev) {
        ev.preventDefault();
        var gid = el.createGameSelect ? el.createGameSelect.value : 'lobby';
        var title = el.createTitleInput ? el.createTitleInput.value : '';
        createRoom(gid, title);
        if (el.createTitleInput) el.createTitleInput.value = '';
      });
    }

    if (el.refreshRoomsBtn) {
      el.refreshRoomsBtn.addEventListener('click', function () {
        refreshRooms();
        refreshGames();
      });
    }

    if (el.leaveRoomBtn) el.leaveRoomBtn.addEventListener('click', leaveRoom);
    if (el.startRoomBtn) el.startRoomBtn.addEventListener('click', startRoom);
    if (el.launchRoomBtn) {
      el.launchRoomBtn.addEventListener('click', function () {
        if (state.activeRoom && state.activeRoom.gameId) {
          launchCartridge(state.activeRoom.gameId);
        }
      });
    }
    if (el.overlayExitBtn) el.overlayExitBtn.addEventListener('click', closeGameOverlay);

    refreshInfo();
    refreshGames();
    refreshRooms();

    // Periodic lightweight sync in case a UDP/WS message was missed on mobile sleep
    setInterval(function () {
      if (!state.wsConnected) connectWs();
      refreshRooms();
    }, 8000);
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})(window);
