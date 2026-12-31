/*
 * Проект Main (портал НПК-2). Веб-просмотр маркировки (вместо аплета JavaMarker).
 *
 * Данные для страницы marker.jsp: журнал маркировки (таблица marker), скрипт
 * лазерной маркировки (marker.MarkerFile — тот же генератор, что отдаёт
 * сервлет createFile клиенту MeasureJ2), эскиз маркировки (marker.Draw_Figure),
 * логотипы (Marker_Logo) и контрольная таблица (marker_control).
 *
 * Доступ проверяет страница markerData.jsp (сессия "loginuser"). Запросы к БД
 * выполняются через PreparedStatement, соединения закрываются на всех путях.
 * Методы ничего не записывают в БД: просмотр не меняет журнал и контрольную
 * таблицу (в отличие от сервлета createFile, который при новой номенклатуре
 * добавляет запись в marker_control).
 */
package servlets.marker.web;

import Admin.DB.Connect.Connect;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.sql.Blob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.xml.bind.DatatypeConverter;
import marker.Draw_Figure;
import marker.MarkerFile;

/** JSON-данные страницы маркировки. Java 7, без сторонних библиотек. */
public final class MarkerWeb {

    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 1000;
    public static final int MAX_TEXT = 100;

    /** Колонки журнала marker (порядок как в SetMarker.setMarker). */
    static final String JOURNAL_COLUMNS = "N, MSK, Type, Text, Begin, End, Number, Name, Date, SerialF,"
            + " `оператор`, Time, Note, MskKod, NomKod, Machine_Type";

    /** Действия: journal, script, logos, logo, control, controlImage. */
    public void handle(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String action = param(req, "action");
        if (action.length() == 0) {
            action = "journal";
        }
        try {
            if ("journal".equals(action)) {
                journal(req, resp);
            } else if ("script".equals(action)) {
                script(req, resp);
            } else if ("logos".equals(action)) {
                logos(resp);
            } else if ("logo".equals(action)) {
                blob(resp, "SELECT Logo FROM Marker_Logo WHERE ID=?", param(req, "id"));
            } else if ("control".equals(action)) {
                control(resp);
            } else if ("controlImage".equals(action)) {
                blob(resp, "SELECT View FROM marker_control WHERE Nomenklatura=? AND MSK=? ORDER BY AddDate DESC",
                        param(req, "nom"), param(req, "msk"));
            } else {
                error(resp, HttpServletResponse.SC_BAD_REQUEST, "Неизвестное действие: " + action);
            }
        } catch (SQLException ex) {
            error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка базы данных: " + ex.getMessage());
        } catch (RuntimeException ex) {
            error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка обработки: " + ex);
        }
    }

    // ------------------------------------------------------------------ journal

