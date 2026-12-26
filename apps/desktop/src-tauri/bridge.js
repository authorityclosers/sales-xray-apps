// Runs before the page, in the app's main window only, and only on Sales XRay's own address.
// What the page gets is `window.SXComputer`: four words, nothing of the computer (src/bridge.rs answers them).
(() => {
  if (window.top !== window || location.origin !== "__SITE__" || window.SXComputer) return;
  const say = (word, args) => {
    try {
      return window.__TAURI_INTERNALS__.invoke(word, args);
    } catch (reason) {
      return Promise.reject(reason);
    }
  };
  const words = Object.freeze({
    state: (now) => say("state", { now }),
    notice: (notice) => say("notice", { notice }),
    signIn: (url) => say("browser", { url: String(url) }),
    about: () => say("about"),
  });
  Object.defineProperty(window, "SXComputer", { value: words, enumerable: true });

  // The page hears "sx-computer" and answers with preventDefault(). A page from before that still gets there the plain way.
  const heard = (detail) => !window.dispatchEvent(new CustomEvent("sx-computer", { detail: Object.freeze(detail), cancelable: true }));
  const anew = (place) => {
    const to = new URL(place, location.href);
    if (to.origin !== location.origin) return;
    const same = to.pathname + to.search === location.pathname + location.search;
    location.assign(to.href);
    // Only the part after "#" is new: the page has to read it from the start.
    if (same) location.reload();
  };
  const does = {
    front: (front) => void heard({ front: front === true }),
    open: (place) => void (heard({ open: place }) || anew(place)),
    load: anew,
    search: () => {
      if (heard({ search: true })) return;
      [...document.querySelectorAll('[data-sx-feature="shell_lightbox_search"]')].find((button) => button.getClientRects().length > 0)?.click();
    },
  };
  Object.defineProperty(window, "__sxComputerHears", {
    value: (word, value) => {
      if (Object.hasOwn(does, word)) does[word](value);
    },
  });

  // The app has one window. An empty one of the page's own would stay empty (Windows even hands out a dead one), so the
  // page hears "no" at once and signs in on its own page, which the app takes to the browser.
  const open = window.open.bind(window);
  window.open = (url, ...rest) => (!url || String(url) === "about:blank" ? null : open(url, ...rest));
})();
