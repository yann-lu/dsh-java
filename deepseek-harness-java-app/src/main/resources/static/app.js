'use strict';

/**
 * DSH 控制台测试台（第 09 站）。
 *
 * 纯原生 JS：没有构建链、没有外部依赖。四个区块各自独立：
 *   - 对话（SSE 流式）
 *   - 审批（运行期 + 提交期两个 Tab，轮询刷新）
 *   - 任务（提交表单 + 结果）
 *   - 会话（列表 + 消息回放 + 原始事件）
 * 后续每一站往同一页面追加面板，不推倒重写。
 *
 * 所有服务端文本都通过 textContent 写入 DOM，不使用 innerHTML —— 先避免 XSS，
 * 正式的 Markdown 渲染 + 消毒留给第 15 站。
 */

const $ = (id) => document.getElementById(id);

const state = {
  streaming: false,
  pendingRuntime: [],
  pendingTasks: [],
  sessions: [],
  activeSessionId: null,
  modelSettings: [],
  modelPresets: [],
  workspaces: [],
  terminals: [],
  jobs: [],
  schedules: [],
  plugins: [],
  extensions: null,
  abortController: null,
  lastStreamAt: 0,
  humans: [],
  rooms: [],
  activeRoomId: null,
};

// ── 通用小工具 ───────────────────────────────────────────────

function el(tag, cls, text) {
  const node = document.createElement(tag);
  if (cls) node.className = cls;
  if (text !== undefined && text !== null) node.textContent = String(text);
  return node;
}

function setChatStatus(text) {
  $('chatStatus').textContent = text;
}

async function getJson(url) {
  const res = await fetch(url, { headers: { Accept: 'application/json' } });
  const body = await res.json();
  if (body.code !== '00000') {
    throw new Error(body.info || ('HTTP ' + res.status));
  }
  return body.data;
}

async function postJson(url, payload) {
  const res = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: payload === undefined ? undefined : JSON.stringify(payload),
  });
  const body = await res.json();
  if (body.code !== '00000') {
    throw new Error(body.info || ('HTTP ' + res.status));
  }
  return body.data;
}

async function deleteJson(url) {
  const res = await fetch(url, {
    method: 'DELETE',
    headers: { Accept: 'application/json' },
  });
  const body = await res.json();
  if (body.code !== '00000') {
    throw new Error(body.info || ('HTTP ' + res.status));
  }
  return body.data;
}

// ── 对话区（SSE） ────────────────────────────────────────────

function clearPlaceholder() {
  const placeholder = $('messages').querySelector('.placeholder');
  if (placeholder) placeholder.remove();
}

function scrollMessages() {
  const box = $('messages');
  box.scrollTop = box.scrollHeight;
}

function appendBubble(cls, text) {
  clearPlaceholder();
  const node = el('div', 'bubble ' + cls, text);
  $('messages').appendChild(node);
  scrollMessages();
  return node;
}

function appendUser(text) {
  appendBubble('user', text);
}

function startTurn() {
  clearPlaceholder();
  const root = el('div', 'assistant-turn');
  const turn = { root, textEl: null, reasoningEl: null, cards: new Map(), rawText: '' };
  $('messages').appendChild(root);
  scrollMessages();
  return turn;
}

function renderMarkdownSafe(text) {
  if (!text || !window.marked || !window.DOMPurify) return null;
  try {
    const rawHtml = window.marked.parse(text, { gfm: true, breaks: true });
    return window.DOMPurify.sanitize(rawHtml, { USE_PROFILES: { html: true } });
  } catch (e) {
    return null;
  }
}

function highlightCode(root) {
  if (!root || !window.hljs) return;
  root.querySelectorAll('pre code').forEach((block) => {
    try { window.hljs.highlightElement(block); } catch (e) { /* ignore */ }
  });
}

function renderTurnMarkdown(turn) {
  if (!turn || !turn.rawText || !turn.textEl) return;
  const bubble = turn.textEl.parentElement;
  const safe = renderMarkdownSafe(turn.rawText);
  if (safe === null) return;
  bubble.classList.add('markdown');
  bubble.innerHTML = safe;
  highlightCode(bubble);
}

function appendNote(turn, level, text) {
  const node = el('div', 'bubble note ' + level, text);
  if (turn) {
    turn.root.appendChild(node);
  } else {
    clearPlaceholder();
    $('messages').appendChild(node);
  }
  scrollMessages();
}

function ensureText(turn) {
  if (!turn.textEl) {
    const bubble = el('div', 'bubble assistant');
    turn.textEl = el('span');
    bubble.appendChild(turn.textEl);
    turn.root.appendChild(bubble);
  }
  return turn.textEl;
}

function ensureReasoning(turn) {
  if (!turn.reasoningEl) {
    const details = el('details', 'reasoning');
    details.open = false;
    const summary = el('summary', '', '思考过程');
    const pre = el('pre');
    details.appendChild(summary);
    details.appendChild(pre);
    turn.root.appendChild(details);
    turn.reasoningEl = pre;
  }
  return turn.reasoningEl;
}

function upsertToolCard(turn, data, isResult) {
  const key = data.callId || ('card:' + (data.toolName || 'tool'));
  let card = turn.cards.get(key);
  if (!card) {
    const root = el('div', 'tool-card running');
    const head = el('div', 'tool-card-head');
    const name = el('span', 'tool-name', data.toolName || '工具');
    const status = el('span', 'tool-status', '调用中');
    const meta = el('span', 'tool-meta', '');
    head.appendChild(name);
    head.appendChild(status);
    head.appendChild(meta);
    const args = el('pre', 'tool-args', '');
    const result = el('pre', 'tool-result', '');
    root.appendChild(head);
    root.appendChild(args);
    root.appendChild(result);
    turn.root.appendChild(root);
    card = { root, name, status, meta, args, result };
    turn.cards.set(key, card);
  }
  if (data.toolName) card.name.textContent = data.toolName;
  if (data.arguments) card.args.textContent = typeof data.arguments === 'string'
    ? data.arguments : JSON.stringify(data.arguments, null, 2);

  if (isResult) {
    const err = data.status === 'error';
    card.root.className = 'tool-card ' + (err ? 'error' : 'success');
    card.status.textContent = err ? '失败' : '成功';
    card.meta.textContent = data.durationMs != null ? (data.durationMs + ' ms') : '';
    card.result.textContent = data.result != null ? String(data.result) : '';
  } else if (data.status === 'requires_approval') {
    card.root.className = 'tool-card approval';
    card.status.textContent = '等待审批';
  } else {
    card.root.className = 'tool-card running';
    card.status.textContent = '调用中';
  }
  scrollMessages();
}

function parseSseBlock(raw) {
  let event = 'message';
  const dataLines = [];
  for (const line of raw.split('\n')) {
    if (!line || line.startsWith(':')) continue;
    if (line.startsWith('event:')) {
      event = line.slice(6).trim();
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).replace(/^\s/, ''));
    }
  }
  if (!dataLines.length && event === 'message') return null;
  return { event, dataText: dataLines.join('\n') };
}

function handleSseEvent(event, data, turn) {
  switch (event) {
    case 'meta':
      setChatStatus('已连接 · agentId=' + (data.agentId || ''));
      break;
    case 'chunk':
      turn.rawText = (turn.rawText || '') + (data.content || '');
      ensureText(turn).textContent = turn.rawText;
      scrollMessages();
      break;
    case 'reasoning':
      ensureReasoning(turn).textContent += (data.content || '');
      break;
    case 'step_break':
      upsertToolCard(turn, data, false);
      break;
    case 'tool_result':
      upsertToolCard(turn, data, true);
      break;
    case 'finish':
      setChatStatus('生成结束');
      break;
    case 'done':
      renderTurnMarkdown(turn);
      setChatStatus('完成 · sessionId=' + (data.sessionId || '?') + ' · 消息 ' + (data.messageCount != null ? data.messageCount : '?') + ' 条');
      if (data.error) appendNote(turn, 'error', data.error);
      refreshSessions();
      break;
    case 'error':
      setChatStatus('流式错误');
      appendNote(turn, 'error', data.message || data.error || 'unknown');
      break;
    default:
      break;
  }
}

