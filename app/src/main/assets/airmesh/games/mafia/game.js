/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function () {
  'use strict';

  AirMeshParty.init({
    gameId: 'mafia',
    title: 'Nightfall Mafia',
    minPlayers: 4,
    maxPlayers: 12
  });

  // ---------------------------------------------------------------------------
  // DOM References
  // ---------------------------------------------------------------------------
  var el = {
    shell: document.getElementById('mafia-shell'),
    skyCanvas: document.getElementById('sky-canvas'),
    phaseHud: document.getElementById('phase-hud'),
    phasePill: document.getElementById('phase-pill'),
    alivePill: document.getElementById('alive-pill'),
    timerPill: document.getElementById('timer-pill'),
    timerFill: document.getElementById('timer-fill'),
    phaseBanner: document.getElementById('phase-banner'),

    roleCard: document.getElementById('role-card'),
    rolePeekBtn: document.getElementById('role-peek-btn'),
    roleHiddenView: document.getElementById('role-hidden-view'),
    roleRevealedView: document.getElementById('role-revealed-view'),
    roleIcon: document.getElementById('role-icon'),
    roleTitle: document.getElementById('role-title'),
    roleTeamChip: document.getElementById('role-team-chip'),
    roleStatusText: document.getElementById('role-status-text'),
    roleDesc: document.getElementById('role-desc'),
    fellowMafiaBox: document.getElementById('fellow-mafia-box'),
    fellowMafiaNames: document.getElementById('fellow-mafia-names'),
    detectiveIntelBox: document.getElementById('detective-intel-box'),
    detectiveIntelText: document.getElementById('detective-intel-text'),

    actionCard: document.getElementById('action-card'),
    waitingPanel: document.getElementById('waiting-panel'),
    nightPanel: document.getElementById('night-panel'),
    nightTitle: document.getElementById('night-title'),
    nightRoleChip: document.getElementById('night-role-chip'),
    nightPrompt: document.getElementById('night-prompt'),
    nightTargets: document.getElementById('night-targets'),
    nightActedBanner: document.getElementById('night-acted-banner'),
    nightActedText: document.getElementById('night-acted-text'),
    villagerWatch: document.getElementById('villager-watch'),
    nightDeadBanner: document.getElementById('night-dead-banner'),

    dawnPanel: document.getElementById('dawn-panel'),
    dawnIcon: document.getElementById('dawn-icon'),
    dawnHeadline: document.getElementById('dawn-headline'),
    dawnSub: document.getElementById('dawn-sub'),
    dawnIntelCallout: document.getElementById('dawn-intel-callout'),
    dawnIntelText: document.getElementById('dawn-intel-text'),

    dayPanel: document.getElementById('day-panel'),
    voteProgress: document.getElementById('vote-progress'),
    dayPrompt: document.getElementById('day-prompt'),
    dayIntelCallout: document.getElementById('day-intel-callout'),
    dayIntelText: document.getElementById('day-intel-text'),
    voteTargets: document.getElementById('vote-targets'),
    skipVoteBtn: document.getElementById('skip-vote-btn'),
    votedBanner: document.getElementById('voted-banner'),
    votedBannerText: document.getElementById('voted-banner-text'),

    verdictPanel: document.getElementById('verdict-panel'),
    verdictIcon: document.getElementById('verdict-icon'),
    verdictHeadline: document.getElementById('verdict-headline'),
    verdictSub: document.getElementById('verdict-sub'),

    gameoverPanel: document.getElementById('gameover-panel'),
    gameoverIcon: document.getElementById('gameover-icon'),
    gameoverBadge: document.getElementById('gameover-badge'),
    gameoverHeadline: document.getElementById('gameover-headline'),
    gameoverSub: document.getElementById('gameover-sub'),
    gameoverRoster: document.getElementById('gameover-roster'),
    playAgainBtn: document.getElementById('play-again-btn'),

    rosterCard: document.getElementById('roster-card'),
    rosterSummary: document.getElementById('roster-summary'),
    rosterPills: document.getElementById('roster-pills'),

    chatStatusChip: document.getElementById('chat-status-chip'),
    chatLog: document.getElementById('chat-log'),
    quickChatRow: document.getElementById('quick-chat-row'),
    chatForm: document.getElementById('chat-form'),
    chatInput: document.getElementById('chat-input'),
    chatSendBtn: document.getElementById('chat-send-btn')
  };

  // ---------------------------------------------------------------------------
  // Role Metadata
  // ---------------------------------------------------------------------------
  var ROLE_META = {
    Mafia: {
      icon: '🗡️',
      team: 'Mafia',
      chipClass: 'am-chip-danger',
      cardClass: 'role-mafia',
      desc: 'Eliminate one townsfolk each night. Blend in during the day until Mafia outnumbers the Town.'
    },
    Doctor: {
      icon: '🩺',
      team: 'Town',
      chipClass: 'am-chip-mint',
      cardClass: 'role-doctor',
      desc: 'Choose one player (including yourself) each night to protect from a Mafia attack.'
    },
    Detective: {
      icon: '🔎',
      team: 'Town',
      chipClass: 'am-chip-blue',
      cardClass: 'role-detective',
      desc: 'Investigate one suspect each night to learn whether they are Mafia or Innocent.'
    },
    Villager: {
      icon: '🏮',
      team: 'Town',
      chipClass: 'am-chip-warn',
      cardClass: 'role-villager',
      desc: 'Watch reactions closely in Town Square chat and vote out the hidden Mafia.'
    }
  };

  // ---------------------------------------------------------------------------
  // Local View State
  // ---------------------------------------------------------------------------
  var state = {
    game: null,
    priv: null,
    rolePeeked: false,
    lastPhaseKey: '',
    prevPhase: '',
    prevDayNumber: 0,
    phaseTotalSec: 20,
    deadlineMs: 0,
    pendingNightTarget: null,
    pendingVoteTarget: null,
    resultRecorded: false,
    inspectHistory: [],
    renderedChatIds: new Set()
  };

  function findPlayer(players, id) {
    if (!Array.isArray(players)) return null;
    for (var i = 0; i < players.length; i++) {
      if (players[i].id === id) return players[i];
    }
    return null;
  }

  function defaultPhaseDuration(phase) {
    if (phase === 'night') return 20;
    if (phase === 'dawn') return 5;
    if (phase === 'day') return 35;
    if (phase === 'vote_result') return 5;
    return 1;
  }

  function initialsOf(name) {
    var s = String(name || '?').trim();
    if (!s) return '?';
    var parts = s.split(/[\s-]+/);
    if (parts.length >= 2) {
      return (parts[0].charAt(0) + parts[1].charAt(0)).toUpperCase();
    }
    return s.slice(0, 2).toUpperCase();
  }

  function triggerCardFx(node, cls) {
    if (!node) return;
    node.classList.remove(cls);
    void node.offsetWidth;
    node.classList.add(cls);
  }

  // ---------------------------------------------------------------------------
  // Atmospheric Sky & Village Canvas Renderer
  // ---------------------------------------------------------------------------
  var SkyScene = (function () {
    var ctx = el.skyCanvas ? el.skyCanvas.getContext('2d') : null;
    var w = 360;
    var h = 640;
    var dpr = 1;
    var stars = [];
    var fireflies = [];
    var clouds = [];

    var PALETTES = {
      night: {
        top: [5, 8, 22],
        mid: [12, 22, 52],
        bot: [20, 34, 68],
        stars: 1.0,
        moon: 1.0,
        sun: 0.0,
        sunY: 1.15,
        clouds: 0.08,
        fireflies: 1.0,
        windows: 0.85
      },
      dawn: {
        top: [26, 22, 56],
        mid: [176, 82, 82],
        bot: [244, 166, 94],
        stars: 0.25,
        moon: 0.15,
        sun: 0.95,
        sunY: 0.74,
        clouds: 0.35,
        fireflies: 0.2,
        windows: 0.35
      },
      day: {
        top: [24, 58, 104],
        mid: [64, 122, 174],
        bot: [224, 182, 126],
        stars: 0.0,
        moon: 0.0,
        sun: 1.0,
        sunY: 0.24,
        clouds: 0.55,
        fireflies: 0.0,
        windows: 0.05
      },
      vote_result: {
        top: [28, 18, 42],
        mid: [108, 42, 62],
        bot: [198, 104, 72],
        stars: 0.35,
        moon: 0.25,
        sun: 0.45,
        sunY: 0.82,
        clouds: 0.25,
        fireflies: 0.35,
        windows: 0.55
      },
      town_win: {
        top: [20, 56, 86],
        mid: [54, 134, 146],
        bot: [246, 202, 114],
        stars: 0.0,
        moon: 0.0,
        sun: 1.0,
        sunY: 0.32,
        clouds: 0.5,
        fireflies: 0.65,
        windows: 0.4
      },
      mafia_win: {
        top: [18, 6, 14],
        mid: [76, 14, 30],
        bot: [142, 28, 44],
        stars: 0.85,
        moon: 1.0,
        sun: 0.0,
        sunY: 1.15,
        clouds: 0.14,
        fireflies: 0.8,
        windows: 0.2
      }
    };

    var cur = {
      top: [5, 8, 22],
      mid: [12, 22, 52],
      bot: [20, 34, 68],
      stars: 1.0,
      moon: 1.0,
      sun: 0.0,
      sunY: 1.15,
      clouds: 0.08,
      fireflies: 1.0,
      windows: 0.85
    };
    var targetKey = 'night';

    function seedParticles() {
      stars = [];
      for (var i = 0; i < 68; i++) {
        stars.push({
          x: Math.random(),
          y: Math.random() * 0.72,
          r: 0.6 + Math.random() * 1.6,
          phase: Math.random() * Math.PI * 2,
          speed: 0.8 + Math.random() * 2.2
        });
      }
      fireflies = [];
      for (var j = 0; j < 20; j++) {
        fireflies.push({
          x: Math.random(),
          y: 0.45 + Math.random() * 0.48,
          vx: (Math.random() - 0.5) * 0.014,
          vy: (Math.random() - 0.5) * 0.01,
          phase: Math.random() * Math.PI * 2
        });
      }
      clouds = [];
      for (var k = 0; k < 5; k++) {
        clouds.push({
          x: Math.random(),
          y: 0.14 + k * 0.09,
          w: 0.24 + Math.random() * 0.2,
          speed: 0.005 + Math.random() * 0.007
        });
      }
    }

    function resize() {
      if (!el.skyCanvas || !ctx) return;
      dpr = Math.min(window.devicePixelRatio || 1, 2);
      w = Math.max(300, window.innerWidth || 360);
      h = Math.max(400, window.innerHeight || 640);
      el.skyCanvas.width = Math.round(w * dpr);
      el.skyCanvas.height = Math.round(h * dpr);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }

    function lerp(a, b, t) {
      return a + (b - a) * t;
    }

    function lerpRgb(arrA, arrB, t) {
      arrA[0] = lerp(arrA[0], arrB[0], t);
      arrA[1] = lerp(arrA[1], arrB[1], t);
      arrA[2] = lerp(arrA[2], arrB[2], t);
    }

    function rgbStr(arr, alpha) {
      return 'rgba(' + Math.round(arr[0]) + ',' + Math.round(arr[1]) + ',' + Math.round(arr[2]) + ',' + alpha + ')';
    }

    function setTarget(phase, winner) {
      if (phase === 'gameover') {
        targetKey = winner === 'Mafia' ? 'mafia_win' : 'town_win';
      } else if (PALETTES[phase]) {
        targetKey = phase;
      } else {
        targetKey = 'night';
      }
    }

    function drawVillageSilhouette(nowSec) {
      var baseY = h * 0.9;
      ctx.fillStyle = targetKey === 'mafia_win' ? '#13050B' : '#080D1C';
      ctx.beginPath();
      ctx.moveTo(0, h);
      ctx.lineTo(0, baseY);
      var rooftops = [
        [0.04, 0.02], [0.09, -0.05], [0.14, 0.01], [0.19, 0.01],
        [0.24, -0.07], [0.29, 0.0], [0.36, 0.02], [0.43, -0.04],
        [0.50, 0.01], [0.58, -0.06], [0.65, 0.02], [0.73, -0.03],
        [0.80, 0.01], [0.87, -0.08], [0.94, 0.0], [1.0, 0.02]
      ];
      for (var i = 0; i < rooftops.length; i++) {
        ctx.lineTo(rooftops[i][0] * w, baseY + rooftops[i][1] * h);
      }
      ctx.lineTo(w, h);
      ctx.closePath();
      ctx.fill();

      // Warm lit cottage windows during night/verdict
      if (cur.windows > 0.04) {
        var winPositions = [
          [0.09, 0.005], [0.24, -0.012], [0.43, 0.005], [0.58, -0.008], [0.87, -0.018]
        ];
        for (var j = 0; j < winPositions.length; j++) {
          var flicker = 0.8 + 0.2 * Math.sin(nowSec * 2.1 + j * 1.7);
          ctx.fillStyle = 'rgba(255, 194, 96,' + (cur.windows * 0.65 * flicker).toFixed(3) + ')';
          var wx = winPositions[j][0] * w - 4;
          var wy = baseY + winPositions[j][1] * h;
          ctx.fillRect(wx, wy, 7, 9);
        }
      }
    }

    var lastTs = 0;
    function frame(ts) {
      if (!ctx) return;
      var dt = Math.min(0.05, lastTs ? (ts - lastTs) / 1000 : 0.016);
      lastTs = ts;
      var nowSec = ts / 1000;
      var pal = PALETTES[targetKey] || PALETTES.night;
      var k = Math.min(1, dt * 2.2);

      lerpRgb(cur.top, pal.top, k);
      lerpRgb(cur.mid, pal.mid, k);
      lerpRgb(cur.bot, pal.bot, k);
      cur.stars = lerp(cur.stars, pal.stars, k);
      cur.moon = lerp(cur.moon, pal.moon, k);
      cur.sun = lerp(cur.sun, pal.sun, k);
      cur.sunY = lerp(cur.sunY, pal.sunY, k);
      cur.clouds = lerp(cur.clouds, pal.clouds, k);
      cur.fireflies = lerp(cur.fireflies, pal.fireflies, k);
      cur.windows = lerp(cur.windows, pal.windows, k);

      // Sky gradient
      var grad = ctx.createLinearGradient(0, 0, 0, h);
      grad.addColorStop(0, rgbStr(cur.top, 1));
      grad.addColorStop(0.55, rgbStr(cur.mid, 1));
      grad.addColorStop(1, rgbStr(cur.bot, 1));
      ctx.fillStyle = grad;
      ctx.fillRect(0, 0, w, h);

      // Stars
      if (cur.stars > 0.02) {
        for (var i = 0; i < stars.length; i++) {
          var s = stars[i];
          var tw = 0.45 + 0.55 * Math.sin(nowSec * s.speed + s.phase);
          ctx.fillStyle = 'rgba(235, 244, 255,' + (cur.stars * tw * 0.85).toFixed(3) + ')';
          ctx.beginPath();
          ctx.arc(s.x * w, s.y * h, s.r, 0, Math.PI * 2);
          ctx.fill();
        }
      }

      // Moon (silver by night, blood-crimson on Mafia win)
      if (cur.moon > 0.02) {
        var mx = w * 0.82;
        var my = h * 0.16;
        var mr = Math.min(w, h) * 0.065;
        var isBloodMoon = targetKey === 'mafia_win';
        var halo = ctx.createRadialGradient(mx, my, mr * 0.4, mx, my, mr * 3.2);
        halo.addColorStop(0, isBloodMoon ? 'rgba(255, 76, 98,' + (0.38 * cur.moon) + ')' : 'rgba(186, 212, 255,' + (0.28 * cur.moon) + ')');
        halo.addColorStop(1, 'rgba(0,0,0,0)');
        ctx.fillStyle = halo;
        ctx.beginPath();
        ctx.arc(mx, my, mr * 3.2, 0, Math.PI * 2);
        ctx.fill();

        ctx.fillStyle = isBloodMoon ? 'rgba(255, 118, 128,' + cur.moon + ')' : 'rgba(242, 247, 255,' + cur.moon + ')';
        ctx.beginPath();
        ctx.arc(mx, my, mr, 0, Math.PI * 2);
        ctx.fill();
      }

      // Rising / Daylight Sun
      if (cur.sun > 0.02) {
        var sx = w * 0.5;
        var sy = h * cur.sunY;
        var sr = Math.min(w, h) * 0.09;
        var sunHalo = ctx.createRadialGradient(sx, sy, sr * 0.3, sx, sy, sr * 4.0);
        sunHalo.addColorStop(0, 'rgba(255, 224, 148,' + (0.55 * cur.sun) + ')');
        sunHalo.addColorStop(0.5, 'rgba(255, 174, 92,' + (0.22 * cur.sun) + ')');
        sunHalo.addColorStop(1, 'rgba(255, 160, 80, 0)');
        ctx.fillStyle = sunHalo;
        ctx.beginPath();
        ctx.arc(sx, sy, sr * 4.0, 0, Math.PI * 2);
        ctx.fill();

        ctx.fillStyle = 'rgba(255, 236, 178,' + cur.sun + ')';
        ctx.beginPath();
        ctx.arc(sx, sy, sr, 0, Math.PI * 2);
        ctx.fill();
      }

      // Soft drifting clouds
      if (cur.clouds > 0.02) {
        for (var c = 0; c < clouds.length; c++) {
          var cl = clouds[c];
          cl.x += cl.speed * dt;
          if (cl.x > 1.25) cl.x = -0.25;
          var cx = cl.x * w;
          var cy = cl.y * h;
          var cw = cl.w * w;
          ctx.fillStyle = 'rgba(255, 240, 224,' + (cur.clouds * 0.25).toFixed(3) + ')';
          ctx.beginPath();
          ctx.ellipse(cx, cy, cw * 0.5, 16, 0, 0, Math.PI * 2);
          ctx.fill();
        }
      }

      // Village skyline
      drawVillageSilhouette(nowSec);

      // Fireflies / Golden motes
      if (cur.fireflies > 0.02) {
        for (var f = 0; f < fireflies.length; f++) {
          var ff = fireflies[f];
          ff.x = (ff.x + ff.vx * dt + 1) % 1;
          ff.y += ff.vy * dt;
          if (ff.y < 0.35 || ff.y > 0.94) ff.vy *= -1;
          var pulse = 0.35 + 0.65 * Math.sin(nowSec * 2.4 + ff.phase);
          var color = targetKey === 'mafia_win' ? '255, 92, 122' : '255, 214, 118';
          ctx.fillStyle = 'rgba(' + color + ',' + (cur.fireflies * pulse * 0.72).toFixed(3) + ')';
          ctx.beginPath();
          ctx.arc(ff.x * w, ff.y * h, 2.1, 0, Math.PI * 2);
          ctx.fill();
        }
      }

      requestAnimationFrame(frame);
    }

    function init() {
      if (!ctx) return;
      seedParticles();
      resize();
      window.addEventListener('resize', resize);
      requestAnimationFrame(frame);
    }

    return { init: init, setTarget: setTarget };
  })();

  // ---------------------------------------------------------------------------
  // Theme & Phase Helpers
  // ---------------------------------------------------------------------------
  function applyTheme(phase, winner) {
    var cls = 'theme-night';
    if (phase === 'dawn') cls = 'theme-dawn';
    else if (phase === 'day') cls = 'theme-day';
    else if (phase === 'vote_result') cls = 'theme-verdict';
    else if (phase === 'gameover') cls = winner === 'Mafia' ? 'theme-mafia-win' : 'theme-town-win';

    el.shell.classList.remove(
      'theme-night', 'theme-dawn', 'theme-day', 'theme-verdict', 'theme-town-win', 'theme-mafia-win'
    );
    el.shell.classList.add(cls);
    SkyScene.setTarget(phase, winner);
  }

  function updateTimerDisplay() {
    var st = state.game;
    if (!st || st.phase === 'waiting' || st.phase === 'gameover' || state.deadlineMs <= 0) {
      el.timerPill.textContent = st && st.phase === 'gameover' ? 'Done' : '--';
      el.timerPill.classList.remove('is-urgent');
      el.timerFill.style.width = st && st.phase === 'gameover' ? '0%' : '100%';
      return;
    }
    var remMs = Math.max(0, state.deadlineMs - Date.now());
    var remSec = Math.ceil(remMs / 1000);
    el.timerPill.textContent = remSec + 's';
    el.timerPill.classList.toggle('is-urgent', remSec > 0 && remSec <= 5);
    var totalMs = Math.max(1000, state.phaseTotalSec * 1000);
    var pct = Math.max(0, Math.min(100, (remMs / totalMs) * 100));
    el.timerFill.style.width = pct.toFixed(1) + '%';
  }

  // ---------------------------------------------------------------------------
  // Rendering
  // ---------------------------------------------------------------------------
  function renderHud(st) {
    var phase = st.phase || 'waiting';
    var dayNum = st.dayNumber || st.round || 1;
    var players = Array.isArray(st.players) ? st.players : [];
    var aliveCount = 0;
    for (var i = 0; i < players.length; i++) {
      if (players[i].alive) aliveCount++;
    }

    var pillLabel = '🕯️ Lobby';
    if (phase === 'night') pillLabel = '🌙 Night ' + dayNum;
    else if (phase === 'dawn') pillLabel = '🌅 Dawn ' + dayNum;
    else if (phase === 'day') pillLabel = '☀️ Day ' + dayNum;
    else if (phase === 'vote_result') pillLabel = '⚖️ Verdict';
    else if (phase === 'gameover') pillLabel = '🏁 Finale';

    el.phasePill.textContent = pillLabel;
    el.alivePill.textContent = aliveCount + '/' + players.length + ' Alive';
    el.phaseBanner.textContent = st.banner || 'Nightfall Mafia';
    updateTimerDisplay();
  }

  function renderRoleCard(st, priv, me) {
    var phase = st.phase || 'waiting';
    if (phase === 'waiting' || !priv || !priv.role) {
      el.roleCard.classList.add('hidden');
      return;
    }

    el.roleCard.classList.remove('hidden');
    var role = priv.role || 'Villager';
    var meta = ROLE_META[role] || ROLE_META.Villager;

    el.roleCard.classList.remove('role-mafia', 'role-doctor', 'role-detective', 'role-villager');
    el.roleCard.classList.add(meta.cardClass);

    el.rolePeekBtn.setAttribute('aria-expanded', state.rolePeeked ? 'true' : 'false');
    el.roleHiddenView.classList.toggle('hidden', state.rolePeeked);
    el.roleRevealedView.classList.toggle('hidden', !state.rolePeeked);

    el.roleIcon.textContent = meta.icon;
    el.roleTitle.textContent = role;
    el.roleTeamChip.textContent = meta.team;
    el.roleTeamChip.className = 'am-chip ' + meta.chipClass;
    var alive = me ? Boolean(me.alive) : true;
    el.roleStatusText.textContent = (alive ? 'Alive' : '👻 Eliminated') + ' · Tap to hide';
    el.roleDesc.textContent = meta.desc;

    var fellow = Array.isArray(priv.fellowMafia) ? priv.fellowMafia : [];
    if (role === 'Mafia') {
      el.fellowMafiaBox.classList.remove('hidden');
      el.fellowMafiaNames.textContent = fellow.length > 0 ? fellow.join(', ') : 'Solo Mafia (only you)';
    } else {
      el.fellowMafiaBox.classList.add('hidden');
    }

    var intel = priv.inspectResult || '';
    if (role === 'Detective' && (intel || state.inspectHistory.length > 0)) {
      el.detectiveIntelBox.classList.remove('hidden');
      el.detectiveIntelText.textContent = intel || state.inspectHistory[state.inspectHistory.length - 1];
    } else {
      el.detectiveIntelBox.classList.add('hidden');
    }
  }

  function showOnlyPanel(panelEl) {
    var all = [el.waitingPanel, el.nightPanel, el.dawnPanel, el.dayPanel, el.verdictPanel, el.gameoverPanel];
    for (var i = 0; i < all.length; i++) {
      all[i].classList.toggle('hidden', all[i] !== panelEl);
    }
  }

  function renderNightPanel(st, priv, me) {
    showOnlyPanel(el.nightPanel);
    var players = Array.isArray(st.players) ? st.players : [];
    var myId = AirMeshParty.getPeerId();
    var role = (priv && priv.role) || 'Villager';
    var alive = me ? Boolean(me.alive) : true;
    var acted = Boolean(priv && priv.acted) || Boolean(state.pendingNightTarget);
    var fellow = (priv && Array.isArray(priv.fellowMafia)) ? priv.fellowMafia : [];

    el.nightRoleChip.textContent = role;
    el.nightTargets.innerHTML = '';
    el.nightActedBanner.classList.add('hidden');
    el.villagerWatch.classList.add('hidden');
    el.nightDeadBanner.classList.add('hidden');

    if (!alive) {
      el.nightTitle.textContent = 'Resting in Shadows';
      el.nightPrompt.textContent = 'You were eliminated and cannot take night actions.';
      el.nightDeadBanner.classList.remove('hidden');
      return;
    }

    if (role === 'Villager') {
      el.nightTitle.textContent = 'Night Watch';
      el.nightPrompt.textContent = 'Stay alert until sunrise.';
      el.villagerWatch.classList.remove('hidden');
      return;
    }

    var actionVerb = 'Select';
    if (role === 'Mafia') {
      el.nightTitle.textContent = 'Mafia Hit';
      el.nightPrompt.textContent = acted ? 'Target chosen for tonight.' : 'Choose a townsfolk to eliminate tonight:';
      actionVerb = 'Eliminate';
    } else if (role === 'Doctor') {
      el.nightTitle.textContent = 'Medical Protection';
      el.nightPrompt.textContent = acted ? 'Protection assigned for tonight.' : 'Choose one player to save tonight:';
      actionVerb = 'Protect';
    } else if (role === 'Detective') {
      el.nightTitle.textContent = 'Midnight Investigation';
      el.nightPrompt.textContent = acted ? 'Inspection complete.' : 'Choose one player to investigate tonight:';
      actionVerb = 'Inspect';
    }

    var targets = [];
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      if (!p.alive) continue;
      if (role === 'Detective' && p.id === myId && players.length > 1) continue;
      targets.push(p);
    }

    for (var j = 0; j < targets.length; j++) {
      var tgt = targets[j];
      var isAllyMafia = role === 'Mafia' && (tgt.id === myId || fellow.indexOf(tgt.name) >= 0);
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'target-btn' +
        (state.pendingNightTarget === tgt.id ? ' is-selected' : '') +
        (isAllyMafia ? ' is-mafia-ally' : '');
      btn.disabled = acted || isAllyMafia;

      var metaText = isAllyMafia ? 'Fellow Mafia' : (tgt.id === myId ? actionVerb + ' (You)' : actionVerb);
      btn.innerHTML =
        '<div class="target-head">' +
          '<span class="target-avatar">' + AirMeshParty.escapeHtml(initialsOf(tgt.name)) + '</span>' +
          '<span class="target-name">' + AirMeshParty.escapeHtml(tgt.name) + '</span>' +
        '</div>' +
        '<span class="target-meta">' + AirMeshParty.escapeHtml(metaText) + '</span>';

      (function (targetId, targetName, blocked) {
        btn.addEventListener('click', function () {
          if (blocked || state.pendingNightTarget || (state.priv && state.priv.acted)) return;
          state.pendingNightTarget = targetId;
          AirMeshParty.playSfx('tap');
          AirMeshParty.haptic(false);
          AirMeshParty.sendAction('night_action', { targetId: targetId });
          renderAll();
        });
      })(tgt.id, tgt.name, isAllyMafia);

      el.nightTargets.appendChild(btn);
    }

    if (acted) {
      el.nightActedBanner.classList.remove('hidden');
      if (role === 'Detective' && priv && priv.inspectResult) {
        el.nightActedText.textContent = '🔎 ' + priv.inspectResult;
      } else {
        el.nightActedText.textContent = '✓ Night action locked in. Waiting for dawn…';
      }
    }
  }

  function renderDawnPanel(st, priv) {
    showOnlyPanel(el.dawnPanel);
    var summary = st.dawnSummary || st.banner || 'Dawn breaks over the village.';
    var someoneSaved = summary.toLowerCase().indexOf('saved') >= 0;
    var someoneEliminated = summary.toLowerCase().indexOf('eliminated') >= 0;

    el.dawnIcon.textContent = someoneEliminated ? '🕯️' : (someoneSaved ? '🛡️' : '🌅');
    el.dawnHeadline.textContent = summary;
    el.dawnSub.textContent = someoneEliminated
      ? 'A grim morning in the village. Prepare to debate in Town Square.'
      : 'Everyone wakes safely. Compare notes in Town Square!';

    var intel = priv && priv.role === 'Detective' ? priv.inspectResult : '';
    if (intel) {
      el.dawnIntelCallout.classList.remove('hidden');
      el.dawnIntelText.textContent = '🔎 Your Night Intel: ' + intel;
    } else {
      el.dawnIntelCallout.classList.add('hidden');
    }
  }

  function renderDayPanel(st, priv, me) {
    showOnlyPanel(el.dayPanel);
    var players = Array.isArray(st.players) ? st.players : [];
    var votedIds = Array.isArray(st.votedIds) ? st.votedIds : [];
    var myId = AirMeshParty.getPeerId();
    var alive = me ? Boolean(me.alive) : true;
    var iVoted = votedIds.indexOf(myId) >= 0 || Boolean(state.pendingVoteTarget);

    var alivePlayers = [];
    for (var i = 0; i < players.length; i++) {
      if (players[i].alive) alivePlayers.push(players[i]);
    }

    el.voteProgress.textContent = votedIds.length + '/' + alivePlayers.length + ' Voted';

    var intel = priv && priv.role === 'Detective' ? priv.inspectResult : '';
    if (intel) {
      el.dayIntelCallout.classList.remove('hidden');
      el.dayIntelText.textContent = '🔎 Your Latest Intel: ' + intel;
    } else {
      el.dayIntelCallout.classList.add('hidden');
    }

    if (!alive) {
      el.dayPrompt.textContent = 'You are eliminated. Watch the Town Square deliberations.';
    } else if (iVoted) {
      el.dayPrompt.textContent = 'Your ballot is in the box. Waiting for remaining votes…';
    } else {
      el.dayPrompt.textContent = 'Discuss leads in chat, then tap a suspect to vote (or Skip).';
    }

    el.voteTargets.innerHTML = '';
    for (var j = 0; j < alivePlayers.length; j++) {
      var p = alivePlayers[j];
      var hasVoted = votedIds.indexOf(p.id) >= 0;
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'target-btn' + (state.pendingVoteTarget === p.id ? ' is-selected' : '');
      btn.disabled = !alive || iVoted;

      var tag = (p.id === myId ? '(You) ' : '') + (hasVoted ? '✓ Voted' : 'Vote Out');
      btn.innerHTML =
        '<div class="target-head">' +
          '<span class="target-avatar">' + AirMeshParty.escapeHtml(initialsOf(p.name)) + '</span>' +
          '<span class="target-name">' + AirMeshParty.escapeHtml(p.name) + '</span>' +
        '</div>' +
        '<span class="target-meta">' + AirMeshParty.escapeHtml(tag) + '</span>';

      (function (targetId) {
        btn.addEventListener('click', function () {
          if (!alive || iVoted) return;
          state.pendingVoteTarget = targetId;
          AirMeshParty.playSfx('tap');
          AirMeshParty.haptic(false);
          AirMeshParty.sendAction('vote', { targetId: targetId });
          renderAll();
        });
      })(p.id);

      el.voteTargets.appendChild(btn);
    }

    el.skipVoteBtn.disabled = !alive || iVoted;
    el.skipVoteBtn.classList.toggle('hidden', !alive);
    el.votedBanner.classList.toggle('hidden', !(alive && iVoted));
    if (state.pendingVoteTarget === 'skip') {
      el.votedBannerText.textContent = '✓ You voted to Skip. Waiting for the rest of the Town…';
    } else {
      el.votedBannerText.textContent = '✓ Vote cast! Waiting for the rest of the Town…';
    }
  }

  function renderVerdictPanel(st) {
    showOnlyPanel(el.verdictPanel);
    var hasEjected = Boolean(st.ejectedId || st.ejectedName);
    el.verdictIcon.textContent = hasEjected ? '⚖️' : '🕊️';
    el.verdictHeadline.textContent = st.banner || 'Vote concluded.';
    el.verdictSub.textContent = hasEjected
      ? (st.ejectedName + ' has been exiled from the village. Night approaches…')
      : 'No one was exiled today. Prepare for nightfall…';
  }

  function renderGameOverPanel(st, priv, me) {
    showOnlyPanel(el.gameoverPanel);
    var winner = st.winner || 'Town';
    var myRole = (priv && priv.role) || (me && me.role) || 'Villager';
    var won = winner === 'Mafia' ? (myRole === 'Mafia') : (myRole !== 'Mafia');

    el.gameoverIcon.textContent = winner === 'Town' ? '🌅' : '🩸';
    el.gameoverBadge.textContent = won ? 'YOU WON!' : 'DEFEAT';
    el.gameoverBadge.className = 'am-chip ' + (won ? 'am-chip-mint' : 'am-chip-danger');
    el.gameoverHeadline.textContent = st.banner || (winner + ' Wins!');
    el.gameoverSub.textContent = 'Your Role: ' + myRole + ' · Score: ' + (me ? (me.score || 0) : 0);

    var players = Array.isArray(st.players) ? st.players : [];
    var myId = AirMeshParty.getPeerId();
    var html = '';
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      var r = p.role || 'Villager';
      var meta = ROLE_META[r] || ROLE_META.Villager;
      var statusIcon = p.alive ? '💚' : '💀';
      var youTag = p.id === myId ? ' (You)' : '';
      html +=
        '<li class="reveal-row' + (p.alive ? '' : ' is-dead') + '">' +
          '<div class="reveal-left">' +
            '<span aria-hidden="true">' + statusIcon + '</span>' +
            '<span class="reveal-name">' + AirMeshParty.escapeHtml(p.name + youTag) + '</span>' +
          '</div>' +
          '<div class="reveal-right">' +
            '<span class="am-chip ' + meta.chipClass + '">' + AirMeshParty.escapeHtml(meta.icon + ' ' + r) + '</span>' +
            '<span class="am-chip am-chip-muted">' + (p.score || 0) + ' pts</span>' +
          '</div>' +
        '</li>';
    }
    el.gameoverRoster.innerHTML = html;
    el.playAgainBtn.classList.remove('hidden');
  }

  function renderRosterStrip(st) {
    var phase = st.phase || 'waiting';
    if (phase === 'waiting' || phase === 'gameover') {
      el.rosterCard.classList.add('hidden');
      return;
    }
    el.rosterCard.classList.remove('hidden');
    var players = Array.isArray(st.players) ? st.players : [];
    var votedIds = Array.isArray(st.votedIds) ? st.votedIds : [];
    var myId = AirMeshParty.getPeerId();
    var aliveCount = 0;
    var html = '';

    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      if (p.alive) aliveCount++;
      var isMe = p.id === myId;
      var voted = phase === 'day' && p.alive && votedIds.indexOf(p.id) >= 0;
      var cls = 'roster-pill' + (isMe ? ' is-me' : '') + (p.alive ? '' : ' is-dead') + (voted ? ' has-voted' : '');
      var prefix = p.alive ? (voted ? '✓ ' : '') : '💀 ';
      var suffix = isMe ? ' (You)' : (p.isBot ? ' 🤖' : '');
      html += '<li class="' + cls + '">' + AirMeshParty.escapeHtml(prefix + p.name + suffix) + '</li>';
    }
    el.rosterPills.innerHTML = html;
    el.rosterSummary.textContent = aliveCount + ' living';
  }

  function renderChatControls(st) {
    var phase = st.phase || 'waiting';
    var nightLock = phase === 'night';
    el.chatInput.disabled = nightLock;
    el.chatSendBtn.disabled = nightLock;
    el.chatInput.placeholder = nightLock ? 'Silence falls until dawn…' : 'Speak in Town Square…';
    el.chatStatusChip.textContent = nightLock ? 'Night Silence' : 'Live';
    el.chatStatusChip.className = 'am-chip ' + (nightLock ? 'am-chip-muted' : 'am-chip-mint');
    el.quickChatRow.classList.toggle('hidden', phase !== 'day');
  }

  function appendChatEntry(entry) {
    if (!entry || entry.id == null) return;
    if (state.renderedChatIds.has(entry.id)) return;
    state.renderedChatIds.add(entry.id);

    var myId = AirMeshParty.getPeerId();
    var div = document.createElement('div');
    var cls = 'am-chat-msg';
    if (entry.system) cls += ' system';
    if (entry.correct) cls += ' correct';
    if (entry.senderId === myId) cls += ' is-me';
    div.className = cls;

    if (entry.system) {
      div.textContent = '★ ' + (entry.text || '');
    } else {
      var senderSpan = document.createElement('span');
      senderSpan.className = 'am-chat-sender';
      senderSpan.textContent = (entry.senderName || 'Player') + ':';
      div.appendChild(senderSpan);
      div.appendChild(document.createTextNode(entry.text || ''));
    }

    el.chatLog.appendChild(div);
    while (el.chatLog.children.length > 50) {
      el.chatLog.removeChild(el.chatLog.firstChild);
    }
    el.chatLog.scrollTop = el.chatLog.scrollHeight;
  }

  function syncChatFromState(st) {
    var list = Array.isArray(st.chat) ? st.chat : [];
    if (list.length === 0) {
      state.renderedChatIds.clear();
      el.chatLog.innerHTML = '';
      return;
    }
    // If server cleared chat on restart, reset local log
    if (state.renderedChatIds.size > list.length + 5) {
      var firstId = list[0].id;
      if (!state.renderedChatIds.has(firstId)) {
        state.renderedChatIds.clear();
        el.chatLog.innerHTML = '';
      }
    }
    for (var i = 0; i < list.length; i++) {
      appendChatEntry(list[i]);
    }
  }

  function renderAll() {
    var st = state.game;
    if (!st) return;
    var priv = state.priv;
    var myId = AirMeshParty.getPeerId();
    var me = findPlayer(st.players, myId);

    applyTheme(st.phase, st.winner);
    renderHud(st);
    renderRoleCard(st, priv, me);
    renderRosterStrip(st);
    renderChatControls(st);

    switch (st.phase) {
      case 'night':
        renderNightPanel(st, priv, me);
        break;
      case 'dawn':
        renderDawnPanel(st, priv);
        break;
      case 'day':
        renderDayPanel(st, priv, me);
        break;
      case 'vote_result':
        renderVerdictPanel(st);
        break;
      case 'gameover':
        renderGameOverPanel(st, priv, me);
        break;
      default:
        showOnlyPanel(el.waitingPanel);
        break;
    }
  }

  // ---------------------------------------------------------------------------
  // Incoming Network Handlers
  // ---------------------------------------------------------------------------
  function handleState(st) {
    if (!st || st.gameId !== 'mafia') return;
    var prevPhase = state.prevPhase;
    var phase = st.phase || 'waiting';
    var dayNum = st.dayNumber || st.round || 1;
    var phaseKey = phase + ':' + dayNum;

    // Detect fresh match start
    if (phase === 'night' && dayNum === 1 && (prevPhase === 'gameover' || prevPhase === 'waiting' || !prevPhase)) {
      state.rolePeeked = false;
      state.inspectHistory = [];
      state.resultRecorded = false;
      state.renderedChatIds.clear();
      el.chatLog.innerHTML = '';
    }

    if (phase !== 'gameover') {
      state.resultRecorded = false;
    }

    if (phaseKey !== state.lastPhaseKey) {
      state.lastPhaseKey = phaseKey;
      state.pendingNightTarget = null;
      state.pendingVoteTarget = null;
      state.phaseTotalSec = Math.max(Number(st.timeLeft) || 0, defaultPhaseDuration(phase));

      if (phase === 'dawn') {
        var sum = (st.dawnSummary || '').toLowerCase();
        if (sum.indexOf('eliminated') >= 0) {
          triggerCardFx(el.actionCard, 'fx-shake');
          AirMeshParty.haptic(true);
        } else if (sum.indexOf('saved') >= 0) {
          triggerCardFx(el.actionCard, 'fx-glow');
        }
      } else if (phase === 'vote_result' && st.ejectedId) {
        triggerCardFx(el.actionCard, 'fx-shake');
        AirMeshParty.haptic(false);
      }
    }

    if (typeof st.timeLeft === 'number' && st.timeLeft > 0) {
      state.deadlineMs = Date.now() + st.timeLeft * 1000;
      if (st.timeLeft > state.phaseTotalSec) state.phaseTotalSec = st.timeLeft;
    } else {
      state.deadlineMs = 0;
    }

    state.game = st;
    state.prevPhase = phase;
    state.prevDayNumber = dayNum;

    syncChatFromState(st);
    renderAll();

    if (phase === 'gameover' && !state.resultRecorded) {
      state.resultRecorded = true;
      var myId = AirMeshParty.getPeerId();
      var me = findPlayer(st.players, myId);
      var myRole = (state.priv && state.priv.role) || (me && me.role) || 'Villager';
      var won = st.winner === 'Mafia' ? (myRole === 'Mafia') : (myRole !== 'Mafia');
      var score = me ? (Number(me.score) || 0) : 0;
      AirMeshParty.playSfx(won ? 'win' : 'hit');
      AirMeshParty.haptic(true);
      AirMeshParty.recordResult(score, won);
    }
  }

  function handlePrivate(priv) {
    if (!priv || priv.gameId !== 'mafia') return;
    state.priv = priv;
    if (priv.acted) {
      state.pendingNightTarget = null;
    }
    if (priv.role === 'Detective' && priv.inspectResult) {
      if (state.inspectHistory[state.inspectHistory.length - 1] !== priv.inspectResult) {
        state.inspectHistory.push(priv.inspectResult);
      }
    }
    if (state.game) {
      renderAll();
    }
  }

  function handleIncomingChat(entry) {
    appendChatEntry(entry);
  }

  function handleEvent(payload) {
    if (!payload) return;
    if (payload.kind === 'sfx' && payload.name === 'explode') {
      triggerCardFx(el.actionCard, 'fx-shake');
    } else if (payload.kind === 'sfx' && payload.name === 'perfect') {
      triggerCardFx(el.actionCard, 'fx-glow');
    }
  }

  // ---------------------------------------------------------------------------
  // UI Event Bindings
  // ---------------------------------------------------------------------------
  el.rolePeekBtn.addEventListener('click', function () {
    state.rolePeeked = !state.rolePeeked;
    AirMeshParty.playSfx('tap');
    if (state.game) {
      renderRoleCard(state.game, state.priv, findPlayer(state.game.players, AirMeshParty.getPeerId()));
    }
  });

  el.skipVoteBtn.addEventListener('click', function () {
    if (!state.game || state.game.phase !== 'day') return;
    var myId = AirMeshParty.getPeerId();
    var me = findPlayer(state.game.players, myId);
    var votedIds = Array.isArray(state.game.votedIds) ? state.game.votedIds : [];
    if (!me || !me.alive || votedIds.indexOf(myId) >= 0 || state.pendingVoteTarget) return;
    state.pendingVoteTarget = 'skip';
    AirMeshParty.playSfx('tap');
    AirMeshParty.haptic(false);
    AirMeshParty.sendAction('vote', { targetId: 'skip' });
    renderAll();
  });

  el.playAgainBtn.addEventListener('click', function () {
    AirMeshParty.playSfx('tap');
    AirMeshParty.restartGame();
  });

  el.chatForm.addEventListener('submit', function (ev) {
    ev.preventDefault();
    var txt = (el.chatInput.value || '').trim();
    if (!txt) return;
    AirMeshParty.sendAction('chat', { text: txt });
    el.chatInput.value = '';
  });

  var quickBtns = el.quickChatRow ? el.quickChatRow.querySelectorAll('.quick-chip') : [];
  for (var i = 0; i < quickBtns.length; i++) {
    quickBtns[i].addEventListener('click', function () {
      var msg = this.getAttribute('data-msg');
      if (!msg) return;
      AirMeshParty.playSfx('tap');
      AirMeshParty.sendAction('chat', { text: msg });
    });
  }

  // ---------------------------------------------------------------------------
  // Boot
  // ---------------------------------------------------------------------------
  SkyScene.init();
  setInterval(updateTimerDisplay, 250);

  AirMeshParty.onState(handleState);
  AirMeshParty.onPrivate(handlePrivate);
  AirMeshParty.onChat(handleIncomingChat);
  AirMeshParty.onEvent(handleEvent);
})();
