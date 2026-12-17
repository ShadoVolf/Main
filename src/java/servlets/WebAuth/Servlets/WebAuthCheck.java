/*
 * WebAuthCheck — проверка логина/пароля для web-интерфейса JavaSync
 * (ветка web3-auth) ЧЕРЕЗ СЕРВЕР.
 *
 * Клиент (web-модуль внутри javasync2) больше не соединяется с MySQL
 * напрямую: он присылает сюда логин и пароль по HTTP (POST, форма
 * application/x-www-form-urlencoded, UTF-8), а вся работа с БД — таблицы
 * «пользователи», users_roles_id, users_roles_data — выполняется здесь,
 * тем же соединением, что и остальные сервлеты (Admin.DB.Connect.Connect).
 *
 * Ответ — обычный текст «ключ=значение&…», значения в URL-encoding UTF-8
 * (клиент разбирает его тем же parseForm, что и форму входа):
 *   result=ok    &admin=1|0 &role=… &user=… &id=…  &matched=exact|space &stored=…
 *   result=deny  &reason=…                                (неверный логин/пароль/роль)
 *   result=error &reason=…                                (БД/сервер недоступны — клиент
 *                                                          откатится на прямую MySQL/локальных)
 *
 * Логика проверки 1:1 повторяет клиентскую WebAuth (ветка web3-auth-final):
 *   * логин нормализуется (неразрывные пробелы -> обычные, схлопывание);
 *   * сначала точное совпадение Name, затем — без пробелов и регистра
 *     («Прокофьев Д.В.», «Прокофьев  Д. В.», «ПРОКОФЬЕВ д.в.» — одна учётка);
 *   * пароль: открытым текстом либо hex MD5/SHA-1/SHA-256 (сравнение в UTF-8);
 *   * admin — роль «Администратор» (users_roles_id), оператор — право
 *     «JavaSync_Web» со Status=1 (users_roles_data), у роли без права и без
 *     статуса администратора — отказ с явной причиной.
 *
 * Пароли не логируются. Лимит перебора — на клиенте (8 попыток/мин/IP).
 */
package servlets.WebAuth.Servlets;

import Admin.DB.Connect.Connect;
import java.io.IOException;
import java.io.PrintWriter;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 *
 * @author dima
 */
public class WebAuthCheck extends HttpServlet {

