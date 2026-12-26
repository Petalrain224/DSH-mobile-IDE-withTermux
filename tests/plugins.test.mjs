import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { Plugins } from '../bridge/plugins.mjs';

test('global plugin inventory merges profile dependencies with bundled runtime manifests', t => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'pocket-plugins-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  const profile = path.join(root, 'dsh-home', 'profiles', 'sdk-minimal');
  const runtimePackage = path.join(root, 'runtime', 'node_modules', '@deepseek-ai', 'demo-runtime-plugin');
  fs.mkdirSync(profile, { recursive: true });
  fs.mkdirSync(runtimePackage, { recursive: true });
  fs.writeFileSync(path.join(profile, 'package.json'), JSON.stringify({ dependencies: {
    '@deepseek-ai/profile-plugin': '1.0.0', 'community-plugin': '^2.0.0',
  } }));
  fs.writeFileSync(path.join(runtimePackage, 'package.json'), JSON.stringify({
    name: '@deepseek-ai/demo-runtime-plugin', version: '4.2.0',
    description: 'Bundled runtime capability',
  }));
  const inventory = new Plugins(root, { mode: () => 'sdk-minimal' }).inventory();
  assert.equal(inventory.items.length, 3);
  assert.ok(inventory.items.every(item => item.scope === 'global' && item.toggleable === false));
  const runtime = inventory.items.find(item => item.name === '@deepseek-ai/demo-runtime-plugin');
  assert.equal(runtime.version, '4.2.0');
  assert.equal(runtime.source, 'official');
  assert.equal(runtime.description, 'Bundled runtime capability');
  assert.match(runtime.reason, /全局运行时依赖/);
  assert.equal(inventory.items.find(item => item.name === 'community-plugin').source, 'third-party');
});
