// 주차장 카메라 영상 (door.html / doorSet.html 공용)
// 아래 주소 한 줄만 본인 주소로 바꾸면 두 화면에 모두 적용됩니다.
// 카메라 비밀번호는 여기에 넣지 마세요. (camera-server/go2rtc.yaml 에만 보관)
const CAMERA_URL = "https://backhome-nas.tail49991c.ts.net:8443";
const CAMERA_STREAM = "garage";

(function () {
  const base = CAMERA_URL.trim().replace(/\/+$/, "");
  const viewUrl = base + "/stream.html?src=" + encodeURIComponent(CAMERA_STREAM) + "&mode=webrtc,mse,hls";
  const STORE_KEY = "door_camera_on";

  const style = document.createElement("style");
  style.textContent = `
    .cam-card { padding: 10px 12px; }
    .cam-head { display: flex; align-items: center; gap: 8px; }
    .cam-title { font-size: 0.875rem; font-weight: 700; margin-right: auto; }
    .cam-btn { min-height: 34px; padding: 6px 12px; border-radius: 999px; border: 1px solid #9ca3af;
      background: #d1d5db; color: #111827; font: inherit; font-size: 0.8125rem; font-weight: 700;
      line-height: 1.3; cursor: pointer; text-decoration: none; white-space: nowrap; }
    body.night-mode .cam-btn { background: #1e293b; color: #e5e7eb; border-color: #4b5563; }
    .cam-view { position: relative; margin-top: 8px; aspect-ratio: 16 / 9; border-radius: 10px;
      overflow: hidden; background: #000; }
    .cam-view iframe { position: absolute; inset: 0; width: 100%; height: 100%; border: 0; }
    .cam-msg { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center;
      padding: 14px; text-align: center; font-size: 0.8125rem; line-height: 1.5; color: #e5e7eb; white-space: pre-line; }
    .cam-view[hidden], .cam-msg[hidden], .cam-btn[hidden] { display: none; }`;
  document.head.appendChild(style);

  const card = document.createElement("div");
  card.className = "card cam-card";
  card.innerHTML = `
    <div class="cam-head">
      <span class="cam-title">📷 주차장 영상</span>
      <a class="cam-btn" id="cam-open" target="_blank" rel="noopener">크게 보기</a>
      <button class="cam-btn" id="cam-retry" type="button">새로고침</button>
      <button class="cam-btn" id="cam-toggle" type="button"></button>
    </div>
    <div class="cam-view" id="cam-view"><div class="cam-msg" id="cam-msg" role="status"></div></div>`;
  document.querySelector(".container > .divider").after(card);

  const view = card.querySelector("#cam-view");
  const msg = card.querySelector("#cam-msg");
  const openBtn = card.querySelector("#cam-open");
  const retryBtn = card.querySelector("#cam-retry");
  const toggleBtn = card.querySelector("#cam-toggle");

  let on = true;
  try { on = localStorage.getItem(STORE_KEY) !== "0"; } catch (e) {}
  let frame = null;
  let seq = 0;

  function say(text) { msg.textContent = text; msg.hidden = !text; }

  function stop() {
    seq++;
    if (frame) { frame.remove(); frame = null; }
  }

  async function start() {
    stop();
    if (!on || document.hidden) return;
    if (!base) { say("영상 주소가 아직 설정되지 않았습니다.\ncamera.js 의 CAMERA_URL 을 입력하세요."); return; }
    if (location.protocol === "https:" && base.startsWith("http:")) {
      say("이 웹이 https 이므로 영상 주소도 https 여야 합니다."); return;
    }
    const my = seq;
    say("영상 서버 연결 중...");
    const ctl = new AbortController();
    const timer = setTimeout(() => ctl.abort(), 20000);
    try {
      // 서버에 닿는지만 확인합니다.
      await fetch(base + "/stream.html", { mode: "no-cors", cache: "no-store", signal: ctl.signal });
    } catch (e) {
      if (my === seq) say("영상 서버에 연결할 수 없습니다.\n폰의 Tailscale 이 켜져 있는지 확인 후 새로고침을 누르세요.");
      return;
    } finally { clearTimeout(timer); }
    if (my !== seq) return;

    frame = document.createElement("iframe");
    frame.title = "주차장 실시간 영상";
    frame.allow = "autoplay; fullscreen; picture-in-picture; local-network-access; local-network";
    frame.addEventListener("load", () => { if (my === seq) say(""); });
    frame.src = viewUrl;
    view.prepend(frame);
  }

  function render() {
    toggleBtn.textContent = on ? "끄기" : "켜기";
    view.hidden = !on;
    retryBtn.hidden = !on || !base;
    openBtn.hidden = !on || !base;
    if (base) openBtn.href = viewUrl;
  }

  toggleBtn.addEventListener("click", () => {
    on = !on;
    try { localStorage.setItem(STORE_KEY, on ? "1" : "0"); } catch (e) {}
    render();
    start();
  });
  retryBtn.addEventListener("click", start);
  // 화면을 벗어나면 영상을 끊어 데이터와 배터리를 아끼고, 돌아오면 다시 연결합니다.
  document.addEventListener("visibilitychange", () => { document.hidden ? stop() : start(); });

  render();
  start();
})();
