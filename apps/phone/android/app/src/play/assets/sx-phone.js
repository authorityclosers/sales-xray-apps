(function initPhone() {
  if (window.__sxPhone || typeof window.SXPhone === "undefined") return;
  // A WebView navigation can inject before the new document has its DOM roots.
  // Defer all setup, including the bridge callback, so repeated injections stay safe.
  if (!document.head || !document.body) {
    document.addEventListener("DOMContentLoaded", initPhone, { once: true });
    return;
  }

  var pending = {};
  var counter = 0;
  window.SXPhone.onmessage = function (event) {
    var message;
    try {
      message = JSON.parse(event.data);
    } catch (error) {
      return;
    }
    var waiter = pending[message.id];
    if (!waiter) return;
    clearTimeout(waiter.timer);
    delete pending[message.id];
    if (message.ok) waiter.resolve(message.result);
    else waiter.reject(new Error(message.error || "phone_error"));
  };
  function call(method, args) {
    return new Promise(function (resolve, reject) {
      var id = "m" + ++counter;
      var timer = setTimeout(function () {
        if (!pending[id]) return;
        delete pending[id];
        reject(new Error("phone_timeout"));
      }, method === "chooseSim" || method === "callLogSetup" ? 120000 : 30000);
      pending[id] = { resolve: resolve, reject: reject, timer: timer };
      window.SXPhone.postMessage(
        JSON.stringify({ id: id, method: method, args: args || {} }),
      );
    });
  }

  window.SXPhone.callLogSetup = function (args) { return call("callLogSetup", args); };
  window.SXPhone.callLogSignOut = function (args) { return call("callLogSignOut", args || {}); };
  window.SXPhone.callLogHealth = function () { return call("callLogHealth"); };
  window.SXPhone.chooseSim = function (id) { return call("chooseSim", { id: id }); };
  window.SXPhone.checkCallsNow = function () { return call("checkCallsNow"); };

  // The account menu waits for this exact success before discarding the page.
  // Session boundaries retain approval and confirmed receipts.
  var fetchPage = window.fetch;
  if (fetchPage && !window.__sxCallSession) window.fetch = async function (input, init) {
    var response = await fetchPage.apply(this, arguments);
    var method = (init && init.method) || (input && input.method) || "GET";
    if (response.status === 401 || (response.status === 204 && method.toUpperCase() === "POST")) {
      var url = new URL(input.url || input, location.href);
      if (url.origin === location.origin && (response.status === 401 || url.pathname === "/v1/auth/logout")) {
        await Promise.race([
          call("callLogSignOut", {}).catch(function () {}),
          new Promise(function (done) { setTimeout(done, 1500); }),
        ]);
      }
    }
    return response;
  };

  // These temporary conditions share the v1 "on" state. Keep their explanation
  // visible on the page even on phones that cannot show notifications.
  var notice;
  var dismissed;
  function explain(detail) {
    if (!detail || !detail.reason) return;
    var show = ["offline", "server", "battery", "error", "restarted", "updated", "choose_sim", "signed_out"].includes(detail.reason);
    if (dismissed !== detail.reason) dismissed = null;
    if (notice) notice.remove();
    if (!show || dismissed || !detail.message) return;
    notice = document.createElement("div");
    notice.setAttribute("role", "status");
    notice.style.cssText = "position:fixed;z-index:2147482999;left:12px;right:12px;bottom:calc(12px + env(safe-area-inset-bottom));max-height:45vh;overflow:auto;padding:12px 16px;border-radius:16px;background:var(--lx-surface,Canvas);color:var(--lx-ink,CanvasText);font:1rem/1.45 var(--lx-font-ui,system-ui);box-shadow:0 4px 24px #0003";
    notice.textContent = detail.message;
    var close = document.createElement("button");
    close.type = "button";
    close.textContent = "Dismiss";
    close.style.cssText = "display:block;min-height:44px;font:inherit;color:inherit;text-decoration:underline";
    close.onclick = function () { dismissed = detail.reason; notice.remove(); };
    notice.appendChild(close);
    document.body.appendChild(notice);
  }
  window.addEventListener("sx:call-log-health", function () {
    call("callLogStatus").then(function (status) {
      explain({ reason: status.state, message: status.message });
    }).catch(function () {});
  });
  function catchUp() {
    if (!signInPaths.test(location.pathname)) call("checkCallsNow").catch(function () {});
  }
  window.addEventListener("online", catchUp);
  call("callLogStatus").then(function (status) {
    if (!status.on) return;
    explain({ reason: status.state, message: status.message });
    if (["signed_out", "other_company", "offline", "no_access"].includes(status.state)) catchUp();
  }).catch(function () {});

  // The status and navigation bars take the colours at the very top and bottom
  // of the page, whatever the site's own light or dark setting. A 1-pixel canvas
  // turns any CSS colour (oklch included) into #rrggbb; see sxPhone "bars".
  var probe = document.createElement("canvas").getContext("2d", {
    willReadFrequently: true,
  });
  function opaqueHex(color) {
    if (!probe || !color) return "";
    probe.clearRect(0, 0, 1, 1);
    probe.fillStyle = "rgba(0,0,0,0)";
    probe.fillStyle = color;
    probe.fillRect(0, 0, 1, 1);
    var pixel = probe.getImageData(0, 0, 1, 1).data;
    if (pixel[3] < 250) return "";
    return (
      "#" +
      [pixel[0], pixel[1], pixel[2]]
        .map(function (n) {
          return (n < 16 ? "0" : "") + n.toString(16);
        })
        .join("")
    );
  }
  function colourAt(y) {
    var node = document.elementFromPoint(Math.floor(window.innerWidth / 2), y);
    for (; node; node = node.parentElement) {
      var hex = opaqueHex(getComputedStyle(node).backgroundColor);
      if (hex) return hex;
    }
    return "";
  }
  var painted = "";
  function paintBars() {
    var status = colourAt(1);
    if (!status) return;
    var nav = colourAt(window.innerHeight - 2) || status;
    if (status + nav === painted) return;
    painted = status + nav;
    call("bars", { status: status, nav: nav }).catch(function () {
      painted = "";
    });
  }
  var paintTimer;
  function schedulePaint() {
    clearTimeout(paintTimer);
    paintTimer = setTimeout(paintBars, 120);
  }
  new MutationObserver(schedulePaint).observe(document.documentElement, {
    attributes: true,
  });
  if (document.body)
    new MutationObserver(schedulePaint).observe(document.body, {
      attributes: true,
    });
  ["pushState", "replaceState"].forEach(function (name) {
    var original = history[name];
    history[name] = function () {
      var result = original.apply(this, arguments);
      schedulePaint();
      dropAlertsWhenSignedOut();
      return result;
    };
  });
  window.addEventListener("popstate", schedulePaint);
  if (window.matchMedia)
    window
      .matchMedia("(prefers-color-scheme: dark)")
      .addEventListener("change", schedulePaint);
  setInterval(paintBars, 3000);

  // A signed-out phone drops its lead-alert address, so no alert reaches it.
  var signInPaths = /^\/(login|register|auth)(\/|$)/;
  var signingIn = false;
  function dropAlertsWhenSignedOut() {
    var wasSigningIn = signingIn;
    signingIn = signInPaths.test(location.pathname);
    if (signingIn) call("pushReset").catch(function () {});
    else if (wasSigningIn) catchUp();
  }

  window.__sxPhone = {
    onNative: function (event) {
      // The page listens too: "resume" refreshes the Leads desk, "alert" as well.
      try {
        window.dispatchEvent(
          new CustomEvent("sx-phone", { detail: { event: event } }),
        );
      } catch (error) {}
      // Back in the app, or light/dark mode changed: measure and paint again.
      painted = "";
      schedulePaint();
    },
  };

  schedulePaint();
  dropAlertsWhenSignedOut();

})();
