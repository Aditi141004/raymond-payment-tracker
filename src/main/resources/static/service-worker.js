const CACHE_PREFIX = "raymond-payment-tracker-public-";
const CACHE_NAME = `${CACHE_PREFIX}v2`;
const OFFLINE_URL = "/offline.html";

const PUBLIC_ASSETS = new Map([
  ["/css/app.css", "text/css"],
  ["/js/app.js", ["text/javascript", "application/javascript"]],
  [OFFLINE_URL, "text/html"],
  ["/icons/icon-192.png", "image/png"],
  ["/icons/icon-512.png", "image/png"],
  ["/icons/icon-maskable-512.png", "image/png"],
  ["/icons/apple-touch-icon.png", "image/png"],
  ["/icons/favicon-32.png", "image/png"],
]);

function isExpectedSuccessfulResponse(response, expectedPath, expectedType) {
  if (!response || response.status !== 200 || response.type !== "basic" || response.redirected) {
    return false;
  }

  const responseUrl = new URL(response.url);
  const contentType = (response.headers.get("content-type") || "").split(";")[0].trim().toLowerCase();
  const expectedTypes = Array.isArray(expectedType) ? expectedType : [expectedType];
  return responseUrl.origin === self.location.origin
    && responseUrl.pathname === expectedPath
    && expectedTypes.includes(contentType);
}

self.addEventListener("install", (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE_NAME);
    await Promise.all([...PUBLIC_ASSETS.entries()].map(async ([path, contentType]) => {
      const response = await fetch(path, { cache: "reload" });
      if (!isExpectedSuccessfulResponse(response, path, contentType)) {
        throw new Error(`Public PWA asset could not be cached: ${path}`);
      }
      await cache.put(path, response);
    }));
  })());
});

self.addEventListener("activate", (event) => {
  event.waitUntil((async () => {
    const cacheNames = await caches.keys();
    await Promise.all(cacheNames
      .filter((name) => name.startsWith(CACHE_PREFIX) && name !== CACHE_NAME)
      .map((name) => caches.delete(name)));
    await self.clients.claim();
  })());
});

self.addEventListener("message", (event) => {
  if (event.data?.type === "ACTIVATE_PWA_UPDATE") {
    self.skipWaiting();
  }
});

self.addEventListener("fetch", (event) => {
  const request = event.request;
  if (request.method !== "GET") {
    return;
  }

  const requestUrl = new URL(request.url);
  if (requestUrl.origin !== self.location.origin) {
    return;
  }

  if (request.mode === "navigate") {
    event.respondWith(fetch(request).catch(async () => {
      const cache = await caches.open(CACHE_NAME);
      return (await cache.match(OFFLINE_URL))
        || new Response("Offline information is unavailable.", {
          status: 503,
          headers: { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" },
        });
    }));
    return;
  }

  const expectedType = requestUrl.search === "" ? PUBLIC_ASSETS.get(requestUrl.pathname) : undefined;
  if (!expectedType) {
    return;
  }
    // Prefer current frontend code over cached versions.
  if (
    requestUrl.pathname === "/css/app.css" ||
    requestUrl.pathname === "/js/app.js"
  ) {
    event.respondWith((async () => {
      let response;

      try {
        response = await fetch(request, {
          cache: "no-store"
        });
      } catch {
        const cache = await caches.open(CACHE_NAME);
        return (await cache.match(request)) || Response.error();
      }

      if (isExpectedSuccessfulResponse(
        response,
        requestUrl.pathname,
        expectedType
      )) {
        try {
          const cache = await caches.open(CACHE_NAME);
          await cache.put(request, response.clone());
        } catch (error) {
          console.warn("Unable to update asset cache.", error);
        }
      }

      return response;
    })());

    return;
  }

  event.respondWith((async () => {
    const cache = await caches.open(CACHE_NAME);
    const cachedResponse = await cache.match(request);
    if (cachedResponse) {
      return cachedResponse;
    }

    const response = await fetch(request);
    if (isExpectedSuccessfulResponse(response, requestUrl.pathname, expectedType)) {
      await cache.put(request, response.clone());
    }
    return response;
  })());
});

// Web Push event handling belongs to the future notification phase.
