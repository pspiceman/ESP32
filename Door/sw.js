const CACHE_PREFIX = "door-control-pwa-";
const CACHE_NAME = CACHE_PREFIX + "v3";
const APP_SHELL = [
  "./door.html",
  "./doorSet.html",
  "./camera.js",
  "./manifest.webmanifest",
  "./apple-touch-icon.png",
  "./door-icon-192.png",
  "./door-icon-512.png",
  "./doorControl.png"
];
const SHELL_URLS = APP_SHELL.map((p) => new URL(p, self.location.href).href);

self.addEventListener("install", (event) => {
  event.waitUntil(caches.open(CACHE_NAME).then((cache) => cache.addAll(APP_SHELL)));
  self.skipWaiting();
});

self.addEventListener("activate", (event) => {
  // 이 앱의 옛 캐시만 지웁니다. (같은 주소의 다른 웹앱 캐시는 건드리지 않음)
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(
        keys.filter((k) => k.startsWith(CACHE_PREFIX) && k !== CACHE_NAME).map((k) => caches.delete(k))
      ))
      .then(() => self.clients.claim())
  );
});

self.addEventListener("fetch", (event) => {
  if (event.request.method !== "GET") return;
  const url = new URL(event.request.url);
  const key = url.origin + url.pathname;
  if (!SHELL_URLS.includes(key)) return; // 영상 등 나머지는 관여하지 않음

  // 항상 최신 파일을 먼저 받고, 인터넷이 안 될 때만 저장본을 씁니다.
  event.respondWith(
    fetch(event.request)
      .then((response) => {
        if (response.ok) {
          const copy = response.clone();
          event.waitUntil(caches.open(CACHE_NAME).then((cache) => cache.put(key, copy)));
        }
        return response;
      })
      .catch(() => caches.match(key).then((hit) => hit || Response.error()))
  );
});
