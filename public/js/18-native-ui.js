// Bridge between the native player controls (NativeControls.kt) and the web player.
// Native controls call window.astraNc.*; when the web settings sheet or episode list is closed
// they are brought back with AstraNative.ncResume().
window.astraNc = {
  prev() { const b = document.getElementById('btnPrevEp'); if (b) b.click(); },
  next() { const b = document.getElementById('btnNextEp'); if (b) b.click(); },
  back() { try { if (typeof toggleFullscreen === 'function') toggleFullscreen(); } catch (e) {} },
  menu() { const b = document.getElementById('settingsBtn'); if (b) b.click(); },
  // play / seek go through the web player so its state (pause screen, history, subtitles) stays in step
  toggle() { const v = document.getElementById('videoElement'); if (!v) return; if (v.paused) v.play(); else v.pause(); },
  seekBy(sec) { const v = document.getElementById('videoElement'); if (!v) return; const d = isFinite(v.duration) ? v.duration : 1e9; v.currentTime = Math.max(0, Math.min(d, v.currentTime + sec)); },
  seekTo(sec) { const v = document.getElementById('videoElement'); if (v) v.currentTime = Math.max(0, sec); },
  rate(r) { const v = document.getElementById('videoElement'); if (v) v.playbackRate = r; },
  title() { const t = document.getElementById('playerCurrentTitle'); return t ? t.textContent.trim() : ''; }
};
(function () {
  const sm = document.getElementById('settingsModal');
  const dr = document.getElementById('playerEpisodesDrawer');
  const check = () => {
    const open = (sm && sm.classList.contains('open')) || (dr && dr.classList.contains('open'));
    if (!open && document.documentElement.classList.contains('astra-nc')) {
      try { AstraNative.ncResume(); } catch (e) {}
    }
  };
  [sm, dr].forEach(el => { if (el) new MutationObserver(check).observe(el, { attributes: true, attributeFilter: ['class'] }); });
})();

// ---- Native settings pages: rows are read from the web settings, changes set the same control ----
(function () {
  astraNc.section = function (sec) {
    const out = [];
    document.querySelectorAll('#view-settings .settings-card[data-sec="' + sec + '"]').forEach((card) => {
      if (card.classList.contains('gone') || card.style.display === 'none') return;
      card.querySelectorAll('.setting-item').forEach((item) => {
        if (item.style.display === 'none' || item.classList.contains('web-only') || item.classList.contains('host-only')) return;
        const el = item.querySelector('input[type=checkbox][id], select[id]');
        if (!el) return;
        const h = item.querySelector('h5'), p = item.querySelector('p');
        const row = { id: el.id, title: h ? h.textContent.trim() : el.id, desc: p ? p.textContent.trim() : '' };
        if (el.type === 'checkbox') { row.type = 'toggle'; row.value = el.checked; }
        else { row.type = 'choice'; row.value = el.value; row.options = Array.from(el.options).map((o) => [o.value, o.textContent.trim()]); }
        out.push(row);
      });
    });
    return out;
  };
  astraNc.setPref = function (id, v) {
    const el = document.getElementById(id); if (!el) return;
    if (el.type === 'checkbox') el.checked = (v === 'true' || v === true); else el.value = v;
    el.dispatchEvent(new Event('change', { bubbles: true }));
  };
  // Settings hub rows open the native page for sections that have one.
  const home = document.getElementById('setHome');
  if (home) home.addEventListener('click', (e) => {
    const b = e.target.closest('.set-row'); if (!b) return;
    try { if (window.AstraNative && AstraNative.openScreen && AstraNative.openScreen(b.dataset.sec)) { e.stopImmediatePropagation(); e.preventDefault(); } } catch (x) {}
  }, true);
})();
