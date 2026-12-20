<%--
  ============================================================================
  Модуль «Синхронизация БД»: интерфейс управления и живой лог.

  - Направление mySQL (репликация между серверами MySQL): запуск проверки и
    синхронизации (DB_Sync в фоне), остановка (slave_servers_list: Sync=Stop).
  - Направление MSSQL → mySQL (таблицы synctablesrq): запуск/остановка как всех
    таблиц сразу, так и по отдельности (с защитой от повторного запуска).
  - Живой лог: журналы db_sync_log и db_mssql_sync_log, опрос syncData.jsp
    каждые 2 секунды, новые записи появляются без перезагрузки страницы.

  Просмотр - как на остальных страницах портала (AccessLevel <= 10),
  управление (кнопки) - только AccessLevel <= 1 (как у DB_SYNC.jsp).
  ============================================================================
--%>
<%@page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8"%>
<%@page import="Login.User"%>
<%
    User loginuser = (User) session.getAttribute("loginuser");
    boolean authOk = (loginuser != null && loginuser.getName() != null && loginuser.getAccessLevel() <= 10);
    if (!authOk) {
%>
<!DOCTYPE html>
<html lang="ru"><head><meta charset="utf-8"><title>НПК-2 — Синхронизация БД</title>
<meta http-equiv="refresh" content="0; URL=login.jsp"></head>
<body style="font-family:'Segoe UI',Arial,sans-serif;background:#f1f5f9">
<div style="max-width:600px;margin:80px auto;background:#fffbeb;border:1px solid #fcd34d;color:#92400e;padding:18px;border-radius:10px">
Требуется вход на портал. Перенаправление на страницу входа…
</div></body></html>
<%
        return;
    }
    boolean syncAdmin = (loginuser.getAccessLevel() <= 1);
