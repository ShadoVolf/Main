/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import java.io.IOException;
import java.io.PrintWriter;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import Login.User;

/**
 * Данные для страницы просмотра журнала (logs.jsp): JSON-интерфейс и CSV-экспорт.
 * Сама страница logsData.jsp только проверяет право доступа и вызывает handle().
 *
 * Действия (параметр action):
 *   list      (GET)  - записи по фильтру: {ok, total, rows:[...], more, status, csrf}
 *   stats     (GET)  - сводка: {ok, stats, status, csrf}
 *   facets    (GET)  - списки для фильтров: {ok, types, sources, users}
 *   export    (GET)  - CSV-выгрузка по фильтру (UTF-8, разделитель ";")
 *   clear     (POST) - удалить записи старше olderThanDays суток (или всё при all=1)
 *   compact   (POST) - перестроить файл базы (VACUUM) после массовых удалений
 *
 * Доступ: просмотр — любой вошедший пользователь (уровень допуска <= 10, как на
 * остальных страницах портала); clear/compact — только администратор
 * (уровень <= 1), методом POST и с CSRF-токеном из сессии.
 */
public final class OpLogApi {

    /** Максимальное число строк в CSV-выгрузке. */
    public static final int MAX_EXPORT_ROWS = 100000;
    /** Атрибут сессии с CSRF-токеном. */
    static final String CSRF_ATTR = "oplog.csrf";

    public OpLogApi() {
    }

    /** Обрабатывает запрос и пишет ответ. Никогда не бросает SQLException наружу. */
    public void handle(HttpServletRequest request, HttpServletResponse response) throws IOException {
        OpLog log = OpLog.get();
        String action = safeParam(request, "action");
        if (action == null || action.length() == 0) {
            action = "list";
        }
        try {
            OpLogStore store = log.requireStore();
            if ("list".equals(action)) {
                list(request, response, log, store);
            } else if ("stats".equals(action)) {
                stats(request, response, log, store);
            } else if ("facets".equals(action)) {
                facets(response, store);
            } else if ("export".equals(action)) {
                export(request, response, store);
            } else if ("clear".equals(action)) {
                clear(request, response, log, store);
            } else if ("compact".equals(action)) {
                compact(request, response, log, store);
            } else {
                jsonError(response, HttpServletResponse.SC_BAD_REQUEST, "Неизвестное действие: " + action);
            }
        } catch (OpLogApiException ex) {
            // отказ в доступе: не ошибка приложения, в журнал — как предупреждение безопасности
            log.event(OpLogEvent.LEVEL_WARN, OpLogEvent.TYPE_SECURITY, "OpLogApi", action,
                    "отказано: " + ex.getMessage(), null);
            jsonError(response, ex.status, ex.getMessage());
        } catch (SQLException ex) {
            log.warn(OpLogEvent.TYPE_SYSTEM, "OpLogApi", action, "ошибка чтения журнала: " + ex, null);
            jsonError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка базы журнала: " + ex.getMessage());
        } catch (RuntimeException ex) {
            log.error(OpLogEvent.TYPE_SYSTEM, "OpLogApi", action, "ошибка обработки запроса журнала", ex);
            if (!response.isCommitted()) {
                jsonError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Внутренняя ошибка: " + ex);
            }
        }
    }

    // ------------------------------------------------------------------ list

