import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { spawn } from 'node:child_process';
import { createInterface } from 'node:readline';
import { ApiError, text, writeJson, readJson, executable, killProcessTree } from './util.mjs';
import { connectionSettings, connectionSignature, writeProviderPatch } from './providers.mjs';
import { t } from './i18n.mjs';
import { ensureSdkSessionPatch } from '../termux/sdk-session-patch.mjs';
import { ensureAttachmentPatch } from '../termux/attachment-patch.mjs';
import { readMetrics } from './metrics.mjs';
import { DshFeatures } from './features.mjs';

// Matches DSH 0.2.0-rc.2's SDK protocol. Every process has one immutable cwd.
// The SDK has no approval-response or cancel method; execution consent is
// explicit before launch, and Stop terminates this session's owned process.
const clip = (value, limit) => (typeof value === 'string' && value.length > limit ? value.slice(0, limit) + '…' : value);
function resultText(data) {
  const content = data?.message?.content;
  if (!Array.isArray(content)) return '';
  return content.filter(part => part?.type === 'text' && typeof part.text === 'string').map(part => part.text).join('\n');
}
/** Store the shape the transcript needs, not the raw engine payload. */
function summarizeEvent(event) {
  const data = event.data || {};
  if (event.type === 'tool/call') {
    return { turn: data.turn, step: data.step, callId: data.callId, name: data.name,
      arguments: clip(typeof data.arguments === 'string' ? data.arguments : JSON.stringify(data.arguments || {}), 4000) };
  }
  if (event.type === 'tool/result') {
    const output = resultText(data);
    // SDK versions differ in where they expose a process status. Keep the
    // field when present, and fall back to the shell's own completion marker
    // (the Android bash adapter prints it in the visible tool result).
    const candidates = [data.exitCode, data.exit_code, data.message?.exitCode,
      data.meta?.exitCode, data.result?.exitCode];
    let exitCode = candidates.map(Number).find(Number.isFinite);
    if (exitCode === undefined) {
      const marker = output.match(/Command finished with exit code\s+(-?\d+)/i);
      if (marker) exitCode = Number(marker[1]);
    }
    return { turn: data.turn, step: data.step, callId: data.toolCallId || data.message?.toolCallId,
      text: clip(output, 4000), error: Boolean(data.message?.error || data.error),
      ...(Number.isInteger(exitCode) ? { exitCode } : {}) };
  }
  if (event.type === 'turn/end') return { turn: data.turn, reason: data.reason };
  return { turn: data.turn, note: clip(JSON.stringify(data), 1000) };
}

/** Keep only display-safe attachment fields in a durable user message. */
function messageAttachments(value) {
  if (!Array.isArray(value)) return [];
  return value.slice(0, 12).map(file => ({
    name: String(file?.name || 'file').slice(0, 200),
    mimeType: String(file?.mimeType || 'application/octet-stream').slice(0, 200),
    ...(typeof file?.path === 'string' && file.path ? { path: file.path } : {}),
  }));
}

function completionStatus(kind) {
  if (!kind) return 'complete';
  if (kind === 'completed') return 'complete';
  if (/\.kind\s*=\s*completed/.test(String(kind))) return 'complete';
  const value = String(kind);
  if (/max.?token/i.test(value)) return 'max-tokens';
  if (/abort|stop|cancel|interrupt/i.test(value)) return 'interrupted';
  if (/error|fail/i.test(value)) return 'error';
  return 'interrupted';
}

function messageVersion(message, index, reason = 'current') {
  return {
    id: message.id, index, text: message.text || '', attachments: message.attachments || [],
    time: message.time || 0, seq: message.seq || 0, role: message.role,
    status: message.status || 'complete', finishReason: message.finishReason || '', reason,
  };
}

/**
 * Keep the current answer snapshot in `versions` without duplicating it when
 * only its completion status changes. Appending text (continue generation)
 * produces a new version, so every visible stage remains recoverable.
 */
function recordVersion(message, reason = 'current') {
  const versions = Array.isArray(message.versions) ? message.versions : [];
  const snapshot = messageVersion(message, versions.length || 1, reason);
  const last = versions[versions.length - 1];
  if (last && last.text === snapshot.text) {
    versions[versions.length - 1] = { ...snapshot, index: versions.length || 1 };
  } else {
    versions.push({ ...snapshot, index: versions.length + 1 });
  }
  message.versions = versions;
}

/**
 * Keep an immutable assistant snapshot in the conversation history. An
 * interrupted answer can therefore be recovered even after it is continued or
 * the branch is edited. Completing a continue must be idempotent: the same
 * partial snapshot is archived once, not once per state transition.
 */
function archiveAssistantVersion(item, message, reason) {
  recordVersion(message, reason);
  const versions = Array.isArray(message.versions) ? message.versions : [];
  const snapshot = messageVersion(message, versions.length || 1, reason);
  item.history = Array.isArray(item.history) ? item.history : [];
  const duplicate = item.history.some(entry =>
    entry?.kind === 'assistant-version' && entry.messageId === message.id &&
    entry.previous?.text === snapshot.text && entry.previous?.status === snapshot.status);
  if (!duplicate) {
    item.history.push({
      id: crypto.randomUUID(), kind: 'assistant-version', time: Date.now(),
      messageId: message.id, reason, previous: snapshot,
    });
    if (item.history.length > 200) item.history.splice(0, item.history.length - 200);
  }
}

