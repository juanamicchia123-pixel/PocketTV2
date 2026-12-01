const http = require('http');
const fs = require('fs');
const path = require('path');

const PORT = Number(process.env.PORT || 8080);
const REMOTE_HTML_PATH = path.join(__dirname, '..', 'app', 'src', 'main', 'assets', 'remote.html');
const TV_HTML_PATH = path.join(__dirname, 'tv-preview.html');

const state = {
  device: 'Simulador PocketTV (Android 11)',
  volume: 65,
  muted: false,
  launcherForeground: true,
  accessibilityEnabled: true,
  overlayEnabled: true,
  focusedIndex: 0,
  activeTab: 'streaming',
  lastAction: 'Listo',
  activeApp: null,
  streaming: [
    { id: 'netflix', name: 'Netflix', package: 'com.netflix.mediaclient', installed: true, colorStart: '#B91C1C', colorEnd: '#450A0A' },
    { id: 'disney', name: 'Disney+', package: 'com.disney.disneyplus', installed: true, colorStart: '#1D4ED8', colorEnd: '#0B1D4D' },
    { id: 'youtube', name: 'YouTube', package: 'com.google.android.youtube', installed: true, colorStart: '#DC2626', colorEnd: '#7F1D1D' },
    { id: 'prime', name: 'Prime Video', package: 'com.amazon.avod.thirdpartyclient', installed: true, colorStart: '#0284C7', colorEnd: '#0C2D48' },
    { id: 'max', name: 'Max', package: 'com.wbd.stream', installed: true, colorStart: '#2563EB', colorEnd: '#1E1B4B' },
    { id: 'spotify', name: 'Spotify', package: 'com.spotify.music', installed: true, colorStart: '#16A34A', colorEnd: '#052E16' },
    { id: 'crunchyroll', name: 'Crunchyroll', package: 'com.crunchyroll.crunchyroid', installed: false, colorStart: '#EA580C', colorEnd: '#7C2D12' },
    { id: 'paramount', name: 'Paramount+', package: 'com.cbs.ott', installed: false, colorStart: '#1E40AF', colorEnd: '#0F172A' },
    { id: 'pluto', name: 'Pluto TV', package: 'tv.pluto.android', installed: true, colorStart: '#CA8A04', colorEnd: '#3F2A05' },
    { id: 'twitch', name: 'Twitch', package: 'tv.twitch.android.app', installed: false, colorStart: '#7C3AED', colorEnd: '#2E1065' },
    { id: 'plex', name: 'Plex', package: 'com.plexapp.android', installed: false, colorStart: '#D97706', colorEnd: '#27272A' },
    { id: 'vlc', name: 'VLC Player', package: 'org.videolan.vlc', installed: true, colorStart: '#F97316', colorEnd: '#431407' }
  ],
  apps: [
    { name: 'Netflix', package: 'com.netflix.mediaclient' },
    { name: 'Disney+', package: 'com.disney.disneyplus' },
    { name: 'YouTube', package: 'com.google.android.youtube' },
    { name: 'Prime Video', package: 'com.amazon.avod.thirdpartyclient' },
    { name: 'Max', package: 'com.wbd.stream' },
    { name: 'Spotify', package: 'com.spotify.music' },
    { name: 'Pluto TV', package: 'tv.pluto.android' },
    { name: 'VLC Player', package: 'org.videolan.vlc' }
  ]
};

function readBody(req) {
  return new Promise((resolve) => {
    let data = '';
    req.on('data', chunk => { data += chunk; });
    req.on('end', () => {
      try { resolve(JSON.parse(data || '{}')); } catch { resolve({}); }
    });
  });
}

function sendJson(res, status, obj) {
  const payload = JSON.stringify(obj);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Access-Control-Allow-Origin': '*',
    'Cache-Control': 'no-store'
  });
  res.end(payload);
}

