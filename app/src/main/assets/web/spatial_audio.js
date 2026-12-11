// Star OS: the page's video/audio sound comes from where its window is (left/right), like a real
// screen in the room. Star OS calls window.__starPan(-1..1) as the window or your head moves.
// Safety: only media the page may process (same site or blob/data, which is how YouTube plays), never
// protected movies (DRM) or cross-site files: Web Audio would turn those silent. If our route still
// goes silent while the video plays, this site is left alone from then on and the page reloads once.
(function () {
  if (window.__starPan) return;
  var AC = window.AudioContext || window.webkitAudioContext;
  var off = false;
  try { off = localStorage.getItem('__starNoPan') === '1'; } catch (e) {}
  if (!AC || off) { window.__starPan = function () {}; return; }
  var ctx = null, pan = 0, panners = [];

  function allowed(el) {
    if (el.__starPan || el.mediaKeys) return false;
    var src = el.currentSrc || el.src || '';
    if (!src) return false;
    if (src.indexOf('blob:') === 0 || src.indexOf('data:') === 0) return true;
    try {
      if (new URL(src, location.href).origin === location.origin) return true;
    } catch (e) { return false; }
    // Cross-site: only when the page asked for CORS (it would not play at all without it).
    return el.crossOrigin === 'anonymous' || el.crossOrigin === 'use-credentials';
  }

  function attach(el) {
    if (!allowed(el)) return;
    if (!ctx) { try { ctx = new AC(); } catch (e) { return; } }
    // Never route sound into a context that is not playing: the video would go quiet.
    if (ctx.state !== 'running') { ctx.resume().then(function () { attach(el); }, function () {}); return; }
    try {
      var source = ctx.createMediaElementSource(el);
      var p = ctx.createStereoPanner();
      var probe = ctx.createAnalyser();
      p.pan.value = pan;
      source.connect(p); p.connect(ctx.destination); p.connect(probe);
      el.__starPan = 1;
      panners.push(p);
      watch(el, probe);
    } catch (e) {}
  }

  // Sound the element decodes that never reaches our output means Web Audio blocked it.
  function watch(el, probe) {
    var buf = new Float32Array(probe.fftSize), quiet = 0, lastBytes = -1;
    var t = setInterval(function () {
      if (!document.contains(el)) { clearInterval(t); return; }
      if (el.paused || el.muted || el.volume === 0) { quiet = 0; return; }
      var bytes = el.webkitAudioDecodedByteCount;
      var decoding = typeof bytes === 'number' && lastBytes >= 0 && bytes > lastBytes;
      lastBytes = typeof bytes === 'number' ? bytes : -1;
      probe.getFloatTimeDomainData(buf);
      var peak = 0;
      for (var i = 0; i < buf.length; i++) { var a = Math.abs(buf[i]); if (a > peak) peak = a; }
      // Any sound at all proves the route works: stop watching.
      if (peak > 0) { clearInterval(t); return; }
      if (decoding) quiet++;
      // Ten seconds of decoded sound and nothing came out (longer than a quiet intro).
      if (quiet >= 20) {
        clearInterval(t);
        try { localStorage.setItem('__starNoPan', '1'); } catch (e) {}
        location.reload();
      }
    }, 500);
  }

  document.addEventListener('playing', function (e) {
    var el = e.target;
    if (el && (el.tagName === 'VIDEO' || el.tagName === 'AUDIO')) attach(el);
  }, true);

  window.__starPan = function (v) {
    pan = Math.max(-1, Math.min(1, v));
    if (!ctx) return;
    for (var i = 0; i < panners.length; i++) panners[i].pan.setTargetAtTime(pan, ctx.currentTime, 0.08);
  };
})();
