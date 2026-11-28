(function initT3AndroidBridge() {
  if (typeof window === "undefined") return;

  function syncViewportHeight() {
    var height = window.visualViewport ? window.visualViewport.height : window.innerHeight;
    if (height > 0 && document.documentElement) {
      document.documentElement.style.setProperty("--t3-android-vvh", height + "px");
    }
  }

  syncViewportHeight();
  window.addEventListener("resize", syncViewportHeight);
  if (window.visualViewport) {
    window.visualViewport.addEventListener("resize", syncViewportHeight);
  }

  // Fallback clipboard helper when Chromium WebView denies navigator.clipboard.writeText.
  if (navigator.clipboard && typeof navigator.clipboard.writeText === "function") {
    var origWrite = navigator.clipboard.writeText.bind(navigator.clipboard);
    navigator.clipboard.writeText = function (text) {
      return origWrite(text).catch(function (err) {
        if (window.t3AndroidBridge && typeof window.t3AndroidBridge.copyText === "function") {
          window.t3AndroidBridge.copyText(String(text));
          return undefined;
        }
        throw err;
      });
    };
  }
})();
