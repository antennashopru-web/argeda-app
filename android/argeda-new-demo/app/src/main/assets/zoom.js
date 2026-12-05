// Просмотр фото на весь экран: листать пальцем, увеличивать щипком или двойным нажатием,
// закрыть — крестик, кнопка «Назад» или смахнуть фото вниз. Без библиотек, только касания (Pointer Events).
(function () {
  const MAX = 5, DBL = 2.5;
  let root, track, counter, list = [], idx = 0, open = false;
  let s = 1, tx = 0, ty = 0;           // увеличение и сдвиг текущего фото
  const pts = new Map();               // пальцы на экране
  let g = null, lastTap = { t: 0, x: 0, y: 0 };

  const W = () => root.clientWidth, H = () => root.clientHeight;
  const cur = () => track.children[idx] && track.children[idx].firstChild;
  const clampN = (v, a, b) => Math.max(a, Math.min(b, v));

  // Размер фото без увеличения (вписано в экран целиком)
  function fit() {
    const im = cur(), w = W(), h = H();
    if (!im || !im.naturalWidth) return { w, h };
    const k = Math.min(w / im.naturalWidth, h / im.naturalHeight);
    return { w: im.naturalWidth * k, h: im.naturalHeight * k };
  }
  function limits(sc) {
    const f = fit();
    return { x: Math.max(0, (f.w * sc - W()) / 2), y: Math.max(0, (f.h * sc - H()) / 2) };
  }
  function apply(anim) {
    const im = cur(); if (!im) return;
    im.style.transition = anim ? 'transform .22s ease' : 'none';
    im.style.transform = `translate(${tx}px,${ty}px) scale(${s})`;
  }
  function clampPan() { const l = limits(s); tx = clampN(tx, -l.x, l.x); ty = clampN(ty, -l.y, l.y); }
  function setTrack(dx, anim) {
    track.style.transition = anim ? 'transform .25s ease' : 'none';
    track.style.transform = `translateX(${-idx * W() + dx}px)`;
  }
  function resetZoom(anim) { s = 1; tx = 0; ty = 0; apply(anim); }
  function show(i, anim) {
    if (i !== idx) { resetZoom(false); idx = i; }
    setTrack(0, anim);
    counter.textContent = list.length > 1 ? (idx + 1) + ' из ' + list.length : '';
    root.style.background = '';
  }
  // Увеличить так, чтобы точка (px, py) экрана осталась под пальцем
  function zoomAt(ns, px, py, anim) {
    const cx = px - W() / 2, cy = py - H() / 2;
    const ox = (cx - tx) / s, oy = (cy - ty) / s;
    s = ns; tx = cx - ox * s; ty = cy - oy * s;
    if (s <= 1) { s = 1; tx = 0; ty = 0; }
    clampPan(); apply(anim);
  }

  function build() {
    root = document.createElement('div');
    root.id = 'zv';
    root.setAttribute('role', 'dialog');
    root.setAttribute('aria-modal', 'true');
    root.innerHTML = '<div class="zv-track"></div><div class="zv-top"><span class="zv-n"></span>'
      + '<button class="zv-x" aria-label="Закрыть"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><path d="M6 6l12 12M18 6 6 18"/></svg></button></div>'
      + '<div class="zv-hint">Разведите два пальца, чтобы увеличить</div>';
    document.body.appendChild(root);
    track = root.querySelector('.zv-track');
    counter = root.querySelector('.zv-n');
    root.querySelector('.zv-x').addEventListener('click', e => { e.stopPropagation(); close(); });
    root.addEventListener('pointerdown', down);
    root.addEventListener('pointermove', move);
    root.addEventListener('pointerup', up);
    root.addEventListener('pointercancel', up);
    root.addEventListener('click', e => e.stopPropagation());
    window.addEventListener('resize', () => { if (open) { resetZoom(false); setTrack(0, false); } });
  }

  function startOne(p) {
    g = { mode: s > 1 ? 'pan' : null, x0: p.x, y0: p.y, tx0: tx, ty0: ty, t0: Date.now(), moved: false };
  }
  function down(e) {
    if (e.target.closest('.zv-x')) return;
    try { root.setPointerCapture(e.pointerId); } catch (_) { }
    pts.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (pts.size === 1) startOne(pts.get(e.pointerId));
    else if (pts.size === 2) {
      const [a, b] = [...pts.values()];
      if (g && g.mode === 'swipe') show(idx, true);
      g = { mode: 'pinch', d0: Math.hypot(a.x - b.x, a.y - b.y) || 1, s0: s, moved: true,
        mx: (a.x + b.x) / 2, my: (a.y + b.y) / 2, tx0: tx, ty0: ty };
    }
  }
  function move(e) {
    if (!pts.has(e.pointerId) || !g) return;
    pts.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (g.mode === 'pinch' && pts.size >= 2) {
      const [a, b] = [...pts.values()];
      const d = Math.hypot(a.x - b.x, a.y - b.y), mx = (a.x + b.x) / 2, my = (a.y + b.y) / 2;
      const ns = clampN(g.s0 * d / g.d0, 0.8, MAX);
      // точка фото под серединой пальцев в начале щипка остаётся под ней
      const cx0 = g.mx - W() / 2, cy0 = g.my - H() / 2, ox = (cx0 - g.tx0) / g.s0, oy = (cy0 - g.ty0) / g.s0;
      s = ns; tx = (mx - W() / 2) - ox * s; ty = (my - H() / 2) - oy * s;
      apply(false);
      return;
    }
    const p = pts.get(e.pointerId), dx = p.x - g.x0, dy = p.y - g.y0;
    if (!g.moved && Math.hypot(dx, dy) > 8) {
      g.moved = true;
      if (!g.mode) g.mode = Math.abs(dx) > Math.abs(dy) ? 'swipe' : (dy > 0 ? 'down' : 'none');
    }
    if (!g.moved) return;
    if (g.mode === 'pan') { tx = g.tx0 + dx; ty = g.ty0 + dy; clampPan(); apply(false); }
    else if (g.mode === 'swipe') {
      const edge = (idx === 0 && dx > 0) || (idx === list.length - 1 && dx < 0);
      setTrack(edge ? dx / 3 : dx, false);
    } else if (g.mode === 'down') {
      ty = Math.max(0, dy); apply(false);
      root.style.background = `rgba(0,0,0,${Math.max(0.35, 1 - dy / 500)})`;
    }
  }
  function up(e) {
    if (!pts.has(e.pointerId)) return;
    const p = pts.get(e.pointerId);
    pts.delete(e.pointerId);
    if (!g) return;
    if (g.mode === 'pinch') {
      if (pts.size === 1) {               // один палец остался — дальше двигаем фото
        if (s < 1.05) resetZoom(true); else { clampPan(); apply(true); }
        startOne([...pts.values()][0]); g.mode = s > 1 ? 'pan' : 'none'; g.moved = true;
      } else if (pts.size === 0) { if (s < 1.05) resetZoom(true); else { clampPan(); apply(true); } g = null; }
      return;
    }
    if (pts.size) return;
    const dx = p.x - g.x0, dy = p.y - g.y0, dt = Date.now() - g.t0;
    if (!g.moved && dt < 300) {           // нажатие: двойное — увеличить/вернуть
      const now = Date.now();
      if (now - lastTap.t < 320 && Math.hypot(p.x - lastTap.x, p.y - lastTap.y) < 40) {
        if (s > 1) resetZoom(true); else zoomAt(DBL, p.x, p.y, true);
        lastTap.t = 0;
      } else lastTap = { t: now, x: p.x, y: p.y };
    } else if (g.mode === 'swipe') {
      const fast = Math.abs(dx) / Math.max(dt, 1) > 0.5;
      let ni = idx;
      if ((dx < -W() * 0.18 || (fast && dx < -30)) && idx < list.length - 1) ni = idx + 1;
      else if ((dx > W() * 0.18 || (fast && dx > 30)) && idx > 0) ni = idx - 1;
      show(ni, true);
    } else if (g.mode === 'down') {
      if (dy > 110) close(); else { resetZoom(true); root.style.background = ''; }
    }
    g = null;
  }

  function openView(srcs, start) {
    list = (srcs || []).filter(Boolean);
    if (!list.length) return;
    if (!root) build();
    track.innerHTML = list.map(u => '<div class="zv-s"><img draggable="false" decoding="async" alt=""></div>').join('');
    [...track.querySelectorAll('img')].forEach((im, i) => { im.src = list[i]; });
    idx = clampN(start | 0, 0, list.length - 1); s = 1; tx = 0; ty = 0; pts.clear(); g = null;
    open = true;
    root.classList.add('open');
    show(idx, false);
    root.querySelector('.zv-hint').classList.toggle('gone', !!localStorage.getItem('zvHint'));
    try { localStorage.setItem('zvHint', '1'); } catch (_) { }
  }
  function close() {
    if (!open) return false;
    open = false;
    root.classList.remove('open');
    pts.clear(); g = null;
    setTimeout(() => { if (!open) track.innerHTML = ''; }, 250);
    return true;
  }
  window.ZoomView = { open: openView, close, isOpen: () => open };
})();
