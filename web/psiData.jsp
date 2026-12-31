<%--
    Document   : psiData (данные журналов ПСИ и угла)
    Created on : 01.01.2027
    Author     : НПК-2

    JSON-эндпоинт страницы psi.jsp:
      action=journal — журнал ПСИ (psi_journal): МСК/год/месяц, постранично;
      action=ugol    — журнал угла (psi_ugol): МСК, постранично.

    Данные — servlets.psijournal.PsiWeb (SELECT с параметрами, имена
    справочников кэшируются на запрос). Доступ: вошедшие (уровень <= 10).
--%>
<%@page contentType="application/json; charset=UTF-8" pageEncoding="UTF-8"%><%--
--%><%@page import="Login.User"%><%@page import="java.io.IOException"%><%@page import="java.sql.SQLException"%><%@page import="servlets.psijournal.PsiWeb"%><%
    out.clearBuffer();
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
        response.setStatus(403);
        out.print("{\"ok\":false,\"error\":\"Доступ только авторизованным пользователям портала\"}");
        return;
    }
    try {
        new PsiWeb().handle(request, response);
    } catch (java.sql.SQLException ex) {
        response.setStatus(500);
        out.print("{\"ok\":false,\"error\":\"База данных: "
                + ex.toString().replace('\"', '\'') + "\"}");
    } catch (Exception ex) {
        response.setStatus(500);
        out.print("{\"ok\":false,\"error\":\""
                + ex.toString().replace('\"', '\'') + "\"}");
    }
%>
