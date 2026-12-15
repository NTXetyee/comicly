// Concept -> [lucide (iOS stand-in for SF Symbols), material symbols rounded (Android), fluent system icons (Windows)]
const fs = require('fs');
const path = require('path');
const NM = path.join(__dirname, '..', 'node_modules');

const MAP = {
  library: ['library-big', 'collections_bookmark', 'library'],
  browse: ['globe', 'explore', 'compass_northwest'],
  history: ['clock', 'history', 'history'],
  search: ['search', 'search', 'search'],
  settings: ['settings', 'settings', 'settings'],
  bell: ['bell', 'notifications', 'alert'],
  filter: ['list-filter', 'filter_list', 'filter'],
  sort: ['arrow-up-down', 'swap_vert', 'arrow_sort'],
  more: ['ellipsis', 'more_vert', 'more_horizontal'],
  moreH: ['ellipsis', 'more_horiz', 'more_horizontal'],
  right: ['chevron-right', 'chevron_right', 'chevron_right'],
  left: ['chevron-left', 'arrow_back', 'arrow_left'],
  down: ['chevron-down', 'keyboard_arrow_down', 'chevron_down'],
  up: ['chevron-up', 'keyboard_arrow_up', 'chevron_up'],
  updown: ['chevrons-up-down', 'unfold_more', 'chevron_up_down'],
  download: ['arrow-down-to-line', 'download', 'arrow_download'],
  downloaded: ['circle-check', 'download_done', 'checkmark_circle'],
  upscale: ['sparkles', 'wand_stars', 'sparkle'],
  sync: ['refresh-cw', 'sync', 'arrow_sync'],
  refresh: ['rotate-cw', 'refresh', 'arrow_clockwise'],
  add: ['plus', 'add', 'add'],
  addLib: ['bookmark-plus', 'library_add', 'bookmark_add'],
  inLib: ['bookmark-check', 'library_add_check', 'bookmark'],
  folder: ['folder', 'folder', 'folder'],
  folderPlus: ['folder-plus', 'create_new_folder', 'folder_add'],
  trash: ['trash-2', 'delete', 'delete'],
  share: ['share', 'share', 'share'],
  web: ['compass', 'open_in_browser', 'open'],
  bookmark: ['bookmark', 'bookmark', 'bookmark'],
  tracker: ['radar', 'published_with_changes', 'arrow_sync_checkmark'],
  check: ['check', 'check', 'checkmark'],
  checkCircle: ['circle-check', 'check_circle', 'checkmark_circle'],
  close: ['x', 'close', 'dismiss'],
  eye: ['eye', 'visibility', 'eye'],
  eyeOff: ['eye-off', 'visibility_off', 'eye_off'],
  play: ['play', 'play_arrow', 'play'],
  pause: ['pause', 'pause', 'pause'],
  read: ['book-open', 'menu_book', 'book_open'],
  list: ['list', 'view_list', 'text_bullet_list_ltr'],
  grid: ['layout-grid', 'grid_view', 'grid'],
  info: ['info', 'info', 'info'],
  warning: ['triangle-alert', 'warning', 'warning'],
  link: ['link', 'link', 'link'],
  unlink: ['unlink', 'link_off', 'link_dismiss'],
  star: ['star', 'star', 'star'],
  palette: ['palette', 'palette', 'color'],
  readerSettings: ['book-open-text', 'chrome_reader_mode', 'reading_mode_mobile'],
  cpu: ['cpu', 'memory', 'developer_board'],
  chip: ['microchip', 'developer_board', 'developer_board'],
  archive: ['archive', 'archive', 'archive'],
  import: ['file-input', 'input', 'arrow_import'],
  export: ['file-output', 'output', 'arrow_export_ltr'],
  wrench: ['wrench', 'build', 'wrench'],
  donate: ['hand-heart', 'volunteer_activism', 'heart'],
  heart: ['heart', 'favorite', 'heart'],
  incognito: ['venetian-mask', 'visibility_off', 'eye_off'],
  sourceList: ['list-plus', 'playlist_add', 'apps_list'],
  sun: ['sun', 'light_mode', 'weather_sunny'],
  moon: ['moon', 'dark_mode', 'weather_moon'],
  migrate: ['arrow-left-right', 'swap_horiz', 'arrow_swap'],
  lock: ['lock', 'lock', 'lock_closed'],
  prev: ['skip-back', 'skip_previous', 'previous'],
  next: ['skip-forward', 'skip_next', 'next'],
  pages: ['book-open', 'auto_stories', 'book_open'],
  webtoon: ['rows-3', 'view_day', 'table_simple'],
  user: ['user', 'person', 'person'],
  calendar: ['calendar', 'calendar_today', 'calendar_ltr'],
  tag: ['tag', 'sell', 'tag'],
  copy: ['copy', 'content_copy', 'copy'],
  edit: ['pencil', 'edit', 'edit'],
  grip: ['grip-vertical', 'drag_indicator', 're_order_dots_vertical'],
  flag: ['flag', 'flag', 'flag'],
  tune: ['sliders-horizontal', 'tune', 'options'],
  wifiOff: ['wifi-off', 'wifi_off', 'wifi_off'],
  shield: ['shield', 'shield', 'shield'],
  storage: ['hard-drive', 'storage', 'storage'],
  plug: ['puzzle', 'extension', 'puzzle_piece'],
  stats: ['chart-column', 'bar_chart', 'data_bar_vertical'],
  arrowRight: ['arrow-right', 'arrow_forward', 'arrow_right'],
  undo: ['undo-2', 'undo', 'arrow_undo'],
  select: ['circle-check-big', 'checklist', 'multiselect_ltr'],
  globe: ['globe', 'language', 'globe'],
  key: ['key-round', 'key', 'key'],
  zoom: ['zoom-in', 'zoom_in', 'zoom_in'],
  bolt: ['zap', 'bolt', 'flash'],
  layers: ['layers', 'layers', 'layer'],
  image: ['image', 'image', 'image'],
  save: ['save', 'save', 'save'],
  sidebar: ['panel-left', 'side_navigation', 'panel_left'],
  minimize: ['minus', 'remove', 'subtract'],
  maximize: ['square', 'crop_square', 'maximize'],
  battery: ['battery-full', 'battery_full', 'battery_10'],
  wifi: ['wifi', 'wifi', 'wifi_1'],
  signal: ['signal', 'signal_cellular_alt', 'cellular_data_1'],
  rotate: ['smartphone', 'screen_rotation_alt', 'phone'],
  tap: ['pointer', 'touch_app', 'hand_left'],
  crop: ['crop', 'crop', 'crop'],
  text: ['type', 'text_fields', 'text_font'],
  scroll: ['scroll-text', 'swipe_vertical', 'arrow_autofit_height'],
  cloud: ['cloud', 'cloud', 'cloud'],
  device: ['tablet-smartphone', 'devices', 'phone_laptop'],
  bug: ['bug', 'bug_report', 'bug'],
  file: ['file', 'draft', 'document'],
  hash: ['hash', 'tag', 'number_symbol'],
  person2: ['users', 'group', 'people'],
};