function handleRawBlock(raw, turn) {
  const parsed = parseSseBlock(raw);
  if (!parsed) return;
  let data = {};
  try {
    data = parsed.dataText ? JSON.parse(parsed.dataText) : {};
  } catch (e) {
    data = { raw: parsed.dataText };
  }
  handleSseEvent(parsed.event, data, turn);
}

async function sendMessage(ev) {
  if (ev) ev.preventDefault();
  if (state.streaming) return;
  const message = $('message').value.trim();
  if (!message) return;

  const payload = { agentId: $('agentId').value.trim() || 'console-1', message };
  const cwd = $('cwd').value.trim();
  if (cwd) payload.cwd = cwd;
  const mode = $('approvalMode').value;
  if (mode) payload.approvalMode = mode;

  state.streaming = true;
  state.lastStreamAt = Date.now();
  state.abortController = new AbortController();
  $('sendBtn').disabled = true;
  $('stopBtn').disabled = false;
  $('message').value = '';
  appendUser(message);
  const turn = startTurn();
  setChatStatus('请求中…');

  try {
    const res = await fetch('/api/agent/stream', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
      body: JSON.stringify(payload),
      signal: state.abortController.signal,
    });
    if (!res.ok) {
      const text = await res.text().catch(() => '');
      throw new Error('HTTP ' + res.status + (text ? ' · ' + text.slice(0, 200) : ''));
    }
    if (!res.body) throw new Error('当前浏览器不支持 ReadableStream');

    const reader = res.body.getReader();
    const decoder = new TextDecoder('utf-8');
    let buffer = '';
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      state.lastStreamAt = Date.now();
      buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');
      let sep;
      while ((sep = buffer.indexOf('\n\n')) >= 0) {
        const raw = buffer.slice(0, sep);
        buffer = buffer.slice(sep + 2);
        handleRawBlock(raw, turn);
      }
    }
    buffer += decoder.decode();
    if (buffer.trim()) handleRawBlock(buffer, turn);
  } catch (err) {
    if (err && err.name === 'AbortError') {
      setChatStatus('已停止');
      appendNote(turn, 'info', '已请求停止本轮；可在「会话」面板回放已产生的部分。');
    } else {
      setChatStatus('请求失败：' + err.message);
      appendNote(turn, 'error', err.message);
    }
  } finally {
    state.streaming = false;
    state.abortController = null;
    $('sendBtn').disabled = false;
    $('stopBtn').disabled = true;
  }
}

async function stopStream() {
  if (!state.streaming) return;
  const agentId = $('agentId').value.trim() || 'console-1';
  setChatStatus('正在停止…');
  try {
    await postJson('/api/agent/' + encodeURIComponent(agentId) + '/cancel', {});
  } catch (err) {
    // 即使取消接口失败，也继续中断前端读取
  }
  if (state.abortController) {
    state.abortController.abort();
  }
}

// ── 顶栏标签页 ───────────────────────────────────────────────

function switchTab(tab) {
  document.querySelectorAll('.tab').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.tab === tab);
  });
  document.querySelectorAll('.panel').forEach((panel) => {
    panel.classList.toggle('active', panel.id === 'panel-' + tab);
  });
  if (tab === 'sessions') refreshSessions();
  if (tab === 'models') refreshModels();
  if (tab === 'workspaces') refreshWorkspaces();
  if (tab === 'terminal') { refreshTerminals(); refreshJobs(); }
  if (tab === 'planning') refreshSchedules();
  if (tab === 'plugins') { refreshPlugins(); refreshExtensions(); }
  if (tab === 'collab') refreshCollab();
}

function switchSubTab(sub) {
  document.querySelectorAll('.sub-tab').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.sub === sub);
  });
  document.querySelectorAll('.sub-panel').forEach((panel) => {
    panel.classList.toggle('active', panel.id === 'sub-' + sub);
  });
}

// ── 审批面板 ─────────────────────────────────────────────────

function updateApprovalBadge() {
  const count = state.pendingRuntime.length + state.pendingTasks.length;
  const badge = $('approvalBadge');
  if (count > 0) {
    badge.hidden = false;
    badge.textContent = String(count);
  } else {
    badge.hidden = true;
  }
}

function renderRuntimeApprovals() {
  const list = $('runtimeList');
  list.textContent = '';
  if (!state.pendingRuntime.length) {
    list.appendChild(el('div', 'empty', '暂无待审批的工具调用'));
    return;
  }
  for (const item of state.pendingRuntime) {
    const card = el('div', 'card pending');
    const title = el('div', 'card-title', item.toolName || '工具');
    title.appendChild(el('span', 'card-meta', item.sessionId || ''));
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta',
      '摘要：' + (item.displayCommand || '-') + ' · 创建于 ' + (item.createdAt || '-')));
    card.appendChild(el('pre', 'card-body', JSON.stringify(item.arguments || {}, null, 2)));

    const actions = el('div', 'card-actions');
    const make = (label, cls, verdict) => {
      const btn = el('button', cls, label);
      btn.addEventListener('click', () => resolveRuntime(item.approvalId, verdict));
      return btn;
    };
    actions.appendChild(make('放行一次', 'btn-allow', 'ALLOW_ONCE'));
    actions.appendChild(make('本会话放行', 'btn-allow', 'ALLOW_SESSION'));
    actions.appendChild(make('拒绝', 'btn-deny', 'DENY'));
    actions.appendChild(make('取消', 'btn-cancel', 'CANCEL'));
    card.appendChild(actions);
    list.appendChild(card);
  }
}

function renderPendingTasks() {
  const list = $('taskList');
  list.textContent = '';
  if (!state.pendingTasks.length) {
    list.appendChild(el('div', 'empty', '暂无待审批的任务'));
    return;
  }
  for (const item of state.pendingTasks) {
    const card = el('div', 'card pending');
    const title = el('div', 'card-title', item.profileCode || '任务');
    title.appendChild(el('span', 'card-meta', (item.enabledTools || []).join(', ')));
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta', 'prompt: ' + (item.prompt || '')));
    card.appendChild(el('div', 'card-meta',
      'sessionId: ' + (item.sessionId || '') + ' · 提交于 ' + (item.submittedAt || '-')));

    const actions = el('div', 'card-actions');
    const approve = el('button', 'btn-allow', '通过并执行');
    approve.addEventListener('click', () => approveTask(item.sessionId));
    actions.appendChild(approve);
    card.appendChild(actions);
    list.appendChild(card);
  }
}

async function resolveRuntime(approvalId, verdict) {
  try {
    await postJson('/api/harness/approvals/' + encodeURIComponent(approvalId) + '/resolve', { verdict });
    await refreshApprovals();
  } catch (err) {
    alert('裁决失败：' + err.message);
  }
}

async function approveTask(sessionId) {
  try {
    const data = await postJson('/api/harness/approvals/' + encodeURIComponent(sessionId) + '/approve');
    showTaskResult(data, '任务审批结果');
    await refreshApprovals();
    await refreshSessions();
  } catch (err) {
    showTaskResult({ sessionId, status: 'FAILED', error: err.message }, '任务审批失败');
  }
}

async function refreshApprovals() {
  try {
    const [runtime, tasks] = await Promise.all([
      getJson('/api/harness/approvals/pending'),
      getJson('/api/harness/tasks/pending'),
    ]);
    state.pendingRuntime = runtime || [];
    state.pendingTasks = tasks || [];
    renderRuntimeApprovals();
    renderPendingTasks();
    updateApprovalBadge();
  } catch (err) {
    // 轮询偶尔失败就保留旧数据，下一轮会补回来
  }
}

// ── 任务面板 ─────────────────────────────────────────────────

