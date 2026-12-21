/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function () {
  'use strict';

  var PAPER_COLOR = '#FFFDF7';
  var PALETTE_COLORS = [
    '#16192C', // Ink Black
    '#4F8CFF', // Electric Blue
    '#FF5C7A', // Coral Red
    '#00C49A', // Mint Green
    '#FFB648', // Amber Gold
    '#9B5DE5', // Vivid Purple
    '#FF7F50', // Tangerine
    '#8B5E3C'  // Cocoa Brown
  ];
  var BRUSH_SIZES = [3, 6, 11, 18];
  var MAX_STROKES = 400;

  var PROMPT_SUGGESTIONS = [
    'A cat piloting a jumbo jet',
    'Octopus juggling pineapples',
    'Alien ordering extra-cheese pizza',
    'Penguin doing a kickflip',
    'T-Rex trying to fold a fitted sheet',
    'Wizard stuck in airport security',
    'Shark wearing tiny sunglasses',
    'Duck conducting a rock concert',
    'Astronaut walking a pug on Mars',
    'Robot sipping an iced latte',
    'Squirrel robbing a vending machine',
    'Knight fighting a giant toaster',
    'Flamingo riding a unicycle',
    'Dragon baking birthday cupcakes'
  ];

  var ui = {
    hud: document.getElementById('bp-hud'),
    phasePill: document.getElementById('bp-phase-pill'),
    stepPill: document.getElementById('bp-step-pill'),
    scorePill: document.getElementById('bp-score-pill'),
    timerText: document.getElementById('bp-timer-text'),
    timerFill: document.getElementById('bp-timer-fill'),
    banner: document.getElementById('bp-banner'),
    progressList: document.getElementById('bp-progress-list'),

    writeView: document.getElementById('bp-write-view'),
    promptInput: document.getElementById('bp-prompt-input'),
    promptCount: document.getElementById('bp-prompt-count'),
    randomPromptBtn: document.getElementById('bp-random-prompt-btn'),
    suggestionChips: document.getElementById('bp-suggestion-chips'),
    submitPromptBtn: document.getElementById('bp-submit-prompt-btn'),

    drawView: document.getElementById('bp-draw-view'),
    drawPromptText: document.getElementById('bp-draw-prompt-text'),
    drawCanvas: document.getElementById('bp-draw-canvas'),
    palette: document.getElementById('bp-palette'),
    sizes: document.getElementById('bp-sizes'),
    eraserBtn: document.getElementById('bp-eraser-btn'),
    undoBtn: document.getElementById('bp-undo-btn'),
    clearBtn: document.getElementById('bp-clear-btn'),
    submitDrawBtn: document.getElementById('bp-submit-draw-btn'),

    guessView: document.getElementById('bp-guess-view'),
    guessCanvas: document.getElementById('bp-guess-canvas'),
    replayGuessBtn: document.getElementById('bp-replay-guess-btn'),
    guessInput: document.getElementById('bp-guess-input'),
    guessCount: document.getElementById('bp-guess-count'),
    submitGuessBtn: document.getElementById('bp-submit-guess-btn'),

    submittedView: document.getElementById('bp-submitted-view'),
    submittedTitle: document.getElementById('bp-submitted-title'),
    submittedSub: document.getElementById('bp-submitted-sub'),
    submittedPreview: document.getElementById('bp-submitted-preview'),

    revealView: document.getElementById('bp-reveal-view'),
    bookBadge: document.getElementById('bp-book-badge'),
    bookOwner: document.getElementById('bp-book-owner'),
    revealStepPill: document.getElementById('bp-reveal-step-pill'),
    comicStrip: document.getElementById('bp-comic-strip'),
    revealControls: document.getElementById('bp-reveal-controls'),
    prevBtn: document.getElementById('bp-prev-btn'),
    nextBtn: document.getElementById('bp-next-btn'),

    gameoverBox: document.getElementById('bp-gameover-box'),
    winnerSub: document.getElementById('bp-winner-sub'),
    scoreboard: document.getElementById('bp-scoreboard'),
    playAgainBtn: document.getElementById('bp-play-again-btn'),
    exitBtn: document.getElementById('bp-exit-btn')
  };

  var app = {
    state: null,
    priv: null,
    phaseKey: '',
    revealKey: '',
    privVersion: 0,
    guessKey: '',
    recordedGameover: false,
    timerAnchorAt: 0,
    timerAnchorSec: 0,
    phaseMaxSec: 40,
    timerInterval: null,

    // Sketchpad state
    strokes: [],
    activeStroke: null,
    drawingPointerId: null,
    brushColor: PALETTE_COLORS[0],
    brushSize: BRUSH_SIZES[1],
    eraserOn: false,
    lastSubmittedType: '',
    lastSubmittedText: '',
    lastSubmittedStrokes: [],

    // Animation handle for canvas replay
    replayRaf: 0
  };

  function myPeerId() {
    var p = AirMeshParty.getPlayer();
    return (app.priv && app.priv.playerId) || (p && (p.id || p.peerId)) || '';
  }

  function escapeHtml(str) {
    return AirMeshParty.escapeHtml(str);
  }

  function pickSuggestions(count) {
    var pool = PROMPT_SUGGESTIONS.slice();
    for (var i = pool.length - 1; i > 0; i--) {
      var j = Math.floor(Math.random() * (i + 1));
      var tmp = pool[i];
      pool[i] = pool[j];
      pool[j] = tmp;
    }
    return pool.slice(0, count || 5);
  }

  function renderSuggestionChips() {
    var picks = pickSuggestions(5);
    var html = '';
    for (var i = 0; i < picks.length; i++) {
      html += '<button class="bp-idea-chip" type="button" data-prompt="' + escapeHtml(picks[i]) + '">' +
        escapeHtml(picks[i]) + '</button>';
    }
    ui.suggestionChips.innerHTML = html;
  }

  function buildDrawingToolbar() {
    var palHtml = '';
    for (var i = 0; i < PALETTE_COLORS.length; i++) {
      var c = PALETTE_COLORS[i];
      var active = !app.eraserOn && app.brushColor === c;
      palHtml += '<button class="bp-swatch' + (active ? ' is-active' : '') + '" type="button" ' +
        'data-color="' + c + '" style="background:' + c + '" aria-label="Color ' + c + '"></button>';
    }
    ui.palette.innerHTML = palHtml;

    var sizeHtml = '';
    for (var s = 0; s < BRUSH_SIZES.length; s++) {
      var sz = BRUSH_SIZES[s];
      var dotPx = Math.max(4, Math.min(18, sz));
      sizeHtml += '<button class="bp-size-btn' + (app.brushSize === sz ? ' is-active' : '') + '" type="button" ' +
        'data-size="' + sz + '" aria-label="Brush size ' + sz + '">' +
        '<span class="bp-size-dot" style="width:' + dotPx + 'px;height:' + dotPx + 'px"></span></button>';
    }
    ui.sizes.innerHTML = sizeHtml;
    ui.eraserBtn.classList.toggle('is-active', app.eraserOn);
  }

  // ---------------------------------------------------------------------------
  // Canvas Sizing & Stroke Rendering (Normalized 0..1 coordinates)
  // ---------------------------------------------------------------------------
  function sizeCanvasToBox(canvas) {
    if (!canvas) return { w: 320, h: 240, dpr: 1 };
    var rect = canvas.getBoundingClientRect();
    var w = Math.max(120, Math.round(rect.width || 320));
    var h = Math.max(90, Math.round(rect.height || 240));
    var dpr = Math.min(2.5, window.devicePixelRatio || 1);
    var targetW = Math.round(w * dpr);
    var targetH = Math.round(h * dpr);
    if (canvas.width !== targetW || canvas.height !== targetH) {
      canvas.width = targetW;
      canvas.height = targetH;
    }
    return { w: w, h: h, dpr: dpr };
  }

  function clearPaper(ctx2d, w, h) {
    ctx2d.fillStyle = PAPER_COLOR;
    ctx2d.fillRect(0, 0, w, h);
  }

  function drawStrokeSegments(ctx2d, stroke, w, h, maxPoints) {
    if (!stroke || !Array.isArray(stroke.points) || stroke.points.length === 0) return;
    var pts = stroke.points;
    var limit = typeof maxPoints === 'number' ? Math.min(pts.length, maxPoints) : pts.length;
    if (limit <= 0) return;

    var baseSize = Number(stroke.size) || 5;
    var lineW = Math.max(1.5, baseSize * (w / 360));
    ctx2d.strokeStyle = stroke.color || '#16192C';
    ctx2d.fillStyle = stroke.color || '#16192C';
    ctx2d.lineWidth = lineW;
    ctx2d.lineCap = 'round';
    ctx2d.lineJoin = 'round';

    if (limit === 1) {
      ctx2d.beginPath();
      ctx2d.arc(pts[0].x * w, pts[0].y * h, lineW * 0.5, 0, Math.PI * 2);
      ctx2d.fill();
      return;
    }

    ctx2d.beginPath();
    ctx2d.moveTo(pts[0].x * w, pts[0].y * h);
    for (var i = 1; i < limit; i++) {
      var prev = pts[i - 1];
      var cur = pts[i];
      var mx = ((prev.x + cur.x) * 0.5) * w;
      var my = ((prev.y + cur.y) * 0.5) * h;
      ctx2d.quadraticCurveTo(prev.x * w, prev.y * h, mx, my);
    }
    var last = pts[limit - 1];
    ctx2d.lineTo(last.x * w, last.y * h);
    ctx2d.stroke();
  }

  function renderStrokes(canvas, strokes) {
    if (!canvas) return;
    var dim = sizeCanvasToBox(canvas);
    var ctx2d = canvas.getContext('2d');
    if (!ctx2d) return;
    ctx2d.save();
    ctx2d.setTransform(dim.dpr, 0, 0, dim.dpr, 0, 0);
    clearPaper(ctx2d, dim.w, dim.h);
    if (Array.isArray(strokes)) {
      for (var i = 0; i < strokes.length; i++) {
        drawStrokeSegments(ctx2d, strokes[i], dim.w, dim.h);
      }
    }
    ctx2d.restore();
  }

  function animateStrokes(canvas, strokes, durationMs) {
    if (!canvas) return;
    if (app.replayRaf) {
      cancelAnimationFrame(app.replayRaf);
      app.replayRaf = 0;
    }
    if (!Array.isArray(strokes) || strokes.length === 0) {
      renderStrokes(canvas, []);
      return;
    }

    var totalPts = 0;
    for (var i = 0; i < strokes.length; i++) {
      var pts = strokes[i] && strokes[i].points;
      totalPts += Array.isArray(pts) ? Math.max(1, pts.length) : 0;
    }
    if (totalPts <= 2) {
      renderStrokes(canvas, strokes);
      return;
    }

    var dur = Math.max(500, Math.min(1800, durationMs || 1050));
    var startAt = performance.now();

    function frame(now) {
      var t = Math.min(1, (now - startAt) / dur);
      var targetPts = Math.max(1, Math.ceil(t * totalPts));

      var dim = sizeCanvasToBox(canvas);
      var ctx2d = canvas.getContext('2d');
      if (!ctx2d) return;
      ctx2d.save();
      ctx2d.setTransform(dim.dpr, 0, 0, dim.dpr, 0, 0);
      clearPaper(ctx2d, dim.w, dim.h);

      var budget = targetPts;
      for (var si = 0; si < strokes.length && budget > 0; si++) {
        var st = strokes[si];
        var len = st && Array.isArray(st.points) ? Math.max(1, st.points.length) : 0;
        if (len === 0) continue;
        drawStrokeSegments(ctx2d, st, dim.w, dim.h, Math.min(len, budget));
        budget -= len;
      }
      ctx2d.restore();

      if (t < 1) {
        app.replayRaf = requestAnimationFrame(frame);
      } else {
        app.replayRaf = 0;
      }
    }

    app.replayRaf = requestAnimationFrame(frame);
  }

  // ---------------------------------------------------------------------------
  // Interactive Sketchpad Pointer Handling
  // ---------------------------------------------------------------------------
  function getNormPoint(canvas, ev) {
    var rect = canvas.getBoundingClientRect();
    var w = Math.max(1, rect.width);
    var h = Math.max(1, rect.height);
    var nx = Math.max(0, Math.min(1, (ev.clientX - rect.left) / w));
    var ny = Math.max(0, Math.min(1, (ev.clientY - rect.top) / h));
    return {
      x: Math.round(nx * 10000) / 10000,
      y: Math.round(ny * 10000) / 10000
    };
  }

  function redrawSketchpad() {
    var list = app.activeStroke ? app.strokes.concat([app.activeStroke]) : app.strokes;
    renderStrokes(ui.drawCanvas, list);
  }

  function startDrawing(ev) {
    if (app.drawingPointerId !== null) return;
    if (ev.button && ev.button !== 0) return;
    if (app.strokes.length >= MAX_STROKES) {
      AirMeshParty.showToast('Max stroke limit reached — ready to submit!');
      return;
    }
    ev.preventDefault();
    app.drawingPointerId = ev.pointerId;
    try { ui.drawCanvas.setPointerCapture(ev.pointerId); } catch (_e) {}

    var pt = getNormPoint(ui.drawCanvas, ev);
    app.activeStroke = {
      color: app.eraserOn ? PAPER_COLOR : app.brushColor,
      size: app.eraserOn ? 16 : app.brushSize,
      points: [pt]
    };
    redrawSketchpad();
  }

  function moveDrawing(ev) {
    if (ev.pointerId !== app.drawingPointerId || !app.activeStroke) return;
    ev.preventDefault();
    var pt = getNormPoint(ui.drawCanvas, ev);
    var pts = app.activeStroke.points;
    var last = pts[pts.length - 1];
    var dx = pt.x - last.x;
    var dy = pt.y - last.y;
    if (dx * dx + dy * dy >= 0.000035 && pts.length < 220) {
      pts.push(pt);
      redrawSketchpad();
    }
  }

  function endDrawing(ev) {
    if (ev.pointerId !== app.drawingPointerId) return;
    app.drawingPointerId = null;
    try { ui.drawCanvas.releasePointerCapture(ev.pointerId); } catch (_e) {}
    if (app.activeStroke) {
      app.strokes.push(app.activeStroke);
      app.activeStroke = null;
      redrawSketchpad();
    }
  }

  // ---------------------------------------------------------------------------
  // Countdown Interpolation
  // ---------------------------------------------------------------------------
  function updateTimerDisplay() {
    var st = app.state;
    if (!st || st.phase === 'waiting' || st.phase === 'gameover') {
      ui.timerText.textContent = '--';
      ui.timerText.classList.remove('is-urgent');
      ui.timerFill.style.width = '0%';
      return;
    }
    var elapsed = (Date.now() - app.timerAnchorAt) / 1000;
    var rem = Math.max(0, app.timerAnchorSec - elapsed);
    var ceilSec = Math.ceil(rem);
    ui.timerText.textContent = ceilSec + 's';
    ui.timerText.classList.toggle('is-urgent', ceilSec > 0 && ceilSec <= 6 && st.phase !== 'reveal');

    var pct = app.phaseMaxSec > 0 ? Math.max(0, Math.min(100, (rem / app.phaseMaxSec) * 100)) : 0;
    ui.timerFill.style.width = pct.toFixed(1) + '%';
  }

  function ensureTimerLoop() {
    if (app.timerInterval) return;
    app.timerInterval = setInterval(updateTimerDisplay, 200);
  }

  // ---------------------------------------------------------------------------
  // Rendering
  // ---------------------------------------------------------------------------
  function hideAllPhaseViews() {
    ui.writeView.classList.add('hidden');
    ui.drawView.classList.add('hidden');
    ui.guessView.classList.add('hidden');
    ui.submittedView.classList.add('hidden');
    ui.revealView.classList.add('hidden');
  }

  function isSubmittedForCurrentStep(st, priv) {
    var me = myPeerId();
    if (st && Array.isArray(st.submittedIds) && me && st.submittedIds.indexOf(me) >= 0) {
      return true;
    }
    return Boolean(priv && priv.submitted);
  }

  function renderHud(st) {
    var phaseLabels = {
      waiting: 'Lobby',
      write_prompt: 'Write Prompt',
      draw: 'Sketch Time',
      guess: 'Caption It',
      reveal: 'Comic Reveal',
      gameover: 'Final Album'
    };
    ui.phasePill.textContent = phaseLabels[st.phase] || 'Broken Phone';
    var step = (typeof st.stepIdx === 'number' ? st.stepIdx + 1 : st.round || 1);
    var totalSteps = st.totalSteps || st.totalRounds || 3;
    ui.stepPill.textContent = (st.phase === 'reveal' || st.phase === 'gameover')
      ? ('Album ' + ((st.revealBookIdx || 0) + 1) + '/' + (st.totalBooks || 1))
      : ('Step ' + Math.min(step, totalSteps) + '/' + totalSteps);

    var me = myPeerId();
    var players = Array.isArray(st.players) ? st.players : [];
    var myScore = 0;
    var submittedSet = {};
    if (Array.isArray(st.submittedIds)) {
      for (var s = 0; s < st.submittedIds.length; s++) submittedSet[st.submittedIds[s]] = true;
    }

    var showProgress = (st.phase === 'write_prompt' || st.phase === 'draw' || st.phase === 'guess');
    ui.progressList.classList.toggle('hidden', !showProgress);

    var chipsHtml = '';
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      if (p.id === me) myScore = p.score || 0;
      if (showProgress) {
        var done = Boolean(submittedSet[p.id]);
        var cls = 'bp-pchip' + (done ? ' is-done' : '') + (p.id === me ? ' is-me' : '');
        chipsHtml += '<li class="' + cls + '">' + (done ? '✓ ' : '… ') + escapeHtml(p.name) + '</li>';
      }
    }
    ui.scorePill.textContent = myScore + ' pts';
    if (showProgress) ui.progressList.innerHTML = chipsHtml;
    ui.banner.textContent = st.banner || '';
  }

  function renderSubmittedView(st) {
    ui.submittedView.classList.remove('hidden');
    var players = Array.isArray(st.players) ? st.players : [];
    var subCount = Array.isArray(st.submittedIds) ? st.submittedIds.length : 0;
    ui.submittedSub.textContent = subCount + ' of ' + players.length + ' players ready…';

    ui.submittedPreview.innerHTML = '';
    ui.submittedPreview.classList.add('hidden');
    if (app.lastSubmittedType === st.phase) {
      if (st.phase === 'draw' && app.lastSubmittedStrokes.length > 0) {
        ui.submittedTitle.textContent = 'Sketch sent!';
        ui.submittedPreview.classList.remove('hidden');
        var c = document.createElement('canvas');
        ui.submittedPreview.appendChild(c);
        requestAnimationFrame(function () {
          renderStrokes(c, app.lastSubmittedStrokes);
        });
      } else if (app.lastSubmittedText) {
        ui.submittedTitle.textContent = st.phase === 'write_prompt' ? 'Prompt locked in!' : 'Caption locked in!';
        ui.submittedPreview.classList.remove('hidden');
        ui.submittedPreview.textContent = '“' + app.lastSubmittedText + '”';
      }
    } else {
      ui.submittedTitle.textContent = 'Locked in!';
    }
  }

  function renderRevealView(st) {
    ui.revealView.classList.remove('hidden');
    var isGameOver = st.phase === 'gameover';
    var book = st.revealBook;
    var bookIdx = (typeof st.revealBookIdx === 'number') ? st.revealBookIdx : 0;
    var totalBooks = st.totalBooks || 1;

    ui.bookBadge.textContent = 'ALBUM ' + (bookIdx + 1) + ' OF ' + totalBooks;
    ui.bookOwner.textContent = book ? (book.ownerName + '’s Telephone Chain') : 'Story Chain';

    var steps = (book && Array.isArray(book.steps)) ? book.steps : [];
    var totalBookSteps = (book && book.totalSteps) || steps.length || 1;
    var activeStepIdx = isGameOver ? (totalBookSteps - 1) : (typeof st.revealStepIdx === 'number' ? st.revealStepIdx : 0);
    ui.revealStepPill.textContent = 'Panel ' + Math.min(activeStepIdx + 1, totalBookSteps) + '/' + totalBookSteps;

    ui.revealControls.classList.toggle('hidden', isGameOver);
    if (!isGameOver) {
      ui.prevBtn.disabled = (bookIdx === 0 && activeStepIdx === 0);
      var atFinalPanel = (bookIdx + 1 >= totalBooks) && (activeStepIdx + 1 >= totalBookSteps);
      ui.nextBtn.textContent = atFinalPanel ? 'Finish Reveal ▶' : 'Next Panel ▶';
    }

    var newRevealKey = st.phase + ':' + bookIdx + ':' + activeStepIdx + ':' + steps.length;
    var shouldRebuild = newRevealKey !== app.revealKey;
    if (shouldRebuild) {
      var prevKey = app.revealKey;
      app.revealKey = newRevealKey;
      if (prevKey && st.phase === 'reveal') {
        AirMeshParty.playSfx('flip');
      }

      ui.comicStrip.innerHTML = '';
      var originalText = (steps[0] && steps[0].text) ? steps[0].text : '';

      for (var i = 0; i < steps.length; i++) {
        var step = steps[i];
        var isLatest = (!isGameOver && i === steps.length - 1);
        var panel = document.createElement('article');
        panel.className = 'bp-comic-panel type-' + (step.type || 'prompt') + (isLatest ? ' is-latest' : '');

        var kindLabel = step.type === 'draw' ? 'DREW' : (step.type === 'guess' ? 'GUESSED' : 'STARTED');
        var meta = document.createElement('div');
        meta.className = 'bp-panel-meta';
        meta.innerHTML = '<span class="bp-panel-author">' + escapeHtml(step.authorName || 'Player') + '</span>' +
          '<span class="bp-panel-kind">' + kindLabel + '</span>';
        panel.appendChild(meta);

        if (step.type === 'draw') {
          var wrap = document.createElement('div');
          wrap.className = 'bp-panel-canvas-wrap';
          var cvs = document.createElement('canvas');
          cvs.className = 'bp-panel-canvas';
          wrap.appendChild(cvs);
          panel.appendChild(wrap);

          (function (canvasEl, strokeList, animateIt) {
            requestAnimationFrame(function () {
              if (animateIt) animateStrokes(canvasEl, strokeList, 950);
              else renderStrokes(canvasEl, strokeList);
            });
          })(cvs, step.strokes || [], isLatest);
        } else {
          var bubble = document.createElement('div');
          bubble.className = 'bp-speech-bubble';
          bubble.textContent = '“' + (step.text || '…') + '”';
          if (step.type === 'guess' && originalText && step.text &&
              step.text.toLowerCase() !== originalText.toLowerCase()) {
            var mut = document.createElement('span');
            mut.className = 'bp-mutated-tag';
            mut.textContent = 'MUTATED!';
            bubble.appendChild(mut);
          }
          panel.appendChild(bubble);
        }

        ui.comicStrip.appendChild(panel);
      }

      if (!isGameOver && ui.comicStrip.lastElementChild) {
        try {
          ui.comicStrip.lastElementChild.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
        } catch (_e) {}
      }
    }

    // Game Over Scoreboard & Result Recording
    ui.gameoverBox.classList.toggle('hidden', !isGameOver);
    if (isGameOver) {
      var players = Array.isArray(st.players) ? st.players.slice() : [];
      players.sort(function (a, b) { return (b.score || 0) - (a.score || 0); });
      var me = myPeerId();
      var myScore = 0;
      var sbHtml = '';
      for (var pIdx = 0; pIdx < players.length; pIdx++) {
        var pl = players[pIdx];
        if (pl.id === me) myScore = pl.score || 0;
        var medal = pIdx === 0 ? '🥇 ' : (pIdx === 1 ? '🥈 ' : (pIdx === 2 ? '🥉 ' : '• '));
        sbHtml += '<li class="bp-score-row' + (pl.id === me ? ' is-me' : '') + '">' +
          '<span>' + medal + escapeHtml(pl.name) + (pl.isBot ? ' 🤖' : '') + '</span>' +
          '<span>' + (pl.score || 0) + ' pts</span></li>';
      }
      ui.scoreboard.innerHTML = sbHtml;
      ui.winnerSub.textContent = st.banner || 'Everyone survived the broken telephone!';
      var canRestart = AirMeshParty.isHost() || AirMeshParty.isNative();
      ui.playAgainBtn.classList.toggle('hidden', !canRestart);

      if (!app.recordedGameover) {
        app.recordedGameover = true;
        AirMeshParty.playSfx('win');
        AirMeshParty.haptic(true);
        AirMeshParty.recordResult(myScore, true);
      }
    }
  }

  function render() {
    var st = app.state;
    if (!st) return;

    renderHud(st);
    hideAllPhaseViews();

    if (st.phase !== 'gameover') {
      app.recordedGameover = false;
    }
    if (st.phase !== 'reveal' && st.phase !== 'gameover') {
      app.revealKey = '';
    }

    var newPhaseKey = st.phase + ':' + (st.stepIdx || 0) + ':' + (st.round || 0);
    var phaseChanged = newPhaseKey !== app.phaseKey;
    if (phaseChanged) {
      app.phaseKey = newPhaseKey;
      app.strokes = [];
      app.activeStroke = null;
      app.drawingPointerId = null;
      app.lastSubmittedType = '';
      app.lastSubmittedText = '';
      app.lastSubmittedStrokes = [];
      app.guessKey = '';
      if (st.phase === 'write_prompt') {
        ui.promptInput.value = '';
        ui.promptCount.textContent = '0/90';
        renderSuggestionChips();
      } else if (st.phase === 'guess') {
        ui.guessInput.value = '';
        ui.guessCount.textContent = '0/90';
      } else if (st.phase === 'draw') {
        app.eraserOn = false;
        buildDrawingToolbar();
      }
      if (st.phase === 'write_prompt' || st.phase === 'draw' || st.phase === 'guess') {
        AirMeshParty.playSfx('tap');
      }
    }

    if (st.phase === 'waiting') {
      return;
    }

    if (st.phase === 'reveal' || st.phase === 'gameover') {
      renderRevealView(st);
      return;
    }

    if (isSubmittedForCurrentStep(st, app.priv)) {
      renderSubmittedView(st);
      return;
    }

    if (st.phase === 'write_prompt') {
      ui.writeView.classList.remove('hidden');
    } else if (st.phase === 'draw') {
      ui.drawView.classList.remove('hidden');
      var promptText = (app.priv && app.priv.promptText) ? app.priv.promptText : 'Loading prompt…';
      ui.drawPromptText.textContent = promptText;
      requestAnimationFrame(redrawSketchpad);
    } else if (st.phase === 'guess') {
      ui.guessView.classList.remove('hidden');
      var pStrokes = (app.priv && Array.isArray(app.priv.promptStrokes)) ? app.priv.promptStrokes : null;
      var gKey = newPhaseKey + ':pv' + app.privVersion;
      if (gKey !== app.guessKey && pStrokes) {
        app.guessKey = gKey;
        requestAnimationFrame(function () {
          animateStrokes(ui.guessCanvas, pStrokes, 1000);
        });
      } else if (!pStrokes) {
        requestAnimationFrame(function () {
          renderStrokes(ui.guessCanvas, []);
        });
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Actions & Event Listeners
  // ---------------------------------------------------------------------------
  function submitPrompt() {
    var text = (ui.promptInput.value || '').trim();
    if (!text) {
      text = PROMPT_SUGGESTIONS[Math.floor(Math.random() * PROMPT_SUGGESTIONS.length)];
      ui.promptInput.value = text;
    }
    if (!AirMeshParty.sendAction('submit_prompt', { text: text })) {
      AirMeshParty.showToast('Not connected yet — retrying…');
      return;
    }
    app.lastSubmittedType = 'write_prompt';
    app.lastSubmittedText = text;
    AirMeshParty.playSfx('coin');
    AirMeshParty.haptic(false);
    if (app.state) renderSubmittedView(app.state);
  }

  function submitDrawing() {
    if (app.strokes.length === 0) {
      AirMeshParty.showToast('Draw at least one doodle first!');
      return;
    }
    var payloadStrokes = app.strokes.slice(0, MAX_STROKES);
    if (!AirMeshParty.sendAction('submit_drawing', { strokes: payloadStrokes })) {
      AirMeshParty.showToast('Not connected yet — retrying…');
      return;
    }
    app.lastSubmittedType = 'draw';
    app.lastSubmittedStrokes = payloadStrokes.slice();
    AirMeshParty.playSfx('coin');
    AirMeshParty.haptic(false);
    if (app.state) renderSubmittedView(app.state);
  }

  function submitGuess() {
    var text = (ui.guessInput.value || '').trim();
    if (!text) {
      AirMeshParty.showToast('Type your hilarious guess first!');
      ui.guessInput.focus();
      return;
    }
    if (!AirMeshParty.sendAction('submit_guess', { text: text })) {
      AirMeshParty.showToast('Not connected yet — retrying…');
      return;
    }
    app.lastSubmittedType = 'guess';
    app.lastSubmittedText = text;
    AirMeshParty.playSfx('coin');
    AirMeshParty.haptic(false);
    if (app.state) renderSubmittedView(app.state);
  }

  function bindEvents() {
    ui.promptInput.addEventListener('input', function () {
      ui.promptCount.textContent = ui.promptInput.value.length + '/90';
    });
    ui.promptInput.addEventListener('keydown', function (ev) {
      if (ev.key === 'Enter') submitPrompt();
    });
    ui.randomPromptBtn.addEventListener('click', function () {
      var pick = PROMPT_SUGGESTIONS[Math.floor(Math.random() * PROMPT_SUGGESTIONS.length)];
      ui.promptInput.value = pick;
      ui.promptCount.textContent = pick.length + '/90';
      renderSuggestionChips();
      AirMeshParty.playSfx('tap');
    });
    ui.suggestionChips.addEventListener('click', function (ev) {
      var btn = ev.target && ev.target.closest ? ev.target.closest('.bp-idea-chip') : null;
      if (!btn) return;
      var text = btn.getAttribute('data-prompt') || '';
      ui.promptInput.value = text;
      ui.promptCount.textContent = text.length + '/90';
      AirMeshParty.playSfx('tap');
    });
    ui.submitPromptBtn.addEventListener('click', submitPrompt);

    // Drawing canvas & toolbar
    ui.drawCanvas.addEventListener('pointerdown', startDrawing);
    ui.drawCanvas.addEventListener('pointermove', moveDrawing);
    ui.drawCanvas.addEventListener('pointerup', endDrawing);
    ui.drawCanvas.addEventListener('pointercancel', endDrawing);

    ui.palette.addEventListener('click', function (ev) {
      var sw = ev.target && ev.target.closest ? ev.target.closest('.bp-swatch') : null;
      if (!sw) return;
      app.brushColor = sw.getAttribute('data-color') || PALETTE_COLORS[0];
      app.eraserOn = false;
      buildDrawingToolbar();
      AirMeshParty.playSfx('tap');
    });

    ui.sizes.addEventListener('click', function (ev) {
      var btn = ev.target && ev.target.closest ? ev.target.closest('.bp-size-btn') : null;
      if (!btn) return;
      app.brushSize = Number(btn.getAttribute('data-size')) || BRUSH_SIZES[1];
      buildDrawingToolbar();
      AirMeshParty.playSfx('tap');
    });

    ui.eraserBtn.addEventListener('click', function () {
      app.eraserOn = !app.eraserOn;
      buildDrawingToolbar();
      AirMeshParty.playSfx('tap');
    });

    ui.undoBtn.addEventListener('click', function () {
      if (app.strokes.length > 0) {
        app.strokes.pop();
        redrawSketchpad();
        AirMeshParty.playSfx('tap');
      }
    });

    ui.clearBtn.addEventListener('click', function () {
      if (app.strokes.length > 0) {
        app.strokes = [];
        app.activeStroke = null;
        redrawSketchpad();
        AirMeshParty.playSfx('tap');
      }
    });

    ui.submitDrawBtn.addEventListener('click', submitDrawing);

    // Guess controls
    ui.guessInput.addEventListener('input', function () {
      ui.guessCount.textContent = ui.guessInput.value.length + '/90';
    });
    ui.guessInput.addEventListener('keydown', function (ev) {
      if (ev.key === 'Enter') submitGuess();
    });
    ui.replayGuessBtn.addEventListener('click', function () {
      var pStrokes = (app.priv && Array.isArray(app.priv.promptStrokes)) ? app.priv.promptStrokes : [];
      animateStrokes(ui.guessCanvas, pStrokes, 950);
      AirMeshParty.playSfx('tap');
    });
    ui.submitGuessBtn.addEventListener('click', submitGuess);

    // Reveal controls
    ui.prevBtn.addEventListener('click', function () {
      AirMeshParty.playSfx('tap');
      AirMeshParty.sendAction('reveal_prev', {});
    });
    ui.nextBtn.addEventListener('click', function () {
      AirMeshParty.playSfx('tap');
      AirMeshParty.sendAction('reveal_next', {});
    });

    // Game Over controls
    ui.playAgainBtn.addEventListener('click', function () {
      AirMeshParty.playSfx('tap');
      AirMeshParty.restartGame();
    });
    ui.exitBtn.addEventListener('click', function () {
      AirMeshParty.exitGame();
    });

    // Reflow canvases cleanly on Fold screen unfold/rotate
    window.addEventListener('resize', function () {
      if (!app.state) return;
      if (app.state.phase === 'draw' && !ui.drawView.classList.contains('hidden')) {
        redrawSketchpad();
      } else if (app.state.phase === 'guess' && !ui.guessView.classList.contains('hidden')) {
        var pStrokes = (app.priv && Array.isArray(app.priv.promptStrokes)) ? app.priv.promptStrokes : [];
        renderStrokes(ui.guessCanvas, pStrokes);
      } else if (app.state.phase === 'reveal' || app.state.phase === 'gameover') {
        var canvases = ui.comicStrip.querySelectorAll('.bp-panel-canvas');
        var book = app.state.revealBook;
        var steps = (book && Array.isArray(book.steps)) ? book.steps : [];
        var cIdx = 0;
        for (var i = 0; i < steps.length; i++) {
          if (steps[i].type === 'draw' && canvases[cIdx]) {
            renderStrokes(canvases[cIdx], steps[i].strokes || []);
            cIdx++;
          }
        }
      }
    });
  }

  // ---------------------------------------------------------------------------
  // Bootstrap
  // ---------------------------------------------------------------------------
  renderSuggestionChips();
  buildDrawingToolbar();
  bindEvents();
  ensureTimerLoop();

  AirMeshParty.init({
    gameId: 'telephone',
    title: 'Broken Phone',
    minPlayers: 3,
    maxPlayers: 10
  });

  AirMeshParty.onState(function (st) {
    var prevPhase = app.state ? app.state.phase : '';
    var prevStep = app.state ? app.state.stepIdx : -1;
    app.state = st;

    app.timerAnchorAt = Date.now();
    app.timerAnchorSec = typeof st.timeLeft === 'number' ? st.timeLeft : 0;
    if (st.phase !== prevPhase || st.stepIdx !== prevStep) {
      app.phaseMaxSec = Math.max(app.timerAnchorSec, st.phase === 'draw' ? 40 : (st.phase === 'reveal' ? 6 : 25));
      // Clear stale private payload from previous step until fresh private arrives
      if (app.priv && st.phase !== 'reveal' && st.phase !== 'gameover') {
        app.priv.submitted = false;
        app.priv.promptText = null;
        app.priv.promptStrokes = null;
      }
    } else if (app.timerAnchorSec > app.phaseMaxSec) {
      app.phaseMaxSec = app.timerAnchorSec;
    }

    updateTimerDisplay();
    render();
  });

  AirMeshParty.onPrivate(function (priv) {
    app.priv = priv;
    app.privVersion++;
    render();
  });
})();
