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
  .lrow .msg .txt.warn { color:#fcd34d; }
  .lvl { flex:none; padding:1px 7px; border-radius:6px; font-size:9px; font-weight:700; margin-top:2px; }
  .lvl.err { background:#7f1d1d; color:#fecaca; }
  .lvl.wrn { background:#78350f; color:#fcd34d; }
  .det { display:none; margin-top:5px; background:#0f172a; border:1px solid #22304d; border-radius:8px; padding:8px 10px; white-space:pre-wrap; word-break:break-word; color:#94a3b8; font-size:11.5px; max-height:220px; overflow:auto; }
  .det.open { display:block; }
  .detlink { background:none; border:none; color:#64748b; font-size:10.5px; cursor:pointer; padding:0; font-family:inherit; text-decoration:underline; }
  .detlink:hover { color:#7dd3fc; }
  .nolog { padding:22px; text-align:center; color:#64748b; font-style:italic; }

  /* модальное окно сравнительной таблицы mySQL <-> MSSQL */
  .ovl { display:none; position:fixed; inset:0; background:rgba(2,6,23,.72); z-index:50; }
  .ovl.open { display:block; }
  .cmp { position:fixed; top:4vh; left:50%; transform:translateX(-50%); width:min(1240px, 94vw); max-height:92vh;
         background:#1e293b; border:1px solid #334155; border-radius:14px; z-index:51; display:none; flex-direction:column; }
  .cmp.open { display:flex; }
  .cmp .cmphead { display:flex; flex-wrap:wrap; gap:10px; align-items:center; padding:14px 18px; border-bottom:1px solid #334155; }
  .cmp .cmphead h2 { font-size:15px; margin:0; color:#fff; }
  .cmp .cmphead .cls { margin-left:auto; }
  .chips { display:flex; flex-wrap:wrap; gap:8px; padding:10px 18px 0; }
  .chip { background:#0f172a; border:1px solid #334155; border-radius:9px; padding:6px 12px; font-size:11.5px; color:#94a3b8; }
  .chip b { color:#fff; font-size:13px; margin-right:5px; }
  .chip.ok b { color:#4ade80; } .chip.df b { color:#fcd34d; }
  .chip.om b { color:#f87171; } .chip.os b { color:#7dd3fc; }
  .cmpfilt { display:flex; flex-wrap:wrap; gap:8px; align-items:center; padding:10px 18px; }
  .cmpbody { overflow:auto; margin:0 18px 16px; border:1px solid #22304d; border-radius:10px; }
  .cmpbody table { font-size:11.5px; }
  .cmpbody th { position:sticky; top:0; background:#0f172a; z-index:1; }
  .cmpbody td { white-space:nowrap; max-width:340px; overflow:hidden; text-overflow:ellipsis; }
  .cmpbody td.wrap { white-space:normal; word-break:break-word; max-width:420px; }
  .st.m { background:#14532d; color:#4ade80; }
  .st.d { background:#78350f; color:#fcd34d; }
  .st.om { background:#7f1d1d; color:#fca5a5; }
  .st.os { background:#1e3a8a; color:#93c5fd; }
  .cmpnote { padding:0 18px 14px; font-size:11px; color:#64748b; }
  .cmplbl { font-size:11px; color:#94a3b8; padding:6px 8px; background:#0f172a; border-radius:8px; font-weight:700; }

  /* строка статуса: краткие ответы диагностик (скан дубликатов, проверки MSSQL) */
  .statusline { display:none; flex-wrap:wrap; gap:6px 16px; background:#1e293b; border:1px solid #334155; border-radius:10px; padding:8px 12px; margin-bottom:14px; font-size:12px; }
  .statusline.open { display:flex; }
  .stline { display:flex; gap:8px; align-items:center; min-width:0; max-width:100%; }
  .stlabel { font-weight:700; font-size:10.5px; text-transform:uppercase; letter-spacing:.5px; color:#94a3b8; flex:none; }
  .sttext { color:#cbd5e1; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
  .sttext.ok { color:#4ade80; }
  .sttext.bad { color:#fca5a5; }

  /* прогресс-бары синхронизации */
  .pbar { height:7px; min-width:110px; background:#0f172a; border-radius:5px; overflow:hidden; border:1px solid #22304d; }
  .pbar > div { height:100%; width:0; background:linear-gradient(90deg,#1d4ed8,#38bdf8); border-radius:5px; transition:width .6s; }
  .pbar.done > div { background:#16a34a; }
  .pbar.err > div { background:#b91c1c; }
  .pstage { font-size:10.5px; color:#64748b; margin-top:3px; max-width:220px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
  .mysqlsum { font-size:11.5px; color:#7dd3fc; background:#0f172a; border:1px solid #22304d; border-radius:8px; padding:7px 10px; margin-bottom:10px; }
  .myprog { background:#0f172a; border:1px solid #334155; border-radius:10px; padding:10px 12px; margin-bottom:10px; }
  .myprog .pt { display:flex; gap:10px; align-items:center; font-size:12.5px; color:#cbd5e1; flex-wrap:wrap; }
  .myprog .pt b { color:#fff; }
  .myprog .pp { margin-top:7px; }
  .chkline { font-size:11px; color:#94a3b8; }

  /* модальное окно настроек синхронизации */
  .setsec { padding:12px 18px 2px; font-weight:700; font-size:12px; color:#94a3b8; text-transform:uppercase; letter-spacing:.4px; }
  .set .in { background:#0c1526; color:#e2e8f0; border:1px solid #334155; border-radius:7px; padding:5px 8px; font-size:12px; font-family:inherit; width:90px; }
  .set .in:focus { outline:1px solid #1d4ed8; }
  /* select типа синхронизации в настройках mySQL */
  .set .typein { width:auto; min-width:190px; padding:5px 8px; font-size:11.5px; }
  /* ИСПРАВЛЕНО (не отображались таблицы настроек): у модалки .cmp жёсткий
     max-height:92vh, а вклад настроек складывал три таблицы одну под другой.
     При переполнении flex СЖИМАЛ блоки с таблицами (нет min-height:0) - вторая
     и третья таблицы превращались в полоску высотой несколько пикселей.
     Теперь каждая таблица на своей вкладке, показывается одна вкладка. */
  .set .cmpbody { width:auto; overflow-x:auto; min-height:0; flex:0 1 auto; }
  .set .cmpbody > table { width:100%; table-layout:auto; }
  .set .setbody { flex:1 1 auto; min-height:0; overflow:auto; display:flex; flex-direction:column; }
  /* вкладки настроек */
  .settabs { display:flex; flex-wrap:wrap; gap:4px; padding:10px 18px 0; border-bottom:1px solid #334155; }
  .settabs button { border:none; background:transparent; color:#8fa3bf; font-size:12px; font-weight:700; padding:8px 13px; border-radius:8px 8px 0 0; cursor:pointer; font-family:inherit; border-bottom:2px solid transparent; }
  .settabs button:hover { color:#e2e8f0; }
  .settabs button.active { color:#7dd3fc; border-bottom-color:#1d4ed8; background:#0f172a; }
  .settab { display:none; padding-top:2px; }
  .settab.active { display:block; }
  .settab .cmpbody { margin-top:10px; }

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

  <div class="statusline" id="statusline">
    <div class="stline"><span class="stlabel">mySQL</span><span class="sttext" id="stMy">—</span></div>
    <div class="stline"><span class="stlabel">MSSQL</span><span class="sttext" id="stMs">—</span></div>
    <div class="stline" id="stChecks" style="display:none"><span class="stlabel">Проверки</span><span class="sttext" id="stChecksText"></span></div>
  </div>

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
      <button class="btn ghost" type="button" id="btnStatusCheck" title="Проверка статуса синхронизации mySQL по каждой таблице (без запуска синхронизации): тип, число строк, статус % по каждому резервному серверу">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 11l3 3L22 4"/><path d="M21 12v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11"/></svg>
        Проверка статуса mySQL
      </button>
      <button class="btn ghost" type="button" id="btnSettings" title="Таблица настроек синхронизации по каждой таблице (таймеры) с возможностью изменения">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z"/></svg>
        Настройки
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
      <button class="btn ghost" type="button" id="btnCompare" title="Сравнительная таблица mySQL <-> MSSQL (LotCode + ID + Lot + Numbers) с отметками соответствия - для ручного контроля">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="4" width="8" height="16" rx="2"/><rect x="14" y="4" width="8" height="16" rx="2"/><path d="M10 12h4"/></svg>
        Сравнить с MSSQL
      </button>
      <select id="dupTable" class="sel" title="Таблица для диагностики MSSQL (Все таблицы - скан по каждой таблице)">
        <option value="all">Все таблицы</option>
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
      <h2 style="margin-top:14px">Общий статус mySQL</h2>
      <div class="mysqlsum" id="mysqlSummary">загрузка…</div>
      <h2 style="margin-top:14px">Выполнение: репликация mySQL</h2>
      <div class="myprog" id="myProg" style="display:none">
        <div class="pt"><b id="myProgTable">—</b><span class="kv" id="myProgPct"></span></div>
        <div class="pp"><div id="myProgBarWrap"></div><div class="pstage" id="myProgStage"></div></div>
      </div>
      <div id="myProgIdle" class="empty">синхронизация mySQL не выполняется</div>
      <h2 style="margin-top:14px">Резервные серверы (репликация mySQL)</h2>
      <div id="slaveBox"><span class="empty">загрузка…</span></div>
    </div>
    <div class="panel">
      <h2>Таблицы MSSQL → mySQL <span class="hint">(synctablesrq)</span></h2>
      <div style="overflow-x:auto">
        <table>
          <thead><tr><th>Таблица</th><th>Таймер</th><th>Статус</th><th>Выполнение</th><th>Синхр., %</th><th>Прогресс</th><th></th></tr></thead>
          <tbody id="tableBox"><tr><td colspan="7" class="empty">загрузка…</td></tr></tbody>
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
      <button class="btn sm stop" type="button" id="btnClearLog" title="Очистить живой лог (постоянные журналы в БД сохраняются)">🗑 Очистить</button>
      <span class="cnt" id="logCnt">записей: 0</span>
    </div>
    <div class="log" id="logBox"><div class="nolog">Журнал пуст или ещё загружается…</div></div>
  </div>
</div>

<!-- Сравнительная таблица mySQL <-> MSSQL (ручной контроль) -->
<div class="ovl" id="cmpOvl"></div>
<div class="cmp" id="cmpBox" role="dialog" aria-modal="true">
  <div class="cmphead">
    <h2>Сравнение таблицы <span class="mono" style="color:#7dd3fc">LotRK</span> с копией в MSSQL</h2>
    <span class="cmplbl" id="cmpTime"></span>
    <button class="btn sm ghost cls" type="button" id="cmpClose">✕ Закрыть</button>
  </div>
  <div class="chips" id="cmpChips"></div>
  <div class="cmpfilt">
    <div class="filt" id="cmpFilt">
      <button type="button" class="active" data-f="all">Все</button>
      <button type="button" data-f="match">Соответствуют</button>
      <button type="button" data-f="diff">Отличаются</button>
      <button type="button" data-f="only_mysql">Нет в MSSQL</button>
      <button type="button" data-f="only_mssql">Нет в mySQL</button>
    </div>
    <span class="cnt" id="cmpCnt"></span>
  </div>
  <div class="cmpbody">
    <table>
      <thead><tr>
        <th>Отметка</th>
        <th>ID (mySQL)</th><th>LotCode</th><th>Lot</th><th>Numbers (mySQL)</th>
        <th>Код (MSSQL)</th><th>LotCode MSSQL</th><th>Извещение MSSQL</th><th>Номера MSSQL</th>
        <th>Отличия</th>
      </tr></thead>
      <tbody id="cmpBody"><tr><td colspan="10" class="empty">загрузка…</td></tr></tbody>
    </table>
  </div>
  <div class="cmpnote" id="cmpNote">Сравнение по первичному ключу (ID ↔ Код); набор номеров — без учёта порядка и повторов. Отметка «отличается» содержит перечень несовпадающих полей.</div>
</div>

<!-- Настройки синхронизации по каждой таблице -->
<div class="ovl" id="setOvl"></div>
<div class="cmp set" id="setBox" role="dialog" aria-modal="true">
  <div class="cmphead">
    <h2>Настройки синхронизации</h2>
    <span class="cmplbl" id="setTime"></span>
    <button class="btn sm ghost cls" type="button" id="setClose">✕ Закрыть</button>
  </div>
  <div class="chips" id="setMysqlSum"></div>
  <!-- ИЗМЕНЕНО: три таблицы настроек разнесены по отдельным вкладкам.
       Раньше они шли одна под другой внутри модалки с max-height:92vh -
       при реальном количестве строк flex сжимал вторую и третью таблицы
       почти в ноль ("не отображаются"), а длинная модалка не влезала на экран. -->
  <div class="settabs" id="setTabs">
    <button type="button" class="active" data-tab="setTabSql">MSSQL → mySQL (synctablesrq)</button>
    <button type="button" data-tab="setTabMy">Репликация mySQL (bd_sync_tables)</button>
    <button type="button" data-tab="setTabSlaves">Резервные серверы (slave_servers_list)</button>
  </div>
  <div class="setbody">
    <div class="settab active" id="setTabSql">
      <div class="setsec">Таймер запуска по таблицам, минуты</div>
      <div class="cmpbody">
        <table>
          <thead><tr><th>Таблица</th><th>Таймер, мин</th><th>Статус</th><th>Выполнение</th><th>Синхр., %</th><th></th></tr></thead>
          <tbody id="setTablesBody"><tr><td colspan="6" class="empty">загрузка…</td></tr></tbody>
        </table>
      </div>
      <div class="cmpnote">Таймер — период запуска синхронизации таблицы (synctablesrq.Timer), минуты. Изменения применяются к следующим запускам по таймеру. Включение/остановка синхронизации — кнопками «Запустить / Остановить» на основной панели. «Синхр., %» — результат последнего прогона таблицы.</div>
    </div>
    <div class="settab" id="setTabMy">
      <div class="setsec">Тип синхронизации, включение таблиц, force и принудительная синхронизация</div>
      <div class="cmpbody">
        <table>
          <thead><tr><th>Таблица</th><th>Тип синхронизации</th><th>Синхронизация</th><th>Строк</th><th>Серверы (статус, %)</th><th>Управление</th></tr></thead>
          <tbody id="setMyTablesBody"><tr><td colspan="6" class="empty">загрузка…</td></tr></tbody>
        </table>
      </div>
      <div class="cmpnote">Тип синхронизации (bd_sync_tables.SyncType) определяет метод переноса при репликации mySQL: FULL — полная замена, AddRows/AddRowsIndex — добавление новых строк, BLOB — строки с BLOB-полями, Record/RecordIndex — построчное сравнение. Флажок «force» (bd_sync_tables.Force) — разовая принудительная синхронизация при следующем проходе независимо от статуса 100% (флаг снимается при запуске). Флажок «Синхронизация» включает/исключает таблицу из репликации (bd_sync_tables.Sync).</div>
    </div>
    <div class="settab" id="setTabSlaves">
      <div class="setsec">Периодичность, часы и время запуска</div>
      <div class="cmpbody">
        <table>
          <thead><tr><th>Сервер</th><th>IP</th><th>Период, ч</th><th>Время запуска (ЧЧ:мм)</th><th>Репликация</th><th></th></tr></thead>
          <tbody id="setSlavesBody"><tr><td colspan="6" class="empty">загрузка…</td></tr></tbody>
        </table>
      </div>
      <div class="cmpnote">Период — интервал запуска репликации mySQL (slave_servers_list.Sync_Timer), часы; время запуска — ограничение по часам (Start_Time, ЧЧ:мм). Изменения применяются к следующим запускам по таймеру.</div>
    </div>
  </div>
</div>

<!-- Проверка статуса синхронизации mySQL: живой пересчёт по каждой таблице
     (BDService.TestTable, без запуска синхронизации) -->
<div class="ovl" id="chkOvl"></div>
<div class="cmp set" id="chkBox" role="dialog" aria-modal="true">
  <div class="cmphead">
    <h2>Проверка статуса синхронизации mySQL</h2>
    <span class="cmplbl" id="chkTime"></span>
    <button class="btn sm ghost cls" type="button" id="chkClose">✕ Закрыть</button>
  </div>
  <div class="chips" id="chkServers"></div>
  <div class="settabs" id="chkTabs">
    <button type="button" class="active" data-tab="chkTabAll">Все таблицы</button>
    <button type="button" data-tab="chkTabBad">Требуют внимания</button>
  </div>
  <div class="setbody">
    <div class="settab active" id="chkTabAll">
      <div class="setsec">Статус синхронизации по каждой таблице (bd_sync_tables)</div>
      <div class="cmpbody">
        <table>
          <thead><tr><th>Таблица</th><th>Тип</th><th>Строк</th><th>Изменена на основном</th><th>Статус</th><th>Сервер1</th><th>Сервер2</th><th>Сервер3</th></tr></thead>
          <tbody id="chkAllBody"><tr><td colspan="8" class="empty">нажмите «Проверка статуса mySQL»</td></tr></tbody>
        </table>
      </div>
      <div class="cmpnote">Проверка пересчитывает статус каждой включённой таблицы тем же методом, что и цикл репликации (BDService.TestTable): число строк на основном сервере, время последнего изменения и фактический процент синхронизации по каждому резервному серверу. Синхронизация НЕ запускается; изменяется только сохранённый статус в bd_sync_tables. Выключенные таблицы (Sync=0) показываются по сохранённым данным без пересчёта.</div>
    </div>
    <div class="settab" id="chkTabBad">
      <div class="setsec">Таблицы с проблемами: не синхронизированы, ошибки, выключены</div>
      <div class="cmpbody">
        <table>
          <thead><tr><th>Таблица</th><th>Тип</th><th>Строк</th><th>Изменена на основном</th><th>Статус</th><th>Сервер1</th><th>Сервер2</th><th>Сервер3</th></tr></thead>
          <tbody id="chkBadBody"><tr><td colspan="8" class="empty">нажмите «Проверка статуса mySQL»</td></tr></tbody>
        </table>
      </div>
      <div class="cmpnote">Сюда попадают таблицы со статусом ниже 100%, с ошибками пересчёта и выключенные из репликации (Sync=0). Полный список — на вкладке «Все таблицы».</div>
    </div>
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
    // уровень записи: из живого лога (SyncLogHub), для журналов БД - по тексту
    var lvl = e.level || (/ошибк|ошибка|сбой|fail/i.test(e.log) ? 'error' : (/прежд|вниман/i.test(e.log) ? 'warn' : 'info'));
    var lvlCls = lvl === 'error' ? ' error' : (lvl === 'warn' ? ' warn' : '');
    var lvlBadge = lvl === 'error' ? '<span class="lvl err">ошибка</span>'
                 : (lvl === 'warn' ? '<span class="lvl wrn">внимание</span>' : '');
    h += '<div class="lrow" data-id="' + e.src + ids[i] + '">'
       + '<span class="tm">' + esc(e.time) + '</span>'
       + '<span class="src ' + (e.src === 'my' ? 'my' : 'ms') + '">' + (e.src === 'my' ? 'mySQL' : 'MSSQL') + (e.live ? ' · live' : '') + '</span>'
       + lvlBadge
       + '<div class="msg"><div class="txt' + lvlCls + '">' + esc(e.log) + '</div>'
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
    entries[key] = { src: src, time: r.time, log: r.log, detail: r.detail || '', live: pre === 'L', level: r.level || '' };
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
var lastStatus = null;    // последний ответ mode=status (для настроек)
var progData = null;      // последний ответ mode=progress

function stBadge(cls, txt) { return '<span class="st ' + cls + '">' + txt + '</span>'; }

function renderStatus(d) {
  lastStatus = d;
  /* общий статус mySQL одной строкой */
  document.getElementById('mysqlSummary').textContent = d.mysqlSummary || 'не удалось получить статус';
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
    th += '<tr data-tname="' + esc(t.name) + '">'
        + '<td class="mono">' + esc(t.name) + '</td>'
        + '<td>' + esc(t.timer || '—') + ' мин</td>'
        + '<td>' + stBadge(isRun ? 'run' : 'stop', isRun ? 'Run' : 'Stop') + '</td>'
        + '<td>' + (isWork ? stBadge('work', 'выполняется') : '<span class="empty">ожидание</span>') + '</td>'
        + '<td class="mono">' + esc(t.syncStatus || '—') + '</td>'
        + '<td class="progcell"><span class="empty">—</span></td>'
        + '<td><div class="acts">'
        + '<button class="btn sm run" type="button" onclick="act(\'start_mssql\',\'' + esc(t.name) + '\')" ' + (ADMIN ? '' : 'disabled') + '>Запустить</button>'
        + '<button class="btn sm stop" type="button" onclick="act(\'stop_mssql\',\'' + esc(t.name) + '\')" ' + (ADMIN ? '' : 'disabled') + '>Остановить</button>'
        + '</div></td>'
        + '</tr>';
  }
  tb.innerHTML = th || '<tr><td colspan="7" class="empty">Таблицы синхронизации не найдены (synctablesrq пуст)</td></tr>';
  /* сразу отрисовать прогресс, если он уже известен */
  if (progData) renderProgress(progData);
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

/* ---------- прогресс синхронизации (SyncProgress, опрос 2 с) ---------- */
function barInner(rec, withStage) {
  var cls = rec.status === 'error' ? 'err' : (rec.status === 'done' ? 'done' : '');
  var h = '<div class="pbar ' + cls + '"><div style="width:' + (rec.percent || 0) + '%"></div></div>';
  if (withStage) {
    h += '<div class="pstage">' + esc(rec.stage || '') + (rec.status === 'error' && rec.error ? ' — ' + esc(rec.error) : '') + '</div>';
  }
  return h;
}

/* запись прогресса mySQL для общего бара: репликация > проверка > текущая таблица */
function pickMysql(list) {
  var i, r;
  for (i = 0; i < list.length; i++) { r = list[i]; if (r.table === 'репликация' && r.status === 'running') return r; }
  for (i = 0; i < list.length; i++) { r = list[i]; if (r.table === 'проверка' && r.status === 'running') return r; }
  for (i = 0; i < list.length; i++) { r = list[i]; if (r.status === 'running') return r; }
  return list.length ? list[0] : null;
}

function setStText(id, text) {
  var el = document.getElementById(id);
  if (!el) return;
  el.textContent = text || '—';
  el.className = 'sttext' + (/ош|сбой|проблем/i.test(text || '') ? ' bad' : (text ? ' ok' : ''));
}

function renderProgress(d) {
  progData = d;
  /* бары по каждой таблице MSSQL */
  var ms = {};
  for (var i = 0; i < (d.mssql || []).length; i++) ms[d.mssql[i].table] = d.mssql[i];
  document.querySelectorAll('#tableBox tr[data-tname]').forEach(function (tr) {
    var name = tr.getAttribute('data-tname');
    var cell = tr.querySelector('.progcell');
    if (!cell) return;
    var rec = ms[name];
    if (rec && (rec.status === 'running' || rec.status === 'error')) {
      cell.innerHTML = barInner(rec, true);
    } else if (rec && rec.status === 'done') {
      cell.innerHTML = '<span class="chkline" style="color:#4ade80">✓ завершено</span><div class="pstage">' + esc(rec.time || '') + '</div>';
    } else {
      cell.innerHTML = '<span class="empty">—</span>';
    }
  });

  /* общий бар mySQL: текущая синхронизируемая таблица / репликация */
  var mrec = pickMysql(d.mysql || []);
  var box = document.getElementById('myProg'), idle = document.getElementById('myProgIdle');
  if (mrec) {
    box.style.display = 'block';
    idle.style.display = 'none';
    document.getElementById('myProgTable').textContent = mrec.table;
    document.getElementById('myProgPct').textContent = (mrec.percent || 0) + '%'
      + (mrec.status === 'done' ? ' · завершено' : (mrec.status === 'error' ? ' · ошибка' : ''));
    document.getElementById('myProgBarWrap').innerHTML = barInner(mrec, false);
    var stg = mrec.stage || '';
    if (mrec.status === 'error' && mrec.error) stg += ' — ' + mrec.error;
    document.getElementById('myProgStage').textContent = stg;
  } else {
    box.style.display = 'none';
    idle.style.display = 'block';
  }

  /* ДОБАВЛЕНО: живой статус в окне «Проверка статуса mySQL» - пока окно открыто
     и проверка выполняется, в заголовке окна видно, какая таблица проверяется
     прямо сейчас (раньше окно молча висело на «проверка выполняется…» и было
     не понять, где именно зависло) */
  if (document.getElementById('chkBox').classList.contains('open')) {
    var chkRun = (d.mysql || []).filter(function (r) { return r.table === 'проверка статуса' && r.status === 'running'; })[0];
    if (chkRun) {
      document.getElementById('chkTime').textContent = 'проверка выполняется: ' + (chkRun.stage || '') + ' (' + (chkRun.percent || 0) + '%)';
    } else if (!chkData) {
      var chkDone = (d.mysql || []).filter(function (r) { return r.table === 'проверка статуса' && r.status === 'done'; })[0];
      if (chkDone) {
        document.getElementById('chkTime').textContent = 'проверка на сервере завершена - загрузка результата…';
      }
    }
  }

  /* строка статуса: краткие ответы диагностик */
  var n = d.notice || {};
  setStText('stMy', n.mysql);
  setStText('stMs', n.mssql);
  var ch = d.checks || { checks: {}, time: '' };
  var parts = [];
  for (var name in (ch.checks || {})) {
    var c = ch.checks[name];
    parts.push(name + ' — ' + (c.ok ? '✔ ' : '✘ ') + c.brief);
  }
  var line = document.getElementById('stChecks');
  if (parts.length) {
    line.style.display = 'flex';
    var tt = document.getElementById('stChecksText');
    tt.innerHTML = parts.map(esc).join(' · ');
    tt.className = 'sttext' + (parts.some(function (p) { return p.indexOf('✘ ') >= 0; }) ? ' bad' : ' ok');
  } else {
    line.style.display = 'none';
  }
  /* строка статуса видна только когда есть что показать (при деплое без
     новых классов сводки пустые - линия не занимает место) */
  var hasAny = (n.mysql || n.mssql || parts.length) ? ' open' : '';
  document.getElementById('statusline').className = 'statusline' + hasAny;
}

function loadProgress() {
  if (window.__MOCK_SYNC__) {
    if (window.__MOCK_SYNC__.progress) renderProgress(window.__MOCK_SYNC__.progress);
    return;
  }
  fetch('syncData.jsp?mode=progress', { credentials: 'same-origin' })
    .then(function (r) { return r.json(); })
    .then(renderProgress)
    .catch(function () { /* тихо: следующий опрос через 2 с */ });
}

function clearLog() {
  if (!ADMIN) { showBanner('Недостаточно прав для очистки лога (нужен уровень доступа 0-1)', 'warn'); return; }
  fetch('syncData.jsp', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
    body: 'action=clear_log'
  })
  .then(function (r) { return r.json(); })
  .then(function (d) {
    if (d.ok) {
      entries = {}; order = [];
      lastId = { my: 0, ms: 0 };
      lastLive = { my: 0, ms: 0 };
      renderLog();
      showBanner(esc(d.message || 'Живой лог очищен'), 'ok');
    } else {
      showBanner(esc(d.message || 'Не удалось очистить лог'), 'err');
    }
  })
  .catch(function (e) { showBanner('Ошибка запроса: ' + esc(e), 'err'); });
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

/* ---------- сравнительная таблица mySQL <-> MSSQL ---------- */
var cmpData = null;      // ответ syncData.jsp?mode=compare
var cmpFilter = 'all';

function cmpStatusBadge(st) {
  if (st === 'match') return stBadge('m', 'соответствует');
  if (st === 'diff') return stBadge('d', 'отличается');
  if (st === 'only_mysql') return stBadge('om', 'нет в MSSQL');
  return stBadge('os', 'нет в mySQL');
}

function renderCompare() {
  if (!cmpData) return;
  var s = cmpData.summary || {};
  document.getElementById('cmpChips').innerHTML =
    '<span class="chip"><b>' + (s.mysql_total || 0) + '</b>строк mySQL</span>'
    + '<span class="chip"><b>' + (s.mssql_total || 0) + '</b>строк MSSQL</span>'
    + '<span class="chip ok"><b>' + (s.match || 0) + '</b>соответствуют</span>'
    + '<span class="chip df"><b>' + (s.diff || 0) + '</b>отличаются</span>'
    + '<span class="chip om"><b>' + (s.only_mysql || 0) + '</b>нет в MSSQL</span>'
    + '<span class="chip os"><b>' + (s.only_mssql || 0) + '</b>нет в mySQL</span>';
  var rows = (cmpData.rows || []).filter(function (r) { return cmpFilter === 'all' || r.status === cmpFilter; });
  document.getElementById('cmpCnt').textContent = 'показано: ' + rows.length;
  var h = '';
  for (var i = 0; i < rows.length; i++) {
    var r = rows[i];
    h += '<tr>'
      + '<td>' + cmpStatusBadge(r.status) + '</td>'
      + '<td class="mono">' + esc(r.id) + '</td>'
      + '<td class="mono">' + esc(r.lotcode) + '</td>'
      + '<td>' + esc(r.lot) + '</td>'
      + '<td class="mono">' + esc(r.numbers) + '</td>'
      + '<td class="mono">' + esc(r.mscode) + '</td>'
      + '<td class="mono">' + esc(r.mslotcode) + '</td>'
      + '<td class="mono">' + esc(r.mslot) + '</td>'
      + '<td class="mono">' + esc(r.msnumbers) + '</td>'
      + '<td class="wrap">' + esc(r.diff) + '</td>'
      + '</tr>';
  }
  /* пустая категория: объясняем почему (усечение выборки при большом числе строк) */
  var emptyNote = '<tr><td colspan="10" class="empty">нет строк в выбранной категории';
  if (!rows.length && (s[cmpFilter] || 0) > 0) {
    emptyNote += ' — по сводке их ' + s[cmpFilter] + ', но они не попали в показанные первые ' + (cmpData.shown || 0)
      + ' строк (выборка усечена). Проблемные строки отдаются первыми - обновите окно.';
  }
  emptyNote += '</td></tr>';
  document.getElementById('cmpBody').innerHTML = h || emptyNote;
}

function openCompare() {
  var table = document.getElementById('dupTable').value;
  if (table !== 'LotRK') {
    showBanner('Сравнение по составу партии (LotCode + ID + Lot + Numbers) реализовано для таблицы LotRK. Выберите её в списке.', 'warn');
    return;
  }
  var box = document.getElementById('cmpBox');
  var ovl = document.getElementById('cmpOvl');
  box.classList.add('open');
  ovl.classList.add('open');
  document.getElementById('cmpBody').innerHTML = '<tr><td colspan="10" class="empty">чтение таблиц mySQL и MSSQL (может занять до минуты)…</td></tr>';
  document.getElementById('cmpChips').innerHTML = '';
  document.getElementById('cmpTime').textContent = new Date().toLocaleTimeString('ru-RU');
  cmpFilter = 'all';
  var fb = document.getElementById('cmpFilt').querySelectorAll('button');
  for (var i = 0; i < fb.length; i++) fb[i].className = fb[i].getAttribute('data-f') === 'all' ? 'active' : '';
  fetch('syncData.jsp?mode=compare&table=LotRK', { credentials: 'same-origin' })
    .then(function (r) { return r.json(); })
    .then(function (d) {
      if (d.error) {
        document.getElementById('cmpBody').innerHTML = '<tr><td colspan="10" class="empty">' + esc(d.error) + '</td></tr>';
        return;
      }
      cmpData = d;
      if (d.truncated) {
        document.getElementById('cmpNote').textContent = 'Показаны первые ' + d.shown + ' строк (из ' + (d.rows || []).length + '+, таблица усечена для страницы) - используйте фильтры по категориям.';
      } else {
        document.getElementById('cmpNote').textContent = 'Сравнение по первичному ключу (ID ↔ Код); набор номеров — без учёта порядка и повторов. Отметка «отличается» содержит перечень несовпадающих полей.';
      }
      renderCompare();
    })
    .catch(function (e) {
      document.getElementById('cmpBody').innerHTML = '<tr><td colspan="10" class="empty">Ошибка запроса: ' + esc(e) + '</td></tr>';
    });
}

function closeCompare() {
  document.getElementById('cmpBox').classList.remove('open');
  document.getElementById('cmpOvl').classList.remove('open');
}

/* ---------- настройки синхронизации (таблица по каждой таблице) ---------- */
var setTables = [];   // копия строк synctablesrq для модалки
var setMyTables = []; // копия строк bd_sync_tables для модалки
var setSlaves = [];   // копия строк slave_servers_list для модалки

function openSettings() {
  if (!lastStatus) { showBanner('Статус ещё не загружен - подождите пару секунд и повторите', 'warn'); return; }
  if (!ADMIN) { showBanner('Недостаточно прав для изменения настроек (нужен уровень доступа 0-1)', 'warn'); return; }
  document.getElementById('setBox').classList.add('open');
  document.getElementById('setOvl').classList.add('open');
  document.getElementById('setTime').textContent = new Date().toLocaleTimeString('ru-RU');
  document.getElementById('setMysqlSum').innerHTML =
    '<span class="chip"><b>' + esc(lastStatus.mysqlSummary || '—') + '</b></span>'
    /* при ошибке чтения таблицы строка с текстом ошибки попадает в список
       с пустыми полями - показываем её заметно, а не как обычную строку */
    + (lastStatus.error ? '<span class="chip om"><b>' + esc(lastStatus.error) + '</b></span>' : '');
  buildSetTables();
  buildSetMyTables();
  buildSetSlaves();
}

/* переключение вкладок настроек (каждая таблица - на своей вкладке) */
document.getElementById('setTabs').addEventListener('click', function (e) {
  var b = e.target.closest('button');
  if (!b) return;
  var all = this.querySelectorAll('button');
  for (var i = 0; i < all.length; i++) all[i].className = all[i] === b ? 'active' : '';
  var tabs = document.querySelectorAll('.settab');
  for (var t = 0; t < tabs.length; t++) tabs[t].className = tabs[t].id === b.getAttribute('data-tab') ? 'settab active' : 'settab';
});

function closeSettings() {
  document.getElementById('setBox').classList.remove('open');
  document.getElementById('setOvl').classList.remove('open');
}

function buildSetTables() {
  setTables = lastStatus.tables || [];
  var h = '';
  for (var i = 0; i < setTables.length; i++) {
    var t = setTables[i];
    /* строка-ошибка чтения таблицы: показываем на всю ширину, видно сразу */
    if (/^Ошибка чтения/.test(t.name)) {
      h += '<tr><td colspan="6" class="empty" style="white-space:normal;max-width:none">' + esc(t.name) + '</td></tr>';
      continue;
    }
    var isRun = String(t.status).toLowerCase() === 'run';
    h += '<tr>'
      + '<td class="mono">' + esc(t.name) + '</td>'
      + '<td><input class="in" id="setT' + i + '" value="' + esc(t.timer || '') + '" inputmode="numeric" title="Период запуска синхронизации таблицы, минуты"></td>'
      + '<td>' + stBadge(isRun ? 'run' : 'stop', isRun ? 'Run' : 'Stop') + '</td>'
      + '<td>' + (String(t.work).toLowerCase() === 'true' ? stBadge('work', 'выполняется') : '<span class="empty">ожидание</span>') + '</td>'
      + '<td class="mono">' + esc(t.syncStatus || '—') + '</td>'
      + '<td><button class="btn sm run" type="button" onclick="saveTableSetting(' + i + ')">Сохранить</button></td>'
      + '</tr>';
  }
  document.getElementById('setTablesBody').innerHTML =
    h || '<tr><td colspan="6" class="empty">Таблицы синхронизации не найдены (synctablesrq пуст)</td></tr>';
}

function saveTableSetting(i) {
  var t = setTables[i];
  if (!t) return;
  var timer = document.getElementById('setT' + i).value;
  fetch('syncData.jsp', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
    body: 'action=save_table_settings&table=' + encodeURIComponent(t.name) + '&timer=' + encodeURIComponent(timer)
  })
  .then(function (r) { return r.json(); })
  .then(function (d) {
    showBanner(esc(d.message || ''), d.ok ? 'ok' : 'err');
    if (d.ok) setTimeout(loadStatus, 400);
  })
  .catch(function (e) { showBanner('Ошибка запроса: ' + esc(e), 'err'); });
}

/* ---------- проверка статуса синхронизации mySQL (без запуска) ---------- */
var chkData = null;   // последний ответ mode=status_check

function chkBadge(kind, text) {
  var cls = kind === 'ok' ? 'run' : (kind === 'part' ? 'work' : 'stop');
  return '<span class="st ' + cls + '">' + text + '</span>';
}

function chkRow(t) {
  var kind = t.statusKind || 'err';
  var status = t.statusKind === 'off' ? chkBadge('stop', 'выключена')
             : chkBadge(kind, esc(t.status || '—'));
  return '<tr>'
    + '<td class="mono">' + esc(t.name) + '</td>'
    + '<td>' + esc(t.syncType || '—') + '</td>'
    + '<td class="mono">' + esc(t.rows || '—') + '</td>'
    + '<td class="mono">' + esc(t.updated || '—') + '</td>'
    + '<td>' + status + '</td>'
    + '<td class="mono">' + (t.s1 ? esc(t.s1) : '<span class="empty">—</span>') + '</td>'
    + '<td class="mono">' + (t.s2 ? esc(t.s2) : '<span class="empty">—</span>') + '</td>'
    + '<td class="mono">' + (t.s3 ? esc(t.s3) : '<span class="empty">—</span>') + '</td>'
    + '</tr>';
}

function renderStatusCheck() {
  var d = chkData;
  if (!d) return;
  var srv = '<span class="chip"><b>основной: ' + esc(d.main ? d.main.ip : '—') + '</b></span>'
          + '<span class="chip"><b>контрольный: ' + esc(d.control ? d.control.ip : '—') + '</b></span>';
  for (var i = 0; i < (d.slaves || []).length; i++) {
    srv += '<span class="chip"><b>резервный: ' + esc(d.slaves[i].ip) + '</b></span>';
  }
  srv += '<span class="chip"><b>' + esc(d.summary || '') + '</b></span>';
  document.getElementById('chkServers').innerHTML = srv;

  var all = '', bad = '', badCnt = 0;
  for (var k = 0; k < (d.tables || []).length; k++) {
    var t = d.tables[k];
    if (/^Ошибка чтения/.test(t.name)) {
      all += '<tr><td colspan="8" class="empty" style="white-space:normal;max-width:none">' + esc(t.name) + '</td></tr>';
      bad += '<tr><td colspan="8" class="empty" style="white-space:normal;max-width:none">' + esc(t.name) + '</td></tr>';
      continue;
    }
    var row = chkRow(t);
    all += row;
    /* «требуют внимания»: не 100%, ошибка, выключена из репликации */
    if (t.statusKind !== 'ok') { bad += row; badCnt++; }
  }
  document.getElementById('chkAllBody').innerHTML =
    all || '<tr><td colspan="8" class="empty">Таблицы репликации не найдены (bd_sync_tables пуст)</td></tr>';
  document.getElementById('chkBadBody').innerHTML =
    bad || '<tr><td colspan="8" class="empty" style="color:#4ade80;font-style:normal">Проблемных таблиц нет: все синхронизированы (100%)</td></tr>';
}

/* ДОБАВЛЕНО: таймаут запроса проверки статуса. Сервер проверяет каждую таблицу
   по всем серверам; при зависании на одной таблице (блокировка MyISAM, потерянное
   соединение) раньше окно висело вечно без единого сообщения. Теперь через 15 мин
   запрос прерывается, и в окне появляется объяснение с указанием на живой лог. */
var CHK_TIMEOUT_MS = 15 * 60 * 1000;

function openStatusCheck() {
  document.getElementById('chkBox').classList.add('open');
  document.getElementById('chkOvl').classList.add('open');
  document.getElementById('chkTime').textContent = 'проверка выполняется…';
  document.getElementById('chkServers').innerHTML = '<span class="chip"><b>загрузка…</b></span>';
  document.getElementById('chkAllBody').innerHTML = '<tr><td colspan="8" class="empty">пересчёт статуса по каждой таблице…</td></tr>';
  document.getElementById('chkBadBody').innerHTML = '<tr><td colspan="8" class="empty">пересчёт статуса по каждой таблице…</td></tr>';
  var ctl = (typeof AbortController !== 'undefined') ? new AbortController() : null;
  var chkTimer = setTimeout(function () { if (ctl) ctl.abort(); }, CHK_TIMEOUT_MS);
  fetch('syncData.jsp?mode=status_check', { credentials: 'same-origin', signal: ctl ? ctl.signal : undefined })
    .then(function (r) { return r.json(); })
    .then(function (d) {
      clearTimeout(chkTimer);
      if (d.error) {
        document.getElementById('chkTime').textContent = 'ошибка';
        document.getElementById('chkAllBody').innerHTML =
          '<tr><td colspan="8" class="empty" style="white-space:normal;max-width:none">' + esc(d.error) + '</td></tr>';
        document.getElementById('chkBadBody').innerHTML =
          '<tr><td colspan="8" class="empty" style="white-space:normal;max-width:none">' + esc(d.error) + '</td></tr>';
        return;
      }
      chkData = d;
      document.getElementById('chkTime').textContent = 'проверено в ' + new Date().toLocaleTimeString('ru-RU');
      renderStatusCheck();
      /* после пересчёта статусов обновляем и основную панель */
      loadStatus();
    })
    .catch(function (e) {
      clearTimeout(chkTimer);
      document.getElementById('chkTime').textContent = 'ошибка запроса';
      var msg = (e && e.name === 'AbortError')
        ? 'Запрос прерван по таймауту (' + Math.round(CHK_TIMEOUT_MS / 60000) + ' мин). Сервер, вероятно, завис на одной из таблиц - смотрите живой лог и панель прогресса, там видно текущую таблицу и ошибки по таймаутам.'
        : ('Ошибка запроса: ' + esc(e));
      document.getElementById('chkAllBody').innerHTML =
        '<tr><td colspan="8" class="empty" style="white-space:normal;max-width:none">' + msg + '</td></tr>';
      document.getElementById('chkBadBody').innerHTML = '';
    });
}

function closeStatusCheck() {
  document.getElementById('chkBox').classList.remove('open');
  document.getElementById('chkOvl').classList.remove('open');
}

/* вкладки окна проверки статуса (все / требуют внимания) */
document.getElementById('chkTabs').addEventListener('click', function (e) {
  var b = e.target.closest('button');
  if (!b) return;
  var all = this.querySelectorAll('button');
  for (var i = 0; i < all.length; i++) all[i].className = all[i] === b ? 'active' : '';
  var tabs = document.querySelectorAll('#chkBox .settab');
  for (var t = 0; t < tabs.length; t++) tabs[t].className = tabs[t].id === b.getAttribute('data-tab') ? 'settab active' : 'settab';
});

/* ---------- репликация mySQL: управление таблицами bd_sync_tables ---------- */
/* типы синхронизации bd_sync_tables.SyncType (DB_SYNC_SERVER запускает
   соответствующий метод BDService; назначается автоматически по размеру
   таблицы при первой регистрации, здесь можно изменить вручную) */
var SYNC_TYPES = [
  {v: 'FULL',         t: 'FULL - полная замена'},
  {v: 'AddRows',      t: 'AddRows - добавление по смещению'},
  {v: 'AddRowsIndex', t: 'AddRowsIndex - добавление по индексу'},
  {v: 'BLOB',         t: 'BLOB - строки с BLOB-полями'},
  {v: 'Record',       t: 'Record - построчное сравнение'},
  {v: 'RecordIndex',  t: 'RecordIndex - сравнение блоками'}
];

function buildSetMyTables() {
  setMyTables = lastStatus.mytables || [];
  var h = '';
  for (var i = 0; i < setMyTables.length; i++) {
    var t = setMyTables[i];
    if (!t.name) continue;
    /* строка-ошибка чтения таблицы: показываем на всю ширину, видно сразу */
    if (/^Ошибка чтения/.test(t.name)) {
      h += '<tr><td colspan="6" class="empty" style="white-space:normal;max-width:none">' + esc(t.name) + '</td></tr>';
      continue;
    }
    var on = String(t.sync) === '1';
    var work = String(t.work) === '1';
    var forced = String(t.force) === '1';
    var srvs = [t.s1, t.s2, t.s3].filter(function (s) { return s && String(s).trim(); }).join(' · ') || '—';
    /* select типа синхронизации: сохранённое значение + все типы */
    var curType = t.syncType || '';
    var typeOptions = '';
    for (var k = 0; k < SYNC_TYPES.length; k++) {
      typeOptions += '<option value="' + SYNC_TYPES[k].v + '"'
        + (curType === SYNC_TYPES[k].v ? ' selected' : '') + '>'
        + SYNC_TYPES[k].t + '</option>';
    }
    if (curType && !SYNC_TYPES.some(function (x) { return x.v === curType; })) {
      /* нестандартное значение в БД - показываем его первым, чтобы не потерять */
      typeOptions = '<option value="' + esc(curType) + '" selected>' + esc(curType) + ' (как в БД)</option>' + typeOptions;
    }
    h += '<tr>'
      + '<td class="mono">' + esc(t.name) + (forced ? ' <span class="lvl wrn">force</span>' : '') + '</td>'
      + '<td><select class="sel typein" id="setMyT' + i + '" title="Тип синхронизации (bd_sync_tables.SyncType) - метод, которым таблица синхронизируется при репликации">'
      + typeOptions + '</select></td>'
      + '<td><input type="checkbox" id="setMy' + i + '"' + (on ? ' checked' : '')
      + ' title="Синхронизация таблицы включена (bd_sync_tables.Sync)">'
      + (work ? ' ' + stBadge('work', 'выполняется') : '') + '</td>'
      + '<td class="mono">' + esc(t.rowCount || '—') + '</td>'
      + '<td class="mono">' + esc(srvs) + '</td>'
      + '<td><div class="acts" style="flex-wrap:wrap;gap:4px">'
      + '<label class="chkline" title="Принудительная синхронизация при следующем проходе репликации (bd_sync_tables.Force; флаг снимется при запуске)">'
      + '<input type="checkbox" id="setMyF' + i + '"' + (forced ? ' checked' : '') + '> force</label>'
      + '<button class="btn sm run" type="button" onclick="saveMyTableSetting(' + i + ')">Сохранить</button> '
      + '<button class="btn sm" type="button" onclick="forceMyTable(' + i + ')" title="Синхронизировать при следующем проходе репликации (Force=1)">Синхронизировать</button>'
      + '</div></td>'
      + '</tr>';
  }
  document.getElementById('setMyTablesBody').innerHTML =
    h || '<tr><td colspan="6" class="empty">Таблицы репликации не найдены (bd_sync_tables пуста)</td></tr>';
}

function saveMyTableSetting(i) {
  var t = setMyTables[i];
  if (!t) return;
  var sync = document.getElementById('setMy' + i).checked ? '1' : '0';
  var syncType = document.getElementById('setMyT' + i).value;
  var force = document.getElementById('setMyF' + i).checked ? '1' : '0';
  fetch('syncData.jsp', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
    body: 'action=save_mysql_table&table=' + encodeURIComponent(t.name)
      + '&sync=' + sync + '&syncType=' + encodeURIComponent(syncType) + '&force=' + force
  })
  .then(function (r) { return r.json(); })
  .then(function (d) {
    showBanner(esc(d.message || ''), d.ok ? 'ok' : 'err');
    if (d.ok) setTimeout(loadStatus, 400);
  })
  .catch(function (e) { showBanner('Ошибка запроса: ' + esc(e), 'err'); });
}

function forceMyTable(i) {
  var t = setMyTables[i];
  if (!t) return;
  fetch('syncData.jsp', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
    body: 'action=force_mysql_sync&table=' + encodeURIComponent(t.name)
  })
  .then(function (r) { return r.json(); })
  .then(function (d) {
    showBanner(esc(d.message || ''), d.ok ? 'ok' : 'err');
    if (d.ok) setTimeout(loadStatus, 400);
  })
  .catch(function (e) { showBanner('Ошибка запроса: ' + esc(e), 'err'); });
}

function buildSetSlaves() {
  setSlaves = lastStatus.slaves || [];
  var h = '';
  for (var i = 0; i < setSlaves.length; i++) {
    var s = setSlaves[i];
    var isRun = String(s.sync).toLowerCase() === 'run';
    h += '<tr>'
      + '<td>' + esc(s.name || '') + '</td>'
      + '<td class="mono">' + esc(s.ip || '') + '</td>'
      + '<td><input class="in" id="setS' + i + '" value="' + esc(s.timer || '') + '" inputmode="numeric" title="Периодичность синхронизации, часы"></td>'
      + '<td><input class="in" id="setP' + i + '" value="' + esc(s.start || '') + '" title="Время запуска синхронизации, ЧЧ:мм"></td>'
      + '<td>' + stBadge(isRun ? 'run' : 'stop', isRun ? 'включена' : 'остановлена') + '</td>'
      + '<td><button class="btn sm run" type="button" onclick="saveSlaveSetting(' + i + ')">Сохранить</button></td>'
      + '</tr>';
  }
  document.getElementById('setSlavesBody').innerHTML =
    h || '<tr><td colspan="6" class="empty">Резервные серверы не найдены (slave_servers_list пуст)</td></tr>';
}

function saveSlaveSetting(i) {
  var s = setSlaves[i];
  if (!s) return;
  var body = 'action=save_mysql_settings&ip=' + encodeURIComponent(s.ip)
    + '&timer=' + encodeURIComponent(document.getElementById('setS' + i).value)
    + '&start=' + encodeURIComponent(document.getElementById('setP' + i).value);
  fetch('syncData.jsp', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
    body: body
  })
  .then(function (r) { return r.json(); })
  .then(function (d) {
    showBanner(esc(d.message || ''), d.ok ? 'ok' : 'err');
    if (d.ok) setTimeout(loadStatus, 400);
  })
  .catch(function (e) { showBanner('Ошибка запроса: ' + esc(e), 'err'); });
}

/* ---------- события ---------- */
document.getElementById('btnMyStart').onclick = function () { act('start_mysql'); };
document.getElementById('btnMyStop').onclick = function () { act('stop_mysql'); };
document.getElementById('btnMsStart').onclick = function () { act('start_mssql', 'all'); };
document.getElementById('btnMsStop').onclick = function () { act('stop_mssql', 'all'); };
document.getElementById('btnSrv').onclick = loadServers;
document.getElementById('btnMsTest').onclick = function () { act('test_mssql', document.getElementById('dupTable').value); };
document.getElementById('btnCols').onclick = function () { act('check_columns', document.getElementById('dupTable').value); };
document.getElementById('btnDups').onclick = function () { act('check_dups', document.getElementById('dupTable').value); };
document.getElementById('btnCompare').onclick = openCompare;
document.getElementById('cmpClose').onclick = closeCompare;
document.getElementById('cmpOvl').onclick = closeCompare;
document.getElementById('btnSettings').onclick = openSettings;
document.getElementById('setClose').onclick = closeSettings;
document.getElementById('setOvl').onclick = closeSettings;
document.getElementById('btnStatusCheck').onclick = openStatusCheck;
document.getElementById('chkClose').onclick = closeStatusCheck;
document.getElementById('chkOvl').onclick = closeStatusCheck;
document.getElementById('btnClearLog').onclick = clearLog;
document.addEventListener('keydown', function (e) { if (e.key === 'Escape') { closeCompare(); closeSettings(); closeStatusCheck(); } });

document.getElementById('cmpFilt').addEventListener('click', function (e) {
  var b = e.target.closest('button');
  if (!b) return;
  cmpFilter = b.getAttribute('data-f');
  var all = this.querySelectorAll('button');
  for (var i = 0; i < all.length; i++) all[i].className = all[i] === b ? 'active' : '';
  renderCompare();
});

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
setInterval(function () { if (!paused) loadProgress(); }, 2000);
setInterval(function () { if (!paused) loadStatus(); }, 5000);
loadStatus();
loadLog();
loadProgress();
loadServers();
</script>
</body>
</html>
