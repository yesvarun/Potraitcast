// Finds a video's own captions in any frame and passes their words to the app.
(function () {
  if (window.__dub) return; window.__dub = 1;
  var B = window.dubBridge; if (!B) return;
  var on = false, src = 'auto', tgt = 'hi', last = '', told = '', href = '', timer = 0, tries = 0, picked = null, rect = '', time = -1, css = null, state = '';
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
  function track(v) {
    var l = [].slice.call(v.textTracks || []).filter(function (t) { return t.kind === 'subtitles' || t.kind === 'captions'; });
    if (!l.length) return null;
    var t = choose(l, function (t) { return t.language; }, function () { return false; });
    l.forEach(function (x) { if (x === t) { if (x.mode !== 'hidden') x.mode = 'hidden'; } else if (x.mode === 'showing') x.mode = 'disabled'; });
    tell(t.language || '', t.label || '');
    var s = [].slice.call(t.activeCues || []).map(function (c) { return c.text || ''; }).join('\n');
    return { text: s.replace(/<[^>]*>/g, '').replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>'), lang: t.language || '' };
  }
  var SPOTS = '.ytp-caption-segment,.vjs-text-track-cue,.jw-text-track-cue,.plyr__caption,.shaka-text-container span,.dplayer-subtitle,.art-subtitle,.bmpui-ui-subtitle-label,.libassjs-text,.captions-text,.vp-captions span';
  function drawn() {
    var a = [].slice.call(document.querySelectorAll(SPOTS)).filter(function (e) { return !e.querySelector(SPOTS); }).map(function (e) { return e.textContent.trim(); }).filter(Boolean);
    return a.length ? { text: a.join('\n'), lang: picked ? picked.languageCode : '' } : null;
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
    if (location.href !== href) { href = location.href; told = ''; picked = null; last = ''; }
    place();
    var v = video(); if (!v) return;
    var s = v.paused ? 'paused' : 'playing'; if (s !== state) { state = s; post({ t: s, muted: v.muted || !v.volume }); }
    if (!on) return;
    if (time >= 0 && Math.abs(v.currentTime - time) > 3) post({ t: 'seek' }); time = v.currentTime;
    if (tries++ % 5 === 0) youtube();
    var c = track(v) || drawn(), x = c ? c.text.trim() : '';
    if (x && !told) tell(c.lang, '');
    if (x !== last) { last = x; post({ t: 'cap', text: x, lang: c ? c.lang : '' }); }
  }
  B.onmessage = function (e) {
    var m = JSON.parse(e.data); src = m.src; tgt = m.tgt; last = ''; told = ''; time = -1; rect = ''; state = '';
    if (m.on !== on || m.on) { picked = null; tries = 0; } on = m.on; hideOwn(on); if (on) { tick(); post({ t: 'ack' }); }
  };
  setInterval(tick, 200);
  post({ t: 'hello' });
})();
