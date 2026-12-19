/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.programs;

import java.net.InetAddress;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;
import servlets.Options.NPK2ServerConstants;

/**
 * Проверка программного дополнения данных регистрации в Program_Options_ID:
 * при получении текущим клиентом своего ID (getProgramID) сервер для записи
 * с этим ID проставляет пустую Date_Registration (текущей датой) и пустую
 * WEB ('JavaHTTP'). Существующие значения не перезаписываются.
 * (programs.getProgramID -> fillRegistrationDefaults)
 *
 * Тест интеграционный: требует локальную MySQL/MariaDB (по умолчанию
 * 127.0.0.1:3306, база coordinator, пользователь и пароль из
 * NPK2ServerConstants). Подготовка базы:
 *   mariadb -u root < scripts/main_test_db_seed.sql (см. репозиторий
 *   JavaSync_New/scripts) либо аналогичный DDL вручную.
 *
 * @author dima
 */
public class ProgramsFillDefaultsNGTest {

    private static Connection con;

    public ProgramsFillDefaultsNGTest() {
    }

    @BeforeClass
    public static void setUpClass() throws Exception {
        //Тест работает через серверный слой БД (jdbc:mysql://...),
        //направленный на локальную тестовую базу. Логи ошибок (запись в БД
        //и почту) в тесте отключаем, чтобы путь "незарегистрированная
        //программа" не отправлял почту.
        NPK2ServerConstants.MYSQL_Main_Server.put("IP", "127.0.0.1");
        NPK2ServerConstants.MYSQL_Main_Server.put("Port", "3306");
        NPK2ServerConstants.MYSQL_Main_Server.put("DB", "coordinator");
        NPK2ServerConstants.LOG_ERRORS_DB = false;
        NPK2ServerConstants.LOG_ERRORS_MAIL = false;

        Class.forName("com.mysql.jdbc.Driver");
        con = DriverManager.getConnection(
                "jdbc:mysql://127.0.0.1:3306/coordinator?characterEncoding=cp1251",
                NPK2ServerConstants.MYSQL_Main_Server.get("Login"),
                NPK2ServerConstants.MYSQL_Main_Server.get("Password"));
        Statement st = con.createStatement();
        //Таблицы создаются при необходимости (форма как в производственной
        //базе); существующая база не затрагивается (IF NOT EXISTS).
        st.executeUpdate("CREATE TABLE IF NOT EXISTS Program_Options_ID ("
                + "ID INTEGER(11) NOT NULL AUTO_INCREMENT, "
                + "Type INTEGER(11) DEFAULT NULL, "
                + "IP CHAR(100) DEFAULT NULL, "
                + "Serial CHAR(20) DEFAULT NULL, "
                + "Machine_Type INTEGER(11) DEFAULT NULL, "
                + "Date_Registration VARCHAR(19) DEFAULT NULL, "
                + "WEB VARCHAR(30) DEFAULT NULL, "
                + "PRIMARY KEY (ID)) ENGINE=MyISAM");
        st.executeUpdate("CREATE TABLE IF NOT EXISTS programs_type ("
                + "ID INTEGER(11) NOT NULL AUTO_INCREMENT, "
                + "Name VARCHAR(100) DEFAULT NULL, PRIMARY KEY (ID)) ENGINE=MyISAM");
        st.executeUpdate("CREATE TABLE IF NOT EXISTS Program_Status ("
                + "Program_ID INTEGER(11) DEFAULT NULL, Status VARCHAR(20) DEFAULT NULL, "
                + "Date VARCHAR(19) DEFAULT NULL, IP CHAR(100) DEFAULT NULL, "
                + "Type INTEGER(11) DEFAULT NULL) ENGINE=MyISAM");
        st.executeUpdate("CREATE TABLE IF NOT EXISTS ServerList ("
                + "ID INTEGER(11) NOT NULL AUTO_INCREMENT, Name VARCHAR(100) DEFAULT NULL, "
                + "Type VARCHAR(30) DEFAULT NULL, PRIMARY KEY (ID)) ENGINE=MyISAM");
        st.executeUpdate("DELETE FROM ServerList WHERE Type='Aplication'");
        st.executeUpdate("INSERT INTO ServerList (ID, Name, Type) VALUES (1, '"
                + InetAddress.getLocalHost().getHostName() + "', 'Aplication')");
        st.executeUpdate("DELETE FROM programs_type");
        st.executeUpdate("INSERT INTO programs_type (ID, Name) VALUES (1, 'TestSync')");
        st.executeUpdate("TRUNCATE Program_Options_ID");
        st.executeUpdate("TRUNCATE Program_Status");
        //старая запись: Date_Registration и WEB пусты
        st.executeUpdate("INSERT INTO Program_Options_ID (ID, Type, IP, Serial, Machine_Type) "
                + "VALUES (900, 1, '192.0.2.50', '76648', NULL)");
        //запись с датой, но без WEB
        st.executeUpdate("INSERT INTO Program_Options_ID (ID, Type, IP, Serial, Date_Registration) "
                + "VALUES (901, 1, '192.0.2.51', '76649', '2020-01-01 00:00:00')");
        //запись с WEB, но без даты
        st.executeUpdate("INSERT INTO Program_Options_ID (ID, Type, IP, Serial, WEB) "
                + "VALUES (902, 1, '192.0.2.52', '76650', 'MESApp')");
        st.close();
    }

