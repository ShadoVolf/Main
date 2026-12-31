/*
 * Проект Main (портал НПК-2). Просмотр и редактирование спецификаций.
 */
package servlets.stats;

import java.io.IOException;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Спецификации (таблица `specification`, MySQL coordinator) для страницы
 * specs.jsp: каскад «тип резонатора -> спецификации», строки целиком.
 *
 * Каскад как в DashBoard_New (SpecEditor: NameR -> список Name).
 * Редактирование: колонки читаются из information_schema — форма строится
 * по фактическим колонкам таблицы, значения подставляются только
 * параметрами PreparedStatement (Name — ключ строки).
 */
public final class SpecWeb {

    public static final int MAX_TEXT = 200;

    /** Действия: columns, types, list, row, save, delete, norms. */
    public void handle(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String action = param(req, "action");
        try {
            if ("columns".equals(action)) {
                columns(resp);
            } else if ("types".equals(action)) {
                types(req, resp);
            } else if ("list".equals(action)) {
                list(req, resp);
            } else if ("row".equals(action)) {
                row(req, resp);
            } else if ("norms".equals(action)) {
                norms(req, resp);
            } else if ("save".equals(action)) {
                save(req, resp);
            } else if ("delete".equals(action)) {
                delete(req, resp);
            } else {
                error(resp, HttpServletResponse.SC_BAD_REQUEST, "Неизвестное действие: " + action);
            }
        } catch (IllegalArgumentException ex) {
            error(resp, HttpServletResponse.SC_BAD_REQUEST, String.valueOf(ex.getMessage()));
        } catch (SQLException ex) {
            error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка базы данных: " + ex.getMessage());
        } catch (RuntimeException ex) {
            error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка обработки: " + ex);
        }
    }

    // ------------------------------------------------------------------ чтение

