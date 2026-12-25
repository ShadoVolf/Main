<%--
  ============================================================================
  Страница setupFiles.jsp «Файлы установки» (раздел «Синхронизация и
  установки»): JSON-эндпоинт.

  GET:
    mode=list[&mtype=код] - staging Setup_Machine_Files_New (файлы,
        выгруженные установками и ожидающие решения), основной набор
        Setup_Machine_Files (по коду набора или весь) и список установок
        (machines) с кодами наборов (Setup_M_Type ?? M_Type).

  POST (только AccessLevel <= 1, как monitor.jsp / DB_SYNC.jsp):
    action=set_command  - установить Command выбранным строкам staging;
                          параметры ids (многократный или через запятую) и
                          command: 2 — выгружено, ждёт решения;
                          3 — заменить файл в основном наборе;
                          4 — добавить файл в основной набор;
    action=delete_rows  - удалить выбранные строки staging;
    action=transfer     - НЕМЕДЛЕННЫЙ перенос выбранных строк staging в
                          основной набор САМИМ СЕРВЕРОМ (SetupFilesAdmin
                          .transferByIds: файл FileName+M_Type есть в наборе
                          — заменить данными строки, нет — добавить как
                          новый со Status='3'; строка перенесена — удалить
                          из staging, ошибка — строка остаётся, причина в
                          ответе по каждой строке). Не зависит от цикла
                          клиента: строки с командой не переносились, пока
                          цикл файлов установки установки не работает
                          (набор Setup_M_Type=27, W2200(72739)).
  ============================================================================
--%>
<%@page contentType="application/json;charset=UTF-8" pageEncoding="UTF-8"%>
<%@page import="Login.User"%>
<%@page import="servlets.SyncFiles.SetupFilesAdmin"%>
<%@page import="java.util.HashMap"%>
<%@page import="java.util.Iterator"%>
<%@page import="java.util.Vector"%>
<%!
    private static String nv(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private static String jesc(Object o) {
        if (o == null) return "";
        String s = o.toString();
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n");  break;
                case '\r': b.append("\\r");  break;
                case '\t': b.append("\\t");  break;
                default:
                    if (c < 0x20) {
                        String h = Integer.toHexString((int) c);
                        while (h.length() < 4) h = "0" + h;
                        b.append("\\u").append(h);
                    } else {
                        b.append(c);
                    }
            }
        }
        return b.toString();
    }
