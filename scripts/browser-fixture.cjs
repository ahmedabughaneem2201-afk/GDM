// Run with Node + Playwright and system Chromium. Routes are fulfilled locally.
const {chromium} = require('playwright');
const assert = require('node:assert/strict');
const path = require('node:path');
(async () => {
 const browser = await chromium.launch({executablePath:process.env.CHROMIUM || '/usr/bin/chromium', headless:true});
 try {
  const source = require('node:fs').readFileSync(path.resolve(__dirname,'../app/src/main/java/browser/BrowserSessionManager.kt'),'utf8');
  const js = name => source.split('const val '+name+' = """')[1].split('"""')[0];
  const route = await browser.newPage();
  await route.route('**/*',r=>r.fulfill({contentType:'text/html',body:'<video preload="none" src="/old.mp4"></video>'}));
  await route.goto('https://series.invalid/watch/1');
  await route.evaluate(()=>{window.changes=[];window.__admMediaBridge={
    onSpaUrlChanged: url=>window.changes.push(url),onMediaPlaybackEvent:()=>{},onLiveMediaResource:()=>{}
  }});
  await route.evaluate(js('LIVE_MEDIA_OBSERVER_JS'));
  await route.evaluate(async()=>{ await (await fetch('/first.mp4')).text(); history.pushState({},'','/watch/2'); await (await fetch('/second.mp4')).text(); });
  const rows=JSON.parse(await route.evaluate(js('DOM_STRUCTURED_MEDIA_SCAN_JS')));
  assert.deepEqual(await route.evaluate(()=>changes),['https://series.invalid/watch/2']);
  assert.equal(rows.some(row=>/first|old/.test(row.url)),false);
  assert.ok(rows.some(row=>row.url.endsWith('/second.mp4')));
  await route.close();
  console.log('SPA scanner kept second resource and excluded old video and timing entries');
  const ctxPlayer = await browser.newContext();
  await ctxPlayer.addInitScript(() => {
    window.events = [];
    window.AdmPlayer21 = {postMessage: data => window.events.push(JSON.parse(data))};
  });
  const tab = await ctxPlayer.newPage();
  await tab.route('**/*', r=>r.fulfill({contentType:'text/html; charset=utf-8',body:
    r.request().url().includes('player.invalid') ? '<video controls></video>' :
    '<title>Watch</title><h1>Black Clover 2nd Season · الحلقة 1</h1><div class="ad-container"><iframe src="https://player.invalid/embed"></iframe></div>'}));
  await tab.addInitScript({path:path.resolve(__dirname,'../app/src/main/assets/browser/player.js')});
  await tab.goto('https://episode.invalid/1');
  await tab.addScriptTag({path:path.resolve(__dirname,'../app/src/main/assets/browser/cosmetic.js')});
  assert.equal(await tab.locator('iframe').isVisible(),true);
  assert.equal(await tab.evaluate(()=>events[0].label),'Black Clover 2nd Season · الحلقة 1');
  const sub = tab.frames().find(f=>f.url().includes('player.invalid'));
  const observed = await sub.evaluate(()=>{
    const v=document.querySelector('video');
    Object.defineProperties(v,{duration:{value:1300},currentTime:{value:1,writable:true},
      currentSrc:{value:'blob:https://player.invalid/a',configurable:true}});
    v.dispatchEvent(new Event('playing'));
    AdmPlayer21.onmessage({data:'42'});
    Object.defineProperty(v,'currentSrc',{value:'https://cdn.invalid/source?id=7'});
    v.dispatchEvent(new Event('seeked'));
    v.dispatchEvent(new Event('encrypted'));
    return events;
  });
  assert.match(observed[0].src,/^blob:/);
  assert.equal(observed[1].time,42);
  assert.equal(observed[1].src,'https://cdn.invalid/source?id=7');
  assert.equal(observed[2].locked,true);
  console.log('cross-origin frame, Arabic parent title, synthetic blob, extensionless, seek and encryption events OK');
  // A real, locally generated VP8 file, played in a second cross-origin frame.
  const video = require('node:child_process').execFileSync('ffmpeg',
    ['-loglevel','error','-f','lavfi','-i','testsrc2=size=320x180:rate=8','-t','4','-c:v','libvpx','-f','webm','pipe:1']);
  await tab.route('https://media.invalid/**', r=>r.fulfill({contentType:'video/webm',body:video}));
  await tab.evaluate(()=>document.querySelector('iframe').src='https://player.invalid/real');
  await tab.waitForSelector('iframe');
  await tab.frameLocator('iframe').locator('video').waitFor();
  const live = tab.frames().find(f=>f.url().endsWith('/real'));
  if (!live) throw Error('missing real player');
  await live.evaluate(async()=>{
    const v=document.querySelector('video');
    v.src='https://media.invalid/play?id=8';
    v.muted=true;
    await v.play();
  });
  await live.waitForFunction(()=>events.some(e=>e.event==='playing' && e.width===320 && e.height===180 && e.src.endsWith('play?id=8')),null,{timeout:5000});
  console.log('Real VP8 playback captured from cross-origin extensionless URL');
  await ctxPlayer.close();
  for (const desktop of [false,true]) {
   const ctx = await browser.newContext({viewport:{width:390,height:844},isMobile:true,deviceScaleFactor:2});
   const page = await ctx.newPage();
   if (desktop) await page.addInitScript({path:path.resolve(__dirname,'../app/src/main/assets/browser/desktop.js')});
   await page.route('**/*', r=>r.fulfill({contentType:'text/html',body:
    '<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><style>@media(min-width:1000px){body{color:red}}</style><main>Article</main>'}));
   await page.goto('https://fixture.invalid/');
   const width = await page.evaluate(()=>innerWidth);
   assert.equal(width, desktop?1280:390);
   assert.equal(await page.evaluate(()=>matchMedia('(min-width:1000px)').matches),desktop);
   await page.evaluate(()=>document.querySelector('meta').content='width=device-width');
   await page.waitForFunction(expected=>innerWidth===expected,width,{timeout:3000});
   console.log('viewport and responsive breakpoint OK',width);
   await page.evaluate(() => {
     document.body.insertAdjacentHTML('beforeend','<div class="ad-slot">Ad</div><button>Play</button><video controls></video>');
   });
   await page.addScriptTag({path:path.resolve(__dirname,'../app/src/main/assets/browser/cosmetic.js')});
   await page.evaluate(()=>document.body.insertAdjacentHTML('beforeend','<ins class="adsbygoogle">Ad</ins>'));
   assert.equal(await page.locator('.ad-slot').isVisible(),false);
   assert.equal(await page.locator('ins').isVisible(),false);
   assert.equal(await page.locator('video').isVisible(),true);
   assert.equal(await page.locator('button').isVisible(),true);
   assert.equal(await page.locator('main').isVisible(),true);
   await page.evaluate(()=>document.getElementById('adm-cosmetic-20').remove());
   assert.equal(await page.locator('ins').isVisible(),true);
   console.log('static and late slots hidden, controls retained, disable restored');
   await ctx.close();
  }
 } finally { await browser.close(); }
})().catch(e=>{ console.error(e);process.exitCode=1; });
