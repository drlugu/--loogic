(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const state = {
    config: null,
    status: null,
    run: null,
    candidates: [],
    busy: false,
    pollTimer: null,
    saveTimer: null,
  };

  const STATUS_TEXT = {
    starting: '启动中',
    running: '运行中',
    preview_ready: '待确认',
    committed: '已写入',
    partial: '部分完成',
    failed: '失败',
  };
  const STATUS_CLASS = {
    starting: 'running',
    running: 'running',
    preview_ready: 'running',
    committed: 'done',
    partial: 'failed',
    failed: 'failed',
  };

  async function api(path, opts) {
    const res = await fetch(path, opts);
    let data = null;
    try { data = await res.json(); } catch (e) { /* ignore */ }
    if (!res.ok || (data && data.error)) {
      throw new Error((data && data.error) || ('HTTP ' + res.status));
    }
    return data;
  }

  function esc(value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, (ch) => ({
      '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
    }[ch]));
  }

  function toast(message) {
    const el = $('toast');
    el.textContent = message;
    el.hidden = false;
    clearTimeout(toast._timer);
    toast._timer = setTimeout(() => { el.hidden = true; }, 2600);
  }

  function isoDaysAgo(days) {
    const end = new Date();
    const start = new Date();
    start.setDate(start.getDate() - Math.max(0, days - 1));
    const fmt = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    return [fmt(start), fmt(end)];
  }

  function short(text, max = 90) {
    const value = String(text || '');
    return value.length > max ? value.slice(0, max) + '…' : value;
  }

  // ---------- 配置 ----------
  function scheduleSave() {
    clearTimeout(state.saveTimer);
    state.saveTimer = setTimeout(async () => {
      try {
        const data = await api('/api/config', {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ config: state.config }),
        });
        state.config = data.config;
      } catch (err) {
        toast('保存配置失败：' + err.message);
      }
    }, 260);
  }

  function sourceConfig(source) {
    return state.config.sources[source];
  }

  // ---------- 渲染 ----------
  function renderSources() {
    ['qq', 'wechat'].forEach((source) => {
      const cfg = sourceConfig(source);
      const st = (state.status && state.status.sources && state.status.sources[source]) || {};
      const dot = $(source + 'Dot');
      const text = $(source + 'StatusText');
      const meta = $(source + 'Meta');
      const enabled = $(source + 'Enabled');
      const card = $('card-' + source);
      const chatsBox = $(source + 'Chats');
      const count = $(source + 'Count');

      enabled.checked = !!cfg.enabled;
      card.classList.toggle('disabled', !cfg.enabled);

      const ready = !!st.ready;
      dot.className = 'dot ' + (ready ? 'ok' : (st.running ? 'warn' : 'bad'));
      if (ready) {
        text.textContent = state.status.demo ? '演示数据已就绪' : (st.reason || '已就绪');
      } else {
        text.textContent = short(st.reason || '未就绪', 60);
      }
      meta.textContent = [
        st.version ? ('版本 ' + st.version) : '',
        st.code || '',
      ].filter(Boolean).join(' · ');

      const chats = cfg.chats || [];
      chatsBox.innerHTML = chats.length ? chats.map((chat) => `
        <label class="chat-item">
          <input type="checkbox" data-chat="${esc(chat.id)}" data-source="${source}" ${chat.enabled ? 'checked' : ''}>
          <span class="chat-name">${esc(chat.name)}</span>
          <span class="chat-type">${chat.type === 'group' ? '群聊' : '私聊'}</span>
        </label>
      `).join('') : '<div class="empty-chats">还没有会话。点「刷新会话」或到设置里添加。</div>';

      chatsBox.querySelectorAll('input[data-chat]').forEach((box) => {
        box.addEventListener('change', () => {
          const chat = chats.find((item) => item.id === box.dataset.chat);
          if (chat) chat.enabled = box.checked;
          renderCount(source);
          scheduleSave();
        });
      });
      renderCount(source);
    });
  }

  function renderCount(source) {
    const cfg = sourceConfig(source);
    const enabled = (cfg.chats || []).filter((chat) => chat.enabled).length;
    $(source + 'Count').textContent = `${enabled} / ${(cfg.chats || []).length} 个会话`;
  }

  function renderCalendar() {
    const box = $('calendarList');
    const upcoming = (state.status && state.status.calendar && state.status.calendar.upcoming) || [];
    if (!upcoming.length) {
      box.innerHTML = '<div class="cal-empty">还没有写入的日程。先跑一次同步，再点「写入日历」。</div>';
      return;
    }
    box.innerHTML = upcoming.map((event) => {
      const dateText = event.all_day ? (event.date || '') : (event.start || '').slice(0, 10);
      const timeText = event.all_day ? '全天' : `${(event.start || '').slice(11, 16)}–${(event.end || '').slice(11, 16)}`;
      const day = dateText ? dateText.slice(5) : '--';
      return `
        <div class="cal-item">
          <div class="cal-date">${esc(day)}<small>${esc(timeText)}</small></div>
          <div class="cal-info">
            <div class="cal-title">${esc(event.title || '待办')}</div>
            <div class="cal-meta">${esc(event.location || event.calendar || '我的日历')}${event.conflicts && event.conflicts.length ? ' · 有冲突' : ''}</div>
          </div>
        </div>`;
    }).join('');
  }

  function renderRun() {
    const run = state.run;
    const pill = $('runPill');
    if (!run) {
      pill.textContent = '待开始';
      pill.className = 'pill idle';
      $('stages').innerHTML = '';
      $('runStats').innerHTML = '';
      $('errors').hidden = true;
      return;
    }
    pill.textContent = STATUS_TEXT[run.status] || run.status;
    pill.className = 'pill ' + (STATUS_CLASS[run.status] || 'idle');

    const stats = run.stats || {};
    const media = run.media || {};
    $('runStats').innerHTML = [
      `<span class="chip">${stats.conversations || 0} 个会话</span>`,
      `<span class="chip">${stats.messages || 0} 条消息</span>`,
      `<span class="chip">${stats.images || 0} 张图片</span>`,
      media.total > 0 ? `<span class="chip">图片命中 ${media.matched || 0}/${media.total}</span>` : '',
      run.extract_method ? `<span class="chip">抽取：${esc(run.extract_method)}</span>` : '',
    ].filter(Boolean).join('');


    $('stages').innerHTML = (run.stages || []).map((stage) => {
      const icon = stage.status === 'done' ? '✓'
        : stage.status === 'failed' ? '!'
        : stage.status === 'running' ? '<span class="spinner"></span>'
        : stage.status === 'skipped' ? '–' : '·';
      return `<div class="stage ${esc(stage.status)}">
        <span class="icon">${icon}</span>
        <span class="label">${esc(stage.label)}</span>
        <span class="msg">${esc(stage.message || '')}</span>
      </div>`;
    }).join('');

    const errors = run.errors || [];
    const errBox = $('errors');
    if (errors.length) {
      errBox.hidden = false;
      errBox.innerHTML = errors.map((err) => `<div>${esc(err.source || '')} · ${esc(err.code || '')}：${esc(err.message || '')}</div>`).join('');
    } else {
      errBox.hidden = true;
      errBox.innerHTML = '';
    }

    state.candidates = (run.candidates || []).map((item) => ({ ...item }));
    renderCandidates();

    const commitBtn = $('btnCommit');
    commitBtn.disabled = !(run.status === 'preview_ready' || run.status === 'partial');
    commitBtn.textContent = run.status === 'committed' ? '已写入' : '写入日历';
    if (run.cleanup) {
      $('cleanupResult').textContent = `清理：${(run.cleanup.deleted || []).length} 项，释放 ${run.cleanup.freed_mb || 0} MB`;
    } else {
      $('cleanupResult').textContent = '';
    }
  }

  function renderCandidates() {
    const box = $('candidateList');
    const meta = $('candMeta');
    const list = state.candidates;
    meta.textContent = list.length ? `${list.filter((c) => c.selected).length} / ${list.length} 条选中` : '';
    if (!list.length) {
      box.innerHTML = '<div class="empty">还没有候选。先点「一键同步」。</div>';
      return;
    }
    box.innerHTML = list.map((item, index) => {
      const conflicts = Array.isArray(item.conflicts) ? item.conflicts : [];
      const conflictHtml = conflicts.length
        ? `<div class="conflict">⚠ 与「${esc(conflicts.map((c) => c.title || '已有日程').join('、'))}」时间冲突</div>`
        : '';
      const date = item.all_day ? (item.date || '') : (item.start || '').slice(0, 10);
      const start = item.all_day ? '' : (item.start || '').slice(11, 16);
      const end = item.all_day ? '' : (item.end || '').slice(11, 16);
      return `
        <div class="cand ${item.selected ? '' : 'off'}" data-index="${index}">
          <input type="checkbox" class="cand-check" data-index="${index}" ${item.selected ? 'checked' : ''}>
          <div class="cand-main">
            <input class="cand-title" data-index="${index}" value="${esc(item.title)}">
            <div class="cand-fields">
              <input type="date" class="cand-date" data-index="${index}" value="${esc(date)}">
              <input type="time" class="cand-time cand-start" data-index="${index}" value="${esc(start)}">
              <span class="cand-arrow">→</span>
              <input type="time" class="cand-time cand-end" data-index="${index}" value="${esc(end)}">
              <input class="cand-loc" data-index="${index}" placeholder="地点" value="${esc(item.location || '')}">
            </div>
            <div class="cand-meta">
              <span class="tag source">${esc(item.conversation || item.participants || '聊天')}</span>
              <span class="tag conf">置信度 ${Math.round((item.confidence || 0.5) * 100)}%</span>
              ${item.source_quote ? `<span class="quote">“${esc(short(item.source_quote, 70))}”</span>` : ''}
            </div>
            ${conflictHtml}
          </div>
        </div>`;
    }).join('');

    box.querySelectorAll('input[data-index]').forEach((input) => {
      input.addEventListener('input', () => {
        const index = Number(input.dataset.index);
        const item = state.candidates[index];
        if (!item) return;
        if (input.classList.contains('cand-title')) item.title = input.value;
        else if (input.classList.contains('cand-date')) {
          if (!item.all_day) {
            item.start = input.value + (item.start || 'T00:00').slice(10);
            item.end = input.value + (item.end || 'T00:00').slice(10);
          }
          item.date = input.value;
          item.end_date = input.value;
        } else if (input.classList.contains('cand-start')) {
          item.start = (item.start || '').slice(0, 10) + 'T' + input.value;
          item.all_day = false;
        } else if (input.classList.contains('cand-end')) {
          item.end = (item.end || '').slice(0, 10) + 'T' + input.value;
        } else if (input.classList.contains('cand-loc')) {
          item.location = input.value;
        }
      });
    });

    box.querySelectorAll('.cand-check').forEach((boxEl) => {
      boxEl.addEventListener('change', () => {
        const index = Number(boxEl.dataset.index);
        if (state.candidates[index]) state.candidates[index].selected = boxEl.checked;
        boxEl.closest('.cand').classList.toggle('off', !boxEl.checked);
        renderCandidatesMeta();
      });
    });
    renderCandidatesMeta();
  }

  function renderCandidatesMeta() {
    $('candMeta').textContent = state.candidates.length
      ? `${state.candidates.filter((c) => c.selected).length} / ${state.candidates.length} 条选中`
      : '';
  }

  // ---------- 加载 ----------
  async function loadAll() {
    try {
      const [status, configData] = await Promise.all([
        api('/api/status'),
        api('/api/config'),
      ]);
      state.status = status;
      state.config = configData.config;
      applyConfigToControls();
      renderSources();
      renderCalendar();
      renderExtractStatus();
      renderSettingsStatus();
      if (status.run && (!state.run || status.run.id !== state.run.id)) {
        state.run = status.run;
        renderRun();
        if (status.run.status === 'running' || status.run.status === 'starting') pollRun(status.run.id);
      }
    } catch (err) {
      toast('加载失败：' + err.message);
    }
  }

  function applyConfigToControls() {
    $('demoToggle').checked = !!state.config.demo;
    $('settingsDemo').checked = !!state.config.demo;
    $('methodSelect').value = state.config.run.extract_method || 'auto';
    $('rangeSelect').value = String(state.config.run.since_days || 7);
    $('mediaToggle').checked = !!state.config.run.media;
    $('cleanupToggle').checked = !!(state.config.cleanup && state.config.cleanup.raw);
    $('qqExportDir').value = state.config.sources.qq.export_dir || '';
    $('qqNumber').value = state.config.sources.qq.qq_number || '';
    $('qqDbDir').value = state.config.sources.qq.db_dir || '';
    $('qqPython').value = state.config.sources.qq.python || '';
    $('wechatSourceDir').value = state.config.sources.wechat.source_dir || '';
    $('qqEnabled').checked = !!state.config.sources.qq.enabled;
    $('wechatEnabled').checked = !!state.config.sources.wechat.enabled;

    const ollama = state.config.ollama || {};
    $('ollamaBase').value = ollama.base_url || 'http://127.0.0.1:11434';
    $('ollamaModel').value = ollama.model || 'qwen2.5:7b';
    const online = state.config.online || {};
    $('onlineBase').value = online.base_url || 'https://api.deepseek.com';
    $('onlineModel').value = online.model || 'deepseek-chat';
    $('onlineApiKey').value = '';
    $('clearApiKey').checked = false;
    $('onlineKeyHint').textContent = online.api_key_set
      ? '已保存：' + (online.api_key_hint || '****')
      : '';
    $('clearApiKey').disabled = !online.api_key_set;
    const cleanup = state.config.cleanup || {};
    $('settingsCleanupRaw').checked = !!cleanup.raw;
    $('settingsCleanupTemp').checked = !!cleanup.temp;
    $('settingsScreenshots').checked = !!cleanup.screenshots;
    $('settingsMediaNetwork').checked = !!(state.config.run && state.config.run.media_network);
  }

  function renderExtractStatus() {
    const ex = state.status && state.status.extract;
    if (!ex) {
      $('extractStatus').textContent = '';
      return;
    }
    const local = ex.local && ex.local.ready
      ? '本地 ' + (ex.local.model || 'Ollama')
      : '本地不可用';
    const online = ex.online && ex.online.ready
      ? 'API ' + (ex.online.model || '') + ' 已配置'
      : 'API 未配置';
    $('extractStatus').textContent = local + ' · ' + online;
  }

  async function refreshStatus() {
    try {
      state.status = await api('/api/status');
      renderSources();
      renderCalendar();
      renderExtractStatus();
      renderSettingsStatus();
    } catch (err) {
      toast('刷新状态失败：' + err.message);
    }
  }

  async function refreshChats(source) {
    const button = document.querySelector('[data-refresh="' + source + '"]');
    const oldText = button ? button.textContent : '';
    if (button) {
      button.disabled = true;
      button.textContent = '读取中…';
    }
    try {
      const data = await api('/api/chats?source=' + source);
      const cfg = sourceConfig(source);
      const old = new Map((cfg.chats || []).map((chat) => [chat.id, chat]));
      cfg.chats = (data.chats || []).map((chat) => ({
        id: chat.id,
        name: chat.name,
        type: chat.type || 'private',
        enabled: old.has(chat.id) ? old.get(chat.id).enabled : true,
      }));
      scheduleSave();
      renderSources();
      toast('已刷新 ' + (source === 'qq' ? 'QQ' : '微信') + ' 会话');
    } catch (err) {
      toast('刷新会话失败：' + err.message);
    } finally {
      if (button) {
        button.disabled = false;
        button.textContent = oldText || '刷新会话';
      }
    }
  }

  // ---------- 运行 ----------
  async function startRun() {
    if (state.busy) return;
    const sources = ['qq', 'wechat'].filter((source) => {
      const cfg = sourceConfig(source);
      return cfg.enabled && (cfg.chats || []).some((chat) => chat.enabled);
    });
    if (!sources.length) {
      toast('至少勾选一个来源下的会话');
      return;
    }
    const days = Number($('rangeSelect').value) || 7;
    const [since, until] = isoDaysAgo(days);
    const chatIds = {};
    sources.forEach((source) => {
      chatIds[source] = (sourceConfig(source).chats || [])
        .filter((chat) => chat.enabled).map((chat) => chat.id);
    });

    state.busy = true;
    $('btnRun').disabled = true;
    $('btnRun').textContent = '同步中…';
    state.candidates = [];
    renderCandidates();
    try {
      const data = await api('/api/run', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          sources,
          chat_ids: chatIds,
          since,
          until,
          media: $('mediaToggle').checked,
          demo: $('demoToggle').checked,
        }),
      });
      state.run = data.run;
      renderRun();
      pollRun(data.run.id);
    } catch (err) {
      toast('启动失败：' + err.message);
      state.busy = false;
      $('btnRun').disabled = false;
      $('btnRun').textContent = '一键同步';
    }
  }

  function pollRun(runId) {
    clearTimeout(state.pollTimer);
    state.pollTimer = setTimeout(async () => {
      try {
        const data = await api('/api/run/' + runId);
        state.run = data.run;
        renderRun();
        if (data.run.status === 'starting' || data.run.status === 'running') {
          pollRun(runId);
          return;
        }
        state.busy = false;
        $('btnRun').disabled = false;
        $('btnRun').textContent = '一键同步';
        refreshStatus();
      } catch (err) {
        state.busy = false;
        $('btnRun').disabled = false;
        $('btnRun').textContent = '一键同步';
        toast('读取进度失败：' + err.message);
      }
    }, 620);
  }

  async function commit() {
    if (!state.run || !state.candidates.length) return;
    const selected = state.candidates.filter((item) => item.selected);
    if (!selected.length) {
      toast('至少勾选一条候选');
      return;
    }
    const events = selected.map((item) => {
      const date = item.all_day ? item.date : (item.start || '').slice(0, 10);
      return {
        title: item.title,
        all_day: !!item.all_day,
        date,
        end_date: item.end_date || date,
        start: item.all_day ? '' : item.start,
        end: item.all_day ? '' : item.end,
        location: item.location || '',
        participants: item.participants || '',
        notes: item.notes || '',
        calendar: item.calendar || '我的日历',
        source: 'chat',
        source_ref: item.source_ref || '',
        confidence: item.confidence,
      };
    });
    $('btnCommit').disabled = true;
    try {
      const result = await api('/api/commit', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          run_id: state.run.id,
          events,
          cleanup: $('cleanupToggle').checked,
        }),
      });
      const added = (result.added || []).length;
      const skipped = (result.skipped || []).length;
      toast(`写入完成：新增 ${added} 条，跳过重复 ${skipped} 条`);
      if (result.cleanup) {
        $('cleanupResult').textContent = `清理：${(result.cleanup.deleted || []).length} 项，释放 ${result.cleanup.freed_mb || 0} MB`;
      }
      await refreshStatus();
      if (result.run) {
        state.run = result.run;
        renderRun();
      }
    } catch (err) {
      toast('写入失败：' + err.message);
      $('btnCommit').disabled = false;
    }
  }

  // ---------- 设置 ----------
  function openSettings() {
    $('settingsOverlay').hidden = false;
    showSettingsHome();
    applyConfigToControls();
    renderSettingsStatus();
  }
  function closeSettings() {
    $('settingsOverlay').hidden = true;
  }
  // 复用本体的果冻写法：pointerdown 重启，animationend 清理；
  // 额外加超时兜底，避免切到二级页导致 animationend 不触发、class 残留。
  function bindJelly(el) {
    el.addEventListener('pointerdown', () => {
      el.classList.remove('jelly');
      void el.offsetWidth;
      el.classList.add('jelly');
      clearTimeout(el._jellyTimer);
      el._jellyTimer = setTimeout(() => el.classList.remove('jelly'), 620);
    });
    el.addEventListener('animationend', () => el.classList.remove('jelly'));
  }

  function showSettingsHome() {
    $('settingsHome').hidden = false;
    document.querySelectorAll('.settings-panel').forEach((panel) => { panel.hidden = true; });
  }
  function showSettingsPanel(name) {
    $('settingsHome').hidden = true;
    document.querySelectorAll('.settings-panel').forEach((panel) => {
      panel.hidden = panel.dataset.panel !== name;
    });
  }

  function renderSettingsStatus() {
    const ex = (state.status && state.status.extract) || {};
    const paths = (state.status && state.status.paths) || {};
    const cleanup = (state.config && state.config.cleanup) || {};
    const localReady = !!(ex.local && ex.local.ready);
    const onlineReady = !!(ex.online && ex.online.ready);

    $('tileSourceStatus').textContent = state.config.demo ? '演示模式' : '真实来源';
    $('tileLocalStatus').textContent = localReady
      ? (ex.local.model || 'Ollama') + ' 可用'
      : '本地模型不可用';
    $('tileOnlineStatus').textContent = onlineReady
      ? (ex.online.model || 'API') + ' 已配置'
      : '未配置 API Key';
    $('tileDataStatus').textContent = cleanup.raw ? '写入后清理已开' : '清理部分关闭';

    $('localStatusText').textContent = localReady
      ? '检测到本地模型：' + ((ex.local.models || []).join(', ') || ex.local.model)
      : '不可用：请确认 Ollama 已启动，或检查模型名';
    $('onlineStatusText').textContent = onlineReady
      ? '已配置 API Key：' + (ex.online.hint || '****') + ' · ' + ex.online.model
      : '未配置 API Key；在线模式会降级到规则';

    $('settingsConfigPath').textContent = paths.config || '—';
    $('settingsSecretsPath').textContent = paths.secrets || '—';
    $('settingsDataPath').textContent = paths.outputs || '—';
  }

  async function saveSettings(section) {
    const cfg = state.config;
    cfg.demo = $('settingsDemo').checked;
    cfg.sources.qq.export_dir = $('qqExportDir').value.trim();
    cfg.sources.qq.qq_number = $('qqNumber').value.trim();
    cfg.sources.qq.db_dir = $('qqDbDir').value.trim();
    cfg.sources.qq.python = $('qqPython').value.trim();
    cfg.sources.wechat.source_dir = $('wechatSourceDir').value.trim();
    cfg.ollama = {
      base_url: $('ollamaBase').value.trim() || 'http://127.0.0.1:11434',
      model: $('ollamaModel').value.trim() || 'qwen2.5:7b',
    };
    cfg.online = cfg.online || {};
    cfg.online.base_url = $('onlineBase').value.trim() || 'https://api.deepseek.com';
    cfg.online.model = $('onlineModel').value.trim() || 'deepseek-chat';
    cfg.cleanup = {
      raw: $('settingsCleanupRaw').checked,
      temp: $('settingsCleanupTemp').checked,
      screenshots: $('settingsScreenshots').checked,
    };
    cfg.run.media_network = $('settingsMediaNetwork').checked;

    const apiKey = $('onlineApiKey').value.trim();
    if (apiKey) cfg.online.api_key = apiKey;
    const clearKey = $('clearApiKey').checked;
    $('demoToggle').checked = cfg.demo;
    try {
      const data = await api('/api/config', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ config: cfg, clear_api_key: clearKey }),
      });
      state.config = data.config;
      $('onlineApiKey').value = '';
      $('clearApiKey').checked = false;
      applyConfigToControls();
      await refreshStatus();
      renderSettingsStatus();
      toast('已保存' + (section === 'local' ? '本地模型' : section === 'online' ? '在线 API' : section === 'data' ? '数据设置' : '来源设置'));
    } catch (err) {
      toast('保存失败：' + err.message);
    }
  }

  // ---------- 绑定 ----------
  function bind() {
    $('btnRefresh').addEventListener('click', refreshStatus);
    $('btnRefreshCalendar').addEventListener('click', refreshStatus);
    $('btnRun').addEventListener('click', startRun);
    $('btnCommit').addEventListener('click', commit);
    $('btnSettings').addEventListener('click', openSettings);
    $('btnCloseSettings').addEventListener('click', closeSettings);
    $('settingsOverlay').addEventListener('click', (event) => {
      if (event.target === $('settingsOverlay')) closeSettings();
    });
    document.querySelectorAll('.jellyable').forEach(bindJelly);
    document.querySelectorAll('.settings-tile').forEach((tile) => {
      tile.addEventListener('click', () => {
        setTimeout(() => showSettingsPanel(tile.dataset.panel), 90);
      });
    });
    document.querySelectorAll('[data-back]').forEach((button) => {
      button.addEventListener('click', showSettingsHome);
    });
    document.querySelectorAll('[data-save]').forEach((button) => {
      button.addEventListener('click', () => saveSettings(button.dataset.save));
    });
    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape' && !$('settingsOverlay').hidden) closeSettings();
    });

    document.querySelectorAll('[data-refresh]').forEach((button) => {
      button.addEventListener('click', () => refreshChats(button.dataset.refresh));
    });

    $('demoToggle').addEventListener('change', async () => {
      state.config.demo = $('demoToggle').checked;
      $('settingsDemo').checked = state.config.demo;
      await api('/api/config', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ config: state.config }),
      });
      await refreshStatus();
      toast($('demoToggle').checked ? '已切到演示模式' : '已切到真实来源');
    });
    $('settingsDemo').addEventListener('change', () => {
      $('demoToggle').checked = $('settingsDemo').checked;
    });

    $('methodSelect').addEventListener('change', () => {
      state.config.run.extract_method = $('methodSelect').value;
      const ex = (state.status && state.status.extract) || {};
      if (state.config.run.extract_method === 'local' && !(ex.local && ex.local.ready)) {
        toast('本地模型不可用，会降级到规则');
      }
      if (state.config.run.extract_method === 'online' && !(ex.online && ex.online.ready)) {
        toast('未配置 API Key，会降级到规则');
      }
      scheduleSave();
    });
    $('rangeSelect').addEventListener('change', () => {
      state.config.run.since_days = Number($('rangeSelect').value);
      scheduleSave();
    });
    $('mediaToggle').addEventListener('change', () => {
      state.config.run.media = $('mediaToggle').checked;
      scheduleSave();
    });
    $('cleanupToggle').addEventListener('change', () => {
      state.config.cleanup.raw = $('cleanupToggle').checked;
      scheduleSave();
    });
    $('qqEnabled').addEventListener('change', () => {
      state.config.sources.qq.enabled = $('qqEnabled').checked;
      scheduleSave();
    });
    $('wechatEnabled').addEventListener('change', () => {
      state.config.sources.wechat.enabled = $('wechatEnabled').checked;
      scheduleSave();
    });
  }

  bind();
  loadAll();
})();
