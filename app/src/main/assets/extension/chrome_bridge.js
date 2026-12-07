(function () {
  "use strict";

  const BRIDGE_ORIGIN = "https://app-engine.local";
  let nextCallId = 1;
  const pendingCalls = new Map();
  const runtimeMessageListeners = [];
  const storageChangedListeners = [];
  const tabUpdatedListeners = [];
  const alarmListeners = [];
  const startupListeners = [];
  const installedListeners = [];
  const connectListeners = [];

  window.importScripts = function () {
    // Loaded via <script> tags in engine.html in exact order before background.js
  };

  function createCallId() {
    return "c_" + nextCallId++;
  }

  function registerPending(timeoutMs = 20000) {
    const callId = createCallId();
    let resolveFn, rejectFn;
    const promise = new Promise((resolve, reject) => {
      resolveFn = resolve;
      rejectFn = reject;
    });
    const timer = setTimeout(() => {
      if (pendingCalls.has(callId)) {
        pendingCalls.delete(callId);
        rejectFn(new Error("Bridge timeout for " + callId));
      }
    }, timeoutMs);
    pendingCalls.set(callId, { resolve: resolveFn, reject: rejectFn, timer });
    return { callId, promise };
  }

  window.__resolveBridgeCall = function (callId, ok, payloadJson) {
    const entry = pendingCalls.get(callId);
    if (!entry) return;
    pendingCalls.delete(callId);
    clearTimeout(entry.timer);
    try {
      const parsed = payloadJson ? JSON.parse(payloadJson) : null;
      if (ok) {
        entry.resolve(parsed);
      } else {
        const errMsg = (parsed && parsed.error) || String(payloadJson || "Bridge error");
        entry.reject(new Error(errMsg));
      }
    } catch (e) {
      if (ok) {
        entry.resolve(payloadJson);
      } else {
        entry.reject(e);
      }
    }
  };

  window.__onTabUpdated = function (tabId, changeInfoJson, tabJson) {
    let changeInfo = {};
    let tab = {};
    try {
      changeInfo = JSON.parse(changeInfoJson || "{}");
    } catch {}
    try {
      tab = JSON.parse(tabJson || "{}");
    } catch {}
    for (const fn of tabUpdatedListeners) {
      try {
        fn(tabId, changeInfo, tab);
      } catch (e) {
        console.error("[Bridge] tabUpdated listener error:", e);
      }
    }
  };

  window.__onStorageChanged = function (changesJson, areaName) {
    let changes = {};
    try {
      changes = JSON.parse(changesJson || "{}");
    } catch {}
    for (const fn of storageChangedListeners) {
      try {
        fn(changes, areaName || "local");
      } catch {}
    }
  };

  window.__triggerRuntimeMessage = function (messageJson, callbackId) {
    let msg = null;
    try {
      msg = JSON.parse(messageJson);
    } catch {
      msg = messageJson;
    }
    let responded = false;
    const sendResponse = function (resp) {
      if (responded) return;
      responded = true;
      if (callbackId && typeof AndroidEngineBridge !== "undefined") {
        try {
          AndroidEngineBridge.onRuntimeMessageResponse(callbackId, JSON.stringify(resp === undefined ? null : resp));
        } catch {}
      }
    };

    let anyAsync = false;
    for (const listener of runtimeMessageListeners) {
      try {
        const ret = listener(msg, { id: "meta-ai-auto-task" }, sendResponse);
        if (ret === true) {
          anyAsync = true;
        }
      } catch (e) {
        sendResponse({ ok: false, error: String(e && e.message ? e.message : e) });
      }
    }
    if (!anyAsync && !responded) {
      sendResponse({ ok: false, error: "No async listener handled message" });
    }
  };

  function withOptionalCallback(promise, cb) {
    if (typeof cb === "function") {
      promise.then(
        (res) => cb(res),
        () => cb(undefined)
      );
      return;
    }
    return promise;
  }

  // Override fetch for external HTTP calls (e.g. tempmail.plus) so CORS never blocks and proxy works
  const nativeFetch = window.fetch.bind(window);
  window.fetch = function (input, init) {
    const url = typeof input === "string" ? input : (input && input.url) || "";
    if (!url || url.startsWith(BRIDGE_ORIGIN) || url.startsWith("data:") || url.startsWith("blob:")) {
      return nativeFetch(input, init);
    }

    const opts = init || {};
    const method = (opts.method || "GET").toUpperCase();
    const headers = {};
    if (opts.headers) {
      if (typeof opts.headers.forEach === "function") {
        opts.headers.forEach((v, k) => {
          headers[k] = v;
        });
      } else {
        Object.assign(headers, opts.headers);
      }
    }
    const body = typeof opts.body === "string" ? opts.body : "";
    const signal = opts.signal || null;

    if (signal && signal.aborted) {
      return Promise.reject(new Error("Aborted"));
    }

    const { callId, promise } = registerPending(25000);
    let abortHandler = null;
    if (signal && typeof signal.addEventListener === "function") {
      abortHandler = () => {
        if (pendingCalls.has(callId)) {
          const entry = pendingCalls.get(callId);
          pendingCalls.delete(callId);
          clearTimeout(entry.timer);
          entry.reject(new Error("Aborted"));
        }
      };
      signal.addEventListener("abort", abortHandler, { once: true });
    }

    try {
      AndroidEngineBridge.httpFetch(callId, url, method, JSON.stringify(headers), body);
    } catch (e) {
      window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
    }

    return promise.then((resp) => {
      if (signal && abortHandler && typeof signal.removeEventListener === "function") {
        signal.removeEventListener("abort", abortHandler);
      }
      const status = Number(resp && resp.status) || 200;
      const statusText = (resp && resp.statusText) || "";
      const respHeaders = (resp && resp.headers) || {};
      const bodyText = (resp && resp.bodyText) || "";
      return {
        ok: status >= 200 && status < 300,
        status,
        statusText,
        url,
        headers: {
          get: function (name) {
            if (!name) return null;
            const lower = String(name).toLowerCase();
            for (const k of Object.keys(respHeaders)) {
              if (k.toLowerCase() === lower) return respHeaders[k];
            }
            return null;
          },
        },
        text: function () {
          return Promise.resolve(bodyText);
        },
        json: function () {
          try {
            return Promise.resolve(JSON.parse(bodyText));
          } catch (e) {
            return Promise.reject(e);
          }
        },
      };
    });
  };

  window.chrome = {
    runtime: {
      lastError: null,
      getURL: function (path) {
        const clean = String(path || "").replace(/^\/+/, "");
        return BRIDGE_ORIGIN + "/" + clean;
      },
      getPlatformInfo: function (cb) {
        const info = { os: "android", arch: "arm", nacl_arch: "arm" };
        if (typeof cb === "function") {
          setTimeout(() => cb(info), 0);
          return;
        }
        return Promise.resolve(info);
      },
      sendMessage: function (message, cb) {
        try {
          if (typeof AndroidEngineBridge !== "undefined") {
            AndroidEngineBridge.onRuntimeEvent(JSON.stringify(message || {}));
          }
        } catch {}
        const p = Promise.resolve({ ok: true });
        return withOptionalCallback(p, cb);
      },
      onMessage: {
        addListener: function (fn) {
          if (typeof fn === "function") runtimeMessageListeners.push(fn);
        },
        removeListener: function (fn) {
          const i = runtimeMessageListeners.indexOf(fn);
          if (i >= 0) runtimeMessageListeners.splice(i, 1);
        },
      },
      onStartup: {
        addListener: function (fn) {
          if (typeof fn === "function") startupListeners.push(fn);
        },
      },
      onInstalled: {
        addListener: function (fn) {
          if (typeof fn === "function") installedListeners.push(fn);
        },
      },
      onConnect: {
        addListener: function (fn) {
          if (typeof fn === "function") connectListeners.push(fn);
        },
      },
    },

    storage: {
      local: {
        get: function (keys, cb) {
          const normalized =
            keys === undefined || keys === null
              ? null
              : Array.isArray(keys)
              ? keys
              : typeof keys === "string"
              ? [keys]
              : Object.keys(keys);
          const p = new Promise((resolve) => {
            try {
              const raw = AndroidEngineBridge.storageGet(
                normalized === null ? "" : JSON.stringify(normalized)
              );
              const obj = JSON.parse(raw || "{}");
              if (keys && typeof keys === "object" && !Array.isArray(keys)) {
                for (const k of Object.keys(keys)) {
                  if (obj[k] === undefined) obj[k] = keys[k];
                }
              }
              resolve(obj);
            } catch {
              resolve({});
            }
          });
          return withOptionalCallback(p, cb);
        },
        set: function (items, cb) {
          const p = new Promise((resolve) => {
            try {
              AndroidEngineBridge.storageSet(JSON.stringify(items || {}));
            } catch {}
            resolve();
          });
          return withOptionalCallback(p, cb);
        },
        remove: function (keys, cb) {
          const arr = Array.isArray(keys) ? keys : [keys];
          const p = new Promise((resolve) => {
            try {
              AndroidEngineBridge.storageRemove(JSON.stringify(arr));
            } catch {}
            resolve();
          });
          return withOptionalCallback(p, cb);
        },
      },
      onChanged: {
        addListener: function (fn) {
          if (typeof fn === "function") storageChangedListeners.push(fn);
        },
      },
    },

    tabs: {
      get: function (tabId, cb) {
        const p = new Promise((resolve, reject) => {
          try {
            const raw = AndroidEngineBridge.tabsGet(Number(tabId) || 0);
            const tab = JSON.parse(raw || "null");
            if (!tab) reject(new Error("Tab not found: " + tabId));
            else resolve(tab);
          } catch (e) {
            reject(e);
          }
        });
        return withOptionalCallback(p, cb);
      },
      query: function (queryInfo, cb) {
        const p = new Promise((resolve) => {
          try {
            const raw = AndroidEngineBridge.tabsQuery(JSON.stringify(queryInfo || {}));
            resolve(JSON.parse(raw || "[]"));
          } catch {
            resolve([]);
          }
        });
        return withOptionalCallback(p, cb);
      },
      update: function (tabId, updateProperties, cb) {
        const { callId, promise } = registerPending(8000);
        try {
          AndroidEngineBridge.tabsUpdate(
            callId,
            Number(tabId) || 0,
            JSON.stringify(updateProperties || {})
          );
        } catch (e) {
          window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
        }
        return withOptionalCallback(promise, cb);
      },
      create: function (createProperties, cb) {
        const { callId, promise } = registerPending(8000);
        try {
          AndroidEngineBridge.tabsCreate(callId, JSON.stringify(createProperties || {}));
        } catch (e) {
          window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
        }
        return withOptionalCallback(promise, cb);
      },
      remove: function (tabIds, cb) {
        const id = Array.isArray(tabIds) ? tabIds[0] : tabIds;
        const p = new Promise((resolve) => {
          try {
            AndroidEngineBridge.tabsRemove(Number(id) || 0);
          } catch {}
          resolve();
        });
        return withOptionalCallback(p, cb);
      },
      reload: function (tabId, cb) {
        const { callId, promise } = registerPending(8000);
        try {
          AndroidEngineBridge.tabsReload(callId, Number(tabId) || 0);
        } catch (e) {
          window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
        }
        return withOptionalCallback(promise, cb);
      },
      sendMessage: function (tabId, message, cb) {
        const p = Promise.resolve({ ok: true });
        return withOptionalCallback(p, cb);
      },
      onUpdated: {
        addListener: function (fn) {
          if (typeof fn === "function") tabUpdatedListeners.push(fn);
        },
        removeListener: function (fn) {
          const i = tabUpdatedListeners.indexOf(fn);
          if (i >= 0) tabUpdatedListeners.splice(i, 1);
        },
      },
    },

    scripting: {
      executeScript: function (injection) {
        if (!injection || !injection.target) {
          return Promise.resolve([]);
        }
        // overlay.js is replaced by native Jetpack Compose UI
        if (Array.isArray(injection.files) && injection.files.length > 0) {
          return Promise.resolve([]);
        }
        if (typeof injection.func !== "function") {
          return Promise.resolve([]);
        }

        const target = injection.target || {};
        const tabId = Number(target.tabId) || 0;
        const allFrames = Boolean(target.allFrames);
        const frameIds = Array.isArray(target.frameIds) ? target.frameIds : [];
        const funcStr = injection.func.toString();
        let argsJson = "[]";
        try {
          argsJson = JSON.stringify(Array.isArray(injection.args) ? injection.args : []);
        } catch {}

        const { callId, promise } = registerPending(10000);
        try {
          AndroidEngineBridge.executeScript(
            callId,
            tabId,
            allFrames,
            JSON.stringify(frameIds),
            funcStr,
            argsJson
          );
        } catch (e) {
          window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
        }
        return promise;
      },
    },

    cookies: {
      getAll: function (details) {
        const { callId, promise } = registerPending(6000);
        try {
          AndroidEngineBridge.cookiesGetAll(callId, JSON.stringify(details || {}));
        } catch (e) {
          window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
        }
        return promise;
      },
      remove: function (details) {
        const { callId, promise } = registerPending(6000);
        try {
          AndroidEngineBridge.cookiesRemove(callId, JSON.stringify(details || {}));
        } catch (e) {
          window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
        }
        return promise;
      },
    },

    browsingData: {
      removeOrigins: function (options, dataToRemove) {
        const { callId, promise } = registerPending(8000);
        try {
          AndroidEngineBridge.clearBrowsingData(
            callId,
            JSON.stringify(options || {}),
            JSON.stringify(dataToRemove || {})
          );
        } catch (e) {
          window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
        }
        return promise;
      },
      remove: function (options, dataToRemove) {
        const { callId, promise } = registerPending(8000);
        try {
          AndroidEngineBridge.clearBrowsingData(
            callId,
            JSON.stringify(options || {}),
            JSON.stringify(dataToRemove || {})
          );
        } catch (e) {
          window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
        }
        return promise;
      },
    },

    downloads: {
      download: function (options) {
        const { callId, promise } = registerPending(10000);
        try {
          AndroidEngineBridge.downloadFile(callId, JSON.stringify(options || {}));
        } catch (e) {
          window.__resolveBridgeCall(callId, false, JSON.stringify({ error: String(e) }));
        }
        return promise;
      },
    },

    declarativeNetRequest: {
      updateSessionRules: function (options) {
        try {
          AndroidEngineBridge.updateDnrRules(JSON.stringify(options || {}));
        } catch {}
        return Promise.resolve();
      },
    },

    alarms: {
      create: function (name, info) {},
      clear: function (name) {
        return Promise.resolve(true);
      },
      onAlarm: {
        addListener: function (fn) {
          if (typeof fn === "function") alarmListeners.push(fn);
        },
      },
    },
  };
})();
