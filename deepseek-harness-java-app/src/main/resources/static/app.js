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
  const turn = { root, textEl: null, reasoningEl: null, cards: new Map() };
  $('messages').appendChild(root);
  scrollMessages();
  return turn;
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
      ensureText(turn).textContent += (data.content || '');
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
  $('sendBtn').disabled = true;
  $('message').value = '';
  appendUser(message);
  const turn = startTurn();
  setChatStatus('请求中…');

  try {
    const res = await fetch('/api/agent/stream', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
      body: JSON.stringify(payload),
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
    setChatStatus('请求失败：' + err.message);
    appendNote(turn, 'error', err.message);
  } finally {
    state.streaming = false;
    $('sendBtn').disabled = false;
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
    block.appendChild(el('div', '', text));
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
  $('taskForm').addEventListener('submit', submitTask);

  refreshApprovals();
  refreshSessions();
  refreshModels();
  setInterval(refreshApprovals, 2500);
});
