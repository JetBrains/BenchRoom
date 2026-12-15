/** The browser downloads an attachment without leaving the page, so nothing passes through JS. */
export function startDownload(url: string): void {
  window.location.assign(url);
}