export class DshSessions {
  constructor(stateDir, options = {}) {
    this.stateDir = stateDir;
    this.options = options;
    this.sessions = new Map();
    this.saves = new Map();
    this.features = new DshFeatures(stateDir);
    this.modeFile = path.join(stateDir, 'engine-mode.json');
    const savedMode = readJson(this.modeFile, null);
    this.engineMode = ['sdk', 'sdk-minimal'].includes(savedMode?.mode) ? savedMode.mode : 'sdk-minimal';
    const dir = path.join(stateDir, 'chats');
    fs.mkdirSync(dir, { recursive: true, mode: 0o700 });
    for (const name of fs.readdirSync(dir).filter(n => n.endsWith('.json'))) {
      const data = readJson(path.join(dir, name));
      if (!data?.id) continue;
      const item = { ...data, status: 'archived', starred: data.starred === true,
        engineSessionId: data.engineSessionId || data.id, activeAssistantId: null, continuationOf: null,
        process: null, pending: new Map(), listeners: new Set(), generation: 0, runId: 0, requestId: 0, disposed: false };
      // Old chats predate answer status/version metadata. Treat their answers as
      // complete so opening an upgraded chat does not show a false Continue button.
      for (const message of item.messages || []) {
        if (!['complete', 'streaming', 'interrupted', 'max-tokens', 'error'].includes(message.status)) {
          message.status = 'complete';
        }
        if (!Array.isArray(message.versions) || message.versions.length === 0) {
          message.versions = [messageVersion(message, 1, 'legacy')];
        }
      }
      this.sequence(item);
      this.sessions.set(data.id, item);
    }
  }
  /**
   * The client renders messages and tool events as one ordered transcript, so
   * every entry carries a monotonic sequence. Records written before this
   * existed are backfilled once, by time, so an upgrade cannot scramble an old
   * conversation.
   */
  sequence(item) {
    const entries = [...(item.messages || []), ...(item.events || [])];
    const seen = new Set();
    const intact = entries.every(entry => {
      if (!Number.isInteger(entry.seq) || seen.has(entry.seq)) return false;
      seen.add(entry.seq);
      return true;
    });
    if (intact) {
      // The counter itself was not written to disk, so a restart used to begin
      // again at zero and collide with every sequence already on record. Resume
      // above the highest one instead.
      item.seq = Math.max(Number.isInteger(item.seq) ? item.seq : 0,
        entries.reduce((max, entry) => Math.max(max, entry.seq), 0));
      return;
    }
    // Missing or duplicated sequences: rebuild the whole order by time. It is
    // deterministic, and it repairs a transcript written before the counter
    // survived a restart.
    item.seq = 0;
    for (const entry of entries.slice().sort((a, b) => (a.time || 0) - (b.time || 0))) entry.seq = ++item.seq;
  }
  dshBin() {
    return this.options.dshBin || (fs.existsSync(path.join(this.stateDir, 'runtime', '.pocket-ready'))
      ? executable(path.join(this.stateDir, 'runtime', 'bin', 'dsh-pocket')) : null) || executable('dsh');
  }
  /**
   * The SDK profile is a startup argument, so a mode change is deliberately
   * explicit: running turns are refused, idle engine processes are retired, and
   * the next prompt starts the same durable session under the new profile.
   */
  engineStatus() {
    const items = [...this.sessions.values()];
    return {
      profile: this.engineMode,
      modes: [
        { id: 'sdk-minimal', name: 'SDK 极简模式', description: '轻量常驻 Shell，资源占用低' },
        { id: 'sdk', name: 'SDK 完整模式', description: '完整 SDK profile，加载更多官方能力' },
      ],
      dsh: this.dshBin(),
      runningSessions: items.filter(item => item.status === 'running').length,
      liveProcesses: items.filter(item => item.process).length,
      sessions: items.length,
    };
  }
  setEngineMode(value) {
    if (!['sdk', 'sdk-minimal'].includes(value)) throw new ApiError(400, t('未知的 DSH 引擎模式'));
    const running = [...this.sessions.values()].some(item => item.status === 'running');
    if (running) throw new ApiError(409, t('请先停止正在运行的任务，再切换引擎模式'));
    this.engineMode = value;
    writeJson(this.modeFile, { mode: value });
    // Existing idle children were started with the old --profile. Retire them
    // now; the transcript and engine session ids remain intact for the restart.
    for (const item of this.sessions.values()) if (item.process) this.terminate(item);
    return this.engineStatus();
  }
  create(workspace) {
    const item = { id: `pocket-${crypto.randomUUID()}`, workspaceId: workspace.id, cwd: workspace.path,
      title: t('新会话'), messages: [], events: [], seq: 0, status: 'ready', revision: 0, createdAt: Date.now(), starred: false,
      engineSessionId: null, activeAssistantId: null, continuationOf: null,
      pending: new Map(), listeners: new Set(), process: null, generation: 0, runId: 0, requestId: 0, disposed: false };
    item.engineSessionId = item.id;
    this.sessions.set(item.id, item);
    this.save(item);
    return this.snapshot(item);
  }
  // Everything a session's own process can still do after it was stopped,
  // resumed or deleted has to be inert. Generation checks fence late callbacks
  // from an old child; disposed shuts the session down for good.
  alive(item, generation) {
    return !item.disposed && (generation === undefined || item.generation === generation);
  }
  remove(id) {
    const item = this.sessions.get(id);
    if (!item) throw new ApiError(404, t('会话不存在'));
    if (item.status === 'running') throw new ApiError(409, t('请先停止当前任务，再删除此对话'));
    // Disposed must be set before anything else: the child we are about to kill
    // will fire an exit handler, and a pending debounced flush must not rewrite
    // the transcript we are about to unlink.
    item.disposed = true;
    this.terminate(item);
    this.cancelSave(item);
    for (const listener of item.listeners) { try { listener(this.snapshot({ ...item, status: 'deleted' })); } catch { /* Dropped client. */ } }
    item.listeners.clear();
    this.sessions.delete(id);
    try { fs.rmSync(path.join(this.stateDir, 'chats', `${id}.json`), { force: true }); }
    catch { /* Private data may already be gone. */ }
    try { fs.rmSync(path.join(this.stateDir, 'provider-patches', `${id}.json`), { force: true }); }
    catch { /* No provider patch was written. */ }
    return { ok: true, id };
  }
  star(id, value) {
    const item = this.get(id);
    item.starred = value === true;
    this.touch(item);
    this.flush(item);
    return this.snapshot(item);
  }
  /** Give a conversation a durable user-facing name. */
  rename(id, value) {
    const item = this.get(id);
    const title = text(value, t('会话名称'), 120).trim();
    if (!title) throw new ApiError(400, t('会话名称不能为空'));
    item.title = title;
    item.titleEdited = true;
    this.touch(item);
    this.flush(item);
    return this.snapshot(item);
  }

