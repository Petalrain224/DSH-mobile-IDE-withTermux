import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { DshFeatures } from '../bridge/features.mjs';

function setup(t) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'pocket-features-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  return { root, features: new DshFeatures(root) };
}

function patch(features) {
  return JSON.parse(fs.readFileSync(features.patchFile, 'utf8'));
}

test('official feature switches default to off and always produce a valid patch', t => {
  const { features } = setup(t);
  const list = features.list();
  assert.equal(list.items.length, 4);
  assert.ok(list.items.every(item => item.enabled === false));
  assert.deepEqual(patch(features), []);
});

test('feature switches persist and are honoured by a restarted bridge', t => {
  const { root, features } = setup(t);
  features.set('web', true);
  features.set('todo', true);
  const restarted = new DshFeatures(root);
  const enabled = new Map(restarted.list().items.map(item => [item.id, item.enabled]));
  assert.equal(enabled.get('web'), true);
  assert.equal(enabled.get('todo'), true);
  assert.equal(enabled.get('subagent'), false);
});

test('unknown feature ids and non-boolean values are rejected without changing state', t => {
  const { features } = setup(t);
  assert.throws(() => features.set('arbitrary-npm-package', true), error => error.status === 404);
  features.set('web', true);
  assert.throws(() => features.set('web', 'yes'), error => error.status === 400);
  assert.equal(features.list().items.find(item => item.id === 'web').enabled, true);
});

test('the web patch mirrors the official provider-before-tool order', t => {
  const { features } = setup(t);
  features.set('web', true);
  const names = patch(features).flatMap(entry => entry.insert.map(item => item.name));
  assert.deepEqual(names, [
    '@deepseek-ai/dsh-web',
    '@deepseek-ai/dsh-web-search-deepseek',
    '@deepseek-ai/dsh-web-fetch-http',
    '@deepseek-ai/dsh-tool-web',
  ]);
  assert.ok(names.indexOf('@deepseek-ai/dsh-web') < names.indexOf('@deepseek-ai/dsh-tool-web'));
});

test('turning every switch off returns to an empty patch array', t => {
  const { features } = setup(t);
  for (const feature of features.list().items) features.set(feature.id, true);
  assert.ok(patch(features).length > 0);
  for (const feature of features.list().items) features.set(feature.id, false);
  assert.deepEqual(patch(features), []);
});
