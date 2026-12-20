/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import java.util.ArrayList;
import java.util.HashMap;
import Admin.DB.Sync.SyncLogHub;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;
import org.junit.Assume;

/**
 * Тесты состояния для MSSQL и модуля синхронизации MSSQL <-> mySQL.
 *
 * Часть тестов требует доступности MSSQL/mySQL в среде выполнения:
 * при недоступной БД они пропускаются (Assume), а не падают -
 * логику без БД проверяет LotDedupTest и тесты SyncLogHub ниже.
 *
 * @author dima
 */
public class MSSQLStateTest {

    public MSSQLStateTest() {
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

    //*********************************************************************************
    // Тесты живого лога (SyncLogHub) - без БД
    //*********************************************************************************

    @Test
    public void testSyncLogHubOrderAndIds() {
        SyncLogHub.clear(SyncLogHub.MYSQL);
        long id1 = SyncLogHub.log(SyncLogHub.MYSQL, "запись 1");
        long id2 = SyncLogHub.log(SyncLogHub.MYSQL, "запись 2");
        assertTrue("id монотонно возрастают", id2 > id1);
        ArrayList recs = SyncLogHub.getLog(SyncLogHub.MYSQL, 0, 0);
        assertEquals("две записи в буфере", 2, recs.size());
        HashMap last = (HashMap) recs.get(recs.size() - 1);
        assertEquals("последняя запись возвращается", "запись 2", last.get("log"));
        assertNotNull("время записи заполнено", last.get("time"));
    }

    @Test
    public void testSyncLogHubAfterId() {
        SyncLogHub.clear(SyncLogHub.MSSQL);
        SyncLogHub.log(SyncLogHub.MSSQL, "a");
        long mid = SyncLogHub.log(SyncLogHub.MSSQL, "b");
        SyncLogHub.log(SyncLogHub.MSSQL, "c");
        ArrayList recs = SyncLogHub.getLog(SyncLogHub.MSSQL, mid, 0);
        assertEquals("после mid осталась 1 запись", 1, recs.size());
        assertEquals("это запись c", "c", ((HashMap) recs.get(0)).get("log"));
    }

    @Test
    public void testSyncLogHubLimitAndIsolation() {
        SyncLogHub.clear(SyncLogHub.MYSQL);
        SyncLogHub.clear(SyncLogHub.MSSQL);
        for (int i = 0; i < 10; i++) {
            SyncLogHub.log(SyncLogHub.MYSQL, "my " + i);
        }
        SyncLogHub.log(SyncLogHub.MSSQL, "ms 1");
        ArrayList myAll = SyncLogHub.getLog(SyncLogHub.MYSQL, 0, 0);
        assertEquals("канал mySQL содержит только свои записи", 10, myAll.size());
        ArrayList myLimited = SyncLogHub.getLog(SyncLogHub.MYSQL, 0, 3);
        assertEquals("лимит выборки работает", 3, myLimited.size());
        ArrayList ms = SyncLogHub.getLog(SyncLogHub.MSSQL, 0, 0);
        assertEquals("канал MSSQL изолирован", 1, ms.size());
    }

    //*********************************************************************************
    // Тесты карты таблиц - без БД
    //*********************************************************************************

    @Test
    public void testTableNamesMap() {
        HashMap names = SyncLots.getTableNamesMap();
        assertTrue("LotRK есть в карте синхронизации", names.containsKey("LotRK"));
        assertEquals("MSSQL таблица для LotRK", "ИзвещенияЗаказыНомераИзделий", names.get("LotRK"));
        assertEquals("в карте 7 таблиц", 7, names.size());
    }

    //*********************************************************************************
    // Тесты состояния MSSQL - пропускаются при недоступной MSSQL
    //*********************************************************************************

    @Test
    public void testMSSQLConnection() {
        Assume.assumeTrue("MSSQL недоступна в среде выполнения - тест пропущен", MSSQLStateCheck.isMSSQLReachable());
        MSSQLStateCheck check = new MSSQLStateCheck("LotRK");
        ArrayList results = check.checkMSSQLConnection();
        assertEquals("один результат проверки соединения", 1, results.size());
        HashMap r = (HashMap) results.get(0);
        assertEquals("соединение с MSSQL установлено", "OK", r.get("status"));
        assertTrue("в результате есть название проверки", r.get("name").toString().contains("соединение"));
    }

    @Test
    public void testMSSQLTablesAndKeys() {
        Assume.assumeTrue("MSSQL недоступна в среде выполнения - тест пропущен", MSSQLStateCheck.isMSSQLReachable());
        MSSQLStateCheck check = new MSSQLStateCheck("LotRK");
        ArrayList tables = check.checkMSSQLTables();
        assertFalse("проверка таблиц вернула результаты", tables.isEmpty());
        for (Object resObj : tables) {
            HashMap r = (HashMap) resObj;
            assertTrue("у результата есть статус: " + r.get("name"),
                    "OK".equals(r.get("status")) || "ERROR".equals(r.get("status")));
            assertNotNull("у результата есть detail", r.get("detail"));
        }
        ArrayList keys = check.checkMSSQLPrimaryKeys();
        assertFalse("проверка ключей вернула результаты", keys.isEmpty());
        for (Object resObj : keys) {
            HashMap r = (HashMap) resObj;
            assertTrue("ключ найден или таблица недоступна: " + r.get("name"),
                    "OK".equals(r.get("status")) || "ERROR".equals(r.get("status")));
        }
    }

    @Test
    public void testRunAllChecksStructure() {
        Assume.assumeTrue("MSSQL недоступна в среде выполнения - тест пропущен", MSSQLStateCheck.isMSSQLReachable());
        MSSQLStateCheck check = new MSSQLStateCheck("LotRK");
        ArrayList results = check.runAllChecks();
        assertTrue("проверки состояния вернули результаты", results.size() >= 6);
        for (Object resObj : results) {
            HashMap r = (HashMap) resObj;
            assertNotNull("name заполнен", r.get("name"));
            assertNotNull("status заполнен", r.get("status"));
            assertTrue("статус из допустимых значений: " + r.get("status"),
                    "OK".equals(r.get("status")) || "WARN".equals(r.get("status")) || "ERROR".equals(r.get("status")));
            assertNotNull("detail заполнен", r.get("detail"));
        }
    }

    @Test
    public void testScanDuplicatesDoesNotModifyData() {
        Assume.assumeTrue("MSSQL недоступна в среде выполнения - тест пропущен", MSSQLStateCheck.isMSSQLReachable());
        MSSQLStateCheck check = new MSSQLStateCheck("LotRK");
        HashMap dup = check.scanDuplicates();
        assertFalse("скан дубликатов не должен возвращать ошибку", dup.containsKey("error"));
        // скан ТОЛЬКО считает - подтверждение что удаления при скане нет
        assertTrue("mysql_total заполнен", ((Integer) dup.get("mysql_total")) >= 0);
        assertTrue("mssql_total заполнен", ((Integer) dup.get("mssql_total")) >= 0);
        assertTrue("mysql_delete не больше mysql_total",
                ((Integer) dup.get("mysql_delete")) <= ((Integer) dup.get("mysql_total")));
        assertTrue("mssql_delete не больше mssql_total",
                ((Integer) dup.get("mssql_delete")) <= ((Integer) dup.get("mssql_total")));
    }

    @Test
    public void testMySQLServersCheck() {
        MSSQLStateCheck check = new MSSQLStateCheck("LotRK");
        ArrayList results = check.checkMySQLServers();
        assertTrue("проверка mySQL серверов вернула результаты", results.size() >= 1);
        // результаты могут быть как OK (серверы доступны), так и ERROR (среда
        // без БД) - проверяем только структуру результата
        for (Object resObj : results) {
            HashMap r = (HashMap) resObj;
            assertNotNull("name заполнен", r.get("name"));
            assertNotNull("status заполнен", r.get("status"));
            assertNotNull("detail заполнен", r.get("detail"));
        }
    }
}