const IDX = { ios: 0, md: 1, win: 2 };
const cache = {};

function file(kit, name, filled) {
  if (kit === 'ios') return path.join(NM, 'lucide-static', 'icons', name + '.svg');
  if (kit === 'md') return path.join(NM, '@material-symbols', 'svg-400', 'rounded', name + (filled ? '-fill' : '') + '.svg');
  return path.join(NM, '@fluentui', 'svg-icons', 'icons', name + '_24_' + (filled ? 'filled' : 'regular') + '.svg');
}

function raw(kit, concept, filled) {
  const key = kit + concept + (filled ? 'F' : '');
  if (cache[key] !== undefined) return cache[key];
  const names = MAP[concept];
  if (!names) throw new Error('unknown icon concept ' + concept);
  let f = file(kit, names[IDX[kit]], filled);
  if (!fs.existsSync(f)) f = file(kit, names[IDX[kit]], false);
  if (!fs.existsSync(f)) throw new Error('missing icon ' + kit + ' ' + concept + ' ' + f);
  let svg = fs.readFileSync(f, 'utf8').replace(/<!--[\s\S]*?-->/g, '').trim();
  svg = svg.replace(/<svg[^>]*>/, (m) => m.replace(/\s(width|height)="[^"]*"/g, ''));
  svg = svg.replace(/class="[^"]*"/, '');
  if (kit === 'ios') {
    svg = svg.replace('<svg', '<svg fill="none" stroke="currentColor"');
    if (filled) svg = svg.replace('fill="none"', 'fill="currentColor" fill-opacity=".22"');
  } else {
    svg = svg.replace('<svg', '<svg fill="currentColor"');
  }
  cache[key] = svg;
  return svg;
}

// icon(kit, concept, {size, filled, color, cls})
function icon(kit, concept, o = {}) {
  const size = o.size || (kit === 'win' ? 18 : kit === 'md' ? 24 : 22);
  const svg = raw(kit, concept, o.filled).replace('<svg', `<svg width="${size}" height="${size}" class="ic ${o.cls || ''}"${o.color ? ` style="color:${o.color}"` : ''}`);
  return svg;
}

function verify() {
  const missing = [];
  for (const c of Object.keys(MAP)) for (const k of Object.keys(IDX)) {
    try { raw(k, c); } catch (e) { missing.push(e.message); }
  }
  return missing;
}

module.exports = { icon, verify, MAP };
if (require.main === module) console.log(verify().join('\n') || 'all icons ok');
