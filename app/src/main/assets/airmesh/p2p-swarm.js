/*
 * Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav) · Licensed under EASL-1.0
 * SPDX-License-Identifier: LicenseRef-EASL-1.0
 * https://eabhisoft.github.io/eAbhiSoft/license.html
 */

(function (global) {
  'use strict';

  var DB_NAME = 'airmesh_chunk_cache';
  var DB_VERSION = 1;
  var STORE_CHUNKS = 'chunks';
  var STORE_MANIFESTS = 'manifests';
  var WEBRTC_TIMEOUT_MS = 2500;
  var HTTP_TIMEOUT_MS = 5000;
  var MAX_CONCURRENT_CHUNKS = 4;
  var MAGIC_0 = 0x41; // 'A'
  var MAGIC_1 = 0x4d; // 'M'

  // ---------------------------------------------------------------------------
  // Pure-JS CRC32 (IEEE 802.3) — plain-HTTP safe
  // ---------------------------------------------------------------------------
  var CRC32_TABLE = (function () {
    var table = new Uint32Array(256);
    for (var i = 0; i < 256; i++) {
      var c = i;
      for (var k = 0; k < 8; k++) {
        c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
      }
      table[i] = c >>> 0;
    }
    return table;
  })();

  function toUint8Array(input) {
    if (input instanceof Uint8Array) return input;
    if (input instanceof ArrayBuffer) return new Uint8Array(input);
    if (ArrayBuffer.isView(input)) {
      return new Uint8Array(input.buffer, input.byteOffset, input.byteLength);
    }
    if (typeof input === 'string' && typeof TextEncoder !== 'undefined') {
      return new TextEncoder().encode(input);
    }
    if (typeof input === 'string') {
      var out = new Uint8Array(input.length);
      for (var i = 0; i < input.length; i++) out[i] = input.charCodeAt(i) & 0xff;
      return out;
    }
    return new Uint8Array(0);
  }

  function crc32(input) {
    var bytes = toUint8Array(input);
    var crc = 0xffffffff;
    for (var i = 0; i < bytes.length; i++) {
      crc = CRC32_TABLE[(crc ^ bytes[i]) & 0xff] ^ (crc >>> 8);
    }
    return (crc ^ 0xffffffff) >>> 0;
  }

  function crc32Hex(input) {
    return ('00000000' + crc32(input).toString(16)).slice(-8);
  }

  // ---------------------------------------------------------------------------
  // Pure-JS SHA-256 (FIPS 180-4) — plain-HTTP safe (no WebCrypto required)
  // ---------------------------------------------------------------------------
  var SHA256_K = new Uint32Array([
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
  ]);

  var SHA256_W = new Uint32Array(64);

  function rotr(x, n) {
    return (x >>> n) | (x << (32 - n));
  }

  function sha256Hex(input) {
    var data = toUint8Array(input);
    var len = data.length;
    var bitLenHi = Math.floor((len * 8) / 0x100000000) >>> 0;
    var bitLenLo = (len * 8) >>> 0;

    // Padded length is multiple of 64 bytes: len + 1 + k + 8 === 0 (mod 64)
    var padLen = (64 - ((len + 9) % 64)) % 64;
    var totalLen = len + 1 + padLen + 8;
    var padded = new Uint8Array(totalLen);
    padded.set(data, 0);
    padded[len] = 0x80;
    // 64-bit big-endian bit length
    padded[totalLen - 8] = (bitLenHi >>> 24) & 0xff;
    padded[totalLen - 7] = (bitLenHi >>> 16) & 0xff;
    padded[totalLen - 6] = (bitLenHi >>> 8) & 0xff;
    padded[totalLen - 5] = bitLenHi & 0xff;
    padded[totalLen - 4] = (bitLenLo >>> 24) & 0xff;
    padded[totalLen - 3] = (bitLenLo >>> 16) & 0xff;
    padded[totalLen - 2] = (bitLenLo >>> 8) & 0xff;
    padded[totalLen - 1] = bitLenLo & 0xff;

    var h0 = 0x6a09e667;
    var h1 = 0xbb67ae85;
    var h2 = 0x3c6ef372;
    var h3 = 0xa54ff53a;
    var h4 = 0x510e527f;
    var h5 = 0x9b05688c;
    var h6 = 0x1f83d9ab;
    var h7 = 0x5be0cd19;

    var W = SHA256_W;
    var K = SHA256_K;

    for (var offset = 0; offset < totalLen; offset += 64) {
      for (var t = 0; t < 16; t++) {
        var j = offset + t * 4;
        W[t] = (
          (padded[j] << 24) |
          (padded[j + 1] << 16) |
          (padded[j + 2] << 8) |
          padded[j + 3]
        ) >>> 0;
      }
      for (t = 16; t < 64; t++) {
        var w15 = W[t - 15];
        var w2 = W[t - 2];
        var s0 = (rotr(w15, 7) ^ rotr(w15, 18) ^ (w15 >>> 3)) >>> 0;
        var s1 = (rotr(w2, 17) ^ rotr(w2, 19) ^ (w2 >>> 10)) >>> 0;
        W[t] = (W[t - 16] + s0 + W[t - 7] + s1) >>> 0;
      }

      var a = h0;
      var b = h1;
      var c = h2;
      var d = h3;
      var e = h4;
      var f = h5;
      var g = h6;
      var h = h7;

      for (t = 0; t < 64; t++) {
        var S1 = (rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25)) >>> 0;
        var ch = ((e & f) ^ ((~e) & g)) >>> 0;
        var temp1 = (h + S1 + ch + K[t] + W[t]) >>> 0;
        var S0 = (rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22)) >>> 0;
        var maj = ((a & b) ^ (a & c) ^ (b & c)) >>> 0;
        var temp2 = (S0 + maj) >>> 0;

        h = g;
        g = f;
        f = e;
        e = (d + temp1) >>> 0;
        d = c;
        c = b;
        b = a;
        a = (temp1 + temp2) >>> 0;
      }

      h0 = (h0 + a) >>> 0;
      h1 = (h1 + b) >>> 0;
      h2 = (h2 + c) >>> 0;
      h3 = (h3 + d) >>> 0;
      h4 = (h4 + e) >>> 0;
      h5 = (h5 + f) >>> 0;
      h6 = (h6 + g) >>> 0;
      h7 = (h7 + h) >>> 0;
    }

    var words = [h0, h1, h2, h3, h4, h5, h6, h7];
    var hex = '';
    for (var i = 0; i < 8; i++) {
      hex += ('00000000' + words[i].toString(16)).slice(-8);
    }
    return hex;
  }

  // ---------------------------------------------------------------------------
  // IndexedDB Chunk Cache (`airmesh_chunk_cache`) + In-Memory Private Fallback
  // ---------------------------------------------------------------------------
  function ChunkCache() {
    this._dbPromise = null;
    this._useMemory = false;
    this._memChunks = new Map();
    this._memManifests = new Map();
  }

  ChunkCache.prototype._open = function () {
    var self = this;
    if (self._useMemory) return Promise.resolve(null);
    if (self._dbPromise) return self._dbPromise;

    self._dbPromise = new Promise(function (resolve) {
      if (typeof indexedDB === 'undefined' || !indexedDB) {
        self._useMemory = true;
        resolve(null);
        return;
      }
      var settled = false;
      var timer = setTimeout(function () {
        if (!settled) {
          settled = true;
          self._useMemory = true;
          resolve(null);
        }
      }, 1500);

      try {
        var req = indexedDB.open(DB_NAME, DB_VERSION);
        req.onupgradeneeded = function (ev) {
          var db = ev.target.result;
          if (!db.objectStoreNames.contains(STORE_CHUNKS)) {
            var store = db.createObjectStore(STORE_CHUNKS, { keyPath: 'key' });
            store.createIndex('cartridgeId', 'cartridgeId', { unique: false });
          }
          if (!db.objectStoreNames.contains(STORE_MANIFESTS)) {
            db.createObjectStore(STORE_MANIFESTS, { keyPath: 'id' });
          }
        };
        req.onsuccess = function (ev) {
          if (settled) return;
          settled = true;
          clearTimeout(timer);
          var db = ev.target.result;
          db.onversionchange = function () {
            db.close();
            self._dbPromise = null;
          };
          resolve(db);
        };
        req.onerror = function () {
          if (settled) return;
          settled = true;
          clearTimeout(timer);
          self._useMemory = true;
          resolve(null);
        };
        req.onblocked = function () {
          if (settled) return;
          settled = true;
          clearTimeout(timer);
          self._useMemory = true;
          resolve(null);
        };
      } catch (_err) {
        if (!settled) {
          settled = true;
          clearTimeout(timer);
          self._useMemory = true;
          resolve(null);
        }
      }
    });
    return self._dbPromise;
  };

  ChunkCache.prototype._key = function (cartridgeId, index) {
    return cartridgeId + ':' + index;
  };

  ChunkCache.prototype.getChunk = function (cartridgeId, index) {
    var self = this;
    var key = self._key(cartridgeId, index);
    if (self._memChunks.has(key)) {
      return Promise.resolve(self._memChunks.get(key));
    }
    return self._open().then(function (db) {
      if (!db) return null;
      return new Promise(function (resolve) {
        try {
          var tx = db.transaction(STORE_CHUNKS, 'readonly');
          var req = tx.objectStore(STORE_CHUNKS).get(key);
          req.onsuccess = function () {
            var rec = req.result;
            if (!rec || !rec.data) {
              resolve(null);
              return;
            }
            var bytes = rec.data instanceof Uint8Array ? rec.data : new Uint8Array(rec.data);
            var entry = {
              cartridgeId: rec.cartridgeId,
              index: rec.index,
              sha256: rec.sha256 || '',
              crc32: rec.crc32 || '',
              size: bytes.byteLength,
              bytes: bytes
            };
            resolve(entry);
          };
          req.onerror = function () { resolve(null); };
        } catch (_err) {
          resolve(null);
        }
      });
    });
  };

  ChunkCache.prototype.putChunk = function (cartridgeId, index, meta, bytes) {
    var self = this;
    var key = self._key(cartridgeId, index);
    var u8 = toUint8Array(bytes);
    // Keep a standalone copy so underlying buffer slices never leak extra bytes
    var copy = new Uint8Array(u8.length);
    copy.set(u8);

    var memEntry = {
      cartridgeId: cartridgeId,
      index: index,
      sha256: (meta && meta.sha256) || '',
      crc32: (meta && meta.crc32) || '',
      size: copy.byteLength,
      bytes: copy
    };
    self._memChunks.set(key, memEntry);

    return self._open().then(function (db) {
      if (!db) return true;
      return new Promise(function (resolve) {
        try {
          var tx = db.transaction(STORE_CHUNKS, 'readwrite');
          tx.objectStore(STORE_CHUNKS).put({
            key: key,
            cartridgeId: cartridgeId,
            index: index,
            sha256: memEntry.sha256,
            crc32: memEntry.crc32,
            size: copy.byteLength,
            data: copy.buffer,
            savedAt: Date.now()
          });
          tx.oncomplete = function () { resolve(true); };
          tx.onerror = function () { resolve(true); };
        } catch (_err) {
          resolve(true);
        }
      });
    });
  };

  ChunkCache.prototype.getManifest = function (cartridgeId) {
    var self = this;
    if (self._memManifests.has(cartridgeId)) {
      return Promise.resolve(self._memManifests.get(cartridgeId));
    }
    return self._open().then(function (db) {
      if (!db) return null;
      return new Promise(function (resolve) {
        try {
          var tx = db.transaction(STORE_MANIFESTS, 'readonly');
          var req = tx.objectStore(STORE_MANIFESTS).get(cartridgeId);
          req.onsuccess = function () {
            resolve(req.result ? req.result.manifest : null);
          };
          req.onerror = function () { resolve(null); };
        } catch (_err) {
          resolve(null);
        }
      });
    });
  };

  ChunkCache.prototype.putManifest = function (cartridgeId, manifest) {
    var self = this;
    self._memManifests.set(cartridgeId, manifest);
    return self._open().then(function (db) {
      if (!db) return true;
      return new Promise(function (resolve) {
        try {
          var tx = db.transaction(STORE_MANIFESTS, 'readwrite');
          tx.objectStore(STORE_MANIFESTS).put({
            id: cartridgeId,
            manifest: manifest,
            savedAt: Date.now()
          });
          tx.oncomplete = function () { resolve(true); };
          tx.onerror = function () { resolve(true); };
        } catch (_err) {
          resolve(true);
        }
      });
    });
  };

  ChunkCache.prototype.getHaveIndices = function (cartridgeId, totalChunks) {
    var self = this;
    var tasks = [];
    for (var i = 0; i < totalChunks; i++) {
      (function (idx) {
        tasks.push(
          self.getChunk(cartridgeId, idx).then(function (entry) {
            return entry ? idx : -1;
          })
        );
      })(i);
    }
    return Promise.all(tasks).then(function (res) {
      var indices = [];
      for (var i = 0; i < res.length; i++) {
        if (res[i] >= 0) indices.push(res[i]);
      }
      return indices;
    });
  };

  // ---------------------------------------------------------------------------
  // Binary framing helpers for RTCDataChannel
  // ---------------------------------------------------------------------------
  function encodeChunkFrame(cartridgeId, index, bytes) {
    var idBytes = toUint8Array(cartridgeId);
    var idLen = Math.min(255, idBytes.length);
    var payload = toUint8Array(bytes);
    var buf = new Uint8Array(7 + idLen + payload.length);
    buf[0] = MAGIC_0;
    buf[1] = MAGIC_1;
    buf[2] = idLen;
    buf[3] = (index >>> 24) & 0xff;
    buf[4] = (index >>> 16) & 0xff;
    buf[5] = (index >>> 8) & 0xff;
    buf[6] = index & 0xff;
    buf.set(idBytes.subarray(0, idLen), 7);
    buf.set(payload, 7 + idLen);
    return buf.buffer;
  }

  function decodeChunkFrame(arrayBuffer) {
    var view = new Uint8Array(arrayBuffer);
    if (view.length < 7 || view[0] !== MAGIC_0 || view[1] !== MAGIC_1) return null;
    var idLen = view[2];
    if (view.length < 7 + idLen) return null;
    var index = ((view[3] << 24) | (view[4] << 16) | (view[5] << 8) | view[6]) >>> 0;
    var cartridgeId = '';
    if (typeof TextDecoder !== 'undefined') {
      cartridgeId = new TextDecoder().decode(view.subarray(7, 7 + idLen));
    } else {
      for (var i = 0; i < idLen; i++) cartridgeId += String.fromCharCode(view[7 + i]);
    }
    var payload = view.subarray(7 + idLen);
    return { cartridgeId: cartridgeId, index: index, bytes: payload };
  }

  // ---------------------------------------------------------------------------
  // AirMeshSwarm: WebRTC DataChannel Mesh + HTTP/Mirror Fallback + Verification
  // ---------------------------------------------------------------------------
  function AirMeshSwarm() {
    this.cache = new ChunkCache();
    this.peerId = '';
    this.wsSender = null;
    this.baseUrl = '';
    this.peers = new Map();       // remotePeerId -> WebRTC session state
    this.peerMirrors = new Map(); // remotePeerId -> { ip, httpPort, webrtcCapable, chunks: Set }
    this.pendingReq = new Map();  // key -> { resolve, reject, timer }
    this.knownHave = new Map();   // cartridgeId -> Set<number>
    this.listeners = new Set();
    this._externalPeerCount = 0;

    // Telemetry
    this.stats = {
      peers: 0,
      webrtcPeers: 0,
      p2pBytes: 0,
      httpBytes: 0,
      bytesUploaded: 0,
      totalBytes: 0,
      speedMBps: 0,
      p2pRatio: 0,
      chunksVerified: 0,
      storageMode: 'indexeddb'
    };
    this._speedSamples = []; // { ts, bytes }
  }

  AirMeshSwarm.prototype.sha256Hex = sha256Hex;
  AirMeshSwarm.prototype.crc32 = crc32;
  AirMeshSwarm.prototype.crc32Hex = crc32Hex;

  AirMeshSwarm.prototype.setIdentity = function (peerId, baseUrl) {
    this.peerId = peerId || this.peerId;
    if (typeof baseUrl === 'string') this.baseUrl = baseUrl.replace(/\/+$/, '');
  };

  AirMeshSwarm.prototype.setTransport = function (wsSender, peerId) {
    this.wsSender = wsSender || null;
    if (peerId) this.peerId = peerId;
  };

  AirMeshSwarm.prototype.onStats = function (cb) {
    if (typeof cb === 'function') {
      this.listeners.add(cb);
      cb(this.getStats());
    }
    var self = this;
    return function () { self.listeners.delete(cb); };
  };

  AirMeshSwarm.prototype._emitStats = function () {
    var snap = this.getStats();
    this.listeners.forEach(function (cb) {
      try { cb(snap); } catch (_e) {}
    });
  };

  AirMeshSwarm.prototype._recordBytes = function (byteCount, viaP2P) {
    var now = Date.now();
    if (viaP2P) {
      this.stats.p2pBytes += byteCount;
    } else {
      this.stats.httpBytes += byteCount;
    }
    this.stats.totalBytes = this.stats.p2pBytes + this.stats.httpBytes;
    this.stats.p2pRatio = this.stats.totalBytes > 0
      ? Math.round((this.stats.p2pBytes / this.stats.totalBytes) * 100)
      : 0;

    this._speedSamples.push({ ts: now, bytes: byteCount });
    var cutoff = now - 2500;
    while (this._speedSamples.length && this._speedSamples[0].ts < cutoff) {
      this._speedSamples.shift();
    }
    var windowBytes = 0;
    for (var i = 0; i < this._speedSamples.length; i++) {
      windowBytes += this._speedSamples[i].bytes;
    }
    var spanSec = this._speedSamples.length > 1
      ? Math.max(0.25, (now - this._speedSamples[0].ts) / 1000)
      : 1.0;
    this.stats.speedMBps = Number(((windowBytes / (1024 * 1024)) / spanSec).toFixed(2));
    this.stats.storageMode = this.cache._useMemory ? 'memory' : 'indexeddb';
    this._updatePeerCounts();
    this._emitStats();
  };

  AirMeshSwarm.prototype._updatePeerCounts = function () {
    var webrtcOpen = 0;
    this.peers.forEach(function (st) {
      if (st.dc && st.dc.readyState === 'open') webrtcOpen++;
    });
    var activeMirrors = 0;
    this.peerMirrors.forEach(function (m) {
      if (m && (m.httpPort || m.webrtcCapable)) activeMirrors++;
    });
    this.stats.webrtcPeers = webrtcOpen;
    this.stats.peers = Math.max(webrtcOpen, activeMirrors, this.peers.size, this._externalPeerCount || 0);
  };

  AirMeshSwarm.prototype.getStats = function () {
    this._updatePeerCounts();
    this.stats.storageMode = this.cache._useMemory ? 'memory' : 'indexeddb';
    return {
      peers: this.stats.peers,
      webrtcPeers: this.stats.webrtcPeers,
      p2pBytes: this.stats.p2pBytes,
      httpBytes: this.stats.httpBytes,
      bytesUploaded: this.stats.bytesUploaded,
      totalBytes: this.stats.totalBytes,
      speedMBps: this.stats.speedMBps,
      p2pRatio: this.stats.p2pRatio,
      chunksVerified: this.stats.chunksVerified,
      storageMode: this.stats.storageMode
    };
  };

  AirMeshSwarm.prototype.setExternalPeerCount = function (count) {
    if (typeof count === 'number' && !isNaN(count) && count >= 0) {
      var prev = this.stats.peers;
      this._externalPeerCount = Math.max(0, count | 0);
      this._updatePeerCounts();
      if (prev !== this.stats.peers) this._emitStats();
    }
  };

  // -------------------------------------------------------------------------
  // WebRTC Peer Mesh (iceServers: [] + 2.5s timeout fallback)
  // -------------------------------------------------------------------------
  AirMeshSwarm.prototype._sendSignal = function (toPeerId, signal) {
    if (typeof this.wsSender !== 'function' || !toPeerId) return;
    this.wsSender({
      type: 'rtc_signal',
      to: toPeerId,
      from: this.peerId,
      signal: signal
    });
  };

  AirMeshSwarm.prototype._getOrCreatePeer = function (remotePeerId, initiate) {
    var self = this;
    if (!remotePeerId || remotePeerId === self.peerId) return null;
    if (typeof RTCPeerConnection === 'undefined') return null;

    var existing = self.peers.get(remotePeerId);
    if (existing && !existing.closed) return existing;

    var pc;
    try {
      // Strictly offline: zero external STUN/TURN servers
      pc = new RTCPeerConnection({ iceServers: [] });
    } catch (_err) {
      return null;
    }

    var state = {
      id: remotePeerId,
      pc: pc,
      dc: null,
      polite: self.peerId < remotePeerId,
      makingOffer: false,
      closed: false,
      failed: false,
      remoteChunks: new Map(), // cartridgeId -> Set<number>
      openTimer: null
    };
    self.peers.set(remotePeerId, state);

    function startOpenTimeout() {
      if (state.openTimer) clearTimeout(state.openTimer);
      state.openTimer = setTimeout(function () {
        if (!state.dc || state.dc.readyState !== 'open') {
          state.failed = true;
          self._closePeer(remotePeerId, true);
        }
      }, WEBRTC_TIMEOUT_MS);
    }

    function wireDataChannel(dc) {
      state.dc = dc;
      try { dc.binaryType = 'arraybuffer'; } catch (_e) {}

      dc.onopen = function () {
        state.failed = false;
        if (state.openTimer) {
          clearTimeout(state.openTimer);
          state.openTimer = null;
        }
        // Advertise what chunks we already have cached
        self.knownHave.forEach(function (set, cid) {
          if (set.size > 0) {
            try {
              dc.send(JSON.stringify({
                t: 'have',
                cid: cid,
                indices: Array.from(set)
              }));
            } catch (_e) {}
          }
        });
        self._updatePeerCounts();
        self._emitStats();
      };

      dc.onmessage = function (ev) {
        if (typeof ev.data === 'string') {
          self._handleDcControl(state, ev.data);
        } else if (ev.data instanceof ArrayBuffer) {
          self._handleDcBinary(state, ev.data);
        } else if (typeof Blob !== 'undefined' && ev.data instanceof Blob) {
          ev.data.arrayBuffer().then(function (ab) {
            self._handleDcBinary(state, ab);
          });
        }
      };

      dc.onclose = function () {
        self._updatePeerCounts();
        self._emitStats();
      };
      dc.onerror = function () {
        state.failed = true;
      };
    }

    pc.onicecandidate = function (ev) {
      if (ev.candidate) {
        self._sendSignal(remotePeerId, {
          type: 'candidate',
          candidate: ev.candidate
        });
      }
    };

    pc.oniceconnectionstatechange = function () {
      var s = pc.iceConnectionState;
      if (s === 'failed' || s === 'closed' || s === 'disconnected') {
        state.failed = true;
        self._updatePeerCounts();
        self._emitStats();
      }
    };

    pc.ondatachannel = function (ev) {
      if (ev.channel) wireDataChannel(ev.channel);
    };

    startOpenTimeout();

    if (initiate) {
      try {
        var dc = pc.createDataChannel('airmesh-chunks', { ordered: true });
        wireDataChannel(dc);
        state.makingOffer = true;
        pc.createOffer().then(function (offer) {
          return pc.setLocalDescription(offer);
        }).then(function () {
          self._sendSignal(remotePeerId, {
            type: 'offer',
            sdp: pc.localDescription
          });
        }).catch(function () {
          state.failed = true;
        }).then(function () {
          state.makingOffer = false;
        });
      } catch (_err) {
        state.failed = true;
      }
    }

    return state;
  };

  AirMeshSwarm.prototype._closePeer = function (remotePeerId, keepFailedFlag) {
    var st = this.peers.get(remotePeerId);
    if (!st) return;
    st.closed = true;
    if (st.openTimer) {
      clearTimeout(st.openTimer);
      st.openTimer = null;
    }
    try { if (st.dc) st.dc.close(); } catch (_e) {}
    try { if (st.pc) st.pc.close(); } catch (_e) {}
    if (!keepFailedFlag) {
      this.peers.delete(remotePeerId);
    }
    this._updatePeerCounts();
    this._emitStats();
  };

  AirMeshSwarm.prototype.handleSignal = function (msg) {
    var self = this;
    var from = msg && (msg.from || msg.peerId || msg.sender);
    if (!from || from === self.peerId) return;
    var signal = (msg && msg.signal) || msg;
    if (!signal) return;

    var sigType = signal.type || (signal.sdp ? signal.sdp.type : (signal.candidate ? 'candidate' : ''));
    var state = self._getOrCreatePeer(from, false);
    if (!state || state.closed) return;
    var pc = state.pc;

    if (sigType === 'offer' && signal.sdp) {
      var offerCollision = state.makingOffer || pc.signalingState !== 'stable';
      if (offerCollision && !state.polite) return;
      Promise.resolve().then(function () {
        return pc.setRemoteDescription(new RTCSessionDescription(signal.sdp));
      }).then(function () {
        return pc.createAnswer();
      }).then(function (answer) {
        return pc.setLocalDescription(answer);
      }).then(function () {
        self._sendSignal(from, { type: 'answer', sdp: pc.localDescription });
      }).catch(function () {
        state.failed = true;
      });
    } else if (sigType === 'answer' && signal.sdp) {
      pc.setRemoteDescription(new RTCSessionDescription(signal.sdp)).catch(function () {
        state.failed = true;
      });
    } else if (sigType === 'candidate' && signal.candidate) {
      pc.addIceCandidate(new RTCIceCandidate(signal.candidate)).catch(function () {});
    }
  };

  AirMeshSwarm.prototype.handleSwarmHave = function (msg) {
    if (!msg) return;
    var remoteId = msg.peerId || msg.from;
    var cid = msg.cartridgeId || msg.cid;
    var indices = msg.chunks || msg.indices || msg.have;
    if (!remoteId || remoteId === this.peerId || !cid || !Array.isArray(indices)) return;

    var mirror = this.peerMirrors.get(remoteId) || {
      peerId: remoteId,
      ip: msg.ip || '',
      httpPort: msg.httpPort || 0,
      webrtcCapable: msg.webrtcCapable !== false,
      chunks: new Set()
    };
    for (var i = 0; i < indices.length; i++) {
      mirror.chunks.add(Number(indices[i]));
    }
    this.peerMirrors.set(remoteId, mirror);

    var st = this.peers.get(remoteId);
    if (st) {
      var set = st.remoteChunks.get(cid) || new Set();
      for (var j = 0; j < indices.length; j++) set.add(Number(indices[j]));
      st.remoteChunks.set(cid, set);
    }
    this._updatePeerCounts();
    this._emitStats();
  };

  AirMeshSwarm.prototype.handleSwarmStats = function (msg) {
    if (!msg) return;
    if (typeof msg.connectedPeers === 'number') {
      this.setExternalPeerCount(Math.max(0, msg.connectedPeers - 1));
    }
    this._emitStats();
  };

  AirMeshSwarm.prototype._handleDcControl = function (state, rawJson) {
    var self = this;
    var msg;
    try { msg = JSON.parse(rawJson); } catch (_e) { return; }
    if (!msg || !msg.t) return;

    if (msg.t === 'have' && msg.cid && Array.isArray(msg.indices)) {
      var set = state.remoteChunks.get(msg.cid) || new Set();
      for (var i = 0; i < msg.indices.length; i++) set.add(Number(msg.indices[i]));
      state.remoteChunks.set(msg.cid, set);
      return;
    }

    if (msg.t === 'req' && msg.cid && typeof msg.idx === 'number') {
      self.cache.getChunk(msg.cid, msg.idx).then(function (entry) {
        if (!state.dc || state.dc.readyState !== 'open') return;
        if (entry && entry.bytes) {
          try {
            state.dc.send(encodeChunkFrame(msg.cid, msg.idx, entry.bytes));
            self.stats.bytesUploaded += entry.bytes.byteLength;
            self._emitStats();
          } catch (_e) {}
        } else {
          try {
            state.dc.send(JSON.stringify({ t: 'err', cid: msg.cid, idx: msg.idx }));
          } catch (_e) {}
        }
      });
      return;
    }

    if (msg.t === 'err' && msg.cid && typeof msg.idx === 'number') {
      var reqKey = state.id + '|' + msg.cid + '|' + msg.idx;
      var pending = self.pendingReq.get(reqKey);
      if (pending) {
        clearTimeout(pending.timer);
        self.pendingReq.delete(reqKey);
        pending.reject(new Error('peer_missing_chunk'));
      }
    }
  };

  AirMeshSwarm.prototype._handleDcBinary = function (state, arrayBuffer) {
    var frame = decodeChunkFrame(arrayBuffer);
    if (!frame) return;
    var reqKey = state.id + '|' + frame.cartridgeId + '|' + frame.index;
    var pending = this.pendingReq.get(reqKey);
    if (pending) {
      clearTimeout(pending.timer);
      this.pendingReq.delete(reqKey);
      pending.resolve(frame.bytes);
    }
  };

  AirMeshSwarm.prototype._requestChunkViaWebRTC = function (remotePeerId, cartridgeId, index) {
    var self = this;
    var st = self.peers.get(remotePeerId);
    if (!st || !st.dc || st.dc.readyState !== 'open') {
      return Promise.reject(new Error('dc_not_open'));
    }
    var reqKey = remotePeerId + '|' + cartridgeId + '|' + index;
    return new Promise(function (resolve, reject) {
      var timer = setTimeout(function () {
        self.pendingReq.delete(reqKey);
        reject(new Error('webrtc_chunk_timeout'));
      }, WEBRTC_TIMEOUT_MS);

      self.pendingReq.set(reqKey, { resolve: resolve, reject: reject, timer: timer });
      try {
        st.dc.send(JSON.stringify({ t: 'req', cid: cartridgeId, idx: index }));
      } catch (err) {
        clearTimeout(timer);
        self.pendingReq.delete(reqKey);
        reject(err);
      }
    });
  };

  AirMeshSwarm.prototype._fetchWithTimeout = function (url, timeoutMs) {
    var controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
    var timer = setTimeout(function () {
      if (controller) controller.abort();
    }, timeoutMs);

    return fetch(url, controller ? { signal: controller.signal } : undefined)
      .then(function (resp) {
        clearTimeout(timer);
        return resp;
      }, function (err) {
        clearTimeout(timer);
        throw err;
      });
  };

  AirMeshSwarm.prototype._verifyChunk = function (bytes, chunkMeta, headerSha, headerCrc) {
    var actualSha = sha256Hex(bytes);
    var expectedSha = (chunkMeta && chunkMeta.sha256 ? String(chunkMeta.sha256) : '').toLowerCase();
    if (expectedSha && actualSha !== expectedSha) {
      return { ok: false, reason: 'sha256_mismatch', sha256: actualSha };
    }
    if (headerSha && String(headerSha).toLowerCase() !== actualSha) {
      return { ok: false, reason: 'header_sha256_mismatch', sha256: actualSha };
    }
    var actualCrcHex = crc32Hex(bytes);
    var actualCrcNum = crc32(bytes);
    if (chunkMeta && chunkMeta.crc32 !== undefined && chunkMeta.crc32 !== null && chunkMeta.crc32 !== '') {
      var expectedCrc = chunkMeta.crc32;
      if (typeof expectedCrc === 'number') {
        if ((expectedCrc >>> 0) !== actualCrcNum) {
          return { ok: false, reason: 'crc32_mismatch', sha256: actualSha };
        }
      } else {
        var norm = String(expectedCrc).toLowerCase().replace(/^0x/, '');
        if (norm.length <= 8 && ('00000000' + norm).slice(-8) !== actualCrcHex) {
          // Also handle decimal string representation if backend sends decimal
          if (String(actualCrcNum) !== String(expectedCrc)) {
            return { ok: false, reason: 'crc32_mismatch', sha256: actualSha };
          }
        }
      }
    }
    if (headerCrc && String(headerCrc).toLowerCase() !== actualCrcHex && String(headerCrc) !== String(actualCrcNum)) {
      return { ok: false, reason: 'header_crc32_mismatch', sha256: actualSha };
    }
    return { ok: true, sha256: actualSha, crc32: actualCrcHex };
  };

  AirMeshSwarm.prototype._announceHave = function (cartridgeId, haveIndices) {
    if (!cartridgeId || !haveIndices || !haveIndices.length) return;
    var set = this.knownHave.get(cartridgeId) || new Set();
    for (var i = 0; i < haveIndices.length; i++) set.add(haveIndices[i]);
    this.knownHave.set(cartridgeId, set);

    var arr = Array.from(set);
    // Broadcast to connected WebRTC DataChannels
    this.peers.forEach(function (st) {
      if (st.dc && st.dc.readyState === 'open') {
        try {
          st.dc.send(JSON.stringify({ t: 'have', cid: cartridgeId, indices: arr }));
        } catch (_e) {}
      }
    });

    // Notify WsServer (Worker 1A schema: { type: "swarm_have", cartridgeId, have, bytesUploaded, webrtcCapable })
    if (typeof this.wsSender === 'function') {
      this.wsSender({
        type: 'swarm_have',
        peerId: this.peerId,
        cartridgeId: cartridgeId,
        have: arr,
        bytesUploaded: this.stats.bytesUploaded,
        webrtcCapable: typeof RTCPeerConnection !== 'undefined'
      });
    }

    // Notify HttpServer POST /api/peers/<id>
    var self = this;
    var url = this.baseUrl + '/api/peers/' + encodeURIComponent(cartridgeId);
    try {
      fetch(url, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          peerId: this.peerId,
          webrtcCapable: typeof RTCPeerConnection !== 'undefined',
          httpPort: null,
          have: arr,
          bytesUploaded: this.stats.bytesUploaded
        })
      }).then(function (resp) {
        return resp && resp.ok ? resp.json() : null;
      }).then(function (plan) {
        if (plan) self._ingestSwarmPlan(plan);
      }).catch(function () {});
    } catch (_e) {}
  };

  AirMeshSwarm.prototype._ingestSwarmPlan = function (data) {
    var self = this;
    var list = Array.isArray(data) ? data : (data && (data.peers || data.swarm || [])) || [];
    for (var i = 0; i < list.length; i++) {
      var p = list[i];
      var pid = p.peerId || p.id;
      if (!pid || pid === self.peerId) continue;
      var chunkSet = new Set(Array.isArray(p.chunks) ? p.chunks.map(Number) : (Array.isArray(p.have) ? p.have.map(Number) : []));
      self.peerMirrors.set(pid, {
        peerId: pid,
        ip: p.ip || '',
        httpPort: p.httpPort || 0,
        webrtcCapable: Boolean(p.webrtcCapable),
        chunks: chunkSet
      });
      if (p.webrtcCapable) {
        var existing = self.peers.get(pid);
        if (!existing && self.peerId > pid) {
          self._getOrCreatePeer(pid, true);
        }
      }
    }
    self._updatePeerCounts();
    self._emitStats();
    return {
      peers: list,
      chunkOrder: (data && Array.isArray(data.chunkOrder)) ? data.chunkOrder.map(Number) : null
    };
  };

  AirMeshSwarm.prototype._refreshPeers = function (cartridgeId) {
    var self = this;
    var qs = self.peerId ? ('?exclude=' + encodeURIComponent(self.peerId)) : '';
    var url = self.baseUrl + '/api/peers/' + encodeURIComponent(cartridgeId) + qs;
    return self._fetchWithTimeout(url, HTTP_TIMEOUT_MS).then(function (resp) {
      if (!resp.ok) return { peers: [], chunkOrder: null };
      return resp.json();
    }).then(function (data) {
      return self._ingestSwarmPlan(data);
    }).catch(function () {
      return { peers: [], chunkOrder: null };
    });
  };

  AirMeshSwarm.prototype.fetchManifest = function (cartridgeId) {
    var self = this;
    var url = self.baseUrl + '/api/cartridge/' + encodeURIComponent(cartridgeId) + '/manifest.json';
    return self._fetchWithTimeout(url, HTTP_TIMEOUT_MS).then(function (resp) {
      if (!resp.ok) throw new Error('manifest_http_' + resp.status);
      return resp.json();
    }).then(function (manifest) {
      return self.cache.putManifest(cartridgeId, manifest).then(function () {
        return manifest;
      });
    }).catch(function (err) {
      return self.cache.getManifest(cartridgeId).then(function (cached) {
        if (cached) return cached;
        throw err;
      });
    });
  };

  AirMeshSwarm.prototype._downloadSingleChunk = function (cartridgeId, chunkMeta) {
    var self = this;
    var idx = chunkMeta.index;

    // 1. Try open WebRTC DataChannel peers that claim to have chunk `idx`
    var rtcCandidates = [];
    self.peers.forEach(function (st, pid) {
      if (st.dc && st.dc.readyState === 'open' && !st.failed) {
        var rChunks = st.remoteChunks.get(cartridgeId);
        var mirror = self.peerMirrors.get(pid);
        if ((rChunks && rChunks.has(idx)) || (mirror && mirror.chunks && mirror.chunks.has(idx))) {
          rtcCandidates.push(pid);
        }
      }
    });

    // 2. Collect native peer HTTP mirrors (:8082)
    var httpMirrors = [];
    self.peerMirrors.forEach(function (m) {
      if (m.ip && m.httpPort && m.chunks && m.chunks.has(idx)) {
        httpMirrors.push('http://' + m.ip + ':' + m.httpPort + '/chunk/' + encodeURIComponent(cartridgeId) + '/' + idx);
      }
    });

    function tryWebRtc(pos) {
      if (pos >= rtcCandidates.length) return Promise.reject(new Error('no_webrtc_peer'));
      var pid = rtcCandidates[pos];
      return self._requestChunkViaWebRTC(pid, cartridgeId, idx).then(function (bytes) {
        var v = self._verifyChunk(bytes, chunkMeta);
        if (!v.ok) throw new Error(v.reason);
        self._recordBytes(bytes.byteLength, true);
        return { bytes: bytes, meta: v, source: 'webrtc:' + pid };
      }).catch(function () {
        return tryWebRtc(pos + 1);
      });
    }

    function tryMirrorHttp(pos) {
      if (pos >= httpMirrors.length) return Promise.reject(new Error('no_mirror'));
      return self._fetchWithTimeout(httpMirrors[pos], WEBRTC_TIMEOUT_MS).then(function (resp) {
        if (!resp.ok) throw new Error('mirror_http_' + resp.status);
        var hSha = resp.headers.get('X-Chunk-Sha256');
        var hCrc = resp.headers.get('X-Chunk-Crc32');
        return resp.arrayBuffer().then(function (ab) {
          var bytes = new Uint8Array(ab);
          var v = self._verifyChunk(bytes, chunkMeta, hSha, hCrc);
          if (!v.ok) throw new Error(v.reason);
          self._recordBytes(bytes.byteLength, true);
          return { bytes: bytes, meta: v, source: 'peer_http' };
        });
      }).catch(function () {
        return tryMirrorHttp(pos + 1);
      });
    }

    function fetchFromHost() {
      var hostUrl = self.baseUrl + '/api/cartridge/' + encodeURIComponent(cartridgeId) + '/chunk/' + idx;
      return self._fetchWithTimeout(hostUrl, HTTP_TIMEOUT_MS).then(function (resp) {
        if (!resp.ok) throw new Error('host_http_' + resp.status);
        var hSha = resp.headers.get('X-Chunk-Sha256');
        var hCrc = resp.headers.get('X-Chunk-Crc32');
        return resp.arrayBuffer().then(function (ab) {
          var bytes = new Uint8Array(ab);
          var v = self._verifyChunk(bytes, chunkMeta, hSha, hCrc);
          if (!v.ok) throw new Error(v.reason);
          self._recordBytes(bytes.byteLength, false);
          return { bytes: bytes, meta: v, source: 'host_http' };
        });
      });
    }

    return tryWebRtc(0).catch(function () {
      return tryMirrorHttp(0).catch(function () {
        return fetchFromHost();
      });
    });
  };

  /**
   * Downloads and verifies all 64 KB chunks for a cartridge into IndexedDB (or memory fallback).
   * Rarest-first scheduling across discovered peers with 2.5s WebRTC -> HTTP seamless fallback.
   */
  AirMeshSwarm.prototype.downloadCartridge = function (cartridgeId, onProgress) {
    var self = this;
    return self.fetchManifest(cartridgeId).then(function (manifest) {
      var chunks = Array.isArray(manifest.chunks) ? manifest.chunks : [];
      var total = chunks.length;
      if (total === 0) {
        return { manifest: manifest, verified: 0, total: 0, cached: true };
      }

      return Promise.all([
        self.cache.getHaveIndices(cartridgeId, total),
        self._refreshPeers(cartridgeId)
      ]).then(function (pair) {
        var haveIndices = pair[0];
        var swarmPlan = pair[1] || { peers: [], chunkOrder: null };
        var haveSet = new Set(haveIndices);
        if (haveIndices.length > 0) {
          self._announceHave(cartridgeId, haveIndices);
        }

        var missing = [];
        for (var i = 0; i < total; i++) {
          var cMeta = chunks[i];
          var idx = typeof cMeta.index === 'number' ? cMeta.index : i;
          cMeta.index = idx;
          if (!haveSet.has(idx)) missing.push(cMeta);
        }

        var completed = haveSet.size;
        if (typeof onProgress === 'function') {
          onProgress({ cartridgeId: cartridgeId, completed: completed, total: total, percent: Math.round((completed / total) * 100) });
        }

        if (missing.length === 0) {
          return { manifest: manifest, verified: total, total: total, cached: true };
        }

        // Order missing chunks using server rarest-first chunkOrder when available, else local peer counts
        var orderRank = new Map();
        if (swarmPlan.chunkOrder && swarmPlan.chunkOrder.length) {
          for (var r = 0; r < swarmPlan.chunkOrder.length; r++) {
            orderRank.set(swarmPlan.chunkOrder[r], r);
          }
        }
        missing.sort(function (a, b) {
          if (orderRank.size > 0) {
            var ra = orderRank.has(a.index) ? orderRank.get(a.index) : 999999;
            var rb = orderRank.has(b.index) ? orderRank.get(b.index) : 999999;
            if (ra !== rb) return ra - rb;
          }
          var countA = 0;
          var countB = 0;
          self.peerMirrors.forEach(function (m) {
            if (m.chunks && m.chunks.has(a.index)) countA++;
            if (m.chunks && m.chunks.has(b.index)) countB++;
          });
          if (countA !== countB) return countA - countB;
          return a.index - b.index;
        });

        var cursor = 0;
        var newlyVerified = [];
        var lastAnnounceCount = 0;

        function worker() {
          if (cursor >= missing.length) return Promise.resolve();
          var meta = missing[cursor++];
          return self._downloadSingleChunk(cartridgeId, meta).then(function (res) {
            return self.cache.putChunk(cartridgeId, meta.index, res.meta, res.bytes).then(function () {
              self.stats.chunksVerified++;
              completed++;
              newlyVerified.push(meta.index);
              if (newlyVerified.length - lastAnnounceCount >= 4 || completed === total) {
                lastAnnounceCount = newlyVerified.length;
                self._announceHave(cartridgeId, newlyVerified);
              }
              if (typeof onProgress === 'function') {
                onProgress({
                  cartridgeId: cartridgeId,
                  completed: completed,
                  total: total,
                  percent: Math.round((completed / total) * 100),
                  source: res.source
                });
              }
              return worker();
            });
          });
        }

        var workers = [];
        var poolSize = Math.min(MAX_CONCURRENT_CHUNKS, missing.length);
        for (var w = 0; w < poolSize; w++) {
          workers.push(worker());
        }

        return Promise.all(workers).then(function () {
          self._announceHave(cartridgeId, newlyVerified);
          return { manifest: manifest, verified: completed, total: total, cached: false };
        });
      });
    });
  };

  AirMeshSwarm.prototype.getCartridgeProgress = function (cartridgeId) {
    var self = this;
    return self.cache.getManifest(cartridgeId).then(function (manifest) {
      if (!manifest || !Array.isArray(manifest.chunks) || !manifest.chunks.length) {
        return { cached: false, completed: 0, total: 0, percent: 0 };
      }
      var total = manifest.chunks.length;
      return self.cache.getHaveIndices(cartridgeId, total).then(function (have) {
        return {
          cached: have.length === total,
          completed: have.length,
          total: total,
          percent: Math.round((have.length / total) * 100)
        };
      });
    });
  };

  AirMeshSwarm.prototype.assembleCartridgeBytes = function (cartridgeId) {
    var self = this;
    return self.cache.getManifest(cartridgeId).then(function (manifest) {
      if (!manifest || !Array.isArray(manifest.chunks)) {
        throw new Error('manifest_not_cached');
      }
      var total = manifest.chunks.length;
      var reads = [];
      for (var i = 0; i < total; i++) {
        reads.push(self.cache.getChunk(cartridgeId, manifest.chunks[i].index));
      }
      return Promise.all(reads).then(function (entries) {
        var totalLen = 0;
        for (var j = 0; j < entries.length; j++) {
          if (!entries[j] || !entries[j].bytes) throw new Error('missing_chunk_' + j);
          totalLen += entries[j].bytes.byteLength;
        }
        var out = new Uint8Array(totalLen);
        var offset = 0;
        for (var k = 0; k < entries.length; k++) {
          out.set(entries[k].bytes, offset);
          offset += entries[k].bytes.byteLength;
        }
        return { manifest: manifest, bytes: out };
      });
    });
  };

  var swarmInstance = new AirMeshSwarm();
  global.AirMeshSwarm = swarmInstance;

  // Allow Node.js unit-verification of pure-JS SHA-256 & CRC32
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = {
      AirMeshSwarm: AirMeshSwarm,
      sha256Hex: sha256Hex,
      crc32: crc32,
      crc32Hex: crc32Hex
    };
  }
})(typeof window !== 'undefined' ? window : globalThis);
