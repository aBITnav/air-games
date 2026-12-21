/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function () {
  'use strict';

  AirMeshParty.init({
    gameId: 'impostor',
    title: 'Impostor Air',
    minPlayers: 4,
    maxPlayers: 10
  });

  var ROOMS = ['Cockpit', 'Lounge', 'Medbay', 'Cargo', 'Engines'];

  var ADJ = {
    Cockpit: ['Lounge', 'Medbay'],
    Lounge: ['Cockpit', 'Medbay', 'Cargo'],
    Medbay: ['Cockpit', 'Lounge', 'Engines'],
    Cargo: ['Lounge', 'Engines'],
    Engines: ['Medbay', 'Cargo']
  };

  var VENT_LINKS = {
    Cockpit: 'Engines',
    Engines: 'Cockpit',
    Medbay: 'Cargo',
    Cargo: 'Medbay'
  };

  var ROOM_LAYOUT = {
    Engines: { x: 0.16, y: 0.50, w: 0.18, h: 0.28, label: 'Engines', tag: 'ENG' },
    Medbay:  { x: 0.41, y: 0.26, w: 0.20, h: 0.24, label: 'Medbay',  tag: 'MED' },
    Cargo:   { x: 0.41, y: 0.74, w: 0.20, h: 0.24, label: 'Cargo',   tag: 'CRG' },
    Lounge:  { x: 0.65, y: 0.50, w: 0.20, h: 0.26, label: 'Lounge',  tag: 'LNG' },
    Cockpit: { x: 0.87, y: 0.50, w: 0.17, h: 0.24, label: 'Cockpit', tag: 'CPT' }
  };

  var CORRIDORS = [
    ['Engines', 'Medbay'],
    ['Engines', 'Cargo'],
    ['Medbay', 'Lounge'],
    ['Cargo', 'Lounge'],
    ['Medbay', 'Cockpit'],
    ['Lounge', 'Cockpit']
  ];

  var CREW_COLORS = [
    { name: 'Red',    fill: '#EF4444', dark: '#991B1B' },
    { name: 'Blue',   fill: '#3B82F6', dark: '#1E40AF' },
    { name: 'Mint',   fill: '#10B981', dark: '#065F46' },
    { name: 'Pink',   fill: '#EC4899', dark: '#9D174D' },
    { name: 'Orange', fill: '#F97316', dark: '#9A3412' },
    { name: 'Yellow', fill: '#FACC15', dark: '#A16207' },
    { name: 'Cyan',   fill: '#22D3EE', dark: '#0E7490' },
    { name: 'Purple', fill: '#A855F7', dark: '#6B21A8' },
    { name: 'Lime',   fill: '#84CC16', dark: '#3F6212' },
    { name: 'White',  fill: '#E2E8F0', dark: '#64748B' }
  ];

  var TASK_META = {
    wires:   { title: 'Rewire Cabin Bus',       sub: 'Match each colored wire to its right-side port' },
    fuel:    { title: 'Refuel Jet Reserves',    sub: 'Press and hold until fuel reaches 100%' },
    shields: { title: 'Prime Deflector Array',  sub: 'Tap every damaged red hex to bring shields online' },
    nav:     { title: 'Align Flight Vector',    sub: 'Hold the reticle over the golden waypoint' }
  };

  // DOM References
  var el = {
    roleBadge: document.getElementById('imp-role-badge'),
    roomBadge: document.getElementById('imp-room-badge'),
    taskPct: document.getElementById('imp-task-pct'),
    taskFill: document.getElementById('imp-task-fill'),
    banner: document.getElementById('imp-banner'),
    canvasWrap: document.getElementById('imp-canvas-wrap'),
    canvas: document.getElementById('cabin-map'),
    lightsOverlay: document.getElementById('imp-lights-overlay'),
    roomPills: document.getElementById('imp-room-pills'),
    aliveCount: document.getElementById('imp-alive-count'),
    btnTask: document.getElementById('btn-task'),
    btnFix: document.getElementById('btn-fix'),
    btnReport: document.getElementById('btn-report'),
    btnEmergency: document.getElementById('btn-emergency'),
    btnKill: document.getElementById('btn-kill'),
    killCdBadge: document.getElementById('kill-cd-badge'),
    btnVent: document.getElementById('btn-vent'),
    btnSabotage: document.getElementById('btn-sabotage'),
    killTargets: document.getElementById('imp-kill-targets'),
    intelTitle: document.getElementById('imp-intel-title'),
    intelSub: document.getElementById('imp-intel-sub'),
    taskList: document.getElementById('imp-task-list'),
    taskModal: document.getElementById('task-modal'),
    taskModalTitle: document.getElementById('task-modal-title'),
    taskModalSub: document.getElementById('task-modal-sub'),
    taskCloseBtn: document.getElementById('task-close-btn'),
    taskBody: document.getElementById('task-body'),
    meetingOverlay: document.getElementById('meeting-overlay'),
    meetingReason: document.getElementById('meeting-reason'),
    meetingTime: document.getElementById('meeting-time'),
    meetingVoteCount: document.getElementById('meeting-vote-count'),
    meetingTimerFill: document.getElementById('meeting-timer-fill'),
    meetingVoteGrid: document.getElementById('meeting-vote-grid'),
    btnSkipVote: document.getElementById('btn-skip-vote'),
    meetingChatLog: document.getElementById('meeting-chat-log'),
    meetingChatForm: document.getElementById('meeting-chat-form'),
    meetingChatInput: document.getElementById('meeting-chat-input'),
    quickChats: document.getElementById('imp-quick-chats'),
    ejectOverlay: document.getElementById('eject-overlay'),
    ejectCanvas: document.getElementById('eject-canvas'),
    ejectHeadline: document.getElementById('eject-headline'),
    ejectSub: document.getElementById('eject-sub'),
    gameoverOverlay: document.getElementById('gameover-overlay'),
    gameoverChip: document.getElementById('gameover-chip'),
    gameoverTitle: document.getElementById('gameover-title'),
    gameoverBanner: document.getElementById('gameover-banner'),
    gameoverMyScore: document.getElementById('gameover-my-score'),
    gameoverRoster: document.getElementById('gameover-roster'),
    btnPlayAgain: document.getElementById('btn-play-again'),
    btnExitMatch: document.getElementById('btn-exit-match')
  };

  // Runtime State
  var state = null;
  var priv = null;
  var emergencyUsedLocal = false;
  var cooldownBase = 0;
  var cooldownSyncedAt = 0;
  var meetingTimeBase = 0;
  var meetingTimeSyncedAt = 0;
  var selectedKillTargetId = null;
  var myLocalVote = null;
  var recordedGameOver = false;
  var activeTaskCleanup = null;
  var activeTaskId = null;
  var chatEntries = [];
  var seenChatIds = new Set();

  // Sprite physics state keyed by player id
  var sprites = Object.create(null);
  var colorMap = Object.create(null);
  var roomRectsPx = Object.create(null);
  var hoveredRoom = null;

  // Ejection animation state
  var ejectAnim = {
    active: false,
    startMs: 0,
    stars: []
  };

  function getMyId() {
    if (priv && priv.playerId) return priv.playerId;
    return AirMeshParty.getPeerId();
  }

  function getMyPlayer() {
    if (!state || !Array.isArray(state.players)) return null;
    var myId = getMyId();
    for (var i = 0; i < state.players.length; i++) {
      if (state.players[i].id === myId) return state.players[i];
    }
    return null;
  }

  function getPlayerColor(playerId, idxHint) {
    if (colorMap[playerId]) return colorMap[playerId];
    var idx = typeof idxHint === 'number' ? idxHint : 0;
    if (state && Array.isArray(state.players)) {
      for (var i = 0; i < state.players.length; i++) {
        if (state.players[i].id === playerId) {
          idx = i;
          break;
        }
      }
    }
    colorMap[playerId] = CREW_COLORS[idx % CREW_COLORS.length];
    return colorMap[playerId];
  }

  function getKillCooldownLeft() {
    if (!priv || priv.role !== 'impostor') return 0;
    var elapsed = (performance.now() - cooldownSyncedAt) / 1000;
    return Math.max(0, cooldownBase - elapsed);
  }

  function getMyTasks() {
    return (priv && Array.isArray(priv.tasks)) ? priv.tasks : [];
  }

  function getFellowImpostorIds() {
    return (priv && Array.isArray(priv.fellowImpostorIds)) ? priv.fellowImpostorIds : null;
  }

  function getFellowImpostorNames() {
    return (priv && Array.isArray(priv.fellowImpostors)) ? priv.fellowImpostors : [];
  }

  function isFellowImpostor(player) {
    if (!player) return false;
    var fellowIds = getFellowImpostorIds();
    if (fellowIds !== null) {
      return fellowIds.indexOf(player.id) >= 0;
    }
    return getFellowImpostorNames().indexOf(player.name) >= 0;
  }

  function getKillTargetsInRoom(roomName) {
    if (!state || !Array.isArray(state.players)) return [];
    var myId = getMyId();
    var out = [];
    for (var i = 0; i < state.players.length; i++) {
      var p = state.players[i];
      if (!p.alive || p.id === myId || p.room !== roomName) continue;
      if (p.role === 'impostor') continue;
      if (isFellowImpostor(p)) continue;
      out.push(p);
    }
    return out;
  }

  function getUndoneTaskInRoom(roomName) {
    var tasks = getMyTasks();
    for (var i = 0; i < tasks.length; i++) {
      if (!tasks[i].done && tasks[i].room === roomName) return tasks[i];
    }
    return null;
  }

  function hasUnreportedBody(roomName) {
    if (!state || !Array.isArray(state.bodies)) return false;
    for (var i = 0; i < state.bodies.length; i++) {
      var b = state.bodies[i];
      if (!b.reported && (!roomName || b.room === roomName)) return true;
    }
    return false;
  }

  // ---------------------------------------------------------------------------
  // State & Event Subscriptions
  // ---------------------------------------------------------------------------
  AirMeshParty.onState(function (st) {
    var prevPhase = state ? state.phase : 'waiting';
    var prevRound = state ? state.round : 0;
    state = st;

    if (st.phase === 'waiting' || (st.phase === 'playing' && (prevPhase === 'waiting' || prevPhase === 'gameover' || st.round < prevRound))) {
      emergencyUsedLocal = false;
      recordedGameOver = false;
      myLocalVote = null;
      colorMap = Object.create(null);
      sprites = Object.create(null);
    }

    if (Array.isArray(st.players)) {
      for (var i = 0; i < st.players.length; i++) {
        getPlayerColor(st.players[i].id, i);
      }
    }

    if (st.phase === 'meeting' && prevPhase !== 'meeting') {
      myLocalVote = null;
      closeTaskModal();
      AirMeshParty.haptic(true);
    }

    if (st.phase !== 'playing') {
      closeTaskModal();
    }

    if (st.phase === 'eject' && prevPhase !== 'eject') {
      startEjectAnimation();
      AirMeshParty.playSfx(st.ejectedId ? 'explode' : 'tap');
    } else if (st.phase !== 'eject') {
      ejectAnim.active = false;
    }

    if (Array.isArray(st.chat)) {
      syncChatList(st.chat);
    }

    if (typeof st.timeLeft === 'number') {
      meetingTimeBase = st.timeLeft;
      meetingTimeSyncedAt = performance.now();
    }

    if (st.phase === 'gameover' && !recordedGameOver) {
      recordedGameOver = true;
      var me = getMyPlayer();
      var myRole = (me && me.role) || (priv && priv.role) || 'crewmate';
      var won = (st.winner === 'impostors' && myRole === 'impostor') ||
                (st.winner === 'crewmates' && myRole !== 'impostor');
      var myScore = me ? (me.score || 0) : 0;
      AirMeshParty.recordResult(myScore, won);
      AirMeshParty.playSfx(won ? 'win' : 'hit');
    }

    renderAll();
  });

  AirMeshParty.onPrivate(function (p) {
    priv = p;
    if (typeof p.killCooldown === 'number') {
      cooldownBase = p.killCooldown;
      cooldownSyncedAt = performance.now();
    }
    var me = getMyPlayer();
    if (me && me.room === 'Lounge' && me.alive && typeof p.canEmergency === 'boolean') {
      emergencyUsedLocal = !p.canEmergency;
    }
    renderAll();
  });

  AirMeshParty.onChat(function (entry) {
    if (!entry) return;
    appendChatEntry(entry);
    renderChatLog();
  });

  // ---------------------------------------------------------------------------
  // Actions
  // ---------------------------------------------------------------------------
  function moveToRoom(dest) {
    if (!state || state.phase !== 'playing') return;
    var me = getMyPlayer();
    if (!me) return;
    if (me.room === dest) return;
    var adj = ADJ[me.room] || [];
    if (me.alive && adj.indexOf(dest) < 0) {
      AirMeshParty.showToast('Move to an adjacent room first (' + adj.join(', ') + ')');
      AirMeshParty.playSfx('tap');
      return;
    }
    AirMeshParty.sendAction('move', { room: dest });
    AirMeshParty.playSfx('tap');
    AirMeshParty.haptic(false);
  }

  function appendChatEntry(entry) {
    var key = entry.id != null ? String(entry.id) : (entry.senderId + ':' + entry.text);
    if (seenChatIds.has(key)) return;
    seenChatIds.add(key);
    chatEntries.push(entry);
    if (chatEntries.length > 50) chatEntries.shift();
  }

  function syncChatList(list) {
    chatEntries = [];
    seenChatIds.clear();
    for (var i = 0; i < list.length; i++) {
      appendChatEntry(list[i]);
    }
  }

  // ---------------------------------------------------------------------------
  // Rendering DOM HUD & Overlays
  // ---------------------------------------------------------------------------
  function renderAll() {
    renderHud();
    renderRoomPills();
    renderActions();
    renderIntelList();
    renderMeeting();
    renderEjectOverlay();
    renderGameOver();
  }

  function renderHud() {
    if (!state) return;
    var me = getMyPlayer();
    var role = (priv && priv.role) || (me && me.role) || 'crewmate';
    var alive = me ? Boolean(me.alive) : true;

    if (state.phase === 'waiting') {
      el.roleBadge.textContent = 'STANDBY';
      el.roleBadge.className = 'am-chip am-chip-muted';
    } else if (!alive) {
      el.roleBadge.textContent = role === 'impostor' ? 'GHOST · IMPOSTOR' : 'GHOST · CREW';
      el.roleBadge.className = 'am-chip am-chip-muted';
    } else if (role === 'impostor') {
      el.roleBadge.textContent = 'IMPOSTOR';
      el.roleBadge.className = 'am-chip am-chip-danger';
    } else {
      el.roleBadge.textContent = 'CREWMATE';
      el.roleBadge.className = 'am-chip am-chip-mint';
    }

    el.roomBadge.textContent = me ? me.room : 'Lounge';
    var pct = Math.max(0, Math.min(100, Number(state.taskProgress) || 0));
    el.taskPct.textContent = pct + '%';
    el.taskFill.style.width = pct + '%';

    el.banner.textContent = state.banner || 'Flight 404 in orbit.';
    el.banner.classList.toggle('is-alert', Boolean(state.lightsOut));
    el.lightsOverlay.classList.toggle('hidden', !state.lightsOut || state.phase !== 'playing');

    var aliveTotal = Array.isArray(state.players)
      ? state.players.filter(function (p) { return p.alive; }).length
      : 0;
    el.aliveCount.textContent = aliveTotal + ' Alive';
  }

  function renderRoomPills() {
    if (!state) {
      el.roomPills.innerHTML = '';
      return;
    }
    var me = getMyPlayer();
    var myRoom = me ? me.room : 'Lounge';
    var alive = me ? Boolean(me.alive) : true;
    var adj = ADJ[myRoom] || [];
    var tasks = getMyTasks();
    var html = '';

    for (var i = 0; i < ROOMS.length; i++) {
      var r = ROOMS[i];
      var isHere = r === myRoom;
      var isAdj = adj.indexOf(r) >= 0;
      var canMove = state.phase === 'playing' && (!alive || isAdj) && !isHere;
      var hasTask = tasks.some(function (t) { return !t.done && t.room === r; });
      var hasBody = hasUnreportedBody(r);

      var cls = 'imp-room-pill' + (isHere ? ' is-here' : (isAdj || !alive ? ' is-adj' : ''));
      html += '<button class="' + cls + '" type="button" data-room="' + r + '"' +
        (canMove ? '' : (isHere ? '' : ' disabled')) + '>';
      html += '<span>' + r + '</span>';
      if (hasBody) html += '<span class="imp-pill-dot body" title="Body reported needed"></span>';
      else if (hasTask) html += '<span class="imp-pill-dot task" title="Task here"></span>';
      html += '</button>';
    }
    el.roomPills.innerHTML = html;
  }

  function renderActions() {
    var playing = Boolean(state && state.phase === 'playing');
    var me = getMyPlayer();
    var myRoom = me ? me.room : 'Lounge';
    var alive = me ? Boolean(me.alive) : false;
    var role = (priv && priv.role) || (me && me.role) || 'crewmate';
    var isImp = role === 'impostor';

    // Task button (Crewmates can do tasks even as ghosts)
    var roomTask = playing && !isImp ? getUndoneTaskInRoom(myRoom) : null;
    el.btnTask.classList.toggle('hidden', isImp);
    el.btnTask.disabled = !roomTask;
    el.btnTask.querySelector('.imp-btn-lbl').textContent = roomTask
      ? ('Do ' + roomTask.kind.toUpperCase())
      : 'Do Task';

    // Fix Lights button (when lightsOut is active)
    var lightsOut = Boolean(state && state.lightsOut);
    el.btnFix.classList.toggle('hidden', !lightsOut);
    var inFixRoom = (myRoom === 'Engines' || myRoom === 'Cargo');
    el.btnFix.disabled = !(playing && alive && lightsOut && inFixRoom);
    el.btnFix.querySelector('.imp-btn-lbl').textContent = inFixRoom ? 'Fix Lights!' : 'Fix (Eng/Crg)';

    // Report Body button
    var bodyInRoom = hasUnreportedBody(myRoom);
    var anyBody = hasUnreportedBody(null);
    el.btnReport.disabled = !(playing && alive && anyBody);
    el.btnReport.querySelector('.imp-btn-lbl').textContent = bodyInRoom
      ? 'Report Body!'
      : (anyBody ? 'Report Alert' : 'Report Body');

    // Emergency Meeting button (in Lounge, alive, once per match)
    var canEmerg = playing && alive && myRoom === 'Lounge' && !emergencyUsedLocal;
    el.btnEmergency.disabled = !canEmerg;

    // Impostor Controls
    el.btnKill.classList.toggle('hidden', !isImp);
    el.btnVent.classList.toggle('hidden', !isImp);
    el.btnSabotage.classList.toggle('hidden', !isImp);

    if (isImp) {
      var targets = playing && alive ? getKillTargetsInRoom(myRoom) : [];
      var cdLeft = getKillCooldownLeft();
      var cdSec = Math.ceil(cdLeft);

      if (cdSec > 0 && alive && playing) {
        el.killCdBadge.textContent = cdSec + 's';
        el.killCdBadge.classList.remove('hidden');
      } else {
        el.killCdBadge.classList.add('hidden');
      }

      el.btnKill.disabled = !(playing && alive && targets.length > 0 && cdLeft <= 0.1);

      var ventDest = VENT_LINKS[myRoom];
      el.btnVent.disabled = !(playing && alive && ventDest);
      el.btnVent.querySelector('.imp-btn-lbl').textContent = ventDest ? ('Vent → ' + ventDest) : 'No Vent';

      el.btnSabotage.disabled = !(playing && alive && !lightsOut);

      // Kill Target Picker when 2+ targets share the room
      if (playing && alive && targets.length > 1) {
        var foundSel = targets.some(function (t) { return t.id === selectedKillTargetId; });
        if (!foundSel) selectedKillTargetId = targets[0].id;
        var tHtml = '';
        for (var i = 0; i < targets.length; i++) {
          var t = targets[i];
          var col = getPlayerColor(t.id, i);
          var active = t.id === selectedKillTargetId;
          tHtml += '<button class="imp-target-chip" type="button" data-kill-id="' + AirMeshParty.escapeHtml(t.id) + '" style="' +
            (active ? 'box-shadow: 0 0 0 2px #fff;' : '') + '">';
          tHtml += '<span class="imp-target-swatch" style="background:' + col.fill + '"></span>';
          tHtml += '<span>Kill ' + AirMeshParty.escapeHtml(t.name) + '</span>';
          tHtml += '</button>';
        }
        el.killTargets.innerHTML = tHtml;
        el.killTargets.classList.remove('hidden');
      } else {
        selectedKillTargetId = targets.length === 1 ? targets[0].id : null;
        el.killTargets.classList.add('hidden');
        el.killTargets.innerHTML = '';
      }
    } else {
      el.killTargets.classList.add('hidden');
    }
  }

  function renderIntelList() {
    var me = getMyPlayer();
    var myRoom = me ? me.room : 'Lounge';
    var role = (priv && priv.role) || (me && me.role) || 'crewmate';

    if (role === 'impostor') {
      el.intelTitle.textContent = 'Impostor Brief';
      var fellows = getFellowImpostorNames();
      el.intelSub.textContent = fellows.length ? ('Ally: ' + fellows.join(', ')) : 'Solo Saboteur';
      el.intelSub.className = 'am-chip am-chip-danger';
      el.taskList.innerHTML = [
        '<li class="imp-task-item"><span>Eliminate Crewmates</span><span class="imp-task-room">Same Room</span></li>',
        '<li class="imp-task-item"><span>Vent Network</span><span class="imp-task-room">Cpt↔Eng · Med↔Crg</span></li>',
        '<li class="imp-task-item"><span>Sabotage Lights</span><span class="imp-task-room">Slows Repairs</span></li>'
      ].join('');
      return;
    }

    var tasks = getMyTasks();
    var doneCount = tasks.filter(function (t) { return t.done; }).length;
    el.intelTitle.textContent = 'Assigned Tasks';
    el.intelSub.textContent = doneCount + '/' + tasks.length + ' Done';
    el.intelSub.className = 'am-chip ' + (doneCount === tasks.length && tasks.length > 0 ? 'am-chip-mint' : 'am-chip-blue');

    if (!tasks.length) {
      el.taskList.innerHTML = '<li class="imp-task-item"><span>Assigning cabin tasks…</span></li>';
      return;
    }

    var html = '';
    for (var i = 0; i < tasks.length; i++) {
      var t = tasks[i];
      var isHere = !t.done && t.room === myRoom;
      var cls = 'imp-task-item' + (t.done ? ' is-done' : '') + (isHere ? ' is-here' : '');
      var label = t.kind.charAt(0).toUpperCase() + t.kind.slice(1);
      html += '<li class="' + cls + '">';
      html += '<span>' + (t.done ? '✓ ' : (isHere ? '▶ ' : '')) + AirMeshParty.escapeHtml(label) + '</span>';
      html += '<span class="imp-task-room">' + AirMeshParty.escapeHtml(t.room) + '</span>';
      html += '</li>';
    }
    el.taskList.innerHTML = html;
  }

  function renderMeeting() {
    var inMeeting = Boolean(state && state.phase === 'meeting');
    el.meetingOverlay.classList.toggle('hidden', !inMeeting);
    if (!inMeeting) return;

    var me = getMyPlayer();
    var myId = getMyId();
    var alive = me ? Boolean(me.alive) : false;
    var votedIds = Array.isArray(state.votedIds) ? state.votedIds : [];
    var iVoted = Boolean(myLocalVote) || votedIds.indexOf(myId) >= 0;
    var players = Array.isArray(state.players) ? state.players : [];
    var aliveTotal = players.filter(function (p) { return p.alive; }).length;

    el.meetingReason.textContent = state.banner || 'Discuss and vote!';
    var tLeft = getMeetingTimeLeft();
    el.meetingTime.textContent = tLeft + 's';
    el.meetingVoteCount.textContent = votedIds.length + '/' + aliveTotal + ' voted';
    el.meetingTimerFill.style.width = Math.min(100, Math.round((tLeft / 35) * 100)) + '%';

    var html = '';
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      var col = getPlayerColor(p.id, i);
      var hasVoted = votedIds.indexOf(p.id) >= 0;
      var isSelected = myLocalVote === p.id;
      var disabled = !alive || !p.alive || iVoted;
      var cls = 'imp-vote-card' + (!p.alive ? ' is-dead' : '') + (isSelected ? ' is-selected' : '');
      html += '<button class="' + cls + '" type="button" data-vote-id="' + AirMeshParty.escapeHtml(p.id) + '"' +
        (disabled ? ' disabled' : '') + '>';
      html += '<span class="imp-vote-left">';
      html += '<span class="imp-vote-dot" style="background:' + col.fill + '"></span>';
      html += '<span class="imp-vote-name">' + AirMeshParty.escapeHtml(p.name) + (p.id === myId ? ' (You)' : '') + '</span>';
      html += '</span>';
      if (!p.alive) {
        html += '<span class="imp-vote-tag dead">KIA</span>';
      } else if (hasVoted) {
        html += '<span class="imp-vote-tag">Voted ✓</span>';
      }
      html += '</button>';
    }
    el.meetingVoteGrid.innerHTML = html;

    el.btnSkipVote.disabled = !alive || iVoted;
    el.btnSkipVote.textContent = !alive
      ? 'Ghosts Cannot Vote'
      : (myLocalVote === 'skip' ? 'Skipped Vote ✓' : (iVoted ? 'Vote Locked' : 'Skip Vote'));

    renderChatLog();
  }

  function renderChatLog() {
    var html = '';
    for (var i = 0; i < chatEntries.length; i++) {
      var c = chatEntries[i];
      var cls = 'am-chat-msg' + (c.system ? ' system' : '') + (c.correct ? ' correct' : '');
      html += '<div class="' + cls + '"><strong>' + AirMeshParty.escapeHtml(c.senderName || 'Crew') + ':</strong> ' +
        AirMeshParty.escapeHtml(c.text || '') + '</div>';
    }
    el.meetingChatLog.innerHTML = html || '<div class="am-chat-msg system">Cabin intercom open…</div>';
    el.meetingChatLog.scrollTop = el.meetingChatLog.scrollHeight;
  }

  function renderEjectOverlay() {
    var isEject = Boolean(state && state.phase === 'eject');
    el.ejectOverlay.classList.toggle('hidden', !isEject);
    if (!isEject) return;

    if (state.ejectedName) {
      el.ejectHeadline.textContent = state.ejectedName + ' was ejected.';
      el.ejectSub.textContent = state.ejectedWasImpostor
        ? state.ejectedName + ' was An Impostor.'
        : state.ejectedName + ' was NOT an Impostor.';
    } else {
      el.ejectHeadline.textContent = 'No one was ejected.';
      el.ejectSub.textContent = state.banner || 'The airlock remains sealed.';
    }
  }

  function renderGameOver() {
    var isOver = Boolean(state && state.phase === 'gameover');
    el.gameoverOverlay.classList.toggle('hidden', !isOver);
    if (!isOver) return;

    var me = getMyPlayer();
    var myId = getMyId();
    var myRole = (me && me.role) || (priv && priv.role) || 'crewmate';
    var won = (state.winner === 'impostors' && myRole === 'impostor') ||
              (state.winner === 'crewmates' && myRole !== 'impostor');

    el.gameoverChip.textContent = won ? 'VICTORY' : 'DEFEAT';
    el.gameoverChip.className = 'am-chip ' + (won ? 'am-chip-mint' : 'am-chip-danger');
    el.gameoverTitle.textContent = state.winner === 'impostors' ? 'Impostors Win!' : 'Crewmates Win!';
    el.gameoverBanner.textContent = state.banner || '';
    el.gameoverMyScore.textContent = 'Your Score: ' + (me ? (me.score || 0) : 0) + ' · Role: ' + myRole.toUpperCase();

    var players = Array.isArray(state.players) ? state.players : [];
    var html = '';
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      var col = getPlayerColor(p.id, i);
      var pRole = p.role || 'crewmate';
      html += '<li class="imp-roster-row">';
      html += '<span class="imp-vote-left"><span class="imp-vote-dot" style="background:' + col.fill + '"></span>' +
        '<span>' + AirMeshParty.escapeHtml(p.name) + (p.id === myId ? ' (You)' : '') +
        (p.alive ? '' : ' · 👻') + '</span></span>';
      html += '<span class="am-chip ' + (pRole === 'impostor' ? 'am-chip-danger' : 'am-chip-mint') + '">' +
        pRole.toUpperCase() + ' · ' + (p.score || 0) + '</span>';
      html += '</li>';
    }
    el.gameoverRoster.innerHTML = html;
  }

  // ---------------------------------------------------------------------------
  // Interactive Mini-Task Modal (wires, fuel, shields, nav)
  // ---------------------------------------------------------------------------
  function closeTaskModal() {
    if (typeof activeTaskCleanup === 'function') {
      try { activeTaskCleanup(); } catch (_e) {}
    }
    activeTaskCleanup = null;
    activeTaskId = null;
    el.taskModal.classList.add('hidden');
    el.taskBody.innerHTML = '';
  }

  function finishTask(taskId) {
    closeTaskModal();
    AirMeshParty.sendAction('complete_task', { taskId: taskId });
    AirMeshParty.playSfx('perfect');
    AirMeshParty.haptic(false);
    AirMeshParty.showToast('Task completed! +100');
  }

  function openTaskModal(task) {
    closeTaskModal();
    activeTaskId = task.id;
    var meta = TASK_META[task.kind] || { title: 'Cabin Task', sub: 'Complete task' };
    el.taskModalTitle.textContent = meta.title;
    el.taskModalSub.textContent = meta.sub + ' (' + task.room + ')';
    el.taskModal.classList.remove('hidden');

    if (task.kind === 'wires') renderWiresTask(task);
    else if (task.kind === 'fuel') renderFuelTask(task);
    else if (task.kind === 'shields') renderShieldsTask(task);
    else renderNavTask(task);
  }

  function shuffleArray(arr) {
    var copy = arr.slice();
    for (var i = copy.length - 1; i > 0; i--) {
      var j = Math.floor(Math.random() * (i + 1));
      var tmp = copy[i];
      copy[i] = copy[j];
      copy[j] = tmp;
    }
    return copy;
  }

  function renderWiresTask(task) {
    var wires = [
      { key: 'RED',  color: '#FF5C7A' },
      { key: 'BLUE', color: '#4F8CFF' },
      { key: 'GOLD', color: '#FFB648' },
      { key: 'MINT', color: '#00D4AA' }
    ];
    var leftOrder = shuffleArray(wires);
    var rightOrder = shuffleArray(wires);
    var selected = null; // { side: 'L'|'R', key, el }
    var connected = Object.create(null);

    var board = document.createElement('div');
    board.className = 'imp-wires-board';
    var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('class', 'imp-wires-svg');
    board.appendChild(svg);

    var leftCol = document.createElement('div');
    leftCol.className = 'imp-wires-col';
    var rightCol = document.createElement('div');
    rightCol.className = 'imp-wires-col';

    var leftBtns = {};
    var rightBtns = {};

    function redrawLines() {
      svg.innerHTML = '';
      var br = board.getBoundingClientRect();
      if (!br.width || !br.height) return;
      Object.keys(connected).forEach(function (k) {
        var lb = leftBtns[k];
        var rb = rightBtns[k];
        if (!lb || !rb) return;
        var lr = lb.getBoundingClientRect();
        var rr = rb.getBoundingClientRect();
        var x1 = lr.right - br.left;
        var y1 = lr.top + lr.height / 2 - br.top;
        var x2 = rr.left - br.left;
        var y2 = rr.top + rr.height / 2 - br.top;
        var line = document.createElementNS('http://www.w3.org/2000/svg', 'line');
        line.setAttribute('x1', String(x1));
        line.setAttribute('y1', String(y1));
        line.setAttribute('x2', String(x2));
        line.setAttribute('y2', String(y2));
        line.setAttribute('stroke', connected[k]);
        line.setAttribute('stroke-width', '6');
        line.setAttribute('stroke-linecap', 'round');
        svg.appendChild(line);
      });
    }

    function onNodeClick(side, w, btn) {
      if (connected[w.key]) return;
      if (!selected) {
        selected = { side: side, wire: w, btn: btn };
        btn.classList.add('is-selected');
        AirMeshParty.playSfx('tap');
        return;
      }
      if (selected.side === side) {
        selected.btn.classList.remove('is-selected');
        selected = { side: side, wire: w, btn: btn };
        btn.classList.add('is-selected');
        AirMeshParty.playSfx('tap');
        return;
      }
      if (selected.wire.key === w.key) {
        selected.btn.classList.remove('is-selected');
        leftBtns[w.key].classList.add('is-connected');
        rightBtns[w.key].classList.add('is-connected');
        connected[w.key] = w.color;
        selected = null;
        redrawLines();
        AirMeshParty.playSfx('coin');
        AirMeshParty.haptic(false);
        if (Object.keys(connected).length === wires.length) {
          setTimeout(function () {
            if (activeTaskId === task.id) finishTask(task.id);
          }, 220);
        }
      } else {
        selected.btn.classList.remove('is-selected');
        selected = null;
        AirMeshParty.playSfx('hit');
        AirMeshParty.haptic(true);
      }
    }

    leftOrder.forEach(function (w) {
      var b = document.createElement('button');
      b.type = 'button';
      b.className = 'imp-wire-node';
      b.style.background = w.color;
      b.textContent = w.key;
      b.addEventListener('click', function () { onNodeClick('L', w, b); });
      leftBtns[w.key] = b;
      leftCol.appendChild(b);
    });

    rightOrder.forEach(function (w) {
      var b = document.createElement('button');
      b.type = 'button';
      b.className = 'imp-wire-node';
      b.style.background = w.color;
      b.textContent = w.key;
      b.addEventListener('click', function () { onNodeClick('R', w, b); });
      rightBtns[w.key] = b;
      rightCol.appendChild(b);
    });

    board.appendChild(leftCol);
    board.appendChild(rightCol);
    el.taskBody.appendChild(board);
    requestAnimationFrame(redrawLines);
    window.addEventListener('resize', redrawLines);
    activeTaskCleanup = function () {
      window.removeEventListener('resize', redrawLines);
    };
  }

  function renderFuelTask(task) {
    var level = 0;
    var holding = false;
    var rafId = 0;
    var lastTs = performance.now();

    var wrap = document.createElement('div');
    wrap.className = 'imp-fuel-wrap';
    wrap.innerHTML = [
      '<div class="imp-fuel-tank">',
      '  <div class="imp-fuel-liquid" id="imp-fuel-liquid"></div>',
      '  <div class="imp-fuel-pct" id="imp-fuel-pct">0%</div>',
      '</div>',
      '<button class="am-btn am-btn-warn imp-fuel-hold" id="imp-fuel-hold" type="button">HOLD TO FILL FUEL</button>'
    ].join('');
    el.taskBody.appendChild(wrap);

    var liquid = wrap.querySelector('#imp-fuel-liquid');
    var pctEl = wrap.querySelector('#imp-fuel-pct');
    var holdBtn = wrap.querySelector('#imp-fuel-hold');

    function startHold(ev) {
      ev.preventDefault();
      holding = true;
      holdBtn.textContent = 'PUMPING FUEL…';
      AirMeshParty.playSfx('tap');
    }
    function stopHold() {
      holding = false;
      if (level < 100) holdBtn.textContent = 'HOLD TO FILL FUEL';
    }

    holdBtn.addEventListener('pointerdown', startHold);
    window.addEventListener('pointerup', stopHold);
    window.addEventListener('pointercancel', stopHold);

    function step(now) {
      var dt = Math.min(0.05, Math.max(0, (now - lastTs) / 1000));
      lastTs = now;
      if (holding && level < 100) {
        level = Math.min(100, level + dt * 58);
        liquid.style.height = level.toFixed(1) + '%';
        pctEl.textContent = Math.floor(level) + '%';
        if (level >= 100) {
          holding = false;
          finishTask(task.id);
          return;
        }
      }
      rafId = requestAnimationFrame(step);
    }
    rafId = requestAnimationFrame(step);

    activeTaskCleanup = function () {
      cancelAnimationFrame(rafId);
      window.removeEventListener('pointerup', stopHold);
      window.removeEventListener('pointercancel', stopHold);
    };
  }

  function renderShieldsTask(task) {
    var total = 6;
    var damaged = [true, true, false, true, true, false];
    damaged = shuffleArray(damaged);

    var grid = document.createElement('div');
    grid.className = 'imp-shields-grid';

    function checkDone() {
      for (var i = 0; i < damaged.length; i++) {
        if (damaged[i]) return false;
      }
      return true;
    }

    for (var i = 0; i < total; i++) {
      (function (idx) {
        var btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'imp-hex-btn ' + (damaged[idx] ? 'is-damaged' : 'is-primed');
        btn.textContent = damaged[idx] ? 'OFF' : 'OK';
        btn.addEventListener('click', function () {
          if (!damaged[idx]) return;
          damaged[idx] = false;
          btn.className = 'imp-hex-btn is-primed';
          btn.textContent = 'OK';
          AirMeshParty.playSfx('coin');
          AirMeshParty.haptic(false);
          if (checkDone()) {
            setTimeout(function () {
              if (activeTaskId === task.id) finishTask(task.id);
            }, 180);
          }
        });
        grid.appendChild(btn);
      })(i);
    }
    el.taskBody.appendChild(grid);
  }

  function renderNavTask(task) {
    var wrap = document.createElement('div');
    wrap.className = 'imp-nav-wrap';
    wrap.innerHTML = [
      '<div class="imp-nav-scope" id="imp-nav-scope">',
      '  <div class="imp-nav-target" id="imp-nav-target"></div>',
      '  <div class="imp-nav-reticle" id="imp-nav-reticle"></div>',
      '</div>',
      '<div class="am-timer-track"><div class="am-timer-fill" id="imp-nav-lock" style="width:0%"></div></div>',
      '<div class="imp-modal-sub" id="imp-nav-status">Drag or tap inside the scope to align</div>'
    ].join('');
    el.taskBody.appendChild(wrap);

    var scope = wrap.querySelector('#imp-nav-scope');
    var targetEl = wrap.querySelector('#imp-nav-target');
    var reticleEl = wrap.querySelector('#imp-nav-reticle');
    var lockBar = wrap.querySelector('#imp-nav-lock');
    var statusEl = wrap.querySelector('#imp-nav-status');

    var W = 220, H = 170;
    var tx = 45 + Math.random() * (W - 90);
    var ty = 40 + Math.random() * (H - 80);
    var rx = W / 2, ry = H / 2;
    var lock = 0;
    var dragging = false;
    var rafId = 0;
    var lastTs = performance.now();

    function setReticleFromEv(ev) {
      var r = scope.getBoundingClientRect();
      if (!r.width || !r.height) return;
      rx = Math.max(12, Math.min(W - 12, ((ev.clientX - r.left) / r.width) * W));
      ry = Math.max(12, Math.min(H - 12, ((ev.clientY - r.top) / r.height) * H));
    }

    scope.addEventListener('pointerdown', function (ev) {
      dragging = true;
      setReticleFromEv(ev);
    });
    scope.addEventListener('pointermove', function (ev) {
      if (dragging) setReticleFromEv(ev);
    });
    window.addEventListener('pointerup', onUp);
    function onUp() { dragging = false; }

    function step(now) {
      var dt = Math.min(0.05, Math.max(0, (now - lastTs) / 1000));
      lastTs = now;
      // Gentle target drift
      tx += Math.sin(now * 0.0017) * 14 * dt;
      ty += Math.cos(now * 0.0013) * 12 * dt;
      tx = Math.max(24, Math.min(W - 24, tx));
      ty = Math.max(24, Math.min(H - 24, ty));

      targetEl.style.left = tx + 'px';
      targetEl.style.top = ty + 'px';
      reticleEl.style.left = rx + 'px';
      reticleEl.style.top = ry + 'px';

      var dist = Math.hypot(rx - tx, ry - ty);
      if (dist <= 22) {
        lock = Math.min(100, lock + dt * 115);
        statusEl.textContent = 'Signal Locked — Hold Steady (' + Math.floor(lock) + '%)';
      } else {
        lock = Math.max(0, lock - dt * 35);
        statusEl.textContent = 'Move reticle onto the golden ring';
      }
      lockBar.style.width = lock.toFixed(1) + '%';

      if (lock >= 100) {
        finishTask(task.id);
        return;
      }
      rafId = requestAnimationFrame(step);
    }
    rafId = requestAnimationFrame(step);

    activeTaskCleanup = function () {
      cancelAnimationFrame(rafId);
      window.removeEventListener('pointerup', onUp);
    };
  }

  // ---------------------------------------------------------------------------
  // Canvas Map Renderer (Flight 404 Cabin + Spring Sprites)
  // ---------------------------------------------------------------------------
  function resizeCanvasToDisplay(canvas) {
    var dpr = Math.min(2.5, window.devicePixelRatio || 1);
    var w = canvas.clientWidth;
    var h = canvas.clientHeight;
    if (!w || !h) return null;
    var targetW = Math.round(w * dpr);
    var targetH = Math.round(h * dpr);
    if (canvas.width !== targetW || canvas.height !== targetH) {
      canvas.width = targetW;
      canvas.height = targetH;
    }
    return { w: w, h: h, dpr: dpr };
  }

  function drawRoundedRect(ctx, x, y, w, h, r) {
    var rad = Math.min(r, w / 2, h / 2);
    ctx.beginPath();
    ctx.moveTo(x + rad, y);
    ctx.arcTo(x + w, y, x + w, y + h, rad);
    ctx.arcTo(x + w, y + h, x, y + h, rad);
    ctx.arcTo(x, y + h, x, y, rad);
    ctx.arcTo(x, y, x + w, y, rad);
    ctx.closePath();
  }

  function drawBeanAstronaut(ctx, x, y, radius, colorObj, options) {
    options = options || {};
    var bob = options.bob || 0;
    var alpha = options.ghost ? 0.42 : 1;
    var walkScale = 1 + Math.sin(bob) * 0.04;

    ctx.save();
    ctx.globalAlpha = alpha;
    ctx.translate(x, y + (options.ghost ? Math.sin(performance.now() * 0.005) * 3 : -Math.abs(Math.sin(bob)) * 2.5));

    // Shadow
    if (!options.ghost) {
      ctx.fillStyle = 'rgba(0, 0, 0, 0.38)';
      ctx.beginPath();
      ctx.ellipse(0, radius * 1.05, radius * 0.78, radius * 0.28, 0, 0, Math.PI * 2);
      ctx.fill();
    }

    // Highlight ring for local player
    if (options.isMe) {
      ctx.strokeStyle = '#FFFFFF';
      ctx.lineWidth = 2;
      ctx.beginPath();
      ctx.arc(0, 0, radius * 1.25, 0, Math.PI * 2);
      ctx.stroke();
    }

    ctx.scale(1, walkScale);

    // Oxygen Backpack (left side)
    ctx.fillStyle = colorObj.dark;
    drawRoundedRect(ctx, -radius * 0.92, -radius * 0.38, radius * 0.42, radius * 0.82, radius * 0.18);
    ctx.fill();

    // Bean Body
    ctx.fillStyle = colorObj.fill;
    ctx.strokeStyle = '#070B18';
    ctx.lineWidth = 1.8;
    drawRoundedRect(ctx, -radius * 0.62, -radius * 0.88, radius * 1.24, radius * 1.65, radius * 0.58);
    ctx.fill();
    ctx.stroke();

    // Legs or Ghost Tail
    if (!options.ghost) {
      var legOffset = Math.sin(bob) * radius * 0.18;
      ctx.fillStyle = colorObj.dark;
      drawRoundedRect(ctx, -radius * 0.52, radius * 0.55 + legOffset, radius * 0.40, radius * 0.45, radius * 0.16);
      ctx.fill();
      drawRoundedRect(ctx, radius * 0.12, radius * 0.55 - legOffset, radius * 0.40, radius * 0.45, radius * 0.16);
      ctx.fill();
    }

    // Helmet Visor
    ctx.fillStyle = '#93C5FD';
    ctx.strokeStyle = '#0F172A';
    ctx.lineWidth = 1.4;
    drawRoundedRect(ctx, -radius * 0.16, -radius * 0.56, radius * 0.72, radius * 0.46, radius * 0.22);
    ctx.fill();
    ctx.stroke();

    // Visor glint
    ctx.fillStyle = 'rgba(255, 255, 255, 0.7)';
    drawRoundedRect(ctx, -radius * 0.04, -radius * 0.49, radius * 0.36, radius * 0.12, radius * 0.06);
    ctx.fill();

    ctx.restore();

    // Nameplate
    if (options.label) {
      ctx.save();
      ctx.font = '700 ' + Math.max(9, Math.round(radius * 0.82)) + 'px -apple-system, BlinkMacSystemFont, sans-serif';
      ctx.textAlign = 'center';
      ctx.textBaseline = 'top';
      var textW = ctx.measureText(options.label).width + 8;
      ctx.fillStyle = options.isImpostorLabel ? 'rgba(239, 68, 68, 0.88)' : 'rgba(9, 14, 28, 0.82)';
      drawRoundedRect(ctx, x - textW / 2, y + radius * 1.15, textW, 14, 5);
      ctx.fill();
      ctx.fillStyle = '#F8FAFC';
      ctx.fillText(options.label, x, y + radius * 1.15 + 2);
      ctx.restore();
    }
  }

  function drawDeadBody(ctx, x, y, radius, colorObj, name) {
    ctx.save();
    ctx.translate(x, y);

    // Pulsing alert halo
    var pulse = 0.5 + 0.5 * Math.sin(performance.now() * 0.008);
    ctx.strokeStyle = 'rgba(255, 92, 122, ' + (0.45 + pulse * 0.45) + ')';
    ctx.lineWidth = 2;
    ctx.beginPath();
    ctx.arc(0, 0, radius * 1.25, 0, Math.PI * 2);
    ctx.stroke();

    // Lower half suit lying sideways
    ctx.fillStyle = colorObj.fill;
    ctx.strokeStyle = '#070B18';
    ctx.lineWidth = 1.6;
    drawRoundedRect(ctx, -radius * 0.65, -radius * 0.28, radius * 1.1, radius * 0.72, radius * 0.3);
    ctx.fill();
    ctx.stroke();

    // Protruding cartoon bone
    ctx.fillStyle = '#F8FAFC';
    ctx.beginPath();
    ctx.rect(radius * 0.28, -radius * 0.14, radius * 0.48, radius * 0.24);
    ctx.arc(radius * 0.76, -radius * 0.14, radius * 0.13, 0, Math.PI * 2);
    ctx.arc(radius * 0.76, radius * 0.10, radius * 0.13, 0, Math.PI * 2);
    ctx.fill();

    ctx.font = '800 9px -apple-system, sans-serif';
    ctx.textAlign = 'center';
    ctx.fillStyle = '#FCA5A5';
    ctx.fillText('KIA ' + name, 0, radius * 0.68);
    ctx.restore();
  }

  function updateAndDrawMap(nowMs, dt) {
    var dims = resizeCanvasToDisplay(el.canvas);
    if (!dims) return;
    var ctx = el.canvas.getContext('2d');
    var w = dims.w;
    var h = dims.h;

    ctx.save();
    ctx.scale(dims.dpr, dims.dpr);
    ctx.clearRect(0, 0, w, h);

    // Subtle flight grid background
    ctx.strokeStyle = 'rgba(79, 140, 255, 0.06)';
    ctx.lineWidth = 1;
    var step = 28;
    for (var gx = step; gx < w; gx += step) {
      ctx.beginPath(); ctx.moveTo(gx, 0); ctx.lineTo(gx, h); ctx.stroke();
    }
    for (var gy = step; gy < h; gy += step) {
      ctx.beginPath(); ctx.moveTo(0, gy); ctx.lineTo(w, gy); ctx.stroke();
    }

    // Aircraft Fuselage / Wings Silhouette
    ctx.save();
    ctx.fillStyle = 'rgba(27, 37, 66, 0.48)';
    ctx.strokeStyle = 'rgba(148, 163, 184, 0.22)';
    ctx.lineWidth = 2;
    ctx.beginPath();
    ctx.moveTo(w * 0.07, h * 0.34);
    ctx.lineTo(w * 0.26, h * 0.34);
    ctx.lineTo(w * 0.38, h * 0.07); // Left wing
    ctx.lineTo(w * 0.54, h * 0.07);
    ctx.lineTo(w * 0.58, h * 0.26);
    ctx.lineTo(w * 0.80, h * 0.28);
    ctx.quadraticCurveTo(w * 0.98, h * 0.50, w * 0.80, h * 0.72); // Nose cone
    ctx.lineTo(w * 0.58, h * 0.74);
    ctx.lineTo(w * 0.54, h * 0.93); // Right wing
    ctx.lineTo(w * 0.38, h * 0.93);
    ctx.lineTo(w * 0.26, h * 0.66);
    ctx.lineTo(w * 0.07, h * 0.66);
    ctx.closePath();
    ctx.fill();
    ctx.stroke();
    ctx.restore();

    var me = getMyPlayer();
    var myRoom = me ? me.room : 'Lounge';
    var alive = me ? Boolean(me.alive) : true;
    var role = (priv && priv.role) || (me && me.role) || 'crewmate';
    var isImp = role === 'impostor';
    var adj = ADJ[myRoom] || [];
    var lightsOut = Boolean(state && state.lightsOut);

    // Corridors
    for (var c = 0; c < CORRIDORS.length; c++) {
      var aName = CORRIDORS[c][0];
      var bName = CORRIDORS[c][1];
      var ra = ROOM_LAYOUT[aName];
      var rb = ROOM_LAYOUT[bName];
      var isReachable = (aName === myRoom && adj.indexOf(bName) >= 0) ||
                        (bName === myRoom && adj.indexOf(aName) >= 0);

      ctx.save();
      ctx.beginPath();
      ctx.moveTo(ra.x * w, ra.y * h);
      ctx.lineTo(rb.x * w, rb.y * h);
      ctx.strokeStyle = isReachable ? 'rgba(0, 212, 170, 0.42)' : 'rgba(100, 116, 139, 0.28)';
      ctx.lineWidth = Math.max(8, Math.min(w, h) * 0.045);
      ctx.lineCap = 'round';
      ctx.stroke();

      ctx.strokeStyle = isReachable ? 'rgba(0, 212, 170, 0.85)' : 'rgba(148, 163, 184, 0.25)';
      ctx.lineWidth = 2;
      ctx.stroke();
      ctx.restore();
    }

    // Vent conduits (shown to Impostors)
    if (isImp) {
      var ventPairs = [['Cockpit', 'Engines'], ['Medbay', 'Cargo']];
      ctx.save();
      ctx.setLineDash([5, 5]);
      ctx.strokeStyle = 'rgba(34, 211, 238, 0.55)';
      ctx.lineWidth = 2;
      for (var vp = 0; vp < ventPairs.length; vp++) {
        var va = ROOM_LAYOUT[ventPairs[vp][0]];
        var vb = ROOM_LAYOUT[ventPairs[vp][1]];
        ctx.beginPath();
        ctx.moveTo(va.x * w, va.y * h);
        ctx.lineTo(vb.x * w, vb.y * h);
        ctx.stroke();
      }
      ctx.restore();
    }

    var tasks = getMyTasks();

    // Draw Rooms
    for (var rIdx = 0; rIdx < ROOMS.length; rIdx++) {
      var rName = ROOMS[rIdx];
      var cfg = ROOM_LAYOUT[rName];
      var rw = cfg.w * w;
      var rh = cfg.h * h;
      var rx = cfg.x * w - rw / 2;
      var ry = cfg.y * h - rh / 2;
      roomRectsPx[rName] = { x: rx, y: ry, w: rw, h: rh, cx: cfg.x * w, cy: cfg.y * h };

      var isHere = rName === myRoom;
      var isAdj = adj.indexOf(rName) >= 0;
      var isHover = hoveredRoom === rName;
      var hasTaskHere = tasks.some(function (t) { return !t.done && t.room === rName; });
      var isFixRoom = lightsOut && (rName === 'Engines' || rName === 'Cargo');

      ctx.save();
      drawRoundedRect(ctx, rx, ry, rw, rh, 12);
      ctx.fillStyle = isHere
        ? 'rgba(30, 58, 138, 0.72)'
        : (isHover && (isAdj || !alive) ? 'rgba(30, 41, 74, 0.92)' : 'rgba(15, 23, 42, 0.90)');
      ctx.fill();

      ctx.lineWidth = isHere ? 2.5 : 1.5;
      if (isFixRoom) {
        var blink = 0.5 + 0.5 * Math.sin(nowMs * 0.008);
        ctx.strokeStyle = 'rgba(255, 182, 72, ' + (0.55 + blink * 0.45) + ')';
      } else if (isHere) {
        ctx.strokeStyle = '#4F8CFF';
      } else if (isAdj || !alive) {
        ctx.strokeStyle = 'rgba(0, 212, 170, 0.55)';
      } else {
        ctx.strokeStyle = 'rgba(148, 163, 184, 0.25)';
      }
      ctx.stroke();

      // Subtle room prop decoration
      ctx.fillStyle = 'rgba(148, 163, 184, 0.14)';
      if (rName === 'Lounge') {
        ctx.beginPath();
        ctx.arc(cfg.x * w, cfg.y * h, Math.min(rw, rh) * 0.20, 0, Math.PI * 2);
        ctx.fill();
        ctx.fillStyle = 'rgba(255, 92, 122, 0.55)';
        ctx.beginPath();
        ctx.arc(cfg.x * w, cfg.y * h, Math.min(rw, rh) * 0.07, 0, Math.PI * 2);
        ctx.fill();
      } else if (rName === 'Medbay') {
        ctx.fillStyle = 'rgba(0, 212, 170, 0.20)';
        drawRoundedRect(ctx, cfg.x * w - rw * 0.16, cfg.y * h - rh * 0.10, rw * 0.32, rh * 0.20, 4);
        ctx.fill();
      }

      // Room Label
      ctx.font = '800 ' + Math.max(10, Math.min(13, Math.round(w * 0.022))) + 'px -apple-system, BlinkMacSystemFont, sans-serif';
      ctx.textAlign = 'center';
      ctx.textBaseline = 'top';
      ctx.fillStyle = isHere ? '#FFFFFF' : '#CBD5E1';
      ctx.fillText(cfg.label, cfg.x * w, ry + 5);

      // Vent grate badge
      if (VENT_LINKS[rName]) {
        ctx.fillStyle = isImp ? 'rgba(34, 211, 238, 0.72)' : 'rgba(100, 116, 139, 0.38)';
        drawRoundedRect(ctx, rx + 5, ry + rh - 11, 12, 6, 2);
        ctx.fill();
      }

      // Task Beacon (!)
      if (hasTaskHere && !isImp) {
        var bPulse = 0.65 + 0.35 * Math.sin(nowMs * 0.007);
        ctx.fillStyle = 'rgba(255, 182, 72, ' + bPulse + ')';
        ctx.beginPath();
        ctx.arc(rx + rw - 11, ry + 11, 7, 0, Math.PI * 2);
        ctx.fill();
        ctx.fillStyle = '#0B1020';
        ctx.font = '900 10px sans-serif';
        ctx.textBaseline = 'middle';
        ctx.fillText('!', rx + rw - 11, ry + 11);
      }

      ctx.restore();
    }

    // Dead Bodies
    if (state && Array.isArray(state.bodies)) {
      var bodyR = Math.max(10, Math.min(w, h) * 0.036);
      for (var bIdx = 0; bIdx < state.bodies.length; bIdx++) {
        var body = state.bodies[bIdx];
        if (body.reported) continue;
        var bRect = roomRectsPx[body.room];
        if (!bRect) continue;
        var bCol = getPlayerColor(body.id, bIdx);
        drawDeadBody(ctx, bRect.cx + (bIdx % 2 === 0 ? -12 : 12), bRect.cy + 10, bodyR, bCol, body.name);
      }
    }

    // Player Sprites with Spring Physics
    var players = (state && Array.isArray(state.players)) ? state.players : [];
    var byRoom = Object.create(null);
    for (var i = 0; i < players.length; i++) {
      var pl = players[i];
      if (!byRoom[pl.room]) byRoom[pl.room] = [];
      byRoom[pl.room].push(pl);
    }

    var spriteRadius = Math.max(10, Math.min(18, Math.min(w, h) * 0.038));
    var myId = getMyId();

    for (var pIdx = 0; pIdx < players.length; pIdx++) {
      var p = players[pIdx];
      // Dead ghosts are visible to other ghosts (or ourselves)
      if (!p.alive && alive && p.id !== myId) continue;

      var rect = roomRectsPx[p.room] || roomRectsPx.Lounge;
      if (!rect) continue;
      var group = byRoom[p.room] || [p];
      var slotIdx = group.indexOf(p);
      var cols = Math.min(3, group.length);
      var row = Math.floor(slotIdx / cols);
      var colIdx = slotIdx % cols;
      var spreadX = (colIdx - (cols - 1) / 2) * (spriteRadius * 2.1);
      var spreadY = (row - 0.15) * (spriteRadius * 2.0) + 6;
      var tx = rect.cx + spreadX;
      var ty = rect.cy + spreadY;

      var sp = sprites[p.id];
      if (!sp) {
        sp = { x: tx, y: ty, vx: 0, vy: 0, bob: Math.random() * 6 };
        sprites[p.id] = sp;
      }

      // Spring integration
      var stiffness = 95;
      var damping = 15;
      var ax = (tx - sp.x) * stiffness - sp.vx * damping;
      var ay = (ty - sp.y) * stiffness - sp.vy * damping;
      sp.vx += ax * dt;
      sp.vy += ay * dt;
      sp.x += sp.vx * dt;
      sp.y += sp.vy * dt;

      var speed = Math.hypot(sp.vx, sp.vy);
      if (speed > 8) {
        sp.bob += dt * 16;
      } else {
        sp.bob *= 0.9;
      }

      // If lightsOut and crewmate alive, obscure far rooms slightly
      if (lightsOut && !isImp && alive && p.room !== myRoom) {
        continue;
      }

      var pColor = getPlayerColor(p.id, pIdx);
      var isKnownImp = isImp && (p.id === myId || isFellowImpostor(p));
      drawBeanAstronaut(ctx, sp.x, sp.y, spriteRadius, pColor, {
        bob: sp.bob,
        ghost: !p.alive,
        isMe: p.id === myId,
        label: p.name,
        isImpostorLabel: isKnownImp
      });
    }

    // Sabotage Lights Darkness Mask (around non-local rooms)
    if (lightsOut && !isImp && alive && roomRectsPx[myRoom]) {
      var mr = roomRectsPx[myRoom];
      var grad = ctx.createRadialGradient(mr.cx, mr.cy, Math.max(mr.w, mr.h) * 0.55, mr.cx, mr.cy, Math.max(w, h) * 0.65);
      grad.addColorStop(0, 'rgba(5, 8, 18, 0)');
      grad.addColorStop(1, 'rgba(5, 8, 18, 0.72)');
      ctx.fillStyle = grad;
      ctx.fillRect(0, 0, w, h);
    }

    ctx.restore();
  }

  // ---------------------------------------------------------------------------
  // Airlock Ejection Starfield Animation
  // ---------------------------------------------------------------------------
  function startEjectAnimation() {
    ejectAnim.active = true;
    ejectAnim.startMs = performance.now();
    ejectAnim.stars = [];
    for (var i = 0; i < 75; i++) {
      ejectAnim.stars.push({
        x: Math.random(),
        y: Math.random(),
        z: 0.3 + Math.random() * 0.7,
        s: 1 + Math.random() * 2.2
      });
    }
  }

  function drawEjectFrame(nowMs, dt) {
    if (!ejectAnim.active) return;
    var dims = resizeCanvasToDisplay(el.ejectCanvas);
    if (!dims) return;
    var ctx = el.ejectCanvas.getContext('2d');
    var w = dims.w;
    var h = dims.h;

    ctx.save();
    ctx.scale(dims.dpr, dims.dpr);
    ctx.fillStyle = '#040712';
    ctx.fillRect(0, 0, w, h);

    // Drifting stars
    for (var i = 0; i < ejectAnim.stars.length; i++) {
      var st = ejectAnim.stars[i];
      st.x -= dt * 0.14 * st.z;
      if (st.x < 0) st.x += 1;
      ctx.fillStyle = 'rgba(248, 250, 252, ' + (0.35 + st.z * 0.65) + ')';
      ctx.beginPath();
      ctx.arc(st.x * w, st.y * h, st.s, 0, Math.PI * 2);
      ctx.fill();
    }

    if (state && state.ejectedId) {
      var elapsed = (nowMs - ejectAnim.startMs) / 1000;
      var t = Math.min(1, elapsed / 3.6);
      var bx = -40 + (w + 80) * t;
      var by = h * 0.42 + Math.sin(t * 5) * 18;
      var angle = elapsed * 2.8;
      var col = getPlayerColor(state.ejectedId, 0);

      ctx.save();
      ctx.translate(bx, by);
      ctx.rotate(angle);
      drawBeanAstronaut(ctx, 0, 0, 26, col, { ghost: false, isMe: false });
      ctx.restore();
    }
    ctx.restore();
  }

  function getMeetingTimeLeft() {
    if (!state || state.phase !== 'meeting') return 0;
    var elapsed = (performance.now() - meetingTimeSyncedAt) / 1000;
    return Math.max(0, Math.ceil(meetingTimeBase - elapsed));
  }

  // Main Animation Loop
  var lastFrameMs = performance.now();
  var lastCdUiMs = 0;
  function mainLoop(nowMs) {
    var dt = Math.min(0.05, Math.max(0.001, (nowMs - lastFrameMs) / 1000));
    lastFrameMs = nowMs;

    if (state && state.phase === 'eject') {
      drawEjectFrame(nowMs, dt);
    } else {
      updateAndDrawMap(nowMs, dt);
    }

    if (nowMs - lastCdUiMs > 200) {
      lastCdUiMs = nowMs;
      if (state && state.phase === 'playing' && priv && priv.role === 'impostor') {
        renderActions();
      } else if (state && state.phase === 'meeting') {
        var tLeft = getMeetingTimeLeft();
        el.meetingTime.textContent = tLeft + 's';
        el.meetingTimerFill.style.width = Math.min(100, Math.round((tLeft / 35) * 100)) + '%';
      }
    }
    requestAnimationFrame(mainLoop);
  }
  requestAnimationFrame(mainLoop);

  // ---------------------------------------------------------------------------
  // Pointer & UI Event Wiring
  // ---------------------------------------------------------------------------
  function hitTestRoom(clientX, clientY) {
    var rect = el.canvas.getBoundingClientRect();
    var px = clientX - rect.left;
    var py = clientY - rect.top;
    for (var i = 0; i < ROOMS.length; i++) {
      var r = ROOMS[i];
      var box = roomRectsPx[r];
      if (!box) continue;
      if (px >= box.x && px <= box.x + box.w && py >= box.y && py <= box.y + box.h) {
        return r;
      }
    }
    return null;
  }

  el.canvas.addEventListener('pointermove', function (ev) {
    hoveredRoom = hitTestRoom(ev.clientX, ev.clientY);
  });
  el.canvas.addEventListener('pointerleave', function () {
    hoveredRoom = null;
  });
  el.canvas.addEventListener('click', function (ev) {
    var targetRoom = hitTestRoom(ev.clientX, ev.clientY);
    if (targetRoom) moveToRoom(targetRoom);
  });

  el.roomPills.addEventListener('click', function (ev) {
    var btn = ev.target.closest('button[data-room]');
    if (!btn) return;
    moveToRoom(btn.getAttribute('data-room'));
  });

  el.btnTask.addEventListener('click', function () {
    var me = getMyPlayer();
    if (!me) return;
    var task = getUndoneTaskInRoom(me.room);
    if (task) {
      AirMeshParty.playSfx('tap');
      openTaskModal(task);
    }
  });

  el.taskCloseBtn.addEventListener('click', closeTaskModal);

  el.btnFix.addEventListener('click', function () {
    AirMeshParty.sendAction('fix_sabotage', {});
    AirMeshParty.playSfx('perfect');
    AirMeshParty.haptic(false);
  });

  el.btnReport.addEventListener('click', function () {
    AirMeshParty.sendAction('report', {});
    AirMeshParty.playSfx('hit');
    AirMeshParty.haptic(true);
  });

  el.btnEmergency.addEventListener('click', function () {
    emergencyUsedLocal = true;
    AirMeshParty.sendAction('emergency', {});
    AirMeshParty.playSfx('hit');
    AirMeshParty.haptic(true);
    renderActions();
  });

  el.btnKill.addEventListener('click', function () {
    var me = getMyPlayer();
    if (!me) return;
    var targets = getKillTargetsInRoom(me.room);
    if (!targets.length) return;
    var tid = selectedKillTargetId || targets[0].id;
    AirMeshParty.sendAction('kill', { targetId: tid });
    AirMeshParty.playSfx('explode');
    AirMeshParty.haptic(true);
  });

  el.killTargets.addEventListener('click', function (ev) {
    var btn = ev.target.closest('button[data-kill-id]');
    if (!btn) return;
    selectedKillTargetId = btn.getAttribute('data-kill-id');
    AirMeshParty.sendAction('kill', { targetId: selectedKillTargetId });
    AirMeshParty.playSfx('explode');
    AirMeshParty.haptic(true);
  });

  el.btnVent.addEventListener('click', function () {
    AirMeshParty.sendAction('vent', {});
    AirMeshParty.playSfx('tap');
    AirMeshParty.haptic(false);
  });

  el.btnSabotage.addEventListener('click', function () {
    AirMeshParty.sendAction('sabotage', {});
    AirMeshParty.playSfx('hit');
    AirMeshParty.haptic(true);
  });

  // Meeting Votes & Chat
  el.meetingVoteGrid.addEventListener('click', function (ev) {
    var btn = ev.target.closest('button[data-vote-id]');
    if (!btn || btn.disabled) return;
    var tid = btn.getAttribute('data-vote-id');
    myLocalVote = tid;
    AirMeshParty.sendAction('vote', { targetId: tid });
    AirMeshParty.playSfx('tap');
    AirMeshParty.haptic(false);
    renderMeeting();
  });

  el.btnSkipVote.addEventListener('click', function () {
    if (el.btnSkipVote.disabled) return;
    myLocalVote = 'skip';
    AirMeshParty.sendAction('vote', { targetId: 'skip' });
    AirMeshParty.playSfx('tap');
    AirMeshParty.haptic(false);
    renderMeeting();
  });

  el.meetingChatForm.addEventListener('submit', function (ev) {
    ev.preventDefault();
    var text = (el.meetingChatInput.value || '').trim();
    if (!text) return;
    el.meetingChatInput.value = '';
    AirMeshParty.sendAction('chat', { text: text });
    AirMeshParty.playSfx('tap');
  });

  el.quickChats.addEventListener('click', function (ev) {
    var btn = ev.target.closest('button[data-msg]');
    if (!btn) return;
    AirMeshParty.sendAction('chat', { text: btn.getAttribute('data-msg') });
    AirMeshParty.playSfx('tap');
  });

  el.btnPlayAgain.addEventListener('click', function () {
    AirMeshParty.restartGame();
  });

  el.btnExitMatch.addEventListener('click', function () {
    AirMeshParty.exitGame();
  });
})();