function showTaskResult(data, titleText) {
  const box = $('taskResult');
  box.textContent = '';
  if (!data) return;

  const card = el('div', 'card');
  const title = el('div', 'card-title', titleText || '任务结果');
  title.appendChild(el('span', 'status-pill status-' + (data.status || ''), data.status || '-'));
  card.appendChild(title);

  const lines = [];
  if (data.taskId) lines.push('taskId: ' + data.taskId);
  if (data.sessionId) lines.push('sessionId: ' + data.sessionId);
  if (data.enabledTools) lines.push('enabledTools: ' + JSON.stringify(data.enabledTools));
  if (lines.length) card.appendChild(el('div', 'card-meta', lines.join('\n')));
  if (data.content) card.appendChild(el('pre', 'card-body', data.content));
  if (data.error) card.appendChild(el('div', 'card-meta', 'error: ' + data.error));
  if (data.status === 'PENDING_APPROVAL') {
    card.appendChild(el('div', 'card-meta', '→ 到「审批 → 提交期审批」处理这条任务'));
    refreshApprovals();
  }
  box.appendChild(card);
}

async function submitTask(ev) {
  ev.preventDefault();
  const tools = Array.from(document.querySelectorAll('#taskForm .tools input:checked')).map((i) => i.value);
  const payload = {
    profileCode: $('taskProfile').value.trim(),
    prompt: $('taskPrompt').value.trim(),
    workspaceId: $('taskWorkspace').value.trim() || 'default',
    tools,
  };
  $('submitTaskBtn').disabled = true;
  try {
    const data = await postJson('/api/harness/tasks/submit', payload);
    showTaskResult(data, '提交结果');
    await refreshSessions();
  } catch (err) {
    showTaskResult({ status: 'FAILED', error: err.message }, '提交失败');
  } finally {
    $('submitTaskBtn').disabled = false;
  }
}

// ── 会话面板 ─────────────────────────────────────────────────

function renderSessions() {
  const list = $('sessionList');
  list.textContent = '';
  if (!state.sessions.length) {
    list.appendChild(el('div', 'empty', '暂无会话'));
    return;
  }
  for (const item of state.sessions) {
    const card = el('div', 'session-item' + (item.sessionId === state.activeSessionId ? ' active' : ''));
    const title = el('div', 'card-title', item.agentId || '(未知 agentId)');
    title.appendChild(el('span', 'card-meta', '消息 ' + item.messageCount + ' · 事件 ' + item.eventCount));
    card.appendChild(title);
    card.appendChild(el('div', 'session-id', item.sessionId));
    card.appendChild(el('div', 'card-meta', 'cwd: ' + (item.cwd || '-') + ' · ' + (item.createdAt || '')));
    card.addEventListener('click', () => loadSession(item.sessionId));
    list.appendChild(card);
  }
}

async function loadSession(sessionId) {
  state.activeSessionId = sessionId;
  renderSessions();
  const detail = $('sessionDetail');
  detail.textContent = '';
  detail.appendChild(el('div', 'empty', '加载中…'));
  try {
    const [messages, events] = await Promise.all([
      getJson('/api/harness/console/sessions/' + encodeURIComponent(sessionId) + '/messages'),
      getJson('/api/harness/console/sessions/' + encodeURIComponent(sessionId) + '/events?afterSeq=0'),
    ]);
    renderSessionDetail(sessionId, messages || [], events || []);
  } catch (err) {
    detail.textContent = '';
    detail.appendChild(el('div', 'empty', '加载失败：' + err.message));
  }
}

function renderSessionDetail(sessionId, messages, events) {
  const detail = $('sessionDetail');
  detail.textContent = '';
  const header = el('div', 'card-meta');
  header.appendChild(document.createTextNode('会话消息（整段历史，含被压缩原文）'));
  const continueBtn = el('button', 'ghost', '用此会话继续对话');
  continueBtn.style.marginLeft = '8px';
  continueBtn.addEventListener('click', () => {
    const found = state.sessions.find((s) => s.sessionId === sessionId);
    if (found) {
      if (found.agentId) $('agentId').value = found.agentId;
      if (found.cwd) $('cwd').value = found.cwd;
    }
    switchTab('approvals');
  });
  header.appendChild(continueBtn);
  detail.appendChild(header);

  if (!messages.length) {
    detail.appendChild(el('div', 'empty', '这条会话还没有消息'));
  }
  for (const msg of messages) {
    const role = msg.role || 'unknown';
    const block = el('div', 'replay-msg role-' + role);
    let tag = role + (msg.turn ? (' · turn ' + msg.turn) : '');
    if (msg.toolName) tag += ' · ' + msg.toolName;
    if (msg.isError) tag += ' · 失败';
    block.appendChild(el('div', 'role-tag', tag));
    let text = msg.content || '';
    if (msg.toolCalls && msg.toolCalls.length) {
      const calls = msg.toolCalls.map((c) => c.toolName + ' ' + (c.arguments || '')).join(' ; ');
      text = (text ? text + '\n' : '') + '[调用] ' + calls;
    }
    if (msg.role === 'assistant' && !msg.toolName) {
      const safe = renderMarkdownSafe(text);
      if (safe !== null) {
        const md = el('div', 'markdown');
        md.innerHTML = safe;
        highlightCode(md);
        block.appendChild(md);
      } else {
        block.appendChild(el('div', '', text));
      }
    } else {
      block.appendChild(el('div', '', text));
    }
    if (msg.role === 'tool' && msg.durationMs != null) {
      block.appendChild(el('div', 'role-tag', '耗时 ' + msg.durationMs + ' ms'));
    }
    detail.appendChild(block);
  }

  const details = el('details');
  const summary = el('summary', '', '原始事件（' + events.length + ' 条）');
  details.appendChild(summary);
  const table = el('table', 'events-table');
  const head = el('tr');
  head.appendChild(el('th', '', 'seq'));
  head.appendChild(el('th', '', 'type'));
  head.appendChild(el('th', '', 'surface'));
  head.appendChild(el('th', '', 'payload'));
  table.appendChild(head);
  for (const ev of events) {
    const row = el('tr');
    row.appendChild(el('td', '', ev.seq));
    row.appendChild(el('td', '', ev.type));
    row.appendChild(el('td', '', ev.surface ? '是' : '-'));
    const payloadCell = el('td', 'payload', ev.payload || '');
    payloadCell.title = ev.payload || '';
    row.appendChild(payloadCell);
    table.appendChild(row);
  }
  details.appendChild(table);
  detail.appendChild(details);
}

async function refreshSessions() {
  try {
    const list = await getJson('/api/harness/console/sessions?limit=50');
    state.sessions = list || [];
    renderSessions();
  } catch (err) {
    // 面板未激活或服务暂不可用：忽略
  }
}

// ── 模型设置面板（第 10 站） ─────────────────────────────────

function setModelHint(text, cls) {
  const hint = $('modelFormHint');
  hint.textContent = text || '';
  hint.className = 'hint' + (cls ? ' ' + cls : '');
}

function renderModelPresets() {
  const select = $('modelPreset');
  select.textContent = '';
  select.appendChild(el('option', '', '— 手动填写 —'));
  for (const preset of state.modelPresets) {
    const option = el('option', '', preset.displayName + '（' + preset.id + '）');
    option.value = preset.id;
    select.appendChild(option);
  }
}

function fillModelSuggestions(models) {
  const datalist = $('modelSuggestions');
  datalist.textContent = '';
  for (const model of models || []) {
    const option = document.createElement('option');
    option.value = model;
    datalist.appendChild(option);
  }
}

function applyPreset(presetId) {
  const preset = state.modelPresets.find((p) => p.id === presetId);
  if (!preset) return;
  if (!$('modelChannelCode').value.trim()) $('modelChannelCode').value = preset.id;
  $('modelProviderCode').value = preset.id;
  $('modelDisplayName').value = preset.displayName;
  $('modelProtocol').value = preset.protocol;
  $('modelBaseUrl').value = preset.baseUrl || '';
  if (!$('modelCode').value.trim() && preset.modelSuggestions && preset.modelSuggestions.length) {
    $('modelCode').value = preset.modelSuggestions[0];
  }
  fillModelSuggestions(preset.modelSuggestions || []);
  setModelHint('已按模板填充，可按需修改后保存');
}