    /** Страница журнала маркировки (свежие записи первыми) + общее число записей. */
    void journal(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String q = limitText(param(req, "q"), MAX_TEXT);
        String from = limitText(param(req, "from"), 10);
        String to = limitText(param(req, "to"), 10);
        int limit = parseInt(param(req, "limit"), DEFAULT_LIMIT, 1, MAX_LIMIT);
        int offset = parseInt(param(req, "offset"), 0, 0, 100000000);
        StringBuilder where = new StringBuilder();
        List<Object> params = new ArrayList<Object>();
        if (q.length() > 0) {
            where.append(" WHERE (MSK LIKE ? OR Name LIKE ? OR Text LIKE ? OR `оператор` LIKE ?)");
            String pattern = "%" + escapeLike(q) + "%";
            for (int i = 0; i < 4; i++) {
                params.add(pattern);
            }
        }
        if (from.length() > 0) {
            addCondition(where, "Date >= ?", from, params);
        }
        if (to.length() > 0) {
            addCondition(where, "Date <= ?", to, params);
        }
        Connection con = null;
        try {
            con = Connect.getConnection("mySql");
            long total = count(con, where, params);
            StringBuilder sql = new StringBuilder("SELECT " + JOURNAL_COLUMNS + " FROM marker")
                    .append(where).append(" ORDER BY N DESC LIMIT ? OFFSET ?");
            PreparedStatement st = con.prepareStatement(sql.toString());
            List<Map<String, String>> rows = new ArrayList<Map<String, String>>();
            try {
                bind(st, params);
                st.setInt(params.size() + 1, limit);
                st.setInt(params.size() + 2, offset);
                ResultSet rs = st.executeQuery();
                try {
                    while (rs.next()) {
                        Map<String, String> row = new LinkedHashMap<String, String>();
                        put(row, rs, "n", "N");
                        put(row, rs, "msk", "MSK");
                        put(row, rs, "type", "Type");
                        put(row, rs, "text", "Text");
                        put(row, rs, "begin", "Begin");
                        put(row, rs, "end", "End");
                        put(row, rs, "number", "Number");
                        put(row, rs, "name", "Name");
                        put(row, rs, "date", "Date");
                        put(row, rs, "serial", "SerialF");
                        put(row, rs, "operator", "оператор");
                        put(row, rs, "time", "Time");
                        put(row, rs, "note", "Note");
                        put(row, rs, "mskKod", "MskKod");
                        put(row, rs, "nomKod", "NomKod");
                        put(row, rs, "machineType", "Machine_Type");
                        rows.add(row);
                    }
                } finally {
                    rs.close();
                }
            } finally {
                st.close();
            }
            StringBuilder sb = new StringBuilder(2048);
            sb.append("{\"ok\":true,\"total\":").append(total).append(",\"rows\":[");
            for (int i = 0; i < rows.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                rowJson(sb, rows.get(i));
            }
            sb.append("],\"columns\":[");
            List<String> cols = journalColumns(con);
            for (int i = 0; i < cols.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                json(sb, cols.get(i));
            }
            sb.append("]}");
            writeJson(resp, sb.toString());
        } finally {
            close(con);
        }
    }

    private static void put(Map<String, String> row, ResultSet rs, String key, String column) throws SQLException {
        String v = rs.getString(column);
        row.put(key, v == null ? "" : v);
    }

