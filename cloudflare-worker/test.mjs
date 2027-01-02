import assert from 'node:assert';
import worker from './worker.js';

let seen;
globalThis.fetch = async (url, init) => { seen = { url: String(url), init }; return new Response('ok', { status: 206 }); };
const env = { SECRET: 's3cret' };
const call = (path, headers = {}) => worker.fetch(new Request('https://dl.example.com' + path, { headers }), env);

for (const p of ['/s3cret/https://github.com/a/b/releases/download/v1/x.apk', '/s3cret/https:/github.com/a/b/releases/latest/download/x.apk']) {
  assert.equal((await call(p, { Range: 'bytes=0-0', Authorization: 'x' })).status, 206);
  assert.ok(seen.url.startsWith('https://github.com/a/b/releases/'));
  assert.equal(seen.init.headers.get('Range'), 'bytes=0-0');
  assert.equal(seen.init.headers.get('Authorization'), null);
}
assert.equal((await call('/s3cret/https://api.github.com/search/repositories?q=x')).status, 206);
assert.ok(seen.url.endsWith('?q=x'));
assert.equal((await call('/wrong/https://github.com/a/b/releases/download/v1/x.apk')).status, 404);
assert.equal((await call('/s3cret/https://example.com/x')).status, 403);
assert.equal((await call('/s3cret/https://api.github.com/user')).status, 403);
console.log('worker tests passed');
