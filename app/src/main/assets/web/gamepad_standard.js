// Star OS: cloud-game pages only. Android's WebView already puts gamepad buttons and sticks in the
// standard positions (A=0, B=1, X=2, Y=3, LB=4, RB=5, LT=6, RT=7, ..., d-pad 12-15, left stick axes 0-1),
// but some WebView versions leave gamepad.mapping empty, and some games ignore pads that are not
// "standard". This only relabels such pads. It changes no input and touches nothing else on the page.
(function () {
  if (window.__starPad || !navigator.getGamepads) return;
  window.__starPad = 1;
  var orig = navigator.getGamepads.bind(navigator);
  var cache = new WeakMap();
  function std(p) {
    if (!p || p.mapping !== '') return p;
    var w = cache.get(p);
    if (w) return w;
    w = new Proxy(p, {
      get: function (t, k) {
        if (k === 'mapping') return 'standard';
        var v = t[k];
        return typeof v === 'function' ? v.bind(t) : v;
      }
    });
    cache.set(p, w);
    return w;
  }
  navigator.getGamepads = function () {
    var a = orig(), out = [];
    for (var i = 0; i < a.length; i++) out.push(std(a[i]));
    return out;
  };
  ['gamepadconnected', 'gamepaddisconnected'].forEach(function (n) {
    window.addEventListener(n, function (e) {
      try { Object.defineProperty(e, 'gamepad', { value: std(e.gamepad) }); } catch (_) {}
    }, true);
  });
})();
