// Returns the HTML of what the open page shows, or null if something lies over it.
// Left out is what a reader can't get to see by scrolling: hidden, blurred or cut-off text. Sites send some articles
// whole and hide the part that is for subscribers, and that must not be imported.
(function () {
  const SKIPPED = new Set(['SCRIPT', 'STYLE', 'NOSCRIPT', 'TEMPLATE', 'IFRAME', 'OBJECT', 'EMBED', 'SVG', 'CANVAS']);
  const TOLERANCE = 10; // px: letters reach out of a tight box
  const root = document.documentElement;
  const out = document.implementation.createHTMLDocument(document.title);

  // The style of <html>, or else of <body>, is that of the window.
  const windowStyled = getComputedStyle(root).overflowY !== 'visible' ? root : document.body;
  const isLocked = ['hidden', 'clip'].includes(getComputedStyle(windowStyled).overflowY);
  // What can be scrolled to, in the coordinates of the window.
  const everything = isLocked
    ? { top: 0, bottom: innerHeight }
    : { top: -scrollY, bottom: Math.max(document.scrollingElement.scrollHeight, innerHeight) - scrollY };

  const isWithin = (box, clip) =>
    box.height > 0 && box.top >= clip.top - TOLERANCE && box.bottom <= clip.bottom + TOLERANCE && box.right + scrollX > 0;

  function addText(node, target, clip) {
    const range = document.createRange();
    range.selectNodeContents(node);
    // A space between two elements has no box.
    if (!node.data.trim() || isWithin(range.getBoundingClientRect(), clip)) target.append(node.data);
  }

  function clipIn(element, style, clip) {
    if (element === root || element === windowStyled || style.display === 'inline' || style.display === 'contents') return clip;
    const box = element.getBoundingClientRect();
    if (['auto', 'scroll'].includes(style.overflowY) && element.scrollHeight > element.clientHeight + 1) {
      const isInSight = box.height > 0 && box.bottom > clip.top && box.top < clip.bottom;
      return isInSight ? { top: -Infinity, bottom: Infinity } : null;
    }
    if (!['hidden', 'clip'].includes(style.overflowY)) return clip;
    return { top: Math.max(clip.top, box.top), bottom: Math.min(clip.bottom, box.bottom) };
  }

  function add(element, target, clip) {
    const name = element.tagName.toUpperCase();
    if (SKIPPED.has(name)) return;
    const style = getComputedStyle(element);
    if (style.display === 'none' || style.filter.includes('blur')) return;
    const isVisible = style.visibility === 'visible';
    if (name === 'IMG') {
      const box = element.getBoundingClientRect();
      if (!isVisible || (box.height > 0 && (box.bottom <= clip.top || box.top >= clip.bottom))) return;
      const image = out.importNode(element, false);
      if (element.currentSrc) image.setAttribute('src', element.currentSrc);
      image.removeAttribute('srcset');
      target.append(image);
      return;
    }
    if (parseFloat(style.opacity) < 0.1) return;
    const inner = clipIn(element, style, clip);
    if (!inner) return;
    // The names of a page's own elements mean nothing to who reads this.
    const copy = name.includes('-') || name === 'SLOT' ? out.createElement('div') : out.importNode(element, false);
    target.append(copy);
    const children = element.shadowRoot ? element.shadowRoot.childNodes
      : name === 'SLOT' ? element.assignedNodes({ flatten: true }) : element.childNodes;
    for (const child of children) {
      if (child.nodeType === Node.ELEMENT_NODE) add(child, copy, inner);
      else if (child.nodeType === Node.TEXT_NODE && isVisible) addText(child, copy, inner);
    }
  }

  for (const child of document.body.childNodes) {
    if (child.nodeType === Node.ELEMENT_NODE) add(child, out.body, clipIn(document.body, getComputedStyle(document.body), everything) || everything);
  }
  for (const element of document.head.querySelectorAll('meta')) out.head.append(out.importNode(element, true));

  for (let e = document.elementFromPoint(innerWidth / 2, innerHeight / 2); e; e = e.parentElement) {
    const box = e.getBoundingClientRect();
    const isLarge = box.width * box.height >= innerWidth * innerHeight / 2;
    // Some sites have the article itself in such a box.
    if (isLarge && getComputedStyle(e).position === 'fixed' && e.innerText.length < out.body.textContent.length / 2) return null;
  }
  return out.documentElement.outerHTML;
})()
