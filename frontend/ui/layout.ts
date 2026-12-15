import type { Page } from "@playwright/test";
export function inspectLayout(page: Page) {
  return page.evaluate(() => {
    const issues = new Set<string>();
    const root = document.documentElement;
    if (root.scrollWidth > root.clientWidth + 1) issues.add("page-overflow");
    const label = (el: Element) =>
      el.tagName +
      " " +
      (el.getAttribute("aria-label") || el.textContent || "")
        .trim()
        .slice(0, 40);
    const visible = (el: Element) =>
      el.getClientRects().length > 0 &&
      getComputedStyle(el).visibility !== "hidden";
    const modal = document.querySelector(
      'dialog[open], [role="dialog"][aria-modal="true"]',
    );
    const scope = modal && visible(modal) ? modal : document.body;
    if (scope === modal) {
      const r = scope.getBoundingClientRect();
      if (
        r.left < 0 ||
        r.right > innerWidth ||
        r.top < 0 ||
        r.bottom > innerHeight
      )
        issues.add("dialog-outside");
    }
    for (const e of scope.querySelectorAll<HTMLElement>(
      "h1,h2,h3,p,span,li,button,a,label,[data-ui-check]",
    )) {
      if (!visible(e) || e.closest("[data-ui-allow-clip]")) continue;
      const s = getComputedStyle(e);
      if (
        (/hidden|clip/.test(s.overflowX) &&
          e.scrollWidth > e.clientWidth + 1) ||
        (/hidden|clip/.test(s.overflowY) && e.scrollHeight > e.clientHeight + 1)
      )
        issues.add("clipped: " + label(e));
    }
    const controls = [
      ...scope.querySelectorAll(
        "button,a[href],input:not([type=hidden]),select,textarea,[role=button]",
      ),
    ].filter(visible);
    const rects = controls.map((e) => e.getBoundingClientRect());
    controls.forEach((e, i) => {
      const a = rects[i];
      if (a.left < -1 || a.right > root.clientWidth + 1)
        issues.add("outside: " + label(e));
      for (let j = 0; j < i; j++) {
        if (controls[j].contains(e)) continue;
        const b = rects[j];
        if (
          Math.min(a.right, b.right) - Math.max(a.left, b.left) > 1 &&
          Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > 1
        )
          issues.add("overlap: " + label(e) + " / " + label(controls[j]));
      }
    });
    for (const image of scope.querySelectorAll("img"))
      if (visible(image) && image.complete && !image.naturalWidth)
        issues.add("broken-image: " + image.alt);
    return [...issues];
  });
}
