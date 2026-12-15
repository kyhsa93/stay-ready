const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {discover, lint} = require('./check.cjs');

test('OpenAPI 문서 탐색 및 REST 규칙', t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rest-'));
  t.after(() => fs.rmSync(dir, {recursive: true, force: true}));
  const good = path.join(dir, 'public.json');
  const bad = path.join(dir, 'openapi.yaml');
  const spec = {openapi: '3.0.3', info: {title: 'StayReady', version: '1.0.0'},
    paths: {'/room-types/{roomId}': {get: {
      parameters: [{name: 'roomId', in: 'path', required: true, schema: {type: 'string'}}],
      responses: {200: {description: 'OK'}}
    }}}};
  fs.writeFileSync(path.join(dir, 'event.json'), '{"type":"object"}');
  assert.deepEqual(discover(dir), []);
  fs.writeFileSync(good, JSON.stringify(spec));
  assert.deepEqual(discover(dir), [good]);
  const ok = lint([good]);
  assert.equal(ok.status, 0, ok.stdout + ok.stderr);
  fs.writeFileSync(bad, [
    'openapi: 3.0.3', 'info: {title: Demo}', 'paths:',
    '  /get/roomTypes/:', '    get:', '      requestBody: {content: {}}',
    '      responses:', '        "204": {description: Empty, content: {}}',
    '  /rooms:', '    post:', '      responses: {"400": {description: Bad}}'
  ].join('\n'));
  assert.equal(discover(dir).length, 2);
  const failed = lint([bad], 'json');
  assert.equal(failed.status, 1, failed.stderr);
  const codes = JSON.parse(failed.stdout).filter(x => x.severity === 0).map(x => x.code);
  for (const code of ['oas3-schema', 'rest-path', 'rest-action', 'rest-read-body',
    'rest-no-content', 'rest-success']) assert.ok(codes.includes(code), code + ': ' + codes);
  fs.writeFileSync(bad, 'swagger: "2.0"\npaths: {}');
  const legacy = lint([bad], 'json');
  assert.ok(JSON.parse(legacy.stdout).some(x => x.code === 'rest-document' && x.severity === 0));
  fs.writeFileSync(bad, 'openapi: [');
  assert.throws(() => discover(dir), /openapi.yaml/);
});
