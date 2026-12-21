/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function (global) {
  'use strict';

  var Party = global.AirMeshParty;
  if (!Party) return;

  Party.init({
    gameId: 'bluff',
    title: 'Bluff Clash',
    minPlayers: 3,
    maxPlayers: 10
  });

  // ---------------------------------------------------------------------------
  // DOM References
  // ---------------------------------------------------------------------------
  var dom = {
    fxCanvas: document.getElementById('fx-canvas'),
    hud: document.getElementById('bluff-hud'),
    roundPill: document.getElementById('round-pill'),
    multPill: document.getElementById('mult-pill'),
    phasePill: document.getElementById('phase-pill'),
    timerPill: document.getElementById('timer-pill'),
    timerFill: document.getElementById('timer-fill'),
    phaseBanner: document.getElementById('phase-banner'),
    scoreboardStrip: document.getElementById('scoreboard-strip'),

    viewWaiting: document.getElementById('view-waiting'),
    waitingCountChip: document.getElementById('waiting-count-chip'),
    waitingPlayers: document.getElementById('waiting-players'),
    waitingBotsBtn: document.getElementById('waiting-bots-btn'),
    waitingStartBtn: document.getElementById('waiting-start-btn'),
    waitingGuestMsg: document.getElementById('waiting-guest-msg'),

    viewAnswering: document.getElementById('view-answering'),
    answerProgressLabel: document.getElementById('answer-progress-label'),
    answerProgressFill: document.getElementById('answer-progress-fill'),
    promptsContainer: document.getElementById('prompts-container'),
    answeringWaitBanner: document.getElementById('answering-wait-banner'),

    viewVoting: document.getElementById('view-voting'),
    clashIndexPill: document.getElementById('clash-index-pill'),
    clashStatusPill: document.getElementById('clash-status-pill'),
    votePromptText: document.getElementById('vote-prompt-text'),
    hypeLeftLabel: document.getElementById('hype-left-label'),
    hypeCenterLabel: document.getElementById('hype-center-label'),
    hypeRightLabel: document.getElementById('hype-right-label'),
    hypeFillA: document.getElementById('hype-fill-a'),
    hypeFillB: document.getElementById('hype-fill-b'),
    hypeSpark: document.getElementById('hype-spark'),
    contenderBanner: document.getElementById('contender-banner'),
    cardA: document.getElementById('card-a'),
    cardB: document.getElementById('card-b'),
    authorA: document.getElementById('author-a'),
    authorB: document.getElementById('author-b'),
    answerA: document.getElementById('answer-a'),
    answerB: document.getElementById('answer-b'),
    tallyA: document.getElementById('tally-a'),
    tallyB: document.getElementById('tally-b'),
    btnVoteA: document.getElementById('btn-vote-a'),
    btnVoteB: document.getElementById('btn-vote-b'),

    viewGameover: document.getElementById('view-gameover'),
    winnerHeadline: document.getElementById('winner-headline'),
    myFinalSummary: document.getElementById('my-final-summary'),
    podiumStage: document.getElementById('podium-stage'),
    standingsCount: document.getElementById('standings-count'),
    standingsList: document.getElementById('standings-list'),
    playAgainBtn: document.getElementById('play-again-btn'),
    gameoverExitBtn: document.getElementById('gameover-exit-btn')
  };

  // ---------------------------------------------------------------------------
  // Local Client State
  // ---------------------------------------------------------------------------
  var appState = {
    room: null,
    game: null,
    priv: null,
    phaseKey: '',
    timerTotalSec: 28,
    timerAnchorLeftSec: 0,
    timerAnchorMs: 0,
    promptsSig: '',
    draftsByIdx: {},
    editingByIdx: {},
    optimisticSubmits: {},
    localVotes: {},
    revealedMatchupKey: '',
    gameoverRecorded: false,
    lastMyScore: 0,
    lastServerCheerMs: 0
  };

  // ---------------------------------------------------------------------------
  // HTML5 Canvas Confetti & Stage Spark FX
  // ---------------------------------------------------------------------------
  var fx = (function () {
    var canvas = dom.fxCanvas;
    var ctx = canvas ? canvas.getContext('2d') : null;
    var width = 0;
    var height = 0;
    var dpr = 1;
    var particles = [];
    var rings = [];
    var rafId = 0;
    var lastTs = 0;

    var PALETTE = ['#4F8CFF', '#FF5C7A', '#00D4AA', '#FFD166', '#9B5DE5', '#FFFFFF'];

    function resize() {
      if (!canvas) return;
      dpr = Math.min(global.devicePixelRatio || 1, 2);
      width = global.innerWidth || 360;
      height = global.innerHeight || 640;
      canvas.width = Math.max(1, Math.floor(width * dpr));
      canvas.height = Math.max(1, Math.floor(height * dpr));
      if (ctx) ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }

    function ensureLoop() {
      if (rafId || !ctx || document.hidden) return;
      lastTs = performance.now();
      rafId = global.requestAnimationFrame(tick);
    }

    function tick(ts) {
      rafId = 0;
      if (!ctx) return;
      var dt = Math.min(0.05, Math.max(0.001, (ts - lastTs) / 1000));
      lastTs = ts;

      ctx.clearRect(0, 0, width, height);

      for (var r = rings.length - 1; r >= 0; r--) {
        var ring = rings[r];
        ring.age += dt;
        var p = ring.age / ring.life;
        if (p >= 1) {
          rings.splice(r, 1);
          continue;
        }
        var rad = ring.maxRadius * (1 - Math.pow(1 - p, 3));
        ctx.save();
        ctx.globalAlpha = (1 - p) * 0.65;
        ctx.strokeStyle = ring.color;
        ctx.lineWidth = Math.max(1.5, (1 - p) * 6);
        ctx.beginPath();
        ctx.arc(ring.x, ring.y, rad, 0, Math.PI * 2);
        ctx.stroke();
        ctx.restore();
      }

      for (var i = particles.length - 1; i >= 0; i--) {
        var pt = particles[i];
        pt.age += dt;
        if (pt.age >= pt.life || pt.y > height + 30) {
          particles.splice(i, 1);
          continue;
        }
        pt.vy += pt.gravity * dt;
        pt.vx *= Math.pow(0.985, dt * 60);
        pt.vy *= Math.pow(0.99, dt * 60);
        pt.x += pt.vx * dt;
        pt.y += pt.vy * dt;
        pt.rot += pt.vRot * dt;

        var alpha = pt.age > pt.life * 0.72
          ? Math.max(0, 1 - (pt.age - pt.life * 0.72) / (pt.life * 0.28))
          : 1;

        ctx.save();
        ctx.translate(pt.x, pt.y);
        ctx.rotate(pt.rot);
        ctx.globalAlpha = alpha;
        ctx.fillStyle = pt.color;
        if (pt.shape === 'rect') {
          var scaleY = Math.cos(pt.age * pt.spinPhase);
          ctx.fillRect(-pt.size * 0.5, -pt.size * 0.28 * scaleY, pt.size, pt.size * 0.56);
        } else {
          ctx.beginPath();
          ctx.arc(0, 0, pt.size * 0.4, 0, Math.PI * 2);
          ctx.fill();
        }
        ctx.restore();
      }

      if ((particles.length > 0 || rings.length > 0) && !document.hidden) {
        rafId = global.requestAnimationFrame(tick);
      }
    }

    function burstConfetti(xRatio, yRatio, count, accentColor) {
      if (!ctx) return;
      resize();
      var cx = width * (xRatio == null ? 0.5 : xRatio);
      var cy = height * (yRatio == null ? 0.45 : yRatio);
      var n = count || 58;
      for (var i = 0; i < n; i++) {
        var angle = -Math.PI * 0.5 + (Math.random() - 0.5) * Math.PI * 1.45;
        var speed = 180 + Math.random() * 440;
        var color = (accentColor && Math.random() < 0.35)
          ? accentColor
          : PALETTE[Math.floor(Math.random() * PALETTE.length)];
        particles.push({
          x: cx + (Math.random() - 0.5) * 24,
          y: cy + (Math.random() - 0.5) * 16,
          vx: Math.cos(angle) * speed,
          vy: Math.sin(angle) * speed - 60,
          gravity: 540 + Math.random() * 240,
          size: 6 + Math.random() * 6,
          rot: Math.random() * Math.PI * 2,
          vRot: (Math.random() - 0.5) * 11,
          spinPhase: 8 + Math.random() * 8,
          shape: Math.random() < 0.78 ? 'rect' : 'circle',
          color: color,
          age: 0,
          life: 1.5 + Math.random() * 1.1
        });
      }
      if (particles.length > 260) {
        particles.splice(0, particles.length - 260);
      }
      ensureLoop();
    }

    function burstShockwave(xRatio, yRatio, color) {
      if (!ctx) return;
      resize();
      rings.push({
        x: width * (xRatio == null ? 0.5 : xRatio),
        y: height * (yRatio == null ? 0.45 : yRatio),
        maxRadius: Math.min(width, height) * 0.45,
        color: color || '#FFD166',
        age: 0,
        life: 0.65
      });
      ensureLoop();
    }

    resize();
    global.addEventListener('resize', resize);
    document.addEventListener('visibilitychange', function () {
      if (!document.hidden && (particles.length > 0 || rings.length > 0)) {
        ensureLoop();
      }
    });

    return {
      burstConfetti: burstConfetti,
      burstShockwave: burstShockwave
    };
  })();

  // ---------------------------------------------------------------------------
  // Helpers
  // ---------------------------------------------------------------------------
  function myPeerId() {
    return Party.getPeerId();
  }

  function defaultPhaseDuration(phase) {
    if (phase === 'answering') return 28;
    if (phase === 'voting') return 16;
    if (phase === 'matchup_result') return 4.5;
    return 10;
  }

  function resetMatchClientState() {
    appState.phaseKey = '';
    appState.promptsSig = '';
    appState.draftsByIdx = {};
    appState.editingByIdx = {};
    appState.optimisticSubmits = {};
    appState.localVotes = {};
    appState.revealedMatchupKey = '';
    appState.gameoverRecorded = false;
    appState.lastMyScore = 0;
  }

  function syncTimerFromState(st) {
    var key = [st.phase || '', st.round || 0, st.activeMatchupIdx || 0].join(':');
    var serverLeft = Math.max(0, Number(st.timeLeft) || 0);
    if (key !== appState.phaseKey) {
      appState.phaseKey = key;
      appState.timerTotalSec = Math.max(serverLeft, defaultPhaseDuration(st.phase));
      appState.revealedMatchupKey = '';
      if (st.phase !== 'gameover') {
        appState.gameoverRecorded = false;
      }
    } else if (serverLeft > appState.timerTotalSec) {
      appState.timerTotalSec = serverLeft;
    }
    appState.timerAnchorLeftSec = serverLeft;
    appState.timerAnchorMs = Date.now();
  }

  function updateTimerUi() {
    var st = appState.game;
    if (!st || st.phase === 'waiting' || st.phase === 'gameover') {
      dom.timerPill.textContent = '--';
      dom.timerPill.classList.remove('urgent');
      dom.timerFill.style.width = '0%';
      return;
    }
    var elapsedSec = Math.max(0, (Date.now() - appState.timerAnchorMs) / 1000);
    var rem = Math.max(0, appState.timerAnchorLeftSec - elapsedSec);
    var ceilSec = Math.ceil(rem);
    var total = Math.max(1, appState.timerTotalSec);
    var pct = Math.max(0, Math.min(100, (rem / total) * 100));

    dom.timerPill.textContent = ceilSec + 's';
    dom.timerPill.classList.toggle('urgent', ceilSec <= 5 && rem > 0);
    dom.timerFill.style.width = pct.toFixed(1) + '%';
  }

  function formatPhaseLabel(phase) {
    switch (phase) {
      case 'answering': return 'Writing';
      case 'voting': return 'Voting';
      case 'matchup_result': return 'Reveal';
      case 'gameover': return 'Finale';
      default: return 'Lobby';
    }
  }

  // ---------------------------------------------------------------------------
  // Rendering: HUD & Scoreboard
  // ---------------------------------------------------------------------------
  function renderHud(st) {
    var showHud = Boolean(st && st.phase && st.phase !== 'waiting');
    dom.hud.classList.toggle('hidden', !showHud);
    if (!showHud) return;

    var round = Number(st.round) || 1;
    var totalRounds = Number(st.totalRounds) || 3;
    dom.roundPill.textContent = 'Round ' + Math.min(round, totalRounds) + '/' + totalRounds;

    if (round >= 3) {
      dom.multPill.textContent = '3× TRIPLE PTS!';
      dom.multPill.className = 'am-chip am-chip-danger';
    } else if (round === 2) {
      dom.multPill.textContent = '2× DOUBLE PTS';
      dom.multPill.className = 'am-chip am-chip-warn';
    } else {
      dom.multPill.textContent = '1× PTS';
      dom.multPill.className = 'am-chip am-chip-blue';
    }

    dom.phasePill.textContent = formatPhaseLabel(st.phase);
    dom.phaseBanner.textContent = st.banner || '';

    var players = Array.isArray(st.players) ? st.players.slice() : [];
    players.sort(function (a, b) { return (b.score || 0) - (a.score || 0); });

    var meId = myPeerId();
    var m = st.currentMatchup || null;
    var votedSet = {};
    if (m && Array.isArray(m.votedIds)) {
      for (var v = 0; v < m.votedIds.length; v++) votedSet[m.votedIds[v]] = true;
    }

    var html = '';
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      var isMe = p.id === meId;
      var acted = Boolean(votedSet[p.id]);
      var cls = 'score-pill' + (isMe ? ' is-me' : '') + (acted ? ' has-acted' : '');
      html += '<div class="' + cls + '">';
      if (acted) html += '<span class="score-pill-dot" title="Voted"></span>';
      html += '<span class="score-pill-name">' + Party.escapeHtml(p.name || 'Player') + (isMe ? ' (You)' : '') + '</span>';
      html += '<span class="score-pill-val">' + (p.score || 0) + '</span>';
      html += '</div>';
    }
    dom.scoreboardStrip.innerHTML = html;
    updateTimerUi();
  }

  // ---------------------------------------------------------------------------
  // Rendering: Waiting View
  // ---------------------------------------------------------------------------
  function renderWaiting(st, room) {
    var players = (st && Array.isArray(st.players))
      ? st.players
      : (room && Array.isArray(room.players) ? room.players : []);
    var amHost = Party.isHost();

    dom.waitingCountChip.textContent = players.length + '/10 Players';

    var html = '';
    var meId = myPeerId();
    for (var i = 0; i < players.length; i++) {
      var p = players[i];
      var pid = p.id || p.peerId;
      var cls = 'am-player-chip' + (p.isBot ? ' is-bot' : '');
      var tag = p.isHost ? ' ★' : (p.isBot ? ' 🤖' : (pid === meId ? ' (You)' : ''));
      html += '<li class="' + cls + '">' + Party.escapeHtml(p.name || pid) + Party.escapeHtml(tag) + '</li>';
    }
    dom.waitingPlayers.innerHTML = html || '<li class="am-player-chip">Connecting to room…</li>';

    dom.waitingBotsBtn.classList.toggle('hidden', !amHost);
    dom.waitingStartBtn.classList.toggle('hidden', !amHost);
    dom.waitingStartBtn.textContent = players.length < 3 ? 'Fill Bots & Start' : 'Start Clash';
    dom.waitingGuestMsg.classList.toggle('hidden', amHost);
  }

  // ---------------------------------------------------------------------------
  // Rendering: Answering Phase (Preserves active textarea focus)
  // ---------------------------------------------------------------------------
  function renderAnswering(st, priv) {
    var submittedCount = Number(st.submittedCount) || 0;
    var totalExpected = Math.max(1, Number(st.totalExpected) || 1);
    var pct = Math.min(100, Math.round((submittedCount / totalExpected) * 100));

    dom.answerProgressLabel.textContent = submittedCount + ' / ' + totalExpected + ' Locked';
    dom.answerProgressFill.style.width = pct + '%';

    var prompts = (priv && Array.isArray(priv.myPrompts)) ? priv.myPrompts : [];
    var sig = (st.round || 0) + '|' + prompts.map(function (p) {
      return p.matchupIdx + ':' + (p.prompt || '');
    }).join('|');

    if (sig !== appState.promptsSig) {
      appState.promptsSig = sig;
      appState.draftsByIdx = {};
      appState.editingByIdx = {};
      appState.optimisticSubmits = {};
      buildPromptCards(prompts);
    } else {
      syncPromptCards(prompts);
    }

    var allDone = prompts.length > 0 && prompts.every(function (p) {
      var idx = p.matchupIdx;
      var serverDone = Boolean(p.submitted);
      var optDone = Boolean(appState.optimisticSubmits[idx]);
      return (serverDone || optDone) && !appState.editingByIdx[idx];
    });
    dom.answeringWaitBanner.classList.toggle('hidden', !allDone);
  }

  function buildPromptCards(prompts) {
    dom.promptsContainer.innerHTML = '';
    if (!prompts.length) {
      dom.promptsContainer.innerHTML =
        '<div class="am-card"><div class="wait-sub">Dealing your bluff prompts…</div></div>';
      return;
    }

    for (var i = 0; i < prompts.length; i++) {
      (function (item, orderIdx) {
        var mIdx = item.matchupIdx;
        var card = document.createElement('article');
        card.className = 'prompt-card';
        card.setAttribute('data-matchup-idx', String(mIdx));

        var head = document.createElement('div');
        head.className = 'prompt-card-head';

        var labelChip = document.createElement('span');
        labelChip.className = 'am-chip am-chip-blue';
        labelChip.textContent = prompts.length > 1
          ? ('PROMPT ' + (orderIdx + 1) + ' OF ' + prompts.length)
          : 'YOUR PROMPT';

        var statusChip = document.createElement('span');
        statusChip.className = 'am-chip am-chip-muted prompt-status-chip';
        statusChip.textContent = 'Write Bluff';

        head.appendChild(labelChip);
        head.appendChild(statusChip);

        var question = document.createElement('h2');
        question.className = 'prompt-question';
        question.textContent = item.prompt || '';

        var textarea = document.createElement('textarea');
        textarea.className = 'bluff-textarea';
        textarea.rows = 2;
        textarea.maxLength = 110;
        textarea.setAttribute('enterkeyhint', 'send');
        textarea.setAttribute('autocomplete', 'off');
        textarea.placeholder = 'Type a hilarious, clever bluff…';
        textarea.value = item.answer || appState.draftsByIdx[mIdx] || '';

        var foot = document.createElement('div');
        foot.className = 'prompt-foot';

        var counter = document.createElement('span');
        counter.className = 'char-counter';
        counter.textContent = textarea.value.length + '/110';

        var actions = document.createElement('div');
        actions.className = 'prompt-actions-row';

        var editBtn = document.createElement('button');
        editBtn.type = 'button';
        editBtn.className = 'am-btn am-btn-ghost am-btn-sm prompt-edit-btn hidden';
        editBtn.textContent = 'Edit';

        var submitBtn = document.createElement('button');
        submitBtn.type = 'button';
        submitBtn.className = 'am-btn am-btn-mint prompt-submit-btn';
        submitBtn.textContent = 'Send Bluff';

        actions.appendChild(editBtn);
        actions.appendChild(submitBtn);
        foot.appendChild(counter);
        foot.appendChild(actions);

        card.appendChild(head);
        card.appendChild(question);
        card.appendChild(textarea);
        card.appendChild(foot);
        dom.promptsContainer.appendChild(card);

        function updateCounter() {
          var len = textarea.value.length;
          counter.textContent = len + '/110';
          counter.classList.toggle('near-limit', len >= 90);
        }

        function doSubmit() {
          var text = (textarea.value || '').trim().slice(0, 110);
          if (!text) {
            Party.showToast('Write a bluff before sending!');
            Party.playSfx('hit');
            textarea.focus();
            return;
          }
          appState.draftsByIdx[mIdx] = text;
          appState.optimisticSubmits[mIdx] = text;
          appState.editingByIdx[mIdx] = false;
          Party.sendAction('submit_answer', { matchupIdx: mIdx, text: text });
          Party.playSfx('coin');
          Party.haptic(false);
          syncPromptCards(appState.priv && appState.priv.myPrompts ? appState.priv.myPrompts : prompts);
        }

        textarea.addEventListener('input', function () {
          appState.draftsByIdx[mIdx] = textarea.value;
          updateCounter();
        });

        textarea.addEventListener('keydown', function (ev) {
          if (ev.key === 'Enter' && !ev.shiftKey) {
            ev.preventDefault();
            doSubmit();
          }
        });

        submitBtn.addEventListener('click', doSubmit);

        editBtn.addEventListener('click', function () {
          appState.editingByIdx[mIdx] = true;
          syncPromptCards(appState.priv && appState.priv.myPrompts ? appState.priv.myPrompts : prompts);
          textarea.focus();
        });
      })(prompts[i], i);
    }

    syncPromptCards(prompts);
  }

  function syncPromptCards(prompts) {
    var cards = dom.promptsContainer.querySelectorAll('.prompt-card');
    for (var i = 0; i < cards.length; i++) {
      var card = cards[i];
      var mIdx = parseInt(card.getAttribute('data-matchup-idx'), 10);
      var item = null;
      for (var j = 0; j < prompts.length; j++) {
        if (prompts[j].matchupIdx === mIdx) { item = prompts[j]; break; }
      }
      if (!item) continue;

      var textarea = card.querySelector('.bluff-textarea');
      var statusChip = card.querySelector('.prompt-status-chip');
      var editBtn = card.querySelector('.prompt-edit-btn');
      var submitBtn = card.querySelector('.prompt-submit-btn');
      var counter = card.querySelector('.char-counter');

      var isEditing = Boolean(appState.editingByIdx[mIdx]);
      var isLocked = (Boolean(item.submitted) || Boolean(appState.optimisticSubmits[mIdx])) && !isEditing;

      if (item.submitted && item.answer && !isEditing && document.activeElement !== textarea) {
        textarea.value = item.answer;
        counter.textContent = textarea.value.length + '/110';
        counter.classList.toggle('near-limit', textarea.value.length >= 90);
      }

      card.classList.toggle('is-submitted', isLocked);
      textarea.disabled = isLocked;
      editBtn.classList.toggle('hidden', !isLocked);
      submitBtn.classList.toggle('hidden', isLocked);

      if (isLocked) {
        statusChip.className = 'am-chip am-chip-mint prompt-status-chip';
        statusChip.textContent = 'Locked In ✓';
      } else {
        statusChip.className = 'am-chip am-chip-muted prompt-status-chip';
        statusChip.textContent = isEditing ? 'Editing…' : 'Write Bluff';
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Rendering: Voting & Matchup Result Phase
  // ---------------------------------------------------------------------------
  function renderVoting(st) {
    var m = st.currentMatchup;
    if (!m) return;

    var round = Number(st.round) || 1;
    var activeIdx = Number(st.activeMatchupIdx) || 0;
    var totalM = Math.max(1, Number(st.totalMatchups) || 1);
    var isReveal = st.phase === 'matchup_result';
    var meId = myPeerId();
    var isContender = (meId === m.playerAId || meId === m.playerBId);

    var voteKey = round + ':' + m.idx;
    var localChoice = appState.localVotes[voteKey] || '';
    var hasVotedOnServer = Array.isArray(m.votedIds) && m.votedIds.indexOf(meId) >= 0;
    var hasVoted = Boolean(localChoice || hasVotedOnServer);

    dom.clashIndexPill.textContent = 'CLASH ' + (activeIdx + 1) + ' OF ' + totalM;
    dom.votePromptText.textContent = m.prompt || '';
    dom.answerA.textContent = m.answerA || '—';
    dom.answerB.textContent = m.answerB || '—';

    var players = Array.isArray(st.players) ? st.players : [];
    var eligibleVoters = 0;
    for (var i = 0; i < players.length; i++) {
      if (players[i].id !== m.playerAId && players[i].id !== m.playerBId) eligibleVoters++;
    }
    var votesCast = Array.isArray(m.votedIds) ? m.votedIds.length : 0;

    // Reset dynamic state classes
    dom.cardA.classList.remove('is-voted', 'is-winner', 'is-loser');
    dom.cardB.classList.remove('is-voted', 'is-winner', 'is-loser');
    dom.tallyA.classList.remove('winner');
    dom.tallyB.classList.remove('winner');
    dom.hypeCenterLabel.classList.remove('is-sweep');

    if (!isReveal) {
      dom.clashStatusPill.className = hasVoted ? 'am-chip am-chip-blue' : 'am-chip am-chip-mint';
      dom.clashStatusPill.textContent = isContender ? 'ON STAGE' : (hasVoted ? 'VOTE LOCKED ✓' : 'VOTE NOW');

      dom.authorA.textContent = 'Contender A';
      dom.authorB.textContent = 'Contender B';
      dom.authorA.classList.remove('revealed');
      dom.authorB.classList.remove('revealed');

      dom.tallyA.classList.add('hidden');
      dom.tallyB.classList.add('hidden');

      dom.hypeLeftLabel.textContent = 'OPTION A';
      dom.hypeRightLabel.textContent = 'OPTION B';
      dom.hypeCenterLabel.textContent = 'VOTES: ' + votesCast + ' / ' + Math.max(1, eligibleVoters);
      dom.hypeFillA.style.width = '50%';
      dom.hypeFillB.style.width = '50%';
      dom.hypeSpark.style.left = '50%';

      dom.contenderBanner.classList.toggle('hidden', !isContender);
      dom.btnVoteA.classList.toggle('hidden', isContender);
      dom.btnVoteB.classList.toggle('hidden', isContender);

      if (!isContender) {
        dom.cardA.classList.toggle('is-voted', localChoice === 'A');
        dom.cardB.classList.toggle('is-voted', localChoice === 'B');
        dom.btnVoteA.textContent = localChoice === 'A' ? '✓ Voted A' : 'Vote A';
        dom.btnVoteB.textContent = localChoice === 'B' ? '✓ Voted B' : 'Vote B';
      }
    } else {
      var votesA = Number(m.votesA) || 0;
      var votesB = Number(m.votesB) || 0;
      var aWon = votesA > votesB;
      var bWon = votesB > votesA;
      var isSweep = (votesA > 0 && votesB === 0) || (votesB > 0 && votesA === 0);

      dom.clashStatusPill.className = 'am-chip am-chip-warn';
      dom.clashStatusPill.textContent = isSweep ? 'SWEEP! 🔥' : (aWon || bWon ? 'WINNER!' : 'TIE CLASH!');

      dom.authorA.textContent = (m.playerAName || 'Player A') + (aWon ? ' 🏆' : '');
      dom.authorB.textContent = (m.playerBName || 'Player B') + (bWon ? ' 🏆' : '');
      dom.authorA.classList.add('revealed');
      dom.authorB.classList.add('revealed');

      dom.tallyA.textContent = votesA + (votesA === 1 ? ' Vote' : ' Votes') + (aWon && isSweep ? ' · SWEEP!' : '');
      dom.tallyB.textContent = votesB + (votesB === 1 ? ' Vote' : ' Votes') + (bWon && isSweep ? ' · SWEEP!' : '');
      dom.tallyA.classList.remove('hidden');
      dom.tallyB.classList.remove('hidden');
      dom.tallyA.classList.toggle('winner', aWon);
      dom.tallyB.classList.toggle('winner', bWon);

      if (aWon) {
        dom.cardA.classList.add('is-winner');
        dom.cardB.classList.add('is-loser');
      } else if (bWon) {
        dom.cardB.classList.add('is-winner');
        dom.cardA.classList.add('is-loser');
      }

      var totalVotes = votesA + votesB;
      var pctA = totalVotes > 0 ? Math.round((votesA / totalVotes) * 100) : 50;
      var pctB = 100 - pctA;

      dom.hypeLeftLabel.textContent = (m.playerAName || 'A') + ' · ' + votesA;
      dom.hypeRightLabel.textContent = votesB + ' · ' + (m.playerBName || 'B');
      if (isSweep) {
        dom.hypeCenterLabel.textContent = '🔥 BLUFF SWEEP (+150)';
        dom.hypeCenterLabel.classList.add('is-sweep');
      } else if (votesA === votesB) {
        dom.hypeCenterLabel.textContent = '⚡ SPLIT HYPE';
      } else {
        dom.hypeCenterLabel.textContent = pctA + '% — ' + pctB + '%';
      }

      dom.hypeFillA.style.width = pctA + '%';
      dom.hypeFillB.style.width = pctB + '%';
      dom.hypeSpark.style.left = pctA + '%';

      dom.contenderBanner.classList.add('hidden');
      dom.btnVoteA.classList.add('hidden');
      dom.btnVoteB.classList.add('hidden');

      var revealKey = round + ':' + m.idx;
      if (appState.revealedMatchupKey !== revealKey) {
        appState.revealedMatchupKey = revealKey;
        var burstX = aWon ? 0.3 : (bWon ? 0.7 : 0.5);
        var burstColor = aWon ? '#4F8CFF' : (bWon ? '#FF5C7A' : '#FFD166');
        fx.burstConfetti(burstX, 0.48, isSweep ? 85 : 58, burstColor);
        fx.burstShockwave(burstX, 0.48, burstColor);
        Party.haptic(true);

        if (Date.now() - appState.lastServerCheerMs > 400) {
          Party.playSfx('cheer');
        }
        var myEarned = (meId === m.playerAId && votesA > 0) || (meId === m.playerBId && votesB > 0);
        if (myEarned) {
          setTimeout(function () {
            Party.playSfx('coin');
          }, 220);
        }
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Rendering: Gameover Podium
  // ---------------------------------------------------------------------------
  function renderGameover(st) {
    var players = Array.isArray(st.players) ? st.players.slice() : [];
    var meId = myPeerId();

    players.sort(function (a, b) {
      var diff = (b.score || 0) - (a.score || 0);
      if (diff !== 0) return diff;
      if (a.id === meId) return -1;
      if (b.id === meId) return 1;
      return String(a.name || '').localeCompare(String(b.name || ''));
    });

    var topPlayer = players[0] || null;
    var topScore = topPlayer ? (topPlayer.score || 0) : 0;
    var me = null;
    var myRank = 0;
    for (var i = 0; i < players.length; i++) {
      if (players[i].id === meId) {
        me = players[i];
        myRank = i + 1;
        break;
      }
    }

    var myScore = me ? (me.score || 0) : 0;
    var won = Boolean(me && topScore > 0 && myScore >= topScore) ||
      Boolean(me && st.winner && me.name === st.winner);

    dom.winnerHeadline.textContent = (st.winner || (topPlayer ? topPlayer.name : 'Champion')) + ' Wins!';
    if (me) {
      dom.myFinalSummary.textContent = won
        ? ('You took #1 with ' + myScore + ' pts!')
        : ('You finished #' + myRank + ' with ' + myScore + ' pts');
    } else {
      dom.myFinalSummary.textContent = 'Final Leaderboard';
    }

    // Visual podium order: 2nd | 1st | 3rd
    var podiumOrder = [
      { player: players[1] || null, rank: 2, medal: '🥈' },
      { player: players[0] || null, rank: 1, medal: '🥇' },
      { player: players[2] || null, rank: 3, medal: '🥉' }
    ];
    var podiumHtml = '';
    for (var pIdx = 0; pIdx < podiumOrder.length; pIdx++) {
      var slot = podiumOrder[pIdx];
      if (!slot.player) {
        podiumHtml += '<div class="podium-slot"></div>';
        continue;
      }
      var sp = slot.player;
      podiumHtml += '<div class="podium-slot podium-rank-' + slot.rank + '">';
      podiumHtml += '  <div class="podium-player-name">' + Party.escapeHtml(sp.name || 'Player') + (sp.id === meId ? ' ★' : '') + '</div>';
      podiumHtml += '  <div class="podium-player-score">' + (sp.score || 0) + '</div>';
      podiumHtml += '  <div class="podium-block">' + slot.medal + '</div>';
      podiumHtml += '</div>';
    }
    dom.podiumStage.innerHTML = podiumHtml;

    dom.standingsCount.textContent = players.length + ' Players';
    var listHtml = '';
    for (var r = 0; r < players.length; r++) {
      var pl = players[r];
      var isMe = pl.id === meId;
      listHtml += '<li class="standing-row' + (isMe ? ' is-me' : '') + '">';
      listHtml += '  <div class="standing-left">';
      listHtml += '    <span class="standing-rank">#' + (r + 1) + '</span>';
      listHtml += '    <span class="standing-name">' + Party.escapeHtml(pl.name || 'Player') + (isMe ? ' (You)' : '') + '</span>';
      listHtml += '  </div>';
      listHtml += '  <span class="standing-score">' + (pl.score || 0) + ' pts</span>';
      listHtml += '</li>';
    }
    dom.standingsList.innerHTML = listHtml;

    var canRestart = Party.isHost() || Party.isNative();
    dom.playAgainBtn.classList.toggle('hidden', !canRestart);

    if (!appState.gameoverRecorded) {
      appState.gameoverRecorded = true;
      Party.recordResult(myScore, won);
      Party.playSfx(won ? 'win' : 'cheer');
      fx.burstConfetti(0.25, 0.35, 50, '#4F8CFF');
      fx.burstConfetti(0.75, 0.35, 50, '#FFD166');
    }
  }

  // ---------------------------------------------------------------------------
  // Master Render Dispatch
  // ---------------------------------------------------------------------------
  function renderAll() {
    var st = appState.game;
    var room = appState.room;
    var phase = (st && st.phase) ? st.phase : 'waiting';

    renderHud(st);

    dom.viewWaiting.classList.toggle('hidden', phase !== 'waiting');
    dom.viewAnswering.classList.toggle('hidden', phase !== 'answering');
    dom.viewVoting.classList.toggle('hidden', phase !== 'voting' && phase !== 'matchup_result');
    dom.viewGameover.classList.toggle('hidden', phase !== 'gameover');

    if (phase === 'waiting') {
      renderWaiting(st, room);
    } else if (phase === 'answering') {
      renderAnswering(st, appState.priv);
    } else if (phase === 'voting' || phase === 'matchup_result') {
      renderVoting(st);
    } else if (phase === 'gameover') {
      renderGameover(st);
    }
  }

  // ---------------------------------------------------------------------------
  // Event Bindings & Subscriptions
  // ---------------------------------------------------------------------------
  function submitVote(choice) {
    var st = appState.game;
    if (!st || st.phase !== 'voting' || !st.currentMatchup) return;
    var m = st.currentMatchup;
    var meId = myPeerId();
    if (meId === m.playerAId || meId === m.playerBId) return;

    var voteKey = (st.round || 1) + ':' + m.idx;
    appState.localVotes[voteKey] = choice;
    Party.sendAction('vote', { choice: choice });
    Party.playSfx('tap');
    Party.haptic(false);
    renderVoting(st);
  }

  dom.btnVoteA.addEventListener('click', function () { submitVote('A'); });
  dom.btnVoteB.addEventListener('click', function () { submitVote('B'); });

  dom.waitingBotsBtn.addEventListener('click', function () { Party.addBots(); });
  dom.waitingStartBtn.addEventListener('click', function () { Party.startRoom(); });
  dom.playAgainBtn.addEventListener('click', function () { Party.restartGame(); });
  dom.gameoverExitBtn.addEventListener('click', function () { Party.exitGame(); });

  Party.onRoom(function (room) {
    appState.room = room;
    renderAll();
  });

  Party.onState(function (st, room) {
    var prevPhase = appState.game ? appState.game.phase : '';
    var round = Number(st.round) || 0;
    if (st.phase === 'waiting' ||
      ((prevPhase === 'gameover' || prevPhase === 'voting' || prevPhase === 'matchup_result') &&
        st.phase === 'answering' && round <= 1)) {
      resetMatchClientState();
    }

    appState.game = st;
    if (room) appState.room = room;
    syncTimerFromState(st);

    var meId = myPeerId();
    var players = Array.isArray(st.players) ? st.players : [];
    for (var i = 0; i < players.length; i++) {
      if (players[i].id === meId) {
        var score = Number(players[i].score) || 0;
        if (score > appState.lastMyScore && st.phase !== 'matchup_result' && st.phase !== 'gameover') {
          Party.playSfx('coin');
        }
        appState.lastMyScore = score;
        break;
      }
    }

    renderAll();
  });

  Party.onPrivate(function (priv) {
    appState.priv = priv;
    if (appState.game && appState.game.phase === 'answering') {
      renderAnswering(appState.game, priv);
    }
  });

  Party.onEvent(function (payload) {
    if (payload && payload.kind === 'sfx' && payload.name === 'cheer') {
      appState.lastServerCheerMs = Date.now();
    }
  });

  setInterval(updateTimerUi, 200);
  renderAll();
})(window);