    /** Колонки таблицы specification (для формы редактирования). */
    void columns(HttpServletResponse resp) throws IOException {
        try {
            List<Map<String, Object>> cols = Db.query(
                    "SELECT COLUMN_NAME, DATA_TYPE FROM information_schema.COLUMNS"
                    + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'specification' ORDER BY ORDINAL_POSITION");
            StringBuilder sb = new StringBuilder(512);
            sb.append("{\"ok\":true,\"columns\":[");
            for (int i = 0; i < cols.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append("{\"name\":");
                StatsJson.str(sb, String.valueOf(cols.get(i).get("COLUMN_NAME")));
                sb.append(",\"type\":");
                StatsJson.str(sb, String.valueOf(cols.get(i).get("DATA_TYPE")));
                sb.append('}');
            }
            sb.append("]}");
            writeJson(resp, sb.toString());
        } catch (SQLException ex) {
            error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка базы данных: " + ex.getMessage());
        }
    }

    /** Типы резонаторов с числом спецификаций (первый шаг каскада). */
    void types(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        List<Map<String, Object>> rows = Db.query(
                "SELECT NameR, COUNT(*) AS C FROM specification"
                + " WHERE NameR IS NOT NULL AND NameR <> '' GROUP BY NameR ORDER BY NameR");
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"ok\":true,\"types\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"name\":");
            StatsJson.str(sb, rows.get(i).get("NameR"));
            sb.append(",\"count\":");
            StatsJson.val(sb, rows.get(i).get("C"));
            sb.append('}');
        }
        sb.append("]}");
        writeJson(resp, sb.toString());
    }

    /** Спецификации типа (NameR) с фильтром по имени. */
    void list(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String type = param(req, "type");
        String q = param(req, "q");
        List<Map<String, Object>> rows;
        if (type.length() > 0 && q.length() > 0) {
            rows = Db.query("SELECT * FROM specification WHERE NameR = ? AND Name LIKE ? ORDER BY Name",
                    type, "%" + q + "%");
        } else if (type.length() > 0) {
            rows = Db.query("SELECT * FROM specification WHERE NameR = ? ORDER BY Name", type);
        } else if (q.length() > 0) {
            rows = Db.query("SELECT * FROM specification WHERE Name LIKE ? ORDER BY Name", "%" + q + "%");
        } else {
            rows = Db.query("SELECT * FROM specification ORDER BY NameR, Name LIMIT 500");
        }
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"ok\":true,\"rows\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            rowJson(sb, rows.get(i));
        }
        sb.append("]}");
        writeJson(resp, sb.toString());
    }

    /** Одна строка по имени спецификации. */
    void row(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String name = param(req, "name");
        List<Map<String, Object>> rows = Db.query("SELECT * FROM specification WHERE Name = ? LIMIT 1", name);
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"ok\":true,\"row\":");
        if (rows.isEmpty()) {
            sb.append("null");
        } else {
            rowJson(sb, rows.get(0));
        }
        sb.append('}');
        writeJson(resp, sb.toString());
    }

    /** Нормы спецификации (SpecNorms) — для статистики и сообщений. */
    void norms(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String name = param(req, "name");
        List<Map<String, Object>> rows = Db.query("SELECT * FROM specification WHERE Name = ? LIMIT 1", name);
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ok\":true,\"name\":");
        StatsJson.str(sb, name);
        if (rows.isEmpty()) {
            sb.append(",\"norms\":{},\"nominalKhz\":null}");
        } else {
            SpecNorms n = new SpecNorms(rows.get(0));
            sb.append(",\"nominalKhz\":");
            StatsJson.val(sb, n.nominalKhz == null ? null : n.nominalKhz);
            sb.append(",\"tnastr\":");
            StatsJson.val(sb, Double.valueOf(n.tnastr));
            sb.append(",\"norms\":{");
            int i = 0;
            for (Map.Entry<String, double[]> e : n.norms.entrySet()) {
                if (i++ > 0) {
                    sb.append(',');
                }
                StatsJson.str(sb, e.getKey());
                sb.append('[');
                StatsJson.num(sb, e.getValue()[0]);
                sb.append(',');
                StatsJson.num(sb, e.getValue()[1]);
                sb.append(']');
            }
            sb.append("},\"normsText\":");
            StatsJson.str(sb, n.normsText());
            sb.append('}');
        }
        writeJson(resp, sb.toString());
    }

    // ------------------------------------------------------------------ запись

    /**
     * Сохранение строки: name — текущее имя (для новой строки new=1),
     * остальные значения приходят параметрами col_<ИМЯКОЛОНКИ>.
     * Обновляются только существующие в таблице колонки.
     */
    void save(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String name = param(req, "name");
        boolean isNew = "1".equals(param(req, "new"));
        String newName = param(req, "col_Name");
        if (newName.length() == 0) {
            newName = name;
        }
        if (newName.length() == 0) {
            error(resp, HttpServletResponse.SC_BAD_REQUEST, "Не задано имя спецификации");
            return;
        }
        Connection con = null;
        try {
            con = Db.open();
            if (!Db.tableExists(con, "specification")) {
                error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Нет таблицы specification");
                return;
            }
            List<Map<String, Object>> cols = Db.query(con, "SELECT COLUMN_NAME FROM information_schema.COLUMNS"
                    + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'specification' ORDER BY ORDINAL_POSITION");
            List<String> setCols = new ArrayList<String>();
            List<Object> values = new ArrayList<Object>();
            for (Map<String, Object> c : cols) {
                String col = String.valueOf(c.get("COLUMN_NAME"));
                if ("Name".equalsIgnoreCase(col)) {
                    continue;     // ключ, обрабатывается отдельно
                }
                String v = req.getParameter("col_" + col);
                if (v == null) {
                    continue;     // колонка не пришла — не меняем
                }
                setCols.add("`" + Db.ident(col) + "` = ?");
                values.add(v.trim().length() == 0 ? null : (Object) v.trim());
            }
            if (!isNew) {
                Object exists = Db.scalar(con, "SELECT COUNT(*) FROM specification WHERE Name = ?", name);
                if (exists == null || Long.parseLong(String.valueOf(exists)) == 0) {
                    error(resp, HttpServletResponse.SC_NOT_FOUND, "Спецификация не найдена: " + name);
                    return;
                }
                if (newName.equals(name) && setCols.isEmpty()) {
                    writeJson(resp, "{\"ok\":true,\"name\":" + jsonStr(name) + ",\"updated\":0}");
                    return;
                }
            }
            int updated;
            if (isNew) {
                StringBuilder sql = new StringBuilder(128);
                sql.append("INSERT INTO `specification` (`Name`");
                for (String c : setCols) {
                    sql.append(", ").append(c);
                }
                sql.append(") VALUES (?");
                for (int i = 0; i < values.size(); i++) {
                    sql.append(", ?");
                }
                sql.append(')');
                List<Object> all = new ArrayList<Object>();
                all.add(newName);
                all.addAll(values);
                updated = Db.update(con, sql.toString(), all.toArray());
            } else {
                StringBuilder sql = new StringBuilder(128);
                sql.append("UPDATE `specification` SET `Name` = ?");
                for (String c : setCols) {
                    sql.append(", ").append(c);
                }
                sql.append(" WHERE `Name` = ?");
                List<Object> all = new ArrayList<Object>();
                all.add(newName);
                all.addAll(values);
                all.add(name);
                updated = Db.update(con, sql.toString(), all.toArray());
            }
            writeJson(resp, "{\"ok\":true,\"name\":" + jsonStr(newName) + ",\"updated\":" + updated + "}");
        } finally {
            Db.close(con);
        }
    }

    /** Удаление строки по имени. */
    void delete(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String name = param(req, "name");
        if (name.length() == 0) {
            error(resp, HttpServletResponse.SC_BAD_REQUEST, "Не задано имя спецификации");
            return;
        }
        int deleted = Db.update("DELETE FROM `specification` WHERE `Name` = ?", name);
        if (deleted == 0) {
            error(resp, HttpServletResponse.SC_NOT_FOUND, "Спецификация не найдена: " + name);
            return;
        }
        writeJson(resp, "{\"ok\":true,\"deleted\":" + deleted + ",\"name\":" + jsonStr(name) + "}");
    }

    // ------------------------------------------------------------------ утилиты

    static void rowJson(StringBuilder sb, Map<String, Object> row) {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            StatsJson.str(sb, e.getKey());
            sb.append(':');
            StatsJson.val(sb, e.getValue() == null ? null : String.valueOf(e.getValue()));
        }
        sb.append('}');
    }

    static String param(HttpServletRequest req, String name) {
        try {
            String v = req.getParameter(name);
            String t = v == null ? "" : v.trim();
            return t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t;
        } catch (Throwable ex) {
            return "";
        }
    }

    static String jsonStr(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        StatsJson.str(sb, s);
        return sb.toString();
    }

    static void writeJson(HttpServletResponse resp, String json) throws IOException {
        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store, no-cache");
        resp.setCharacterEncoding("UTF-8");
        PrintWriter w = resp.getWriter();
        w.write(json);
        w.flush();
    }

    static void error(HttpServletResponse resp, int status, String message) throws IOException {
        if (resp.isCommitted()) {
            return;
        }
        resp.setStatus(status);
        StringBuilder sb = new StringBuilder(96);
        sb.append("{\"ok\":false,\"error\":");
        StatsJson.str(sb, message);
        sb.append('}');
        writeJson(resp, sb.toString());
    }
}
