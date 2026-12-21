/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function (global) {
  'use strict';

  var DIFFICULTY_LABELS = ['Easy', 'Normal', 'Hard', 'Insane'];

  var dom = {
    stage: document.getElementById('bw-stage'),
    hudRound: document.getElementById('hud-round'),
    hudUsed: document.getElementById('hud-used'),
    hudDiff: document.getElementById('hud-diff'),
    hudLastWord: document.getElementById('hud-last-word'),
    hudLastText: document.getElementById('hud-last-text'),
    hudBanner: document.getElementById('hud-banner'),
    playersRing: document.getElementById('players-ring'),
    arena: document.getElementById('bomb-arena'),
    canvas: document.getElementById('bomb-canvas'),
    holderTag: document.getElementById('bomb-holder-tag'),
    syllableBadge: document.getElementById('syllable-badge'),
    syllableText: document.getElementById('syllable-text'),
    timerPill: document.getElementById('bomb-timer-pill'),
    callout: document.getElementById('arena-callout'),
    inputDock: document.getElementById('input-dock'),
    turnPrompt: document.getElementById('turn-prompt'),
    liveMirror: document.getElementById('live-mirror'),
    wordForm: document.getElementById('word-form'),
    wordInput: document.getElementById('word-input'),
    sylMatchPill: document.getElementById('syl-match-pill'),
    submitBtn: document.getElementById('submit-btn'),
    inputFeedback: document.getElementById('input-feedback'),
    gameoverOverlay: document.getElementById('gameover-overlay'),
    gameoverTitle: document.getElementById('gameover-title'),
    gameoverSub: document.getElementById('gameover-sub'),
    gameoverStandings: document.getElementById('gameover-standings'),
    playAgainBtn: document.getElementById('play-again-btn'),
    gameoverExitBtn: document.getElementById('gameover-exit-btn'),
    gameoverWaitHint: document.getElementById('gameover-wait-hint')
  };

  var app = {
    state: null,
    priv: null,
    room: null,
    lastPhase: '',
    lastRound: -1,
    lastHolderId: '',
    lastSyllable: '',
    lastAcceptedWord: '',
    turnTotalMs: 12000,
    turnDeadlineMs: 0,
    resultRecorded: false,
    typingTimer: null,
    lastTypingSentAt: 0,
    lastTypingVal: '',
    feedbackTimer: null,
    calloutTimer: null,
    victimFlashId: '',
    victimFlashUntil: 0
  };

  // ---------------------------------------------------------------------------
  // Canvas FX Engine (Bomb, Burning Fuse, Sparks, Shockwaves, Confetti)
  // ---------------------------------------------------------------------------
  var ctx2d = dom.canvas ? dom.canvas.getContext('2d') : null;
  var fx = {
    width: 300,
    height: 220,
    dpr: 1,
    sparks: [],
    shockwaves: [],
    confetti: [],
    flashAlpha: 0,
    flashColor: '#FF5C7A',
    sparkAcc: 0,
    lastFrameMs: 0
  };

  function resizeCanvas() {
    if (!dom.canvas || !dom.arena || !ctx2d) return;
    var rect = dom.arena.getBoundingClientRect();
    var w = Math.max(120, Math.round(rect.width));
    var h = Math.max(120, Math.round(rect.height));
    var dpr = Math.min(global.devicePixelRatio || 1, 2.5);
    if (w === fx.width && h === fx.height && dpr === fx.dpr) return;
    fx.width = w;
    fx.height = h;
    fx.dpr = dpr;
    dom.canvas.width = Math.round(w * dpr);
    dom.canvas.height = Math.round(h * dpr);
    ctx2d.setTransform(dpr, 0, 0, dpr, 0, 0);
  }

  function spawnSpark(x, y, intensity) {
    if (fx.sparks.length > 160) return;
    var angle = -Math.PI / 2 + (Math.random() - 0.5) * 2.5;
    var speed = (55 + Math.random() * 140) * (0.8 + intensity * 0.6);
    var palette = ['#FFF7D6', '#FFB648', '#FF7B47', '#FF5C7A'];
    fx.sparks.push({
      x: x,
      y: y,
      vx: Math.cos(angle) * speed,
      vy: Math.sin(angle) * speed - 20,
      life: 0,
      maxLife: 0.25 + Math.random() * 0.35,
      size: 1.4 + Math.random() * 2.2,
      color: palette[Math.floor(Math.random() * palette.length)],
      gravity: 220
    });
  }

  function spawnPassBurst() {
    var cx = fx.width * 0.5;
    var cy = fx.height * 0.54;
    fx.shockwaves.push({
      x: cx,
      y: cy,
      r: 36,
      maxR: Math.min(fx.width, fx.height) * 0.52,
      lineWidth: 4,
      color: '#00D4AA',
      life: 0,
      maxLife: 0.42
    });
    for (var i = 0; i < 18; i++) {
      var a = (Math.PI * 2 * i) / 18 + Math.random() * 0.2;
      var spd = 90 + Math.random() * 130;
      fx.sparks.push({
        x: cx + Math.cos(a) * 32,
        y: cy + Math.sin(a) * 32,
        vx: Math.cos(a) * spd,
        vy: Math.sin(a) * spd,
        life: 0,
        maxLife: 0.35 + Math.random() * 0.25,
        size: 2.2 + Math.random() * 1.8,
        color: i % 2 === 0 ? '#00D4AA' : '#4F8CFF',
        gravity: 40
      });
    }
    fx.flashColor = '#00D4AA';
    fx.flashAlpha = 0.16;
  }

  function spawnBoomExplosion() {
    var cx = fx.width * 0.5;
    var cy = fx.height * 0.54;
    var maxR = Math.max(fx.width, fx.height) * 0.72;
    fx.shockwaves.push(
      { x: cx, y: cy, r: 16, maxR: maxR, lineWidth: 9, color: '#FFF3D1', life: 0, maxLife: 0.52 },
      { x: cx, y: cy, r: 12, maxR: maxR * 0.85, lineWidth: 6, color: '#FFB648', life: 0, maxLife: 0.62 },
      { x: cx, y: cy, r: 8, maxR: maxR * 0.68, lineWidth: 5, color: '#FF5C7A', life: 0, maxLife: 0.72 }
    );
    var boomPalette = ['#FFF7D6', '#FFB648', '#FF5C7A', '#FF3B5C', '#94A3C8'];
    for (var i = 0; i < 48; i++) {
      var a = Math.random() * Math.PI * 2;
      var spd = 70 + Math.random() * 260;
      fx.sparks.push({
        x: cx,
        y: cy,
        vx: Math.cos(a) * spd,
        vy: Math.sin(a) * spd,
        life: 0,
        maxLife: 0.45 + Math.random() * 0.55,
        size: 2.2 + Math.random() * 3.8,
        color: boomPalette[Math.floor(Math.random() * boomPalette.length)],
        gravity: 160
      });
    }
    fx.flashColor = '#FF5C7A';
    fx.flashAlpha = 0.45;
  }

  function spawnWinConfetti() {
    var colors = ['#00D4AA', '#4F8CFF', '#FFB648', '#FF5C7A', '#9B5DE5', '#F4F7FF'];
    for (var i = 0; i < 65; i++) {
      fx.confetti.push({
        x: Math.random() * fx.width,
        y: -10 - Math.random() * fx.height * 0.4,
        vx: (Math.random() - 0.5) * 95,
        vy: 65 + Math.random() * 120,
        w: 5 + Math.random() * 5,
        h: 4 + Math.random() * 6,
        rot: Math.random() * Math.PI * 2,
        vRot: (Math.random() - 0.5) * 7,
        color: colors[i % colors.length],
        life: 0,
        maxLife: 3.2 + Math.random() * 1.8
      });
    }
  }

  function getBombFractionLeft(nowMs) {
    var st = app.state;
    if (!st || st.phase !== 'playing') return 1;
    if (app.turnDeadlineMs <= 0 || app.turnTotalMs <= 0) return 1;
    var rem = Math.max(0, app.turnDeadlineMs - nowMs);
    return Math.max(0, Math.min(1, rem / app.turnTotalMs));
  }

  function getFusePoint(cx, cy, r, t) {
    // Quadratic Bezier from bomb collar top-right to fuse tip
    var p0x = cx + r * 0.24;
    var p0y = cy - r * 1.02;
    var p1x = cx + r * 0.62;
    var p1y = cy - r * 1.48;
    var p2x = cx + r * 0.96;
    var p2y = cy - r * 1.18;
    var inv = 1 - t;
    return {
      x: inv * inv * p0x + 2 * inv * t * p1x + t * t * p2x,
      y: inv * inv * p0y + 2 * inv * t * p1y + t * t * p2y,
      p0x: p0x, p0y: p0y,
      p1x: p1x, p1y: p1y,
      p2x: p2x, p2y: p2y
    };
  }

  function renderBombCanvas(nowMs) {
    if (!ctx2d) return;
    if (!fx.lastFrameMs) fx.lastFrameMs = nowMs;
    var dt = Math.min(0.05, Math.max(0.001, (nowMs - fx.lastFrameMs) / 1000));
    fx.lastFrameMs = nowMs;

    var w = fx.width;
    var h = fx.height;
    ctx2d.clearRect(0, 0, w, h);

    var st = app.state;
    var playing = Boolean(st && st.phase === 'playing');
    var frac = getBombFractionLeft(nowMs);
    var urgency = playing ? (1 - frac) : 0;

    // Update live timer pill smoothly on animation frames
    if (playing && dom.timerPill) {
      var remSec = Math.max(0, (app.turnDeadlineMs - nowMs) / 1000);
      var displaySec = remSec > 3 ? Math.ceil(remSec) + 's' : remSec.toFixed(1) + 's';
      if (dom.timerPill.textContent !== displaySec) {
        dom.timerPill.textContent = displaySec;
      }
      dom.timerPill.classList.toggle('is-warn', remSec <= 5 && remSec > 2.6);
      dom.timerPill.classList.toggle('is-danger', remSec <= 2.6);
      if (dom.syllableBadge) {
        dom.syllableBadge.classList.toggle('is-urgent', remSec <= 2.8);
      }
    }

    var cx = w * 0.5;
    var cy = h * 0.54;
    var baseR = Math.max(42, Math.min(w * 0.25, h * 0.30, 88));

    // Accelerating heartbeat pulse as timeLeft drops
    var pulseFreq = 1.5 + urgency * 7.2;
    var pulseWave = 0.5 + 0.5 * Math.sin((nowMs / 1000) * Math.PI * 2 * pulseFreq);
    var pulseScale = playing ? (1 + pulseWave * (0.025 + urgency * 0.06)) : (1 + Math.sin(nowMs / 700) * 0.015);
    var r = baseR * pulseScale;

    // Subtle jitter in the last 30% of fuse
    if (playing && urgency > 0.65) {
      var j = (urgency - 0.65) * 6.5;
      cx += (Math.random() - 0.5) * j;
      cy += (Math.random() - 0.5) * j;
    }

    // Outer Danger Glow
    var glowR = r * (1.75 + urgency * 0.75 + pulseWave * 0.25);
    var glowColor = urgency > 0.72
      ? 'rgba(255, 92, 122, ' + (0.24 + pulseWave * 0.24).toFixed(3) + ')'
      : (urgency > 0.4
        ? 'rgba(255, 182, 72, ' + (0.18 + pulseWave * 0.16).toFixed(3) + ')'
        : 'rgba(79, 140, 255, ' + (0.16 + pulseWave * 0.10).toFixed(3) + ')');

    var aura = ctx2d.createRadialGradient(cx, cy, r * 0.35, cx, cy, glowR);
    aura.addColorStop(0, glowColor);
    aura.addColorStop(1, 'rgba(11, 16, 32, 0)');
    ctx2d.fillStyle = aura;
    ctx2d.beginPath();
    ctx2d.arc(cx, cy, glowR, 0, Math.PI * 2);
    ctx2d.fill();

    // Circular Countdown Track & Arc
    var trackR = baseR * 1.34;
    ctx2d.lineWidth = 5;
    ctx2d.strokeStyle = 'rgba(148, 163, 200, 0.14)';
    ctx2d.beginPath();
    ctx2d.arc(w * 0.5, h * 0.54, trackR, 0, Math.PI * 2);
    ctx2d.stroke();

    if (playing && frac > 0) {
      var arcColor = frac > 0.5 ? '#00D4AA' : (frac > 0.25 ? '#FFB648' : '#FF5C7A');
      ctx2d.lineCap = 'round';
      ctx2d.lineWidth = 5.5;
      ctx2d.strokeStyle = arcColor;
      ctx2d.beginPath();
      ctx2d.arc(w * 0.5, h * 0.54, trackR, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * frac);
      ctx2d.stroke();
      ctx2d.lineCap = 'butt';
    }

    // Metallic Fuse Collar
    ctx2d.save();
    ctx2d.translate(cx + r * 0.17, cy - r * 0.94);
    ctx2d.rotate(0.24);
    var collarGrad = ctx2d.createLinearGradient(-14, -7, 14, 7);
    collarGrad.addColorStop(0, '#475569');
    collarGrad.addColorStop(0.5, '#94A3B8');
    collarGrad.addColorStop(1, '#334155');
    ctx2d.fillStyle = collarGrad;
    ctx2d.beginPath();
    ctx2d.moveTo(-10, -7);
    ctx2d.lineTo(10, -7);
    ctx2d.quadraticCurveTo(14, -7, 14, -3);
    ctx2d.lineTo(14, 3);
    ctx2d.quadraticCurveTo(14, 7, 10, 7);
    ctx2d.lineTo(-10, 7);
    ctx2d.quadraticCurveTo(-14, 7, -14, 3);
    ctx2d.lineTo(-14, -3);
    ctx2d.quadraticCurveTo(-14, -7, -10, -7);
    ctx2d.closePath();
    ctx2d.fill();
    ctx2d.restore();

    // Burning Braided Fuse
    var fuseT = playing ? Math.max(0.06, frac) : 0.9;
    var fp = getFusePoint(cx, cy, r, fuseT);
    ctx2d.lineCap = 'round';
    ctx2d.lineWidth = 5;
    ctx2d.strokeStyle = '#C9A87C';
    ctx2d.beginPath();
    var steps = 14;
    for (var s = 0; s <= steps; s++) {
      var u = (s / steps) * fuseT;
      var pt = getFusePoint(cx, cy, r, u);
      if (s === 0) ctx2d.moveTo(pt.x, pt.y);
      else ctx2d.lineTo(pt.x, pt.y);
    }
    ctx2d.stroke();

    // Burned tip glow & sizzling sparks
    if (playing) {
      var tipGlow = ctx2d.createRadialGradient(fp.x, fp.y, 1, fp.x, fp.y, 16);
      tipGlow.addColorStop(0, '#FFFFFF');
      tipGlow.addColorStop(0.35, '#FFB648');
      tipGlow.addColorStop(1, 'rgba(255, 92, 122, 0)');
      ctx2d.fillStyle = tipGlow;
      ctx2d.beginPath();
      ctx2d.arc(fp.x, fp.y, 16, 0, Math.PI * 2);
      ctx2d.fill();

      fx.sparkAcc += dt * (28 + urgency * 55);
      while (fx.sparkAcc >= 1) {
        fx.sparkAcc -= 1;
        spawnSpark(fp.x, fp.y, urgency);
      }
    }

    // Bomb Sphere Body
    var bodyGrad = ctx2d.createRadialGradient(cx - r * 0.3, cy - r * 0.32, r * 0.1, cx, cy, r);
    bodyGrad.addColorStop(0, '#44547E');
    bodyGrad.addColorStop(0.35, '#1D2744');
    bodyGrad.addColorStop(0.85, '#0D1326');
    bodyGrad.addColorStop(1, '#060913');
    ctx2d.fillStyle = bodyGrad;
    ctx2d.beginPath();
    ctx2d.arc(cx, cy, r, 0, Math.PI * 2);
    ctx2d.fill();

    // Rim Light + Warning Pulse Rim
    ctx2d.lineWidth = playing ? (2 + urgency * 2) : 1.5;
    ctx2d.strokeStyle = urgency > 0.7
      ? 'rgba(255, 92, 122, ' + (0.45 + pulseWave * 0.45).toFixed(2) + ')'
      : (urgency > 0.35
        ? 'rgba(255, 182, 72, ' + (0.35 + pulseWave * 0.35).toFixed(2) + ')'
        : 'rgba(148, 163, 200, 0.28)');
    ctx2d.beginPath();
    ctx2d.arc(cx, cy, r - 1, 0, Math.PI * 2);
    ctx2d.stroke();

    // Glossy Specular Highlight
    ctx2d.save();
    ctx2d.translate(cx - r * 0.32, cy - r * 0.34);
    ctx2d.rotate(-0.65);
    ctx2d.fillStyle = 'rgba(255, 255, 255, 0.13)';
    ctx2d.beginPath();
    ctx2d.ellipse(0, 0, r * 0.24, r * 0.11, 0, 0, Math.PI * 2);
    ctx2d.fill();
    ctx2d.restore();

    // Shockwave Rings
    for (var i = fx.shockwaves.length - 1; i >= 0; i--) {
      var sw = fx.shockwaves[i];
      sw.life += dt;
      if (sw.life >= sw.maxLife) {
        fx.shockwaves.splice(i, 1);
        continue;
      }
      var p = sw.life / sw.maxLife;
      var ease = 1 - Math.pow(1 - p, 3);
      var rad = sw.r + (sw.maxR - sw.r) * ease;
      ctx2d.save();
      ctx2d.globalAlpha = Math.max(0, 1 - p);
      ctx2d.lineWidth = Math.max(1, sw.lineWidth * (1 - p * 0.7));
      ctx2d.strokeStyle = sw.color;
      ctx2d.beginPath();
      ctx2d.arc(sw.x, sw.y, rad, 0, Math.PI * 2);
      ctx2d.stroke();
      ctx2d.restore();
    }

    // Sparks & Explosion Particles
    for (var j = fx.sparks.length - 1; j >= 0; j--) {
      var sp = fx.sparks[j];
      sp.life += dt;
      if (sp.life >= sp.maxLife) {
        fx.sparks.splice(j, 1);
        continue;
      }
      sp.vy += sp.gravity * dt;
      sp.x += sp.vx * dt;
      sp.y += sp.vy * dt;
      var alpha = 1 - sp.life / sp.maxLife;
      ctx2d.save();
      ctx2d.globalAlpha = alpha;
      ctx2d.fillStyle = sp.color;
      ctx2d.beginPath();
      ctx2d.arc(sp.x, sp.y, sp.size * (0.5 + alpha * 0.5), 0, Math.PI * 2);
      ctx2d.fill();
      ctx2d.restore();
    }

    // Confetti (on gameover)
    for (var k = fx.confetti.length - 1; k >= 0; k--) {
      var c = fx.confetti[k];
      c.life += dt;
      if (c.life >= c.maxLife || c.y > h + 20) {
        fx.confetti.splice(k, 1);
        continue;
      }
      c.x += c.vx * dt;
      c.y += c.vy * dt;
      c.rot += c.vRot * dt;
      ctx2d.save();
      ctx2d.translate(c.x, c.y);
      ctx2d.rotate(c.rot);
      ctx2d.globalAlpha = Math.min(1, (c.maxLife - c.life) * 1.4);
      ctx2d.fillStyle = c.color;
      ctx2d.fillRect(-c.w * 0.5, -c.h * 0.5, c.w, c.h);
      ctx2d.restore();
    }

    // Screen Flash
    if (fx.flashAlpha > 0.005) {
      ctx2d.save();
      ctx2d.globalAlpha = fx.flashAlpha;
      ctx2d.fillStyle = fx.flashColor;
      ctx2d.fillRect(0, 0, w, h);
      ctx2d.restore();
      fx.flashAlpha = Math.max(0, fx.flashAlpha - dt * 1.1);
    }

    global.requestAnimationFrame(renderBombCanvas);
  }

  // ---------------------------------------------------------------------------
  // UI Helpers
  // ---------------------------------------------------------------------------
  function showInputFeedback(msg, isError) {
    if (!dom.inputFeedback) return;
    dom.inputFeedback.textContent = msg || '';
    dom.inputFeedback.classList.toggle('is-info', !isError);
    if (app.feedbackTimer) clearTimeout(app.feedbackTimer);
    if (msg) {
      app.feedbackTimer = setTimeout(function () {
        dom.inputFeedback.textContent = '';
      }, 2400);
    }
  }

  function triggerShake(reason) {
    if (dom.wordForm) {
      dom.wordForm.classList.remove('bw-shake');
      void dom.wordForm.offsetWidth;
      dom.wordForm.classList.add('bw-shake');
    }
    if (dom.wordInput) {
      dom.wordInput.classList.add('is-error');
      setTimeout(function () {
        dom.wordInput.classList.remove('is-error');
      }, 450);
    }
    if (reason) showInputFeedback(reason, true);
  }

  function showArenaCallout(text, kind) {
    if (!dom.callout || !text) return;
    dom.callout.textContent = text;
    dom.callout.className = 'bw-callout ' + (kind === 'boom' ? 'is-boom' : 'is-pass');
    void dom.callout.offsetWidth;
    if (app.calloutTimer) clearTimeout(app.calloutTimer);
    app.calloutTimer = setTimeout(function () {
      dom.callout.classList.add('hidden');
    }, 1050);
  }

  function updateSyllableMatchHint() {
    var st = app.state;
    if (!dom.wordInput || !dom.sylMatchPill || !dom.syllableBadge) return;
    var syl = (st && st.syllable ? String(st.syllable) : '').toUpperCase();
    var val = dom.wordInput.value.trim().toUpperCase();
    var isHolder = isLocalBombHolder();
    var matches = Boolean(isHolder && syl && val.length >= 3 && val.indexOf(syl) >= 0 && /^[A-Z]+$/.test(val));
    dom.wordInput.classList.toggle('is-valid-syl', matches);
    dom.sylMatchPill.classList.toggle('hidden', !matches);
    dom.syllableBadge.classList.toggle('is-matched', matches);
  }

  function isLocalBombHolder() {
    var st = app.state;
    if (!st || st.phase !== 'playing') return false;
    var myId = AirMeshParty.getPeerId();
    if (st.bombHolderId && myId && st.bombHolderId === myId) return true;
    if (app.priv && app.priv.isHolder && (!st.bombHolderId || st.bombHolderId === app.priv.playerId)) return true;
    return false;
  }

  function renderPlayers(st) {
    if (!dom.playersRing) return;
    var players = (st && Array.isArray(st.players)) ? st.players : [];
    var myId = AirMeshParty.getPeerId();
    var holderId = st ? st.bombHolderId : '';
    var remSec = st ? Math.max(0, (app.turnDeadlineMs - performance.now()) / 1000) : 99;
    var urgent = Boolean(st && st.phase === 'playing' && remSec <= 2.8);
    var nowMs = performance.now();

    var html = '';
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      var isMe = p.id === myId;
      var isHolder = st && st.phase === 'playing' && p.id === holderId && p.alive;
      var isVictim = app.victimFlashId === p.id && nowMs < app.victimFlashUntil;
      var lives = typeof p.lives === 'number' ? p.lives : 3;

      var cls = 'bw-player-card';
      if (isMe) cls += ' is-me';
      if (isHolder) cls += ' is-holder' + (urgent ? ' is-urgent' : '');
      if (!p.alive) cls += ' is-dead';
      if (isVictim) cls += ' is-victim';

      var heartsHtml = '';
      for (var h = 0; h < 3; h++) {
        heartsHtml += '<span class="bw-heart' + (h >= lives ? ' lost' : '') + '">♥</span>';
      }

      var tag = isMe ? 'YOU' : (p.isBot ? 'BOT' : '');
      var draftHtml = '';
      if (isHolder) {
        var draftText = isMe ? dom.wordInput.value.trim() : (st.liveDraft || '');
        if (draftText) {
          draftHtml = '<div class="bw-draft-pill">' + AirMeshParty.escapeHtml(draftText.toUpperCase()) + '</div>';
        } else {
          draftHtml = '<div class="bw-draft-pill is-empty">' + (p.isBot ? 'Thinking…' : 'Typing…') + '</div>';
        }
      }

      html += [
        '<article class="' + cls + '">',
        '  <div class="bw-p-head">',
        '    <div class="bw-p-name">' + AirMeshParty.escapeHtml(p.name) + (tag ? ' <span class="bw-p-tag">' + tag + '</span>' : '') + '</div>',
        '    <div class="bw-p-score">' + (p.score || 0) + '</div>',
        '  </div>',
        '  <div class="bw-p-meta">',
        '    <div class="bw-hearts" aria-label="' + lives + ' lives">' + heartsHtml + '</div>',
        '    <span class="bw-bomb-icon">' + (!p.alive ? '💀' : (isHolder ? '💣' : '')) + '</span>',
        '  </div>',
        draftHtml,
        '</article>'
      ].join('');
    }
    dom.playersRing.innerHTML = html;
  }

  function renderGameOver(st) {
    if (!dom.gameoverOverlay) return;
    var show = Boolean(st && st.phase === 'gameover');
    dom.gameoverOverlay.classList.toggle('hidden', !show);
    if (!show) return;

    var players = Array.isArray(st.players) ? st.players.slice() : [];
    players.sort(function (a, b) {
      if (Boolean(a.alive) !== Boolean(b.alive)) return a.alive ? -1 : 1;
      return (b.score || 0) - (a.score || 0);
    });

    var myId = AirMeshParty.getPeerId();
    var alivePlayers = players.filter(function (p) { return p.alive; });
    var winnerName = st.winner || (players[0] ? players[0].name : 'Champion');
    var me = players.filter(function (p) { return p.id === myId; })[0] || null;
    var iWon = Boolean(me && (
      (alivePlayers.length === 1 && alivePlayers[0].id === me.id) ||
      (alivePlayers.length === 0 && winnerName === me.name)
    ));

    dom.gameoverTitle.textContent = iWon ? 'You Survived! 🏆' : (winnerName + ' Wins!');
    dom.gameoverSub.textContent = st.banner || (winnerName + ' is the last survivor!');

    var listHtml = '';
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      var isWinRow = i === 0 || (alivePlayers.length === 1 && p.id === alivePlayers[0].id);
      var isMeRow = p.id === myId;
      var hearts = '';
      var lives = typeof p.lives === 'number' ? p.lives : 0;
      for (var h = 0; h < 3; h++) hearts += h < lives ? '♥' : '♡';
      listHtml += [
        '<li class="bw-standing-row' + (isWinRow ? ' is-winner' : '') + (isMeRow ? ' is-me' : '') + '">',
        '  <div class="bw-standing-left">',
        '    <span class="bw-rank">' + (i + 1) + '</span>',
        '    <span class="bw-standing-name">' + AirMeshParty.escapeHtml(p.name) + (isMeRow ? ' (You)' : '') + '</span>',
        '  </div>',
        '  <div class="bw-standing-right">',
        '    <span>' + hearts + '</span>',
        '    <span class="bw-standing-score">' + (p.score || 0) + ' pts</span>',
        '  </div>',
        '</li>'
      ].join('');
    }
    dom.gameoverStandings.innerHTML = listHtml;

    var canRestart = AirMeshParty.isHost() || AirMeshParty.isNative();
    dom.playAgainBtn.classList.toggle('hidden', !canRestart);
    dom.gameoverWaitHint.classList.toggle('hidden', canRestart);
  }

  function renderState(st) {
    if (!st) return;
    var nowMs = performance.now();
    var phase = st.phase || 'waiting';
    var round = st.round || 0;
    var holderId = st.bombHolderId || '';
    var syllable = (st.syllable || '--').toUpperCase();
    var isNewTurn = (phase !== app.lastPhase) || (round !== app.lastRound) || (holderId !== app.lastHolderId);

    // Detect accepted word pass -> crisp chime + burst
    if (
      app.lastPhase === 'playing' &&
      phase === 'playing' &&
      st.lastWord &&
      round > app.lastRound
    ) {
      AirMeshParty.playSfx('boost');
      spawnPassBurst();
      showArenaCallout(st.lastWord + '!', 'pass');
    }
    app.lastAcceptedWord = st.lastWord || '';

    // Smooth bomb timer synchronization
    if (phase === 'playing') {
      var durMs = Math.max(3000, (Number(st.bombDurationSec) || 12) * 1000);
      var srvLeftMs = Math.max(0, (Number(st.timeLeft) || 0) * 1000);
      if (isNewTurn) {
        app.turnTotalMs = durMs;
        app.turnDeadlineMs = nowMs + Math.min(durMs, srvLeftMs > 0 ? srvLeftMs : durMs);
      } else if (typeof st.timeLeft === 'number') {
        var curRemMs = app.turnDeadlineMs - nowMs;
        // Server timeLeft is ceil(remMs / 1000), so valid range is [srvLeftMs - 1300, srvLeftMs + 300]
        if (curRemMs < srvLeftMs - 1300 || curRemMs > srvLeftMs + 300) {
          app.turnDeadlineMs = nowMs + srvLeftMs;
        }
      }
    } else {
      app.turnDeadlineMs = 0;
    }

    // Reset result flag when a new match starts
    if (phase === 'playing') {
      app.resultRecorded = false;
    }

    // Gameover transition: celebrate & recordResult once
    if (phase === 'gameover' && app.lastPhase !== 'gameover') {
      spawnWinConfetti();
      if (!app.resultRecorded) {
        app.resultRecorded = true;
        var myId = AirMeshParty.getPeerId();
        var players = Array.isArray(st.players) ? st.players : [];
        var me = players.filter(function (p) { return p.id === myId; })[0] || null;
        var alivePlayers = players.filter(function (p) { return p.alive; });
        var won = Boolean(me && (
          (alivePlayers.length === 1 && alivePlayers[0].id === me.id) ||
          (alivePlayers.length === 0 && st.winner === me.name)
        ));
        var myScore = me ? (me.score || 0) : 0;
        AirMeshParty.recordResult(myScore, won);
        if (won) AirMeshParty.playSfx('win');
      }
    }

    // HUD Updates
    dom.hudRound.textContent = 'Turn #' + Math.max(1, round);
    dom.hudUsed.textContent = (st.usedCount || 0) + ' words';
    var diffIdx = typeof st.difficulty === 'number' ? st.difficulty : AirMeshParty.getDifficulty();
    dom.hudDiff.textContent = DIFFICULTY_LABELS[diffIdx] || 'Normal';

    if (st.lastWord) {
      dom.hudLastWord.classList.remove('hidden');
      dom.hudLastText.textContent = st.lastWord + (st.lastWordBy ? ' (' + st.lastWordBy + ')' : '');
    } else {
      dom.hudLastWord.classList.add('hidden');
    }

    dom.hudBanner.textContent = st.banner || 'Pass the bomb before the fuse burns out!';
    dom.hudBanner.classList.toggle('is-boom', Boolean(st.banner && st.banner.indexOf('BOOM!') === 0));

    // Bomb Overlay Updates
    var myTurn = isLocalBombHolder();
    dom.holderTag.textContent = phase === 'playing'
      ? (myTurn ? 'YOUR TURN!' : (st.bombHolderName || 'Player') + "'s Bomb")
      : (phase === 'gameover' ? 'Game Over' : 'Waiting');
    dom.holderTag.classList.toggle('is-my-turn', myTurn);

    if (syllable !== app.lastSyllable || isNewTurn) {
      dom.syllableText.textContent = syllable;
      dom.syllableBadge.classList.remove('pop');
      void dom.syllableBadge.offsetWidth;
      dom.syllableBadge.classList.add('pop');
      app.lastSyllable = syllable;
    }
    if (phase !== 'playing') {
      dom.timerPill.textContent = phase === 'gameover' ? 'DONE' : '--s';
      dom.timerPill.classList.remove('is-warn', 'is-danger');
      dom.syllableBadge.classList.remove('is-urgent', 'is-matched');
    }

    // Input Dock Updates (preserve user input mid-turn, reset on new turn)
    dom.inputDock.classList.toggle('is-my-turn', myTurn);
    dom.wordInput.disabled = !myTurn;
    dom.submitBtn.disabled = !myTurn;

    if (isNewTurn) {
      if (app.typingTimer) {
        clearTimeout(app.typingTimer);
        app.typingTimer = null;
      }
      app.lastTypingVal = '';
      dom.wordInput.value = '';
      showInputFeedback('', false);
      if (myTurn) {
        setTimeout(function () {
          try { dom.wordInput.focus({ preventScroll: true }); } catch (_e) {}
        }, 30);
      }
    }

    if (myTurn) {
      dom.turnPrompt.textContent = 'Type a word containing "' + syllable + '"!';
      dom.wordInput.placeholder = 'Word with ' + syllable + '…';
      dom.liveMirror.classList.add('hidden');
    } else if (phase === 'playing') {
      dom.turnPrompt.textContent = 'Holding bomb: ' + (st.bombHolderName || 'Player');
      dom.wordInput.placeholder = 'Wait for your turn…';
      if (st.liveDraft) {
        dom.liveMirror.textContent = st.liveDraft;
        dom.liveMirror.classList.remove('hidden');
      } else {
        dom.liveMirror.classList.add('hidden');
      }
    } else {
      dom.turnPrompt.textContent = phase === 'gameover' ? 'Match finished!' : 'Waiting for game to start…';
      dom.wordInput.placeholder = 'Get ready…';
      dom.liveMirror.classList.add('hidden');
    }

    updateSyllableMatchHint();
    renderPlayers(st);
    renderGameOver(st);

    app.lastPhase = phase;
    app.lastRound = round;
    app.lastHolderId = holderId;
  }

  // ---------------------------------------------------------------------------
  // Input & Actions
  // ---------------------------------------------------------------------------
  function sendTypingDraft(force) {
    if (!isLocalBombHolder()) return;
    var val = dom.wordInput.value.trim().slice(0, 28);
    if (!force && val === app.lastTypingVal) return;
    var now = performance.now();
    if (force || now - app.lastTypingSentAt >= 75) {
      if (app.typingTimer) {
        clearTimeout(app.typingTimer);
        app.typingTimer = null;
      }
      app.lastTypingSentAt = now;
      app.lastTypingVal = val;
      AirMeshParty.sendAction('typing', { text: val });
    } else if (!app.typingTimer) {
      app.typingTimer = setTimeout(function () {
        app.typingTimer = null;
        sendTypingDraft(true);
      }, 80);
    }
  }

  if (dom.wordInput) {
    dom.wordInput.addEventListener('input', function () {
      updateSyllableMatchHint();
      sendTypingDraft(false);
      // Mirror immediately on local player's card
      if (app.state) renderPlayers(app.state);
    });
  }

  if (dom.wordForm) {
    dom.wordForm.addEventListener('submit', function (ev) {
      ev.preventDefault();
      if (!isLocalBombHolder()) return;
      var raw = dom.wordInput.value.trim();
      if (!raw) {
        AirMeshParty.playSfx('hit');
        triggerShake('Type a word first!');
        return;
      }
      AirMeshParty.sendAction('submit_word', { word: raw });
      try { dom.wordInput.focus({ preventScroll: true }); } catch (_e) {}
    });
  }

  if (dom.playAgainBtn) {
    dom.playAgainBtn.addEventListener('click', function () {
      AirMeshParty.restartGame();
    });
  }

  if (dom.gameoverExitBtn) {
    dom.gameoverExitBtn.addEventListener('click', function () {
      AirMeshParty.exitGame();
    });
  }

  // ---------------------------------------------------------------------------
  // AirMeshParty Lifecycle & Listeners
  // ---------------------------------------------------------------------------
  AirMeshParty.init({
    gameId: 'bombword',
    title: 'Bomb Word',
    minPlayers: 2,
    maxPlayers: 10
  });

  AirMeshParty.onState(function (state, room) {
    app.state = state;
    app.room = room;
    renderState(state);
  });

  AirMeshParty.onPrivate(function (priv) {
    app.priv = priv;
    if (app.state) renderState(app.state);
  });

  AirMeshParty.onEvent(function (payload) {
    if (!payload || typeof payload !== 'object') return;
    if (payload.kind === 'boom') {
      AirMeshParty.playSfx('explode');
      AirMeshParty.haptic(true);
      spawnBoomExplosion();

      if (dom.arena) {
        dom.arena.classList.remove('is-boom-shake');
        void dom.arena.offsetWidth;
        dom.arena.classList.add('is-boom-shake');
      }
      app.victimFlashId = payload.victimId || '';
      app.victimFlashUntil = performance.now() + 900;
      showArenaCallout('BOOM! ' + (payload.victimName || ''), 'boom');
      if (app.state) renderPlayers(app.state);
    } else if (payload.kind === 'sfx' && payload.name === 'hit') {
      triggerShake();
    } else if (payload.kind === 'toast' && payload.message) {
      if (isLocalBombHolder()) {
        triggerShake(payload.message);
      }
    }
  });

  // Canvas resize observer & animation loop
  if (typeof ResizeObserver === 'function' && dom.arena) {
    new ResizeObserver(resizeCanvas).observe(dom.arena);
  }
  global.addEventListener('resize', resizeCanvas);
  resizeCanvas();
  global.requestAnimationFrame(renderBombCanvas);
})(window);
