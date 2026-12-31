<%--
    Document   : logsData (журнал операций и ошибок)
    Created on : 31.12.2026
    Author     : НПК-2

    JSON-интерфейс страницы журнала logs.jsp (данные из локальной базы SQLite).

    Действия (параметр action):
      list    - записи по фильтру (JSON: total, rows[], more, status, csrf)
      stats   - сводка (счётчики по уровням, состояние записи в базу)
      facets  - списки типов/источников/пользователей для фильтров
      export  - выгрузка CSV по фильтру
      clear   - (POST, администратор) удалить записи старше N суток или всё
      compact - (POST, администратор) перестроить файл базы (VACUUM)

    Доступ: только вошедшие пользователи (сессия "loginuser", уровень <= 10);
    clear/compact — только администратор (уровень <= 1), POST + CSRF-токен.
--%>
<%@page contentType="application/json; charset=UTF-8" pageEncoding="UTF-8"%><%--
--%><%@page import="Login.User"%><%@page import="servlets.oplog.OpLogApi"%><%@page import="servlets.oplog.OpLogAccess"%><%
    out.clearBuffer();
    User loginuser = OpLogApi.currentUser(request);
    if (!OpLogAccess.canView(loginuser)) {
        response.setStatus(403);
        out.print("{\"ok\":false,\"error\":\"Доступ только авторизованным пользователям\"}");
        return;
    }
    new OpLogApi().handle(request, response);
%>
