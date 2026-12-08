// Tests frame.js's Light pages video parking: a short clip that was stopped lets go of its file and gets it back; a film, a live
// stream and a script-fed (blob:) player always keep theirs.
// node test/light.test.js assets/frame.js
const src = require('fs').readFileSync(process.argv[2], 'utf8');
const body = src.slice(src.indexOf('  const parked = new Map();'), src.indexOf('  const stop = v =>'));
global.window = global; window.__apLight = true;
const video = (srcUrl, duration) => {
  const v = { attrs: { src: srcUrl }, duration, paused: true, loads: 0, on: {}, currentSrc: srcUrl };
  v.getAttribute = n => v.attrs[n] || null; v.setAttribute = (n, x) => { v.attrs[n] = x; }; v.removeAttribute = n => { delete v.attrs[n]; };
  v.querySelectorAll = () => []; v.load = () => { v.loads++; }; v.addEventListener = (t, f) => { v.on[t] = f; };
  return v;
};
const out = eval('(() => {' + body + '; return { park, unpark }; })()');
const fails = [];
const check = (name, got, want) => { if (got !== want) fails.push(name + ': got ' + got + ' want ' + want); };
const clip = video('https://site.example/hero.mp4', 45); out.park(clip);
check('a 45 s clip lets go of its file', clip.attrs.src, undefined);
out.unpark(clip);
check('and gets it back when it may play', clip.attrs.src, 'https://site.example/hero.mp4');
const film = video('https://cdn.example/movie.mp4', 6300); out.park(film);
check('a film keeps its file', film.attrs.src, 'https://cdn.example/movie.mp4');
const live = video('https://cdn.example/live.m3u8', Infinity); out.park(live);
check('a live stream keeps its file', live.attrs.src, 'https://cdn.example/live.m3u8');
const hls = video('blob:https://site.example/1-2-3', 45); out.park(hls);
check('a script-fed player keeps its source', hls.attrs.src, 'blob:https://site.example/1-2-3');
const late = video('https://cdn.example/movie2.mp4', NaN); out.park(late);
check('length unknown: nothing dropped yet', late.attrs.src, 'https://cdn.example/movie2.mp4');
late.duration = 5400; late.on.loadedmetadata();
check('it turns out to be a film: kept', late.attrs.src, 'https://cdn.example/movie2.mp4');
const lateClip = video('https://site.example/preview.mp4', NaN); out.park(lateClip);
lateClip.duration = 20; lateClip.on.loadedmetadata();
check('it turns out to be a clip: dropped', lateClip.attrs.src, undefined);
window.__apLight = false;
const off = video('https://site.example/hero.mp4', 45); out.park(off);
check('Light pages off: nothing is dropped', off.attrs.src, 'https://site.example/hero.mp4');
console.log(fails.length ? 'FAIL\n ' + fails.join('\n ') : 'light test passed');
process.exit(fails.length ? 1 : 0);
