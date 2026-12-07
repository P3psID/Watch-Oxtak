/*
 * Pose les repères .wa-hide et .wa-wrap (voir override.css) sur les éléments de grok.com qu'on veut
 * masquer ou corriger. On les trouve par leur TEXTE, car les classes du site changent à chaque mise en ligne.
 * Léger : un parcours des nœuds de texte, au plus toutes les 250 ms, uniquement quand la page change.
 */
(() => {
  'use strict';
  if (window.__waTweaks) return;
  window.__waTweaks = true;

  const BANNER_TEXT = 'View in the Grok app';
  const FOOTER_TEXT = 'you agree to our';
  let timer = 0;

  const rectOf = (el) => el.getBoundingClientRect();

  /** Plus grand ancêtre qui ressemble à une barre pleine largeur collée en haut (hauteur < 90 px). */
  const topBarOf = (el) => {
    let best = null;
    for (let n = el, i = 0; n && n !== document.body && i < 8; n = n.parentElement, i++) {
      const r = rectOf(n);
      if (r.height >= 90 || r.width < innerWidth - 2) { if (best) break; else continue; }
      if (r.top <= 1) best = n;
    }
    return best;
  };

  /** Couleur de fond réelle derrière un élément : la première non transparente parmi ses ancêtres. */
  const solidBackground = (el) => {
    for (let n = el.parentElement; n; n = n.parentElement) {
      const bg = getComputedStyle(n).backgroundColor;
      if (bg && bg !== 'rgba(0, 0, 0, 0)' && bg !== 'transparent') return bg;
    }
    return null;
  };

  /**
   * Le texte du bas est posé en absolu par-dessus la liste des suggestions : sans fond, les deux se
   * superposent. On lui donne le fond de la page pour qu'il passe proprement par-dessus.
   */
  const solidifyFooter = (textEl) => {
    for (let n = textEl, i = 0; n && n !== document.body && i < 5; n = n.parentElement, i++) {
      if (getComputedStyle(n).position !== 'absolute') continue;
      const bg = solidBackground(n);
      if (bg && n.style.backgroundColor !== bg) n.style.setProperty('background-color', bg, 'important');
      return;
    }
  };

  const scan = () => {
    timer = 0;
    const body = document.body;
    if (!body) return;
    const walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT);
    let node;
    while ((node = walker.nextNode())) {
      const text = node.data;
      if (!text || text.length < 10) continue;
      const el = node.parentElement;
      if (!el) continue;

      if (text.includes(BANNER_TEXT)) {
        const bar = topBarOf(el);
        if (bar && !bar.classList.contains('wa-hide')) bar.classList.add('wa-hide');
      } else if (text.includes(FOOTER_TEXT)) {
        // Le texte et ses deux parents directs imposent « nowrap » : on les libère.
        let n = el;
        for (let i = 0; n && i < 3; n = n.parentElement, i++) {
          if (getComputedStyle(n).whiteSpace === 'nowrap' && !n.classList.contains('wa-wrap')) n.classList.add('wa-wrap');
        }
        solidifyFooter(el);
      }
    }
  };

  const schedule = () => { if (!timer) timer = setTimeout(scan, 250); };

  const start = () => {
    new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
    schedule();
  };
  if (document.documentElement) start();
  else document.addEventListener('readystatechange', start, { once: true });
})();
