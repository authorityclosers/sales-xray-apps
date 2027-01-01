(function () {
  if (window.top !== window || window.__sxCallSession || !window.fetch) return;
  window.__sxCallSession = true;
  var serial = 0;
  function transition(method, args) {
    return new Promise(function (resolve) {
      var target = window.SXPhone;
      if (!target) return resolve();
      var id = "session" + ++serial;
      function done() {
        target.removeEventListener("message", receive);
        clearTimeout(timer);
        resolve();
      }
      function receive(event) {
        try { if (JSON.parse(event.data).id === id) done(); } catch (_) {}
      }
      var timer = setTimeout(done, 2500);
      target.addEventListener("message", receive);
      target.postMessage(JSON.stringify({id: id, method: method, args: args}));
    });
  }
  window.addEventListener("sx:pending-logout", function () {
    transition("callLogSignOut", {});
  });
  var request = window.fetch;
  window.fetch = async function (input, init) {
    var result = await request.apply(this, arguments);
    var method = (init && init.method) || (input && input.method) || "GET";
    var url = new URL(input.url || input, location.href);
    if (url.origin !== location.origin) return result;
    if (result.status === 401) await transition("callLogSignOut", {});
    else if (method.toUpperCase() !== "POST") return result;
    else if (url.pathname === "/v1/auth/logout" && result.status === 204)
      await transition("callLogSignOut", {});
    else if (result.ok && (url.pathname === "/v1/context" || url.pathname.startsWith("/v1/auth/")))
      await transition("callLogSession", {});
    return result;
  };
})();