  /**
   * Move the UI transcript back to just before a user message and give the next
   * prompt a fresh engine session. DSH's SDK has no history-truncation RPC, so a
   * compact replay of the kept transcript is prepended to the next engine prompt;
   * the visible transcript still contains only the real messages. This keeps
   * edit-and-resend and regenerate useful without pretending the engine can
   * rewind state it does not expose.
   */
  rewind(id, messageSeq) {
    const item = this.get(id);
    if (item.status === 'running') throw new ApiError(409, t('请先停止当前任务，再修改对话'));
    const seq = Number(messageSeq);
    if (!Number.isSafeInteger(seq) || seq <= 0) throw new ApiError(400, t('无效的消息位置'));
    const target = (item.messages || []).find(message => message.role === 'user' && message.seq === seq);
    if (!target) throw new ApiError(404, t('找不到要修改的用户消息'));
    const keptMessages = (item.messages || []).filter(message => message.seq < seq);
    const keptEvents = (item.events || []).filter(event => event.seq < seq);
    const removedMessages = (item.messages || []).filter(message => message.seq >= seq);
    const removedEvents = (item.events || []).filter(event => event.seq >= seq);
    // Keep an immutable copy before truncation. This is the source for the
    // transcript's edit history and lets an interrupted answer be recovered.
    item.history = Array.isArray(item.history) ? item.history : [];
    item.history.push({
      id: crypto.randomUUID(), kind: 'rewind', time: Date.now(), reason: 'edit-or-regenerate',
      messageSeq: seq, messages: removedMessages, events: removedEvents,
    });
    if (item.history.length > 200) item.history.splice(0, item.history.length - 200);
    item.replayContext = this.replayContext(keptMessages, keptEvents);
    item.messages = keptMessages;
    item.events = keptEvents;
    item.status = 'ready';
    item.error = undefined;
    item.activeAssistantId = null;
    item.continuationOf = null;
    item.receipt = null;
    item.consumed = false;
    item.notificationBuffer = [];
    item.engineSessionId = `pocket-${crypto.randomUUID()}`;
    this.terminate(item);
    this.touch(item);
    this.flush(item);
    return this.snapshot(item);
  }

  /**
   * Restore a branch that was archived by an edit/regenerate rewind. The branch
   * currently on screen is archived first, so a restore is itself reversible.
   */
  restoreHistory(id, historyId) {
    const item = this.get(id);
    if (item.status === 'running') throw new ApiError(409, t('请先停止当前任务，再恢复历史记录'));
    const entry = (item.history || []).find(value => value.id === historyId);
    if (!entry || entry.kind !== 'rewind' || !Array.isArray(entry.messages)) {
      throw new ApiError(404, t('找不到可恢复的历史记录'));
    }
    const firstSeq = Math.min(entry.messageSeq || Infinity,
      ...entry.messages.map(message => message.seq || 0).filter(Boolean),
      ...(entry.events || []).map(event => event.seq || 0).filter(Boolean));
    if (!Number.isFinite(firstSeq) || firstSeq <= 0) throw new ApiError(400, t('历史记录不完整'));
    item.history = Array.isArray(item.history) ? item.history : [];
    item.history.push({
      id: crypto.randomUUID(), kind: 'restore', time: Date.now(), reason: 'restore-branch',
      messageSeq: firstSeq,
      messages: (item.messages || []).filter(message => message.seq >= firstSeq),
      events: (item.events || []).filter(event => event.seq >= firstSeq),
    });
    if (item.history.length > 200) item.history.splice(0, item.history.length - 200);
    item.messages = [
      ...(item.messages || []).filter(message => message.seq < firstSeq),
      ...entry.messages.map(message => ({ ...message })),
    ].sort((a, b) => (a.seq || 0) - (b.seq || 0));
    item.events = [
      ...(item.events || []).filter(event => event.seq < firstSeq),
      ...(entry.events || []).map(event => ({ ...event })),
    ].sort((a, b) => (a.seq || 0) - (b.seq || 0));
    item.replayContext = this.replayContext(item.messages, item.events);
    item.status = 'ready';
    item.error = undefined;
    item.receipt = null;
    item.consumed = false;
    item.notificationBuffer = [];
    item.activeAssistantId = null;
    item.continuationOf = null;
    item.engineSessionId = `pocket-${crypto.randomUUID()}`;
    this.terminate(item);
    this.touch(item);
    this.flush(item);
    return this.snapshot(item);
  }