function renderModels() {
  const list = $('modelList');
  list.textContent = '';
  if (!state.modelSettings.length) {
    list.appendChild(el('div', 'empty', '还没有保存任何模型渠道，使用下方表单新增'));
    return;
  }
  for (const item of state.modelSettings) {
    const card = el('div', 'card' + (item.active ? ' pending' : ''));
    const title = el('div', 'card-title');
    title.appendChild(el('span', '', item.displayName || item.channelCode));
    title.appendChild(el('span', 'model-id', item.channelCode));
    if (item.active) {
      title.appendChild(el('span', 'status-pill model-active-badge', '当前生效'));
    } else if (!item.enabled) {
      title.appendChild(el('span', 'status-pill model-disabled-badge', '未启用'));
    }
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta',
      'provider: ' + (item.providerCode || '-') + ' · model: ' + (item.modelCode || '-')
      + ' · protocol: ' + (item.protocol || '-')));
    card.appendChild(el('div', 'card-meta',
      'baseUrl: ' + (item.baseUrl || '(空，走模板兜底)') + ' · apiKeyRef: ' + (item.apiKeyRef || '(空)')));
    const actions = el('div', 'card-actions');
    if (item.enabled && !item.active) {
      const activateBtn = el('button', 'btn-allow', '激活');
      activateBtn.addEventListener('click', () => activateModel(item.channelCode));
      actions.appendChild(activateBtn);
    }
    const editBtn = el('button', 'btn-cancel', '填入编辑');
    editBtn.addEventListener('click', () => editModel(item));
    actions.appendChild(editBtn);
    const deleteBtn = el('button', 'btn-deny', '删除');
    deleteBtn.addEventListener('click', () => deleteModel(item.channelCode));
    actions.appendChild(deleteBtn);
    card.appendChild(actions);
    list.appendChild(card);
  }
}

function editModel(item) {
  $('modelPreset').value = '';
  $('modelChannelCode').value = item.channelCode || '';
  $('modelProviderCode').value = item.providerCode || '';
  $('modelDisplayName').value = item.displayName || '';
  $('modelProtocol').value = item.protocol || 'openai';
  $('modelBaseUrl').value = item.baseUrl || '';
  $('modelApiKeyRef').value = item.apiKeyRef || '';
  $('modelCode').value = item.modelCode || '';
  $('modelEnabled').checked = !!item.enabled;
  setModelHint('正在编辑 ' + item.channelCode + '，修改后点击保存');
}

async function saveModel(ev) {
  ev.preventDefault();
  const payload = {
    channelCode: $('modelChannelCode').value.trim(),
    displayName: $('modelDisplayName').value.trim() || undefined,
    providerCode: $('modelProviderCode').value.trim(),
    modelCode: $('modelCode').value.trim(),
    baseUrl: $('modelBaseUrl').value.trim() || undefined,
    apiKeyRef: $('modelApiKeyRef').value.trim() || undefined,
    protocol: $('modelProtocol').value,
    enabled: $('modelEnabled').checked,
  };
  $('saveModelBtn').disabled = true;
  try {
    const saved = await postJson('/api/harness/settings/models', payload);
    setModelHint('已保存渠道 ' + saved.channelCode + (saved.active ? '（当前生效）' : ''), 'ok');
    await refreshModels();
  } catch (err) {
    setModelHint('保存失败：' + err.message, 'error');
  } finally {
    $('saveModelBtn').disabled = false;
  }
}

async function activateModel(channelCode) {
  try {
    await postJson('/api/harness/settings/models/active', { channelCode });
    setModelHint('已切换到渠道 ' + channelCode + '，下一轮对话生效', 'ok');
    await refreshModels();
  } catch (err) {
    setModelHint('激活失败：' + err.message, 'error');
  }
}

async function deleteModel(channelCode) {
  if (!window.confirm('确认删除模型渠道 ' + channelCode + '？')) return;
  try {
    await deleteJson('/api/harness/settings/models/' + encodeURIComponent(channelCode));
    setModelHint('已删除渠道 ' + channelCode, 'ok');
    await refreshModels();
  } catch (err) {
    setModelHint('删除失败：' + err.message, 'error');
  }
}

async function discoverModels() {
  const payload = {
    baseUrl: $('modelBaseUrl').value.trim(),
    apiKeyRef: $('modelApiKeyRef').value.trim() || undefined,
    protocol: $('modelProtocol').value,
  };
  $('discoverModelsBtn').disabled = true;
  try {
    const models = await postJson('/api/harness/settings/models/discover', payload);
    const list = Array.isArray(models) ? models : [];
    fillModelSuggestions(list);
    if (list.length && !$('modelCode').value.trim()) $('modelCode').value = list[0];
    setModelHint('发现 ' + list.length + ' 个模型，可从 modelCode 下拉选择'
      + (list.length ? '（' + list.slice(0, 5).join('、') + (list.length > 5 ? '…' : '') + '）' : ''), 'ok');
  } catch (err) {
    setModelHint('发现失败：' + err.message + '（已保存的渠道配置保持不变）', 'error');
  } finally {
    $('discoverModelsBtn').disabled = false;
  }
}

async function refreshModels() {
  try {
    const [settings, presets] = await Promise.all([
      getJson('/api/harness/settings/models'),
      state.modelPresets.length
        ? Promise.resolve(state.modelPresets)
        : getJson('/api/harness/channels/presets'),
    ]);
    state.modelSettings = settings || [];
    state.modelPresets = presets || [];
    renderModelPresets();
    renderModels();
  } catch (err) {
    setModelHint('加载模型设置失败：' + err.message, 'error');
  }
}

// ── 工作区面板（第 11 站） ────────────────────────────────────

function setHint(id, text, cls) {
  const hint = $(id);
  if (!hint) return;
  hint.textContent = text || '';
  hint.className = 'hint' + (cls ? ' ' + cls : '');
}

function renderWorkspaces() {
  const list = $('workspaceList');
  list.textContent = '';
  if (!state.workspaces.length) {
    list.appendChild(el('div', 'empty', '还没有工作区，使用下方表单创建'));
    return;
  }
  state.workspaces.forEach((ws, index) => {
    const card = el('div', 'card');
    const title = el('div', 'card-title');
    title.appendChild(el('span', '', ws.name));
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta', ws.path));
    const actions = el('div', 'card-actions');
    const up = el('button', 'btn-cancel', '上移');
    up.disabled = index === 0;
    up.addEventListener('click', () => moveWorkspace(index, -1));
    actions.appendChild(up);
    const down = el('button', 'btn-cancel', '下移');
    down.disabled = index === state.workspaces.length - 1;
    down.addEventListener('click', () => moveWorkspace(index, 1));
    actions.appendChild(down);
    const useBtn = el('button', 'btn-allow', '填入终端 cwd');
    useBtn.addEventListener('click', () => { $('terminalCwd').value = ws.path; switchTab('terminal'); });
    actions.appendChild(useBtn);
    const del = el('button', 'btn-deny', '删除');
    del.addEventListener('click', () => deleteWorkspace(ws.name));
    actions.appendChild(del);
    card.appendChild(actions);
    list.appendChild(card);
  });
}

async function refreshWorkspaces() {
  try {
    const list = await getJson('/api/agent/workspaces');
    state.workspaces = list || [];
    renderWorkspaces();
  } catch (err) {
    setHint('workspaceHint', '加载工作区失败：' + err.message, 'error');
  }
}

async function createWorkspace(ev) {
  ev.preventDefault();
  const payload = { name: $('workspaceName').value.trim() };
  const path = $('workspacePath').value.trim();
  if (path) payload.path = path;
  $('saveWorkspaceBtn').disabled = true;
  try {
    const list = await postJson('/api/agent/workspaces', payload);
    state.workspaces = list || [];
    renderWorkspaces();
    setHint('workspaceHint', '已创建/刷新工作区列表', 'ok');
  } catch (err) {
    setHint('workspaceHint', '创建失败：' + err.message, 'error');
  } finally {
    $('saveWorkspaceBtn').disabled = false;
  }
}

