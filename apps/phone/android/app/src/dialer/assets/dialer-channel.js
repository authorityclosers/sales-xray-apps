// One channel per top-level document, even for a reload at the same URL.
(() => {
  if (window !== window.top || !window.SXRequest || window.SXPhone) return;
  const page = crypto.randomUUID();
  const phone = new EventTarget();
  Object.defineProperty(phone, "page", { value: page });
  phone.postMessage = data => window.SXRequest.postMessage(page + ":" + data);
  Object.defineProperty(window, "SXPhone", { value: phone });
})();
