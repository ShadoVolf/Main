<%--
  ============================================================================
  Модуль "Состояние установки W2200": страница состояния камер и скриншотов.

  Показывает:
    - карточки установок и их камер: статус «Работаем/Стоим» (RUN/STOP),
      температуры Set/Actual, признак тревоги OK/WARNING/ERROR
      (превышение |Set-Actual| > dt дольше deltaTime/ErrorTime — клиент
      JavaSync_New контролирует и присылает в поле Alarm);
    - серийный номер установки РЯДОМ с номером из Program_ID (28.12.2026:
      раньше карточка показывала только Program_ID; серийный берётся из
      справочника Program_Options_ID — поле installations[].serial
      JSON w2200Data.jsp; нет записи — показывается только номер);
    - галерею последних скриншотов экрана установки: аннотированные PNG
      (рамки вокруг индикаторов и полей, подписи «Работаем/Стоим» и
      температур) — по клику открывается полноразмерный скриншот
      (w2200Shot.jsp?ID=..);
    - журнал последних записей состояния.

  Данные: опрос w2200Data.jsp каждые 15 секунд. Стиль — как psiInstallations.jsp.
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
<html lang="ru"><head><meta charset="utf-8"><title>НПК-2 — Состояние W2200</title>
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
<title>НПК-2 — Состояние установки W2200</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  * { box-sizing: border-box; }
  body { font-family: 'Segoe UI', Arial, sans-serif; background:#0f172a; color:#e2e8f0; margin:0; }
  .wrap { max-width: 1300px; margin: 0 auto; padding: 20px; }
  h1 { font-size: 22px; margin: 0 0 4px; color:#fff; }
  .sub { color:#94a3b8; font-size: 13px; margin-bottom: 18px; }
  .nav { margin-bottom: 14px; font-size: 13px; }
  .nav a { color:#7dd3fc; text-decoration:none; margin-right: 14px; }
  h2 { font-size: 17px; color:#fff; margin: 22px 0 10px; }
  .kpis { display:grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 12px; margin-bottom: 16px; }
  .kpi { background:#1e293b; border:1px solid #334155; border-radius: 10px; padding: 14px; }
  .kpi .v { font-size: 26px; font-weight: 700; color:#fff; }
  .kpi .l { font-size: 11px; color:#94a3b8; margin-top: 3px; }
  .kpi.err .v { color:#f87171; }
  .kpi.warn .v { color:#fcd34d; }
  .kpi.ok .v { color:#4ade80; }
  .insts { display:grid; grid-template-columns: repeat(auto-fill, minmax(330px, 1fr)); gap: 12px; margin-bottom: 16px; }
  .inst { background:#1e293b; border:1px solid #334155; border-radius: 10px; padding: 13px; }
  .iname { font-weight:700; font-size:14px; color:#fff; margin-bottom: 8px; }
  .iname .mach { color:#7dd3fc; font-weight:600; }
  .cam { border-radius: 8px; padding: 10px 12px; margin-top: 8px; background:#0f172a; border:1px solid #334155; }
  .cam .head { display:flex; justify-content:space-between; align-items:center; gap:8px; }
  .cam .ttl { font-weight:700; font-size:13px; color:#e2e8f0; }
  .st { display:inline-block; padding:2px 9px; border-radius: 8px; font-size: 10px; font-weight:700; white-space:nowrap; }
  .st.run { background:#14532d; color:#4ade80; }
  .st.stop { background:#7f1d1d; color:#fca5a5; }
  .st.stale { background:#334155; color:#cbd5e1; }
  .alm { display:inline-block; padding:2px 9px; border-radius: 8px; font-size: 10px; font-weight:700; white-space:nowrap; }
  .alm.ok { background:#164e63; color:#67e8f9; }
  .alm.warning { background:#713f12; color:#fcd34d; }
  .alm.error { background:#7f1d1d; color:#fecaca; }
  .kv { display:flex; justify-content:space-between; font-size: 12px; color:#94a3b8; margin-top: 4px; gap: 10px; }
  .kv b { color:#e2e8f0; font-weight:600; text-align:right; }
  .temp { display:flex; gap: 16px; margin-top: 8px; flex-wrap:wrap; }
  .temp .t { background:#1e293b; border:1px solid #334155; border-radius: 8px; padding: 8px 12px; min-width: 110px; }
  .temp .t .l { font-size: 10px; color:#94a3b8; text-transform: uppercase; letter-spacing: .5px; }
  .temp .t .v { font-size: 20px; font-weight: 700; color:#fff; font-variant-numeric: tabular-nums; }
  .screens { display:grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 12px; }
  .shot { background:#1e293b; border:1px solid #334155; border-radius: 10px; overflow:hidden; }
  .shot a { display:block; text-decoration:none; }
  .shot img { display:block; width:100%; height:auto; background:#0f172a; }
  .shot .cap { padding: 9px 12px; font-size: 12px; color:#94a3b8; display:flex; justify-content:space-between; gap:8px; align-items:center; flex-wrap:wrap; }
  .shot .cap b { color:#e2e8f0; }
  .shot .flag { font-size: 10px; font-weight:700; padding:1px 8px; border-radius: 6px; }
  .shot .flag.err { background:#7f1d1d; color:#fecaca; }
  .shot .flag.warn { background:#713f12; color:#fcd34d; }
  .shot .flag.ok { background:#164e63; color:#67e8f9; }
  .ctr { display:flex; flex-wrap:wrap; gap:8px; align-items:center; margin: 10px 0 14px; font-size: 12px; color:#94a3b8; }
  .ctr button { background:#334155; color:#e2e8f0; border:none; border-radius: 7px; padding: 6px 14px; font-size: 12px; cursor:pointer; }
  .ctr button:hover { background:#475569; }
  .ctr.on button { background:#14532d; }
  .banner { display:none; background:#7f1d1d; color:#fecaca; border:1px solid #b91c1c; border-radius: 8px; padding: 10px 14px; font-size: 13px; margin-bottom: 14px; }
  .empty { color:#64748b; font-size: 13px; background:#1e293b; border:1px dashed #334155; border-radius: 8px; padding: 18px; text-align:center; }
  .tblwrap { overflow-x:auto; }
  table.jrn { width:100%; border-collapse: collapse; font-size: 12px; }
  table.jrn th { text-align:left; color:#94a3b8; font-weight:600; padding: 8px 10px; border-bottom:1px solid #334155; white-space:nowrap; }
  table.jrn td { padding: 8px 10px; border-bottom:1px solid #1e293b; color:#e2e8f0; white-space:nowrap; }
  .foot { color:#64748b; font-size: 11px; margin-top: 18px; }
  @media (max-width: 640px){
    .wrap { padding: 12px; }
    .kpis { grid-template-columns: repeat(2, 1fr); }
    .temp { gap: 8px; }
    .temp .t { min-width: 0; flex: 1 1 40%; }
  }
</style>
</head>
<body>
<div class="wrap">
  <h1>Состояние установки W2200</h1>
  <div class="sub">Контроль камер по скриншотам экрана: статус «Работаем/Стоим», температуры Set/Actual, предупреждения о выходе на температуру. Обновление каждые 15 с.</div>
  <div class="nav">
    <a href="index.jsp">← Портал</a>
    <a href="psiInstallations.jsp">Установки</a>
    <a href="monitor.jsp">Синхронизация</a>
  </div>

  <div class="banner" id="banner"></div>

  <div class="kpis" id="kpis"></div>
  <div class="insts" id="insts"></div>

  <h2>Скриншоты экрана установки</h2>
  <div class="ctr">
    <button id="btnShot" type="button">Обновить скриншот вручную недоступно — ожидание следующего цикла</button>
    <span>Клик по скриншоту — полноразмерный PNG (аннотирован рамками и подписями статуса/температур).</span>
  </div>
  <div class="screens" id="screens"></div>

  <h2>Журнал последних записей</h2>
  <div class="tblwrap">
    <table class="jrn" id="jrn">
      <thead><tr><th>Время</th><th>Установка</th><th>Камера</th><th>Статус</th><th>Set</th><th>Actual</th><th>|Set−Actual|</th><th>Тревога</th></tr></thead>
      <tbody></tbody>
    </table>
  </div>

  <div class="foot">Клиент JavaSync_New снимает экран каждые N минут (ScreenShotIntervalMin), распознаёт камеры и шлёт состояние и скриншот на сервер (UploadScreenShot). Предупреждения: |Set−Actual| &gt; dt дольше deltaTime → warning; дольше ErrorTime → ошибка выхода камеры на температуру.</div>
</div>

<script>
var REFRESH_MS = 15000;
var timerId = null;
var lastData = null;

function el(id){ return document.getElementById(id); }
function esc(s){ return String(s == null ? "" : s).replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;").replace(/"/g,"&quot;"); }
function fmtSize(bytes){
  var n = parseInt(bytes, 10);
  if (isNaN(n) || n <= 0) return "";
  if (n > 1048576) return (n/1048576).toFixed(1) + " МБ";
  return Math.round(n/1024) + " КБ";
}
function fmtAgo(ms, nowMs){
  if (!ms) return "";
  var d = Math.max(0, nowMs - ms);
  var m = Math.floor(d/60000);
  if (m < 1) return "только что";
  if (m < 60) return m + " мин назад";
  var h = Math.floor(m/60);
  return h + " ч " + (m%60) + " мин назад";
}

function stClass(cam){
  if (!cam.fresh) return "stale";
  return cam.status === "RUN" ? "run" : "stop";
}
function stRu(cam){
  if (!cam.fresh) return "нет данных";
  return cam.statusRu || cam.status;
}
function almClass(alarm){
  var a = (alarm || "OK").toUpperCase();
  if (a === "ERROR") return "error";
  if (a === "WARNING") return "warning";
  return "ok";
}
function diffOf(cam){
  var s = parseFloat(cam.setTemp), a = parseFloat(cam.actualTemp);
  if (isNaN(s) || isNaN(a)) return "";
  return (Math.abs(s-a)).toFixed(2);
}

function render(d){
  lastData = d;
  var nowMs = d.nowMs || Date.now();
  el("banner").style.display = "none";

  // KPI
  var runs = 0, stops = 0, warns = 0, errors = 0, total = 0;
  for (var i = 0; i < (d.installations || []).length; i++){
    var inst = d.installations[i];
    for (var k = 0; k < (inst.cameras || []).length; k++){
      var cam = inst.cameras[k];
      total++;
      if (cam.fresh){ if (cam.status === "RUN") runs++; else stops++; }
      var a = (cam.alarm || "").toUpperCase();
      if (a === "ERROR") errors++;
      else if (a === "WARNING") warns++;
    }
  }
  var k = el("kpis");
  k.innerHTML =
    '<div class="kpi ok"><div class="v">' + runs + '</div><div class="l">Камер работает</div></div>' +
    '<div class="kpi' + (stops > 0 ? "" : "") + '"><div class="v">' + stops + '</div><div class="l">Камер остановлено</div></div>' +
    '<div class="kpi' + (warns > 0 ? " warn" : " ok") + '"><div class="v">' + warns + '</div><div class="l">Предупреждения</div></div>' +
    '<div class="kpi' + (errors > 0 ? " err" : " ok") + '"><div class="v">' + errors + '</div><div class="l">Ошибки температуры</div></div>';

  // Установки и камеры
  var ih = "";
  for (var i = 0; i < (d.installations || []).length; i++){
    var inst = d.installations[i];
    ih += '<div class="inst"><div class="iname">Установка №' + esc(inst.id) +
      (inst.serial ? ' <span class="mach">серийный №' + esc(inst.serial) + '</span>' : '') +
      ' <span class="mach">(' + esc(inst.ip) + ')</span></div>';
    for (var c = 0; c < (inst.cameras || []).length; c++){
      var cam = inst.cameras[c];
      ih += '<div class="cam">'
        + '<div class="head"><span class="ttl">Камера ' + esc(cam.camera) + '</span>'
        + '<span><span class="st ' + stClass(cam) + '">' + esc(stRu(cam)) + '</span> '
        + (cam.alarm ? '<span class="alm ' + almClass(cam.alarm) + '">' + esc(cam.alarm) + '</span>' : '') + '</span></div>'
        + '<div class="temp">'
        + '<div class="t"><div class="l">Set</div><div class="v">' + (cam.set ? esc(cam.set) : "—") + '</div></div>'
        + '<div class="t"><div class="l">Actual</div><div class="v">' + (cam.actual ? esc(cam.actual) : "—") + '</div></div>'
        + '<div class="t"><div class="l">|Set−Actual|</div><div class="v">' + (diffOf(cam) || "—") + '</div></div>'
        + '</div>'
        + '<div class="kv"><span>Запись</span><b>' + esc(cam.dateTime) + ' · ' + esc(fmtAgo(cam.ms, nowMs)) + '</b></div>'
        + '</div>';
    }
    ih += '</div>';
  }
  el("insts").innerHTML = ih || '<div class="empty">Нет данных от установок. Проверьте, что клиент JavaSync_New запущен и опция ScreenShotSyncronization=1 (страница «Настройки» клиента), сервер доступен.</div>';

  // Скриншоты
  var sh = "";
  for (var s = 0; s < (d.screens || []).length && s < 12; s++){
    var sc = d.screens[s];
    var flagCls = "ok", flagTxt = "OK";
    if ((sc.hasError || "").toUpperCase() === "1"){ flagCls = "err"; flagTxt = "ERROR"; }
    else if ((sc.hasWarning || "").toUpperCase() === "1"){ flagCls = "warn"; flagTxt = "WARNING"; }
    sh += '<div class="shot"><a href="w2200Shot.jsp?ID=' + encodeURIComponent(sc.id) + '" target="_blank">'
      + '<img loading="lazy" src="w2200Shot.jsp?ID=' + encodeURIComponent(sc.id) + '&amp;thumb=1" alt="Скриншот ' + esc(sc.dateTime) + '">'
      + '</a><div class="cap"><b>' + esc(sc.dateTime) + '</b>'
      + '<span>№' + esc(sc.programId) + (sc.serial ? ' · сер. ' + esc(sc.serial) : '') +
        (sc.ip ? ' · ' + esc(sc.ip) : '') + (fmtSize(sc.size) ? ' · ' + fmtSize(sc.size) : '') + '</span>'
      + '<span class="flag ' + flagCls + '">' + flagTxt + '</span></div></div>';
  }
  el("screens").innerHTML = sh || '<div class="empty">Скриншоты ещё не получены. Они появятся после первого цикла скриншотов клиента (интервал ScreenShotIntervalMin, мин).</div>';

  // Журнал: из карточек камер (последняя запись каждой)
  var rows = "";
  for (var i = 0; i < (d.installations || []).length; i++){
    var inst = d.installations[i];
    for (var c = 0; c < (inst.cameras || []).length; c++){
      var cam = inst.cameras[c];
      rows += '<tr><td>' + esc(cam.dateTime) + '</td><td>№' + esc(inst.id) +
        (inst.serial ? ' · сер. ' + esc(inst.serial) : '') + '</td><td>' + esc(cam.camera) + '</td>'
        + '<td>' + esc(stRu(cam)) + '</td><td>' + (cam.set ? esc(cam.set) : "—") + '</td><td>' + (cam.actual ? esc(cam.actual) : "—") + '</td>'
        + '<td>' + (diffOf(cam) || "—") + '</td>'
        + '<td><span class="alm ' + almClass(cam.alarm) + '">' + esc(cam.alarm || "OK") + '</span></td></tr>';
    }
  }
  var jrn = el("jrn");
  jrn.getElementsByTagName("tbody")[0].innerHTML = rows
    || '<tr><td colspan="8" style="color:#64748b">Записей нет</td></tr>';
}

function loadData(){
  // Ответ читаем как текст и парсим вручную: если сервер вернул HTML
  // (страницу ошибки Tomcat вместо JSON), объясняем это понятным языком,
  // а не сырым «SyntaxError: Unexpected token '<'»
  fetch("w2200Data.jsp", {credentials: "same-origin"})
    .then(function(r){ return r.text().then(function(t){ return {status: r.status, text: t}; }); })
    .then(function(res){
      var d;
      try {
        d = JSON.parse(res.text);
      } catch(pe){
        throw new Error("сервер вернул HTML вместо JSON (HTTP " + res.status
            + ") — ошибка выполнения страницы данных на сервере, подробности в журнале Tomcat (catalina.out)");
      }
      if (res.status === 401){
        el("banner").textContent = "Сессия истекла — обновите страницу (F5) и войдите заново.";
        el("banner").style.display = "block";
        return;
      }
      if (d.error){
        el("banner").textContent = "Ошибка чтения БД: " + d.error;
        el("banner").style.display = "block";
      }
      render(d);
    })
    .catch(function(e){
      el("banner").textContent = "Опрос не удался: " + e;
      el("banner").style.display = "block";
    });
}

el("btnShot").addEventListener("click", function(){
  // Скриншот снимает клиент на установке по своему таймеру; кнопка обновляет данные
  loadData();
});

loadData();
timerId = setInterval(loadData, REFRESH_MS);
</script>
</body>
</html>