async function moveWorkspace(index, delta) {
  const names = state.workspaces.map((w) => w.name);
  const target = index + delta;
  if (target < 0 || target >= names.length) return;
  [names[index], names[target]] = [names[target], names[index]];
  try {
    const res = await fetch('/api/agent/workspaces/order', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify({ order: names }),
    });
    const body = await res.json();
    if (body.code !== '00000') throw new Error(body.info || '排序失败');
    state.workspaces = body.data || [];
    renderWorkspaces();
  } catch (err) {
    setHint('workspaceHint', '排序失败：' + err.message, 'error');
  }
}

async function deleteWorkspace(name) {
  if (!window.confirm('确认删除工作区 ' + name + '（会删除其目录）？')) return;
  try {
    const list = await deleteJson('/api/agent/workspaces/' + encodeURIComponent(name));
    state.workspaces = list || [];
    renderWorkspaces();
    setHint('workspaceHint', '已删除工作区 ' + name, 'ok');
  } catch (err) {
    setHint('workspaceHint', '删除失败：' + err.message, 'error');
  }
}

// ── 终端与后台 Job 面板（第 11 站） ───────────────────────────

function renderTerminals() {
  const list = $('terminalList');
  list.textContent = '';
  if (!state.terminals.length) {
    list.appendChild(el('div', 'empty', '还没有终端会话'));
    return;
  }
  for (const item of state.terminals) {
    const card = el('div', 'card');
    const title = el('div', 'card-title');
    title.appendChild(el('span', '', item.name || 'terminal'));
    title.appendChild(el('span', 'model-id', item.sessionId));
    title.appendChild(el('span', 'status-pill', item.status));
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta',
      'cwd: ' + (item.cwd || '-') + ' · outputChars: ' + item.outputChars
      + (item.exitCode != null ? ' · exitCode: ' + item.exitCode : '')));
    if (item.lastMessage) card.appendChild(el('div', 'card-meta', '最近输出：' + item.lastMessage.slice(-160)));
    const actions = el('div', 'card-actions');
    const pick = el('button', 'btn-allow', '选中');
    pick.addEventListener('click', () => {
      $('terminalSessionId').value = item.sessionId;
      setHint('terminalHint', '已选中会话 ' + item.sessionId);
    });
    actions.appendChild(pick);
    const closeBtn = el('button', 'btn-deny', '关闭');
    closeBtn.addEventListener('click', () => closeTerminal(item.sessionId));
    actions.appendChild(closeBtn);
    card.appendChild(actions);
    list.appendChild(card);
  }
}

async function refreshTerminals() {
  try {
    const list = await getJson('/api/harness/terminal/sessions');
    state.terminals = list || [];
    renderTerminals();
  } catch (err) {
    setHint('terminalHint', '加载终端失败：' + err.message, 'error');
  }
}

async function openTerminal(ev) {
  ev.preventDefault();
  const payload = {};
  const name = $('terminalName').value.trim();
  const cwd = $('terminalCwd').value.trim();
  if (name) payload.name = name;
  if (cwd) payload.cwd = cwd;
  $('openTerminalBtn').disabled = true;
  try {
    const snap = await postJson('/api/harness/terminal/sessions', payload);
    $('terminalSessionId').value = snap.sessionId;
    setHint('terminalHint', '已打开终端会话 ' + snap.sessionId + '（cwd=' + snap.cwd + '）', 'ok');
    await refreshTerminals();
  } catch (err) {
    setHint('terminalHint', '打开失败：' + err.message, 'error');
  } finally {
    $('openTerminalBtn').disabled = false;
  }
}

function currentTerminalSessionId() {
  const id = $('terminalSessionId').value.trim();
  if (!id) throw new Error('请先选择或打开一个终端会话');
  return id;
}

async function sendTerminal(ev) {
  if (ev) ev.preventDefault();
  try {
    const id = currentTerminalSessionId();
    const command = $('terminalCommand').value;
    if (!command.trim()) throw new Error('请输入命令');
    const res = await postJson('/api/harness/terminal/sessions/' + encodeURIComponent(id) + '/send',
      { command });
    $('terminalOutput').textContent =
      '[' + res.status + '] completed=' + res.completed + ' durationMs=' + res.durationMs + '\n' + (res.output || '');
    await refreshTerminals();
  } catch (err) {
    setHint('terminalHint', '发送失败：' + err.message, 'error');
  }
}

async function readTerminal() {
  try {
    const id = currentTerminalSessionId();
    const res = await getJson('/api/harness/terminal/sessions/' + encodeURIComponent(id) + '/read?maxChars=8000');
    $('terminalOutput').textContent = '[' + res.status + '] truncated=' + res.truncated + '\n' + (res.content || '');
  } catch (err) {
    setHint('terminalHint', '读取失败：' + err.message, 'error');
  }
}

async function closeTerminal(sessionId) {
  const id = sessionId || $('terminalSessionId').value.trim();
  if (!id) {
    setHint('terminalHint', '请先选择会话', 'error');
    return;
  }
  try {
    const snap = await postJson('/api/harness/terminal/sessions/' + encodeURIComponent(id) + '/close');
    setHint('terminalHint', '已关闭终端会话 ' + snap.sessionId, 'ok');
    await refreshTerminals();
  } catch (err) {
    setHint('terminalHint', '关闭失败：' + err.message, 'error');
  }
}

function renderJobs() {
  const list = $('jobList');
  list.textContent = '';
  if (!state.jobs.length) {
    list.appendChild(el('div', 'empty', '暂无后台任务'));
    return;
  }
  for (const job of state.jobs) {
    const card = el('div', 'card' + (job.status === 'RUNNING' ? ' pending' : ''));
    const title = el('div', 'card-title');
    title.appendChild(el('span', '', job.label || job.id));
    title.appendChild(el('span', 'model-id', job.id));
    title.appendChild(el('span', 'status-pill status-' + job.status, job.status));
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta',
      'kind: ' + job.kind + ' · session: ' + (job.ownerSessionId || '-')
      + (job.detail ? ' · ' + job.detail : '')));
    const actions = el('div', 'card-actions');
    const view = el('button', 'btn-cancel', '看输出');
    view.addEventListener('click', () => {
      const out = job.output || '';
      $('jobOutput').textContent = '[' + job.status + '] ' + (job.detail || '') + '\n' + out.slice(0, 8000);
    });
    actions.appendChild(view);
    if (job.status === 'RUNNING') {
      const kill = el('button', 'btn-deny', '终止');
      kill.addEventListener('click', () => killJob(job.id));
      actions.appendChild(kill);
    }
    card.appendChild(actions);
    list.appendChild(card);
  }
}

async function refreshJobs() {
  try {
    const list = await getJson('/api/harness/jobs');
    state.jobs = list || [];
    renderJobs();
  } catch (err) {
    // 面板未激活或服务暂不可用：忽略
  }
}

async function killJob(jobId) {
  try {
    await postJson('/api/harness/jobs/' + encodeURIComponent(jobId) + '/kill');
    await refreshJobs();
  } catch (err) {
    $('jobOutput').textContent = '终止失败：' + err.message;
  }
}

// ── 规划面板（第 12 站） ─────────────────────────────────────

function planningSessionId() {
  const id = $('planSessionId').value.trim();
  if (!id) throw new Error('请先填写 sessionId');
  return id;
}

async function queryGoal() {
  try {
    const sessionId = planningSessionId();
    const data = await getJson('/api/harness/goals/' + encodeURIComponent(sessionId));
    $('goalBox').textContent = JSON.stringify(data, null, 2);
  } catch (err) {
    setHint('goalHint', '查询目标失败：' + err.message, 'error');
  }
}

