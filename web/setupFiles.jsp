<%--
    Document   : setupFiles
    Created on : 25.12.2026
    Author     : НПК-2
    Файлы установки (раздел «Синхронизация и установки»): ручное управление
    staging-таблицей Setup_Machine_Files_New и переносом в основной набор
    Setup_Machine_Files.

    Контекст: перенос по команде (Command=3/4) запускается ТОЛЬКО циклом
    клиента (Sync_Setup_Files_Servlet). Пока цикл установки не работает
    (завис/старая версия/связь), строки с установленной командой не
    переносились — «команда установлена, а файлы из Setup_Machine_Files_New
    не уходят в основную таблицу» (набор Setup_M_Type=27, W2200(72739)).
    Страница даёт: список staging-строк, выбор команды для новых файлов
    (2 — ждёт, 3 — заменить, 4 — добавить) и НЕМЕДЛЕННЫЙ перенос выбранных
    строк в основной набор самим сервером — с результатом по каждой строке.

    Доступ — как у monitor.jsp: уровень доступа <= 1 (администратор).
    Данные — setupFilesData.jsp (JSON).
--%>

<%@page import="java.util.Vector"%>
<%@page import="Login.User"%>
<%@page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8"%>

<%!
    /* Экранирование HTML для JSP-вставок (как moEsc в monitor.jsp) */
    String sfEsc(String s) {
        if (s == null) {
            return "";
        }
        StringBuffer sb = new StringBuffer(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<') {
                sb.append("&lt;");
            } else if (c == '>') {
                sb.append("&gt;");
            } else if (c == '&') {
                sb.append("&amp;");
            } else if (c == '"') {
                sb.append("&quot;");
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
%>

<%
    /* ===== Доступ: уровень <= 1 (как monitor.jsp / DB_SYNC.jsp) ===== */

    User loginUser = (User) session.getAttribute("loginuser");
    if (loginUser == null || loginUser.getName() == null || loginUser.getName().trim().length() == 0
            || loginUser.getAccessLevel() > 1) {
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
%>
<!DOCTYPE html>
<html lang="ru">
<head>
    <meta charset="UTF-8">
    <meta http-equiv="X-UA-Compatible" content="IE=edge">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>НПК-2 — Файлы установки</title>
    <meta name="description" content="Файлы установки: новые файлы с установок (Setup_Machine_Files_New), выбор команды и ручной перенос в основной набор Setup_Machine_Files.">
    <script>try { if (localStorage.getItem('npk2_theme') === 'dark') { document.documentElement.classList.add('dark'); } } catch (e) { }</script>
    <link rel="preconnect" href="https://fonts.googleapis.com">
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
    <link href="https://fonts.googleapis.com/css2?family=JetBrains+Mono:wght@400;500;600;700&family=Manrope:wght@400;500;600;700&family=Plus+Jakarta+Sans:wght@600;700&display=swap" rel="stylesheet" media="print" onload="this.media='all'">
    <link href="dashboard.css" rel="stylesheet" type="text/css">
    <style>
        /* Локальные надстройки страницы: панель результатов переноса */
        .sf-banner { border-radius: 10px; padding: 10px 14px; margin: 0 0 14px 0; font-size: 13px; display: none; }
        .sf-banner.show { display: block; }
        .sf-banner.ok  { background: rgba(16,185,129,.12); color: #059669; }
        .sf-banner.err { background: rgba(239,68,68,.12); color: #dc2626; }
        .sf-results { max-height: 320px; overflow: auto; }
        .sf-results table { width: 100%; border-collapse: collapse; font-size: 12.5px; }
        .sf-results th, .sf-results td { text-align: left; padding: 6px 10px; border-bottom: 1px solid rgba(100,116,139,.18); vertical-align: top; }
        .sf-results th { color: #94a3b8; font-weight: 700; font-size: 11px; text-transform: uppercase; letter-spacing: .5px; }
        .sf-note { font-size: 12.5px; color: #64748b; line-height: 1.55; }
        .sf-note b { color: inherit; }
        .sf-cmd { display: inline-flex; align-items: center; justify-content: center; min-width: 22px; height: 22px; padding: 0 7px; border-radius: 999px; font-size: 11px; font-weight: 700; font-family: 'JetBrains Mono', monospace; }
        .sf-cmd.c2 { background: rgba(100,116,139,.15); color: #64748b; }
        .sf-cmd.c3 { background: rgba(245,158,11,.16); color: #b45309; }
        .sf-cmd.c4 { background: rgba(16,185,129,.16); color: #047857; }
        .sf-toolbar { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
        .sf-count { font-size: 12px; color: #64748b; margin-left: 4px; }
        .dash-table input[type=checkbox] { width: 15px; height: 15px; accent-color: #2563eb; cursor: pointer; }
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
                <a class="dash-nav-link active" href="setupFiles.jsp">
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
                    <div class="nm"><%= sfEsc(dashWho) %></div>
                    <div class="sub"><%= sfEsc(dashWhoSub) %></div>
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
                <span class="label">Файлы установки</span>
            </div>
            <span class="dash-clock mono" id="clock">--:--:--</span>
            <button class="btn-icon" id="themeToggle" type="button" aria-label="Переключить тему">
                <span class="opt-dark"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg> Тёмная</span>
                <span class="opt-light"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 20v2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg> Светлая</span>
            </button>
            <span class="dash-userchip"><%= sfEsc(dashWho) %></span>
        </header>

        <main class="dash-content">
            <div class="dash-pagehead">
                <div>
                    <h1>Файлы установки</h1>
                    <p class="subtitle">Новые файлы с установок (Setup_Machine_Files_New): выбор команды и ручной перенос в основной набор Setup_Machine_Files — без ожидания цикла клиента</p>
                </div>
                <div class="actions">
                    <a class="btn btn-ghost" href="monitor.jsp">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                        Синхронизация и установки
                    </a>
                    <button class="btn btn-ghost" type="button" onclick="loadList()">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
                        Обновить
                    </button>
                </div>
            </div>

            <div class="dash-filters" id="filters">
                <div class="dash-filter">
                    <span class="label">Набор файлов (код)</span>
                    <select id="setType" onchange="loadList()" style="min-width:220px">
                        <option value="">Все наборы</option>
                    </select>
                </div>
                <div class="dash-filter">
                    <span class="label">&nbsp;</span>
                    <span class="sf-note">Код набора = <b>machines.Setup_M_Type</b> (пусто — machines.M_Type). W2200(72739), Saunders старого типа — набор <b>27</b>.</span>
                </div>
            </div>

            <div class="dash-stats">
                <div class="stat-card">
                    <div class="stat-label">Ожидают решения (staging)</div>
                    <div class="stat-value-row">
                        <span class="stat-value tone-accent" id="kpiStaging">—</span>
                        <span class="stat-unit">строк</span>
                    </div>
                    <div class="stat-hint">Setup_Machine_Files_New, выгружено установками</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">С командой 4 (добавить)</div>
                    <div class="stat-value-row">
                        <span class="stat-value tone-ok" id="kpiCmd4">—</span>
                        <span class="stat-unit">строк</span>
                    </div>
                    <div class="stat-hint">Перенесёт первый цикл клиента или кнопка «Отправить»</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">С командой 3 (заменить)</div>
                    <div class="stat-value-row">
                        <span class="stat-value tone-warn" id="kpiCmd3">—</span>
                        <span class="stat-unit">строк</span>
                    </div>
                    <div class="stat-hint">Замена файла в основном наборе</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">В основном наборе</div>
                    <div class="stat-value-row">
                        <span class="stat-value" id="kpiMain">—</span>
                        <span class="stat-unit">строк</span>
                    </div>
                    <div class="stat-hint" id="kpiMainHint">Setup_Machine_Files по выбранному набору</div>
                </div>
            </div>

            <div class="sf-banner" id="banner"></div>

            <div class="dash-card" id="transferCard" style="display:none">
                <div class="dash-card-head">
                    <h2>Результаты переноса</h2>
                    <button class="dash-card-link" type="button" onclick="hideTransfer()">Скрыть</button>
                </div>
                <div class="sf-results" id="transferResults"></div>
            </div>

            <div class="dash-card">
                <div class="dash-card-head">
                    <h2>Новые файлы с установок — Setup_Machine_Files_New</h2>
                    <span class="sf-count" id="stagingCount"></span>
                </div>
                <div class="sf-toolbar" style="padding:10px 14px 0">
                    <button class="btn btn-primary btn-sm" type="button" onclick="doTransfer()" title="Немедленно перенести выбранные строки в основной набор самим сервером">Отправить выбранное в основную таблицу</button>
                    <button class="btn btn-ghost btn-sm" type="button" onclick="selectCommanded()" title="Отметить все строки, которым уже установлена команда 3 или 4">Выбрать все с командой 3/4</button>
                    <button class="btn btn-ghost btn-sm" type="button" onclick="setCommand('4')" title="Добавить файл в основной набор (обработает цикл клиента)">Команда 4 — добавить</button>
                    <button class="btn btn-ghost btn-sm" type="button" onclick="setCommand('3')" title="Заменить файл в основном наборе (обработает цикл клиента)">Команда 3 — заменить</button>
                    <button class="btn btn-ghost btn-sm" type="button" onclick="setCommand('2')" title="Вернуть в «ждёт решения»">Сбросить команду (2)</button>
                    <button class="btn btn-ghost btn-sm" type="button" onclick="deleteRows()" title="Удалить выбранные строки staging">Удалить строки</button>
                </div>
                <div class="table-wrap">
                    <table class="dash-table">
                        <thead>
                            <tr>
                                <th style="width:28px"><input type="checkbox" id="chkAll" onchange="toggleAll(this)" title="Выбрать все строки"></th>
                                <th>ID</th>
                                <th>Набор</th>
                                <th>Файл</th>
                                <th>Путь</th>
                                <th>MD5</th>
                                <th style="text-align:right">Размер</th>
                                <th>Тип</th>
                                <th>Статус</th>
                                <th>Команда</th>
                                <th>Дата</th>
                            </tr>
                        </thead>
                        <tbody id="stagingBody">
                            <tr><td colspan="11"><div class="dash-empty">Загрузка…</div></td></tr>
                        </tbody>
                    </table>
                </div>
            </div>

            <div class="dash-card">
                <div class="dash-card-head">
                    <h2 id="mainTitle">Основной набор — Setup_Machine_Files</h2>
                    <span class="sf-count" id="mainCount"></span>
                </div>
                <div class="table-wrap">
                    <table class="dash-table">
                        <thead>
                            <tr>
                                <th>ID</th>
                                <th>Набор</th>
                                <th>Файл</th>
                                <th>Путь</th>
                                <th>MD5</th>
                                <th style="text-align:right">Размер</th>
                                <th>Тип</th>
                                <th>Статус</th>
                                <th>Дата</th>
                            </tr>
                        </thead>
                        <tbody id="mainBody">
                            <tr><td colspan="9"><div class="dash-empty">Загрузка…</div></td></tr>
                        </tbody>
                    </table>
                </div>
            </div>

            <div class="dash-card">
                <div class="dash-card-head"><h2>Справка</h2></div>
                <div style="padding:0 14px 14px" class="sf-note">
                    <p><b>Цепочка файлов установки:</b> цикл файлов установки на ПК (JavaSync_New, syncSetupFiles) сравнивает локальные файлы с основным
                    набором сервера (TestSetupFilesServlet), выгружает новые/изменённые в <b>Setup_Machine_Files_New</b>
                    (Command = 2 — ждёт решения администратора) и скачивает набор со Status = 3 (Send_Setup_File).</p>
                    <p><b>Команда (Command) в Setup_Machine_Files_New:</b>
                    <span class="sf-cmd c2">2</span> — выгружено установкой, ждёт решения;
                    <span class="sf-cmd c4">4</span> — ДОБАВИТЬ файл в основной набор;
                    <span class="sf-cmd c3">3</span> — ЗАМЕНИТЬ файл в основном наборе (файла нет — добавится как новый).
                    Команду обрабатывает первый же цикл клиента (Sync_Setup_Files_Servlet) либо кнопка «Отправить выбранное» на этой странице — немедленно и сервером.</p>
                    <p><b>Status:</b> в staging 1 — новый файл, 2 — изменённый; в основном наборе 3 — активный файл (клиент скачивает именно Status = 3).</p>
                    <p><b>Почему команда могла «не работать»:</b> перенос запускается запросом клиента; если цикл файлов установки на ПК не выполняется
                    (завис, старая версия, связь), строки с командой не переносятся. Также до исправления переноса (ветка
                    fix/setup-mtype-27-sync-command) команда 4 обрабатывалась только при Status = 1, а удаление staging-строк шло по Command и
                    стирало не перенесённые строки. «Отправить выбранное» выполняет перенос сервером и показывает результат по каждой строке.</p>
                </div>
            </div>

            <footer class="dash-footer">
                <span>НПК-2 · Система · Файлы установки</span>
            </footer>
        </main>
    </div>
</div>

<script>
(function () {
    'use strict';

    /* ===== Состояние ===== */
    var machines = [];      // установки с кодами наборов
    var staging = [];       // строки Setup_Machine_Files_New
    var mainRows = [];      // строки Setup_Machine_Files (по фильтру)
    var typeNames = {};     // код набора -> читаемое имя («Saunders · W2200»)

    function esc(s) {
        if (s === null || s === undefined) return '';
        s = String(s);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
               .replace(/"/g, '&quot;');
    }
    function nv(s) { return (s === null || s === undefined) ? '' : String(s).trim(); }
    function fmtSize(s) {
        var v = parseInt(nv(s), 10);
        if (isNaN(v)) return esc(s);
        if (v >= 1048576) return (v / 1048576).toFixed(1) + ' МБ';
        if (v >= 1024) return (v / 1024).toFixed(1) + ' КБ';
        return v + ' Б';
    }
    function shortMd5(s) {
        var v = nv(s);
        return v.length > 10 ? v.substring(0, 10) + '…' : v;
    }

    /* ===== Сводки ===== */
    function setKpi(id, val) {
        var el = document.getElementById(id);
        if (el) el.textContent = val;
    }

    /* ===== Фильтр по набору ===== */
    function currentType() { return nv(document.getElementById('setType').value); }
    function stagingFiltered() {
        var t = currentType();
        if (!t) return staging;
        var out = [];
        for (var i = 0; i < staging.length; i++) {
            if (nv(staging[i].M_Type) === t) out.push(staging[i]);
        }
        return out;
    }

    /* ===== Таблица staging ===== */
    function statusLabel(s) {
        if (s === '1') return 'новый';
        if (s === '2') return 'изменён';
        return s ? s : '—';
    }
    function cmdBadge(c) {
        if (c === '4') return '<span class="sf-cmd c4" title="Добавить в основной набор">4 · добавить</span>';
        if (c === '3') return '<span class="sf-cmd c3" title="Заменить в основном наборе">3 · заменить</span>';
        if (c === '2') return '<span class="sf-cmd c2" title="Выгружено установкой, ждёт решения">2 · ждёт</span>';
        return c ? '<span class="sf-cmd c2">' + esc(c) + '</span>' : '—';
    }
    function typeName(code) {
        var n = typeNames[code];
        return n ? n : (code ? 'код ' + esc(code) : '');
    }

    function renderStaging() {
        var rows = stagingFiltered();
        var body = document.getElementById('stagingBody');
        setKpi('stagingCount', 'строк: ' + rows.length + (staging.length !== rows.length ? ' (всего ' + staging.length + ')' : ''));
        if (!rows.length) {
            body.innerHTML = '<tr><td colspan="11"><div class="dash-empty">Нет строк' +
                (currentType() ? ' для набора ' + esc(currentType()) : '') +
                ' — установки не выгружали новых файлов настроек</div></td></tr>';
            return;
        }
        var html = '';
        for (var i = 0; i < rows.length; i++) {
            var r = rows[i];
            html += '<tr>'
                + '<td><input type="checkbox" class="sf-chk" data-id="' + esc(r.ID) + '"></td>'
                + '<td class="c-mono">' + esc(r.ID) + '</td>'
                + '<td class="c-mono" title="' + esc(typeName(r.M_Type)) + '">' + esc(r.M_Type) + '</td>'
                + '<td class="c-mono">' + esc(r.FileName) + '</td>'
                + '<td class="c-mono">' + esc(r.Path) + '</td>'
                + '<td class="c-mono" title="' + esc(r.MD5) + '">' + esc(shortMd5(r.MD5)) + '</td>'
                + '<td class="c-num" style="text-align:right">' + fmtSize(r.Size) + '</td>'
                + '<td class="c-mono">' + esc(r.FileType) + '</td>'
                + '<td>' + esc(statusLabel(r.Status)) + '</td>'
                + '<td>' + cmdBadge(r.Command) + '</td>'
                + '<td class="c-mono">' + esc(r.Date) + '</td>'
                + '</tr>';
        }
        body.innerHTML = html;
        var all = document.getElementById('chkAll');
        if (all) all.checked = false;
    }

    /* ===== Таблица основного набора ===== */
    function renderMain() {
        var t = currentType();
        var title = document.getElementById('mainTitle');
        if (title) title.textContent = 'Основной набор — Setup_Machine_Files' + (t ? ' (набор ' + t + (typeName(t) ? ' · ' + typeName(t) : '') + ')' : ' (все наборы)');
        var hint = document.getElementById('kpiMainHint');
        if (hint) hint.textContent = t ? ('Код ' + t + (typeName(t) ? ' — ' + typeName(t) : '')) : 'Без фильтра по набору';
        var body = document.getElementById('mainBody');
        setKpi('mainCount', 'строк: ' + mainRows.length);
        if (!mainRows.length) {
            body.innerHTML = '<tr><td colspan="9"><div class="dash-empty">Основной набор пуст' +
                (t ? ' для набора ' + esc(t) : '') + ' — добавьте файлы командой 4 или кнопкой «Отправить выбранное»</div></td></tr>';
            return;
        }
        var html = '';
        for (var i = 0; i < mainRows.length; i++) {
            var r = mainRows[i];
            html += '<tr>'
                + '<td class="c-mono">' + esc(r.ID) + '</td>'
                + '<td class="c-mono" title="' + esc(typeName(r.M_Type)) + '">' + esc(r.M_Type) + '</td>'
                + '<td class="c-mono">' + esc(r.FileName) + '</td>'
                + '<td class="c-mono">' + esc(r.Path) + '</td>'
                + '<td class="c-mono" title="' + esc(r.MD5) + '">' + esc(shortMd5(r.MD5)) + '</td>'
                + '<td class="c-num" style="text-align:right">' + fmtSize(r.Size) + '</td>'
                + '<td class="c-mono">' + esc(r.FileType) + '</td>'
                + '<td>' + (r.Status === '3' ? '<span class="status ok">активен</span>' : '<span class="status neut">' + esc(nv(r.Status) || '—') + '</span>') + '</td>'
                + '<td class="c-mono">' + esc(r.Date) + '</td>'
                + '</tr>';
        }
        body.innerHTML = html;
    }

    /* ===== Фильтр: набор кодов из установок и фактических строк ===== */
    function renderTypeSelect() {
        var sel = document.getElementById('setType');
        var prev = sel ? nv(sel.value) : '';
        var codes = [];
        var i;
        for (i = 0; i < machines.length; i++) {
            var c = nv(machines[i].set_type);
            if (c && codes.indexOf(c) < 0) codes.push(c);
        }
        for (i = 0; i < staging.length; i++) {
            var s = nv(staging[i].M_Type);
            if (s && codes.indexOf(s) < 0) codes.push(s);
        }
        codes.sort();
        var html = '<option value="">Все наборы</option>';
        for (i = 0; i < codes.length; i++) {
            var label = 'Код ' + codes[i] + (typeNames[codes[i]] ? ' — ' + typeNames[codes[i]] : '');
            html += '<option value="' + esc(codes[i]) + '"' + (codes[i] === prev ? ' selected' : '') + '>' + esc(label) + '</option>';
        }
        if (sel) sel.innerHTML = html;
    }

    /* ===== Баннер ===== */
    var bannerTimer = null;
    function showBanner(text, kind) {
        var b = document.getElementById('banner');
        if (!b) return;
        b.textContent = text;
        b.className = 'sf-banner show ' + (kind === 'err' ? 'err' : 'ok');
        if (bannerTimer) clearTimeout(bannerTimer);
        bannerTimer = setTimeout(function () { b.className = 'sf-banner'; }, 12000);
    }

    /* ===== Загрузка списка ===== */
    function loadList() {
        var url = 'setupFilesData.jsp?mode=list' + (currentType() ? '&mtype=' + encodeURIComponent(currentType()) : '');
        fetch(url, { credentials: 'same-origin' })
            .then(function (r) { return r.json(); })
            .then(function (d) {
                if (!d.ok) {
                    showBanner(d.message || 'Не удалось прочитать таблицы файлов установки', 'err');
                    return;
                }
                machines = d.machines || [];
                staging = d.staging || [];
                mainRows = d.main || [];
                typeNames = {};
                for (var i = 0; i < machines.length; i++) {
                    var c = nv(machines[i].set_type);
                    if (!c) continue;
                    var nm = nv(machines[i].name);
                    var tp = nv(machines[i].type);
                    var label = (tp ? tp : '') + (nm ? (tp ? ' · ' : '') + nm : '');
                    if (!label) continue;
                    typeNames[c] = typeNames[c] ? (typeNames[c] + ', ' + label) : label;
                }
                renderTypeSelect();
                var cmd4 = 0, cmd3 = 0;
                for (var k = 0; k < staging.length; k++) {
                    if (nv(staging[k].Command) === '4') cmd4++;
                    if (nv(staging[k].Command) === '3') cmd3++;
                }
                setKpi('kpiStaging', String(staging.length));
                setKpi('kpiCmd4', String(cmd4));
                setKpi('kpiCmd3', String(cmd3));
                setKpi('kpiMain', String(mainRows.length));
                renderStaging();
                renderMain();
            })
            .catch(function () { showBanner('Сервер недоступен (setupFilesData.jsp)', 'err'); });
    }

    /* ===== Выбранные строки ===== */
    function selectedIds() {
        var out = [];
        var boxes = document.querySelectorAll('.sf-chk:checked');
        for (var i = 0; i < boxes.length; i++) out.push(boxes[i].getAttribute('data-id'));
        return out;
    }
    function toggleAll(master) {
        var boxes = document.querySelectorAll('.sf-chk');
        for (var i = 0; i < boxes.length; i++) boxes[i].checked = master.checked;
    }
    /** Отметить все отображённые строки, которым уже установлена команда 3/4. */
    function selectCommanded() {
        var rows = stagingFiltered();
        var commanded = {};
        for (var i = 0; i < rows.length; i++) {
            var c = nv(rows[i].Command);
            if (c === '3' || c === '4') commanded[nv(rows[i].ID)] = true;
        }
        var boxes = document.querySelectorAll('.sf-chk');
        var marked = 0;
        for (var k = 0; k < boxes.length; k++) {
            boxes[k].checked = !!commanded[nv(boxes[k].getAttribute('data-id'))];
            if (boxes[k].checked) marked++;
        }
        if (!marked) showBanner('Нет строк с командой 3 или 4 в отображаемом списке', 'err');
    }
    function needSelection() {
        var ids = selectedIds();
        if (!ids.length) {
            showBanner('Отметьте строки в таблице «Новые файлы с установок»', 'err');
            return null;
        }
        return ids;
    }

    /* ===== Действия ===== */
    function postAction(body) {
        return fetch('setupFilesData.jsp', {
            method: 'POST',
            credentials: 'same-origin',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
            body: body
        })
        .then(function (r) {
            if (r.status === 401) { location.href = 'login.jsp'; throw new Error('unauthorized'); }
            return r.json();
        });
    }
    function idsBody(ids, extra) {
        var parts = [];
        for (var i = 0; i < ids.length; i++) parts.push('ids=' + encodeURIComponent(ids[i]));
        if (extra) parts.push(extra);
        return parts.join('&');
    }

    function setCommand(cmd) {
        var ids = needSelection();
        if (!ids) return;
        postAction(idsBody(ids, 'action=set_command&command=' + encodeURIComponent(cmd)))
            .then(function (d) {
                showBanner(d.message || 'Команда установлена', d.ok ? 'ok' : 'err');
                if (d.ok) loadList();
            })
            .catch(function () { showBanner('Сервер недоступен', 'err'); });
    }

    function deleteRows() {
        var ids = needSelection();
        if (!ids) return;
        if (!window.confirm('Удалить выбранные строки (' + ids.length + ') из Setup_Machine_Files_New?')) return;
        postAction(idsBody(ids, 'action=delete_rows'))
            .then(function (d) {
                showBanner(d.message || 'Строки удалены', d.ok ? 'ok' : 'err');
                if (d.ok) loadList();
            })
            .catch(function () { showBanner('Сервер недоступен', 'err'); });
    }

    function doTransfer() {
        var ids = needSelection();
        if (!ids) return;
        if (!window.confirm('Перенести выбранные строки (' + ids.length + ') в основной набор Setup_Machine_Files? Файл с таким именем в наборе будет заменён, нового — добавлен (Status=3).')) return;
        postAction(idsBody(ids, 'action=transfer'))
            .then(function (d) {
                if (!d.ok) {
                    showBanner(d.message || 'Перенос не выполнен', 'err');
                    return;
                }
                showBanner(d.message || 'Перенос выполнен', 'ok');
                renderTransferResults(d.results || []);
                loadList();
            })
            .catch(function () { showBanner('Сервер недоступен', 'err'); });
    }

    function renderTransferResults(results) {
        var card = document.getElementById('transferCard');
        var box = document.getElementById('transferResults');
        if (!card || !box) return;
        if (!results.length) { card.style.display = 'none'; return; }
        var html = '<table><thead><tr><th>ID</th><th>Файл</th><th>Набор</th><th>Результат</th><th>Подробность</th></tr></thead><tbody>';
        for (var i = 0; i < results.length; i++) {
            var r = results[i];
            html += '<tr>'
                + '<td class="c-mono">' + esc(r.ID) + '</td>'
                + '<td class="c-mono">' + esc(r.FileName) + '</td>'
                + '<td class="c-mono">' + esc(r.M_Type) + '</td>'
                + '<td>' + (r.ok ? '<span class="status ok">' + esc(r.action) + '</span>'
                                   : '<span class="status bad">ошибка</span>') + '</td>'
                + '<td>' + (r.ok ? '' : esc(r.message)) + '</td>'
                + '</tr>';
        }
        html += '</tbody></table>';
        box.innerHTML = html;
        card.style.display = 'block';
    }
    function hideTransfer() {
        var card = document.getElementById('transferCard');
        if (card) card.style.display = 'none';
    }

    /* ===== Меню/тема/часы (как monitor.jsp) ===== */
    var sidebar = document.getElementById('sidebar');
    var backdrop = document.getElementById('backdrop');
    var openBtn = document.getElementById('openMenu');
    var closeBtn = document.getElementById('closeMenu');
    function closeMenu() {
        if (sidebar) sidebar.classList.remove('open');
        if (backdrop) backdrop.classList.remove('show');
    }
    if (openBtn) openBtn.addEventListener('click', function () { sidebar.classList.add('open'); backdrop.classList.add('show'); });
    if (closeBtn) closeBtn.addEventListener('click', closeMenu);
    if (backdrop) backdrop.addEventListener('click', closeMenu);

    var themeBtn = document.getElementById('themeToggle');
    if (themeBtn) {
        themeBtn.addEventListener('click', function () {
            var root = document.documentElement;
            var dark = root.classList.toggle('dark');
            try { localStorage.setItem('npk2_theme', dark ? 'dark' : 'light'); } catch (e) { }
        });
    }
    var clockEl = document.getElementById('clock');
    function tick() {
        if (!clockEl) return;
        var d = new Date();
        function p2(v) { return (v < 10 ? '0' : '') + v; }
        clockEl.textContent = p2(d.getHours()) + ':' + p2(d.getMinutes()) + ':' + p2(d.getSeconds());
    }
    tick();
    setInterval(tick, 1000);

    /* ===== Первый запуск ===== */
    /* Обработчики в разметке (onclick=/onchange=) ищут функции в глобальной
       области — публикуем их (сам блок остаётся изолированным IIFE) */
    window.loadList = loadList;
    window.doTransfer = doTransfer;
    window.setCommand = setCommand;
    window.deleteRows = deleteRows;
    window.toggleAll = toggleAll;
    window.selectCommanded = selectCommanded;
    window.hideTransfer = hideTransfer;

    loadList();
})();
</script>
</body>
</html>
