/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function (global) {
  'use strict';

  var SWATCH_COLORS = [
    '#FFFFFF',
    '#FF5C7A',
    '#FF8A3D',
    '#FFB648',
    '#00D4AA',
    '#4F8CFF',
    '#A855F7',
    '#A3E635'
  ];

  var ERASER_BG = '#0E162B';

  var el = {
    roundPill: document.getElementById('sr-round-pill'),
    drawerPill: document.getElementById('sr-drawer-pill'),
    scorePill: document.getElementById('sr-score-pill'),
    timerPill: document.getElementById('sr-timer-pill'),
    timerFill: document.getElementById('sr-timer-fill'),
    wordTag: document.getElementById('sr-word-tag'),
    wordSlots: document.getElementById('sr-word-slots'),
    wordLen: document.getElementById('sr-word-len'),
    playersStrip: document.getElementById('sr-players-strip'),
    playersSide: document.getElementById('sr-players-side'),
    guessedCount: document.getElementById('sr-guessed-count'),
    canvasWrap: document.getElementById('sr-canvas-wrap'),
    canvas: document.getElementById('sr-canvas'),
    canvasBadge: document.getElementById('sr-canvas-badge'),
    celebrateBanner: document.getElementById('sr-celebrate-banner'),
    toolbar: document.getElementById('sr-toolbar'),
    swatches: document.getElementById('sr-swatches'),
    sizes: document.getElementById('sr-sizes'),
    eraserBtn: document.getElementById('sr-eraser-btn'),
    clearBtn: document.getElementById('sr-clear-btn'),
    chatLog: document.getElementById('sr-chat-log'),
    guessForm: document.getElementById('sr-guess-form'),
    guessInput: document.getElementById('sr-guess-input'),
    guessBtn: document.getElementById('sr-guess-btn'),
    roundOverlay: document.getElementById('sr-round-overlay'),
    roundOverTag: document.getElementById('sr-round-over-tag'),
    revealWord: document.getElementById('sr-reveal-word'),
    roundScores: document.getElementById('sr-round-scores'),
    roundNext: document.getElementById('sr-round-next'),
    gameoverOverlay: document.getElementById('sr-gameover-overlay'),
    winnerTitle: document.getElementById('sr-winner-title'),
    podium: document.getElementById('sr-podium'),
    finalScores: document.getElementById('sr-final-scores'),
    playAgainBtn: document.getElementById('sr-play-again-btn'),
    exitBtn: document.getElementById('sr-exit-btn')
  };

  var ctx2d = el.canvas.getContext('2d');

  var app = {
    state: null,
    priv: null,
    secretWord: '',
    maxTimeSec: 60,
    lastRoundKey: '',
    syncedRoundKey: '',
    prevGuessed: false,
    prevScore: 0,
    lastPhase: '',
    resultRecorded: false,
    celebrateTimer: null,

    // Canvas & Brush state
    canvasCssW: 0,
    canvasCssH: 0,
    dpr: 1,
    color: '#FFFFFF',
    brushSize: 6,
    eraser: false,
    strokesHistory: [],
    sentStrokeIds: new Set(),
    strokeSeq: 0,
    activePointerId: null,
    activeStroke: null,
    lastSentIdx: 0,
    lastStreamAt: 0,

    // Chat state
    chatMessages: [],
    seenChatIds: new Set(),
    lastChatRenderHash: ''
  };

  function myPeerId() {
    return AirMeshParty.getPeerId();
  }

  function isDrawerNow() {
    var st = app.state;
    if (!st) return false;
    if (st.drawerId && st.drawerId === myPeerId()) return true;
    return Boolean(app.priv && app.priv.role === 'drawer');
  }

  function hasGuessedNow() {
    var st = app.state;
    var pid = myPeerId();
    if (st && Array.isArray(st.guessedIds) && st.guessedIds.indexOf(pid) >= 0) return true;
    return Boolean(app.priv && app.priv.guessedCorrect);
  }

  function maxRoundSeconds(diff) {
    if (diff === 0) return 70;
    if (diff === 2) return 50;
    if (diff === 3) return 40;
    return 60;
  }

  // ---------------------------------------------------------------------------
  // Canvas Sizing & Stroke Rendering
  // ---------------------------------------------------------------------------
  function resizeCanvas() {
    var rect = el.canvasWrap.getBoundingClientRect();
    var w = Math.floor(rect.width);
    var h = Math.floor(rect.height);
    if (w < 10 || h < 10) return;

    var dpr = Math.min(global.devicePixelRatio || 1, 2.5);
    if (w === app.canvasCssW && h === app.canvasCssH && dpr === app.dpr) return;

    app.canvasCssW = w;
    app.canvasCssH = h;
    app.dpr = dpr;

    el.canvas.width = Math.max(1, Math.round(w * dpr));
    el.canvas.height = Math.max(1, Math.round(h * dpr));
    ctx2d.setTransform(dpr, 0, 0, dpr, 0, 0);

    redrawAllStrokes();
  }

  function clearCanvasSurface() {
    if (app.canvasCssW <= 0 || app.canvasCssH <= 0) return;
    ctx2d.save();
    ctx2d.setTransform(app.dpr, 0, 0, app.dpr, 0, 0);
    ctx2d.clearRect(0, 0, app.canvasCssW, app.canvasCssH);
    ctx2d.restore();
  }

  function strokeWidthPx(rawSize) {
    var w = app.canvasCssW || 320;
    var h = app.canvasCssH || 240;
    var scale = Math.max(220, Math.min(w, h)) / 340;
    var base = Number(rawSize) || 5;
    return Math.max(1.5, base * scale);
  }

  function drawStroke(stroke) {
    if (!stroke || !Array.isArray(stroke.points) || stroke.points.length === 0) return;
    if (app.canvasCssW <= 0 || app.canvasCssH <= 0) return;

    var pts = stroke.points;
    var w = app.canvasCssW;
    var h = app.canvasCssH;
    var isErase = Boolean(stroke.eraser) || (typeof stroke.color === 'string' && stroke.color.toUpperCase() === ERASER_BG);
    var lw = strokeWidthPx(stroke.size || (isErase ? 18 : 5));

    ctx2d.save();
    ctx2d.setTransform(app.dpr, 0, 0, app.dpr, 0, 0);
    ctx2d.lineCap = 'round';
    ctx2d.lineJoin = 'round';
    ctx2d.lineWidth = lw;

    if (isErase) {
      ctx2d.globalCompositeOperation = 'destination-out';
      ctx2d.strokeStyle = 'rgba(0,0,0,1)';
      ctx2d.fillStyle = 'rgba(0,0,0,1)';
    } else {
      ctx2d.globalCompositeOperation = 'source-over';
      ctx2d.strokeStyle = stroke.color || '#FFFFFF';
      ctx2d.fillStyle = stroke.color || '#FFFFFF';
    }

    if (pts.length === 1) {
      var sx = Number(pts[0].x) * w;
      var sy = Number(pts[0].y) * h;
      ctx2d.beginPath();
      ctx2d.arc(sx, sy, lw * 0.5, 0, Math.PI * 2);
      ctx2d.fill();
      ctx2d.restore();
      return;
    }

    ctx2d.beginPath();
    var p0x = Number(pts[0].x) * w;
    var p0y = Number(pts[0].y) * h;
    ctx2d.moveTo(p0x, p0y);

    if (pts.length === 2) {
      ctx2d.lineTo(Number(pts[1].x) * w, Number(pts[1].y) * h);
    } else {
      for (var i = 1; i < pts.length - 1; i++) {
        var cx = Number(pts[i].x) * w;
        var cy = Number(pts[i].y) * h;
        var nx = Number(pts[i + 1].x) * w;
        var ny = Number(pts[i + 1].y) * h;
        ctx2d.quadraticCurveTo(cx, cy, (cx + nx) * 0.5, (cy + ny) * 0.5);
      }
      var last = pts[pts.length - 1];
      ctx2d.lineTo(Number(last.x) * w, Number(last.y) * h);
    }

    ctx2d.stroke();
    ctx2d.restore();
  }

  function redrawAllStrokes() {
    clearCanvasSurface();
    for (var i = 0; i < app.strokesHistory.length; i++) {
      drawStroke(app.strokesHistory[i]);
    }
    if (app.activeStroke) {
      drawStroke(app.activeStroke);
    }
  }

  // ---------------------------------------------------------------------------
  // Pointer Input & Real-Time Stroke Streaming
  // ---------------------------------------------------------------------------
  function normalizedPoint(ev) {
    var rect = el.canvas.getBoundingClientRect();
    var rw = Math.max(1, rect.width);
    var rh = Math.max(1, rect.height);
    var nx = Math.max(0, Math.min(1, (ev.clientX - rect.left) / rw));
    var ny = Math.max(0, Math.min(1, (ev.clientY - rect.top) / rh));
    return {
      x: Math.round(nx * 10000) / 10000,
      y: Math.round(ny * 10000) / 10000
    };
  }

  function emitStrokeChunk(pointsSlice, strokeMeta) {
    if (!pointsSlice || pointsSlice.length === 0) return;
    var sid = myPeerId() + '-' + (++app.strokeSeq);
    app.sentStrokeIds.add(sid);
    if (app.sentStrokeIds.size > 800) {
      app.sentStrokeIds.clear();
      app.sentStrokeIds.add(sid);
    }
    var payloadStroke = {
      sid: sid,
      from: myPeerId(),
      color: strokeMeta.color,
      size: strokeMeta.size,
      eraser: strokeMeta.eraser,
      points: pointsSlice
    };
    app.strokesHistory.push(payloadStroke);
    AirMeshParty.sendAction('stroke', { stroke: payloadStroke });
  }

  function onPointerDown(ev) {
    if (!app.state || app.state.phase !== 'drawing' || !isDrawerNow()) return;
    if (ev.button !== undefined && ev.button !== 0) return;
    if (app.activePointerId !== null) return;

    resizeCanvas();
    app.activePointerId = ev.pointerId;
    try { el.canvas.setPointerCapture(ev.pointerId); } catch (_e) {}

    var pt = normalizedPoint(ev);
    var sizeVal = app.eraser ? 18 : app.brushSize;
    var colorVal = app.eraser ? ERASER_BG : app.color;

    app.activeStroke = {
      color: colorVal,
      size: sizeVal,
      eraser: app.eraser,
      points: [pt]
    };
    app.lastSentIdx = 0;
    app.lastStreamAt = performance.now();

    drawStroke(app.activeStroke);
    ev.preventDefault();
  }

  function onPointerMove(ev) {
    if (app.activePointerId === null || ev.pointerId !== app.activePointerId || !app.activeStroke) return;
    if (!app.state || app.state.phase !== 'drawing' || !isDrawerNow()) {
      finishActiveStroke();
      return;
    }

    var pt = normalizedPoint(ev);
    var pts = app.activeStroke.points;
    var prev = pts[pts.length - 1];
    var dx = pt.x - prev.x;
    var dy = pt.y - prev.y;
    if (dx * dx + dy * dy < 0.000012) return;

    pts.push(pt);
    // Draw incremental tail smoothly locally
    var tailStart = Math.max(0, pts.length - 3);
    drawStroke({
      color: app.activeStroke.color,
      size: app.activeStroke.size,
      eraser: app.activeStroke.eraser,
      points: pts.slice(tailStart)
    });

    var now = performance.now();
    if (now - app.lastStreamAt >= 68 && pts.length - app.lastSentIdx >= 3) {
      var chunk = pts.slice(app.lastSentIdx);
      emitStrokeChunk(chunk, app.activeStroke);
      app.lastSentIdx = pts.length - 1;
      app.lastStreamAt = now;
    }
    ev.preventDefault();
  }

  function finishActiveStroke() {
    if (!app.activeStroke) return;
    var pts = app.activeStroke.points;
    if (pts.length > app.lastSentIdx) {
      emitStrokeChunk(pts.slice(app.lastSentIdx), app.activeStroke);
    } else if (pts.length === 1 && app.lastSentIdx === 0) {
      emitStrokeChunk(pts.slice(0, 1), app.activeStroke);
    }
    app.activeStroke = null;
    app.activePointerId = null;
    app.lastSentIdx = 0;
  }

  function onPointerUp(ev) {
    if (app.activePointerId === null || ev.pointerId !== app.activePointerId) return;
    try { el.canvas.releasePointerCapture(ev.pointerId); } catch (_e) {}
    finishActiveStroke();
  }

  // ---------------------------------------------------------------------------
  // Toolbar & Controls
  // ---------------------------------------------------------------------------
  function buildSwatches() {
    var html = '';
    for (var i = 0; i < SWATCH_COLORS.length; i++) {
      var c = SWATCH_COLORS[i];
      var active = (!app.eraser && app.color === c) ? ' active' : '';
      html += '<button class="sr-swatch' + active + '" data-color="' + c + '" type="button" ' +
        'style="background:' + c + '" aria-label="Color ' + c + '"></button>';
    }
    el.swatches.innerHTML = html;
  }

  function updateToolbarSelection() {
    var btns = el.swatches.querySelectorAll('.sr-swatch');
    for (var i = 0; i < btns.length; i++) {
      var c = btns[i].getAttribute('data-color');
      btns[i].classList.toggle('active', !app.eraser && c === app.color);
    }
    var sizeBtns = el.sizes.querySelectorAll('.sr-size-btn');
    for (var j = 0; j < sizeBtns.length; j++) {
      var sz = Number(sizeBtns[j].getAttribute('data-size'));
      sizeBtns[j].classList.toggle('active', sz === app.brushSize);
    }
    el.eraserBtn.classList.toggle('active', app.eraser);
    el.eraserBtn.setAttribute('aria-pressed', app.eraser ? 'true' : 'false');
  }

  function initControls() {
    buildSwatches();
    updateToolbarSelection();

    el.swatches.addEventListener('click', function (ev) {
      var btn = ev.target.closest('.sr-swatch');
      if (!btn) return;
      app.color = btn.getAttribute('data-color') || '#FFFFFF';
      app.eraser = false;
      updateToolbarSelection();
      AirMeshParty.playSfx('tap');
    });

    el.sizes.addEventListener('click', function (ev) {
      var btn = ev.target.closest('.sr-size-btn');
      if (!btn) return;
      app.brushSize = Number(btn.getAttribute('data-size')) || 6;
      app.eraser = false;
      updateToolbarSelection();
      AirMeshParty.playSfx('tap');
    });

    el.eraserBtn.addEventListener('click', function () {
      app.eraser = !app.eraser;
      updateToolbarSelection();
      AirMeshParty.playSfx('tap');
    });

    el.clearBtn.addEventListener('click', function () {
      if (!app.state || app.state.phase !== 'drawing' || !isDrawerNow()) return;
      app.activeStroke = null;
      app.activePointerId = null;
      app.strokesHistory = [];
      clearCanvasSurface();
      AirMeshParty.sendAction('clear');
      AirMeshParty.playSfx('tap');
      AirMeshParty.haptic(false);
    });

    el.canvas.addEventListener('pointerdown', onPointerDown);
    el.canvas.addEventListener('pointermove', onPointerMove);
    el.canvas.addEventListener('pointerup', onPointerUp);
    el.canvas.addEventListener('pointercancel', onPointerUp);

    el.guessForm.addEventListener('submit', function (ev) {
      ev.preventDefault();
      var txt = (el.guessInput.value || '').trim();
      if (!txt) return;
      el.guessInput.value = '';
      AirMeshParty.sendAction('guess', { text: txt });
    });

    el.playAgainBtn.addEventListener('click', function () {
      AirMeshParty.playSfx('tap');
      AirMeshParty.restartGame();
    });

    el.exitBtn.addEventListener('click', function () {
      AirMeshParty.exitGame();
    });

    if (typeof ResizeObserver === 'function') {
      var ro = new ResizeObserver(function () {
        resizeCanvas();
      });
      ro.observe(el.canvasWrap);
    }
    global.addEventListener('resize', resizeCanvas);
  }

  // ---------------------------------------------------------------------------
  // Celebration Banner
  // ---------------------------------------------------------------------------
  function triggerSpeedCelebration(pts) {
    AirMeshParty.playSfx('coin');
    AirMeshParty.haptic(false);
    var msg = pts > 0 ? ('+' + pts + ' SPEED BONUS!') : 'NICE GUESS!';
    el.celebrateBanner.textContent = msg;
    el.celebrateBanner.classList.remove('hidden');
    if (app.celebrateTimer) clearTimeout(app.celebrateTimer);
    app.celebrateTimer = setTimeout(function () {
      el.celebrateBanner.classList.add('hidden');
    }, 2600);
  }

  // ---------------------------------------------------------------------------
  // UI Rendering
  // ---------------------------------------------------------------------------
  function mergeChatEntries(list) {
    if (!Array.isArray(list)) return;
    var added = false;
    for (var i = 0; i < list.length; i++) {
      var item = list[i];
      if (!item || typeof item !== 'object') continue;
      var cid = item.id != null ? String(item.id) : ('msg-' + i + '-' + (item.text || ''));
      if (!app.seenChatIds.has(cid)) {
        app.seenChatIds.add(cid);
        app.chatMessages.push(item);
        added = true;
      }
    }
    if (added) {
      app.chatMessages.sort(function (a, b) { return (a.id || 0) - (b.id || 0); });
      if (app.chatMessages.length > 60) {
        app.chatMessages = app.chatMessages.slice(app.chatMessages.length - 60);
      }
      renderChat();
    }
  }

  function renderChat() {
    var html = '';
    for (var i = 0; i < app.chatMessages.length; i++) {
      var m = app.chatMessages[i];
      var cls = 'sr-chat-msg am-chat-msg';
      if (m.correct) cls += ' correct';
      else if (m.system) cls += ' system';
      if (m.system) {
        html += '<div class="' + cls + '">' +
          AirMeshParty.escapeHtml(m.senderName ? (m.senderName + ': ' + (m.text || '')) : (m.text || '')) +
          '</div>';
      } else {
        html += '<div class="' + cls + '"><span class="sr-chat-sender">' +
          AirMeshParty.escapeHtml(m.senderName || 'Player') + ':</span>' +
          AirMeshParty.escapeHtml(m.text || '') + '</div>';
      }
    }
    var hash = html.length + ':' + (app.chatMessages.length ? app.chatMessages[app.chatMessages.length - 1].id : 0);
    if (hash === app.lastChatRenderHash) return;
    app.lastChatRenderHash = hash;
    el.chatLog.innerHTML = html || '<div class="sr-chat-msg am-chat-msg system">Guesses &amp; hints appear here…</div>';
    el.chatLog.scrollTop = el.chatLog.scrollHeight;
  }

  function renderWordHint(st, isDrawer, guessed) {
    var phase = st.phase;
    if (phase === 'round_end' || phase === 'gameover') {
      var rev = (st.revealedWord || app.secretWord || '').toUpperCase();
      el.wordTag.textContent = 'WORD';
      el.wordTag.className = 'sr-word-tag is-solved';
      el.wordSlots.innerHTML = '<span class="sr-secret-word is-solved">' + AirMeshParty.escapeHtml(rev || '—') + '</span>';
      el.wordLen.classList.add('hidden');
      return;
    }

    if ((isDrawer || guessed) && app.secretWord) {
      el.wordTag.textContent = isDrawer ? 'DRAW' : 'SOLVED';
      el.wordTag.className = 'sr-word-tag ' + (isDrawer ? 'is-drawer' : 'is-solved');
      el.wordSlots.innerHTML = '<span class="sr-secret-word' + (isDrawer ? '' : ' is-solved') + '">' +
        AirMeshParty.escapeHtml(app.secretWord.toUpperCase()) + '</span>';
      el.wordLen.textContent = String(app.secretWord.length);
      el.wordLen.classList.remove('hidden');
      return;
    }

    el.wordTag.textContent = 'HINT';
    el.wordTag.className = 'sr-word-tag';
    var masked = st.maskedWord || '';
    var tokens = masked ? masked.split(' ') : [];
    var slotsHtml = '';
    for (var i = 0; i < tokens.length; i++) {
      var ch = tokens[i];
      var revealed = ch !== '_';
      slotsHtml += '<span class="sr-letter-slot' + (revealed ? ' revealed' : '') + '">' +
        (revealed ? AirMeshParty.escapeHtml(ch) : '&nbsp;') + '</span>';
    }
    el.wordSlots.innerHTML = slotsHtml || '<span class="sr-letter-slot">&nbsp;</span>';
    if (st.wordLength) {
      el.wordLen.textContent = String(st.wordLength);
      el.wordLen.classList.remove('hidden');
    } else {
      el.wordLen.classList.add('hidden');
    }
  }

  function renderPlayers(st) {
    var players = Array.isArray(st.players) ? st.players : [];
    var guessedSet = Array.isArray(st.guessedIds) ? st.guessedIds : [];
    var pid = myPeerId();

    var stripHtml = '';
    var sideHtml = '';
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      var isMe = p.id === pid;
      var isD = p.id === st.drawerId;
      var isG = guessedSet.indexOf(p.id) >= 0;
      var prefix = isD ? '✏️ ' : (isG ? '✓ ' : '');
      var suffix = isMe ? ' (You)' : '';

      var pillCls = 'sr-p-pill' + (isMe ? ' is-me' : '') + (isD ? ' is-drawer' : '') + (isG ? ' is-guessed' : '');
      stripHtml += '<li class="' + pillCls + '">' +
        '<span>' + prefix + AirMeshParty.escapeHtml(p.name) + AirMeshParty.escapeHtml(suffix) + '</span>' +
        '<span class="sr-p-pts">' + (p.score || 0) + '</span>' +
        '</li>';

      var sideCls = 'sr-side-p-row' + (isMe ? ' is-me' : '') + (isD ? ' is-drawer' : '') + (isG ? ' is-guessed' : '');
      sideHtml += '<li class="' + sideCls + '">' +
        '<span class="sr-side-p-name">' + prefix + AirMeshParty.escapeHtml(p.name) + AirMeshParty.escapeHtml(suffix) + '</span>' +
        '<span class="sr-p-pts">' + (p.score || 0) + '</span>' +
        '</li>';
    }
    el.playersStrip.innerHTML = stripHtml;
    el.playersSide.innerHTML = sideHtml;

    var nonDrawers = Math.max(0, players.length - (st.drawerId ? 1 : 0));
    el.guessedCount.textContent = guessedSet.length + '/' + nonDrawers + ' guessed';
  }

  function renderScoreList(targetUl, players) {
    var pid = myPeerId();
    var sorted = players.slice().sort(function (a, b) { return (b.score || 0) - (a.score || 0); });
    var html = '';
    for (var i = 0; i < sorted.length; i++) {
      var p = sorted[i];
      var cls = 'sr-score-row' + (p.id === pid ? ' is-me' : '');
      var mark = (i === 0 ? '👑 ' : ('#' + (i + 1) + ' '));
      var meTag = p.id === pid ? ' (You)' : '';
      html += '<li class="' + cls + '">' +
        '<span>' + mark + AirMeshParty.escapeHtml(p.name) + AirMeshParty.escapeHtml(meTag) + '</span>' +
        '<span class="sr-score-val">' + (p.score || 0) + '</span>' +
        '</li>';
    }
    targetUl.innerHTML = html;
  }

  function renderGameoverPodium(players) {
    var sorted = players.slice().sort(function (a, b) { return (b.score || 0) - (a.score || 0); });
    var top3 = sorted.slice(0, 3);
    // Display podium order: 2nd, 1st, 3rd when 3+ players
    var order = top3.length >= 3 ? [1, 0, 2] : (top3.length === 2 ? [0, 1] : [0]);
    var medals = ['🥇', '🥈', '🥉'];
    var html = '';
    for (var i = 0; i < order.length; i++) {
      var rankIdx = order[i];
      var p = top3[rankIdx];
      if (!p) continue;
      html += '<div class="sr-podium-slot rank-' + (rankIdx + 1) + '">' +
        '<div class="sr-podium-medal">' + medals[rankIdx] + '</div>' +
        '<div class="sr-podium-name">' + AirMeshParty.escapeHtml(p.name) + '</div>' +
        '<div class="sr-podium-pts">' + (p.score || 0) + ' pts</div>' +
        '</div>';
    }
    el.podium.innerHTML = html;
    renderScoreList(el.finalScores, players);
  }

  function renderState() {
    var st = app.state;
    if (!st) return;

    var pid = myPeerId();
    var players = Array.isArray(st.players) ? st.players : [];
    var me = null;
    for (var i = 0; i < players.length; i++) {
      if (players[i].id === pid) { me = players[i]; break; }
    }
    var myScore = me ? (me.score || 0) : 0;
    var isDrawer = isDrawerNow();
    var guessed = hasGuessedNow();

    // Reset match-scoped chat & result flag when a new match starts
    if ((app.lastPhase === 'gameover' && st.phase === 'drawing') || st.phase === 'waiting') {
      app.chatMessages = [];
      app.seenChatIds.clear();
      app.lastChatRenderHash = '';
      app.lastRoundKey = '';
      app.syncedRoundKey = '';
    }
    if (st.phase === 'drawing' || st.phase === 'waiting') {
      app.resultRecorded = false;
    }
    app.lastPhase = st.phase || '';

    // Detect round change -> reset local round tracking & private secret word cache
    var roundKey = String(st.round || 0) + ':' + String(st.drawerId || '');
    if (st.phase === 'drawing' && roundKey !== app.lastRoundKey) {
      app.lastRoundKey = roundKey;
      app.secretWord = (app.priv && app.priv.secretWord && app.priv.secretWord.length === st.wordLength)
        ? app.priv.secretWord
        : '';
      app.prevGuessed = false;
      app.activeStroke = null;
      app.activePointerId = null;
      app.strokesHistory = [];
      app.sentStrokeIds.clear();
      app.syncedRoundKey = '';
      clearCanvasSurface();
    }

    // Hydrate strokes snapshot on late join or catch-up
    if (st.phase === 'drawing' || st.phase === 'round_end') {
      var serverStrokes = Array.isArray(st.strokes) ? st.strokes : [];
      if (app.syncedRoundKey !== roundKey) {
        app.syncedRoundKey = roundKey;
        if (serverStrokes.length > 0) {
          resizeCanvas();
          app.strokesHistory = serverStrokes.slice();
          redrawAllStrokes();
        }
      } else if (!app.activeStroke && !isDrawer && serverStrokes.length > app.strokesHistory.length) {
        resizeCanvas();
        var missing = serverStrokes.slice(app.strokesHistory.length);
        for (var k = 0; k < missing.length; k++) {
          app.strokesHistory.push(missing[k]);
          drawStroke(missing[k]);
        }
      }
    }

    // Detect my speed-bonus guess transition
    if (st.phase === 'drawing' && !isDrawer && guessed && !app.prevGuessed) {
      app.prevGuessed = true;
      var delta = Math.max(0, myScore - app.prevScore);
      triggerSpeedCelebration(delta || (100 + (st.timeLeft || 0) * 6));
    }
    app.prevScore = myScore;

    // Header HUD
    el.roundPill.textContent = 'R' + (st.round || 1) + '/' + (st.totalRounds || 1);
    el.drawerPill.textContent = isDrawer ? '✏️ You are drawing' : ('🎨 ' + (st.drawerName || 'Drawer'));
    el.drawerPill.className = 'am-chip ' + (isDrawer ? 'am-chip-warn' : 'am-chip-muted');
    el.scorePill.textContent = '★ ' + myScore;

    // Timer
    var maxSec = maxRoundSeconds(st.difficulty);
    app.maxTimeSec = maxSec;
    var tl = Math.max(0, Number(st.timeLeft) || 0);
    var pct = st.phase === 'drawing' ? Math.max(0, Math.min(100, (tl / maxSec) * 100)) : 0;
    el.timerPill.textContent = tl + 's';
    el.timerFill.style.width = pct.toFixed(1) + '%';

    var isDanger = st.phase === 'drawing' && tl <= 10;
    var isWarn = st.phase === 'drawing' && !isDanger && tl <= 20;
    el.timerPill.classList.toggle('is-danger', isDanger);
    el.timerPill.classList.toggle('is-warn', isWarn);
    el.timerFill.classList.toggle('is-danger', isDanger);
    el.timerFill.classList.toggle('is-warn', isWarn);

    // Word / Hint
    renderWordHint(st, isDrawer, guessed);

    // Players & Chat
    renderPlayers(st);
    mergeChatEntries(st.chat);

    // Canvas Role & Toolbar vs Guess Form
    el.canvasWrap.classList.toggle('is-drawing-me', st.phase === 'drawing' && isDrawer);
    el.toolbar.classList.toggle('hidden', !(st.phase === 'drawing' && isDrawer));
    el.guessForm.classList.toggle('hidden', st.phase !== 'drawing' || isDrawer);

    if (st.phase === 'drawing') {
      el.canvasBadge.textContent = isDrawer ? 'Your Canvas — Draw!' : ('Watching ' + (st.drawerName || 'Drawer'));
      el.canvasBadge.className = 'sr-canvas-badge' + (isDrawer ? ' is-me' : '');
      el.canvasBadge.classList.remove('hidden');
      if (guessed) {
        el.guessInput.placeholder = 'Solved! Chat with others…';
        el.guessBtn.textContent = 'Chat';
      } else {
        el.guessInput.placeholder = 'Type your guess…';
        el.guessBtn.textContent = 'Guess';
      }
    } else {
      el.canvasBadge.classList.add('hidden');
    }

    // Round End Overlay
    var isRoundEnd = st.phase === 'round_end';
    el.roundOverlay.classList.toggle('hidden', !isRoundEnd);
    if (isRoundEnd) {
      el.roundOverTag.textContent = 'Round ' + (st.round || 1) + '/' + (st.totalRounds || 1) + ' Complete';
      el.revealWord.textContent = (st.revealedWord || '—').toUpperCase();
      renderScoreList(el.roundScores, players);
      el.roundNext.textContent = tl > 0 ? ('Next round in ' + tl + 's…') : 'Starting next round…';
    }

    // Game Over Podium Overlay
    var isGameOver = st.phase === 'gameover';
    el.gameoverOverlay.classList.toggle('hidden', !isGameOver);
    if (isGameOver) {
      var sorted = players.slice().sort(function (a, b) { return (b.score || 0) - (a.score || 0); });
      var topScore = sorted.length ? (sorted[0].score || 0) : 0;
      var iWon = Boolean(me && topScore > 0 && myScore >= topScore);
      el.winnerTitle.textContent = iWon
        ? 'You Won Sketch Rush!'
        : ((st.winner || (sorted[0] && sorted[0].name) || 'Champion') + ' Wins!');
      renderGameoverPodium(players);

      if (!app.resultRecorded) {
        app.resultRecorded = true;
        AirMeshParty.recordResult(myScore, iWon);
        AirMeshParty.playSfx(iWon ? 'win' : 'cheer');
        AirMeshParty.haptic(iWon);
      }
    }

    // Ensure canvas has valid pixel dimensions after layout updates
    requestAnimationFrame(resizeCanvas);
  }

  // ---------------------------------------------------------------------------
  // AirMeshParty Subscriptions
  // ---------------------------------------------------------------------------
  initControls();

  AirMeshParty.onState(function (state) {
    app.state = state;
    renderState();
  });

  AirMeshParty.onPrivate(function (priv) {
    app.priv = priv;
    if (priv && priv.secretWord) {
      app.secretWord = priv.secretWord;
    } else if (priv && priv.role === 'guesser' && !priv.guessedCorrect) {
      app.secretWord = '';
    }
    renderState();
  });

  AirMeshParty.onChat(function (entry) {
    mergeChatEntries([entry]);
  });

  AirMeshParty.onEvent(function (payload) {
    if (!payload || typeof payload !== 'object') return;
    if (payload.kind === 'stroke') {
      var s = payload.stroke;
      if (!s) return;
      if (s.from === myPeerId() && s.sid && app.sentStrokeIds.has(s.sid)) {
        return;
      }
      app.strokesHistory.push(s);
      drawStroke(s);
    } else if (payload.kind === 'clear') {
      app.activeStroke = null;
      app.activePointerId = null;
      app.strokesHistory = [];
      app.sentStrokeIds.clear();
      clearCanvasSurface();
    }
  });

  AirMeshParty.init({
    gameId: 'sketch',
    title: 'Sketch Rush',
    minPlayers: 2,
    maxPlayers: 10
  });
})(window);