async function submitGoal(ev) {
  ev.preventDefault();
  try {
    const sessionId = planningSessionId();
    const payload = { action: $('goalAction').value };
    if ($('goalTitle').value.trim()) payload.title = $('goalTitle').value.trim();
    if ($('goalDescription').value.trim()) payload.description = $('goalDescription').value.trim();
    if ($('goalBlockedReason').value.trim()) payload.blockedReason = $('goalBlockedReason').value.trim();
    const maxRounds = $('goalMaxRounds').value.trim();
    if (maxRounds) payload.maxRounds = Number(maxRounds);
    const data = await postJson('/api/harness/goals/' + encodeURIComponent(sessionId), payload);
    $('goalBox').textContent = JSON.stringify(data, null, 2);
    setHint('goalHint', '目标命令已提交', 'ok');
  } catch (err) {
    setHint('goalHint', '提交目标失败：' + err.message, 'error');
  }
}

async function queryTodos() {
  try {
    const sessionId = planningSessionId();
    const data = await getJson('/api/harness/todos/' + encodeURIComponent(sessionId));
    $('todoBox').textContent = JSON.stringify(data, null, 2);
  } catch (err) {
    setHint('planHint', '查询待办失败：' + err.message, 'error');
  }
}

async function enterPlanMode() {
  try {
    const agentId = $('planAgentId').value.trim();
    if (!agentId) throw new Error('agentId 不能为空');
    const data = await postJson('/api/harness/plan/enter', { agentId });
    $('planSessionId').value = data.sessionId || $('planSessionId').value;
    setHint('planHint', '已进入计划模式：' + JSON.stringify(data), 'ok');
  } catch (err) {
    setHint('planHint', '进入计划模式失败：' + err.message, 'error');
  }
}

async function queryPlanState() {
  try {
    const agentId = $('planAgentId').value.trim();
    if (!agentId) throw new Error('agentId 不能为空');
    const data = await getJson('/api/harness/plan/' + encodeURIComponent(agentId));
    $('planSessionId').value = data.sessionId || $('planSessionId').value;
    setHint('planHint', '计划模式状态：' + JSON.stringify(data), 'ok');
  } catch (err) {
    setHint('planHint', '查询计划模式失败：' + err.message, 'error');
  }
}

async function runWorkflow(ev) {
  ev.preventDefault();
  const prompt = $('workflowPrompt').value.trim();
  if (!prompt) return;
  const out = $('workflowOutput');
  out.textContent = '';
  $('workflowRunBtn').disabled = true;
  try {
    const res = await fetch('/api/workflow/stream', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
      body: JSON.stringify({ prompt }),
    });
    if (!res.ok || !res.body) throw new Error('HTTP ' + res.status);
    const reader = res.body.getReader();
    const decoder = new TextDecoder('utf-8');
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      out.textContent += decoder.decode(value, { stream: true });
    }
    out.textContent += decoder.decode();
  } catch (err) {
    out.textContent += '\n[错误] ' + err.message;
  } finally {
    $('workflowRunBtn').disabled = false;
  }
}

function renderSchedules() {
  const list = $('scheduleList');
  list.textContent = '';
  if (!state.schedules.length) {
    list.appendChild(el('div', 'empty', '暂无提醒'));
    return;
  }
  for (const view of state.schedules) {
    const record = view.record || {};
    const card = el('div', 'card');
    const title = el('div', 'card-title');
    title.appendChild(el('span', '', record.prompt || record.id));
    title.appendChild(el('span', 'model-id', record.id));
    title.appendChild(el('span', 'status-pill', view.state));
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta',
      'kind: ' + record.kind + ' · at: ' + record.scheduledAt + ' · every: ' + (record.everySeconds || '-')));
    const actions = el('div', 'card-actions');
    const del = el('button', 'btn-deny', '删除');
    del.addEventListener('click', () => deleteSchedule(record.id));
    actions.appendChild(del);
    card.appendChild(actions);
    list.appendChild(card);
  }
}

async function refreshSchedules() {
  const sessionId = $('planSessionId').value.trim();
  if (!sessionId) {
    state.schedules = [];
    renderSchedules();
    return;
  }
  try {
    const list = await getJson('/api/harness/schedules?sessionId=' + encodeURIComponent(sessionId));
    state.schedules = list || [];
    renderSchedules();
  } catch (err) {
    setHint('scheduleHint', '加载提醒失败：' + err.message, 'error');
  }
}

async function createSchedule(ev) {
  ev.preventDefault();
  try {
    const sessionId = planningSessionId();
    const payload = { sessionId, prompt: $('schedulePrompt').value.trim() };
    if ($('scheduleEvery').value.trim()) payload.everySeconds = Number($('scheduleEvery').value);
    else payload.afterSeconds = Number($('scheduleAfter').value || 60);
    await postJson('/api/harness/schedules', payload);
    setHint('scheduleHint', '已创建提醒', 'ok');
    await refreshSchedules();
  } catch (err) {
    setHint('scheduleHint', '创建失败：' + err.message, 'error');
  }
}

async function deleteSchedule(id) {
  try {
    const sessionId = planningSessionId();
    await deleteJson('/api/harness/schedules/' + encodeURIComponent(sessionId) + '/' + encodeURIComponent(id));
    await refreshSchedules();
  } catch (err) {
    setHint('scheduleHint', '删除失败：' + err.message, 'error');
  }
}

// ── 插件面板（第 13 站） ─────────────────────────────────────

function renderPlugins() {
  const list = $('pluginList');
  list.textContent = '';
  if (!state.plugins.length) {
    list.appendChild(el('div', 'empty', '还没有安装插件'));
    return;
  }
  for (const item of state.plugins) {
    const card = el('div', 'card' + (item.status === 'ACTIVE' ? ' pending' : ''));
    const title = el('div', 'card-title');
    title.appendChild(el('span', '', item.displayName || item.pluginId));
    title.appendChild(el('span', 'model-id', item.pluginId));
    title.appendChild(el('span', 'status-pill', item.status));
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta',
      'runtime: ' + item.runtimeType + ' · version: ' + item.pluginVersion
      + ' · source: ' + item.sourcePath));
    card.appendChild(el('div', 'card-meta',
      'tools: ' + ((item.tools && item.tools.length) ? item.tools.join(', ') : '(无)')));
    const actions = el('div', 'card-actions');
    const addBtn = (label, cls, action) => {
      const btn = el('button', cls, label);
      btn.addEventListener('click', () => pluginAction(item.pluginId, action));
      actions.appendChild(btn);
    };
    if (item.status === 'REGISTERED' || item.status === 'DISABLED') addBtn('激活', 'btn-allow', 'activate');
    if (item.status === 'ACTIVE') {
      addBtn('运行', 'btn-allow', 'run');
      addBtn('热重载', 'btn-cancel', 'reload');
      addBtn('停用', 'btn-cancel', 'disable');
    }
    if (item.status !== 'ACTIVE') addBtn('启用', 'btn-cancel', 'enable');
    addBtn('卸载', 'btn-deny', 'uninstall');
    card.appendChild(actions);
    list.appendChild(card);
  }
}

async function refreshPlugins() {
  try {
    const list = await getJson('/api/harness/plugins/inventory');
    state.plugins = list || [];
    renderPlugins();
  } catch (err) {
    setHint('pluginHint', '加载插件失败：' + err.message, 'error');
  }
}

async function installPlugin(ev) {
  ev.preventDefault();
  const payload = {
    pluginId: $('pluginId').value.trim(),
    displayName: $('pluginDisplayName').value.trim() || undefined,
    pluginVersion: $('pluginVersion').value.trim() || undefined,
    runtimeType: $('pluginRuntimeType').value,
    sourcePath: $('pluginSourcePath').value.trim(),
    entrypoint: $('pluginEntrypoint').value.trim() || undefined,
  };
  $('pluginInstallBtn').disabled = true;
  try {
    const saved = await postJson('/api/harness/plugins/install', payload);
    setHint('pluginHint', '已安装插件 ' + saved.pluginId + '（状态 ' + saved.status + '）', 'ok');
    await refreshPlugins();
  } catch (err) {
    setHint('pluginHint', '安装失败：' + err.message, 'error');
  } finally {
    $('pluginInstallBtn').disabled = false;
  }
}

