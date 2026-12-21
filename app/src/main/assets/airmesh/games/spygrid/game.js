/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function (global) {
  'use strict';

  var Party = global.AirMeshParty;
  if (!Party) return;

  var CARD_BADGES = {
    red: 'RED AGENT',
    blue: 'BLUE AGENT',
    neutral: 'CIVILIAN',
    assassin: '☠ ASSASSIN'
  };

  var KEY_TAGS = {
    red: 'RED',
    blue: 'BLU',
    neutral: 'NEU',
    assassin: '☠'
  };

  var state = {
    game: null,
    priv: null,
    room: null,
    clueCount: 1,
    keycardHidden: false,
    hasBoardBaseline: false,
    boardSignature: '',
    prevRevealed: [],
    prevActiveTeam: '',
    gameoverRecorded: false,
    unreadComms: 0,
    lastChatCount: 0,
    shakeTimer: null,
    cards: []
  };

  var el = {};

  function bindDom() {
    el.shell = document.getElementById('spy-shell');
    el.redBox = document.getElementById('spy-red-box');
    el.blueBox = document.getElementById('spy-blue-box');
    el.redRemaining = document.getElementById('spy-red-remaining');
    el.blueRemaining = document.getElementById('spy-blue-remaining');
    el.turnPill = document.getElementById('spy-turn-pill');
    el.guessesPill = document.getElementById('spy-guesses-pill');
    el.clueHero = document.getElementById('spy-clue-hero');
    el.clueWord = document.getElementById('spy-clue-word');
    el.clueCount = document.getElementById('spy-clue-count');
    el.banner = document.getElementById('spy-banner');

    el.roleBtns = Array.prototype.slice.call(document.querySelectorAll('.spy-role-btn'));
    el.keycardToggle = document.getElementById('spy-keycard-toggle');
    el.keycardIcon = document.getElementById('spy-keycard-icon');
    el.keycardLabel = document.getElementById('spy-keycard-label');
    el.rosterToggle = document.getElementById('spy-roster-toggle');
    el.commsToggle = document.getElementById('spy-comms-toggle');
    el.commsBadge = document.getElementById('spy-comms-badge');

    el.rosterDrawer = document.getElementById('spy-roster-drawer');
    el.rosterRed = document.getElementById('spy-roster-red');
    el.rosterBlue = document.getElementById('spy-roster-blue');

    el.gameoverCard = document.getElementById('spy-gameover-card');
    el.gameoverTitle = document.getElementById('spy-gameover-title');
    el.gameoverSub = document.getElementById('spy-gameover-sub');
    el.gameoverScore = document.getElementById('spy-gameover-score');
    el.playAgainBtn = document.getElementById('spy-play-again-btn');

    el.clueForm = document.getElementById('spy-clue-form');
    el.clueInput = document.getElementById('spy-clue-input');
    el.countMinus = document.getElementById('spy-count-minus');
    el.countVal = document.getElementById('spy-count-val');
    el.countPlus = document.getElementById('spy-count-plus');

    el.guessBar = document.getElementById('spy-guess-bar');
    el.guessText = document.getElementById('spy-guess-text');
    el.endTurnBtn = document.getElementById('spy-end-turn-btn');
    el.waitBar = document.getElementById('spy-wait-bar');
    el.waitText = document.getElementById('spy-wait-text');

    el.privacyBanner = document.getElementById('spy-privacy-banner');
    el.grid = document.getElementById('spy-grid');

    el.commsDrawer = document.getElementById('spy-comms-drawer');
    el.commsClose = document.getElementById('spy-comms-close');
    el.chatLog = document.getElementById('spy-chat-log');
    el.chatForm = document.getElementById('spy-chat-form');
    el.chatInput = document.getElementById('spy-chat-input');

    el.assassinFlash = document.getElementById('spy-assassin-flash');
  }

  function buildGridCards() {
    el.grid.innerHTML = '';
    state.cards = [];
    for (var i = 0; i < 25; i++) {
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'spy-card';
      btn.setAttribute('data-index', String(i));
      btn.setAttribute('role', 'gridcell');

      var inner = document.createElement('div');
      inner.className = 'spy-card-inner';

      var front = document.createElement('div');
      front.className = 'spy-card-face spy-card-front';

      var idxSpan = document.createElement('span');
      idxSpan.className = 'spy-card-idx';
      idxSpan.textContent = String(i + 1);

      var keyTag = document.createElement('span');
      keyTag.className = 'spy-card-key-tag';

      var wordFront = document.createElement('span');
      wordFront.className = 'spy-card-word';
      wordFront.textContent = '—';

      front.appendChild(idxSpan);
      front.appendChild(keyTag);
      front.appendChild(wordFront);

      var back = document.createElement('div');
      back.className = 'spy-card-face spy-card-back';

      var badge = document.createElement('span');
      badge.className = 'spy-card-badge';

      var wordBack = document.createElement('span');
      wordBack.className = 'spy-card-word';
      wordBack.textContent = '—';

      back.appendChild(badge);
      back.appendChild(wordBack);

      inner.appendChild(front);
      inner.appendChild(back);
      btn.appendChild(inner);

      (function (cardIndex) {
        btn.addEventListener('click', function () {
          onCardClick(cardIndex);
        });
      })(i);

      el.grid.appendChild(btn);
      state.cards.push({
        btn: btn,
        keyTag: keyTag,
        wordFront: wordFront,
        wordBack: wordBack,
        badge: badge
      });
    }
  }

  function getMyIdentity() {
    var myId = Party.getPeerId();
    var team = state.priv && state.priv.team ? state.priv.team : '';
    var role = state.priv && state.priv.role ? state.priv.role : '';
    if ((!team || !role) && state.game && Array.isArray(state.game.rosters)) {
      for (var i = 0; i < state.game.rosters.length; i++) {
        if (state.game.rosters[i].id === myId) {
          team = state.game.rosters[i].team || team;
          role = state.game.rosters[i].role || role;
          break;
        }
      }
    }
    return { id: myId, team: team, role: role };
  }

  function canCurrentUserGuess(st, me) {
    return Boolean(
      st &&
      st.phase === 'playing' &&
      st.subPhase === 'guess' &&
      me.team &&
      me.team === st.activeTeam &&
      me.role === 'operative'
    );
  }

  function canCurrentUserGiveClue(st, me) {
    return Boolean(
      st &&
      st.phase === 'playing' &&
      st.subPhase === 'clue' &&
      me.team &&
      me.team === st.activeTeam &&
      me.role === 'spymaster'
    );
  }

  function triggerAssassinJuice() {
    if (el.shell) {
      el.shell.classList.remove('spy-shake');
      void el.shell.offsetWidth;
      el.shell.classList.add('spy-shake');
    }
    if (el.assassinFlash) {
      el.assassinFlash.classList.remove('hidden');
    }
    Party.playSfx('explode');
    Party.haptic(true);

    if (state.shakeTimer) clearTimeout(state.shakeTimer);
    state.shakeTimer = setTimeout(function () {
      if (el.shell) el.shell.classList.remove('spy-shake');
      if (el.assassinFlash) el.assassinFlash.classList.add('hidden');
    }, 700);
  }

  function processBoardEffects(st) {
    var board = Array.isArray(st.board) ? st.board : [];
    if (board.length !== 25) {
      state.hasBoardBaseline = false;
      state.boardSignature = '';
      state.prevRevealed = [];
      return;
    }

    var sig = board.map(function (c) { return c.word || ''; }).join('|');
    if (sig !== state.boardSignature) {
      state.boardSignature = sig;
      state.hasBoardBaseline = false;
      state.prevRevealed = [];
      state.gameoverRecorded = false;
    }

    if (!state.hasBoardBaseline) {
      state.prevRevealed = board.map(function (c) { return Boolean(c.revealed); });
      state.prevActiveTeam = st.activeTeam || '';
      state.hasBoardBaseline = true;
      return;
    }

    var turnTeam = state.prevActiveTeam || st.activeTeam;
    for (var i = 0; i < 25; i++) {
      var card = board[i];
      var nowRev = Boolean(card.revealed);
      if (!state.prevRevealed[i] && nowRev) {
        if (card.color === 'assassin') {
          triggerAssassinJuice();
        } else if (card.color === 'red' || card.color === 'blue') {
          Party.playSfx('card');
          if (card.color === turnTeam) {
            Party.playSfx('coin');
            Party.haptic(false);
          } else {
            Party.haptic(true);
          }
        } else {
          Party.playSfx('card');
          Party.haptic(false);
        }
      }
      state.prevRevealed[i] = nowRev;
    }
    state.prevActiveTeam = st.activeTeam || '';
  }

  function maybeRecordGameOver(st, me) {
    if (!st || st.phase !== 'gameover') {
      state.gameoverRecorded = false;
      return;
    }
    if (state.gameoverRecorded) return;
    state.gameoverRecorded = true;

    var myScore = 0;
    var players = Array.isArray(st.players) ? st.players : [];
    for (var i = 0; i < players.length; i++) {
      if (players[i].id === me.id) {
        myScore = Number(players[i].score) || 0;
        break;
      }
    }
    var won = Boolean(st.winner && me.team && st.winner === me.team);
    Party.recordResult(myScore, won);
    if (won) {
      Party.playSfx('win');
    }
  }

  function renderHud(st) {
    if (!st) {
      el.redRemaining.textContent = '0';
      el.blueRemaining.textContent = '0';
      el.redBox.classList.remove('is-active');
      el.blueBox.classList.remove('is-active');
      el.turnPill.textContent = 'STANDBY';
      el.turnPill.className = 'spy-turn-pill';
      el.guessesPill.classList.add('hidden');
      el.clueHero.classList.add('hidden');
      el.banner.textContent = 'Waiting for mission briefing…';
      return;
    }

    el.redRemaining.textContent = String(st.redRemaining != null ? st.redRemaining : 0);
    el.blueRemaining.textContent = String(st.blueRemaining != null ? st.blueRemaining : 0);

    var isPlaying = st.phase === 'playing';
    el.redBox.classList.toggle('is-active', isPlaying && st.activeTeam === 'red');
    el.blueBox.classList.toggle('is-active', isPlaying && st.activeTeam === 'blue');

    if (st.phase === 'gameover') {
      var winTeam = st.winner === 'red' ? 'RED WINS' : (st.winner === 'blue' ? 'BLUE WINS' : 'GAME OVER');
      el.turnPill.textContent = winTeam;
      el.turnPill.className = 'spy-turn-pill ' + (st.winner || '');
      el.guessesPill.classList.add('hidden');
      el.clueHero.classList.add('hidden');
    } else if (isPlaying) {
      var teamLabel = (st.activeTeam || 'red').toUpperCase();
      el.turnPill.textContent = teamLabel + (st.subPhase === 'clue' ? ' · CLUE' : ' · GUESS');
      el.turnPill.className = 'spy-turn-pill ' + (st.activeTeam || '');

      if (st.subPhase === 'guess' && st.clueWord) {
        el.clueHero.classList.remove('hidden');
        el.clueWord.textContent = st.clueWord;
        el.clueCount.textContent = String(st.clueCount || 1);
        el.guessesPill.classList.remove('hidden');
        el.guessesPill.textContent = String(st.guessesLeft || 0) + ' LEFT';
      } else {
        el.clueHero.classList.add('hidden');
        el.guessesPill.classList.add('hidden');
      }
    } else {
      el.turnPill.textContent = 'LOBBY';
      el.turnPill.className = 'spy-turn-pill';
      el.guessesPill.classList.add('hidden');
      el.clueHero.classList.add('hidden');
    }

    el.banner.textContent = st.banner || 'Mission ready.';
  }

  function renderControls(st, me) {
    var isPlaying = Boolean(st && st.phase === 'playing');
    for (var i = 0; i < el.roleBtns.length; i++) {
      var btn = el.roleBtns[i];
      var t = btn.getAttribute('data-team');
      var r = btn.getAttribute('data-role');
      btn.disabled = !isPlaying;
      btn.classList.toggle('is-active', me.team === t && me.role === r);
    }

    var isSpymaster = Boolean(
      isPlaying &&
      me.role === 'spymaster' &&
      state.priv &&
      state.priv.role === 'spymaster' &&
      Array.isArray(state.priv.keycard) &&
      state.priv.keycard.length === 25
    );

    el.keycardToggle.classList.toggle('hidden', !isSpymaster);
    if (isSpymaster) {
      el.keycardToggle.setAttribute('aria-pressed', String(!state.keycardHidden));
      el.keycardToggle.classList.toggle('is-hidden-mode', state.keycardHidden);
      el.keycardIcon.textContent = state.keycardHidden ? '🙈' : '👁';
      el.keycardLabel.textContent = state.keycardHidden ? 'Show Key' : 'Hide Key';
    }
    el.privacyBanner.classList.toggle('hidden', !(isSpymaster && state.keycardHidden));

    renderRosters(st, me);
  }

  function renderRosters(st, me) {
    var rosters = (st && Array.isArray(st.rosters)) ? st.rosters : [];
    var redHtml = '';
    var blueHtml = '';

    for (var i = 0; i < rosters.length; i++) {
      var p = rosters[i];
      var youTag = p.id === me.id ? ' (You)' : (p.isBot ? ' 🤖' : '');
      var roleLabel = p.role === 'spymaster' ? 'SPYMASTER' : 'OPERATIVE';
      var roleCls = 'spy-roster-role' + (p.role === 'spymaster' ? ' spymaster' : '');
      var row = '<li class="spy-roster-item">' +
        '<span class="spy-roster-name">' + Party.escapeHtml((p.name || p.id) + youTag) + '</span>' +
        '<span class="' + roleCls + '">' + roleLabel + '</span>' +
        '</li>';
      if (p.team === 'blue') blueHtml += row;
      else redHtml += row;
    }

    el.rosterRed.innerHTML = redHtml || '<li class="spy-roster-item"><span class="spy-roster-name">No agents</span></li>';
    el.rosterBlue.innerHTML = blueHtml || '<li class="spy-roster-item"><span class="spy-roster-name">No agents</span></li>';
  }

  function renderActionDock(st, me) {
    var canClue = canCurrentUserGiveClue(st, me);
    var canGuess = canCurrentUserGuess(st, me);

    el.clueForm.classList.toggle('hidden', !canClue);
    el.guessBar.classList.toggle('hidden', !canGuess);
    el.waitBar.classList.toggle('hidden', canClue || canGuess || (st && st.phase === 'gameover'));

    if (canGuess) {
      var rem = st.guessesLeft || 0;
      el.guessText.textContent = 'Tap a codename card (' + rem + ' guess' + (rem === 1 ? '' : 'es') + ' left)';
    } else if (!canClue && st && st.phase === 'playing') {
      var activeUpper = (st.activeTeam || 'red').toUpperCase();
      if (st.subPhase === 'clue') {
        el.waitText.textContent = (me.team === st.activeTeam)
          ? 'Waiting for your ' + activeUpper + ' Spymaster to transmit a clue…'
          : activeUpper + ' Spymaster is crafting a clue…';
      } else {
        el.waitText.textContent = (me.team === st.activeTeam)
          ? activeUpper + ' Operatives are decoding "' + (st.clueWord || '') + '"…'
          : activeUpper + ' Operatives are guessing (' + (st.guessesLeft || 0) + ' left)…';
      }
    } else if (!st || st.phase === 'waiting') {
      el.waitText.textContent = 'Waiting in lobby for host to start Spy Grid…';
    }
  }

  function renderGameOver(st, me) {
    var show = Boolean(st && st.phase === 'gameover');
    el.gameoverCard.classList.toggle('hidden', !show);
    if (!show) return;

    el.gameoverCard.classList.remove('winner-red', 'winner-blue');
    if (st.winner === 'red') el.gameoverCard.classList.add('winner-red');
    else if (st.winner === 'blue') el.gameoverCard.classList.add('winner-blue');

    var won = Boolean(st.winner && me.team && st.winner === me.team);
    var teamWinText = st.winner ? (st.winner.toUpperCase() + ' AGENCY VICTORY') : 'MISSION ENDED';
    el.gameoverTitle.textContent = won ? ('MISSION ACCOMPLISHED · ' + teamWinText) : teamWinText;
    el.gameoverSub.textContent = st.banner || '';

    var myScore = 0;
    var players = Array.isArray(st.players) ? st.players : [];
    for (var i = 0; i < players.length; i++) {
      if (players[i].id === me.id) {
        myScore = Number(players[i].score) || 0;
        break;
      }
    }
    el.gameoverScore.textContent = myScore + ' PTS';
  }

  function renderBoard(st, me) {
    var board = (st && Array.isArray(st.board)) ? st.board : [];
    var isSpymasterKey = Boolean(
      st &&
      st.phase === 'playing' &&
      me.role === 'spymaster' &&
      state.priv &&
      state.priv.role === 'spymaster' &&
      Array.isArray(state.priv.keycard) &&
      state.priv.keycard.length === 25 &&
      !state.keycardHidden
    );
    var canGuess = canCurrentUserGuess(st, me);

    for (var i = 0; i < 25; i++) {
      var ui = state.cards[i];
      var card = board[i] || { index: i, word: '—', revealed: false, color: null };
      var word = card.word || '—';

      if (ui.wordFront.textContent !== word) ui.wordFront.textContent = word;
      if (ui.wordBack.textContent !== word) ui.wordBack.textContent = word;

      var revealed = Boolean(card.revealed);
      ui.btn.classList.toggle('is-revealed', revealed);
      ui.btn.classList.toggle('is-guessable', canGuess && !revealed);
      ui.btn.disabled = !(canGuess && !revealed);

      if (revealed && card.color) {
        ui.btn.setAttribute('data-color', card.color);
        ui.badge.textContent = CARD_BADGES[card.color] || card.color.toUpperCase();
      } else {
        ui.btn.removeAttribute('data-color');
        ui.badge.textContent = '';
      }

      if (!revealed && isSpymasterKey) {
        var keyColor = state.priv.keycard[i];
        ui.btn.classList.add('has-key');
        ui.btn.setAttribute('data-key', keyColor);
        ui.keyTag.textContent = KEY_TAGS[keyColor] || '';
      } else {
        ui.btn.classList.remove('has-key');
        ui.btn.removeAttribute('data-key');
        ui.keyTag.textContent = '';
      }

      if (!revealed && st && st.phase === 'gameover' && card.color) {
        ui.btn.classList.add('is-gameover-peek');
        ui.btn.setAttribute('data-endcolor', card.color);
      } else {
        ui.btn.classList.remove('is-gameover-peek');
        ui.btn.removeAttribute('data-endcolor');
      }
    }
  }

  function renderChat(st) {
    var chat = (st && Array.isArray(st.chat)) ? st.chat : [];
    var isDrawerOpen = !el.commsDrawer.classList.contains('hidden');

    if (chat.length > state.lastChatCount) {
      if (!isDrawerOpen && state.lastChatCount > 0) {
        state.unreadComms += (chat.length - state.lastChatCount);
      }
      state.lastChatCount = chat.length;
    } else if (chat.length < state.lastChatCount) {
      state.lastChatCount = chat.length;
      state.unreadComms = 0;
    }

    if (isDrawerOpen) state.unreadComms = 0;
    el.commsBadge.textContent = String(state.unreadComms);
    el.commsBadge.classList.toggle('hidden', state.unreadComms <= 0);

    var html = '';
    for (var i = 0; i < chat.length; i++) {
      var m = chat[i];
      var cls = 'am-chat-msg' + (m.system ? ' system' : '') + (m.correct ? ' correct' : '');
      var prefix = m.system ? '' : (Party.escapeHtml(m.senderName || 'Agent') + ': ');
      html += '<div class="' + cls + '">' + prefix + Party.escapeHtml(m.text || '') + '</div>';
    }
    el.chatLog.innerHTML = html || '<div class="am-chat-msg system">No intel logged yet.</div>';
    el.chatLog.scrollTop = el.chatLog.scrollHeight;
  }

  function render() {
    var st = state.game;
    var me = getMyIdentity();
    renderHud(st);
    renderControls(st, me);
    renderGameOver(st, me);
    renderActionDock(st, me);
    renderBoard(st, me);
    renderChat(st);
  }

  function onCardClick(index) {
    var st = state.game;
    var me = getMyIdentity();
    if (!canCurrentUserGuess(st, me)) return;
    var board = Array.isArray(st.board) ? st.board : [];
    if (!board[index] || board[index].revealed) return;
    Party.playSfx('tap');
    Party.sendAction('reveal_card', { index: index });
  }

  function submitClue(ev) {
    ev.preventDefault();
    var st = state.game;
    var me = getMyIdentity();
    if (!canCurrentUserGiveClue(st, me)) return;

    var raw = (el.clueInput.value || '').trim();
    if (!raw) {
      Party.showToast('Enter a one-word clue first');
      el.clueInput.focus();
      return;
    }
    var word = raw.split(/\s+/)[0].toUpperCase().slice(0, 24);
    var board = Array.isArray(st.board) ? st.board : [];
    for (var i = 0; i < board.length; i++) {
      if (!board[i].revealed && String(board[i].word || '').toUpperCase() === word) {
        Party.showToast('Clue cannot be an unrevealed board word!');
        el.clueInput.focus();
        return;
      }
    }

    Party.playSfx('tap');
    Party.sendAction('give_clue', { word: word, count: state.clueCount });
    el.clueInput.value = '';
    state.clueCount = 1;
    el.countVal.textContent = '1';
  }

  function bindEvents() {
    for (var i = 0; i < el.roleBtns.length; i++) {
      (function (btn) {
        btn.addEventListener('click', function () {
          if (!state.game || state.game.phase !== 'playing') return;
          var team = btn.getAttribute('data-team');
          var role = btn.getAttribute('data-role');
          Party.playSfx('tap');
          Party.sendAction('pick_role', { team: team, role: role });
        });
      })(el.roleBtns[i]);
    }

    el.keycardToggle.addEventListener('click', function () {
      state.keycardHidden = !state.keycardHidden;
      Party.playSfx('tap');
      render();
    });

    el.rosterToggle.addEventListener('click', function () {
      var willShow = el.rosterDrawer.classList.contains('hidden');
      el.rosterDrawer.classList.toggle('hidden', !willShow);
      el.rosterToggle.setAttribute('aria-expanded', String(willShow));
      Party.playSfx('tap');
    });

    el.commsToggle.addEventListener('click', function () {
      var willShow = el.commsDrawer.classList.contains('hidden');
      el.commsDrawer.classList.toggle('hidden', !willShow);
      el.commsToggle.setAttribute('aria-expanded', String(willShow));
      if (willShow) {
        state.unreadComms = 0;
        renderChat(state.game);
      }
      Party.playSfx('tap');
    });

    el.commsClose.addEventListener('click', function () {
      el.commsDrawer.classList.add('hidden');
      el.commsToggle.setAttribute('aria-expanded', 'false');
    });

    el.countMinus.addEventListener('click', function () {
      state.clueCount = Math.max(1, state.clueCount - 1);
      el.countVal.textContent = String(state.clueCount);
      Party.playSfx('tap');
    });

    el.countPlus.addEventListener('click', function () {
      state.clueCount = Math.min(9, state.clueCount + 1);
      el.countVal.textContent = String(state.clueCount);
      Party.playSfx('tap');
    });

    el.clueForm.addEventListener('submit', submitClue);

    el.endTurnBtn.addEventListener('click', function () {
      var me = getMyIdentity();
      if (!canCurrentUserGuess(state.game, me)) return;
      Party.playSfx('tap');
      Party.sendAction('end_turn', {});
    });

    el.playAgainBtn.addEventListener('click', function () {
      Party.playSfx('tap');
      Party.restartGame();
    });

    el.chatForm.addEventListener('submit', function (ev) {
      ev.preventDefault();
      var txt = (el.chatInput.value || '').trim().slice(0, 160);
      if (!txt) return;
      Party.sendAction('chat', { text: txt });
      el.chatInput.value = '';
    });

    Party.onState(function (nextState, room) {
      state.game = nextState;
      state.room = room || state.room;
      processBoardEffects(nextState);
      var me = getMyIdentity();
      maybeRecordGameOver(nextState, me);
      render();
    });

    Party.onPrivate(function (priv) {
      state.priv = priv;
      render();
    });

    Party.onRoom(function (room) {
      state.room = room;
    });
  }

  function init() {
    bindDom();
    buildGridCards();
    bindEvents();

    Party.init({
      gameId: 'spygrid',
      title: 'Spy Grid',
      minPlayers: 4,
      maxPlayers: 10
    });

    render();
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})(window);
