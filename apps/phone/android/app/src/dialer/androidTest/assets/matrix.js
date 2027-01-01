// Runs before the installed page. Never record field values or request bodies.
(() => {
  const log = (kind, message) => window.frameLog.postMessage(JSON.stringify({
    page: location.pathname, kind, message: String(message).replace(/https?:\S+/g, "url").slice(0, 180)
  }));
  addEventListener("error", e => log("error", e.message || e.target?.tagName || "resource"), true);
  addEventListener("unhandledrejection", e => log("promise", e.reason?.message || e.reason));
  const original = console.error;
  console.error = (...args) => { log("console", args[0]); original.apply(console, args); };
  window.inspectFrame = () => {
    const findings = [];
    const label = el => (el.getAttribute("aria-label") || el.innerText || el.id || el.tagName)
      .trim().replace(/\s+/g, " ").slice(0, 54);
    const issue = (type, el, value) => findings.push([type, label(el), value]);
    const W = innerWidth, H = innerHeight;
    const page = document.documentElement;
    if (page.scrollWidth > W) issue("scroll", page, page.scrollWidth - W);
    const visible = r => r.width && r.height && r.bottom > 0 && r.top < H && r.left < W && r.right > 0;
    const styles = new Map();
    const style = e => {
      if (!styles.has(e)) styles.set(e, getComputedStyle(e));
      return styles.get(e);
    };
    const shown = el => {
      for (let e = el; e; e = e.parentElement) {
        const s = style(e);
        if (!Number(s.opacity) || s.visibility !== "visible" || s.clipPath === "inset(50%)") return false;
      }
      return true;
    };
    const rgba = color => {
      const parts = color.match(/[\d.]+/g)?.map(Number);
      return parts?.length >= 3 ? [...parts.slice(0, 3), parts[3] ?? 1] : null;
    };
    const blend = (fg, bg, a) => bg.map((v, i) => v + a * (fg[i] - v));
    const lum = rgb => rgb.slice(0, 3).reduce((v, c, i) => {
      const x = c / 255;
      return v + [0.2126, 0.7152, 0.0722][i] * (x <= .04045 ? x / 12.92 : ((x + .055) / 1.055) ** 2.4);
    }, 0);
    for (const el of document.querySelectorAll("button,[role=button],a[href],input[type=submit]")) {
      const r = el.getBoundingClientRect();
      if (!visible(r) || !shown(el)) continue;
      const factor = devicePixelRatio / window.androidDensity;
      if (r.width * factor < 48 || r.height * factor < 48)
        issue("target", el, [r.width * factor, r.height * factor].map(n => +n.toFixed(2)));
    }
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    const range = new Range();
    while (walker.nextNode()) {
      const text = walker.currentNode, el = text.parentElement;
      if (!text.textContent.trim() || !el || !shown(el)) continue;
      range.selectNodeContents(text);
      const rects = [...range.getClientRects()].filter(r => r.width && r.height && r.bottom > 0 && r.top < H);
      if (!rects.length) continue;
      const chain = [];
      let clip = false, alpha = 1, gradient = false;
      for (let e = el; e; e = e.parentElement) {
        const s = style(e), box = e.getBoundingClientRect();
        chain.unshift(s);
        alpha *= Number(s.opacity);
        gradient ||= s.backgroundImage !== "none";
        const cutX = /hidden|clip/.test(s.overflowX);
        const cutY = /hidden|clip/.test(s.overflowY);
        if (rects.some(r => (cutX && (r.left < box.left - .5 || r.right > box.right + .5)) ||
            (cutY && (r.top < box.top - .5 || r.bottom > box.bottom + .5)))) clip = true;
      }
      if (clip) issue("clipped", el, true);
      if (rects.some(r => r.left < 0 || r.right > W || r.top < 0 || r.bottom > H)) issue("outside", el, true);
      if (!rects.some(visible)) continue;
      const fg = rgba(style(el).color);
      let bg = [255, 255, 255];
      for (const s of chain) {
        const c = rgba(s.backgroundColor);
        if (c) bg = blend(c, bg, c[3]);
      }
      if (fg) {
        const l1 = lum(blend(fg, bg, fg[3] * alpha)), l2 = lum(bg);
        const ratio = (Math.max(l1,l2) + .05) / (Math.min(l1,l2) + .05);
        if (ratio < 4.5) issue("contrast", el, [Number(ratio.toFixed(3)), gradient ? "image" : "css"]);
      }
    }
    return {width: W, height: H, dark: matchMedia("(prefers-color-scheme: dark)").matches,
      zoom: visualViewport.scale, font: style(document.body).fontSize, findings};
  };
})();
