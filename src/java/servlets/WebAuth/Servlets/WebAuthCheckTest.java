package servlets.WebAuth.Servlets;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.LinkedHashMap;

/**
 * Тест логики WebAuthCheck без Tomcat и MySQL: та же схема таблиц
 * («пользователи», users_roles_id, users_roles_data) на H2 в памяти.
 * Запуск: java -cp "…:h2.jar:servlet-api.jar" servlets.WebAuth.Servlets.WebAuthCheckTest
 */
public class WebAuthCheckTest {

    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        Class.forName("org.h2.Driver");
        Connection base = DriverManager.getConnection(
                "jdbc:h2:mem:webauth;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");

        Statement st = base.createStatement();
        st.execute("CREATE TABLE `пользователи` (`ID` INT PRIMARY KEY, `Name` VARCHAR(255),"
                + " `Password` VARCHAR(255), `Role` INT)");
        st.execute("CREATE TABLE `users_roles_id` (`ID` INT PRIMARY KEY, `Name` VARCHAR(255))");
        st.execute("CREATE TABLE `users_roles_data` (`Role_ID` INT, `Name` VARCHAR(255), `Status` INT)");
        st.close();

        // пользователи: plaintext, SHA-256, MD5, пустой пароль, роль без права
        insertUser(base, 1, "Администратор Системы", "admin123", 1);
        insertUser(base, 2, "Прокофьев Д.В.", sha256("parolKV"), 2);
        insertUser(base, 3, "БезПрава П.П.", md5("x"), 3);
        insertUser(base, 4, "Пустой Пароль", "", 2);
        insertRole(base, 1, "Администратор");
        insertRole(base, 2, "Оператор");
        insertRole(base, 3, "Наблюдатель");
        insertRight(base, 2, "JavaSync_Web", 1);
        insertRight(base, 3, "JavaSync_Web", 0);

        // --- ок: точное совпадение, plaintext, admin ---
        LinkedHashMap r = WebAuthCheck.checkOn(base, "Администратор Системы", "admin123", "76648");
        check("ok".equals(r.get("result")) && "1".equals(r.get("admin")), "admin plaintext ok");

        // --- ок: «Прокофьев Д.В.», SHA-256, оператор ---
        r = WebAuthCheck.checkOn(base, "Прокофьев Д.В.", "parolKV", null);
        check("ok".equals(r.get("result")) && "0".equals(r.get("admin"))
                && "Оператор".equals(r.get("role")), "cyrillic operator sha256 ok");

        // --- ок: лишние пробелы и регистр — та же учётка ---
        r = WebAuthCheck.checkOn(base, "Прокофьев  Д. В.", "parolKV", null);
        check("ok".equals(r.get("result")) && "space".equals(r.get("matched")),
                "space-insensitive match");
        r = WebAuthCheck.checkOn(base, "ПРОКОФЬЕВ д.в.", "parolKV", null);
        check("ok".equals(r.get("result")), "case-insensitive match");

        // --- отказы ---
        r = WebAuthCheck.checkOn(base, "Прокофьев Д.В.", "wrong", null);
        check("deny".equals(r.get("result")), "wrong password denied");
        r = WebAuthCheck.checkOn(base, "Нет Такого", "x", null);
        check("deny".equals(r.get("result")), "unknown user denied");
        r = WebAuthCheck.checkOn(base, "БезПрава П.П.", "x", null);
        check("deny".equals(r.get("result")) && String.valueOf(r.get("reason")).indexOf("не разрешён") > 0,
                "role without right denied with reason");
        r = WebAuthCheck.checkOn(base, "Пустой Пароль", "anything", null);
        check("deny".equals(r.get("result")), "empty stored password denied");
        r = WebAuthCheck.checkOn(base, "Прокофьев Д.В.", "", null);
        check("deny".equals(r.get("result")), "empty given password denied");
        r = WebAuthCheck.checkOn(base, "   ", "x", null);
        check("deny".equals(r.get("result")), "spaces-only login denied");

        // --- нормализация как в клиентской WebAuth ---
        check("Прокофьев Д.В.".equals(WebAuthCheck.normalizeLogin("  Прокофьев\u00A0 Д.В.  ")),
                "normalizeLogin NBSP collapse");
        check(WebAuthCheck.loginKey("Прокофьев Д.В.").equals(WebAuthCheck.loginKey("Прокофьев  Д. В.")),
                "loginKey ignores spaces");
        check(WebAuthCheck.verifyPassword(sha256("parolKV"), "parolKV"), "verify sha256");
        check(WebAuthCheck.verifyPassword(md5("x"), "x"), "verify md5");
        check(WebAuthCheck.verifyPassword("admin123", "admin123"), "verify plaintext");
        check(!WebAuthCheck.verifyPassword("", "x"), "verify empty stored");

        base.close();
        System.out.println(failed == 0 ? "WEBAUTH-CHECK TESTS PASSED"
                : ("WEBAUTH-CHECK TESTS FAILED: " + failed));
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void check(boolean cond, String name) {
        System.out.println((cond ? "[OK] " : "[FAIL] ") + name);
        if (!cond) {
            failed++;
        }
    }

    private static void insertUser(Connection base, int id, String name, String pass, int role)
            throws Exception {
        PreparedStatement ps = base.prepareStatement(
                "INSERT INTO `пользователи` (`ID`,`Name`,`Password`,`Role`) VALUES (?,?,?,?)");
        ps.setInt(1, id);
        ps.setString(2, name);
        ps.setString(3, pass);
        ps.setInt(4, role);
        ps.executeUpdate();
        ps.close();
    }

    private static void insertRole(Connection base, int id, String name) throws Exception {
        PreparedStatement ps = base.prepareStatement(
                "INSERT INTO `users_roles_id` (`ID`,`Name`) VALUES (?,?)");
        ps.setInt(1, id);
        ps.setString(2, name);
        ps.executeUpdate();
        ps.close();
    }

    private static void insertRight(Connection base, int roleId, String name, int status)
            throws Exception {
        PreparedStatement ps = base.prepareStatement(
                "INSERT INTO `users_roles_data` (`Role_ID`,`Name`,`Status`) VALUES (?,?,?)");
        ps.setInt(1, roleId);
        ps.setString(2, name);
        ps.setInt(3, status);
        ps.executeUpdate();
        ps.close();
    }

    private static String md5(String v) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
        return hex(md.digest(v.getBytes("UTF-8")));
    }

    private static String sha256(String v) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        return hex(md.digest(v.getBytes("UTF-8")));
    }

    private static String hex(byte[] d) {
        StringBuffer b = new StringBuffer();
        for (int i = 0; i < d.length; i++) {
            String h = Integer.toHexString(d[i] & 0xff);
            if (h.length() == 1) {
                b.append('0');
            }
            b.append(h);
        }
        return b.toString();
    }
}