    private String get(String ID, String column) throws Exception {
        Statement st = con.createStatement();
        ResultSet rs = st.executeQuery("SELECT `" + column + "` FROM Program_Options_ID WHERE ID=" + ID);
        String value = null;
        if (rs.next()) {
            value = rs.getString(1);
        }
        rs.close();
        st.close();
        return value;
    }

    private HashMap data(String IP) {
        HashMap d = new HashMap();
        d.put("IP", IP);
        d.put("Type", "TestSync");
        return d;
    }

    /**
     * Старая запись без даты и WEB: при получении ID обе заполняются
     * (дата - сегодняшняя, WEB - 'JavaHTTP').
     */
    @Test
    public void testBackfillOldRow() throws Exception {
        HashMap d = data("192.0.2.50");
        d.put("Serial", "76648");
        String ID = new programs().getProgramID(d);
        assertEquals("900", ID);
        String date = get("900", "Date_Registration");
        assertNotNull(date);
        assertTrue("дата регистрации - сегодняшняя: " + date,
                date.startsWith(new SimpleDateFormat("yyyy-MM-dd").format(new Date())));
        assertEquals("JavaHTTP", get("900", "WEB"));
    }

    /**
     * Существующая дата не перезаписывается, пустая WEB заполняется.
     */
    @Test
    public void testKeepExistingDate() throws Exception {
        HashMap d = data("192.0.2.51");
        d.put("Serial", "76649");
        String ID = new programs().getProgramID(d);
        assertEquals("901", ID);
        assertEquals("2020-01-01 00:00:00", get("901", "Date_Registration"));
        assertEquals("JavaHTTP", get("901", "WEB"));
    }

    /**
     * Существующий WEB не перезаписывается, пустая дата заполняется.
     */
    @Test
    public void testKeepExistingWeb() throws Exception {
        HashMap d = data("192.0.2.52");
        d.put("Serial", "76650");
        String ID = new programs().getProgramID(d);
        assertEquals("902", ID);
        String date = get("902", "Date_Registration");
        assertNotNull(date);
        assertTrue(date.startsWith(new SimpleDateFormat("yyyy-MM-dd").format(new Date())));
        assertEquals("MESApp", get("902", "WEB"));
    }

    /**
     * Незарегистрированная программа: ID нет, исключений нет,
     * новой записи для её IP не появилось.
     */
    @Test
    public void testUnregisteredProgram() throws Exception {
        String ID = new programs().getProgramID(data("192.0.2.99"));
        assertNull(ID);
        assertNull(getByIp("192.0.2.99"));
    }

    /**
     * Новая регистрация (regUserProgram): запись создаётся сразу
     * с датой регистрации, WEB='JavaHTTP' проставляется при получении
     * ID этой же записью.
     */
    @Test
    public void testRegUserProgramDefaults() throws Exception {
        String ID = new programs().regUserProgram(data("192.0.2.60"));
        assertNotNull(ID);
        assertTrue(ID.length() > 0);
        String date = get(ID, "Date_Registration");
        assertNotNull(date);
        assertTrue(date.startsWith(new SimpleDateFormat("yyyy-MM-dd").format(new Date())));
        assertEquals("JavaHTTP", get(ID, "WEB"));
    }

    /**
     * Повторный вызов getProgramID по уже дополненной записи не меняет
     * значения (UPDATE не требуется).
     */
    @Test
    public void testIdempotentBackfill() throws Exception {
        HashMap d = data("192.0.2.50");
        d.put("Serial", "76648");
        assertEquals("900", new programs().getProgramID(d));
        assertEquals("900", new programs().getProgramID(d));
        assertEquals("JavaHTTP", get("900", "WEB"));
    }

    private int countRows() throws Exception {
        Statement st = con.createStatement();
        ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM Program_Options_ID");
        int n = 0;
        if (rs.next()) {
            n = rs.getInt(1);
        }
        rs.close();
        st.close();
        return n;
    }

    private String getByIp(String IP) throws Exception {
        Statement st = con.createStatement();
        ResultSet rs = st.executeQuery("SELECT ID FROM Program_Options_ID WHERE IP='" + IP + "'");
        String value = null;
        if (rs.next()) {
            value = rs.getString(1);
        }
        rs.close();
        st.close();
        return value;
    }
}
