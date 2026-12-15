const order = ['onboarding', 'library', 'library2', 'browse', 'searchhist', 'manga', 'reader', 'settings'];
const all = {};
for (const n of order) for (const [k, v] of Object.entries(require('./' + n))) if (v && v.render) all[k] = v;
module.exports = { all, list: Object.entries(all).map(([key, v]) => ({ key, ...v })) };
