// Form factors rendered for every screen.
module.exports = {
  iphone: { id: 'iphone', kit: 'ios', type: 'phone', w: 402, h: 874, label: 'iPhone', dims: '402 × 874 pt' },
  ipad: { id: 'ipad', kit: 'ios', type: 'tablet', w: 1180, h: 820, label: 'iPad (landscape)', dims: '1180 × 820 pt' },
  aphone: { id: 'aphone', kit: 'md', type: 'phone', w: 412, h: 915, label: 'Android phone', dims: '412 × 915 dp' },
  atab: { id: 'atab', kit: 'md', type: 'tablet', w: 1280, h: 800, label: 'Android tablet (landscape)', dims: '1280 × 800 dp' },
  win: { id: 'win', kit: 'win', type: 'desktop', w: 1440, h: 900, label: 'Windows desktop', dims: '1440 × 900 epx' },
  winc: { id: 'winc', kit: 'win', type: 'compact', w: 600, h: 900, label: 'Windows compact window', dims: '600 × 900 epx' },
};