    void list(HttpServletRequest request, HttpServletResponse response, OpLog log, OpLogStore store)
            throws SQLException, IOException {
        OpLogFilter f = OpLogFilter.parse(request);
        long total = store.count(f);
        // читаем на одну строку больше, чтобы знать, есть ли следующая страница
        OpLogFilter page = copyWithLimit(f, f.limit + 1);
        List<OpLogEvent> rows = store.query(page);
        boolean more = rows.size() > f.limit;
        if (more) {
            rows.remove(rows.size() - 1);
        }
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"ok\":true,\"total\":").append(total).append(",\"more\":").append(more)
                .append(",\"rows\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            rowJson(sb, rows.get(i));
        }
        sb.append("],\"status\":");
        OpLogJson.appendMap(sb, log.statusMap());
        sb.append(",\"csrf\":");
        OpLogJson.appendString(sb, csrfToken(request));
        sb.append(",\"serverTime\":").append(System.currentTimeMillis());
        sb.append('}');
        writeJson(response, sb.toString());
    }

    static OpLogFilter copyWithLimit(OpLogFilter f, int limit) {
        OpLogFilter c = new OpLogFilter();
        c.level = f.level;
        c.errorsOnly = f.errorsOnly;
        c.type = f.type;
        c.excludeTypes = new java.util.ArrayList<String>(f.excludeTypes);
        c.source = f.source;
        c.user = f.user;
        c.ip = f.ip;
        c.q = f.q;
        c.fromTs = f.fromTs;
        c.toTs = f.toTs;
        c.limit = limit;
        c.offset = f.offset;
        return c;
    }

    static String rowJson(OpLogEvent e) {
        StringBuilder sb = new StringBuilder(256);
        rowJson(sb, e);
        return sb.toString();
    }

    static void rowJson(StringBuilder sb, OpLogEvent e) {
        sb.append("{\"id\":").append(e.id).append(",\"ts\":").append(e.ts).append(",\"time\":");
        OpLogJson.appendString(sb, formatTime(e.ts));
        sb.append(",\"level\":");
        OpLogJson.appendString(sb, e.level);
        sb.append(",\"type\":");
        OpLogJson.appendString(sb, e.type);
        sb.append(",\"source\":");
        OpLogJson.appendString(sb, e.source);
        sb.append(",\"action\":");
        OpLogJson.appendString(sb, e.action);
        sb.append(",\"status\":").append(e.status).append(",\"dur\":").append(e.durationMs);
        sb.append(",\"user\":");
        OpLogJson.appendString(sb, e.user);
        sb.append(",\"ip\":");
        OpLogJson.appendString(sb, e.ip);
        sb.append(",\"message\":");
        OpLogJson.appendString(sb, e.message);
        sb.append(",\"error\":");
        OpLogJson.appendString(sb, e.error);
        sb.append('}');
    }

    /** Время в локальной зоне сервера: yyyy-MM-dd HH:mm:ss. */
    public static String formatTime(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(ts));
    }

    // ------------------------------------------------------------------ stats

    void stats(HttpServletRequest request, HttpServletResponse response, OpLog log, OpLogStore store)
            throws SQLException, IOException {
        Map<String, Object> stats = store.stats(System.currentTimeMillis());
        StringBuilder sb = new StringBuilder(2048);
        sb.append("{\"ok\":true,\"stats\":");
        OpLogJson.appendMap(sb, stats);
        sb.append(",\"status\":");
        OpLogJson.appendMap(sb, log.statusMap());
        sb.append(",\"csrf\":");
        OpLogJson.appendString(sb, csrfToken(request));
        sb.append(",\"serverTime\":").append(System.currentTimeMillis());
        sb.append(",\"store\":{");
        OpLogJson.appendString(sb, "lastMaintenanceMs");
        sb.append(':').append(store.lastMaintenanceMs).append(',');
        OpLogJson.appendString(sb, "lastDeletedByAge");
        sb.append(':').append(store.lastDeletedByAge).append(',');
        OpLogJson.appendString(sb, "lastDeletedByLimit");
        sb.append(':').append(store.lastDeletedByLimit);
        sb.append("}}");
        writeJson(response, sb.toString());
    }

    // ------------------------------------------------------------------ facets

    void facets(HttpServletResponse response, OpLogStore store) throws SQLException, IOException {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"ok\":true,\"types\":");
        OpLogJson.appendMap(sb, store.groupBy("type"));
        sb.append(",\"sources\":");
        OpLogJson.appendMap(sb, store.groupBy("source"));
        sb.append(",\"users\":");
        OpLogJson.appendMap(sb, store.groupBy("user"));
        sb.append('}');
        writeJson(response, sb.toString());
    }

    // ------------------------------------------------------------------ export

    void export(final HttpServletRequest request, final HttpServletResponse response, final OpLogStore store)
            throws SQLException, IOException {
        OpLogFilter f = OpLogFilter.parse(request);
        int max = OpLogFilter.parseInt(OpLogFilter.param(request, "limit"), 20000);
        if (max <= 0) {
            max = 20000;
        }
        f.limit = max > MAX_EXPORT_ROWS ? MAX_EXPORT_ROWS : max;
        response.setContentType("text/csv; charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"oplog_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date()) + ".csv\"");
        response.setHeader("Cache-Control", "no-store");
        final PrintWriter out = response.getWriter();
        out.print('\uFEFF');                          // BOM: Excel распознаёт UTF-8
        final int[] count = new int[1];
        try {
            store.forEach(f, new OpLogStore.RowVisitor() {
                public void visit(OpLogEvent e) {
                    OpLogCsv.writeRow(out, formatTime(e.ts), e.level, e.type, e.source, e.action,
                            String.valueOf(e.status), String.valueOf(e.durationMs), e.user, e.ip, e.message, e.error);
                    count[0]++;
                    if (count[0] % 200 == 0) {
                        // клиент оборвал загрузку — не читать базу впустую
                        if (out.checkError()) {
                            throw new ExportAborted();
                        }
                    }
                }
            });
        } catch (ExportAborted ex) {
            return;                                   // ответ уже начат, писать JSON-ошибку поздно
        }
        out.flush();
    }

    /** Сигнал остановки выгрузки при обрыве соединения. */
    static final class ExportAborted extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    // ------------------------------------------------------------------ clear / compact

    void clear(HttpServletRequest request, HttpServletResponse response, OpLog log, OpLogStore store)
            throws SQLException, IOException {
        User admin = checkPost(request);
        int days = OpLogFilter.parseInt(OpLogFilter.param(request, "olderThanDays"), 30);
        if (days < 1) {
            days = 1;
        }
        if (days > 3650) {
            days = 3650;
        }
        boolean all = "1".equals(OpLogFilter.param(request, "all"));
        Long olderThan = all ? null : Long.valueOf(System.currentTimeMillis() - days * 24L * 60L * 60L * 1000L);
        int deleted = store.clear(olderThan);
        log.event(OpLogEvent.LEVEL_WARN, OpLogEvent.TYPE_SYSTEM, "OpLogApi", "clear",
                admin.getName(), OpLog.resolveIp(request),
                (all ? "журнал полностью очищен" : "удалены записи старше " + days + " сут")
                        + ", удалено " + deleted, null);
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ok\":true,\"deleted\":").append(deleted).append(",\"status\":");
        OpLogJson.appendMap(sb, log.statusMap());
        sb.append('}');
        writeJson(response, sb.toString());
    }

    void compact(HttpServletRequest request, HttpServletResponse response, OpLog log, OpLogStore store)
            throws SQLException, IOException {
        User admin = checkPost(request);
        long before = store.sizeBytes();
        store.vacuum();
        long after = store.sizeBytes();
        log.event(OpLogEvent.LEVEL_WARN, OpLogEvent.TYPE_SYSTEM, "OpLogApi", "compact",
                admin.getName(), OpLog.resolveIp(request),
                "файл журнала перестроен: " + before + " -> " + after + " байт", null);
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ok\":true,\"before\":").append(before).append(",\"after\":").append(after)
                .append(",\"status\":");
        OpLogJson.appendMap(sb, log.statusMap());
        sb.append('}');
        writeJson(response, sb.toString());
    }

    /**
     * Проверка для изменяющих действий: POST, администратор (уровень <= 1), CSRF-токен.
     * @throws OpLogApiException с кодом ответа HTTP при отказе
     */
    User checkPost(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            throw new OpLogApiException(HttpServletResponse.SC_METHOD_NOT_ALLOWED, "Только POST");
        }
        User user = currentUser(request);
        if (user == null || !OpLogAccess.canAdmin(user)) {
            throw new OpLogApiException(HttpServletResponse.SC_FORBIDDEN, "Требуются права администратора");
        }
        String token = OpLogFilter.param(request, "csrf");
        String expected = csrfToken(request);
        if (token == null || expected == null || !constantTimeEquals(token, expected)) {
            throw new OpLogApiException(HttpServletResponse.SC_FORBIDDEN, "Неверный CSRF-токен: обновите страницу");
        }
        return user;
    }

    /** CSRF-токен сессии (создаётся при первом обращении). */
    static String csrfToken(HttpServletRequest request) {
        HttpSession session = request.getSession(true);
        synchronized (session) {
            Object t = session.getAttribute(CSRF_ATTR);
            if (t instanceof String && ((String) t).length() == 32) {
                return (String) t;
            }
            byte[] raw = new byte[16];
            new SecureRandom().nextBytes(raw);
            StringBuilder sb = new StringBuilder(32);
            for (byte b : raw) {
                sb.append(String.format("%02x", b & 0xff));
            }
            session.setAttribute(CSRF_ATTR, sb.toString());
            return sb.toString();
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    /** Пользователь сессии или null. */
    public static User currentUser(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return null;
        }
        Object u = session.getAttribute("loginuser");
        if (u instanceof User) {
            User user = (User) u;
            return user.getName() != null ? user : null;
        }
        return null;
    }

    static String safeParam(HttpServletRequest request, String name) {
        try {
            String v = request.getParameter(name);
            return v == null ? null : v.trim();
        } catch (Throwable ex) {
            return null;
        }
    }

    static void writeJson(HttpServletResponse response, String json) throws IOException {
        response.setContentType("application/json; charset=UTF-8");
        response.setHeader("Cache-Control", "no-store, no-cache");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setCharacterEncoding("UTF-8");
        PrintWriter w = response.getWriter();
        w.write(json);
        w.flush();
    }

    static void jsonError(HttpServletResponse response, int status, String message) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(status);
        StringBuilder sb = new StringBuilder(128);
        sb.append("{\"ok\":false,\"error\":");
        OpLogJson.appendString(sb, message);
        sb.append('}');
        writeJson(response, sb.toString());
    }

    /** Ошибка доступа с HTTP-кодом (перехватывается в handle). */
    public static final class OpLogApiException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        public final int status;

        public OpLogApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }
}