%>
<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<title>НПК-2 — Синхронизация БД</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  * { box-sizing: border-box; }
  body { font-family: 'Manrope','Segoe UI',Arial,sans-serif; background:#0f172a; color:#e2e8f0; margin:0; }
  .wrap { max-width: 1280px; margin: 0 auto; padding: 20px; }
  .nav { margin-bottom: 14px; font-size: 13px; }
  .nav a { color:#7dd3fc; text-decoration:none; margin-right: 14px; }
  .head { display:flex; flex-wrap:wrap; gap:10px; align-items:center; margin-bottom:6px; }
  h1 { font-size: 22px; margin: 0; color:#fff; }
  .live { display:inline-block; width:9px; height:9px; border-radius:50%; background:#4ade80; margin-right:8px; animation: pulse 1.5s infinite; }
  .live.off { background:#f87171; animation:none; }
  @keyframes pulse { 0%{opacity:1} 50%{opacity:.35} 100%{opacity:1} }
  .sub { color:#94a3b8; font-size: 13px; margin-bottom: 16px; }
  .banner { display:none; border-radius: 9px; padding: 10px 14px; font-size: 13px; margin-bottom: 14px; }
  .banner.err { background:#451a1a; border:1px solid #b91c1c; color:#fecaca; }
  .banner.ok { background:#14532d; border:1px solid #166534; color:#bbf7d0; }
  .banner.warn { background:#78350f; border:1px solid #b45309; color:#fcd34d; }

  .ctrl { display:flex; flex-wrap:wrap; gap:18px; background:#1e293b; border:1px solid #334155; border-radius:12px; padding:14px 16px; margin-bottom:16px; }
  .grp { display:flex; flex-wrap:wrap; gap:8px; align-items:center; }
  .grp .lbl { font-size:11px; text-transform:uppercase; letter-spacing:.5px; color:#94a3b8; font-weight:700; margin-right:2px; }
  .btn { display:inline-flex; align-items:center; gap:6px; background:#334155; color:#e2e8f0; border:none; border-radius:8px; padding:8px 14px; font-size:12.5px; font-weight:600; cursor:pointer; font-family:inherit; }
  .btn:hover:not(:disabled) { background:#475569; }
  .btn:disabled { opacity:.45; cursor:not-allowed; }
  .btn.run { background:#166534; }
  .btn.run:hover:not(:disabled) { background:#15803d; }
  .btn.stop { background:#7f1d1d; }
  .btn.stop:hover:not(:disabled) { background:#991b1b; }
  .btn.ghost { background:transparent; border:1px solid #334155; }
  .btn.sm { padding:5px 11px; font-size:11.5px; border-radius:7px; }
  .sel { background:#0c1526; color:#e2e8f0; border:1px solid #334155; border-radius:8px; padding:7px 10px; font-size:12px; font-family:inherit; }
  .who { margin-left:auto; font-size:12px; color:#64748b; }

  .cols { display:grid; grid-template-columns: 1fr 1.25fr; gap:12px; margin-bottom:16px; }
  .panel { background:#1e293b; border:1px solid #334155; border-radius:12px; padding:14px; min-width:0; }
  .panel h2 { font-size:14px; margin:0 0 10px; color:#e2e8f0; }
  .panel h2 .hint { font-size:11px; color:#64748b; font-weight:400; }

  .srv { display:flex; flex-wrap:wrap; gap:8px; }
  .srvcard { flex:1 1 150px; background:#0f172a; border:1px solid #334155; border-radius:10px; padding:10px 12px; min-width:0; }
  .srvcard .role { font-size:10px; text-transform:uppercase; letter-spacing:.5px; color:#94a3b8; font-weight:700; }
  .srvcard .ip { font-size:13.5px; font-weight:700; color:#fff; margin:2px 0; font-family:Consolas,monospace; }
  .srvcard .rw { font-size:11px; color:#94a3b8; }
  .srvcard .rw b { color:#7dd3fc; font-weight:600; }
  .srvload { color:#64748b; font-size:12px; font-style:italic; }

  .slave { background:#0f172a; border:1px solid #334155; border-radius:10px; padding:10px 12px; margin-bottom:8px; display:flex; flex-wrap:wrap; gap:6px 14px; align-items:center; }
  .slave .nm { font-weight:700; color:#fff; font-size:13px; }
  .slave .ip { font-family:Consolas,monospace; font-size:12px; color:#7dd3fc; }
  .slave .kv { font-size:11px; color:#94a3b8; }
  .st { display:inline-block; padding:2px 9px; border-radius:8px; font-size:10px; font-weight:700; white-space:nowrap; }
  .st.run { background:#14532d; color:#4ade80; }
  .st.stop { background:#7f1d1d; color:#fca5a5; }
  .st.idle { background:#334155; color:#cbd5e1; }
  .st.work { background:#1e3a8a; color:#93c5fd; }

  table { width:100%; border-collapse:collapse; font-size:12px; }
  th { text-align:left; color:#94a3b8; border-bottom:1px solid #334155; padding:6px 8px; font-weight:600; }
  td { border-bottom:1px solid #1e293b; padding:7px 8px; vertical-align:middle; color:#cbd5e1; }
  tr:last-child td { border-bottom:none; }
  td .mono { font-family:Consolas,monospace; }
  td .acts { display:flex; gap:6px; }
  .empty { color:#64748b; font-style:italic; font-size:12px; }

  /* живой лог */
  .logbar { display:flex; flex-wrap:wrap; gap:8px; align-items:center; margin-bottom:10px; }
  .logbar h2 { margin:0; font-size:14px; }
  .filt { display:flex; background:#0c1526; border:1px solid #2a3a5c; border-radius:8px; padding:3px; gap:3px; }
  .filt button { border:none; background:transparent; color:#8fa3bf; font-size:11.5px; font-weight:600; padding:5px 11px; border-radius:6px; cursor:pointer; font-family:inherit; }
  .filt button.active { background:#1d4ed8; color:#fff; }
  .cnt { font-size:11px; color:#64748b; margin-left:auto; }
  .log { background:#0a1120; border:1px solid #22304d; border-radius:12px; padding:6px 0; max-height:440px; overflow:auto; }
  .log::-webkit-scrollbar { width:8px; }
  .log::-webkit-scrollbar-thumb { background:#334155; border-radius:4px; }
  .lrow { padding:7px 14px; border-bottom:1px solid #16213a; font-size:12.5px; display:flex; gap:10px; align-items:flex-start; }
  .lrow:last-child { border-bottom:none; }
  .lrow .tm { color:#7dd3fc; font-family:Consolas,monospace; font-size:11.5px; flex:none; padding-top:1px; }
  .src { flex:none; padding:1px 8px; border-radius:6px; font-size:9.5px; font-weight:700; margin-top:1px; }
  .src.my { background:#164e63; color:#67e8f9; }
  .src.ms { background:#3b2f63; color:#c4b5fd; }
  .lrow .msg { flex:1; min-width:0; }
  .lrow .msg .txt { color:#e2e8f0; }
  .lrow .msg .txt.error { color:#fca5a5; }
  .det { display:none; margin-top:5px; background:#0f172a; border:1px solid #22304d; border-radius:8px; padding:8px 10px; white-space:pre-wrap; word-break:break-word; color:#94a3b8; font-size:11.5px; max-height:220px; overflow:auto; }
  .det.open { display:block; }
  .detlink { background:none; border:none; color:#64748b; font-size:10.5px; cursor:pointer; padding:0; font-family:inherit; text-decoration:underline; }
  .detlink:hover { color:#7dd3fc; }
  .nolog { padding:22px; text-align:center; color:#64748b; font-style:italic; }

  @media (max-width: 900px) {
    .cols { grid-template-columns: 1fr; }
    .who { margin-left:0; width:100%; }
  }
</style>
</head>
<body>
<div class="wrap">
  <div class="nav">
    <a href="index.jsp">Портал НПК-2</a>
    <a href="monitor.jsp">Синхронизация и установки</a>
  </div>
  <div class="head">
    <h1><span class="live" id="liveDot"></span>Синхронизация баз данных</h1>
  </div>
  <div class="sub">Репликация серверов mySQL и перенос таблиц из MSSQL в mySQL: состояние, управление и живой журнал (db_sync_log / db_mssql_sync_log). Обновление без перезагрузки страницы.</div>

  <div class="banner" id="banner"></div>

  <div class="ctrl">
    <div class="grp">
      <span class="lbl">mySQL</span>
      <button class="btn run" type="button" id="btnMyStart" <%= syncAdmin ? "" : "disabled title=\"Недоступно: нужен уровень доступа 0-1\"" %>>
        <svg width="13" height="13" viewBox="0 0 24 24" fill="currentColor"><path d="M8 5v14l11-7z"/></svg>
        Запустить проверку и синхронизацию
      </button>
      <button class="btn stop" type="button" id="btnMyStop" <%= syncAdmin ? "" : "disabled title=\"Недоступно: нужен уровень доступа 0-1\"" %>>
        <svg width="13" height="13" viewBox="0 0 24 24" fill="currentColor"><rect x="6" y="6" width="12" height="12" rx="2"/></svg>
        Остановить
      </button>
      <span id="myState" class="st idle">статус уточняется…</span>
    </div>
    <div class="grp">
      <span class="lbl">MSSQL → mySQL</span>
      <button class="btn run" type="button" id="btnMsStart" <%= syncAdmin ? "" : "disabled title=\"Недоступно: нужен уровень доступа 0-1\"" %>>
        <svg width="13" height="13" viewBox="0 0 24 24" fill="currentColor"><path d="M8 5v14l11-7z"/></svg>
        Запустить все таблицы
      </button>
      <button class="btn stop" type="button" id="btnMsStop" <%= syncAdmin ? "" : "disabled title=\"Недоступно: нужен уровень доступа 0-1\"" %>>
        <svg width="13" height="13" viewBox="0 0 24 24" fill="currentColor"><rect x="6" y="6" width="12" height="12" rx="2"/></svg>
        Остановить все
      </button>
    </div>
    <div class="grp">
      <button class="btn ghost" type="button" id="btnSrv" title="Проверить время чтения и записи серверов mySQL">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
        Проверить серверы
      </button>
    </div>
    <div class="grp">
      <span class="lbl">Диагностика MSSQL</span>
      <button class="btn ghost" type="button" id="btnMsTest" title="Проверки состояния MSSQL: соединение, таблицы, ключи, счетчики, колонки mySQL">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/></svg>
        Проверить состояние MSSQL
      </button>
      <button class="btn ghost" type="button" id="btnCols" title="Добавить недостающие колонки в таблицу mySQL по структуре MSSQL (MSSQL не изменяется)">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="3" width="18" height="18" rx="2"/><line x1="12" y1="8" x2="12" y2="16"/><line x1="8" y1="12" x2="16" y2="12"/></svg>
        Колонки mySQL
      </button>
      <button class="btn ghost" type="button" id="btnDups" title="Скан дубликатов таблицы без удаления (удаление выполняет синхронизация LotsRK)">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="9" y="9" width="13" height="13" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/></svg>
        Скан дубликатов
      </button>
      <select id="dupTable" class="sel" title="Таблица для диагностики MSSQL">
        <option value="LotRK">LotRK</option>
        <option value="Извещение">Извещение</option>
        <option value="msk_rk">msk_rk</option>
        <option value="nomeklatura_rk">nomeklatura_rk</option>
        <option value="resonatorType_RQ">resonatorType_RQ</option>
        <option value="DEPARTMENT">DEPARTMENT</option>
        <option value="заказы1с_новые">заказы1с_новые</option>
      </select>
    </div>
    <span class="who">пользователь: <%= loginuser.getFName() != null ? loginuser.getFName() : "" %> <%= loginuser.getName() %><%= syncAdmin ? "" : " · просмотр (управление — уровень доступа 0-1)" %></span>
  </div>

  <div class="cols">
    <div class="panel">
      <h2>Серверы mySQL <span class="hint" id="srvHint">(нажмите «Проверить серверы»)</span></h2>
      <div class="srv" id="srvBox"><span class="srvload">данные не загружены</span></div>
      <h2 style="margin-top:14px">Резервные серверы (репликация mySQL)</h2>
      <div id="slaveBox"><span class="empty">загрузка…</span></div>
    </div>
    <div class="panel">
      <h2>Таблицы MSSQL → mySQL <span class="hint">(synctablesrq)</span></h2>
      <div style="overflow-x:auto">
        <table>
          <thead><tr><th>Таблица</th><th>Таймер</th><th>Статус</th><th>Выполнение</th><th>Синхр., %</th><th></th></tr></thead>
          <tbody id="tableBox"><tr><td colspan="6" class="empty">загрузка…</td></tr></tbody>
        </table>
      </div>
    </div>
  </div>

  <div class="panel">
    <div class="logbar">
      <h2>Живой лог синхронизации</h2>
      <div class="filt" id="filt">
        <button type="button" class="active" data-f="all">Все</button>
        <button type="button" data-f="my">mySQL</button>
        <button type="button" data-f="ms">MSSQL</button>
      </div>
      <button class="btn sm ghost" type="button" id="pauseBtn">⏸ Пауза</button>
      <span class="cnt" id="logCnt">записей: 0</span>
    </div>
    <div class="log" id="logBox"><div class="nolog">Журнал пуст или ещё загружается…</div></div>
  </div>
</div>

<script>
var ADMIN = <%= syncAdmin %>;
var paused = false;
var filter = 'all';
var entries = {};           // ключ -> {src:'my'|'ms', time, log, detail}
var order = [];             // ключи по убыванию
var lastId = { my: 0, ms: 0 };
var lastLive = { my: 0, ms: 0 };   // последний id live-записей SyncLogHub
var MAX = 200;

function esc(s) {
  return String(s == null ? '' : s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
}

function showBanner(text, kind) {
  var b = document.getElementById('banner');
  b.innerHTML = text;
  b.className = 'banner ' + (kind || 'err');
  b.style.display = 'block';
  if (kind === 'ok') setTimeout(function () { b.style.display = 'none'; }, 6000);
}

/* ---------- живой лог ---------- */
function renderLog() {
  var box = document.getElementById('logBox');
  var ids = order.filter(function (id) {
    var e = entries[id];
    return filter === 'all' || e.src === filter;
  });
  document.getElementById('logCnt').textContent = 'записей: ' + ids.length;
  if (!ids.length) {
    box.innerHTML = '<div class="nolog">Нет записей' + (filter === 'all' ? '' : ' в выбранном журнале') + '</div>';
    return;
  }
  var h = '';
  for (var i = 0; i < ids.length; i++) {
    var e = entries[ids[i]];
    var isErr = /ошибк|ошибка|сбой|fail/i.test(e.log);
    h += '<div class="lrow" data-id="' + e.src + ids[i] + '">'
       + '<span class="tm">' + esc(e.time) + '</span>'
       + '<span class="src ' + (e.src === 'my' ? 'my' : 'ms') + '">' + (e.src === 'my' ? 'mySQL' : 'MSSQL') + (e.live ? ' · live' : '') + '</span>'
       + '<div class="msg"><div class="txt' + (isErr ? ' error' : '') + '">' + esc(e.log) + '</div>'
       + (e.detail ? '<button type="button" class="detlink" data-t="' + e.src + ids[i] + '">подробности</button><div class="det" id="d' + e.src + ids[i] + '">' + esc(e.detail) + '</div>' : '')
       + '</div></div>';
  }
  box.innerHTML = h;
}

function mergeLog(src, list, prefix) {
  var pre = prefix || '';
  var fresh = 0;
  for (var i = 0; i < list.length; i++) {
    var r = list[i];
    var id = Number(r.id) || 0;
    var key = src + pre + id;
    if (pre === 'L') { if (id > lastLive[src]) lastLive[src] = id; }
    else if (id > lastId[src]) lastId[src] = id;
    if (entries[key]) continue;
    entries[key] = { src: src, time: r.time, log: r.log, detail: r.detail || '', live: pre === 'L' };
    order.push(key);
    fresh++;
  }
  if (fresh) {
    // live-записи (ход выполнения) показываем выше журналов завершённых прогонов
    order.sort(function (a, b) {
      var la = entries[a].live ? 1 : 0, lb = entries[b].live ? 1 : 0;
      if (la !== lb) return lb - la;
      var na = Number(a.replace(/^(my|ms)/, '')), nb = Number(b.replace(/^(my|ms)/, ''));
      return nb - na;
    });
    while (order.length > MAX * 4) { delete entries[order.pop()]; }
    renderLog();
  }
}

function loadLog() {
  if (window.__MOCK_SYNC__) {
    if (!window.__mockLogInit) {
      window.__mockLogInit = true;
      mergeLog('my', window.__MOCK_SYNC__.log.mysql);
      mergeLog('ms', window.__MOCK_SYNC__.log.mssql);
    }
    return;
  }
  fetch('syncData.jsp?mode=log&live_my=' + lastLive.my + '&live_ms=' + lastLive.ms, { credentials: 'same-origin' })
    .then(function (r) { return r.json(); })
    .then(function (d) {
      document.getElementById('liveDot').className = 'live';
      mergeLog('my', d.mysql || []);
      mergeLog('ms', d.mssql || []);
      var live = d.live || {};
      mergeLog('my', live.mysql || [], 'L');
      mergeLog('ms', live.mssql || [], 'L');
    })
    .catch(function () { document.getElementById('liveDot').className = 'live off'; });
}

/* ---------- статус ---------- */
function stBadge(cls, txt) { return '<span class="st ' + cls + '">' + txt + '</span>'; }

function renderStatus(d) {
  /* слейвы mySQL */
  var sb = document.getElementById('slaveBox'), sh = '';
  var run = 0, work = 0;
  for (var i = 0; i < (d.slaves || []).length; i++) {
    var s = d.slaves[i];
    if (String(s.sync).toLowerCase() === 'run') run++;
    if (String(s.work) === '1' || String(s.work).toLowerCase() === 'true') work++;
    sh += '<div class="slave">'
        + '<span class="nm">' + esc(s.name || s.ip) + '</span>'
        + '<span class="ip">' + esc(s.ip || '') + '</span>'
        + stBadge(String(s.sync).toLowerCase() === 'run' ? 'run' : 'stop', String(s.sync).toLowerCase() === 'run' ? 'синхронизация включена' : 'остановлена')
        + (String(s.work) === '1' || String(s.work).toLowerCase() === 'true' ? stBadge('work', 'выполняется') : '')
        + '<span class="kv">период ' + esc(s.timer || '—') + ' ч · старт ' + esc(s.start || '—') + '</span>'
        + '</div>';
  }
  sb.innerHTML = sh || '<span class="empty">Резервные серверы не найдены (slave_servers_list пуст)</span>';
  document.getElementById('myState').outerHTML =
    '<span id="myState" class="st ' + (work ? 'work' : (run ? 'run' : 'stop')) + '">'
    + (work ? 'идёт цикл синхронизации' : (run ? 'включена (' + run + ')' : 'остановлена')) + '</span>';

  /* таблицы MSSQL */
  var tb = document.getElementById('tableBox'), th = '';
  for (var k = 0; k < (d.tables || []).length; k++) {
    var t = d.tables[k];
    var isRun = String(t.status).toLowerCase() === 'run';
    var isWork = String(t.work).toLowerCase() === 'true';
    th += '<tr>'
        + '<td class="mono">' + esc(t.name) + '</td>'
        + '<td>' + esc(t.timer || '—') + ' мин</td>'
        + '<td>' + stBadge(isRun ? 'run' : 'stop', isRun ? 'Run' : 'Stop') + '</td>'
        + '<td>' + (isWork ? stBadge('work', 'выполняется') : '<span class="empty">ожидание</span>') + '</td>'
        + '<td class="mono">' + esc(t.syncStatus || '—') + '</td>'
        + '<td><div class="acts">'
        + '<button class="btn sm run" type="button" onclick="act(\'start_mssql\',\'' + esc(t.name) + '\')" ' + (ADMIN ? '' : 'disabled') + '>Запустить</button>'
        + '<button class="btn sm stop" type="button" onclick="act(\'stop_mssql\',\'' + esc(t.name) + '\')" ' + (ADMIN ? '' : 'disabled') + '>Остановить</button>'
        + '</div></td>'
        + '</tr>';
  }
  tb.innerHTML = th || '<tr><td colspan="6" class="empty">Таблицы синхронизации не найдены (synctablesrq пуст)</td></tr>';
}

function loadStatus() {
  if (window.__MOCK_SYNC__) {
    if (!window.__mockStatusInit) {
      window.__mockStatusInit = true;
      renderStatus(window.__MOCK_SYNC__.status);
    }
    return;
  }
  fetch('syncData.jsp?mode=status', { credentials: 'same-origin' })
    .then(function (r) { return r.json(); })
    .then(function (d) {
      document.getElementById('liveDot').className = 'live';
      renderStatus(d);
    })
    .catch(function () { document.getElementById('liveDot').className = 'live off'; });
}

/* ---------- тест серверов ---------- */
function srvCard(role, ip, port, read, write) {
  return '<div class="srvcard"><div class="role">' + role + '</div>'
       + '<div class="ip">' + esc(ip) + (port ? ':' + esc(port) : '') + '</div>'
       + '<div class="rw">чтение <b>' + esc(read) + '</b> мс · запись <b>' + esc(write) + '</b> мс</div></div>';
}

function loadServers() {
  var box = document.getElementById('srvBox');
  if (window.__MOCK_SYNC__) {
    box.innerHTML = window.__MOCK_SYNC__.servers.map(function (s) {
      return srvCard(s.role, s.ip, s.port, s.read, s.write);
    }).join('');
    document.getElementById('srvHint').textContent = '(фиктивные данные превью)';
    return;
  }
  box.innerHTML = '<span class="srvload">идёт тестирование серверов (чтение/запись)…</span>';
  fetch('syncData.jsp?mode=servers', { credentials: 'same-origin' })
    .then(function (r) { return r.json(); })
    .then(function (d) {
      var h = '';
      if (d.main) h += srvCard('Основной', d.main.ip, d.main.port, d.main.read, d.main.write);
      if (d.control) h += srvCard('Контрольный', d.control.ip, d.control.port, d.control.read, d.control.write);
      var sl = d.slaves || [];
      for (var i = 0; i < sl.length; i++) h += srvCard('Резервный', sl[i].ip, sl[i].port, sl[i].read, sl[i].write);
      box.innerHTML = h || '<span class="srvload">серверы не найдены</span>';
      document.getElementById('srvHint').textContent = '(обновлено ' + new Date().toLocaleTimeString('ru-RU') + ')';
    })
    .catch(function () { box.innerHTML = '<span class="srvload">не удалось получить данные серверов</span>'; });
}

/* ---------- действия ---------- */
function busy(btns, on) {
  for (var i = 0; i < btns.length; i++) {
    if (ADMIN) btns[i].disabled = on;
    btns[i].style.opacity = on ? '.55' : '';
  }
}

function act(action, table) {
  if (!ADMIN) { showBanner('Недостаточно прав для управления синхронизацией (нужен уровень доступа 0-1)', 'warn'); return; }
  var btnMap = {
    start_mysql: ['btnMyStart', 'btnMyStop'],
    stop_mysql: ['btnMyStart', 'btnMyStop'],
    start_mssql: ['btnMsStart', 'btnMsStop'],
    stop_mssql: ['btnMsStart', 'btnMsStop'],
    test_mssql: ['btnMsTest'],
    check_columns: ['btnCols'],
    check_dups: ['btnDups']
  };
  var btns = (btnMap[action] || []).map(function (i) { return document.getElementById(i); });
  busy(btns, true);
  var body = 'action=' + encodeURIComponent(action) + (table ? '&table=' + encodeURIComponent(table) : '');
  fetch('syncData.jsp', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
    body: body
  })
  .then(function (r) { return r.json().then(function (d) { return { status: r.status, d: d }; }); })
  .then(function (res) {
    busy(btns, false);
    if (res.status === 401) { location.href = 'login.jsp'; return; }
    if (res.status === 403) { showBanner('Недостаточно прав для управления синхронизацией', 'warn'); return; }
    if (res.d.ok) {
      var extra = '';
      if (res.d.results) {
        extra = '<div style="margin-top:6px;font-size:12px">' +
          res.d.results.map(function (r2) { return esc(r2.table) + ': ' + esc(r2.result); }).join('<br>') + '</div>';
      }
      showBanner(esc(res.d.message) + extra, 'ok');
    } else {
      showBanner(esc(res.d.message || 'Команда не выполнена'), 'err');
    }
    setTimeout(function () { loadStatus(); loadLog(); }, 700);
  })
  .catch(function (e) {
    busy(btns, false);
    showBanner('Ошибка запроса: ' + esc(e), 'err');
  });
}

/* ---------- события ---------- */
document.getElementById('btnMyStart').onclick = function () { act('start_mysql'); };
document.getElementById('btnMyStop').onclick = function () { act('stop_mysql'); };
document.getElementById('btnMsStart').onclick = function () { act('start_mssql', 'all'); };
document.getElementById('btnMsStop').onclick = function () { act('stop_mssql', 'all'); };
document.getElementById('btnSrv').onclick = loadServers;
document.getElementById('btnMsTest').onclick = function () { act('test_mssql'); };
document.getElementById('btnCols').onclick = function () { act('check_columns', document.getElementById('dupTable').value); };
document.getElementById('btnDups').onclick = function () { act('check_dups', document.getElementById('dupTable').value); };

document.getElementById('filt').addEventListener('click', function (e) {
  var b = e.target.closest('button');
  if (!b) return;
  filter = b.getAttribute('data-f');
  var all = this.querySelectorAll('button');
  for (var i = 0; i < all.length; i++) all[i].className = all[i] === b ? 'active' : '';
  renderLog();
});

document.getElementById('pauseBtn').onclick = function () {
  paused = !paused;
  this.textContent = paused ? '▶ Продолжить' : '⏸ Пауза';
};

document.getElementById('logBox').addEventListener('click', function (e) {
  var b = e.target.closest('.detlink');
  if (!b) return;
  var d = document.getElementById('d' + b.getAttribute('data-t'));
  if (d) d.className = d.className === 'det' ? 'det open' : 'det';
});

setInterval(function () { if (!paused) loadLog(); }, 2000);
setInterval(function () { if (!paused) loadStatus(); }, 5000);
loadStatus();
loadLog();
loadServers();
</script>
</body>
</html>
