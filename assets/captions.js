// Finds a video's own captions in any frame and passes their words to the app.
(function () {
  if (window.__dub) return; window.__dub = 1;
  var B = window.dubBridge; if (!B) return;
  var on = false, src = 'auto', tgt = 'hi', last = '', told = '', href = '', timer = 0, tries = 0, picked = null, rect = '', time = -1, css = null, state = '', heardTT = {}, list = null, sent = [0, 0];
  function post(o) { try { B.postMessage(JSON.stringify(o)); } catch (e) {} }
  function base(l) { return (l || '').toLowerCase().split('-')[0]; }
  function choose(list, lang, auto) {          // the wanted language, else any that is not already the reader's own
    function best(f) { var a = list.filter(f); return a.filter(function (t) { return !auto(t); })[0] || a[0]; }
    return (src !== 'auto' && best(function (t) { return base(lang(t)) === src; })) || best(function (t) { return base(lang(t)) !== tgt; }) || list[0];
  }
  function video() {
    var v = [].slice.call(document.querySelectorAll('video')), b = null, m = -1;
    v.forEach(function (x) { var r = x.getBoundingClientRect(), a = r.width * r.height + (x.paused ? 0 : 1e7); if (a > m) { m = a; b = x; } });
    return b;
  }
  function tell(lang, label) { var k = lang + label; if (told !== k) { told = k; post({ t: 'caps', lang: lang, label: label }); } }
  function youtube() {
    if (!/(^|\.)youtube(-nocookie)?\.com$/.test(location.hostname)) return;
    var p = document.getElementById('movie_player'); if (!p || !p.getOption || picked) return;
    try {
      if (p.loadModule) p.loadModule('captions');
      var l = p.getOption('captions', 'tracklist') || [];
      if (!l.length) return;
      picked = choose(l, function (t) { return t.languageCode; }, function (t) { return t.kind === 'asr'; });
      p.setOption('captions', 'track', picked); tell(picked.languageCode, picked.displayName || '');
    } catch (e) {}
  }
  // The player fetches a video's whole caption file. Reading that answer gives every line in advance, with its time.
  function keep(url, body) {
    try {
      var u = new URL(url, location.href), q = u.searchParams; if (!/\/api\/timedtext$/.test(u.pathname) || q.get('tlang')) return;
      var a = (JSON.parse(body).events || []).filter(function (e) { return e.segs; }).map(function (e) {
        return { s: e.tStartMs / 1000, e: (e.tStartMs + (e.dDurationMs || 4000)) / 1000, x: e.segs.map(function (g) { return g.utf8 || ''; }).join('').trim() }; }).filter(function (e) { return e.x; });
      if (!a.length) return;
      var asr = q.get('kind') === 'asr', out = [];
      a.forEach(function (e, i) {                 // machine captions come in scraps: join them into lines of a readable length
        var p = out[out.length - 1];
        if (asr && p && p.x.length < 60 && !/[.?!。？！।]$/.test(p.x) && e.s - a[i - 1].s < 6 && e.s - p.s < 7) { p.x += ' ' + e.x; p.e = e.e; } else { if (p && p.e > e.s) p.e = e.s; out.push(e); }
      });
      (heardTT[q.get('v')] = heardTT[q.get('v')] || {})[q.get('lang')] = out;
    } catch (e) {}
  }
  try {
    var f0 = window.fetch;
    if (f0) window.fetch = function (r) { var p = f0.apply(this, arguments), u = (r && r.url) || String(r); if (u.indexOf('/api/timedtext') >= 0) p.then(function (a) { return a.clone().text(); }).then(function (t) { keep(u, t); }).catch(function () {}); return p; };
    var o0 = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (m, u) { var x = this; if (String(u).indexOf('/api/timedtext') >= 0) x.addEventListener('load', function () { try { keep(String(u), x.responseType === 'json' ? JSON.stringify(x.response) : x.responseText); } catch (e) {} }); return o0.apply(this, arguments); };
  } catch (e) {}
  function fetched(v) {
    var m = /[?&]v=([\w-]+)/.exec(location.href) || /\/(?:embed|shorts|live)\/([\w-]+)/.exec(location.pathname), k = m && heardTT[m[1]]; if (!k) return null;
    var g = picked ? picked.languageCode : Object.keys(k)[0]; if (!k[g]) return null;
    if (list !== k[g]) { list = k[g]; sent = [0, 0]; } if (!told) tell(g, ''); var c = list.filter(function (e) { return e.s <= v.currentTime && v.currentTime < e.e; }).pop();
    return { text: c ? c.x : '', lang: g };
  }
  function clean(s) { return s.replace(/<[^>]*>/g, '').replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>'); }
  function ahead(t) {                             // the lines of the coming minutes, so they can be proofread in time
    if (!list || !list.length) return;
    var i = 0; while (i < list.length && list[i].e <= t) i++;
    if (i < sent[0] || i > sent[1]) sent = [i, i];
    if (sent[1] - i < 20 && sent[1] < list.length) { var n = Math.min(list.length, i + 45); post({ t: 'ahead', lines: list.slice(sent[1], n).map(function (e) { return e.x.trim(); }) }); sent[1] = n; }
  }
  function track(v) {
    var l = [].slice.call(v.textTracks || []).filter(function (t) { return t.kind === 'subtitles' || t.kind === 'captions'; });
    if (!l.length) return null;
    var t = choose(l, function (t) { return t.language; }, function () { return false; });
    l.forEach(function (x) { if (x === t) { if (x.mode !== 'hidden') x.mode = 'hidden'; } else if (x.mode === 'showing') x.mode = 'disabled'; });
    tell(t.language || '', t.label || '');
    var all = t.cues || []; if (!list || list.n !== all.length || list.t !== t) { list = [].slice.call(all).map(function (c) { return { s: c.startTime, e: c.endTime, x: clean(c.text || '') }; }); list.n = all.length; list.t = t; sent = [0, 0]; }
    var s = [].slice.call(t.activeCues || []).map(function (c) { return c.text || ''; }).join('\n');
    return { text: clean(s), lang: t.language || '' };
  }
  var SPOTS = '.ytp-caption-segment,.vjs-text-track-cue,.jw-text-track-cue,.plyr__caption,.shaka-text-container span,.dplayer-subtitle,.art-subtitle,.bmpui-ui-subtitle-label,.libassjs-text,.captions-text,.vp-captions span';
  function drawn() {
    var a = [].slice.call(document.querySelectorAll(SPOTS)).filter(function (e) { return !e.querySelector(SPOTS); }).map(function (e) { return e.textContent.trim(); }).filter(Boolean);
    return a.length ? { text: a.join('\n'), lang: picked ? picked.languageCode : '', roll: !!(picked && picked.kind === 'asr') } : null;
  }
  function place() {
    if (window.top !== window) return;
    var m = 0, y = 0;
    [].slice.call(document.querySelectorAll('video,iframe')).forEach(function (e) { var r = e.getBoundingClientRect(); if (r.width > 160 && r.height > 90 && r.bottom > 60 && r.top < innerHeight && r.width * r.height > m) { m = r.width * r.height; y = r.bottom; } });
    var k = m ? (y / innerHeight).toFixed(3) : ''; if (k !== rect) { rect = k; post({ t: 'rect', y: +k || 0 }); }
  }
  function hideOwn(yes) {                     // the original line is shown by the app, so the page's copy would only double it
    try {
      if (!css) { css = new CSSStyleSheet(); css.replaceSync('.caption-window,.ytp-caption-window-container{opacity:0!important}'); }
      var s = [].slice.call(document.adoptedStyleSheets).filter(function (x) { return x !== css; }); if (yes) s.push(css); document.adoptedStyleSheets = s;
    } catch (e) {}
  }
  function tick() {
    if (location.href !== href) { href = location.href; told = ''; picked = null; last = ''; list = null; sent = [0, 0]; }
    place();
    var v = video(); if (!v) return;
    var s = v.paused ? 'paused' : 'playing'; if (s !== state) { state = s; post({ t: s, muted: v.muted || !v.volume }); }
    if (!on) return;
    if (time >= 0 && Math.abs(v.currentTime - time) > 3) { sent = [0, 0]; post({ t: 'seek' }); } time = v.currentTime;
    if (tries++ % 5 === 0) youtube();
    var c = track(v) || fetched(v) || drawn(), x = c ? c.text.trim() : '';
    if (x && !told) tell(c.lang, '');
    if (told) ahead(v.currentTime);
    if (x !== last) { last = x; post({ t: 'cap', text: x, lang: c ? c.lang : '', roll: !!(c && c.roll) }); }
  }
  B.onmessage = function (e) {
    var m = JSON.parse(e.data); src = m.src; tgt = m.tgt; last = ''; told = ''; time = -1; sent = [0, 0]; rect = ''; state = '';
    if (m.on !== on || m.on) { picked = null; tries = 0; } on = m.on; hideOwn(on); if (on) { tick(); post({ t: 'ack' }); }
  };
  setInterval(tick, 200);
  post({ t: 'hello' });
})();
