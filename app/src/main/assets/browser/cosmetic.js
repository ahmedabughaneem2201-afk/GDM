(function(){
  if (!/^https?:$/.test(location.protocol) || !document.head) return;
  const id = 'adm-cosmetic-20';
  if (document.getElementById(id)) return;
  const sheet = document.createElement('style');
  sheet.id = id;
  sheet.textContent = [
    'ins.adsbygoogle','[data-ad-slot]','[data-ad-client^="ca-pub-"]',
    '[id^="div-gpt-ad-"]','[id^="google_ads_iframe_"]','[id^="ad_container_"]',
    '.ad-banner','.ad-slot','.advertisement','.adsbox','.ad-container',
    'iframe[src*="//googleads.g.doubleclick.net/"]','iframe[src*="//pagead2.googlesyndication.com/"]',
    'iframe[title="Advertisement" i]','[aria-label="Advertisement" i]',
    '[aria-label="إعلان"]','.taboola-widget','.OUTBRAIN'
  ].map(selector => CSS.supports('selector(:has(video))') && !selector.startsWith('iframe')
    ? selector + ':not(video,audio):not(:has(video,audio,iframe:not([title="Advertisement" i])))'
    : selector).join(',') + '{display:none!important;visibility:hidden!important;pointer-events:none!important}';
  document.head.appendChild(sheet);
})();
