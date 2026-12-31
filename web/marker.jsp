<%--
    Document   : marker (маркировка)
    Created on : 31.12.2026
    Author     : НПК-2

    Веб-просмотр маркировки вместо аплета JavaMarker.jar: журнал маркировки
    (таблица marker), скрипты лазерной маркировки с эскизом, логотипы и
    контрольная таблица. Данные — из markerData.jsp (класс servlets.marker.web.MarkerWeb).

    Доступ: только вошедшие пользователи (сессия "loginuser", уровень <= 10).
--%>
<%@page import="Login.User"%>
<%@page contentType="text/html" pageEncoding="UTF-8"%>
<%
    User loginUser = null;
    try {
        Object u = session.getAttribute("loginuser");
        if (u instanceof Login.User) {
            loginUser = (Login.User) u;
        }
    } catch (Exception ignored) {
        loginUser = null;
    }
    if (loginUser == null || loginUser.getName() == null || loginUser.getAccessLevel() > 10) {
        response.sendRedirect("login.jsp");
        return;
    }
    String dashWho = "";
    String dashWhoSub = "";
    {
        String fn = loginUser.getFName() == null ? "" : loginUser.getFName().trim();
        String nm = loginUser.getName() == null ? "" : loginUser.getName().trim();
        String pn = loginUser.getPName() == null ? "" : loginUser.getPName().trim();
        String post = loginUser.getOtdel() == null ? "" : loginUser.getOtdel().trim();
        String ini1 = nm.length() > 0 ? nm.substring(0, 1) + "." : "";
        String ini2 = pn.length() > 0 ? pn.substring(0, 1) + "." : "";
        dashWho = (fn + " " + ini1 + " " + ini2).trim();
        dashWhoSub = post.length() > 0 ? (post + " · Ур. " + loginUser.getAccessLevel()) : ("Ур. " + loginUser.getAccessLevel());
    }
%><%!
    String lEsc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<') sb.append("&lt;");
            else if (c == '>') sb.append("&gt;");
            else if (c == '&') sb.append("&amp;");
            else if (c == '"') sb.append("&quot;");
            else if (c == '\'') sb.append("&#39;");
            else sb.append(c);
        }
        return sb.toString();
    }