async function pluginAction(pluginId, action) {
  try {
    if (action === 'activate' || action === 'run' || action === 'enable') {
      // enable 走 /enable，其余走 /activate 或 /run
      const url = action === 'run' ? '/api/harness/plugins/run'
        : (action === 'enable' ? '/api/harness/plugins/' + encodeURIComponent(pluginId) + '/enable'
          : '/api/harness/plugins/activate');
      const body = action === 'run' || action === 'activate' ? { pluginId } : undefined;
      const data = await postJson(url, body);
      setHint('pluginHint', pluginId + ' → ' + data.status + '：' + (data.message || ''), 'ok');
    } else {
      const data = await postJson('/api/harness/plugins/' + encodeURIComponent(pluginId) + '/' + action);
      setHint('pluginHint', pluginId + ' → ' + data.status + '：' + (data.message || ''), 'ok');
    }
    await refreshPlugins();
  } catch (err) {
    setHint('pluginHint', pluginId + ' ' + action + ' 失败：' + err.message, 'error');
  }
}

// ── 扩展管理（第 14 站：MCP / Skills / Node）──────────────────

function renderExtensions() {
  const list = $('extensionList');
  list.textContent = '';
  const data = state.extensions;
  if (!data) {
    list.appendChild(el('div', 'empty', '尚未加载扩展清单'));
    return;
  }
  const section = (title, items, renderItem) => {
    const card = el('div', 'card');
    const head = el('div', 'card-title');
    head.appendChild(el('span', '', title + ' (' + items.length + ')'));
    card.appendChild(head);
    if (!items.length) {
      card.appendChild(el('div', 'card-meta', '暂无'));
    }
    for (const item of items) card.appendChild(renderItem(item));
    list.appendChild(card);
  };
  section('MCP Servers', data.mcpServers || [], (s) => {
    const row = el('div', 'card-meta');
    row.textContent = (s.name || '?') + ' · ' + (s.transport || '?')
      + ' · connected=' + s.connected + ' · tools=' + ((s.tools || []).join(', ') || '-');
    const btn = el('button', 'ghost', '移除');
    btn.style.marginLeft = '6px';
    btn.addEventListener('click', () => removeMcp(s.name));
    row.appendChild(btn);
    return row;
  });
  section('Skills', data.skills || [], (s) => el('div', 'card-meta',
    (s.name || '?') + ' · ' + (s.description || '') + ' · ' + (s.path || '')));
  section('Subagents', data.subagents || [], (s) => el('div', 'card-meta',
    (s.name || '?') + ' · ' + (s.provider || '?') + ' · enabled=' + (s.enabled ?? true)));
  section('Nodes', data.nodePlugins || [], (s) => el('div', 'card-meta',
    (s.pluginId || '?') + ' · ' + (s.status || '?')));
}

async function refreshExtensions() {
  try {
    state.extensions = await getJson('/api/harness/extensions/inventory');
    renderExtensions();
  } catch (err) {
    setHint('extensionHint', '加载扩展清单失败：' + err.message, 'error');
  }
}

async function connectMcp(ev) {
  ev.preventDefault();
  const payload = {
    name: $('mcpName').value.trim(),
    transport: $('mcpTransport').value,
    command: $('mcpCommand').value.trim() || undefined,
    url: $('mcpUrl').value.trim() || undefined,
  };
  const argsText = $('mcpArgs').value.trim();
  if (argsText) payload.args = argsText.split(/\s+/);
  $('mcpConnectBtn').disabled = true;
  try {
    const result = await postJson('/api/harness/extensions/mcp', payload);
    setHint('mcpHint', 'MCP 已连接：' + JSON.stringify(result), 'ok');
    await refreshExtensions();
  } catch (err) {
    setHint('mcpHint', '连接 MCP 失败：' + err.message, 'error');
  } finally {
    $('mcpConnectBtn').disabled = false;
  }
}

async function removeMcp(name) {
  try {
    await deleteJson('/api/harness/extensions/mcp/' + encodeURIComponent(name));
    setHint('mcpHint', '已移除 MCP：' + name, 'ok');
    await refreshExtensions();
  } catch (err) {
    setHint('mcpHint', '移除 MCP 失败：' + err.message, 'error');
  }
}

// ── 协作面板（第 16 站） ─────────────────────────────────────

function renderHumans() {
  const list = $('humanList');
  list.textContent = '';
  if (!state.humans.length) {
    list.appendChild(el('div', 'empty', '还没有数字人'));
    return;
  }
  for (const human of state.humans) {
    const card = el('div', 'card');
    const title = el('div', 'card-title');
    title.appendChild(el('span', '', human.displayName || human.id));
    title.appendChild(el('span', 'model-id', human.id));
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta', (human.purpose || '') +
      (human.endpoint ? ' · endpoint: ' + human.endpoint.type + ' ' + (human.endpoint.baseUrl || '') : '')));
    list.appendChild(card);
  }
}

function renderRooms() {
  const list = $('roomList');
  list.textContent = '';
  if (!state.rooms.length) {
    list.appendChild(el('div', 'empty', '还没有协作房间'));
    return;
  }
  for (const room of state.rooms) {
    const card = el('div', 'card' + (room.id === state.activeRoomId ? ' pending' : ''));
    const title = el('div', 'card-title');
    title.appendChild(el('span', '', room.title || room.id));
    title.appendChild(el('span', 'model-id', room.id));
    title.appendChild(el('span', 'status-pill', room.runState || 'idle'));
    card.appendChild(title);
    card.appendChild(el('div', 'card-meta',
      'objective: ' + (room.objective || '-') + ' · participants: ' + (room.participantCount || 0)));
    card.addEventListener('click', () => loadRoomDetail(room.id));
    list.appendChild(card);
  }
}

function renderRoomDetail(data) {
  const box = $('roomDetail');
  box.textContent = '';
  if (!data) {
    box.appendChild(el('div', 'empty', '点击房间查看详情'));
    return;
  }
  const title = el('div', 'card-title');
  title.appendChild(el('span', '', data.title || data.id));
  title.appendChild(el('span', 'model-id', data.id));
  box.appendChild(title);
  box.appendChild(el('div', 'card-meta', 'objective: ' + (data.objective || '-') +
    ' · state: ' + (data.runState || 'idle')));

  const participants = data.participants || [];
  box.appendChild(el('div', 'card-meta', '参与者：' + (participants.length
    ? participants.map((p) => (p.displayName || p.digitalHumanId)).join('、') : '（无）')));
  const joinRow = el('div', 'card-actions');
  for (const human of state.humans) {
    if (participants.some((p) => p.digitalHumanId === human.id)) continue;
    const btn = el('button', 'btn-allow', '加入 ' + (human.displayName || human.id));
    btn.addEventListener('click', () => joinRoom(human.id));
    joinRow.appendChild(btn);
  }
  if (joinRow.childNodes.length) box.appendChild(joinRow);

  for (const task of (data.tasks || [])) {
    const card = el('div', 'card');
    const head = el('div', 'card-title');
    head.appendChild(el('span', '', task.title || task.id));
    head.appendChild(el('span', 'model-id', task.id));
    head.appendChild(el('span', 'status-pill', task.state));
    card.appendChild(head);
    card.appendChild(el('div', 'card-meta', 'assignedTo: ' + (task.assignedTo || '-') +
      (task.errorSummary ? ' · error: ' + task.errorSummary : '')));
    box.appendChild(card);
  }
  for (const artifact of (data.artifacts || [])) {
    box.appendChild(el('div', 'card-meta', '产物[' + artifact.id + '] ' + artifact.title + '：'));
    box.appendChild(el('pre', 'card-body', artifact.content || ''));
  }
}

