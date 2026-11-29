// Make the page believe it is always visible, so video sites don't pause when Palisade goes to the background.
(() => {
  const page = window.wrappedJSObject;
  const proto = page.Document.prototype;
  const define = (name, value) => {
    try {
      Object.defineProperty(proto, name, {
        get: exportFunction(() => value, window),
        configurable: true,
      });
    } catch (e) {}
  };
  define("hidden", false);
  define("webkitHidden", false);
  define("visibilityState", "visible");
  define("webkitVisibilityState", "visible");
  try {
    proto.hasFocus = exportFunction(() => true, window);
  } catch (e) {}
  // Swallow visibility-change events before the page's own listeners see them.
  for (const type of ["visibilitychange", "webkitvisibilitychange"]) {
    window.addEventListener(type, (e) => e.stopImmediatePropagation(), true);
    document.addEventListener(type, (e) => e.stopImmediatePropagation(), true);
  }
})();
