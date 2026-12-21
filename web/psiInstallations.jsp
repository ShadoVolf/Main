<%--
  ============================================================================
  Модуль "ПСИ - Установки": дашборд контроля состояния синхронизации установок.

  Показывает для каждой установки из таблицы Program_Options_ID:
    - текущий статус клиента (Program_Status: ONLINE/OPEN, свежесть статуса);
    - состояние синхронизации (последний записанный файл из таблицы files,
      последние события Sync_LOG);
    - ошибки (ErrorLog) по каждой установке и общий журнал;
    - кнопку "Открыть web" - переход к web-интерфейсу установки по колонке WEB
      (PythonHTTP - проект TCH2200, JavaHTTP - проект JavaSync_New).

  Данные: опрос psiInstallationsData.jsp каждые 10 секунд (можно поставить
  на паузу). Стиль - как новый интерфейс портала (index.html, monitor.jsp).
  Доступ: AccessLevel <= 10 (как на index.jsp).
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
<html lang="ru"><head><meta charset="utf-8"><title>НПК-2 — ПСИ Установки</title>
<meta http-equiv="refresh" content="0; URL=login.jsp"></head>
<body style="font-family:'Segoe UI',Arial,sans-serif;background:#f1f5f9">
<div style="max-width:600px;margin:80px auto;background:#fffbeb;border:1px solid #fcd34d;color:#92400e;padding:18px;border-radius:10px">
Требуется вход на портал. Перенаправление на страницу входа…
</div></body></html>
<%
        return;
    }
