/*
 * To change this license header, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB;

import java.util.HashMap;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Юнит-тесты resolveTableLocation (BDService, docs/db_sync_changes.md
 * раздел 32) - только ветки, не требующие соединения с БД: обработка
 * пустых аргументов и построение диагностики. Поиск по серверу проверяется
 * на инсталляции (нужен MySQL).
 *
 * @author dima
 */
public class BDServiceResolveTest {

    public BDServiceResolveTest() {
    }

    @BeforeClass
    public static void setUpClass() {
    }

    @AfterClass
    public static void tearDownClass() {
    }

    @Before
    public void setUp() {
    }

    @After
    public void tearDown() {
    }

    /** Пустое имя таблицы - null без обращений к БД */
    @Test
    public void testResolveNullName() {
        assertNull(BDService.resolveTableLocation(null, new HashMap(), new StringBuilder()));
        assertNull(BDService.resolveTableLocation("  ", null, null));
    }

    /** Диагностика заполняется даже при недоступном сервере БД (не бросает исключений) */
    @Test
    public void testResolveDiagOnUnreachableServer() {
        HashMap server = new HashMap();
        server.put("IP", "127.0.0.1");
        server.put("Port", "1");      // порт закрыт - соединение не установится
        server.put("Role", "Control");
        server.put("Login", "user");
        server.put("Password", "pass");
        StringBuilder diag = new StringBuilder();
        long t0 = System.currentTimeMillis();
        Object loc = BDService.resolveTableLocation("slave_servers_list", server, diag);
        long dt = System.currentTimeMillis() - t0;
        // таблица не найдена (сервер недоступен), но метод вернулся управляемо
        assertNull(loc);
        // в диагностике виден сервер и что искали (SHOW TABLES / information_schema)
        String d = diag.toString();
        assertTrue("диагностика должна упоминать SHOW TABLES", d.contains("SHOW TABLES"));
        assertTrue("диагностика должна упоминать information_schema", d.contains("information_schema"));
        assertTrue("диагностика должна упоминать сервер", d.contains("127.0.0.1"));
        // таймауты соединения ограничены (connectTimeout 15с; на недоступном
        // сервере поиск может проверить также основной сервер и сервер по
        // умолчанию - 2 попытки соединения на каждый)
        assertTrue("поиск не должен зависать дольше ~150с, занял " + dt + " мс", dt < 150000);
    }

    /** hasControlTables на недоступном сервере - false без исключений и без зависаний */
    @Test
    public void testHasControlTablesUnreachable() {
        HashMap server = new HashMap();
        server.put("IP", "127.0.0.1");
        server.put("Port", "1");
        server.put("Role", "Control");
        server.put("Login", "user");
        server.put("Password", "pass");
        long t0 = System.currentTimeMillis();
        boolean has = BDService.hasControlTables(server);
        long dt = System.currentTimeMillis() - t0;
        assertFalse("на недоступном сервере управляющих таблиц нет", has);
        assertTrue("проверка не должна зависать дольше ~60с, заняла " + dt + " мс", dt < 90000);
    }
}