%>
<!DOCTYPE html>
<html lang="ru">
<head>
    <meta charset="UTF-8">
    <meta http-equiv="X-UA-Compatible" content="IE=edge">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>НПК-2 — Маркировка</title>
    <meta name="description" content="Маркировка: журнал маркировки, скрипты лазерной маркировки, эскизы и логотипы.">
    <script>try { if (localStorage.getItem('npk2_theme') === 'dark') { document.documentElement.classList.add('dark'); } } catch (e) { }</script>
    <link rel="preconnect" href="https://fonts.googleapis.com">
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
    <link href="https://fonts.googleapis.com/css2?family=JetBrains+Mono:wght@400;500;600;700&family=Manrope:wght@400;500;600;700&family=Plus+Jakarta+Sans:wght@600;700&display=swap" rel="stylesheet" media="print" onload="this.media='all'">
    <link href="dashboard.css" rel="stylesheet" type="text/css">
    <style>
        .lg-badge { display: inline-block; padding: 2px 7px; border-radius: 6px; font-size: 11px; font-weight: 700; letter-spacing: .4px; font-family: var(--font-mono); }
        .lv-ERROR { background: rgba(220,38,38,.12); color: #b91c1c; }
        .lv-WARN  { background: rgba(180,83,9,.14); color: #b45309; }
        .lv-INFO  { background: rgba(100,116,139,.14); color: #475569; }
        html.dark .lv-ERROR { color: #f87171; }
        html.dark .lv-WARN  { color: #fbbf24; }
        html.dark .lv-INFO  { color: #cbd5e1; }
        .lg-st { font-family: var(--font-mono); font-size: 12px; font-variant-numeric: tabular-nums; }
        .lg-st.s5 { color: #dc2626; font-weight: 700; }
        .lg-st.s4 { color: #d97706; font-weight: 600; }
        html.dark .lg-st.s5 { color: #f87171; }
        html.dark .lg-st.s4 { color: #fbbf24; }
        table.dash-table tr.lg-row { cursor: pointer; }
        table.dash-table tr.lg-row.open td { background: var(--accent-soft); }
        table.dash-table tr.lg-detail td { background: var(--panel-alt); padding: 10px 12px 14px; }
        .lg-detail pre { margin: 6px 0 0; padding: 10px 12px; border-radius: 8px; background: rgba(15,23,42,.06); color: var(--text); font-family: var(--font-mono); font-size: 11.5px; line-height: 1.5; white-space: pre-wrap; word-break: break-word; max-height: 340px; overflow: auto; border: 1px solid var(--border); }
        html.dark .lg-detail pre { background: rgba(0,0,0,.3); }
        .lg-msg { color: var(--muted); font-size: 11.5px; }
        .lg-filter-input { padding: 7px 10px; font-size: 13px; font-family: inherit; border-radius: 8px; border: 1px solid var(--border); background: var(--panel-alt); color: var(--text); outline: none; min-width: 130px; }
        .lg-filter-input:focus { border-color: var(--accent); }
        .lg-check { display: inline-flex; align-items: center; gap: 6px; font-size: 12.5px; color: var(--text); padding: 7px 0; }
        .lg-info { font-size: 12px; color: var(--muted); line-height: 1.6; }
        .lg-info code { font-family: var(--font-mono); font-size: 11.5px; color: var(--text); }
        .lg-alert { margin: 0 16px; padding: 10px 14px; border-radius: 10px; background: rgba(220,38,38,.1); border: 1px solid rgba(220,38,38,.35); color: #b91c1c; font-size: 12.5px; }
        html.dark .lg-alert { color: #fca5a5; }
        .lg-actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; padding: 12px 16px; border-top: 1px solid var(--border); }
        .lg-actions .sep { flex: 1; }
        .lg-actions .warn-note { font-size: 11.5px; color: var(--muted); }
        .dash-panel { background: var(--panel); border: 1px solid var(--border); border-radius: 12px; overflow: hidden; }
        .lg-tfoot { padding: 10px 16px; font-size: 12px; color: var(--muted); }
        .tone-bad { color: #dc2626 !important; }
        html.dark .tone-bad { color: #f87171 !important; }
        .btn-danger { background: #dc2626; color: #fff; }
        .btn-danger:hover { background: #b91c1c; }
    </style>
    <style>
        .mk-tabs { display: flex; flex-wrap: wrap; gap: 8px; margin: 0 0 14px; }
        .mk-tab { padding: 9px 16px; border-radius: 9px; border: 1px solid var(--border); background: var(--panel); color: var(--text); font: inherit; font-size: 13px; font-weight: 600; cursor: pointer; }
        .mk-tab.active { background: var(--accent); border-color: var(--accent); color: #fff; }
        .mk-script-wrap { display: grid; grid-template-columns: 1.4fr 1fr; gap: 14px; padding: 14px 16px; }
        .mk-script { margin: 0; padding: 12px 14px; border-radius: 10px; background: var(--panel-alt); border: 1px solid var(--border); font-family: var(--font-mono); font-size: 12.5px; line-height: 1.55; white-space: pre-wrap; word-break: break-word; max-height: 520px; overflow: auto; color: var(--text); }
        .mk-preview img { max-width: 100%; height: auto; border: 1px solid var(--border); border-radius: 8px; background: #fff; }
        .mk-pics { display: flex; flex-wrap: wrap; gap: 14px; padding: 12px 16px; }
        .mk-pic { text-align: center; font-size: 11.5px; color: var(--muted); }
        .mk-pic img { display: block; max-width: 180px; max-height: 120px; margin: 0 auto 6px; background: #fff; border: 1px solid var(--border); border-radius: 8px; padding: 6px; }
        .mk-thumb { width: 64px; height: 44px; object-fit: contain; background: #fff; border: 1px solid var(--border); border-radius: 6px; cursor: pointer; }
        .mk-h { margin: 0; padding: 14px 16px 0; font-size: 14px; }
        .mk-rowbtn { font: inherit; font-size: 11.5px; padding: 3px 9px; border-radius: 7px; border: 1px solid var(--border); background: var(--panel-alt); color: var(--accent-text); cursor: pointer; white-space: nowrap; }
        .mk-err { color: #dc2626; }
        html.dark .mk-err { color: #f87171; }
        @media (max-width: 900px) { .mk-script-wrap { grid-template-columns: 1fr; } }
    </style>
</head>
<body class="dash">
<div class="dash-app">
    <button class="dash-backdrop" id="backdrop" type="button" aria-label="Закрыть меню"></button>

    <aside class="dash-sidebar" id="sidebar">
        <div class="dash-sidebar-head">
            <a class="dash-brand" href="index.jsp">Морион НПК-2</a>
            <button class="close-menu" id="closeMenu" type="button" aria-label="Закрыть меню">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M18 6 6 18"/><path d="m6 6 12 12"/></svg>
            </button>
        </div>
        <nav class="dash-nav">
            <div class="dash-nav-section">
                <div class="dash-nav-title">Портал</div>
                <a class="dash-nav-link" href="index.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>
                    <span>Главная сводка</span>
                </a>
                <a class="dash-nav-link" href="filearchive.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="3" width="20" height="5" rx="1"/><path d="M4 8v11a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8"/><path d="M10 12h4"/></svg>
                    <span>Файловый архив</span>
                </a>
            </div>
            <div class="dash-nav-section">
                <div class="dash-nav-title">Производство и ПСИ</div>
                <a class="dash-nav-link" href="MeasureSelect?Select=1">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="8" y="2" width="8" height="4" rx="1" ry="1"/><path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2"/><path d="M12 11h4"/><path d="M12 16h4"/><path d="M8 11h.01"/><path d="M8 16h.01"/></svg>
                    <span>Журнал ПСИ</span>
                </a>
                <a class="dash-nav-link active" href="marker.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12.586 2.586A2 2 0 0 0 11.172 2H4a2 2 0 0 0-2 2v7.172a2 2 0 0 0 .586 1.414l8.704 8.704a2.426 2.426 0 0 0 3.42 0l6.58-6.58a2.426 2.426 0 0 0 0-3.42z"/><circle cx="7.5" cy="7.5" r="0.5" fill="currentColor"/></svg>
                    <span>Маркировка и ШК</span>
                </a>
                <a class="dash-nav-link" href="sbor.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 3v18h18M7 15l4-4 3 3 5-5"/></svg>
                    <span>Сбор данных</span>
                    
                </a>
                <a class="dash-nav-link" href="stats.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                    <span>Статистика изделий</span>
                    
                </a>
            </div>
            <div class="dash-nav-section">
                <div class="dash-nav-title">Справочники</div>
                <a class="dash-nav-link" href="nomenklatura.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><ellipse cx="12" cy="5" rx="9" ry="3"/><path d="M3 5v14a9 3 0 0 0 18 0V5"/><path d="M3 12a9 3 0 0 0 18 0"/></svg>
                    <span>Номенклатура</span>
                </a>
                <a class="dash-nav-link" href="tu.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83Z"/><path d="m22 17.65-9.17 4.16a2 2 0 0 1-1.66 0L2 17.65"/><path d="m22 12.65-9.17 4.16a2 2 0 0 1-1.66 0L2 12.65"/></svg>
                    <span>ТУ</span>
                </a>
                <a class="dash-nav-link" href="specs.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m4 7h16m-10 4h10M4 7v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7M4 7l2-4h6l2 4"/></svg>
                    <span>Спецификации</span>
                    
                </a>
            </div>
            <div class="dash-nav-section">
                <div class="dash-nav-title">Документы и П.О.</div>
                <a class="dash-nav-link" href="documents.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z"/><path d="M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z"/></svg>
                    <span>Документы</span>
                </a>
                <a class="dash-nav-link" href="changes.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><polyline points="14 2 14 8 20 8"/><line x1="16" y1="13" x2="8" y2="13"/><line x1="16" y1="17" x2="8" y2="17"/></svg>
                    <span>Изменения</span>
                </a>
                <a class="dash-nav-link" href="software.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="4" y="4" width="16" height="16" rx="2"/><rect x="9" y="9" width="6" height="6"/><path d="M15 2v2"/><path d="M15 20v2"/><path d="M2 15h2"/><path d="M2 9h2"/><path d="M20 15h2"/><path d="M20 9h2"/><path d="M9 2v2"/><path d="M9 20v2"/></svg>
                    <span>Программное обеспечение</span>
                </a>
            </div>
            <div class="dash-nav-section">
                <div class="dash-nav-title">Система</div>
                <a class="dash-nav-link" href="monitor.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                    <span>Синхронизация и установки</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link" href="setupFiles.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z"/><polyline points="13 2 13 9 20 9"/></svg>
                    <span>Файлы установки</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link" href="w2200.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="3" width="20" height="14" rx="2"/><path d="M8 21h8"/><path d="m12 17 0 4"/></svg>
                    <span>Состояние W2200</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link" href="servercheck.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                    <span>Проверка серверов</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link" href="logs.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><polyline points="14 2 14 8 20 8"/><line x1="16" y1="13" x2="8" y2="13"/><line x1="16" y1="17" x2="8" y2="17"/><line x1="10" y1="9" x2="8" y2="9"/></svg>
                    <span>Журнал операций</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link" href="registration.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><line x1="19" y1="8" x2="19" y2="14"/><line x1="22" y1="11" x2="16" y2="11"/></svg>
                    <span>Регистрация</span>
                </a>
                <a class="dash-nav-link" href="sync.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
                    <span>Синхронизация БД</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
            </div>
        </nav>
        <div class="dash-sidebar-foot">
            <div class="dash-side-user">
                <div class="who">
                    <div class="nm"><%= lEsc(dashWho) %></div>
                    <div class="sub"><%= lEsc(dashWhoSub) %></div>
                </div>
                <a class="btn-icon btn-sm" href="login.jsp" title="Сменить пользователя">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4"/><polyline points="10 17 15 12 15 12 10 7"/><line x1="15" y1="12" x2="3" y2="12"/></svg>
                </a>
            </div>
        </div>
    </aside>

    <div class="dash-main">
        <header class="dash-topbar">
            <button class="burger" id="openMenu" type="button" aria-label="Открыть навигацию">
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><line x1="4" x2="20" y1="6" y2="6"/><line x1="4" x2="20" y1="12" y2="12"/><line x1="4" x2="20" y1="18" y2="18"/></svg>
            </button>
            <div class="dash-crumb">
                <span class="sect">Система</span>
                <span class="sep">/</span>
                <span class="label">Маркировка</span>
            </div>
            <span class="dash-clock mono" id="clock">--:--:--</span>
            <button class="btn-icon" id="themeToggle" type="button" aria-label="Переключить тему">
                <span class="opt-dark"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg> Тёмная</span>
                <span class="opt-light"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 22v-2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg> Светлая</span>
            </button>
            <span class="dash-userchip"><%= lEsc(dashWho) %></span>
        </header>

        <main class="dash-content">
            <div class="dash-pagehead">
                <div>
                    <h1>Маркировка</h1>
                    <p class="subtitle">Журнал маркировки, скрипты лазерной маркировки и эскизы — вместо аплета JavaMarker</p>
                </div>
                <div class="actions">
                    <a class="btn btn-ghost" href="MarkerInstruction1.jsp">Технологическая карта</a>
                    <a class="btn btn-ghost" href="markerInstruction.jsp">Инструкция Мини Маркер М10</a>
                    <a class="btn btn-ghost" href="markerChange.jsp">Изменения</a>
                    <a class="btn btn-ghost" href="index.jsp">На главную</a>
                </div>
            </div>

            <div class="mk-tabs">
                <button class="mk-tab active" type="button" id="tabJournal">Журнал маркировки</button>
                <button class="mk-tab" type="button" id="tabScript">Скрипты</button>
                <button class="mk-tab" type="button" id="tabPics">Картинки</button>
            </div>

            <div class="dash-panel" id="panelJournal">
                <form class="dash-filters" id="jForm" onsubmit="return false;">
                    <div class="dash-filter">
                        <label for="jQ">Поиск</label>
                        <input type="text" class="lg-filter-input" id="jQ" placeholder="МСК, номенклатура, оператор" maxlength="100">
                    </div>
                    <div class="dash-filter">
                        <label for="jFrom">С</label>
                        <input type="text" class="lg-filter-input" id="jFrom" placeholder="ГГГГ-ММ-ДД" maxlength="10">
                    </div>
                    <div class="dash-filter">
                        <label for="jTo">По</label>
                        <input type="text" class="lg-filter-input" id="jTo" placeholder="ГГГГ-ММ-ДД" maxlength="10">
                    </div>
                    <div class="dash-filter">
                        <label for="jLimit">Строк</label>
                        <select id="jLimit">
                            <option value="50">50</option>
                            <option value="100" selected>100</option>
                            <option value="200">200</option>
                            <option value="500">500</option>
                        </select>
                    </div>
                    <div class="dash-filter"><button class="btn btn-primary" type="button" id="jApply">Применить</button></div>
                    <div class="dash-filter"><button class="btn btn-ghost" type="button" id="jReset">Сброс</button></div>
                    <div class="dash-filter"><span class="total" id="jTotal"></span></div>
                </form>
                <div class="table-wrap" id="jWrap">
                    <table class="dash-table" id="jTable">
                        <thead><tr>
                            <th>№</th><th>МСК</th><th>Номенклатура</th><th>Текст</th><th>С №</th><th>По №</th><th>Кол-во</th>
                            <th>Дата</th><th>Серия</th><th>Оператор</th><th>Время</th><th class="mk-type">Тип уст.</th><th></th>
                        </tr></thead>
                        <tbody id="jBody"><tr><td colspan="13" class="lg-msg">Загрузка…</td></tr></tbody>
                    </table>
                </div>
                <div class="dash-pager">
                    <a class="dash-pg" href="#" id="jNewer">← Новые</a>
                    <span class="pg" id="jInfo"></span>
                    <a class="dash-pg" href="#" id="jOlder">Старые →</a>
                </div>
            </div>

            <div class="dash-panel" id="panelScript" style="display:none">
                <form class="dash-filters" id="sForm" onsubmit="return false;">
                    <div class="dash-filter">
                        <label for="sMsk">МСК</label>
                        <input type="text" class="lg-filter-input" id="sMsk" placeholder="код МСК" maxlength="100">
                    </div>
                    <div class="dash-filter">
                        <label for="sNom">Номенклатура</label>
                        <input type="text" class="lg-filter-input" id="sNom" placeholder="код номенклатуры" maxlength="100">
                    </div>
                    <div class="dash-filter">
                        <label for="sLaser">Лазер</label>
                        <select id="sLaser"><option value="1">1</option><option value="2">2</option></select>
                    </div>
                    <div class="dash-filter">
                        <label for="sBegin">Начальный №</label>
                        <input type="text" class="lg-filter-input" id="sBegin" placeholder="1" maxlength="20">
                    </div>
                    <div class="dash-filter"><button class="btn btn-primary" type="button" id="sRun">Сформировать скрипт</button></div>
                    <div class="dash-filter"><button class="btn btn-ghost" type="button" id="sSave">Скачать .txt</button></div>
                    <div class="dash-filter"><span class="total" id="sInfo"></span></div>
                </form>
                <div class="mk-script-wrap">
                    <pre class="mk-script" id="sOut">Скрипт ещё не сформирован. Выберите строку журнала или введите МСК / номенклатуру.</pre>
                    <div class="mk-preview" id="sPreview"><div class="lg-msg">Эскиз маркировки появится после формирования скрипта.</div></div>
                </div>
            </div>

            <div class="dash-panel" id="panelPics" style="display:none">
                <h3 class="mk-h">Логотипы лазера (Marker_Logo)</h3>
                <div class="mk-pics" id="pLogos"><div class="lg-msg">Загрузка…</div></div>
                <h3 class="mk-h">Контрольная таблица (новая номенклатура — эскизы)</h3>
                <div class="table-wrap">
                    <table class="dash-table" id="pControl"><thead><tr><th>Эскиз</th><th>Номенклатура</th><th>МСК</th><th>Статус</th><th>Дата добавления</th></tr></thead>
                    <tbody id="pControlBody"><tr><td colspan="5" class="lg-msg">Загрузка…</td></tr></tbody></table>
                </div>
            </div>
        </main>
    </div>
</div>

<script>
(function () {
    'use strict';
    var API = 'markerData.jsp';
    var jState = { q: '', from: '', to: '', limit: 100, offset: 0 };
    var jTotal = 0, jRows = [], lastScript = [];
    function $(id) { return document.getElementById(id); }
    function esc(s) {
        if (s === null || s === undefined) return '';
        return String(s).replace(/[&<>"']/g, function (c) {
            return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
        });
    }
    function get(params, cb) {
        var p = [];
        for (var k in params) { if (Object.prototype.hasOwnProperty.call(params, k) && params[k] !== '' && params[k] !== null && params[k] !== undefined) p.push(encodeURIComponent(k) + '=' + encodeURIComponent(params[k])); }
        var x = new XMLHttpRequest();
        x.open('GET', API + '?' + p.join('&'), true);
        x.onreadystatechange = function () {
            if (x.readyState !== 4) return;
            var data = null;
            try { data = JSON.parse(x.responseText); } catch (e) { data = null; }
            cb(x.status, data);
        };
        x.send(null);
    }
    function showTab(id) {
        ['Journal', 'Script', 'Pics'].forEach(function (t) {
            $('panel' + t).style.display = (t === id) ? '' : 'none';
            $('tab' + t).className = 'mk-tab' + (t === id ? ' active' : '');
        });
    }
    $('tabJournal').onclick = function () { showTab('Journal'); };
    $('tabScript').onclick = function () { showTab('Script'); };
    $('tabPics').onclick = function () { showTab('Pics'); if (!picsLoaded) { loadLogos(); loadControl(); picsLoaded = true; } };

    /* ---------- журнал ---------- */
    function loadJournal() {
        $('jTotal').textContent = 'загрузка…';
        get({ action: 'journal', q: jState.q, from: jState.from, to: jState.to, limit: jState.limit, offset: jState.offset }, function (status, data) {
            if (!data || !data.ok) {
                $('jBody').innerHTML = '<tr><td colspan="13" class="lg-msg mk-err">Ошибка загрузки журнала: ' + esc(data && data.error ? data.error : 'HTTP ' + status) + '</td></tr>';
                $('jTotal').textContent = '';
                return;
            }
            jTotal = data.total; jRows = data.rows || [];
            $('jTotal').textContent = jTotal + ' записей';
            var html = '';
            if (!jRows.length) html = '<tr><td colspan="13" class="lg-msg">По условию записей нет.</td></tr>';
            for (var i = 0; i < jRows.length; i++) {
                var r = jRows[i];
                html += '<tr>' +
                    '<td class="c-mut">' + esc(r.n) + '</td>' +
                    '<td class="c-mono">' + esc(r.msk) + '</td>' +
                    '<td class="c-mono">' + esc(r.name) + '</td>' +
                    '<td>' + esc(r.text) + '</td>' +
                    '<td class="c-num">' + esc(r.begin) + '</td>' +
                    '<td class="c-num">' + esc(r.end) + '</td>' +
                    '<td class="c-num">' + esc(r.number) + '</td>' +
                    '<td class="c-mono">' + esc(r.date) + '</td>' +
                    '<td class="c-mut">' + esc(r.serial) + '</td>' +
                    '<td>' + esc(r.operator) + '</td>' +
                    '<td class="c-mut">' + esc(r.time) + '</td>' +
                    '<td class="c-mut mk-type">' + esc(r.machineType) + '</td>' +
                    '<td><button class="mk-rowbtn" type="button" data-i="' + i + '">Скрипт</button></td>' +
                    '</tr>';
            }
            $('jBody').innerHTML = html;
            var btns = $('jBody').getElementsByTagName('button');
            for (var b = 0; b < btns.length; b++) {
                btns[b].onclick = function () {
                    var r = jRows[parseInt(this.getAttribute('data-i'), 10)];
                    $('sMsk').value = r.msk; $('sNom').value = r.name; $('sBegin').value = r.begin || '1';
                    var mt = String(r.machineType || '');
                    $('sLaser').value = (mt === '2') ? '2' : '1';
                    showTab('Script');
                    runScript();
                };
            }
            var first = jTotal === 0 ? 0 : jState.offset + 1, last = jState.offset + jRows.length;
            $('jInfo').textContent = jTotal === 0 ? 'записей нет' : (first + '–' + last + ' из ' + jTotal);
            $('jNewer').className = jState.offset > 0 ? 'dash-pg' : 'off';
            $('jOlder').className = (jState.offset + jRows.length < jTotal) ? 'dash-pg' : 'off';
        });
    }
    $('jApply').onclick = function () {
        jState.q = $('jQ').value.trim(); jState.from = $('jFrom').value.trim(); jState.to = $('jTo').value.trim();
        jState.limit = parseInt($('jLimit').value, 10) || 100; jState.offset = 0;
        loadJournal();
    };
    $('jReset').onclick = function () {
        jState = { q: '', from: '', to: '', limit: 100, offset: 0 };
        $('jQ').value = ''; $('jFrom').value = ''; $('jTo').value = ''; $('jLimit').value = '100';
        loadJournal();
    };
    $('jNewer').onclick = function (e) { e.preventDefault(); if (jState.offset > 0) { jState.offset = Math.max(0, jState.offset - jState.limit); loadJournal(); } };
    $('jOlder').onclick = function (e) { e.preventDefault(); if (jState.offset + jRows.length < jTotal) { jState.offset += jState.limit; loadJournal(); } };
    $('jForm').onsubmit = function () { $('jApply').click(); return false; };
    $('jQ').onkeydown = function (e) { if (e.keyCode === 13) { e.preventDefault(); $('jApply').click(); } };

    /* ---------- скрипт ---------- */
    function runScript() {
        $('sInfo').textContent = 'формирование…';
        $('sOut').textContent = '';
        $('sPreview').innerHTML = '<div class="lg-msg">Загрузка…</div>';
        lastScript = [];
        get({ action: 'script', msk: $('sMsk').value.trim(), nom: $('sNom').value.trim(), laser: $('sLaser').value, begin: $('sBegin').value.trim() }, function (status, data) {
            if (!data || !data.ok) {
                $('sOut').innerHTML = '<span class="mk-err">Ошибка: ' + esc(data && data.error ? data.error : 'HTTP ' + status) + '</span>';
                $('sInfo').textContent = '';
                return;
            }
            lastScript = data.lines || [];
            $('sOut').textContent = lastScript.join('\n');
            $('sInfo').textContent = 'строк: ' + lastScript.length + (data.error ? ' · ошибка генератора' : '');
            $('sPreview').innerHTML = data.preview
                ? '<img alt="Эскиз маркировки" src="' + data.preview + '">'
                : '<div class="lg-msg">Эскиз недоступен' + (data.error ? ': ' + esc(data.error) : '') + '</div>';
        });
    }
    $('sRun').onclick = runScript;
    $('sForm').onsubmit = function () { runScript(); return false; };
    /* Кодировка windows-1251: лазерный станок принимает скрипт в cp1251
       (та же перекодировка, что делает клиент MeasureJ2 в Service). */
    function cp1251(text) {
        var out = [];
        for (var i = 0; i < text.length; i++) {
            var c = text.charCodeAt(i);
            if (c < 0x80) { out.push(c); }
            else if (c >= 0x0410 && c <= 0x042F) { out.push(c - 0x0410 + 0xC0); }
            else if (c >= 0x0430 && c <= 0x043F) { out.push(c - 0x0430 + 0xE0); }
            else if (c >= 0x0440 && c <= 0x044F) { out.push(c - 0x0440 + 0xF0); }
            else if (c === 0x0401) { out.push(0xB8); }
            else if (c === 0x0451) { out.push(0xA8); }
            else { out.push(0x3F); }
        }
        return new Uint8Array(out);
    }
    $('sSave').onclick = function () {
        var text = lastScript.join('\r\n');
        if (!text) { alert('Сначала сформируйте скрипт.'); return; }
        var blob = new Blob([cp1251(text)], { type: 'application/octet-stream' });
        var a = document.createElement('a');
        a.href = URL.createObjectURL(blob);
        a.download = 'marker_' + ($('sMsk').value || 'msk').replace(/[^A-Za-z0-9А-Яа-я_-]/g, '_') + '.txt';
        document.body.appendChild(a); a.click(); document.body.removeChild(a);
    };

    /* ---------- картинки ---------- */
    var picsLoaded = false;
    function loadLogos() {
        get({ action: 'logos' }, function (status, data) {
            if (!data || !data.ok) { $('pLogos').innerHTML = '<div class="lg-msg mk-err">Ошибка: ' + esc(data && data.error ? data.error : 'HTTP ' + status) + '</div>'; return; }
            var html = '';
            var logos = data.logos || [];
            for (var i = 0; i < logos.length; i++) {
                html += '<div class="mk-pic"><a href="' + API + '?action=logo&id=' + encodeURIComponent(logos[i].id) + '" target="_blank">' +
                    '<img alt="" src="' + API + '?action=logo&id=' + encodeURIComponent(logos[i].id) + '"></a>ID ' + esc(logos[i].id) + (logos[i].name ? ' · ' + esc(logos[i].name) : '') + '</div>';
            }
            $('pLogos').innerHTML = html || '<div class="lg-msg">Логотипы в таблице Marker_Logo отсутствуют.</div>';
        });
    }
    function loadControl() {
        get({ action: 'control' }, function (status, data) {
            if (!data || !data.ok) { $('pControlBody').innerHTML = '<tr><td colspan="5" class="lg-msg mk-err">Ошибка: ' + esc(data && data.error ? data.error : 'HTTP ' + status) + '</td></tr>'; return; }
            var rows = data.rows || [], html = '';
            if (!rows.length) html = '<tr><td colspan="5" class="lg-msg">Контрольная таблица пуста.</td></tr>';
            for (var i = 0; i < rows.length; i++) {
                var r = rows[i];
                var src = API + '?action=controlImage&nom=' + encodeURIComponent(r.nom) + '&msk=' + encodeURIComponent(r.msk);
                html += '<tr><td><a href="' + src + '" target="_blank"><img class="mk-thumb" alt="" src="' + src + '"></a></td>' +
                    '<td class="c-mono">' + esc(r.nom) + '</td><td class="c-mono">' + esc(r.msk) + '</td><td class="c-num">' + esc(r.status) + '</td><td class="c-mono">' + esc(r.date) + '</td></tr>';
            }
            $('pControlBody').innerHTML = html;
        });
    }

    /* ---------- часы, тема, меню (как на остальных страницах) ---------- */
    var clock = $('clock');
    function pad(n) { return (n < 10 ? '0' : '') + n; }
    function tick() { var d = new Date(); clock.textContent = pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds()); }
    tick(); setInterval(tick, 1000);
    var themeBtn = $('themeToggle');
    if (themeBtn) {
        themeBtn.addEventListener('click', function () {
            var dark = document.documentElement.classList.toggle('dark');
            try { localStorage.setItem('npk2_theme', dark ? 'dark' : 'light'); } catch (e) { }
        });
    }
    var sidebar = $('sidebar'), backdrop = $('backdrop'), openBtn = $('openMenu'), closeBtn = $('closeMenu');
    function closeMenu() { sidebar.classList.remove('open'); backdrop.classList.remove('show'); }
    if (openBtn) openBtn.addEventListener('click', function () { sidebar.classList.add('open'); backdrop.classList.add('show'); });
    if (closeBtn) closeBtn.addEventListener('click', closeMenu);
    if (backdrop) backdrop.addEventListener('click', closeMenu);

    loadJournal();
})();
</script>
</body>
</html>
