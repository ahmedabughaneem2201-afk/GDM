(function () {
  if (window !== window.top || !/^https?:$/.test(location.protocol) || window.__admWide20) return;
  window.__admWide20 = true;
  // Leave zoom enabled. A late viewport meta from an SPA must not switch back to device-width.
  const width = 'width=1280, user-scalable=yes';
  function sync() {
    if (!document.head) return;
    let nodes = document.head.querySelectorAll('meta[name="viewport" i]');
    if (!nodes.length) {
      const node = document.createElement('meta');
      node.name = 'viewport';
      node.content = width;
      document.head.appendChild(node);
    }
    for (const node of nodes) if (node.content !== width) node.content = width;
  }
  const observer = new MutationObserver(() => {
    if (document.head) {
      observer.disconnect();
      observer.observe(document.head, {childList:true, attributes:true, subtree:true, attributeFilter:['name','content']});
      sync();
    }
  });
  observer.observe(document.head || document, {childList:true, attributes:true, subtree:true, attributeFilter:['name','content']});
  sync();
})();
