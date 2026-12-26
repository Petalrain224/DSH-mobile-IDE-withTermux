import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { ApiError, readJson, writeJson } from './util.mjs';

/**
 * The official DSH plugins bundled with sdk-minimal are not all mounted by
 * default. These are the small, well-defined capabilities the Pocket client can
 * expose without inventing a second plugin runtime: web search/fetch, subagents,
 * filesystem skills and the todo tool.
 *
 * The patch is an extra `--patch` layer passed to every newly started engine.
 * Keeping it separate from the user's profile means toggling a feature never
 * rewrites (or breaks) the DSH installation itself.
 */
const FEATURES = [
  {
    id: 'web',
    name: '联网搜索',
    description: '启用官方 web_search 与 web_fetch 工具；查询使用当前 DeepSeek API Key。',
    entries: [
      // The tool and both providers inject the web capability seam, and the
      // seam must exist before either side registers. This mirrors the order
      // in DSH's own dsh-base profile.
      { id: 'pocket-web', name: '@deepseek-ai/dsh-web',
        config: { searchProvider: 'deepseek-official', fetchProvider: 'http' } },
      { id: 'pocket-web-search-deepseek', name: '@deepseek-ai/dsh-web-search-deepseek',
        config: { apiKeyEnv: 'DEEPSEEK_API_KEY' } },
      { id: 'pocket-web-fetch-http', name: '@deepseek-ai/dsh-web-fetch-http' },
      { id: 'pocket-tool-web', name: '@deepseek-ai/dsh-tool-web',
        config: { searchTimeoutMs: 60000 } },
    ],
  },
  {
    id: 'subagent',
    name: '子智能体',
    description: '启用官方 spawn 子智能体，主智能体可以把独立子任务委派出去。',
    entries: [
      { id: 'pocket-subagent', name: '@deepseek-ai/dsh-subagent' },
      { id: 'pocket-subagent-spawn', name: '@deepseek-ai/dsh-subagent-spawn-in-process' },
      { id: 'pocket-tool-subagent', name: '@deepseek-ai/dsh-tool-subagent',
        config: { provider: 'spawn', toolName: 'subagent' } },
    ],
  },
  {
    id: 'skills',
    name: '技能',
    description: '启用官方文件系统技能发现与 skill 工具，读取项目和用户目录中的 SKILL.md。',
    entries: [
      { id: 'pocket-skill', name: '@deepseek-ai/dsh-skill' },
      { id: 'pocket-skill-filesystem', name: '@deepseek-ai/dsh-skill-filesystem' },
      { id: 'pocket-tool-skill', name: '@deepseek-ai/dsh-tool-skill' },
    ],
  },
  {
    id: 'todo',
    name: '任务清单',
    description: '启用官方 todo_write 工具，让模型在长任务中维护可见的待办列表。',
    entries: [
      { id: 'pocket-tool-todo', name: '@deepseek-ai/dsh-tool-todo',
        config: { allowParallelInProgress: true } },
    ],
  },
];

/** The safe custom patches are the only session plugins that can be toggled today. */
const TOGGLE_MAP = [
  [/^(web|tool-web)$/i, 'web'],
  [/^(skill-filesystem|tool-skill)$/i, 'skills'],
  [/^(delegation|tool-subagent(-.*)?)$/i, 'subagent'],
  [/^(tool-todo|todo)$/i, 'todo'],
];

function featureForPlugin(id) {
  return TOGGLE_MAP.find(([pattern]) => pattern.test(id))?.[1];
}

function humanize(value) {
  const name = String(value || '').split('/').pop().replace(/[-_]+/g, ' ').trim();
  return name ? name.replace(/\b\w/g, letter => letter.toUpperCase()) : '官方插件';
}

/**
 * Read the pinned official preset without requiring a YAML dependency. Rows are
 * close enough to `- id:` / `name:` / `config:` for this tiny, bounded parser;
 * all values remain display-only unless listed in FEATURES.
 */
