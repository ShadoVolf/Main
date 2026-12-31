<%--
    Document   : stats (статистика и задания)
    Created on : 31.12.2026
    Author     : НПК-2
    Статистика по изделиям, автоматический сбор снимков (item_stats),
    PDF-отчёты и задания с отправкой в Rocket.Chat (servlets.stats.*).
    Управление заданиями — уровень допуска <= 5, просмотр — <= 10.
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
    <title>НПК-2 — Статистика изделий</title>
    <meta name="description" content="Статистика по изделиям: автоматизация сбора, PDF-отчёты, задания в Rocket.Chat.">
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
        .sp-toolbar { display: flex; flex-wrap: wrap; gap: 10px; align-items: flex-end; padding: 14px 16px; }
        .sp-toolbar .total { font-size: 12px; color: var(--muted); font-family: var(--font-mono); }
        .sp-form label { display: block; font-size: 11px; font-weight: 500; color: var(--muted); margin-bottom: 4px; }
        .sp-form input, .sp-form select { padding: 7px 10px; font-size: 13px; font-family: inherit; border-radius: 8px; border: 1px solid var(--border); background: var(--panel-alt); color: var(--text); outline: none; min-width: 130px; }
        .sp-form input:focus, .sp-form select:focus { border-color: var(--accent); }
        .sp-dialog { position: fixed; inset: 0; background: rgba(2,6,23,.55); display: none; align-items: flex-start; justify-content: center; z-index: 40; padding: 4vh 16px; overflow: auto; }
        .sp-dialog.show { display: flex; }
        .sp-dialog .card { background: var(--panel); border: 1px solid var(--border); border-radius: 14px; width: 100%; max-width: 780px; box-shadow: 0 24px 70px rgba(2,6,23,.5); }
        .sp-dialog .head { display: flex; align-items: center; justify-content: space-between; padding: 14px 18px; border-bottom: 1px solid var(--border); font-weight: 700; }
        .sp-form-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 10px 14px; padding: 14px 18px; }
        .sp-msg { margin: 12px 18px; padding: 9px 12px; border-radius: 9px; font-size: 12.5px; display: none; }
        .sp-msg.err { background: rgba(220,38,38,.1); border: 1px solid rgba(220,38,38,.35); color: #b91c1c; display: block; }
        .sp-norms { padding: 10px 16px; font-size: 12.5px; color: var(--text); border-top: 1px solid var(--border); }
        .st-tabs { display: flex; flex-wrap: wrap; gap: 8px; margin: 0 0 14px; }
        .st-tab { padding: 9px 16px; border-radius: 9px; border: 1px solid var(--border); background: var(--panel); color: var(--text); font: inherit; font-size: 13px; font-weight: 600; cursor: pointer; }
        .st-tab.active { background: var(--accent); border-color: var(--accent); color: #fff; }
        .st-chart { width: 100%; height: 190px; background: var(--panel-alt); border-radius: 10px; }
        .st-chart text { font-family: var(--font-mono); }
        .sp-editor { display: flex; flex-wrap: wrap; gap: 12px; align-items: flex-end; }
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
                <a class="dash-nav-link" href="marker.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12.586 2.586A2 2 0 0 0 11.172 2H4a2 2 0 0 0-2 2v7.172a2 2 0 0 0 .586 1.414l8.704 8.704a2.426 2.426 0 0 0 3.42 0l6.58-6.58a2.426 2.426 0 0 0 0-3.42z"/><circle cx="7.5" cy="7.5" r="0.5" fill="currentColor"/></svg>
                    <span>Маркировка и ШК</span>
                </a>
                <a class="dash-nav-link" href="sbor.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 3v18h18M7 15l4-4 3 3 5-5"/></svg>
                    <span>Сбор данных</span>
                    
                </a>
                <a class="dash-nav-link active" href="stats.jsp">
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
                <span class="label">Статистика изделий</span>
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
                    <h1>Статистика изделий</h1>
                    <p class="subtitle">Расчёт и автоматический сбор статистики по изделиям, PDF-отчёты и задания с отправкой в Rocket.Chat</p>
                </div>
                <div class="actions">
                    <a class="btn btn-ghost" href="specs.jsp">Спецификации</a>
                    <a class="btn btn-ghost" href="sbor.jsp">Сбор данных</a>
                </div>
            </div>
            <div class="st-tabs">
                <button class="st-tab active" type="button" id="tabStat">Статистика</button>
                <button class="st-tab" type="button" id="tabTasks">Задания в Rocket.Chat</button>
                <button class="st-tab" type="button" id="tabSnap">Снимки (автоматизация)</button>
            </div>

            <div class="dash-panel" id="panelStat">
                <div class="sp-toolbar">
                    <div class="sp-editor">
                        <div><label for="sItem">Изделие</label><select id="sItem"><option value="">Загрузка…</option></select></div>
                        <div><label for="sPeriod">Период</label><select id="sPeriod">
                            <option value="week" selected>неделя</option><option value="day">сутки</option>
                            <option value="month">месяц</option><option value="all">всё время</option></select></div>
                        <div><label>&nbsp;</label><button class="btn btn-primary" type="button" id="sCalc">Рассчитать</button></div>
                        <div><label>&nbsp;</label><a class="btn btn-ghost" href="#" id="sPdf" title="PDF-отчёт с графиками и таблицей">PDF-отчёт</a></div>
                    </div>
                    <span class="total" id="sTotal"></span>
                </div>
                <div style="padding:0 16px 10px;" class="lg-msg" id="sSummary">Выберите изделие и нажмите «Рассчитать».</div>
                <div class="table-wrap">
                    <table class="dash-table">
                        <thead><tr><th>Параметр</th><th>N</th><th>мин</th><th>макс</th><th>среднее</th><th>медиана</th><th>СКО</th><th>вне норм</th><th>нормы</th></tr></thead>
                        <tbody id="sBody"><tr><td colspan="9" class="lg-msg">Данные не рассчитаны.</td></tr></tbody>
                    </table>
                </div>
                <div style="padding:10px 16px 16px;">
                    <svg class="st-chart" id="sChart" viewBox="0 0 640 190" preserveAspectRatio="none"></svg>
                    <div class="lg-msg" id="sChartTitle">График значений появится после расчёта.</div>
                </div>
            </div>

            <div class="dash-panel" id="panelTasks" style="display:none">
                <div class="sp-toolbar">
                    <div class="sp-editor">
                        <div><label for="kItem">Изделие</label><select id="kItem"><option value="">— изделие —</option></select></div>
                        <div><label for="kUser">Пользователь (адресат)</label><select id="kUser"><option value="">— пользователь —</option></select></div>
                        <div><label for="kPeriod">Период</label><select id="kPeriod">
                            <option value="week" selected>неделя</option><option value="day">сутки</option>
                            <option value="month">месяц</option><option value="all">всё время</option></select></div>
                        <div><label for="kSchedule">Расписание</label><select id="kSchedule">
                            <option value="daily" selected>ежедневно</option><option value="weekly">еженедельно</option>
                            <option value="monthly">ежемесячно</option><option value="hourly">ежечасно</option>
                            <option value="manual">вручную</option></select></div>
                        <div><label for="kRunAt">Время ЧЧ:ММ</label><input type="text" id="kRunAt" value="08:00" maxlength="5"></div>
                        <div><label for="kWeekDay">День нед. (Пн=1)</label><input type="number" id="kWeekDay" value="1" min="1" max="7" style="min-width:80px"></div>
                        <div><label for="kDom">День мес.</label><input type="number" id="kDom" value="1" min="1" max="31" style="min-width:70px"></div>
                        <div><label>&nbsp;</label><label class="lg-check"><input type="checkbox" id="kPdf" checked> с PDF</label></div>
                        <div><label>&nbsp;</label><button class="btn btn-primary" type="button" id="kSave">Создать задание</button></div>
                    </div>
                    <span class="total" id="kTotal"></span>
                </div>
                <div class="table-wrap">
                    <table class="dash-table">
                        <thead><tr><th>ID</th><th>Изделие</th><th>Период</th><th>Адресат</th><th>Расписание</th><th>След. запуск</th><th>Последний</th><th>Состояние</th><th></th></tr></thead>
                        <tbody id="kBody"><tr><td colspan="9" class="lg-msg">Загрузка…</td></tr></tbody>
                    </table>
                </div>
                <div class="lg-msg" id="kHist" style="padding:12px 16px;">История выполнения: выберите «История» у задания.</div>
            </div>

            <div class="dash-panel" id="panelSnap" style="display:none">
                <div class="sp-toolbar">
                    <div class="sp-editor">
                        <div><label for="nItem">Изделие</label><select id="nItem"><option value="">— изделие —</option></select></div>
                        <div><label>&nbsp;</label><button class="btn btn-primary" type="button" id="nLoad">Показать снимки</button></div>
                    </div>
                    <span class="total" id="nTotal"></span>
                </div>
                <div class="table-wrap">
                    <table class="dash-table">
                        <thead><tr><th>Изделие</th><th>Параметр</th><th>Период</th><th>N</th><th>Годных/брак</th><th>мин</th><th>макс</th><th>ср</th><th>мед</th><th>СКО</th><th>рассчитано</th></tr></thead>
                        <tbody id="nBody"><tr><td colspan="11" class="lg-msg">Выберите изделие.</td></tr></tbody>
                    </table>
                </div>
                <div class="lg-msg" id="nState" style="padding:12px 16px;">Состояние планировщика: загрузка…</div>
            </div>
        </main>
<script>
(function () {
'use strict';
    var API = 'statsData.jsp';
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
            cb(x.status, data, x.responseText);
        };
        x.send(null);
    }
    function post(params, cb) {
        var p = [];
        for (var k in params) { if (Object.prototype.hasOwnProperty.call(params, k) && params[k] !== '' && params[k] !== null && params[k] !== undefined) p.push(encodeURIComponent(k) + '=' + encodeURIComponent(params[k])); }
        var x = new XMLHttpRequest();
        x.open('POST', API, true);
        x.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded; charset=UTF-8');
        x.onreadystatechange = function () {
            if (x.readyState !== 4) return;
            var data = null;
            try { data = JSON.parse(x.responseText); } catch (e) { data = null; }
            cb(x.status, data, x.responseText);
        };
        x.send(p.join('&'));
    }
    function err(tag, status, data) { return 'Ошибка: ' + (data && data.error ? data.error : 'HTTP ' + status) + ' (' + tag + ')'; }
    var EDITOR = <% boolean stEditor = loginUser.getAccessLevel() <= 5; %><%= stEditor ? "true" : "false" %>;
    var users = [];
    function showTab(id) {
        ['Stat', 'Tasks', 'Snap'].forEach(function (t) {
            $('panel' + t).style.display = (t === id) ? '' : 'none';
            $('tab' + t).className = 'st-tab' + (t === id ? ' active' : '');
        });
    }
    $('tabStat').onclick = function () { showTab('Stat'); };
    $('tabTasks').onclick = function () { showTab('Tasks'); loadTasks(); };
    $('tabSnap').onclick = function () { showTab('Snap'); loadStatus(); };
    function loadItemSel(selId) {
        get({ action: 'items' }, function (status, data) {
            if (!data || !data.ok) return;
            var sel = $(selId);
            while (sel.options.length) sel.remove(0);
            var o = document.createElement('option'); o.value = ''; o.textContent = '— изделие —'; sel.appendChild(o);
            for (var i = 0; i < data.items.length; i++) {
                var it = data.items[i], op = document.createElement('option');
                op.value = it.name; op.textContent = it.name + ' (' + it.parties + ')';
                sel.appendChild(op);
            }
        });
    }
    function calc() {
        var item = $('sItem').value, period = $('sPeriod').value;
        if (!item) { $('sSummary').textContent = 'Выберите изделие.'; return; }
        $('sTotal').textContent = 'расчёт…';
        get({ action: 'stats', item: item, period: period }, function (status, data) {
            if (!data || !data.ok) { $('sBody').innerHTML = '<tr><td colspan="9" class="lg-msg">' + esc(err('stats', status, data)) + '</td></tr>'; $('sTotal').textContent = ''; return; }
            $('sTotal').textContent = data.parties.length + ' партий';
            $('sSummary').innerHTML = 'Партии: ' + esc((data.parties || []).map(function (p) { return p.msk; }).join(', ') || '—')
                + ' · годных/брак (psi_journal): ' + (data.good || 0) + '/' + (data.bad || 0)
                + (data.dateFiltered ? '' : ' · без фильтра по дате');
            var html = '';
            for (var i = 0; i < data.params.length; i++) {
                var p = data.params[i];
                html += '<tr><td>' + esc(p.name) + '</td><td class="c-num">' + p.n + '</td>'
                    + '<td class="c-num">' + esc(p.n ? p.min : '') + '</td><td class="c-num">' + esc(p.n ? p.max : '') + '</td>'
                    + '<td class="c-num">' + esc(p.n ? p.avg : '') + '</td><td class="c-num">' + esc(p.n ? p.median : '') + '</td>'
                    + '<td class="c-num">' + esc(p.n ? p.stdDev : '') + '</td>'
                    + '<td class="c-num">' + (p.bounds ? p.out : '—') + '</td>'
                    + '<td class="lg-msg">' + (p.bounds ? esc(p.bounds[0] + ' … ' + p.bounds[1]) : '—') + '</td></tr>';
            }
            $('sBody').innerHTML = html || '<tr><td colspan="9" class="lg-msg">Данных измерений за период нет.</td></tr>';
            drawChart(data.values || []);
        });
    }
    function drawChart(values) {
        var svg = $('sChart');
        if (!values || values.length < 2) { svg.innerHTML = ''; $('sChartTitle').textContent = 'Мало точек для графика.'; return; }
        var W = 640, H = 190, pad = 26;
        var mn = values[0], mx = values[0], avg = 0;
        for (var i = 0; i < values.length; i++) { mn = Math.min(mn, values[i]); mx = Math.max(mx, values[i]); avg += values[i]; }
        avg /= values.length;
        if (mx - mn < 1e-9) mx = mn + 1;
        var s = '<line x1="' + pad + '" y1="' + (H - pad) + '" x2="' + (W - pad) + '" y2="' + (H - pad) + '" stroke="currentColor" stroke-width="0.6" opacity="0.35"/>';
        var step = Math.max(1, Math.floor(values.length / 400));
        var pts = '';
        for (var i = 0; i < values.length; i += step) {
            var x = pad + (W - 2 * pad) * i / (values.length - 1);
            var yv = H - pad - (H - 2 * pad) * (values[i] - mn) / (mx - mn);
            pts += x.toFixed(1) + ',' + yv.toFixed(1) + ' ';
        }
        s += '<polyline points="' + pts + '" fill="none" stroke="#0c76d2" stroke-width="1"/>';
        var ya = H - pad - (H - 2 * pad) * (avg - mn) / (mx - mn);
        s += '<line x1="' + pad + '" y1="' + ya.toFixed(1) + '" x2="' + (W - pad) + '" y2="' + ya.toFixed(1) + '" stroke="currentColor" stroke-dasharray="3 3" opacity="0.55"/>';
        s += '<text x="' + (W - pad - 60) + '" y="' + (ya - 4).toFixed(1) + '" font-size="10" fill="currentColor" opacity="0.8">ср ' + avg.toFixed(3) + '</text>';
        s += '<text x="' + pad + '" y="' + (H - 8) + '" font-size="10" fill="currentColor" opacity="0.7">' + mn + '</text>';
        s += '<text x="' + (W - pad - 40) + '" y="' + (H - 8) + '" font-size="10" fill="currentColor" opacity="0.7">' + mx + '</text>';
        svg.innerHTML = s;
        $('sChartTitle').textContent = 'Значения параметра по измерениям: ' + values.length + ' точек, диапазон ' + mn + '…' + mx;
    }
    $('sCalc').onclick = calc;
    $('sPdf').onclick = function (e) {
        e.preventDefault();
        var item = $('sItem').value;
        if (!item) { alert('Выберите изделие.'); return; }
        window.location.href = 'statsData.jsp?action=pdf&item=' + encodeURIComponent(item)
            + '&period=' + encodeURIComponent($('sPeriod').value);
    };
    function loadUsers(cb) {
        get({ action: 'taskUsers' }, function (status, data) {
            if (!data || !data.ok) { if (cb) cb(); return; }
            users = data.users || [];
            var sel = $('kUser');
            while (sel.options.length) sel.remove(0);
            var o = document.createElement('option'); o.value = ''; o.textContent = '— пользователь —'; sel.appendChild(o);
            for (var i = 0; i < users.length; i++) {
                var op = document.createElement('option');
                op.value = users[i].ID;
                op.textContent = (users[i].Name || '') + (users[i].Rocket_Chat ? ' · ' + users[i].Rocket_Chat : ' · БЕЗ ЛОГИНА RC');
                sel.appendChild(op);
            }
            if (cb) cb();
        });
    }
    function rocketOf(userId) {
        for (var i = 0; i < users.length; i++) if (String(users[i].ID) === String(userId)) return users[i].Rocket_Chat || '';
        return '';
    }
    function saveTask() {
        var item = $('kItem').value, userId = $('kUser').value;
        if (!item || !userId) { alert('Выберите изделие и пользователя.'); return; }
        var rocket = rocketOf(userId);
        function doSave(rocketLogin) {
            post({ action: 'taskSave', item: item, userId: userId, rocket: rocketLogin || rocket || '',
                period: $('kPeriod').value, schedule: $('kSchedule').value, runAt: $('kRunAt').value,
                weekday: $('kWeekDay').value, dayOfMonth: $('kDom').value,
                withPdf: $('kPdf').checked ? '1' : '0', enabled: '1' }, function (status, data) {
                if (!data || !data.ok) { alert(err('taskSave', status, data)); return; }
                loadUsers(); loadTasks();
                alert('Задание создано: ' + item + ' → ' + (rocketLogin || rocket || 'без адресата') + '.');
            });
        }
        if (!rocket) {
            var login = window.prompt('У выбранного пользователя нет логина Rocket.Chat.\nВведите логин Rocket.Chat — он будет сохранён в карточке пользователя:');
            if (!login || !login.trim()) return;
            post({ action: 'saveUserRocket', userId: userId, rocket: login.trim() }, function (status, data) {
                if (!data || !data.ok) { alert(err('saveUserRocket', status, data)); return; }
                doSave(login.trim());
            });
            return;
        }
        doSave('');
    }
    function loadTasks() {
        get({ action: 'taskList' }, function (status, data) {
            if (!data || !data.ok) { $('kBody').innerHTML = '<tr><td colspan="9" class="lg-msg">' + esc(err('taskList', status, data)) + '</td></tr>'; return; }
            var rows = data.rows || [], html = '';
            for (var i = 0; i < rows.length; i++) {
                var r = rows[i];
                html += '<tr><td class="c-num">' + r.ID + '</td><td class="c-mono">' + esc(r.Item) + '</td>'
                    + '<td>' + esc(r.Period) + '</td><td>' + esc(r.RocketUser || r.UserName || '') + '</td>'
                    + '<td>' + esc(r.Schedule) + ' ' + esc(r.RunAt || '') + '</td>'
                    + '<td class="c-mono">' + esc(r.NextRun || '') + '</td>'
                    + '<td class="c-mono">' + esc(r.LastRun || '') + '</td>'
                    + '<td>' + (r.LastStatus === 'OK' ? 'OK' : (r.LastStatus ? 'ERR' : '—')) + '</td>'
                    + '<td style="white-space:nowrap"><button class="mk-rowbtn" type="button" data-run="' + r.ID + '">Запустить</button>'
                    + ' <button class="mk-rowbtn" type="button" data-hist="' + r.ID + '">История</button>'
                    + ' <button class="mk-rowbtn" type="button" data-del="' + r.ID + '">Удалить</button></td></tr>';
            }
            $('kBody').innerHTML = html || '<tr><td colspan="9" class="lg-msg">Заданий нет.</td></tr>';
            $('kTotal').textContent = rows.length + ' заданий';
            var bs = $('kBody').getElementsByTagName('button');
            for (var b = 0; b < bs.length; b++) {
                bs[b].onclick = function () {
                    var run = this.getAttribute('data-run'), hist = this.getAttribute('data-hist'), del = this.getAttribute('data-del');
                    if (run) runTask(run);
                    if (hist) loadHistory(hist);
                    if (del && window.confirm('Удалить задание?')) post({ action: 'taskDelete', id: del }, function () { loadTasks(); });
                };
            }
        });
    }
    function runTask(id) {
        if (!window.confirm('Запустить задание сейчас? Статистика будет отправлена адресату в Rocket.Chat.')) return;
        $('kTotal').textContent = 'выполнение…';
        post({ action: 'taskRun', id: id }, function (status, data) {
            $('kTotal').textContent = '';
            if (!data || !data.ok) { alert(err('taskRun', status, data)); return; }
            alert('Выполнено. ' + (data.message || ''));
            loadTasks();
        });
    }
    function loadHistory(id) {
        get({ action: 'taskRuns', id: id }, function (status, data) {
            if (!data || !data.ok) { $('kHist').textContent = err('taskRuns', status, data); return; }
            var rows = data.rows || [], lines = [];
            for (var i = 0; i < rows.length; i++) lines.push(esc(rows[i].RanAt) + ' — ' + (rows[i].Ok ? 'OK' : 'ERR') + (rows[i].Manual ? ' (вручную)' : '') + ': ' + esc((rows[i].Message || '').split('\n')[0]));
            $('kHist').innerHTML = 'История задания ' + id + ':<br>' + (lines.join('<br>') || 'выполнений нет');
        });
    }
    $('kSave').onclick = saveTask;
    function loadSnap() {
        var item = $('nItem').value;
        if (!item) { $('nBody').innerHTML = '<tr><td colspan="11" class="lg-msg">Выберите изделие.</td></tr>'; return; }
        get({ action: 'snapshot', item: item }, function (status, data) {
            if (!data || !data.ok) { $('nBody').innerHTML = '<tr><td colspan="11" class="lg-msg">' + esc(err('snapshot', status, data)) + '</td></tr>'; return; }
            var rows = data.rows || [], html = '';
            for (var i = 0; i < rows.length; i++) {
                var r = rows[i];
                html += '<tr><td class="c-mono">' + esc(r.Item) + '</td><td>' + esc(r.Param) + '</td><td>' + esc(r.Period) + '</td>'
                    + '<td class="c-num">' + esc(r.N) + '</td><td class="c-num">' + esc(r.Good) + '/' + esc(r.Bad) + '</td>'
                    + '<td class="c-num">' + esc(r.MinV) + '</td><td class="c-num">' + esc(r.MaxV) + '</td>'
                    + '<td class="c-num">' + esc(r.Avg) + '</td><td class="c-num">' + esc(r.Median) + '</td>'
                    + '<td class="c-num">' + esc(r.StdDev) + '</td><td class="c-mono">' + esc(r.ComputedAt) + '</td></tr>';
            }
            $('nBody').innerHTML = html || '<tr><td colspan="11" class="lg-msg">Снимков нет (автоматический пересчёт — раз в сутки).</td></tr>';
            $('nTotal').textContent = rows.length + ' снимков';
        });
    }
    $('nLoad').onclick = loadSnap;
    function loadStatus() {
        get({ action: 'taskStatus' }, function (status, data) {
            if (!data || !data.ok) { $('nState').textContent = 'Состояние недоступно.'; return; }
            $('nState').innerHTML = 'Планировщик заданий: <b>' + (data.scheduler ? 'работает' : 'остановлен') + '</b>'
                + ' · Rocket.Chat: ' + (data.rocket && data.rocket.configured
                    ? '<b>настроен</b> (' + esc(data.rocket.url) + ', бот ' + esc(data.rocket.botUser) + ')'
                    : '<b>НЕ настроен</b> — добавьте строку Type=RocketChat в ServerList (sql/2026-12-31_stats_specs_rocket.sql)');
        });
    }
    loadItemSel('sItem'); loadItemSel('kItem'); loadItemSel('nItem');
    loadUsers(loadTasks);
    loadStatus();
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
