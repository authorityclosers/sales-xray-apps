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
    delete pending[message.id];
    if (message.ok) waiter.resolve(message.result);
    else waiter.reject(new Error(message.error || "phone_error"));
  };
  function call(method, args) {
    return new Promise(function (resolve, reject) {
      var id = "m" + ++counter;
      pending[id] = { resolve: resolve, reject: reject };
      window.SXPhone.postMessage(
        JSON.stringify({ id: id, method: method, args: args || {} }),
      );
    });
  }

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
  function dropAlertsWhenSignedOut() {
    if (signInPaths.test(location.pathname)) call("pushReset").catch(function () {});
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
