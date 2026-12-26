// Runs in the frames of the window, and does something only in a payment's own frame. A payment opens the bank's page in a
// second window without saying what it is; here that window gets a name the app knows (core/src/links.rs).
// A Mac drops the name but says who asks (src/mac.rs); it needs an address that isn't empty.
(() => {
  if (window.top === window || !__PAYS__.includes(location.origin)) return;
  const open = window.open.bind(window);
  window.open = (url, ...rest) => open(!url || String(url) === "about:blank" ? "about:blank#payment" : url, ...rest);
})();
