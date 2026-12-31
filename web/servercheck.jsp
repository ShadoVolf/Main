<%--
    Document   : servercheck
    Created on : 23.12.2026
    Author     : НПК-2
    Проверка доступности серверов (таблица ServerList) - отдельная страница.
    Данные - сервлет servlets.service.Servlet.ServerCheck (JSON):
      - Aplication/Mail/Report/прочие: TCP-порт (приложения - + HTTP /Main/);
      - mySql/MariaDB/MSSql: JDBC-подключение и SELECT 1;
      - Alert: TCP-порт + ТЕСТОВОЕ СООБЩЕНИЕ в Rocket.Chat (POST /alert):
        строка Type='Alert' доступна, только если бот принял сообщение.
    Доступ - как у monitor.jsp: уровень доступа <= 1 (администратор).
--%>

<%@page import="java.util.Vector"%>
<%@page import="java.util.HashMap"%>
<%@page import="java.sql.Connection"%>
<%@page import="java.sql.Statement"%>
<%@page import="java.sql.ResultSet"%>
<%@page import="Admin.DB.Connect.Connect"%>
<%@page import="Login.User"%>
<%@page contentType="text/html" pageEncoding="UTF-8"%>

<%!
    /* ===== Экранирование HTML ===== */

    String scEsc(String s) {
        if (s == null) {
            return "";
        }
        StringBuffer sb = new StringBuffer();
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

    /* ===== Список серверов из ServerList (для первичной отрисовки таблицы) ===== */

    Vector scServers() {
        Vector rows = new Vector();
        try {
            Connection base = Connect.getConnection("mySql");
            if (base != null) {
                Statement st = base.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT ID, Type, Name, IP, Port, Online, Active FROM ServerList ORDER BY ID ASC");
                while (rs.next()) {
                    Vector r = new Vector();
                    for (int c = 1; c <= 7; c++) {
                        String v = rs.getString(c);
                        r.addElement(v == null ? "" : v.trim());
                    }
                    rows.addElement(r);
                }
                rs.close();
                st.close();
                base.close();
            }
        } catch (Exception ignored) { }
        return rows;
    }

    /* ===== Пояснение к типу сервера ===== */

    String scTypeNote(String type) {
        if (type == null) {
            return "";
        }
        String t = type.trim().toLowerCase();
        if (t.equals("aplication")) {
            return "сервер приложений: TCP + HTTP /Main/";
        }
        if (t.equals("alert")) {
            return "alert-сервер: TCP + тестовое сообщение";
        }
        if (t.equals("mail")) {
            return "почтовый сервер: TCP-порт SMTP";
        }
        if (t.equals("mysql") || t.equals("mariadb") || t.equals("mssql")) {
            return "сервер БД: JDBC + SELECT 1";
        }
        return "TCP-порт";
    }
%>

<%
    /* ===== Доступ: только администраторы (как monitor.jsp) ===== */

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

    Vector servers = scServers();
%>
<!DOCTYPE html>
<html lang="ru">
<head>
    <meta charset="UTF-8">
    <meta http-equiv="X-UA-Compatible" content="IE=edge">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>НПК-2 — Проверка доступности серверов</title>
    <meta name="description" content="Проверка доступности серверов НПК-2: TCP, SQL-подключение, тестовое сообщение в Rocket.Chat для alert-сервера.">
    <script>try { if (localStorage.getItem('npk2_theme') === 'dark') { document.documentElement.classList.add('dark'); } } catch (e) { }</script>
    <link rel="preconnect" href="https://fonts.googleapis.com">
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
    <link href="https://fonts.googleapis.com/css2?family=JetBrains+Mono:wght@400;500;600;700&family=Manrope:wght@400;500;600;700&family=Plus+Jakarta+Sans:wght@600;700&display=swap" rel="stylesheet" media="print" onload="this.media='all'">
    <link href="dashboard.css" rel="stylesheet" type="text/css">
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

                <a class="dash-nav-link" href="setupFiles.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z"/><polyline points="13 2 13 9 20 9"/></svg>
                    <span>Файлы установки</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link active" href="servercheck.jsp">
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
                <a class="dash-nav-link" href="DB_SYNC.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
                    <span>DB_SYNC</span>
                </a>
            </div>
        </nav>
        <div class="dash-sidebar-foot">
            <div class="dash-side-user">
                <div class="who">
                    <div class="nm"><%= scEsc(dashWho) %></div>
                    <div class="sub"><%= scEsc(dashWhoSub) %></div>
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
                <span class="label">Проверка серверов</span>
            </div>
            <span class="dash-clock mono" id="clock">--:--:--</span>
            <button class="btn-icon" id="themeToggle" type="button" aria-label="Переключить тему">
                <span class="opt-dark"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg> Тёмная</span>
                <span class="opt-light"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 20v2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg> Светлая</span>
            </button>
            <span class="dash-userchip"><%= scEsc(dashWho) %></span>
        </header>

        <main class="dash-content">
            <div class="dash-pagehead">
                <div>
                    <h1>Проверка доступности серверов</h1>
                    <p class="subtitle">Таблица ServerList · TCP-порты, SQL-подключение, тестовое сообщение в Rocket.Chat для alert-сервера</p>
                </div>
                <div class="actions">
                    <a class="btn btn-ghost" href="index.jsp">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>
                        На главную
                    </a>
                    <button class="btn btn-primary" type="button" id="checkBtn">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/></svg>
                        Проверить все
                    </button>
                </div>
            </div>

            <div class="dash-card dash-mb">
                <div class="dash-card-head">
                    <h2>Как выполняется проверка</h2>
                </div>
                <div style="padding:16px 20px">
                    <table class="dash-table">
                        <tbody>
                            <tr><td class="c-mono">Aplication</td><td>TCP-порт + HTTP-запрос <span class="c-mono">/Main/</span> — отвечает ли Tomcat и приложение</td></tr>
                            <tr><td class="c-mono">mySql · MariaDB · MSSql</td><td>JDBC-подключение (логин/пароль из ServerList) и тестовый <span class="c-mono">SELECT 1</span></td></tr>
                            <tr><td class="c-mono">Mail</td><td>TCP-порт почтового сервера (SMTP) из ServerList</td></tr>
                            <tr><td class="c-mono">Alert</td><td>TCP-порт + <b>тестовое сообщение</b> в Rocket.Chat (<span class="c-mono">POST /alert</span>): сервер считается доступным, только если бот RoketBot принял сообщение</td></tr>
                            <tr><td class="c-mono">прочие типы</td><td>TCP-порт</td></tr>
                        </tbody>
                    </table>
                    <p class="c-mut" style="margin:12px 0 0">Строки с Online=0 не проверяются. «Проверить все» опрашивает серверы ПОСЛЕДОВАТЕЛЬНО — каждый шаг появляется в живом логе по мере выполнения; недоступный сервер ждёт не дольше 4–6 секунд. Кнопка «Проверить» в строке запускает проверку одного сервера. При проверке alert-сервера в общий канал Rocket.Chat уходит короткое тестовое сообщение.</p>
                </div>
            </div>

            <div class="dash-card">
                <div class="dash-card-head">
                    <h2>Серверы (ServerList)</h2>
                    <span class="dash-card-link" style="cursor:default" id="scSummary">Всего: <%= servers.size() %></span>
                </div>
                <div class="table-wrap">
                    <table class="dash-table" id="scTable">
                        <thead>
                            <tr>
                                <th>ID</th>
                                <th>Тип</th>
                                <th>Имя</th>
                                <th>Адрес</th>
                                <th>Online</th>
                                <th>Active</th>
                                <th>Проверка</th>
                                <th>Время</th>
                                <th>Детали</th>
                                <th></th>
                            </tr>
                        </thead>
                        <tbody>
                        <% if (servers.isEmpty()) { %>
                            <tr>
                                <td colspan="10">
                                    <div class="dash-empty">Таблица ServerList пуста или база недоступна</div>
                                </td>
                            </tr>
                        <% } else {
                               for (int i = 0; i < servers.size(); i++) {
                                   Vector r = (Vector) servers.get(i);
                                   String sid = scEsc((String) r.get(0));
                                   String stype = scEsc((String) r.get(1));
                                   String sname = scEsc((String) r.get(2));
                                   String sip = scEsc((String) r.get(3));
                                   String sport = scEsc((String) r.get(4));
                                   String sonline = scEsc((String) r.get(5));
                                   String sactive = scEsc((String) r.get(6));
                        %>
                            <tr data-sid="<%= sid %>">
                                <td class="c-mono"><%= sid %></td>
                                <td class="c-mono"><%= stype %></td>
                                <td><%= sname %></td>
                                <td class="c-mono"><%= sip %>:<%= sport %></td>
                                <td class="c-mono"><%= sonline %></td>
                                <td class="c-mono"><%= sactive %></td>
                                <td class="sc-status"><span class="status neut">—</span></td>
                                <td class="sc-time c-mut">—</td>
                                <td class="sc-details c-mut" title="<%= scEsc(scTypeNote((String) r.get(1))) %>"><%= scEsc(scTypeNote((String) r.get(1))) %></td>
                                <td><button class="btn btn-ghost btn-sm sc-check-btn" type="button" data-sid="<%= sid %>">Проверить</button></td>
                            </tr>
                        <%   }
                           } %>
                        </tbody>
                    </table>
                </div>
            </div>

            <div class="dash-card">
                <div class="dash-card-head">
                    <h2>Живой лог проверки</h2>
                    <span class="dash-card-link" style="cursor:default">
                        <button class="btn btn-ghost btn-sm" type="button" id="scClearLog">Очистить</button>
                    </span>
                </div>
                <div style="padding:0 20px 16px">
                    <div id="scLog" class="sc-log mono" aria-live="polite">
                        <div class="sc-log-empty c-mut">Лог пуст — нажмите «Проверить все» или «Проверить» у отдельного сервера</div>
                    </div>
                </div>
            </div>
        </main>

        <footer class="dash-footer">АО «Морион» · НПК-2 · Информационный портал</footer>
    </div>
</div>

<script>
(function () {
    'use strict';

    /* Часы в шапке */
    var clock = document.getElementById('clock');
    function pad(n) { return n < 10 ? '0' + n : '' + n; }
    function tick() {
        if (!clock) { return; }
        var d = new Date();
        clock.textContent = pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
    }
    tick();
    setInterval(tick, 1000);

    /* Тема */
    var themeBtn = document.getElementById('themeToggle');
    if (themeBtn) {
        themeBtn.addEventListener('click', function () {
            var dark = document.documentElement.classList.toggle('dark');
            try { localStorage.setItem('npk2_theme', dark ? 'dark' : 'light'); } catch (e) { }
        });
    }

    /* Мобильное меню */
    var sidebar = document.getElementById('sidebar');
    var backdrop = document.getElementById('backdrop');
    var openBtn = document.getElementById('openMenu');
    var closeBtn = document.getElementById('closeMenu');
    function closeMenu() {
        sidebar.classList.remove('open');
        backdrop.classList.remove('show');
    }
    if (openBtn) { openBtn.addEventListener('click', function () { sidebar.classList.add('open'); backdrop.classList.add('show'); }); }
    if (closeBtn) { closeBtn.addEventListener('click', closeMenu); }
    if (backdrop) { backdrop.addEventListener('click', closeMenu); }

    /* ===== Проверка серверов ===== */

    function setText(el, text) { if (el) { el.textContent = text; } }

    function statusBadge(check) {
        if (check === 'ok') { return '<span class="status ok">доступен</span>'; }
        if (check === 'fail') { return '<span class="status bad">недоступен</span>'; }
        if (check === 'skip') { return '<span class="status warn">пропущен</span>'; }
        return '<span class="status neut">—</span>';
    }

    /* ===== Живой лог ===== */

    var logBox = document.getElementById('scLog');
    var logCount = 0;

    function logClear() {
        if (!logBox) { return; }
        while (logBox.firstChild) { logBox.removeChild(logBox.firstChild); }
        logCount = 0;
    }

    function logLine(kind, text) {
        if (!logBox) { return; }
        var firstEmpty = logBox.querySelector('.sc-log-empty');
        if (firstEmpty) { logBox.removeChild(firstEmpty); }
        /* ограничение: последние 800 строк, старые срезаются */
        logCount++;
        var d = new Date();
        var line = document.createElement('div');
        line.className = 'sc-log-line ' + (kind || '');
        line.textContent = (d.getHours() < 10 ? '0' : '') + d.getHours() + ':'
            + (d.getMinutes() < 10 ? '0' : '') + d.getMinutes() + ':'
            + (d.getSeconds() < 10 ? '0' : '') + d.getSeconds() + '  ' + text;
        logBox.appendChild(line);
        if (logCount > 800) {
            logBox.removeChild(logBox.firstChild);
            logCount--;
        }
        logBox.scrollTop = logBox.scrollHeight;
    }

    function logRequest(text) { logLine('req', '>> ' + text); }
    function logResponse(text) { logLine('resp', '<< ' + text); }
    function logInfo(text) { logLine('info', text); }
    function logHint(text) { logLine('hint', 'ℹ ' + text); }
    function logHead(text) { logLine('head', '—— ' + text + ' ——'); }

    var clearBtn2 = document.getElementById('scClearLog');
    if (clearBtn2) { clearBtn2.addEventListener('click', logClear); }

    /* ===== Обновление строки таблицы по результату ===== */

    function applyResult(s) {
        var tr = document.querySelector('#scTable tbody tr[data-sid="' + s.id + '"]');
        if (!tr) { return; }
        var st = tr.querySelector('.sc-status');
        var tm = tr.querySelector('.sc-time');
        var dt = tr.querySelector('.sc-details');
        var rb = tr.querySelector('.sc-check-btn');
        if (st) { st.innerHTML = statusBadge(s.check); }
        if (tm) { tm.textContent = s.time + ' мс'; }
        if (dt) { dt.textContent = s.details || ''; dt.title = s.details || ''; }
        if (rb) { rb.disabled = false; rb.classList.remove('is-loading'); }
        /* строки лога сервера: запрос -> ответ; подсказка оператору - курсивом */
        if (s.log) {
            for (var j = 0; j < s.log.length; j++) {
                var line = s.log[j];
                if (line.indexOf('ЗАПРОС:') === 0) { logRequest(line.substring(8)); }
                else if (line.indexOf('ОТВЕТ:') === 0) { logResponse(line.substring(7)); }
                else if (line.indexOf('ПОДСКАЗКА:') === 0) { logHint(line.substring(11)); }
                else if (line.indexOf('==') === 0) { logHead(line.substring(3)); }
                else { logInfo(line); }
            }
        }
    }

    /* ===== Проверка ОДНОГО сервера (кнопка в строке или шаг общего цикла) ===== */

    /* Обрезка длинного сырого ответа для строки лога (полный - в консоли браузера) */
    function scShort(raw, max) {
        var s = String(raw == null ? '' : raw);
        return s.length > max ? s.substring(0, max) + '… (' + s.length + ' симв., полный ответ - в консоли браузера F12)' : s;
    }

    function checkOne(id, done) {
        var tr = document.querySelector('#scTable tbody tr[data-sid="' + id + '"]');
        var stCell = tr ? tr.querySelector('.sc-status') : null;
        var rb = tr ? tr.querySelector('.sc-check-btn') : null;
        if (stCell) { stCell.innerHTML = '<span class="status warn">проверка…</span>'; }
        if (rb) { rb.disabled = true; rb.classList.add('is-loading'); }

        /* Запрос виден в живом логе СРАЗУ при отправке (не после ответа),
           дублируется в консоль браузера - F12 */
        var url = 'ServerCheck?ID=' + encodeURIComponent(id);
        logRequest('GET ' + url + ' (проверка сервера #' + id + ')');
        try { console.log('[ServerCheck] >> GET ' + url); } catch (e) { }

        var x = new XMLHttpRequest();
        x.open('GET', url, true);
        x.onreadystatechange = function () {
            if (x.readyState !== 4) { return; }
            /* HTTP-уровень всегда виден: код, сырой ответ (обрезан в логе,
               полностью - в консоли браузера) */
            try { console.log('[ServerCheck] << HTTP ' + x.status + ' ' + x.responseText); } catch (e) { }
            if (x.status !== 200) {
                logResponse('HTTP ' + x.status + ' — проверка сервера #' + id
                    + ' не выполнена (нет прав или ошибка сервера)'
                    + (x.responseText ? '; ответ: ' + scShort(x.responseText, 200) : ' (тело ответа пусто)'));
                if (stCell) { stCell.innerHTML = statusBadge('fail'); }
                if (rb) { rb.disabled = false; rb.classList.remove('is-loading'); }
                if (done) { done('fail'); }
                return;
            }
            var data;
            try { data = JSON.parse(x.responseText); } catch (e) {
                logResponse('сервер #' + id + ': ответ не JSON — ' + scShort(x.responseText, 200));
                return afterBad(id, stCell, rb, done);
            }
            if (!data || !data.servers) {
                logResponse('сервер #' + id + ': в ответе нет массива servers — ' + scShort(x.responseText, 200));
                return afterBad(id, stCell, rb, done);
            }
            if (!data.servers.length) {
                /* Сервлет вернул пустой список: либо строки нет (ID), либо ошибка БД */
                logResponse('сервер #' + id + ': список серверов пуст'
                    + (data.dberror ? ' — ошибка БД: ' + data.dberror : ' — строка ServerList не найдена'));
                return afterBad(id, stCell, rb, done);
            }
            applyResult(data.servers[0]);
            if (done) { done(data.servers[0].check); }
        };
        x.send(null);
    }

    /* Завершение неудачной проверки одной строки: статус "недоступен", кнопка снова активна */
    function afterBad(id, stCell, rb, done) {
        if (stCell) { stCell.innerHTML = statusBadge('fail'); }
        if (rb) { rb.disabled = false; rb.classList.remove('is-loading'); }
        if (done) { done('fail'); }
    }

    /* ===== Общая проверка: ПОСЛЕДОВАТЕЛЬНО, по одному серверу за раз ===== */

    var busyAll = false;

    function countFromTable() {
        var rows = document.querySelectorAll('#scTable tbody tr[data-sid]');
        var ok = 0, fail = 0, skip = 0;
        for (var i = 0; i < rows.length; i++) {
            var t = rows[i].querySelector('.sc-status .status');
            if (!t) { continue; }
            if (t.classList.contains('ok')) { ok++; }
            else if (t.classList.contains('bad')) { fail++; }
            else if (t.classList.contains('warn') && t.textContent !== 'проверка…') { skip++; }
        }
        return { total: rows.length, ok: ok, fail: fail, skip: skip };
    }

    function updateSummary(label) {
        setText(document.getElementById('scSummary'), label);
    }

    function runAll() {
        if (busyAll) { return; }
        var rows = document.querySelectorAll('#scTable tbody tr[data-sid]');
        if (!rows.length) { return; }
        busyAll = true;
        var btn = document.getElementById('checkBtn');
        if (btn) { btn.disabled = true; btn.classList.add('is-loading'); }
        logHead('ОБЩАЯ ПРОВЕРКА: ' + rows.length + ' серверов, выполняется последовательно');
        updateSummary('Проверка: 0 из ' + rows.length);

        var ids = [];
        for (var i = 0; i < rows.length; i++) { ids.push(rows[i].getAttribute('data-sid')); }

        var pos = 0;
        function step() {
            if (pos >= ids.length) {
                var c = countFromTable();
                var label = 'Всего: ' + c.total + ' · доступно: ' + c.ok
                    + ' · недоступно: ' + c.fail + (c.skip > 0 ? ' · пропущено: ' + c.skip : '');
                updateSummary(label);
                logHead('ОБЩАЯ ПРОВЕРКА ЗАВЕРШЕНА: доступно ' + c.ok + ', недоступно ' + c.fail
                    + (c.skip > 0 ? ', пропущено ' + c.skip : '') + ' из ' + c.total);
                if (btn) { btn.disabled = false; btn.classList.remove('is-loading'); }
                busyAll = false;
                return;
            }
            var id = ids[pos];
            pos++;
            updateSummary('Проверка: ' + pos + ' из ' + ids.length);
            checkOne(id, step);
        }
        step();
    }

    /* ===== Кнопка «Проверить все» ===== */

    var checkBtn = document.getElementById('checkBtn');
    if (checkBtn) { checkBtn.addEventListener('click', runAll); }

    /* ===== Кнопки «Проверить» в строках ===== */

    var rowBtns = document.querySelectorAll('.sc-check-btn');
    for (var b = 0; b < rowBtns.length; b++) {
        rowBtns[b].addEventListener('click', (function (btn) {
            return function () {
                if (busyAll || btn.disabled) { return; }
                var id = btn.getAttribute('data-sid');
                logHead('ПРОВЕРКА ОДНОГО СЕРВЕРА #' + id);
                checkOne(id, null);
            };
        })(rowBtns[b]));
    }

    /* Автопроверка при открытии страницы */
    runAll();
})();
</script>
</body>
</html>