const server = http.createServer(async (req, res) => {
  const urlPath = (req.url || '/').split('?')[0];

  if (req.method === 'OPTIONS') {
    res.writeHead(204, {
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
      'Access-Control-Allow-Headers': 'Content-Type'
    });
    return res.end();
  }

  if (req.method === 'GET' && (urlPath === '/' || urlPath === '/remote')) {
    const html = fs.readFileSync(REMOTE_HTML_PATH, 'utf8');
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
    return res.end(html);
  }

  if (req.method === 'GET' && urlPath === '/tv') {
    const html = fs.readFileSync(TV_HTML_PATH, 'utf8');
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
    return res.end(html);
  }

  if (req.method === 'GET' && urlPath === '/api/status') {
    return sendJson(res, 200, {
      ok: true,
      ip: '127.0.0.1',
      port: PORT,
      ...state
    });
  }

  if (req.method === 'POST' && urlPath === '/api/key') {
    const body = await readBody(req);
    const key = String(body.key || '').toLowerCase();
    const cols = 4;
    const total = state.streaming.length;

    switch (key) {
      case 'vol_up':
        state.muted = false;
        state.volume = Math.min(100, state.volume + 10);
        state.lastAction = `Volumen ${state.volume}%`;
        break;
      case 'vol_down':
        state.volume = Math.max(0, state.volume - 10);
        state.lastAction = `Volumen ${state.volume}%`;
        break;
      case 'mute':
        state.muted = !state.muted;
        state.lastAction = state.muted ? 'Silenciado' : 'Audio activo';
        break;
      case 'right':
        state.focusedIndex = (state.focusedIndex + 1) % total;
        state.lastAction = 'Remoto: DERECHA';
        break;
      case 'left':
        state.focusedIndex = (state.focusedIndex - 1 + total) % total;
        state.lastAction = 'Remoto: IZQUIERDA';
        break;
      case 'down':
        state.focusedIndex = (state.focusedIndex + cols) % total;
        state.lastAction = 'Remoto: ABAJO';
        break;
      case 'up':
        state.focusedIndex = (state.focusedIndex - cols + total) % total;
        state.lastAction = 'Remoto: ARRIBA';
        break;
      case 'ok': {
        const app = state.streaming[state.focusedIndex];
        state.activeApp = app ? app.name : null;
        state.lastAction = app ? `Abriendo ${app.name}` : 'OK';
        break;
      }
      case 'home':
      case 'back':
        state.activeApp = null;
        state.lastAction = key === 'home' ? 'Inicio PocketTV' : 'Atrás';
        break;
      default:
        state.lastAction = `Remoto: ${key.toUpperCase()}`;
    }

    return sendJson(res, 200, { ok: true, action: key, volume: state.volume });
  }

  if (req.method === 'POST' && urlPath === '/api/cursor') {
    const body = await readBody(req);
    state.lastAction = body.click ? 'Puntero: Clic' : `Puntero: (${Math.round(body.dx || 0)}, ${Math.round(body.dy || 0)})`;
    return sendJson(res, 200, { ok: true });
  }

  if (req.method === 'POST' && urlPath === '/api/launch') {
    const body = await readBody(req);
    const pkg = String(body.package || '');
    const match = state.streaming.find(a => a.package === pkg) || state.apps.find(a => a.package === pkg);
    state.activeApp = match ? match.name : pkg;
    state.lastAction = `Abriendo ${state.activeApp}`;
    return sendJson(res, 200, { ok: true, package: pkg });
  }

  if (req.method === 'POST' && urlPath === '/api/cast') {
    const body = await readBody(req);
    const url = String(body.url || '');
    state.activeApp = `Enlace: ${url}`;
    state.lastAction = `Cast: ${url}`;
    return sendJson(res, 200, { ok: true, url });
  }

  sendJson(res, 404, { ok: false, error: 'Not found' });
});

server.listen(PORT, () => {
  console.log(`PocketTV Preview activo:`);
  console.log(`  TV Launcher:     http://localhost:${PORT}/tv`);
  console.log(`  Control Remoto:  http://localhost:${PORT}/`);
});