%>
<%
    /* ===== Доступ: только администраторы (уровень <= 1), как monitor.jsp ===== */

    User loginuser = (User) session.getAttribute("loginuser");
    if (loginuser == null || loginuser.getName() == null || loginuser.getName().trim().length() == 0
            || loginuser.getAccessLevel() > 1) {
        response.setStatus(401);
        out.print("{\"error\":\"unauthorized\"}");
        return;
    }

    String mode = nv(request.getParameter("mode"));
    String action = nv(request.getParameter("action"));

    /* ===== ID выбранных строк: многократный параметр ids или через запятую ===== */

    Vector ids = new Vector();
    String[] idParams = request.getParameterValues("ids");
    if (idParams != null) {
        for (int i = 0; i < idParams.length; i++) {
            String p = nv(idParams[i]);
            if (p.length() == 0) continue;
            int cm = p.indexOf(',');
            if (cm < 0) {
                ids.addElement(p);
            } else {
                String[] parts = p.split(",");
                for (int k = 0; k < parts.length; k++) {
                    String one = nv(parts[k]);
                    if (one.length() > 0) ids.addElement(one);
                }
            }
        }
    }

    if (mode.equals("list")) {
        String mtype = nv(request.getParameter("mtype"));
        StringBuilder j = new StringBuilder();
        j.append("{\"ok\":true");
        try {
            /* Установки с кодами наборов */
            j.append(",\"machines\":[");
            Vector machines = SetupFilesAdmin.listMachines();
            for (Iterator it = machines.iterator(); it.hasNext();) {
                HashMap m = (HashMap) it.next();
                j.append("{\"id\":\"").append(jesc(m.get("ID"))).append("\"");
                j.append(",\"name\":\"").append(jesc(m.get("Name"))).append("\"");
                j.append(",\"type\":\"").append(jesc(m.get("Type"))).append("\"");
                j.append(",\"m_type\":\"").append(jesc(m.get("M_Type"))).append("\"");
                j.append(",\"setup_m_type\":\"").append(jesc(m.get("Setup_M_Type"))).append("\"");
                j.append(",\"set_type\":\"").append(jesc(m.get("Set_Type"))).append("\"}");
                if (it.hasNext()) j.append(",");
            }
            j.append("]");
            /* Staging: файлы с установок, ожидающие решения */
            j.append(",\"staging\":[");
            Vector staging = SetupFilesAdmin.listStaging();
            for (Iterator it = staging.iterator(); it.hasNext();) {
                HashMap r = (HashMap) it.next();
                j.append("{\"ID\":\"").append(jesc(r.get("ID"))).append("\"");
                j.append(",\"M_Type\":\"").append(jesc(r.get("M_Type"))).append("\"");
                j.append(",\"FileName\":\"").append(jesc(r.get("FileName"))).append("\"");
                j.append(",\"Path\":\"").append(jesc(r.get("Path"))).append("\"");
                j.append(",\"MD5\":\"").append(jesc(r.get("MD5"))).append("\"");
                j.append(",\"Size\":\"").append(jesc(r.get("Size"))).append("\"");
                j.append(",\"FileType\":\"").append(jesc(r.get("FileType"))).append("\"");
                j.append(",\"Status\":\"").append(jesc(r.get("Status"))).append("\"");
                j.append(",\"Command\":\"").append(jesc(r.get("Command"))).append("\"");
                j.append(",\"Date\":\"").append(jesc(r.get("Date"))).append("\"}");
                if (it.hasNext()) j.append(",");
            }
            j.append("]");
            /* Основной набор по коду (пусто — весь) */
            j.append(",\"mainType\":\"").append(jesc(mtype)).append("\"");
            j.append(",\"main\":[");
            Vector main = SetupFilesAdmin.listMain(mtype);
            for (Iterator it = main.iterator(); it.hasNext();) {
                HashMap r = (HashMap) it.next();
                j.append("{\"ID\":\"").append(jesc(r.get("ID"))).append("\"");
                j.append(",\"M_Type\":\"").append(jesc(r.get("M_Type"))).append("\"");
                j.append(",\"FileName\":\"").append(jesc(r.get("FileName"))).append("\"");
                j.append(",\"Path\":\"").append(jesc(r.get("Path"))).append("\"");
                j.append(",\"MD5\":\"").append(jesc(r.get("MD5"))).append("\"");
                j.append(",\"Size\":\"").append(jesc(r.get("Size"))).append("\"");
                j.append(",\"FileType\":\"").append(jesc(r.get("FileType"))).append("\"");
                j.append(",\"Status\":\"").append(jesc(r.get("Status"))).append("\"");
                j.append(",\"Date\":\"").append(jesc(r.get("Date"))).append("\"}");
                if (it.hasNext()) j.append(",");
            }
            j.append("]");
            j.append("}");
            out.print(j.toString());
        } catch (Exception ex) {
            out.print("{\"ok\":false,\"message\":\"Ошибка чтения таблиц файлов установки: "
                    + jesc(ex.toString()) + "\"}");
        }
        return;
    }

    if (action.length() > 0) {
        try {
            if (action.equals("set_command")) {
                String command = nv(request.getParameter("command"));
                if (ids.isEmpty()) {
                    out.print("{\"ok\":false,\"message\":\"Не выбрано ни одной строки\"}");
                    return;
                }
                int done = SetupFilesAdmin.setCommand(ids, command);
                String what = command.equals("4") ? "добавить в основной набор"
                        : (command.equals("3") ? "заменить в основном наборе"
                        : (command.equals("2") ? "ждёт решения" : command));
                out.print("{\"ok\":true,\"message\":\"Команда установлена (" + what + "): "
                        + done + " стр., обработает первый же цикл клиента или кнопка «Отправить сейчас»\"}");
                return;
            }
            if (action.equals("delete_rows")) {
                if (ids.isEmpty()) {
                    out.print("{\"ok\":false,\"message\":\"Не выбрано ни одной строки\"}");
                    return;
                }
                int done = SetupFilesAdmin.deleteRows(ids);
                out.print("{\"ok\":true,\"message\":\"Удалено строк staging: " + done + "\"}");
                return;
            }
            if (action.equals("transfer")) {
                if (ids.isEmpty()) {
                    out.print("{\"ok\":false,\"message\":\"Не выбрано ни одной строки\"}");
                    return;
                }
                Vector results = SetupFilesAdmin.transferByIds(ids);
                StringBuilder j = new StringBuilder();
                int okCount = 0;
                j.append("{\"ok\":true,\"results\":[");
                for (Iterator it = results.iterator(); it.hasNext();) {
                    HashMap r = (HashMap) it.next();
                    boolean rowOk = Boolean.TRUE.equals(r.get("ok"));
                    if (rowOk) okCount++;
                    j.append("{\"ID\":\"").append(jesc(r.get("ID"))).append("\"");
                    j.append(",\"FileName\":\"").append(jesc(r.get("FileName"))).append("\"");
                    j.append(",\"M_Type\":\"").append(jesc(r.get("M_Type"))).append("\"");
                    j.append(",\"ok\":").append(rowOk);
                    if (rowOk) {
                        j.append(",\"action\":\"").append(jesc(r.get("action"))).append("\"");
                    } else {
                        j.append(",\"message\":\"").append(jesc(r.get("message"))).append("\"");
                    }
                    j.append("}");
                    if (it.hasNext()) j.append(",");
                }
                j.append("],\"okCount\":").append(okCount)
                 .append(",\"totalCount\":").append(results.size())
                 .append(",\"message\":\"Перенесено в основной набор: " + okCount + " из " + results.size() + "\"}");
                out.print(j.toString());
                return;
            }
            out.print("{\"ok\":false,\"message\":\"Неизвестное действие: " + jesc(action) + "\"}");
        } catch (Exception ex) {
            out.print("{\"ok\":false,\"message\":\"Ошибка выполнения действия: "
                    + jesc(ex.toString()) + "\"}");
        }
        return;
    }

    out.print("{\"error\":\"unknown mode\"}");
%>
