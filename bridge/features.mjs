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

export class DshFeatures {
  constructor(stateDir) {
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
      items: FEATURES.map(feature => ({
        id: feature.id, name: feature.name, description: feature.description,
        enabled: this.enabled.has(feature.id),
      })),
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
