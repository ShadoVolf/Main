<%--
    Document   : markerData (веб-просмотр маркировки)
    Created on : 31.12.2026
    Author     : НПК-2

    JSON-данные страницы marker.jsp: журнал маркировки (таблица marker), скрипт
    лазерной маркировки и эскиз, логотипы и контрольная таблица (картинки).
    Логика — в классе servlets.marker.web.MarkerWeb.

    Доступ: только вошедшие пользователи (сессия "loginuser", уровень <= 10).
--%>
<%@page contentType="application/json; charset=UTF-8" pageEncoding="UTF-8"%><%--
--%><%@page import="Login.User"%><%@page import="servlets.marker.web.MarkerWeb"%><%
    out.clearBuffer();
    User loginuser = null;
    try {
        Object u = session.getAttribute("loginuser");
        if (u instanceof Login.User) {
            loginuser = (Login.User) u;
        }
    } catch (Exception ignored) {
        loginuser = null;
    }
    if (loginuser == null || loginuser.getName() == null || loginuser.getAccessLevel() > 10) {
        response.setStatus(403);
        out.print("{\"ok\":false,\"error\":\"Доступ только авторизованным пользователям портала\"}");
        return;
    }
    new MarkerWeb().handle(request, response);
%>