function readOfficialPlugins(stateDir) {
  const file = path.join(stateDir, 'runtime', 'node_modules', '@deepseek-ai', 'dsh-web-app',
    'presets', 'standard.patch.yml');
  if (!fs.existsSync(file)) return [];
  const text = fs.readFileSync(file, 'utf8').slice(0, 200_000);
  const rows = [];
  let current = null;
  let inPlugins = false;
  let pluginsIndent = -1;
  for (const line of text.split(/\r?\n/)) {
    if (!inPlugins) {
      if (/^\s*plugins:\s*$/.test(line)) { inPlugins = true; pluginsIndent = line.search(/\S/); }
      continue;
    }
    if (/^\s*$/.test(line) || line.trim().startsWith('#')) continue;
    const indent = line.search(/\S/);
    // A sibling top-level key ends the plugins block.
    if (indent <= pluginsIndent && !/^\s*-/.test(line)) break;
    const item = line.match(/^\s*-\s+id:\s*['"]?([^'"]+?)['"]?\s*$/);
    if (item) {
      if (current) rows.push(current);
      current = { id: item[1].trim(), packageName: '', disabled: false, group: false,
        indent, propertyIndent: indent + 2 };
      continue;
    }
    if (!current || indent !== current.propertyIndent) continue;
    const name = line.match(/^\s*name:\s*['"]?([^'"]+?)['"]?\s*$/);
    if (name) current.packageName = name[1].trim();
    if (/^\s*disabled:\s*(true|!!js\b)/.test(line)) current.disabled = true;
    if (/^\s*group:\s*true\s*$/.test(line)) current.group = true;
  }
  if (current) rows.push(current);
  return rows.filter((row, index, all) => row.id && all.findIndex(other => other.id === row.id) === index)
    .map(row => {
      const featureId = featureForPlugin(row.id);
      const feature = FEATURES.find(item => item.id === featureId);
      const packageDescription = row.packageName && row.packageName !== 'cordis:group'
        ? '官方包 ' + row.packageName : '官方 standard preset 中的插件分组';
      const reason = feature ? '' : row.disabled
        ? '此插件在官方 standard preset 中默认禁用，当前 SDK 极简模式不提供独立开关。'
        : '当前 SDK 极简模式尚未提供安全的独立开关，仅展示官方目录。';
      return {
        id: featureId ? feature.id : 'official-' + row.id,
        sourceId: row.id,
        name: feature?.name || humanize(row.id),
        description: feature?.description || packageDescription,
        scope: 'session',
        toggleable: Boolean(feature),
        group: row.group === true,
        ...(feature ? {} : { reason }),
      };
    });
}

export class DshFeatures {
  constructor(stateDir) {
    this.stateDir = stateDir;
    this.dir = path.join(stateDir, 'features');
    this.stateFile = path.join(this.dir, 'features.json');
    this.patchFile = path.join(this.dir, 'pocket-features.patch.json');
    fs.mkdirSync(this.dir, { recursive: true, mode: 0o700 });
    const saved = readJson(this.stateFile);
    const ids = Array.isArray(saved?.enabled) ? saved.enabled.filter(id => FEATURES.some(f => f.id === id)) : [];
    this.enabled = new Set(ids);
    this.writePatch();
  }

  list() {
    return {
      // The four real switches stay at the head and keep their old ids for
      // compatibility. The rest is the official preset catalog, clearly marked
      // non-toggleable instead of inventing unsupported capability flags.
      items: FEATURES.map(feature => ({
        id: feature.id, sourceId: feature.id, name: feature.name, description: feature.description,
        enabled: this.enabled.has(feature.id), scope: 'session', toggleable: true,
      })).concat(readOfficialPlugins(this.stateDir).filter(item => {
        const known = FEATURES.some(feature => feature.id === item.id);
        return !known;
      }).map(item => ({ ...item, enabled: false }))),
      revision: this.signature(),
    };
  }

  set(id, enabled) {
    const feature = FEATURES.find(item => item.id === id);
    if (!feature) throw new ApiError(404, '未知的官方插件');
    if (enabled === true) this.enabled.add(id);
    else if (enabled === false) this.enabled.delete(id);
    else throw new ApiError(400, 'enabled 必须为布尔值');
    writeJson(this.stateFile, { enabled: [...this.enabled].sort() });
    this.writePatch();
    return this.list();
  }

  signature() {
    return crypto.createHash('sha256')
      .update(JSON.stringify([...this.enabled].sort())).digest('hex');
  }

  /** Always emits a valid patch file, including an empty array when all are off. */
  writePatch() {
    const patch = [];
    for (const feature of FEATURES) if (this.enabled.has(feature.id)) patch.push({ insert: feature.entries });
    fs.writeFileSync(this.patchFile, JSON.stringify(patch, null, 2), { mode: 0o600 });
    return this.patchFile;
  }
}
