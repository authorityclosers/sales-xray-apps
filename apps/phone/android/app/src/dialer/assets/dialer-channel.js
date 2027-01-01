// One channel per top-level document, even for a reload at the same URL.
(() => {
  if (window !== window.top || window.SXPhone) return;
  const page = crypto.randomUUID();
  const phone = new EventTarget();
  Object.defineProperty(phone, "page", { value: page });
  let port;
  const pending = [];
  phone.postMessage = data => {
    const request = page + ":" + data;
    if (port) port.postMessage(request);
    else pending.push(request);
  };
  window.addEventListener("message", event => {
    if (event.source !== null || event.data !== "sx-phone-port" || event.ports.length !== 1) return;
    port = event.ports[0];
    for (const request of pending.splice(0)) port.postMessage(request);
  });
  Object.defineProperty(window, "SXPhone", { value: phone });
})();