  /** A bounded text summary of completed history for a fresh SDK session. */
  replayContext(messages, events) {
    const lines = ['以下是客户端保留的此前对话，仅用于在重新生成前恢复上下文：'];
    const push = line => {
      if (!line) return;
      if (lines.join('\n').length + line.length > 16000) return;
      lines.push(line);
    };
    for (const message of messages) {
      if (message.role === 'user') push('用户：' + clip(message.text, 4000));
      else if (message.role === 'assistant') push('DSH：' + clip(message.text, 6000));
    }
    for (const event of events) {
      if (event.type === 'tool/call') {
        const command = (() => { try { return JSON.parse(event.data?.arguments || '{}').command || ''; } catch { return ''; } })();
        push('工具调用 ' + (event.data?.name || 'tool') + (command ? '：' + clip(command, 500) : ''));
      }
    }
    return lines.length > 1 ? lines.join('\n') : '';
  }
  get(id) {
    const item = this.sessions.get(id);
    if (!item) throw new ApiError(404, t('会话不存在'));
    return item;
  }
  // Incremental read: an unchanged session costs one small JSON object instead of
  // the full message and event history on every 900 ms poll. `since` is only
  // honoured when it was actually supplied: Number(null) is 0, and a brand new
  // session is at revision 0, so a plain GET used to answer with a stub that had
  // no workspaceId or messages.
  delta(id, since) {
    const item = this.get(id);
    const value = this.snapshot(item);
    if (since !== undefined && Number.isSafeInteger(since) && since === item.revision) {
      return { id, revision: item.revision, unchanged: true };
    }
    return value;
  }
  snapshot(item) {
    const { id, workspaceId, cwd, title, messages, events, seq, status, revision, createdAt, error, starred, metrics, engineSessionId } = item;
    return { id, workspaceId, cwd, title, titleEdited: item.titleEdited === true, messages, events, seq, status,
      revision, createdAt, error, starred: starred === true, metrics, engineSessionId,
      history: item.history || [] };
  }
  list(workspaceId) {
    return [...this.sessions.values()].filter(s => !workspaceId || s.workspaceId === workspaceId)
      .sort((a, b) => Number(Boolean(b.starred)) - Number(Boolean(a.starred)) || b.createdAt - a.createdAt)
      .map(s => ({ ...this.snapshot(s), messages: undefined, events: undefined }));
  }
  save(item) {
    if (item.disposed) return; // A deleted session must never come back on disk.
    writeJson(path.join(this.stateDir, 'chats', `${item.id}.json`), this.snapshot(item));
  }
  cancelSave(item) {
    const pending = this.saves.get(item.id);
    if (!pending) return;
    if (pending.timer) clearTimeout(pending.timer);
    this.saves.delete(item.id);
  }
  // Every assistant message and tool event used to rewrite the whole chat file.
  // Coalesce bursts into one trailing write so a long run stays O(1) per flush.
  touch(item) {
    if (item.disposed) return;
    item.revision++;
    const pending = this.saves.get(item.id);
    if (pending) { pending.dirty = true; return; }
    const entry = { dirty: false, timer: null };
    entry.timer = setTimeout(() => {
      entry.timer = null;
      this.saves.delete(item.id);
      if (item.disposed) return;
      try { this.save(item); } catch { /* A failed flush must not kill the session. */ }
      if (entry.dirty) this.touch(item);
    }, this.options.saveDebounceMs ?? 400);
    entry.timer.unref?.();
    this.saves.set(item.id, entry);
    for (const send of item.listeners) { try { send(this.snapshot(item)); } catch { /* Dropped client. */ } }
  }
  flush(item) {
    if (item.disposed) return;
    const pending = this.saves.get(item.id);
    if (!pending) return;
    this.cancelSave(item);
    try { this.save(item); } catch { /* Ignore: the next touch retries. */ }
  }
  subscribe(item, send) {
    item.listeners.add(send);
    send(this.snapshot(item));
    return () => item.listeners.delete(send);
  }
  fail(item, error) {
    if (item.disposed || item.status === 'stopped' || item.status === 'archived') return;
    this.finishActiveAssistant(item, 'error', 'runtime-error');
    item.status = 'error';
    item.error = this.redact(item, error.message || String(error));
    this.touch(item);
  }
  redact(item, value) {
    let result = String(value);
    if (item.apiKey) result = result.replaceAll(item.apiKey, '[redacted]');
    if (item.phoneToken) result = result.replaceAll(item.phoneToken, '[redacted]');
    return result.slice(-8192);
  }
  request(item, method, params) {
    const id = ++item.requestId;
    const child = item.process;
    if (!child) return Promise.reject(new Error(t('DSH 进程不可用')));
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        item.pending.delete(id);
        reject(new Error(`DSH ${method} 超时。${item.stderr || ''}`));
      }, this.options.timeoutMs ?? 60000);
      item.pending.set(id, { resolve, reject, timer });
      child.stdin.write(JSON.stringify({ jsonrpc: '2.0', id, method, params }) + '\n');
    });
  }
  async start(item, settings) {
    const generationBeforeWait = item.generation;
    if (item.retiring) await item.retiring;
    if (!this.alive(item, generationBeforeWait) || item.status !== 'running') return;
    settings = connectionSettings(settings);
    const binary = this.dshBin();
    if (!binary) throw new ApiError(409, t('尚未安装 DSH，请先在环境页安装引擎'));
    if (process.platform === 'win32' && !this.options.command) throw new ApiError(501, t('此启动器面向 Termux；电脑端仅运行协议测试'));
    const runtime = path.join(this.stateDir, 'runtime');
    if (!this.options.command && path.resolve(binary) === path.join(runtime, 'bin', 'dsh-pocket')) {
      ensureSdkSessionPatch(runtime);
      ensureAttachmentPatch(runtime);
    }
    item.apiKey = settings.apiKey || '';
    item.phoneToken = settings.phone?.token || '';
    item.phonePort = settings.phone?.port || 0;
    item.stderr = '';
    item.notificationBuffer = [];
    item.receipt = null;
    item.consumed = false;
    const home = path.join(this.stateDir, 'dsh-home');
    fs.mkdirSync(home, { recursive: true, mode: 0o700 });
    const env = { ...process.env, DSH_HOME: home };
    // Node falls back to getpwuid() when HOME is missing, and on Android an app uid has
    // no passwd entry, so homedir() answers /data/data — anything resolving ~/.dsh then
    // opens /data/data and fails with EACCES. Set it unconditionally: a bridge started by
    // the app can carry an environment the engine must not inherit.
    env.HOME = path.resolve(this.stateDir, '../../..');
    env.POCKET_API_KEY = item.apiKey;
    env.DEEPSEEK_API_KEY = item.apiKey;
    env.DSH_CONTEXT_WINDOW = String(settings.contextWindow);
    // sdk-minimal reads this as the complete persona. An empty prompt keeps the
    // official default instead of leaking a stale parent-process value.
    const systemPrompt = typeof item.agentPreset?.prompt === 'string' ? item.agentPreset.prompt.trim() : '';
    if (systemPrompt) env.DSH_SYSTEM_PROMPT = systemPrompt;
    else delete env.DSH_SYSTEM_PROMPT;
    if (settings.phone) {
      env.POCKET_RUNTIME = runtime;
      env.POCKET_PHONE_TOKEN = settings.phone.token;
      env.POCKET_PHONE_PORT = String(settings.phone.port);
      env.POCKET_PHONE_VISION = '1';
    }
    const [command, ...args] = this.options.command || [binary, '--profile', this.engineMode];
    args.push('--patch', writeProviderPatch(this.stateDir, item.id, settings));
    args.push('--patch', this.features.writePatch());
    item.connectionSignature = connectionSignature(settings);
    item.featureSignature = this.features.signature();
    item.agentSignature = String(item.agentPreset?.id || 'standard') + ':' + systemPrompt;
    item.engineModeSignature = this.engineMode;
    const child = spawn(command, args, { cwd: item.cwd, env, detached: process.platform !== 'win32', stdio: ['pipe', 'pipe', 'pipe'] });
    // Every handler below is fenced by this generation. A child that is replaced
    // by a later start (or nulled by resume/stop) must not touch session state.
    const generation = ++item.generation;
    const live = () => this.alive(item, generation);
    item.process = child;
    child.stdin.on('error', error => { if (live()) this.fail(item, error); });
    child.stderr.on('data', chunk => { if (live()) item.stderr = this.redact(item, item.stderr + chunk.toString()); });
    child.on('error', error => { if (live()) this.fail(item, error); });
    child.on('exit', (code, signal) => {
      if (!live()) return; // Superseded or deleted: this exit is not news.
      if (item.process === child) item.process = null;
      for (const request of item.pending.values()) {
        clearTimeout(request.timer);
        request.reject(new Error(`DSH 已退出 (${signal || code})。${item.stderr}`));
      }
      item.pending.clear();
      if (!['stopped', 'archived', 'error'].includes(item.status)) this.fail(item, new Error(`DSH 已退出 (${signal || code})。${item.stderr}`));
      item.apiKey = '';
    });
    let bytes = 0;
    const lines = createInterface({ input: child.stdout, crlfDelay: Infinity });
    child.stdout.on('data', chunk => {
      // readline otherwise retains unbounded input if a broken runtime omits newlines.
      if (!live()) return;
      bytes += chunk.length;
      if (bytes > 8 * 1024 * 1024) { this.fail(item, new Error(t('DSH 协议帧超出限制'))); killProcessTree(child); }
      if (chunk.includes(10)) bytes = 0;
    });
    lines.on('line', line => {
      if (!live()) return;
      try {
        const frame = JSON.parse(line);
        if (frame.jsonrpc !== '2.0') throw new Error(t('DSH 返回了未知协议'));
        if (frame.id !== undefined) {
          const pending = item.pending.get(frame.id);
          if (!pending) return;
          clearTimeout(pending.timer); item.pending.delete(frame.id);
          if (frame.error) pending.reject(new Error(frame.error.message || JSON.stringify(frame.error)));
          else pending.resolve(frame.result);
        } else this.notification(item, frame);
      } catch (error) { this.fail(item, new Error(`DSH 协议解析失败：${error.message}`)); killProcessTree(child); }
    });
    const response = await this.request(item, 'initialize', { cwd: item.cwd,
      provider: settings.provider, model: text(settings.model, t('模型名称'), 200), maxTokens: settings.maxTokens ?? 8192,
      contextWindow: settings.contextWindow,
      ...(settings.reasoningEffort ? { reasoningEffort: settings.reasoningEffort } : {}) });
    if (response?.serverInfo?.name !== 'deepseek-harness-sdk-runtime') throw new Error(t('DSH SDK 版本不兼容'));
  }
  phoneFinished(item) {
    fetch('http://127.0.0.1:' + item.phonePort + '/phone', { method: 'POST',
      headers: { Authorization: 'Bearer ' + item.phoneToken, 'Content-Type': 'application/json' },
      body: JSON.stringify({ action: 'finished' }), signal: AbortSignal.timeout(3000) }).catch(() => { /* Control may already be off. */ });
  }
  /** Mark the in-flight answer as interrupted if the runtime stopped without turn/end. */
  finishActiveAssistant(item, status, reason) {
    const id = item.activeAssistantId;
    item.activeAssistantId = null;
    if (!id) return;
    const message = (item.messages || []).find(entry => entry.id === id);
    if (!message || !String(message.text || '').trim()) return;
    message.status = status;
    message.finishReason = reason;
    archiveAssistantVersion(item, message, reason);
  }
  notification(item, frame) {
    const params = frame.params;
    if (!params || params.sessionId !== (item.engineSessionId || item.id)) return; // Child output must not replace the root answer.
    if (frame.method === 'session.metrics') {
      const metrics = readMetrics(params);
      if (metrics && metrics.asOfSeq >= (item.metrics?.asOfSeq ?? -1)) { item.metrics = metrics; this.touch(item); }
      return;
    }
    if (item.status !== 'running') return;
    if (!item.receipt) {
      if (item.notificationBuffer.length >= 10000) throw new Error(t('DSH 回执前事件过多'));
      item.notificationBuffer.push(frame);
      return;
    }
    if (frame.method === 'session.event') {
      const event = params.event;
      if (!event || typeof event.type !== 'string') throw new Error(t('无效的 DSH 事件'));
      if (event.type === 'agent/inbox/spliced' && event.data?.inserted?.some(m => m.id === item.receipt)) item.consumed = true;
      if (!item.consumed) return;
      if (event.type === 'assistant/message') {
        const content = event.data?.message?.content;
        if (!Array.isArray(content)) throw new Error(t('无效的助手消息'));
        const thinking = content
          .filter(c => typeof c.text === 'string' && c.type !== 'text' && /think|reason/i.test(String(c.type)))
          .map(c => c.text).join('\n').trim();
        if (thinking) item.events.push({ type: 'assistant/thinking',
          data: { turn: event.data.turn, step: event.data.step, text: clip(thinking, 8000) },
          time: Date.now(), seq: ++item.seq });
        const value = content.filter(c => c.type === 'text').map(c => c.text).join('');
        if (value) {
          // Continue generation appends to the interrupted answer instead of
          // creating a second assistant bubble. The earlier partial text stays
          // in `versions`, so the full answer and its interrupted stage are both
          // available for later inspection.
          const continuation = item.continuationOf
            ? (item.messages || []).find(entry => entry.id === item.continuationOf && entry.role === 'assistant')
            : null;
          if (continuation) {
            continuation.text = continuation.text && !value.startsWith(continuation.text)
              ? continuation.text + value : value;
            continuation.status = 'streaming';
            continuation.finishReason = '';
            item.activeAssistantId = continuation.id;
            recordVersion(continuation, 'continued');
            this.touch(item);
            return;
          }
          const assistant = { id: crypto.randomUUID(), role: 'assistant', text: value, time: Date.now(),
            seq: ++item.seq, status: 'streaming', finishReason: '', versions: [] };
          recordVersion(assistant, 'answer');
          item.messages.push(assistant);
          item.activeAssistantId = assistant.id;
          // messages had no ceiling at all; a long run grew the snapshot (and every
          // flush) without bound. Keep the tail, which is what the user reads.
          const limit = this.options.maxMessages ?? 500;
          if (item.messages.length > limit) {
            item.messages.splice(0, item.messages.length - limit);
            if (!item.messages.some(entry => entry.id === item.activeAssistantId)) item.activeAssistantId = null;
          }
        }
      }
      if (['tool/call', 'tool/result', 'turn/end', 'assistant/attempt'].includes(event.type)) {
        item.events.push({ type: event.type, data: summarizeEvent(event), time: Date.now(), seq: ++item.seq });
        if (item.events.length > (this.options.maxEvents ?? 300)) item.events.shift();
        if (event.type === 'turn/end') {
          const reason = event.data?.reason || {};
          const status = completionStatus(reason.kind);
          const active = item.activeAssistantId
            ? (item.messages || []).find(entry => entry.id === item.activeAssistantId)
            : null;
          if (active) {
            if (status !== 'complete') {
              this.finishActiveAssistant(item, status,
                reason.kind || reason.message || 'interrupted');
            } else {
              active.status = 'complete';
              active.finishReason = 'completed';
              item.activeAssistantId = null;
              recordVersion(active, 'completed');
            }
          }
          item.continuationOf = null;
          if (reason.kind === 'error') item.error = this.redact(item, JSON.stringify(reason));
        }
      }
      // The turn is over, however it ended. Tell phone control so it can take its
      // notice down and put the app back in front; the app itself may be gone.
      if (event.type === 'turn/end' && item.phoneToken && item.phonePort) this.phoneFinished(item);
      if (event.type === 'assistant/message' || event.type.startsWith('tool/') || event.type === 'turn/end') this.touch(item);
    }
    if (frame.method === 'session.status' && params.status === 'idle' && item.consumed) {
      // If a runtime ends a turn without emitting turn/end, do not leave the
      // partial answer looking complete. Continue remains available.
      if (item.activeAssistantId) this.finishActiveAssistant(item, 'interrupted', 'runtime-idle');
      item.status = item.error ? 'error' : 'ready';
      this.touch(item);
    }
  }
  async prompt(id, body) {
    const item = this.get(id);
    if (body.allowExecution !== true) throw new ApiError(403, t('请先允许此会话执行命令和修改文件'));
    // A chat restored from a previous run is continuable: the engine persists its
    // sessions under DSH_HOME, so resuming hands the history back instead of
    // forcing the user to start over in a new chat.
    if (['stopped', 'error', 'archived'].includes(item.status)) this.resume(item.id);
    if (item.status !== 'ready') throw new ApiError(409, item.status === 'running' ? t('任务仍在运行') : t('此会话当前不可用'));
    text(body.prompt, t('消息'), 100000);
    text(body.model, t('模型名称'), 200);
    const settings = connectionSettings(body);
    if (!settings.apiKey && !this.options.command) throw new ApiError(400, t('请在环境页保存 API Key'));
    // A process holds one model for its whole life and reads its API patch at
    // startup, so a changed connection needs a fresh one. Reaching this line means
    // the chat is idle (the status check above admits only 'ready'), so retiring
    // the old process is invisible: the transcript stays, and the replacement
    // resumes the same engine session.
    const agentPreset = body.agentPreset && typeof body.agentPreset === 'object' ? {
      id: String(body.agentPreset.id || 'standard').slice(0, 80),
      name: String(body.agentPreset.name || '').slice(0, 120),
      prompt: String(body.agentPreset.prompt || '').slice(0, 20000),
    } : { id: 'standard', name: 'Standard', prompt: '' };
    const agentSignature = agentPreset.id + ':' + agentPreset.prompt.trim();
    item.agentPreset = agentPreset;
    if (item.process && (item.connectionSignature !== connectionSignature(settings) ||
      item.featureSignature !== this.features.signature() || item.agentSignature !== agentSignature)) this.terminate(item);
    if (!this.dshBin()) throw new ApiError(409, t('尚未安装 DSH，请先在环境页安装引擎'));
    item.status = 'running';
    item.error = undefined;
    item.receipt = null;
    item.consumed = false;
    item.notificationBuffer = [];
    item.activeAssistantId = null;
    item.continuationOf = typeof body.continueOf === 'string' && body.continueOf ? body.continueOf : null;
    const attachments = messageAttachments(body.attachments);
    if (!item.continuationOf) {
      const userMessage = { id: crypto.randomUUID(), role: 'user', text: body.prompt, time: Date.now(),
        seq: ++item.seq, status: 'complete', attachments, versions: [] };
      recordVersion(userMessage, 'original');
      item.messages.push(userMessage);
      if (!item.titleEdited && item.title === t('新会话')) item.title = body.prompt.slice(0, 40);
    }
    this.touch(item);
    this.flush(item);
    const runId = ++item.runId;
    const live = () => !item.disposed && item.runId === runId;
    // Return a durable enqueue acknowledgement immediately; UI observes the snapshot revision.
    void (async () => {
      try {
        if (!item.process) await this.start(item, body);
        if (!live() || item.status !== 'running') return;
        // Images travel as their own content blocks, which is what the desktop client
        // does when a picture is pasted into the prompt. Anything else is refused here
        // rather than handed to the engine as an unreadable block.
        const attachmentFiles = Array.isArray(body.attachments) ? body.attachments.slice(0, 12) : [];
        const attachmentRefs = attachmentFiles
          .filter(file => typeof file?.path === 'string' && file.path)
          .map(file => ({ name: String(file?.name || 'file'), path: file.path }));
        const basePrompt = item.replayContext ? item.replayContext + '\n\n---\n用户的新消息：\n' + body.prompt : body.prompt;
        const enginePrompt = attachmentRefs.length
          ? basePrompt + '\n\n附件（可读取，格式为 显示名称: 路径）：\n' +
            attachmentRefs.map(file => '- ' + file.name + ': ' + file.path).join('\n')
          : basePrompt;
        const blocks = [{ type: 'text', text: enginePrompt }];
        for (const file of attachmentFiles) {
          const mimeType = String(file?.mimeType || '');
          if (typeof file?.data !== 'string' || !/^image\/(png|jpeg|webp|gif)$/.test(mimeType)) continue;
          if (file.data.length > 6 * 1024 * 1024) throw new ApiError(400, t('图片过大，请压缩后再发送'));
          blocks.push({ type: 'image', data: file.data, mimeType });
        }
        const response = await this.request(item, 'session/prompt', { sessionId: item.engineSessionId || item.id, contentBlocks: blocks });
        if (!live()) return;
        item.replayContext = '';
        item.receipt = text(response?.messageId, t('DSH 消息回执'));
        const buffered = item.notificationBuffer.splice(0);
        for (const frame of buffered) this.notification(item, frame);
      } catch (error) {
        if (!live()) return;
        this.fail(item, error);
        this.terminate(item);
      }
    })();
    return this.snapshot(item);
  }
  /**
   * Continue an interrupted assistant answer in the same durable engine session.
   * The SDK has no dedicated continue RPC, so the same session receives a tiny
   * continuation prompt; the old partial message remains in the transcript and
   * the new answer is linked to it as the next assistant version.
   */
  continue(id, body = {}) {
    const item = this.get(id);
    if (item.status === 'running') throw new ApiError(409, t('任务仍在运行'));
    const last = [...(item.messages || [])].reverse().find(message => message.role === 'assistant');
    if (!last || !String(last.text || '').trim()) throw new ApiError(409, t('没有可继续的模型输出'));
    if (!last.status || last.status === 'complete') throw new ApiError(409, t('模型输出已正常完成'));
    if (!body || body.allowExecution !== true) throw new ApiError(403, t('请先允许此会话执行命令和修改文件'));
    // A stopped runtime has no live handler, but the next prompt resumes the
    // durable session under DSH_HOME. Reuse the normal prompt path with a
    // synthetic continuation instruction and carry the final settings.
    text(body.model, t('模型名称'), 200);
    const settings = connectionSettings(body);
    if (!settings.apiKey && !this.options.command) throw new ApiError(400, t('请在环境页保存 API Key'));
    last.status = last.status || 'interrupted';
    last.finishReason = last.finishReason || 'interrupted';
    archiveAssistantVersion(item, last, 'before-continue');
    const continuation = '请从你上一条被中断的输出结尾处继续生成，不要重复已经输出的内容。';
    return this.prompt(id, { ...body, prompt: continuation, allowExecution: true,
      attachments: [], continueOf: last.id });
  }

  stop(id) {
    const item = this.get(id);
    // Only the answer that belongs to the current run is interrupted. An older
    // completed answer must never be rewritten by stopping a newer empty run.
    this.finishActiveAssistant(item, 'interrupted', 'stopped');
    item.continuationOf = null;
    item.status = 'stopped'; this.touch(item);
    // A stopped run never emits turn/end, so say so directly.
    if (item.phoneToken && item.phonePort) this.phoneFinished(item);
    this.terminate(item);
    this.flush(item);
    return this.snapshot(item);
  }
  // Escalate to SIGKILL for one specific child, captured by value. The old code
  // re-read the mutable item.process inside the timer, so a resume() that
  // replaced the child with a fresh PID got that new process killed instead —
  // and a resume() that nulled it crashed the whole service on a null deref.
  terminate(item) {
    const child = item.process;
    item.generation++; // Retire this child before its exit handler can report.
    item.runId++;
    item.process = null;
    for (const pending of item.pending.values()) {
      clearTimeout(pending.timer);
      pending.reject(new Error(t('DSH 请求已取消')));
    }
    item.pending.clear();
    item.apiKey = '';
    if (!child || !child.pid || child.exitCode !== null || child.signalCode !== null) return;
    // SDK shutdown disposes agents and flushes their JSONL history. Killing an
    // idle runtime immediately can lose the assistant tail after its idle event.
    // Replies from this retired generation are deliberately ignored above.
    if (child.stdin.writable && !child.stdin.destroyed) {
      child.stdin.write(JSON.stringify({ jsonrpc: '2.0', id: ++item.requestId, method: 'shutdown', params: {} }) + '\n',
        error => { if (error) killProcessTree(child); });
    } else killProcessTree(child);
    const escalation = setTimeout(() => {
      try { if (child.exitCode === null && child.signalCode === null) killProcessTree(child, 'SIGKILL'); }
      catch { /* Already reaped. */ }
    }, 2500);
    escalation.unref();
    // Keep the exit barrier even if resume/stop is called again with no child.
    // A replacement must not race the previous process's durable write lease.
    item.retiring = new Promise(resolve => child.once('exit', resolve));
    try { child.once('exit', () => clearTimeout(escalation)); } catch { /* Not an EventEmitter. */ }
  }
  // A stopped session used to be permanently unusable: prompt() demanded 'ready'
  // and start() refused an existing process. Drop the dead process so the next
  // prompt transparently spawns a fresh engine with the same history and cwd.
  resume(id) {
    const item = this.get(id);
    if (item.status === 'running') throw new ApiError(409, t('任务仍在运行'));
    this.terminate(item);
    item.status = 'ready';
    item.error = undefined;
    item.activeAssistantId = null;
    item.continuationOf = null;
    item.receipt = null;
    item.consumed = false;
    item.notificationBuffer = [];
    this.touch(item);
    this.flush(item);
    return this.snapshot(item);
  }
  closeAll() {
    for (const item of this.sessions.values()) {
      if (item.process) this.terminate(item);
      this.flush(item);
      for (const listener of [...item.listeners]) { try { listener(null); } catch { /* Dropped client. */ } }
      item.listeners.clear();
    }
    for (const entry of this.saves.values()) if (entry.timer) clearTimeout(entry.timer);
    this.saves.clear();
  }
}
