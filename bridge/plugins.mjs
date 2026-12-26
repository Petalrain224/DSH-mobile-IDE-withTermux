import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { spawn } from 'node:child_process';
import { ApiError, readJson, text } from './util.mjs';
import { t } from './i18n.mjs';

/**
 * DSH profiles are npm workspaces. The bridge never edits them itself: package
 * installation is delegated to the official `dsh plugin add` command, and the
 * profile manifest is only read back for display. Third-party plugins can break
 * the engine; the client states that risk before starting an install.
 */
export class Plugins {
  constructor(stateDir, options = {}) {
    this.stateDir = stateDir;
    this.options = options;
    this.jobs = new Map();
    this.dshHome = path.join(stateDir, 'dsh-home');
  }
  mode() { return this.options.mode?.() || 'sdk-minimal'; }
  profileDir() {
    return path.join(this.dshHome, 'profiles', this.mode());
  }
  inventory() {
    const profile = this.mode();
    const dir = this.profileDir();
    const manifest = readJson(path.join(dir, 'package.json'), null);
    const dependencies = manifest?.dependencies && typeof manifest.dependencies === 'object'
      ? Object.entries(manifest.dependencies).map(([name, version]) => ({
        name, version: String(version), source: name.startsWith('@deepseek-ai/') ? 'official' : 'third-party',
        scope: 'global', enabled: true, toggleable: false,
      })) : [];
    // The SDK runtime bundles the official packages. Merge their real manifests
    // into the inventory; an absent runtime (unit tests) deliberately leaves the
    // profile-only result unchanged.
    const officialRoot = path.join(this.stateDir, 'runtime', 'node_modules', '@deepseek-ai');
    const seen = new Set(dependencies.map(item => item.name));
    if (fs.existsSync(officialRoot)) {
      for (const entry of fs.readdirSync(officialRoot, { withFileTypes: true })) {
        if (!entry.isDirectory()) continue;
        const packageDir = path.join(officialRoot, entry.name);
        const info = readJson(path.join(packageDir, 'package.json'), null);
        if (!info?.name || seen.has(info.name)) continue;
        seen.add(info.name);
        dependencies.push({
          name: String(info.name), version: String(info.version || ''), source: 'official',
          scope: 'global', enabled: true, toggleable: false,
          description: String(info.description || '随 DSH 运行时安装的官方全局插件'),
          reason: '全局运行时依赖，需随引擎版本管理，不能在会话内单独开关。',
        });
      }
      dependencies.sort((a, b) => a.name.localeCompare(b.name));
    }
    return {
      profile, profilePath: dir, manifestFound: Boolean(manifest), items: dependencies,
      disclaimer: t('第三方插件由 DSH 官方插件命令安装；其兼容性与安全性由插件作者负责，本应用不提供兼容性兜底。'),
    };
  }
  install(spec) {
    text(spec, t('插件包名'), 240);
    const clean = spec.trim();
    if (!/^(@[a-z0-9._-]+\/)?[a-z0-9._-]+(@[^\s]+)?$/i.test(clean)) {
      throw new ApiError(400, t('插件包名格式不正确'));
    }
    if ([...this.jobs.values()].some(job => job.status === 'running')) {
      throw new ApiError(409, t('已有插件正在安装，请等待它完成'));
    }
    const binary = this.options.bin?.();
    if (!binary) throw new ApiError(409, t('尚未安装 DSH，请先在环境页安装引擎'));
    const mode = this.mode();
    const id = crypto.randomUUID();
    const job = {
      id, spec: clean, profile: mode, status: 'running', log: '', error: '',
      startedAt: Date.now(), finishedAt: null,
    };
    this.jobs.set(id, job);
    let args;
    let command = binary;
    if (Array.isArray(this.options.command) && this.options.command.length) {
      [command, ...args] = this.options.command;
      args.push(clean);
    } else {
      args = ['plugin', '--profile', mode, 'add', clean];
    }
    let child;
    try {
      child = spawn(command, args, {
        cwd: fs.existsSync(this.profileDir()) ? this.profileDir() : this.stateDir,
        env: {
          ...process.env,
          HOME: path.resolve(this.stateDir, '../../..'),
          DSH_HOME: this.dshHome,
        },
        stdio: ['ignore', 'pipe', 'pipe'],
      });
    } catch (error) {
      job.status = 'failed';
      job.error = error.message || String(error);
      job.finishedAt = Date.now();
      return this.publicJob(job);
    }
    const append = chunk => {
      job.log = (job.log + chunk.toString()).slice(-120_000);
    };
    child.stdout?.on('data', append);
    child.stderr?.on('data', append);
    child.on('error', error => {
      job.error = error.message || String(error);
    });
    const timer = setTimeout(() => {
      if (job.status !== 'running') return;
      job.error = t('安装超过 30 分钟，已终止插件命令');
      try { child.kill('SIGTERM'); } catch { /* Already exited. */ }
    }, 30 * 60 * 1000);
    timer.unref?.();
    child.on('close', code => {
      clearTimeout(timer);
      if (job.status !== 'running') return;
      job.status = code === 0 ? 'succeeded' : 'failed';
      job.error = code === 0 ? '' : (job.error || t('插件命令退出码 ') + code);
      job.finishedAt = Date.now();
    });
    return this.publicJob(job);
  }
  publicJob(job) {
    return { ...job, log: job.log.slice(-20_000) };
  }
  job(id) {
    const job = this.jobs.get(id);
    if (!job) throw new ApiError(404, t('插件安装任务不存在'));
    return this.publicJob(job);
  }
}
