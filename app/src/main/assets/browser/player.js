(() => {
  const port = window.AdmPlayer21;
  if (!port || !/^https?:$/.test(location.protocol)) return;
  const protectedMedia = new WeakSet();
  let current, lastReport = 0, lastLabel = '';
  function label() {
    if (self !== top) return;
    const parts = Array.from(document.querySelectorAll('h1,h2,[itemprop="name"],.episode-title,.watch-title'))
      .slice(0,25).map(n => n.innerText?.trim().replace(/\s+/g,' ')).filter(t => t && t.length <= 180);
    const episode = /(?:الحلق[ةه]|حلقة|episode|\bep\.?)[\s:#-]*[0-9٠-٩]/i;
    let title = parts.find(t => episode.test(t)) || document.querySelector('meta[property="og:title"]')?.content || document.title || parts[0];
    if (!title) return;
    if (/^(?:الحلق[ةه]|حلقة|episode|ep)\s*\d+$/i.test(title) && parts[0] !== title)
      title = parts[0] + ' · ' + title;
    if (lastLabel === location.href + title) return;
    lastLabel = location.href + title;
    port.postMessage(JSON.stringify({label:title.slice(0,180),page:location.href}));
  }
  function report(v, event) {
    if (!(v instanceof HTMLVideoElement) || !v.isConnected) return;
    if (event === 'encrypted') protectedMedia.add(v);
    if (event === 'timeupdate' && current === v && Date.now()-lastReport < 5000) return;
    if (current && current !== v && !current.paused && current.isConnected && v.paused) return;
    if (v.clientWidth && v.clientWidth < 144 && !v.videoWidth) return;
    const src = v.currentSrc || v.src;
    if (!src && !v.srcObject) return;
    current = v;
    lastReport = Date.now();
    label();
    const locked = !!v.mediaKeys || protectedMedia.has(v);
    port.postMessage(JSON.stringify({
      src: /^(https?:\/\/|blob:)/i.test(src) && src.length <= 4096 ? src : '',
      locked, event, duration: Math.floor(v.duration), time: Math.floor(v.currentTime),
      width:v.videoWidth, height:v.videoHeight
    }));
  }
  port.onmessage = e => {
    const seconds = Number(e.data);
    if (current?.isConnected && Number.isFinite(current.duration) && seconds > 0 && seconds < current.duration)
      current.currentTime = seconds;
  };
  for (const event of ['loadedmetadata','playing','pause','seeked','timeupdate','ended','encrypted'])
    document.addEventListener(event, e => report(e.target, event), true);
  function scan() {
    label();
    for (const video of document.querySelectorAll('video')) if (video.readyState) report(video,'scan');
  }
  // SPA episode switches may only replace the document title or heading.
  let refresh;
  function changed() {
    clearTimeout(refresh);
    refresh = setTimeout(label, 550);
  }
  addEventListener('popstate',changed);
  addEventListener('hashchange',changed);
  addEventListener('DOMContentLoaded',() => {
    if (self !== top) return;
    const observer = new MutationObserver(changed);
    for (const node of document.querySelectorAll('title,h1,h2,.episode-title,.watch-title'))
      observer.observe(node,{childList:true,subtree:true,characterData:true});
  });
  addEventListener('pageshow',scan);
  addEventListener('DOMContentLoaded',scan);
  addEventListener('pagehide',() => { if (current) report(current,'pause'); });
})();
