<%--
    Document   : statsData (спецификации, сбор, статистика, задания)
    Created on : 31.12.2026
    Author     : НПК-2

    JSON/данные страниц спецификаций, сбора и статистики:
      specs.jsp  -> servlets.stats.SpecWeb   (action=columns/types/list/row/norms/save/delete)
      sbor.jsp   -> servlets.stats.StatsWeb  (action=items/parties/params/measures/stats)
      stats.jsp  -> servlets.stats.StatsTasks(action=list/users/saveUserRocket/save/delete/run/
                                             runs/status/snapshotAll) + StatsWeb(stats/snapshot)
      action=pdf -> PDF-отчёт статистики изделия (StatsReportPdf)

    Доступ: просмотр — все вошедшие (уровень <= 10); редактирование спецификаций,
    задания и их запуск — уровень <= 5; ручные запуски заданий тоже <= 5.
--%>
<%@page contentType="application/json; charset=UTF-8" pageEncoding="UTF-8"%><%--
--%><%@page import="Login.User"%><%@page import="java.io.OutputStream"%><%@page import="servlets.stats.SpecWeb"%><%@page import="servlets.stats.StatsWeb"%><%@page import="servlets.stats.StatsTasks"%><%@page import="servlets.stats.StatsReportPdf"%><%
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
    boolean editor = loginuser.getAccessLevel() <= 5;
    String action = request.getParameter("action");
    if (action == null) {
        action = "";
    }
    action = action.trim();

    /* ---------- PDF-отчёт (binary) ---------- */
    if ("pdf".equals(action)) {
        String item = request.getParameter("item");
        String period = request.getParameter("period");
        if (item == null || item.trim().length() == 0) {
            response.setStatus(400);
            out.print("{\"ok\":false,\"error\":\"Не задано изделие\"}");
            return;
        }
        if (period == null || !("day".equals(period) || "week".equals(period)
                || "month".equals(period) || "all".equals(period))) {
            period = "week";
        }
        try {
            StatsWeb web = new StatsWeb();
            StatsWeb.ItemStats st = web.computeItemStats(item.trim(), period, request.getParameter("param"));
            String generatedAt = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(new java.util.Date());
            byte[] pdf = StatsTasks.pdfReport(st, generatedAt);
            response.setContentType("application/pdf");
            response.setHeader("Content-Disposition", "attachment; filename=\"stats_"
                    + item.replaceAll("[^A-Za-z0-9А-Яа-я_-]", "_") + "_" + period + ".pdf\"");
            response.setContentLength(pdf.length);
            OutputStream os = response.getOutputStream();
            os.write(pdf);
            os.flush();
        } catch (Exception ex) {
            response.reset();
            response.setStatus(500);
            out.print("{\"ok\":false,\"error\":\"Отчёт не сформирован: "
                    + ex.toString().replace('\"', '\'') + "\"}");
        }
        return;
    }

    /* ---------- классы модуля ---------- */
    if ("columns".equals(action) || "types".equals(action) || "list".equals(action)
            || "row".equals(action) || "norms".equals(action)) {
        new SpecWeb().handle(request, response);
        return;
    }
    if ("save".equals(action) || "delete".equals(action)) {
        if (!editor) {
            response.setStatus(403);
            out.print("{\"ok\":false,\"error\":\"Редактирование спецификаций — уровень доступа 5 и ниже\"}");
            return;
        }
        new SpecWeb().handle(request, response);
        return;
    }
    if ("items".equals(action) || "parties".equals(action) || "params".equals(action)
            || "measures".equals(action) || "stats".equals(action) || "snapshot".equals(action)) {
        new StatsWeb().handle(request, response);
        return;
    }
    // задания: просмотр — всем; управление/запуск — редакторам (префикс task* снимается в StatsTasks)
    if (action.startsWith("task")) {
        if (action.startsWith("taskSave") || action.startsWith("taskDelete")
                || action.startsWith("taskRun") || action.startsWith("taskSnapshot")) {
            if (!editor) {
                response.setStatus(403);
                out.print("{\"ok\":false,\"error\":\"Управление заданиями — уровень доступа 5 и ниже\"}");
                return;
            }
        }
        new StatsTasks().handle(request, response);
        return;
    }
    new StatsTasks().handle(request, response);
%>
