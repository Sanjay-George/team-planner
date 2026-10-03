/** Rings an element briefly (the `ui-flash` animation), restarting it if it is still running. */
export function flash(el: HTMLElement | undefined) {
  if (!el) return
  el.classList.remove('ui-flash')
  void el.offsetWidth
  el.classList.add('ui-flash')
}

/** Scrolls a section into view and rings it. */
export function reveal(el: HTMLElement | undefined, block: ScrollLogicalPosition = 'start') {
  el?.scrollIntoView({ behavior: 'smooth', block })
  flash(el)
}
