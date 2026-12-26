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


test('official standard preset catalog is parsed without replacing safe switches', t => {
  const { root, features } = setup(t);
  const preset = path.join(root, 'runtime', 'node_modules', '@deepseek-ai', 'dsh-web-app',
    'presets', 'standard.patch.yml');
  fs.mkdirSync(path.dirname(preset), { recursive: true });
  fs.writeFileSync(preset, [
    '- insert:',
    '    - id: preset-standard',
    "      name: '@deepseek-ai/dsh-agent-preset'",
    '      config:',
    '        id: standard',
    '        plugins:',
    '          - id: tool-web',
    "            name: '@deepseek-ai/dsh-tool-web'",
    '          - id: planning',
    '            name: cordis:group',
    '            group: true',
    '            config:',
    '              - id: plan-mode',
    "                name: '@deepseek-ai/dsh-plan-mode'",
    '          - id: tool-plugin-manager',
    "            name: '@deepseek-ai/dsh-plugin-manager/tools'",
    '            disabled: true',
    '          - id: tool-todo',
    "            name: '@deepseek-ai/dsh-tool-todo'",
  ].join('\n'));
  const items = new DshFeatures(root).list().items;
  assert.equal(items.filter(item => item.toggleable).length, 4);
  assert.equal(items.some(item => item.sourceId === 'tool-web'), false,
    'the official web plugin is represented by the safe web switch rather than duplicated');
  const planning = items.find(item => item.sourceId === 'planning');
  assert.ok(planning);
  assert.equal(planning.group, true);
  assert.equal(planning.id, 'official-planning');
  assert.equal(planning.name, 'Planning');
  const planMode = items.find(item => item.sourceId === 'plan-mode');
  assert.ok(planMode);
  assert.equal(planMode.toggleable, false);
  assert.match(planMode.description, /dsh-plan-mode/);
  const disabled = items.find(item => item.sourceId === 'tool-plugin-manager');
  assert.ok(disabled);
  assert.equal(disabled.toggleable, false);
  assert.match(disabled.reason, /默认禁用/);
  assert.throws(() => new DshFeatures(root).set(disabled.id, true), error => error.status === 404);
});