%>
<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<title>НПК-2 — ПСИ: Установки</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  * { box-sizing: border-box; }
  body { font-family: 'Segoe UI', Arial, sans-serif; background:#0f172a; color:#e2e8f0; margin:0; }
  .wrap { max-width: 1300px; margin: 0 auto; padding: 20px; }
  h1 { font-size: 22px; margin: 0 0 4px; color:#fff; }
  .sub { color:#94a3b8; font-size: 13px; margin-bottom: 18px; }
  .nav { margin-bottom: 14px; font-size: 13px; }
  .nav a { color:#7dd3fc; text-decoration:none; margin-right: 14px; }
  .kpis { display:grid; grid-template-columns: repeat(4, 1fr); gap: 12px; margin-bottom: 16px; }
  .kpi { background:#1e293b; border:1px solid #334155; border-radius: 10px; padding: 14px; }
  .kpi .v { font-size: 26px; font-weight: 700; color:#fff; }
  .kpi .l { font-size: 11px; color:#94a3b8; margin-top: 3px; }
  .kpi.err .v { color:#f87171; }
  .kpi.ok .v { color:#4ade80; }
  .ctr { display:flex; flex-wrap:wrap; gap:8px; align-items:center; margin-bottom: 14px; font-size: 12px; color:#94a3b8; }
  .ctr input, .ctr select { background:#1e293b; color:#e2e8f0; border:1px solid #334155; border-radius: 7px; padding: 6px 10px; font-size: 12px; }
  .ctr input { width: 240px; }
  .ctr button { background:#334155; color:#e2e8f0; border:none; border-radius: 7px; padding: 6px 14px; font-size: 12px; cursor:pointer; }
  .ctr button:hover { background:#475569; }
  .banner { display:none; background:#7f1d1d; color:#fecaca; border:1px solid #b91c1c; border-radius: 8px; padding: 10px 14px; font-size: 13px; margin-bottom: 14px; }
  .banner.warn { background:#78350f; border-color:#b45309; color:#fcd34d; }
  .insts { display:grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 12px; margin-bottom: 16px; }
  .inst { background:#1e293b; border:1px solid #334155; border-radius: 10px; padding: 13px; display:flex; flex-direction:column; }
  .ihead { display:flex; justify-content:space-between; align-items:center; gap:8px; }
  .iname { font-weight:700; font-size:14px; color:#fff; }
  .iname .mach { color:#7dd3fc; font-weight:600; }
  .st { display:inline-block; padding:2px 9px; border-radius: 8px; font-size: 10px; font-weight:700; white-space:nowrap; }
  .st.online { background:#14532d; color:#4ade80; }
  .st.open { background:#1e3a8a; color:#93c5fd; }
  .st.off { background:#7f1d1d; color:#fca5a5; }
  .st.none { background:#334155; color:#cbd5e1; }
  .meta { font-size: 11px; color:#64748b; margin: 4px 0 8px; }
  .kv { display:flex; justify-content:space-between; font-size: 12px; color:#94a3b8; margin-top: 4px; gap: 10px; }
  .kv b { color:#e2e8f0; font-weight:600; text-align:right; }
  .chip { display:inline-block; padding:1px 8px; border-radius: 6px; font-size: 10px; font-weight:700; background:#164e63; color:#67e8f9; }
  .sync { margin-top: 10px; border-radius: 8px; padding: 8px 10px; font-size: 12px; font-weight: 600; }
  .sync .when { display:block; font-weight: 400; font-size: 11px; color:#94a3b8; margin-top: 2px; }
  .sync.ok { background:#14532d; color:#4ade80; }
  .sync.wait { background:#713f12; color:#fcd34d; }
  .sync.bad { background:#7f1d1d; color:#fca5a5; }
  .sync.none { background:#273449; color:#94a3b8; }
  .lf { margin-top: 10px; background:#0f172a; border:1px solid #334155; border-radius: 8px; padding: 8px 10px; }
  .lf .lbl { font-size: 10px; color:#94a3b8; text-transform: uppercase; letter-spacing: .5px; margin-bottom: 3px; }
  .lf .fname { font-size: 12px; color:#e2e8f0; word-break: break-all; }
  .lf .fmeta { font-size: 11px; color:#64748b; margin-top: 3px; }
  .lf .empty { font-size: 12px; color:#64748b; font-style: italic; }
  .errs { margin-top: 10px; }
  .errs .lbl { font-size: 10px; color:#94a3b8; text-transform: uppercase; letter-spacing: .5px; margin-bottom: 3px; }
  .err { display:flex; gap: 6px; align-items:flex-start; font-size: 11px; color:#fca5a5; margin-top: 4px; }
  .err .lv { flex:none; display:inline-block; padding:1px 7px; border-radius: 6px; font-size: 9px; font-weight:700; background:#7f1d1d; color:#fecaca; margin-top:1px; }
  .err .d { color:#94a3b8; flex:none; }
  .oknote { font-size: 11px; color:#4ade80; }
  .w2200 { margin-top: 10px; border-radius: 8px; padding: 8px 10px; background:#0f172a; border:1px solid #334155; }
  .w2200 .lbl { font-size: 11px; color:#94a3b8; font-weight: 700; margin-bottom: 6px; }
  .wcam { display:flex; flex-wrap: wrap; gap: 8px; align-items:center; font-size: 12px; color:#94a3b8; margin-top: 4px; }
  .wcam .wname { color:#e2e8f0; font-weight: 600; }
  .wcam .st { margin: 0; }
  .wcam .st.run { background:#14532d; color:#4ade80; }
  .wcam .st.stop { background:#7f1d1d; color:#fca5a5; }
  .wcam .st.stale { background:#334155; color:#cbd5e1; }
  .wcam .temps { color:#94a3b8; }
  .alm { display:inline-block; padding:1px 8px; border-radius: 6px; font-size: 10px; font-weight:700; }
  .alm.ok { background:#164e63; color:#67e8f9; }
  .alm.warning { background:#713f12; color:#fcd34d; }
  .alm.error { background:#7f1d1d; color:#fecaca; }
  .wshot { margin-top: 8px; }
  .wshot a { display:block; border-radius: 6px; overflow:hidden; }
  .wshot img { display:block; width:100%; height:auto; background:#0f172a; border:0; }
  .acts { margin-top: 12px; }
  .btn { display:inline-block; background:#334155; color:#e2e8f0; border:none; border-radius: 7px; padding: 7px 14px; font-size: 12px; cursor:pointer; text-decoration:none; }
  .btn:hover { background:#0369a1; color:#fff; }
  .grid2 { display:grid; grid-template-columns: 1fr 1fr; gap: 12px; }
  .panel { background:#1e293b; border:1px solid #334155; border-radius: 10px; padding: 13px; min-width:0; }
  .panel h2 { font-size: 14px; margin: 0 0 10px; color:#e2e8f0; }
  table { width: 100%; border-collapse: collapse; font-size: 12px; }
  th { text-align: left; color:#94a3b8; border-bottom: 1px solid #334155; padding: 5px 8px; font-weight: 600; }
  td { border-bottom: 1px solid #1e293b; padding: 5px 8px; vertical-align: top; color:#cbd5e1; word-break: break-word; overflow-wrap: anywhere; }
  .mono { font-family: Consolas, monospace; }
  .live { display:inline-block; width:9px; height:9px; border-radius: 50%; background:#4ade80; margin-right: 6px; animation: pulse 1.5s infinite; }
  @keyframes pulse { 0% {opacity: 1} 50% {opacity: .35} 100% {opacity: 1} }
  .scroll { max-height: 300px; overflow: auto; }
  .scroll::-webkit-scrollbar { width: 8px; }
  .scroll::-webkit-scrollbar-thumb { background:#334155; border-radius: 4px; }
  @media (max-width: 700px) {
    .kpis { grid-template-columns: repeat(2, 1fr); }
    .grid2 { grid-template-columns: 1fr; }
    .ctr input { width: 100%; }
    .wrap { padding: 12px; }
  }
</style>
</head>
<body>
<div class="wrap">
  <div class="nav">
    <a href="index.jsp">Портал НПК-2</a>
    <a href="MeasureSelect?Select=1">ПСИ</a>
  </div>
  <h1><span class="live" id="liveDot"></span>ПСИ — Установки: состояние синхронизации</h1>
  <div class="sub">Контроль установок из таблицы Program_Options_ID: статус клиента, последний записанный файл, ошибки и переход к web-интерфейсу установки (WEB: PythonHTTP — TCH2200, JavaHTTP — JavaSync_New). Опрос каждые 10 секунд.</div>

  <div class="kpis">
    <div class="kpi"><div class="v" id="kTotal">—</div><div class="l">Установок всего</div></div>
    <div class="kpi ok"><div class="v" id="kOnline">—</div><div class="l">На связи</div></div>
    <div class="kpi"><div class="v" id="kWeb">—</div><div class="l">С web-интерфейсом</div></div>
    <div class="kpi err"><div class="v" id="kErr">—</div><div class="l">С ошибками</div></div>
  </div>

  <div class="ctr">
    <input type="text" id="q" placeholder="Поиск: серийный номер, IP, установка…" oninput="applyFilter()">
    <select id="flt" onchange="applyFilter()">
      <option value="all">Все установки</option>
      <option value="online">Только на связи</option>
      <option value="web">Только с web-интерфейсом</option>
      <option value="errors">Только с ошибками</option>
      <option value="PythonHTTP">Клиент PythonHTTP (TCH2200)</option>
      <option value="JavaHTTP">Клиент JavaHTTP (JavaSync_New)</option>
    </select>
    <button onclick="toggleAuto()" id="autoBtn">Пауза</button>
    <button onclick="loadData()">Обновить</button>
    <span>обновлено: <span id="genAt">—</span></span>
  </div>

  <div class="banner" id="banner"></div>
  <div class="insts" id="instGrid"></div>

  <div class="grid2">
    <div class="panel">
      <h2>Последние события синхронизации (Sync_LOG)</h2>
      <div class="scroll"><table><thead><tr><th>Время</th><th>Установка</th><th>Событие</th></tr></thead><tbody id="logBody"></tbody></table></div>
    </div>
    <div class="panel">
      <h2>Последние ошибки (ErrorLog)</h2>
      <div class="scroll"><table><thead><tr><th>Время</th><th>Установка</th><th>Ошибка</th></tr></thead><tbody id="erBody"></tbody></table></div>
    </div>
  </div>
</div>
<script>
var auto = true;
var DATA = null;

function esc(s) {
  return String(s == null ? '' : s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
}

function fmtBytes(n) {
  n = Number(n);
  if (!n || isNaN(n)) return '';
  var u = ['Б','КБ','МБ','ГБ','ТБ'], i = 0;
  while (n >= 1024 && i < u.length - 1) { n /= 1024; i++; }
  return (i === 0 ? n : n.toFixed(1)) + ' ' + u[i];
}

/* "yyyy-MM-dd HH:mm:ss" -> "dd.MM HH:mm:ss" */
function fmtDate(s) {
  if (!s) return '';
  var p = String(s).split(/[ \-:]/);
  if (p.length < 6) return String(s);
  return p[2] + '.' + p[1] + ' ' + p[3] + ':' + p[4] + ':' + p[5];
}

function ago(ms, nowMs) {
  if (!ms) return '';
  var d = Math.max(0, nowMs - ms), m = Math.floor(d / 60000);
  if (m < 1) return 'только что';
  if (m < 60) return m + ' мин назад';
  var h = Math.floor(m / 60);
  if (h < 24) return h + ' ч назад';
  return Math.floor(h / 24) + ' сут назад';
}

function showBanner(text, warn) {
  var b = document.getElementById('banner');
  b.innerHTML = text;
  b.className = 'banner' + (warn ? ' warn' : '');
  b.style.display = 'block';
}

function hideBanner() {
  var b = document.getElementById('banner');
  b.style.display = 'none';
}

function statusInfo(i) {
  if (i.statusFresh && String(i.status).toUpperCase() === 'OPEN')
    return { cls:'open', txt:'Открыта', title:'Статус OPEN от ' + i.statusDate };
  if (i.statusFresh)
    return { cls:'online', txt:'В сети', title:'Статус ' + i.status + ' от ' + i.statusDate };
  if (i.status)
    return { cls:'off', txt:'Не в сети', title:'Последний статус ' + i.status + ' от ' + i.statusDate };
  return { cls:'none', txt:'Нет данных', title:'Статус клиента не фиксировался (Program_Status)' };
}

function syncInfo(i, nowMs) {
  var act = Math.max(Number(i.lastFile.ms || 0), Number(i.lastLog.ms || 0));
  if (!act) return { cls:'none', txt:'Синхронизация: записей нет', when:'Файлы и события Sync_LOG не найдены' };
  var d = nowMs - act;
  var when = 'последняя запись: ' + fmtDate(Number(i.lastFile.ms||0) >= Number(i.lastLog.ms||0) ? i.lastFile.time : i.lastLog.date) +
             ' (' + ago(act, nowMs) + ')';
  if (d <= 3600000) return { cls:'ok', txt:'Синхронизация: активна', when: when };
  if (d <= 86400000) return { cls:'wait', txt:'Синхронизация: ожидание данных', when: when };
  return { cls:'bad', txt:'Синхронизация: нет данных более суток', when: when };
}

// ===== Модуль «Состояние W2200» (ветка w2200-status-screens) =====
// Данные: w2200Data.jsp (таблицы w2200_status/w2200_screens на сервере).
// Карточка установки показывает последнее состояние каждой камеры:
// «Работаем/Стоим», Set/Actual, тревогу OK/WARNING/ERROR и миниатюру
// последнего скриншота экрана (клик — полноразмерный PNG w2200Shot.jsp).
// Данные w2200Data.jsp (последний успешный опрос) или null. Объявление
// обязательно: w2200CamMap/w2200LastScreen читают W2200 и ДО первого
// ответа модуля — чтение необъявленной переменной даёт ReferenceError
// «W2200 is not defined» и ломает отрисовку всех карточек дашборда.
var W2200 = null;
function w2200CamMap(instId){
  var m = {};
  if (!W2200 || !W2200.installations) return m;
  for (var i = 0; i < W2200.installations.length; i++){
    var inst = W2200.installations[i];
    if (String(inst.id) !== String(instId)) continue;
    for (var k = 0; k < (inst.cameras || []).length; k++){
      m[inst.cameras[k].camera] = inst.cameras[k];
    }
  }
  return m;
}
function w2200LastScreen(instId){
  if (!W2200 || !W2200.screens) return null;
  for (var i = 0; i < W2200.screens.length; i++){
    if (String(W2200.screens[i].programId) === String(instId)) return W2200.screens[i];
  }
  return null;
}
function w2200Html(i){
  var cams = w2200CamMap(i.id);
  var keys = [];
  for (var k in cams) keys.push(k);
  if (keys.length === 0 && !w2200LastScreen(i.id)) return ''; // нет данных W2200 - блок не показываем
  var h = '';
  h += '<div class="w2200"><div class="lbl">Камеры W2200 <a style="color:#7dd3fc;text-decoration:none;font-weight:600" href="w2200.jsp">подробнее &#8599;</a></div>';
  keys.sort(function(a, b){ return parseInt(a, 10) - parseInt(b, 10); });
  for (var c = 0; c < keys.length; c++){
    var cam = cams[keys[c]];
    var runCls = cam.fresh ? (cam.status === 'RUN' ? 'run' : 'stop') : 'stale';
    var runTxt = cam.fresh ? (cam.statusRu || cam.status) : 'нет данных';
    var a = (cam.alarm || 'OK').toUpperCase();
    var almCls = a === 'ERROR' ? 'error' : (a === 'WARNING' ? 'warning' : 'ok');
    var s = parseFloat(cam.setTemp), t = parseFloat(cam.actualTemp);
    var diff = (isNaN(s) || isNaN(t)) ? '' : (Math.abs(s - t)).toFixed(2);
    h += '<div class="wcam">'
      + '<span class="wname">Камера ' + esc(keys[c]) + '</span>'
      + '<span class="st ' + runCls + '">' + esc(runTxt) + '</span>'
      + '<span class="temps mono">Set ' + (cam.set ? esc(cam.set) : '—') + ' · Actual ' + (cam.actual ? esc(cam.actual) : '—') + (diff ? ' · |Δ| ' + diff : '') + '</span>'
      + (cam.alarm ? '<span class="alm ' + almCls + '">' + esc(a) + '</span>' : '')
      + '</div>';
  }
  var sc = w2200LastScreen(i.id);
  if (sc){
    h += '<div class="wshot"><a href="w2200Shot.jsp?ID=' + encodeURIComponent(sc.id) + '" target="_blank" title="Скриншот экрана установки от ' + esc(sc.dateTime) + '">'
      + '<img loading="lazy" src="w2200Shot.jsp?ID=' + encodeURIComponent(sc.id) + '&thumb=1" alt="Скриншот W2200"></a></div>';
  }
  h += '</div>';
  return h;
}
function loadW2200(){
  // Текст парсим вручную: если w2200Data.jsp вернул HTML (ошибка JSP),
  // модуль просто не показывается, а не роняет страницу
  fetch('w2200Data.jsp', { credentials: 'same-origin' })
    .then(function(r){ return r.text(); })
    .then(function(t){
      var d;
      try { d = JSON.parse(t); } catch (e) { return; } // не JSON - модуль недоступен
      if (d && d.installations) { W2200 = d; }
      if (DATA) render(DATA);
    })
    .catch(function(){ /* модуль недоступен - карточки просто без блока W2200 */ });
}
loadW2200();
setInterval(loadW2200, 30000);

function cardHtml(i, nowMs) {
  var st = statusInfo(i);
  var sy = syncInfo(i, nowMs);
  var h = '';
  h += '<div class="inst" data-id="' + esc(i.id) + '">';
  h += '<div class="ihead"><div class="iname"><span class="dot" style="display:inline-block;width:8px;height:8px;border-radius:50%;margin-right:6px;background:' +
       (st.cls === 'online' ? '#4ade80' : (st.cls === 'open' ? '#60a5fa' : (st.cls === 'off' ? '#f87171' : '#64748b'))) +
       '"></span>Сер. ' + (esc(i.serial) || '—') +
       (i.machine ? ' <span class="mach">' + esc(i.machine) + '</span>' : '') + '</div>' +
       '<span class="st ' + st.cls + '" title="' + esc(st.title) + '">' + st.txt + '</span></div>';
  h += '<div class="meta">ID ' + esc(i.id) + ' · ' + (esc(i.ip) || 'IP нет') + (i.dateRegistration ? ' · рег. ' + esc(i.dateRegistration) : '') + '</div>';
  h += '<div class="kv"><span>ПО клиента</span><b>' + (esc(i.type) || '—') + '</b></div>';
  h += '<div class="kv"><span>Тип клиента (WEB)</span><b>' + (i.web ? '<span class="chip">' + esc(i.web) + '</span>' : '—') + '</b></div>';
  h += '<div class="sync ' + sy.cls + '">' + esc(sy.txt) + '<span class="when">' + esc(sy.when) + '</span></div>';
  h += '<div class="lf"><div class="lbl">Последний записанный файл</div>';
  if (i.lastFile && i.lastFile.name) {
    h += '<div class="fname mono">' + esc(i.lastFile.name) + '</div>' +
         '<div class="fmeta">' + [fmtBytes(i.lastFile.size), fmtDate(i.lastFile.time),
           i.lastFile.complete === '1' ? 'записан в БД' : 'не завершён'].filter(Boolean).join(' · ') + '</div>';
  } else {
    h += '<div class="empty">записей файлов нет</div>';
  }
  h += '</div>';
  h += '<div class="errs"><div class="lbl">Ошибки</div>';
  if (i.errors && i.errors.length) {
    for (var k = 0; k < i.errors.length; k++) {
      h += '<div class="err"><span class="lv">ERROR</span><span class="d">' + esc(fmtDate(i.errors[k].date)) + '</span><span>' + esc(i.errors[k].message) + '</span></div>';
    }
  } else {
    h += '<span class="oknote">Ошибок нет</span>';
  }
  h += '</div>';
  h += w2200Html(i);
  h += '<div class="acts">';
  if (i.webUrl) {
    h += '<a class="btn webbtn" data-url="' + esc(i.webUrl) + '" href="' + esc(i.webUrl) + '" target="_blank" rel="noopener"' +
         ' title="Открыть web-интерфейс установки — автовход под вашей учётной записью портала">Открыть web установки' +
         (i.web ? ' (' + esc(i.web) + ')' : '') + ' &#8599;</a>';
  } else {
    h += '<span style="font-size:11px;color:#64748b">Web-интерфейс не указан (колонка WEB пуста)</span>';
  }
  h += '</div></div>';
  return h;
}

function render(d) {
  DATA = d;
  var nowMs = Number(d.nowMs || Date.now());
  var list = d.installations || [];
  document.getElementById('kTotal').textContent = list.length;
  var online = 0, web = 0, err = 0;
  for (var i = 0; i < list.length; i++) {
    if (list[i].statusFresh) online++;
    if (list[i].webUrl) web++;
    if (list[i].errors && list[i].errors.length) err++;
  }
  document.getElementById('kOnline').textContent = online;
  document.getElementById('kWeb').textContent = web;
  document.getElementById('kErr').textContent = err;

  var g = document.getElementById('instGrid'), html = '';
  for (var j = 0; j < list.length; j++) html += cardHtml(list[j], nowMs);
  g.innerHTML = html || '<div style="color:#94a3b8;font-size:13px">Установки в таблице Program_Options_ID не найдены</div>';
  applyFilter();

  var lb = document.getElementById('logBody'), ehtml = '', rhtml = '';
  var logs = d.recentLogs || [];
  for (var a = 0; a < logs.length; a++) {
    ehtml += '<tr><td class="mono">' + esc(fmtDate(logs[a].date)) + '</td><td>' + esc(logs[a].programId) + '</td><td>' + esc(logs[a].message) + '</td></tr>';
  }
  lb.innerHTML = ehtml || '<tr><td colspan="3" style="color:#64748b">Записей нет</td></tr>';
  var errs = d.recentErrors || [];
  for (var b = 0; b < errs.length; b++) {
    rhtml += '<tr><td class="mono">' + esc(fmtDate(errs[b].date)) + '</td><td>' + esc(errs[b].programId) + '</td><td style="color:#fca5a5">' + esc(errs[b].message) + '</td></tr>';
  }
  document.getElementById('erBody').innerHTML = rhtml || '<tr><td colspan="3" style="color:#64748b">Ошибок нет</td></tr>';

  document.getElementById('genAt').textContent = d.generated || '—';
}

function applyFilter() {
  var q = document.getElementById('q').value.toLowerCase();
  var f = document.getElementById('flt').value;
  var cards = document.getElementById('instGrid').children;
  var list = (DATA && DATA.installations) || [];
  for (var i = 0; i < cards.length; i++) {
    var card = cards[i], id = card.getAttribute('data-id'), rec = null;
    for (var j = 0; j < list.length; j++) if (String(list[j].id) === String(id)) { rec = list[j]; break; }
    if (!rec) continue;
    var ok = true;
    if (f === 'online') ok = !!rec.statusFresh;
    else if (f === 'web') ok = !!rec.webUrl;
    else if (f === 'errors') ok = !!(rec.errors && rec.errors.length);
    else if (f === 'PythonHTTP' || f === 'JavaHTTP') ok = rec.web === f;
    if (ok && q) {
      var hay = [rec.serial, rec.ip, rec.machine, rec.type, rec.id,
                 rec.lastFile && rec.lastFile.name ? rec.lastFile.name : ''].join(' ').toLowerCase();
      ok = hay.indexOf(q) >= 0;
    }
    card.style.display = ok ? '' : 'none';
  }
}

function loadData() {
  if (window.__MOCK_DATA__) { render(window.__MOCK_DATA__); return; }
  fetch('psiInstallationsData.jsp', { credentials: 'same-origin' })
    .then(function(r) {
      return r.json().then(function(d){ return { ok: r.ok, status: r.status, d: d }; });
    })
    .then(function(res) {
      if (res.status === 401) {
        document.getElementById('liveDot').style.background = '#f87171';
        showBanner('Сессия истекла. <a style="color:#fecaca" href="login.jsp">Войти на портал</a>');
        return;
      }
      if (!res.ok) {
        document.getElementById('liveDot').style.background = '#f87171';
        showBanner('Ошибка загрузки данных (HTTP ' + res.status + ')');
        return;
      }
      document.getElementById('liveDot').style.background = '#4ade80';
      hideBanner();
      render(res.d);
      if (res.d.error) showBanner('Предупреждение БД: ' + esc(res.d.error), true);
    })
    .catch(function(e) {
      document.getElementById('liveDot').style.background = '#f87171';
      showBanner('Не удалось получить данные с сервера: ' + esc(e));
    });
}

function toggleAuto() {
  auto = !auto;
  document.getElementById('autoBtn').textContent = auto ? 'Пауза' : 'Продолжить';
}

// ===== Автовход в web-интерфейс установки =====
// Синхропрограммы (TCH2200/PythonHTTP и JavaSync_New/JavaHTTP) принимают
// POST /login с полями username/password и проверяют ту же таблицу
// «пользователи», что и вход на сайт. Поэтому по клику отправляем форму
// входа с Name и паролем текущего пользователя портала (webLogin из
// psiInstallationsData.jsp) - вводить логин и пароль не нужно.
function openWeb(a) {
  var wl = (DATA && DATA.webLogin) || {};
  // учётных данных нет (пустой Name/пароль) - оставляем обычную ссылку:
  // откроется стандартная форма входа установки
  if (!wl.user || !wl.pass) return true;
  var base = a.getAttribute('data-url').replace(/\/+$/, '');
  var f = document.createElement('form');
  f.method = 'POST';
  f.action = base + '/login';
  f.target = '_blank';
  f.style.display = 'none';
  var mk = function(name, value) {
    var el = document.createElement('input');
    el.type = 'hidden';
    el.name = name;
    el.value = value;
    f.appendChild(el);
  };
  mk('username', wl.user);
  mk('password', wl.pass);
  mk('next', '/');
  document.body.appendChild(f);
  f.submit();
  setTimeout(function() { if (f.parentNode) f.parentNode.removeChild(f); }, 0);
  return false;
}

// клики по кнопкам «Открыть web установки» (карточки перерисовываются,
// поэтому слушаем контейнер, а не сами ссылки)
document.getElementById('instGrid').addEventListener('click', function(e) {
  var t = e.target;
  while (t && t !== this) {
    if (t.className && t.className.indexOf('webbtn') >= 0) {
      if (openWeb(t) === false) e.preventDefault();
      return;
    }
    t = t.parentNode;
  }
});

setInterval(function() { if (auto) loadData(); }, 10000);
loadData();
</script>
</body>
</html>
