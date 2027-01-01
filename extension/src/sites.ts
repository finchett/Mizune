// The sites Mizune reads the subtitles of itself, listed at the end of the welcome. Each is shown
// by its own logo, as it is, only to say which site is meant.
import { tr } from './language';
import { h } from './dom';

export interface WatchSite {
  id: string;
  name: string;
  /** The site's own icon, as the site itself serves it, in public/sites. */
  logo: string;
}

export const WATCH_SITES: WatchSite[] = [
  { id: 'netflix', name: 'Netflix', logo: 'sites/netflix.png' },
  { id: 'youtube', name: 'YouTube', logo: 'sites/youtube.png' },
];

/** [site]'s logo. */
function siteLogo(site: WatchSite): HTMLImageElement {
  const logo = h('img', 'site-logo');
  logo.src = `/${site.logo}`;
  logo.alt = '';
  return logo;
}

/** [sites] by logo and name: where Mizune reads the subtitles itself. A list to read, not links. */
export function siteList(sites: WatchSite[]): HTMLElement {
  const list = h('div', 'site-list');
  list.setAttribute('role', 'list');
  list.append(h('span', 'site-list-label', tr('Works on')));
  for (const site of sites) {
    const item = h('span', 'site');
    item.setAttribute('role', 'listitem');
    item.append(siteLogo(site), site.name);
    list.append(item);
  }
  return list;
}