async function refreshCollab() {
  try {
    const [humans, rooms] = await Promise.all([
      getJson('/api/harness/digital-humans'),
      getJson('/api/harness/collaboration/rooms'),
    ]);
    state.humans = humans || [];
    state.rooms = rooms || [];
    renderHumans();
    renderRooms();
    if (state.activeRoomId) await loadRoomDetail(state.activeRoomId);
    else renderRoomDetail(null);
  } catch (err) {
    setHint('roomHint', '加载协作数据失败：' + err.message, 'error');
  }
}

async function createHuman(ev) {
  ev.preventDefault();
  const payload = {
    displayName: $('humanName').value.trim(),
    purpose: $('humanPurpose').value.trim() || undefined,
    endpointType: $('humanEndpointType').value,
    baseUrl: $('humanBaseUrl').value.trim() || undefined,
    token: $('humanToken').value.trim() || undefined,
    endpoint: {
      type: $('humanEndpointType').value,
      baseUrl: $('humanBaseUrl').value.trim() || undefined,
    },
  };
  try {
    const saved = await postJson('/api/harness/digital-humans', payload);
    setHint('humanHint', '已创建数字人 ' + saved.id, 'ok');
    await refreshCollab();
  } catch (err) {
    setHint('humanHint', '创建失败：' + err.message, 'error');
  }
}

async function createRoom(ev) {
  ev.preventDefault();
  try {
    const saved = await postJson('/api/harness/collaboration/rooms', {
      workspaceId: 'default',
      title: $('roomTitle').value.trim(),
      objective: $('roomObjective').value.trim() || undefined,
    });
    state.activeRoomId = saved.id;
    setHint('roomHint', '已创建房间 ' + saved.id, 'ok');
    await refreshCollab();
    await loadRoomDetail(saved.id);
  } catch (err) {
    setHint('roomHint', '创建房间失败：' + err.message, 'error');
  }
}

async function joinRoom(digitalHumanId) {
  if (!state.activeRoomId) return;
  try {
    await postJson('/api/harness/collaboration/rooms/' + encodeURIComponent(state.activeRoomId) + '/participants',
      { digitalHumanId });
    await loadRoomDetail(state.activeRoomId);
  } catch (err) {
    setHint('roomHint', '加入房间失败：' + err.message, 'error');
  }
}

async function loadRoomDetail(roomId) {
  state.activeRoomId = roomId;
  renderRooms();
  try {
    const data = await getJson('/api/harness/collaboration/rooms/' + encodeURIComponent(roomId));
    const events = await getJson('/api/harness/collaboration/rooms/' + encodeURIComponent(roomId) + '/events?afterSeq=0');
    renderRoomDetail(data);
    const box = $('roomDetail');
    const details = el('details');
    details.appendChild(el('summary', '', '房间事件（' + (events || []).length + ' 条）'));
    for (const ev of (events || []).slice(-20)) {
      details.appendChild(el('div', 'role-tag',
        '#' + ev.seq + ' ' + ev.eventType + ' ' + JSON.stringify(ev.payload || {})));
    }
    box.appendChild(details);
  } catch (err) {
    setHint('roomHint', '加载房间失败：' + err.message, 'error');
  }
}

async function sendRoomMessage(ev) {
  ev.preventDefault();
  if (!state.activeRoomId) {
    setHint('roomMessageHint', '请先点击选择一个房间', 'error');
    return;
  }
  const content = $('roomMessage').value.trim();
  if (!content) return;
  try {
    await postJson('/api/harness/collaboration/rooms/' + encodeURIComponent(state.activeRoomId) + '/messages',
      { content });
    $('roomMessage').value = '';
    setHint('roomMessageHint', '消息已发送，数字人处理中…', 'ok');
    await loadRoomDetail(state.activeRoomId);
    setTimeout(() => { if (state.activeRoomId) loadRoomDetail(state.activeRoomId); }, 800);
    setTimeout(() => { if (state.activeRoomId) loadRoomDetail(state.activeRoomId); }, 2000);
  } catch (err) {
    setHint('roomMessageHint', '发送失败：' + err.message, 'error');
  }
}

async function showAgentCard() {
  try {
    const res = await fetch('/.well-known/agent-card.json', { headers: { Accept: 'application/json' } });
    const data = await res.json();
    $('agentCardBox').textContent = JSON.stringify(data, null, 2);
  } catch (err) {
    $('agentCardBox').textContent = '获取 AgentCard 失败：' + err.message;
  }
}

// ── 初始化 ───────────────────────────────────────────────────

document.addEventListener('DOMContentLoaded', () => {
  $('composer').addEventListener('submit', sendMessage);
  $('message').addEventListener('keydown', (ev) => {
    if (ev.key === 'Enter' && !ev.shiftKey && !ev.isComposing) {
      sendMessage(ev);
    }
  });

  document.querySelectorAll('.tab').forEach((btn) => {
    btn.addEventListener('click', () => switchTab(btn.dataset.tab));
  });
  document.querySelectorAll('.sub-tab').forEach((btn) => {
    btn.addEventListener('click', () => switchSubTab(btn.dataset.sub));
  });
  $('refreshApprovalsBtn').addEventListener('click', refreshApprovals);
  $('refreshSessionsBtn').addEventListener('click', refreshSessions);
  $('refreshModelsBtn').addEventListener('click', refreshModels);
  $('modelPreset').addEventListener('change', (ev) => applyPreset(ev.target.value));
  $('modelForm').addEventListener('submit', saveModel);
  $('discoverModelsBtn').addEventListener('click', discoverModels);
  $('refreshWorkspacesBtn').addEventListener('click', refreshWorkspaces);
  $('workspaceForm').addEventListener('submit', createWorkspace);
  $('refreshTerminalBtn').addEventListener('click', refreshTerminals);
  $('terminalOpenForm').addEventListener('submit', openTerminal);
  $('terminalCommandForm').addEventListener('submit', sendTerminal);
  $('readTerminalBtn').addEventListener('click', readTerminal);
  $('closeTerminalBtn').addEventListener('click', () => closeTerminal(null));
  $('refreshJobsBtn').addEventListener('click', refreshJobs);
  $('queryGoalBtn').addEventListener('click', queryGoal);
  $('queryTodosBtn').addEventListener('click', queryTodos);
  $('enterPlanBtn').addEventListener('click', enterPlanMode);
  $('planStateBtn').addEventListener('click', queryPlanState);
  $('goalForm').addEventListener('submit', submitGoal);
  $('workflowForm').addEventListener('submit', runWorkflow);
  $('refreshSchedulesBtn').addEventListener('click', refreshSchedules);
  $('scheduleForm').addEventListener('submit', createSchedule);
  $('refreshPluginsBtn').addEventListener('click', refreshPlugins);
  $('pluginInstallForm').addEventListener('submit', installPlugin);
  $('refreshExtensionsBtn').addEventListener('click', refreshExtensions);
  $('mcpForm').addEventListener('submit', connectMcp);
  $('refreshCollabBtn').addEventListener('click', refreshCollab);
  $('humanForm').addEventListener('submit', createHuman);
  $('roomForm').addEventListener('submit', createRoom);
  $('roomMessageForm').addEventListener('submit', sendRoomMessage);
  $('agentCardBtn').addEventListener('click', showAgentCard);
  $('stopBtn').addEventListener('click', stopStream);
  $('taskForm').addEventListener('submit', submitTask);

  setInterval(() => {
    if (state.streaming && Date.now() - state.lastStreamAt > 45000) {
      appendNote(null, 'info', 'SSE 空闲超过 45s，前端看门狗已停止等待；可到会话面板对账。');
      stopStream().catch(() => {});
    }
  }, 5000);

  refreshApprovals();
  refreshSessions();
  refreshModels();
  setInterval(refreshApprovals, 2500);
  setInterval(() => {
    const panel = $('panel-terminal');
    if (panel && panel.classList.contains('active')) {
      refreshJobs();
      refreshTerminals();
    }
  }, 2500);
});