    /** Реальные имена колонок marker (для сообщения об ошибке, если схема отличается). */
    private static List<String> journalColumns(Connection con) throws SQLException {
        List<String> cols = new ArrayList<String>();
        PreparedStatement st = null;
        ResultSet rs = null;
        try {
            st = con.prepareStatement("SELECT * FROM marker WHERE 1=0");
            rs = st.executeQuery();
            ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                cols.add(md.getColumnLabel(i));
            }
        } finally {
            if (rs != null) {
                rs.close();
            }
            if (st != null) {
                st.close();
            }
        }
        return cols;
    }

    private static long count(Connection con, StringBuilder where, List<Object> params) throws SQLException {
        PreparedStatement st = con.prepareStatement("SELECT count(*) FROM marker" + where);
        try {
            bind(st, params);
            ResultSet rs = st.executeQuery();
            try {
                rs.next();
                return rs.getLong(1);
            } finally {
                rs.close();
            }
        } finally {
            st.close();
        }
    }

    private static void addCondition(StringBuilder where, String cond, Object value, List<Object> params) {
        where.append(where.length() == 0 ? " WHERE " : " AND ").append(cond);
        params.add(value);
    }

    // ------------------------------------------------------------------ script

    /**
     * Скрипт лазерной маркировки резонатора и эскиз. Параметры: msk, nom, laser (1|2), begin.
     * Генератор тот же, что использует сервлет createFile (ключи HashMap совпадают).
     */
    void script(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String msk = limitText(param(req, "msk"), 100);
        String nom = limitText(param(req, "nom"), 100);
        String laser = param(req, "laser");
        if (!"1".equals(laser) && !"2".equals(laser)) {
            laser = "1";
        }
        String begin = param(req, "begin");
        if (msk.length() == 0 && nom.length() == 0) {
            error(resp, HttpServletResponse.SC_BAD_REQUEST, "Укажите МСК или номенклатуру");
            return;
        }
        Map<String, String> mskMap = new LinkedHashMap<String, String>();
        mskMap.put("MSK", msk);
        mskMap.put("Nomenklatura", nom);
        mskMap.put("Laser", laser);
        mskMap.put("BeginN", begin.length() == 0 ? "1" : begin);
        mskMap.put("ProductID", "1");
        List<String> lines = new ArrayList<String>();
        String failure = null;
        String preview = null;
        try {
            MarkerFile mr = new MarkerFile();
            for (Object line : mr.getResonator(new HashMap<String, String>(mskMap))) {
                lines.add(String.valueOf(line));
            }
            try {
                java.awt.image.BufferedImage img = Draw_Figure.Create(mr.getDrawMap());
                if (img != null) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    ImageIO.write(img, "png", out);
                    preview = "data:image/png;base64," + DatatypeConverter.printBase64Binary(out.toByteArray());
                }
            } catch (Throwable imgEx) {
                // эскиз необязателен: скрипт показывается и без него
            }
        } catch (Throwable ex) {
            failure = String.valueOf(ex);
        }
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"ok\":true,\"lines\":[");
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            json(sb, lines.get(i));
        }
        sb.append("],\"preview\":");
        json(sb, preview);
        sb.append(",\"error\":");
        json(sb, failure);
        sb.append(",\"msk\":");
        json(sb, msk);
        sb.append(",\"nom\":");
        json(sb, nom);
        sb.append('}');
        writeJson(resp, sb.toString());
    }

    // ------------------------------------------------------------------ pictures

    /** Логотипы лазеров: список ID и имён (если колонка Name есть). */
    void logos(HttpServletResponse resp) throws SQLException, IOException {
        Connection con = null;
        try {
            con = Connect.getConnection("mySql");
            PreparedStatement st = con.prepareStatement("SELECT * FROM Marker_Logo ORDER BY 1");
            StringBuilder sb = new StringBuilder(1024);
            sb.append("{\"ok\":true,\"logos\":[");
            boolean first = true;
            try {
                ResultSet rs = st.executeQuery();
                try {
                    ResultSetMetaData md = rs.getMetaData();
                    int nameIdx = -1;
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        if ("Name".equalsIgnoreCase(md.getColumnLabel(i))) {
                            nameIdx = i;
                            break;
                        }
                    }
                    while (rs.next()) {
                        if (!first) {
                            sb.append(',');
                        }
                        first = false;
                        sb.append("{\"id\":");
                        json(sb, rs.getString(1));
                        sb.append(",\"name\":");
                        json(sb, nameIdx > 0 ? rs.getString(nameIdx) : null);
                        sb.append('}');
                    }
                } finally {
                    rs.close();
                }
            } finally {
                st.close();
            }
            sb.append("]}");
            writeJson(resp, sb.toString());
        } finally {
            close(con);
        }
    }

    /** Контрольная таблица (новая номенклатура, эскизы). */
    void control(HttpServletResponse resp) throws SQLException, IOException {
        Connection con = null;
        try {
            con = Connect.getConnection("mySql");
            PreparedStatement st = con.prepareStatement("SELECT Nomenklatura, MSK, Status, AddDate FROM marker_control"
                    + " ORDER BY AddDate DESC LIMIT 200");
            StringBuilder sb = new StringBuilder(2048);
            sb.append("{\"ok\":true,\"rows\":[");
            boolean first = true;
            try {
                ResultSet rs = st.executeQuery();
                try {
                    while (rs.next()) {
                        if (!first) {
                            sb.append(',');
                        }
                        first = false;
                        sb.append("{\"nom\":");
                        json(sb, rs.getString(1));
                        sb.append(",\"msk\":");
                        json(sb, rs.getString(2));
                        sb.append(",\"status\":");
                        json(sb, rs.getString(3));
                        sb.append(",\"date\":");
                        json(sb, rs.getString(4));
                        sb.append('}');
                    }
                } finally {
                    rs.close();
                }
            } finally {
                st.close();
            }
            sb.append("]}");
            writeJson(resp, sb.toString());
        } finally {
            close(con);
        }
    }

    /** Отдаёт BLOB как картинку (формат определяется по сигнатуре). */
    void blob(HttpServletResponse resp, String sql, String... keys) throws SQLException, IOException {
        Connection con = null;
        try {
            con = Connect.getConnection("mySql");
            PreparedStatement st = con.prepareStatement(sql);
            try {
                for (int i = 0; i < keys.length; i++) {
                    st.setString(i + 1, keys[i]);
                }
                ResultSet rs = st.executeQuery();
                try {
                    if (!rs.next()) {
                        error(resp, HttpServletResponse.SC_NOT_FOUND, "Картинка не найдена");
                        return;
                    }
                    Blob blob = rs.getBlob(1);
                    if (blob == null) {
                        error(resp, HttpServletResponse.SC_NOT_FOUND, "Картинка отсутствует");
                        return;
                    }
                    byte[] data = blob.getBytes(1L, (int) Math.min(Integer.MAX_VALUE, Math.max(1L, blob.length())));
                    resp.setContentType(detectImageType(data));
                    resp.setHeader("Cache-Control", "private, max-age=3600");
                    resp.setContentLength(data.length);
                    resp.getOutputStream().write(data);
                } finally {
                    rs.close();
                }
            } finally {
                st.close();
            }
        } finally {
            close(con);
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Тип по сигнатуре: PNG, JPEG, GIF, BMP; иначе octet-stream. */
    public static String detectImageType(byte[] d) {
        if (d == null) {
            return "application/octet-stream";
        }
        if (d.length >= 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') {
            return "image/png";
        }
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8) {
            return "image/jpeg";
        }
        if (d.length >= 4 && d[0] == 'G' && d[1] == 'I' && d[2] == 'F') {
            return "image/gif";
        }
        if (d.length >= 2 && d[0] == 'B' && d[1] == 'M') {
            return "image/bmp";
        }
        return "application/octet-stream";
    }

    /** Экранирование спецсимволов LIKE. */
    public static String escapeLike(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' || c == '_' || c == '\\') {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** Параметр запроса: trim, без null; ошибки параметров не прерывают ответ. */
    public static String param(HttpServletRequest req, String name) {
        if (req == null) {
            return "";
        }
        try {
            String v = req.getParameter(name);
            return v == null ? "" : v.trim();
        } catch (Throwable ex) {
            return "";
        }
    }

    /** Целое из строки с границами; при ошибке разбора — значение по умолчанию. */
    public static int parseInt(String s, int def, int min, int max) {
        try {
            long v = Long.parseLong(s.trim());
            if (v < min) {
                return min;
            }
            if (v > max) {
                return max;
            }
            return (int) v;
        } catch (RuntimeException ex) {
            return def;
        }
    }

    /** Строка как JSON-значение (null -> null). */
    public static void json(StringBuilder sb, String s) {
        if (s == null) {
            sb.append("null");
            return;
        }
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                case '<':
                    sb.append("\\u003c");
                    break;
                case '>':
                    sb.append("\\u003e");
                    break;
                case '&':
                    sb.append("\\u0026");
                    break;
                default:
                    if (c < 0x20 || c == 0x7f || c == '\u2028' || c == '\u2029') {
                        sb.append(String.format("\\u%04x", Integer.valueOf(c)));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    private static void rowJson(StringBuilder sb, Map<String, String> row) {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, String> e : row.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            json(sb, e.getKey());
            sb.append(':');
            json(sb, e.getValue());
        }
        sb.append('}');
    }

    /** Обрезка текстового параметра и удаление управляющих символов. */
    public static String limitText(String s, int max) {
        if (s == null || s.length() == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(s.length(), max));
        int n = Math.min(s.length(), max);
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c >= 0x20 && c != 0x7f) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static void bind(PreparedStatement st, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            st.setObject(i + 1, params.get(i));
        }
    }

    private static void close(Connection con) {
        if (con != null) {
            try {
                con.close();
            } catch (SQLException ignored) {
                // соединение закрывается при завершении операции
            }
        }
    }

    private static void writeJson(HttpServletResponse resp, String json) throws IOException {
        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store, no-cache");
        resp.setCharacterEncoding("UTF-8");
        PrintWriter w = resp.getWriter();
        w.write(json);
        w.flush();
    }

    private static void error(HttpServletResponse resp, int status, String message) throws IOException {
        if (resp.isCommitted()) {
            return;
        }
        resp.setStatus(status);
        StringBuilder sb = new StringBuilder(96);
        sb.append("{\"ok\":false,\"error\":");
        json(sb, message);
        sb.append('}');
        writeJson(resp, sb.toString());
    }
}
