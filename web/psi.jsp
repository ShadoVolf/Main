<%--
    Document   : psi (журналы ПСИ и угла)
    Created on : 31.12.2026
    Author     : НПК-2

    Журналы ПСИ и журнала угла на одной странице — вместо старых страниц
    Journal.jsp / Ugol.jsp (MeasurePsiSelect) и удалённого аплета
    «Автоматическое ПСИ». Данные — из psiData.jsp (класс
    servlets.psijournal.PsiWeb):
      вкладка «Журнал ПСИ»  — psi_journal: фильтры МСК/год/месяц,
                              расшифровка брака, выход годных;
      вкладка «Журнал угла» — psi_ugol: углы с допусками, электроды,
                              клей, держатель, корпус, Fmax/Fmin/Fptp.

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
    <title>НПК-2 — Журналы ПСИ и угла</title>
    <meta name="description" content="Журнал ПСИ (проверка изделий) и журнал угла среза: фильтры, расшифровка брака, выход годных.">
    <script>try { if (localStorage.getItem('npk2_theme') === 'dark') { document.documentElement.classList.add('dark'); } } catch (e) { }</script>
    <link rel="preconnect" href="https://fonts.googleapis.com">
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
    <link href="https://fonts.googleapis.com/css2?family=JetBrains+Mono:wght@400;500;600;700&family=Manrope:wght@400,500,600,700&family=Plus+Jakarta+Sans:wght@600;700&display=swap" rel="stylesheet" media="print" onload="this.media='all'">
    <link href="dashboard.css" rel="stylesheet" type="text/css">
    <style>
        .psi-tabs { display: flex; flex-wrap: wrap; gap: 8px; margin: 0 0 14px; }
        .psi-tab { padding: 9px 16px; border-radius: 9px; border: 1px solid var(--border); background: var(--panel); color: var(--text); font: inherit; font-size: 13px; font-weight: 600; cursor: pointer; }
        .psi-tab.active { background: var(--accent); border-color: var(--accent); color: #fff; }
        .psi-filter-input { padding: 7px 10px; font-size: 13px; font-family: inherit; border-radius: 8px; border: 1px solid var(--border); background: var(--panel-alt); color: var(--text); outline: none; min-width: 110px; }
        .psi-filter-input:focus { border-color: var(--accent); }
        .psi-note { font-size: 12px; color: var(--muted); }
        .psi-tfoot { padding: 10px 16px; font-size: 12px; color: var(--muted); }
        .psi-brak { max-width: 260px; }
        .psi-num { font-family: var(--font-mono); font-variant-numeric: tabular-nums; text-align: right; }
        .yield-b { display: inline-block; padding: 2px 8px; border-radius: 6px; font-family: var(--font-mono); font-size: 11.5px; font-weight: 700; }
        .yield-ok { background: rgba(22,163,74,.12); color: #15803d; }
        .yield-mid { background: rgba(180,83,9,.14); color: #b45309; }
        .yield-bad { background: rgba(220,38,38,.12); color: #b91c1c; }
        html.dark .yield-ok { color: #4ade80; }
        html.dark .yield-mid { color: #fbbf24; }
        html.dark .yield-bad { color: #f87171; }
        .tone-bad { color: #dc2626 !important; font-weight: 700; }
        html.dark .tone-bad { color: #f87171 !important; }
        .psi-ugol-sub { font-size: 11.5px; color: var(--muted); }
        .psi-err { color: #dc2626; font-size: 12.5px; }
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
                <a class="dash-nav-link active" href="psi.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="8" y="2" width="8" height="4" rx="1" ry="1"/><path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2"/><path d="M12 11h4"/><path d="M12 16h4"/><path d="M8 11h.01"/><path d="M8 16h.01"/></svg>
                    <span>Журналы ПСИ и угла</span>
                </a>
                <a class="dash-nav-link" href="psiInstallations.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="7" width="20" height="14" rx="2"/><path d="M16 7V5a2 2 0 0 0-2-2h-4a2 2 0 0 0-2 2v2"/><path d="M8 13v4"/><path d="M16 13v4"/></svg>
                    <span>ПСИ — Установки</span>
                </a>
                <a class="dash-nav-link" href="sbor.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 3v18h18M7 15l4-4 3 3 5-5"/></svg>
                    <span>Сбор данных</span>
                </a>
                <a class="dash-nav-link" href="stats.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                    <span>Статистика изделий</span>
                </a>
                <a class="dash-nav-link" href="marker.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12.586 2.586A2 2 0 0 0 11.172 2H4a2 2 0 0 0-2 2v7.172a2 2 0 0 0 .586 1.414l8.704 8.704a2.426 2.426 0 0 0 3.42 0l6.58-6.58a2.426 2.426 0 0 0 0-3.42z"/><circle cx="7.5" cy="7.5" r="0.5" fill="currentColor"/></svg>
                    <span>Маркировка и ШК</span>
                </a>
            </div>
            <div class="dash-nav-section">
                <div class="dash-nav-title">Справочники</div>
                <a class="dash-nav-link" href="nomenklatura.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><ellipse cx="12" cy="5" rx="9" ry="3"/><path d="M3 5v14a9 3 0 0 0 18 0V5"/><path d="M3 12a9 3 0 0 0 18 0"/></svg>
                    <span>Номенклатура</span>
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
                <a class="dash-nav-link" href="logs.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><polyline points="14 2 14 8 20 8"/><line x1="16" y1="13" x2="8" y2="13"/><line x1="16" y1="17" x2="8" y2="17"/><line x1="10" y1="9" x2="8" y2="9"/></svg>
                    <span>Журнал операций</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
            </div>
            <div class="who">
                <div class="nm"><%= lEsc(dashWho) %></div>
                <div class="sub"><%= lEsc(dashWhoSub) %></div>
            </div>
            <a class="btn-icon btn-sm" href="login.jsp" title="Сменить пользователя">
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4"/><polyline points="10 17 15 12 15 12 10 7"/><line x1="15" y1="12" x2="3" y2="12"/></svg>
            </a>
        </nav>
    </aside>

    <div class="dash-main">
        <header class="dash-topbar">
            <button class="burger" id="openMenu" type="button" aria-label="Открыть навигацию">
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><line x1="4" x2="20" y1="6" y2="6"/><line x1="4" x2="20" y1="12" y2="12"/><line x1="4" x2="20" y1="18" y2="18"/></svg>
            </button>
            <div class="dash-crumb">
                <span class="sect">Производство и ПСИ</span>
                <span class="sep">/</span>
                <span class="label">Журналы ПСИ и угла</span>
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
                    <h1>Журналы ПСИ и угла</h1>
                    <p class="subtitle">Журнал проверочных испытаний и журнал коррекции угла среза — вместо аплета «Автоматическое ПСИ»</p>
                </div>
                <div class="actions">
                    <a class="btn btn-ghost" href="psiOld.jsp">Старение</a>
                    <a class="btn btn-ghost" href="psi_m_Changes.jsp">Изменения программ</a>
                    <a class="btn btn-ghost" href="index.jsp">На главную</a>
                </div>
            </div>

            <div class="psi-tabs">
                <button class="psi-tab active" type="button" id="tabPsi">Журнал ПСИ</button>
                <button class="psi-tab" type="button" id="tabUgol">Журнал угла</button>
            </div>

            <!-- ================================================== журнал ПСИ -->
            <div class="dash-panel" id="panelPsi">
                <form class="dash-filters" id="psiForm" onsubmit="return false;">
                    <div class="dash-filter">
                        <label for="psiMsk">МСК</label>
                        <input type="text" class="psi-filter-input" id="psiMsk" placeholder="номер или ID" maxlength="64">
                    </div>
                    <div class="dash-filter">
                        <label for="psiYear">Год</label>
                        <select class="psi-filter-input" id="psiYear"><option value="">все</option></select>
                    </div>
                    <div class="dash-filter">
                        <label for="psiMounth">Месяц</label>
                        <select class="psi-filter-input" id="psiMounth"><option value="">все</option></select>
                    </div>
                    <div class="dash-filter-actions">
                        <button type="button" class="btn btn-primary btn-sm" id="psiApply">Применить</button>
                        <button type="button" class="btn btn-ghost btn-sm" id="psiReset">Сбросить</button>
                    </div>
                </form>
                <div class="table-wrap">
                    <table class="dash-table">
                        <thead>
                            <tr>
                                <th>№</th>
                                <th>МСК</th>
                                <th>Спецификация</th>
                                <th>Оператор</th>
                                <th>Дата</th>
                                <th style="text-align:right">Всего</th>
                                <th style="text-align:right">Годные</th>
                                <th style="text-align:right">Брак</th>
                                <th>Выход годных</th>
                                <th>Брак (расшифровка)</th>
                                <th>Установка</th>
                            </tr>
                        </thead>
                        <tbody id="psiBody">
                            <tr><td colspan="11"><div class="dash-empty">Загрузка…</div></td></tr>
                        </tbody>
                    </table>
                </div>
                <div class="psi-tfoot">
                    <span id="psiInfo">—</span>
                    <span style="float:right">
                        <a href="#" id="psiNewer">&larr; новые</a> · <a href="#" id="psiOlder">старые &rarr;</a>
                    </span>
                </div>
            </div>

            <!-- ================================================== журнал угла -->
            <div class="dash-panel" id="panelUgol" style="display:none">
                <form class="dash-filters" id="ugolForm" onsubmit="return false;">
                    <div class="dash-filter">
                        <label for="ugolMsk">МСК</label>
                        <input type="text" class="psi-filter-input" id="ugolMsk" placeholder="номер или ID" maxlength="64">
                    </div>
                    <div class="dash-filter-actions">
                        <button type="button" class="btn btn-primary btn-sm" id="ugolApply">Применить</button>
                        <button type="button" class="btn btn-ghost btn-sm" id="ugolReset">Сбросить</button>
                    </div>
                </form>
                <div class="psi-note" style="padding:0 16px 8px">
                    Углы поворота с допусками в скобках; держатель и корпус — из справочников MSSQL.
                </div>
                <div class="table-wrap">
                    <table class="dash-table">
                        <thead>
                            <tr>
                                <th>№</th>
                                <th>МСК</th>
                                <th>Спецификация</th>
                                <th>Дата</th>
                                <th>Угол 1 [допуск]</th>
                                <th>Угол 2 [допуск]</th>
                                <th>Заявка</th>
                                <th>Конверт</th>
                                <th>Дата конверта</th>
                                <th>Электрод</th>
                                <th>Клей</th>
                                <th>Держатель</th>
                                <th>Корпус</th>
                                <th>Fmax [Tmax]</th>
                                <th>Fmin [Tmin]</th>
                                <th>Fptp [TurnOver]</th>
                            </tr>
                        </thead>
                        <tbody id="ugolBody">
                            <tr><td colspan="16"><div class="dash-empty">Загрузка…</div></td></tr>
                        </tbody>
                    </table>
                </div>
                <div class="psi-tfoot">
                    <span id="ugolInfo">—</span>
                    <span style="float:right">
                        <a href="#" id="ugolNewer">&larr; новые</a> · <a href="#" id="ugolOlder">старые &rarr;</a>
                    </span>
                </div>
            </div>
        </main>

        <footer class="dash-footer">АО «Морион» · НПК-2 · Информационный портал</footer>
    </div>
</div>

<script>
(function () {
    'use strict';
    var $ = function (id) { return document.getElementById(id); };

    function esc(s) {
        return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
            return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
        });
    }
    function txt(v) { return v == null ? '' : String(v); }
    function int0(v) { var n = parseInt(v, 10); return isNaN(n) ? 0 : n; }
    function numF(v) { var f = parseFloat(v); return isNaN(f) ? null : f; }

    function get(params, cb) {
        var q = [];
        for (var k in params) {
            if (params[k] !== '' && params[k] != null) {
                q.push(encodeURIComponent(k) + '=' + encodeURIComponent(params[k]));
            }
        }
        var x = new XMLHttpRequest();
        x.open('GET', 'psiData.jsp' + (q.length ? '?' + q.join('&') : ''), true);
        x.onreadystatechange = function () {
            if (x.readyState !== 4) { return; }
            var data = null;
            try { data = JSON.parse(x.responseText); } catch (e) { }
            cb(x.status, data, x.responseText);
        };
        x.send(null);
    }

    /* ---------- журнал ПСИ ---------- */
    var psiState = { page: 1, msk: '', year: '', mounth: '' };
    var psiLoaded = false;

    function psiRow(r) {
        var alln = int0(r.alln), good = int0(r.good), bad = int0(r.bad);
        var yv = alln > 0 ? Math.round(good * 1000 / alln) / 10 : null;
        var cls = yv == null ? '' : (yv >= 95 ? 'yield-ok' : (yv >= 80 ? 'yield-mid' : 'yield-bad'));
        var brak = txt(r.brak);
        return '<tr>'
            + '<td class="psi-num">' + esc(txt(r.id)) + '</td>'
            + '<td class="c-mono">' + esc(txt(r.msk)) + '</td>'
            + '<td>' + esc(txt(r.spc)) + '</td>'
            + '<td class="c-mut">' + esc(txt(r.oper)) + '</td>'
            + '<td class="c-mut">' + esc(txt(r.dater)) + '</td>'
            + '<td class="psi-num">' + alln + '</td>'
            + '<td class="psi-num">' + good + '</td>'
            + '<td class="psi-num' + (bad > 0 ? ' tone-bad' : '') + '">' + bad + '</td>'
            + '<td>' + (yv == null ? '—' : '<span class="yield-b ' + cls + '">' + yv + '%</span>') + '</td>'
            + '<td class="psi-brak c-mut">' + (brak ? esc(brak) : '—') + '</td>'
            + '<td class="c-mut">' + esc(txt(r.machine)) + '</td>'
            + '</tr>';
    }

    function loadPsi() {
        $('psiBody').innerHTML = '<tr><td colspan="11"><div class="dash-empty">Загрузка…</div></td></tr>';
        get({ action: 'journal', page: psiState.page, msk: psiState.msk,
              year: psiState.year, mounth: psiState.mounth }, function (status, data) {
            if (!data || !data.ok) {
                $('psiBody').innerHTML = '<tr><td colspan="11"><div class="dash-empty psi-err">'
                    + esc(data && data.error ? data.error : 'журнал недоступен') + '</div></td></tr>';
                return;
            }
            var rows = data.rows || [];
            var h = [];
            if (!rows.length) {
                h.push('<tr><td colspan="11"><div class="dash-empty">Записей нет</div></td></tr>');
            } else {
                for (var i = 0; i < rows.length; i++) { h.push(psiRow(rows[i])); }
            }
            $('psiBody').innerHTML = h.join('');
            $('psiInfo').textContent = 'стр. ' + data.page + ' из ' + data.pages
                + ' · записей: ' + data.total;
            psiState.page = data.page;
        });
    }

    function loadFilters() {
        get({ action: 'filters' }, function (status, data) {
            if (!data || !data.ok) { return; }
            var y = $('psiYear'), m = $('psiMounth');
            var years = data.years || [], mounths = data.mounths || [];
            for (var i = 0; i < years.length; i++) {
                var o = document.createElement('option');
                o.value = years[i]; o.textContent = years[i];
                y.appendChild(o);
            }
            for (var j = 0; j < mounths.length; j++) {
                var om = document.createElement('option');
                om.value = mounths[j]; om.textContent = mounths[j];
                m.appendChild(om);
            }
        });
    }

    $('psiApply').onclick = function () {
        psiState.msk = $('psiMsk').value.trim();
        psiState.year = $('psiYear').value;
        psiState.mounth = $('psiMounth').value;
        psiState.page = 1;
        loadPsi();
    };
    $('psiReset').onclick = function () {
        $('psiMsk').value = ''; $('psiYear').value = ''; $('psiMounth').value = '';
        psiState = { page: 1, msk: '', year: '', mounth: '' };
        loadPsi();
    };
    $('psiForm').onsubmit = function () { $('psiApply').click(); return false; };
    $('psiMsk').onkeydown = function (e) {
        if (e.keyCode === 13) { e.preventDefault(); $('psiApply').click(); }
    };
    $('psiNewer').onclick = function (e) {
        e.preventDefault();
        if (psiState.page > 1) { psiState.page--; loadPsi(); }
    };
    $('psiOlder').onclick = function (e) {
        e.preventDefault();
        psiState.page++;
        loadPsi();
    };

    /* ---------- журнал угла ---------- */
    var ugolState = { page: 1, msk: '' };

    function ang(v, dop) {
        var d = numF(dop);
        return txt(v) === '' ? '—'
            : (d == null ? esc(txt(v)) : esc(txt(v)) + ' <span class="psi-ugol-sub">[' + d + ']</span>');
    }
    function fv(v, t) {
        var f = txt(v), tt = txt(t);
        return (f === '' && tt === '') ? '—'
            : (esc(f) + (tt === '' ? '' : ' <span class="psi-ugol-sub">[' + esc(tt) + ']</span>'));
    }

    function ugolRow(r) {
        return '<tr>'
            + '<td class="psi-num">' + esc(txt(r.id)) + '</td>'
            + '<td class="c-mono">' + esc(txt(r.msk)) + '</td>'
            + '<td>' + esc(txt(r.spc)) + '</td>'
            + '<td class="c-mut">' + esc(txt(r.daterr)) + '</td>'
            + '<td>' + ang(r.ugol1, r.dopusk1) + '</td>'
            + '<td>' + ang(r.ugol2, r.dopusk2) + '</td>'
            + '<td class="psi-num">' + (int0(r.zaiavka) || '—') + '</td>'
            + '<td class="c-mut">' + esc(txt(r.konvert)) + '</td>'
            + '<td class="c-mut">' + esc(txt(r.crystal)) + '</td>'
            + '<td class="c-mut">' + esc(txt(r.electrod)) + (txt(r.electrodW) === '' ? '' : ' / ' + esc(txt(r.electrodW))) + '</td>'
            + '<td class="c-mut">' + esc(txt(r.klei)) + '</td>'
            + '<td class="c-mut">' + esc(txt(r.osnovanie)) + '</td>'
            + '<td class="c-mut">' + esc(txt(r.korpus)) + '</td>'
            + '<td>' + fv(r.fmax, r.tmax) + '</td>'
            + '<td>' + fv(r.fmin, r.tmin) + '</td>'
            + '<td>' + fv(r.fptp, r.turnover) + '</td>'
            + '</tr>';
    }

    function loadUgol() {
        $('ugolBody').innerHTML = '<tr><td colspan="16"><div class="dash-empty">Загрузка…</div></td></tr>';
        get({ action: 'ugol', page: ugolState.page, msk: ugolState.msk }, function (status, data) {
            if (!data || !data.ok) {
                $('ugolBody').innerHTML = '<tr><td colspan="16"><div class="dash-empty psi-err">'
                    + esc(data && data.error ? data.error : 'журнал недоступен') + '</div></td></tr>';
                return;
            }
            var rows = data.rows || [];
            var h = [];
            if (!rows.length) {
                h.push('<tr><td colspan="16"><div class="dash-empty">Записей нет</div></td></tr>');
            } else {
                for (var i = 0; i < rows.length; i++) { h.push(ugolRow(rows[i])); }
            }
            $('ugolBody').innerHTML = h.join('');
            $('ugolInfo').textContent = 'стр. ' + data.page + ' из ' + data.pages
                + ' · записей: ' + data.total;
            ugolState.page = data.page;
        });
    }

    $('ugolApply').onclick = function () {
        ugolState.msk = $('ugolMsk').value.trim();
        ugolState.page = 1;
        loadUgol();
    };
    $('ugolReset').onclick = function () {
        $('ugolMsk').value = '';
        ugolState = { page: 1, msk: '' };
        loadUgol();
    };
    $('ugolForm').onsubmit = function () { $('ugolApply').click(); return false; };
    $('ugolMsk').onkeydown = function (e) {
        if (e.keyCode === 13) { e.preventDefault(); $('ugolApply').click(); }
    };
    $('ugolNewer').onclick = function (e) {
        e.preventDefault();
        if (ugolState.page > 1) { ugolState.page--; loadUgol(); }
    };
    $('ugolOlder').onclick = function (e) {
        e.preventDefault();
        ugolState.page++;
        loadUgol();
    };

    /* ---------- вкладки ---------- */
    function showTab(which) {
        var psi = which === 'psi';
        $('panelPsi').style.display = psi ? '' : 'none';
        $('panelUgol').style.display = psi ? 'none' : '';
        $('tabPsi').className = 'psi-tab' + (psi ? ' active' : '');
        $('tabUgol').className = 'psi-tab' + (psi ? '' : ' active');
        if (!psi && !psiLoaded) { psiLoaded = true; loadUgol(); }
        if (psi) { loadPsi(); }
    }
    $('tabPsi').onclick = function () { showTab('psi'); };
    $('tabUgol').onclick = function () { showTab('ugol'); };

    /* ---------- часы, тема, меню ---------- */
    var clock = $('clock');
    function pad(n) { return n < 10 ? '0' + n : '' + n; }
    function tick() {
        if (!clock) { return; }
        var d = new Date();
        clock.textContent = pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
    }
    tick();
    setInterval(tick, 1000);

    var themeBtn = $('themeToggle');
    if (themeBtn) {
        themeBtn.addEventListener('click', function () {
            var dark = document.documentElement.classList.toggle('dark');
            try { localStorage.setItem('npk2_theme', dark ? 'dark' : 'light'); } catch (e) { }
        });
    }
    var sidebar = $('sidebar'), backdrop = $('backdrop');
    function closeMenu() { sidebar.classList.remove('open'); backdrop.classList.remove('show'); }
    var openBtn = $('openMenu'), closeBtn = $('closeMenu');
    if (openBtn) { openBtn.addEventListener('click', function () { sidebar.classList.add('open'); backdrop.classList.add('show'); }); }
    if (closeBtn) { closeBtn.addEventListener('click', closeMenu); }
    if (backdrop) { backdrop.addEventListener('click', closeMenu); }

    loadFilters();
    loadPsi();
})();
</script>
</body>
</html>