    /** Роль администратора (как в клиентской WebAuth.DEFAULT_ADMIN_ROLE). */
    private static final String ADMIN_ROLE = "Администратор";
    /** Право, разрешающее оператору вход в web-интерфейс. */
    private static final String WEB_FEATURE = "JavaSync_Web";
    /** Максимальное число строк пользователей, читаемых за раз. */
    private static final int MAX_USERS_ROWS = 5000;

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        processRequest(request, response);
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        processRequest(request, response);
    }

    private void processRequest(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        // форма приходит в UTF-8: без этого Tomcat раскодирует POST-параметры
        // в ISO-8859-1 и кириллический логин «Прокофьев Д.В.» превращается в мусор
        try {
            request.setCharacterEncoding("UTF-8");
        } catch (Exception ignore) {
        }
        String user = trimToEmpty(request.getParameter("user"));
        String password = request.getParameter("password");
        String serial = trimToEmpty(request.getParameter("serial"));

        LinkedHashMap result = check(user, password, serial);

        response.setContentType("text/plain;charset=UTF-8");
        StringBuffer body = new StringBuffer();
        java.util.Iterator it = result.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry e = (java.util.Map.Entry) it.next();
            if (body.length() > 0) {
                body.append('&');
            }
            body.append((String) e.getKey()).append('=')
                    .append(java.net.URLEncoder.encode(String.valueOf(e.getValue()), "UTF-8"));
        }
        PrintWriter out = response.getWriter();
        out.print(body.toString());
        out.flush();
        out.close();
    }

    /** Обёртка: получает соединение сервера (Connect) и вызывает чистую checkOn. */
    private LinkedHashMap check(String rawUser, String password, String serial) {
        Connection base = null;
        try {
            base = Connect.getConnection("mySql");
            return checkOn(base, rawUser, password, serial);
        } catch (Exception ex) {
            // БД/сервер недоступны — клиент честно откатится на прямой MySQL/локальных
            System.out.println("[WebAuthCheck] ошибка: " + ex);
            LinkedHashMap result = new LinkedHashMap();
            result.put("result", "error");
            result.put("reason", "Ошибка проверки на сервере: " + ex.getMessage());
            return result;
        } finally {
            if (base != null) {
                try { base.close(); } catch (SQLException ignore) { }
            }
        }
    }

    /**
     * Вся проверка: БД -> совпадение -> пароль -> роль. Не бросает исключений,
     * не зависит от контейнера — тестируется напрямую с любым JDBC-соединением
     * (в тестах — H2 с теми же таблицами).
     */
    static LinkedHashMap checkOn(Connection base, String rawUser, String password, String serial) {
        LinkedHashMap result = new LinkedHashMap();
        String normUser = normalizeLogin(rawUser);
        System.out.println("[WebAuthCheck] запрос входа"
                + (serial != null && serial.length() > 0 ? " (установка № " + serial + ")" : "")
                + ": логин=" + (normUser.length() == 0 ? "(пусто)" : normUser)
                + ", пароль: " + (password == null || password.length() == 0 ? "не передан" : "передан"));

        if (normUser.length() == 0 || password == null || password.length() == 0) {
            result.put("result", "deny");
            result.put("reason", "Логин или пароль не переданы");
            return result;
        }

        PreparedStatement st = null;
        ResultSet rs = null;
        try {
            // --- 1. ищем пользователя: точное совпадение, затем без пробелов и регистра ---
            java.util.ArrayList rows = new java.util.ArrayList();
            st = base.prepareStatement("SELECT `ID`, `Name`, `Password`, `Role` FROM `пользователи` LIMIT " + MAX_USERS_ROWS);
            rs = st.executeQuery();
            int total = 0;
            while (rs.next() && total < MAX_USERS_ROWS) {
                LinkedHashMap row = new LinkedHashMap();
                row.put("ID", rs.getString(1));
                row.put("Name", rs.getString(2));
                row.put("Password", rs.getString(3));
                row.put("Role", rs.getString(4));
                rows.add(row);
                total++;
            }
            rs.close();
            rs = null;
            st.close();
            st = null;

            LinkedHashMap found = null;
            String matched = null;
            for (int i = 0; i < rows.size(); i++) {
                LinkedHashMap row = (LinkedHashMap) rows.get(i);
                String name = String.valueOf(row.get("Name"));
                if (name != null && normalizeLogin(name).equals(normUser)) {
                    found = row;
                    matched = "exact";
                    break;
                }
            }
            if (found == null) {
                String key = loginKey(normUser);
                for (int i = 0; i < rows.size(); i++) {
                    LinkedHashMap row = (LinkedHashMap) rows.get(i);
                    String name = String.valueOf(row.get("Name"));
                    if (name != null && loginKey(name).equals(key)) {
                        found = row;
                        matched = "space";
                        break;
                    }
                }
            }
            if (found == null) {
                System.out.println("[WebAuthCheck] пользователь не найден: всего строк " + total);
                result.put("result", "deny");
                result.put("reason", "Неверный логин или пароль");
                return result;
            }

            // --- 2. пароль: открытым текстом либо hex MD5/SHA-1/SHA-256 ---
            String stored = String.valueOf(found.get("Password"));
            if (!verifyPassword(stored, password)) {
                System.out.println("[WebAuthCheck] пароль не подошёл (хранится: " + storedType(stored) + ")");
                result.put("result", "deny");
                result.put("reason", "Неверный логин или пароль");
                return result;
            }

            // --- 3. роль: имя из users_roles_id, право JavaSync_Web из users_roles_data ---
            String roleId = found.get("Role") == null ? "" : String.valueOf(found.get("Role")).trim();
            String roleName = "";
            boolean admin = false;
            boolean hasWebRight = false;
            if (roleId.length() > 0) {
                roleName = roleTableName(base, roleId);
                admin = ADMIN_ROLE.equalsIgnoreCase(roleName);
                if (!admin) {
                    hasWebRight = roleHasWebRight(base, roleId);
                }
            }
            if (!admin && !hasWebRight) {
                System.out.println("[WebAuthCheck] роль не даёт входа: Role_ID=" + roleId
                        + (roleName.length() > 0 ? " («" + roleName + "»)" : " (роль не найдена)"));
                result.put("result", "deny");
                result.put("reason", "Учётной записи не разрешён вход в web-интерфейс"
                        + " (нет роли «" + ADMIN_ROLE + "» и права " + WEB_FEATURE + ")");
                return result;
            }

            System.out.println("[WebAuthCheck] вход разрешён: ID=" + found.get("ID")
                    + ", роль «" + roleName + "», admin=" + (admin ? "1" : "0")
                    + ", совпадение=" + (matched == null ? "" : matched));
            result.put("result", "ok");
            result.put("admin", admin ? "1" : "0");
            result.put("role", roleName);
            result.put("user", String.valueOf(found.get("Name")));
            result.put("id", String.valueOf(found.get("ID")));
            result.put("matched", matched);
            result.put("stored", storedType(stored));
            return result;

        } catch (Exception ex) {
            // БД/сервер недоступны — клиент честно откатится на прямой MySQL/локальных
            System.out.println("[WebAuthCheck] ошибка: " + ex);
            result.put("result", "error");
            result.put("reason", "Ошибка проверки на сервере: " + ex.getMessage());
            return result;
        } finally {
            if (rs != null) {
                try { rs.close(); } catch (SQLException ignore) { }
            }
            if (st != null) {
                try { st.close(); } catch (SQLException ignore) { }
            }
        }
    }

    /** Имя роли по ID (users_roles_id). */
    private static String roleTableName(Connection base, String roleId) throws SQLException {
        PreparedStatement st = null;
        ResultSet rs = null;
        try {
            st = base.prepareStatement("SELECT `Name` FROM `users_roles_id` WHERE `ID` = ? LIMIT 1");
            st.setString(1, roleId);
            rs = st.executeQuery();
            if (rs.next()) {
                return rs.getString(1) == null ? "" : rs.getString(1);
            }
            return "";
        } finally {
            if (rs != null) {
                try { rs.close(); } catch (SQLException ignore) { }
            }
            if (st != null) {
                try { st.close(); } catch (SQLException ignore) { }
            }
        }
    }

    /** Есть ли у роли включённое право JavaSync_Web (users_roles_data.Status = 1). */
    private static boolean roleHasWebRight(Connection base, String roleId) throws SQLException {
        PreparedStatement st = null;
        ResultSet rs = null;
        try {
            st = base.prepareStatement("SELECT `Status` FROM `users_roles_data`"
                    + " WHERE `Role_ID` = ? AND `Name` = ? LIMIT 1");
            st.setString(1, roleId);
            st.setString(2, WEB_FEATURE);
            rs = st.executeQuery();
            if (rs.next()) {
                String status = rs.getString(1) == null ? "" : rs.getString(1).trim();
                return "1".equals(status);
            }
            return false;
        } finally {
            if (rs != null) {
                try { rs.close(); } catch (SQLException ignore) { }
            }
            if (st != null) {
                try { st.close(); } catch (SQLException ignore) { }
            }
        }
    }

    // --------------------------------------------------- как в клиентской WebAuth

    /** Неразрывные пробелы -> обычные, схлопывание последовательных пробелов, обрезка. */
    static String normalizeLogin(String s) {
        if (s == null) {
            return "";
        }
        StringBuffer b = new StringBuffer();
        boolean prevSpace = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isSpaceLike(c)) {
                prevSpace = true;
            } else {
                if (prevSpace && b.length() > 0) {
                    b.append(' ');
                }
                b.append(c);
                prevSpace = false;
            }
        }
        return b.toString();
    }

    /** Ключ сравнения без пробелов и регистра: «Прокофьев Д.В.» == «ПРОКОФЬЕВ д.в.». */
    static String loginKey(String s) {
        if (s == null) {
            return "";
        }
        StringBuffer b = new StringBuffer();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!isSpaceLike(c)) {
                b.append(Character.toLowerCase(c));
            }
        }
        return b.toString();
    }

    private static boolean isSpaceLike(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n'
                || c == '\u00A0' || c == '\u202F' || c == '\u3000';
    }

    /** Пароль: открытым текстом либо hex MD5/SHA-1/SHA-256 (сравнение в UTF-8). */
    static boolean verifyPassword(String stored, String given) {
        if (stored == null || given == null) {
            return false;
        }
        String s = stored.trim();
        if (s.length() == 0) {
            return false;
        }
        if (s.equals(given)) {
            return true;
        }
        String h = s.toLowerCase();
        if ((h.length() == 32 || h.length() == 40 || h.length() == 64) && isHex(h)) {
            String algo = h.length() == 32 ? "MD5" : (h.length() == 40 ? "SHA-1" : "SHA-256");
            String digest = hexDigest(algo, given);
            return digest != null && digest.equalsIgnoreCase(h);
        }
        return false;
    }

    /** Тип хранимого пароля — для лога (значение не печатается). */
    static String storedType(String stored) {
        if (stored == null) {
            return "NULL";
        }
        String s = stored.trim();
        if (s.length() == 0) {
            return "пусто";
        }
        String h = s.toLowerCase();
        if (h.length() == 32 && isHex(h)) {
            return "hex MD5";
        }
        if (h.length() == 40 && isHex(h)) {
            return "hex SHA-1";
        }
        if (h.length() == 64 && isHex(h)) {
            return "hex SHA-256";
        }
        return "открытым текстом (" + s.length() + " символов)";
    }

    private static String hexDigest(String algo, String value) {
        try {
            MessageDigest md = MessageDigest.getInstance(algo);
            byte[] d = md.digest(value.getBytes("UTF-8"));
            StringBuffer b = new StringBuffer();
            for (int i = 0; i < d.length; i++) {
                String h = Integer.toHexString(d[i] & 0xff);
                if (h.length() == 1) {
                    b.append('0');
                }
                b.append(h);
            }
            return b.toString();
        } catch (Exception ex) {
            return null;
        }
    }

    private static boolean isHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    @Override
    public String getServletInfo() {
        return "WebAuthCheck: авторизация web-интерфейса JavaSync через сервер";
    }
}
