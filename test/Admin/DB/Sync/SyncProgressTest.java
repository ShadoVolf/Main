/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync;

import java.util.ArrayList;
import java.util.HashMap;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Тесты хранилища прогресса синхронизации (SyncProgress) - выполняются БЕЗ
 * подключения к БД: статусы running/done/error, границы процентов,
 * краткие сводки и построчные результаты проверок.
 *
 * @author dima
 */
public class SyncProgressTest {

    public SyncProgressTest() {
    }

    @BeforeClass
    public static void setUpClass() {
    }

    @AfterClass
    public static void tearDownClass() {
    }

    @Before
    public void setUp() {
        // очищаем состояние каналов, затронутых тестами
        for (Object rec : SyncProgress.snapshot(SyncLogHub.MSSQL)) {
            HashMap r = (HashMap) rec;
            SyncProgress.done(SyncLogHub.MSSQL, "__" + r.get("table"));
        }
        for (Object rec : SyncProgress.snapshot(SyncLogHub.MYSQL)) {
            HashMap r = (HashMap) rec;
            SyncProgress.done(SyncLogHub.MYSQL, "__" + r.get("table"));
        }
        SyncProgress.clearNotices();
    }

    @After
    public void tearDown() {
    }

    private HashMap find(ArrayList snapshot, String table) {
        for (Object o : snapshot) {
            HashMap r = (HashMap) o;
            if (table.equals(r.get("table"))) {
                return r;
            }
        }
        return null;
    }

    @Test
    public void testStartSetDone() {
        SyncProgress.start(SyncLogHub.MSSQL, "LotRK", "чтение данных");
        HashMap rec = find(SyncProgress.snapshot(SyncLogHub.MSSQL), "LotRK");
        assertNotNull("запись после start создана", rec);
        assertEquals("статус running", "running", rec.get("status"));
        assertEquals("процент 0", 0, ((Integer) rec.get("percent")).intValue());

        SyncProgress.set(SyncLogHub.MSSQL, "LotRK", 42, "запись в mySQL");
        rec = find(SyncProgress.snapshot(SyncLogHub.MSSQL), "LotRK");
        assertEquals("процент 42", 42, ((Integer) rec.get("percent")).intValue());
        assertEquals("стадия записана", "запись в mySQL", rec.get("stage"));

        SyncProgress.done(SyncLogHub.MSSQL, "LotRK");
        rec = find(SyncProgress.snapshot(SyncLogHub.MSSQL), "LotRK");
        assertEquals("после done процент 100", 100, ((Integer) rec.get("percent")).intValue());
        assertEquals("статус done", "done", rec.get("status"));
    }

    @Test
    public void testErrorStatus() {
        SyncProgress.start(SyncLogHub.MSSQL, "Тестовая", "работа");
        SyncProgress.error(SyncLogHub.MSSQL, "Тестовая", "сбой записи");
        HashMap rec = find(SyncProgress.snapshot(SyncLogHub.MSSQL), "Тестовая");
        assertEquals("статус error", "error", rec.get("status"));
        assertEquals("текст ошибки сохранен", "сбой записи", rec.get("error"));
    }

    @Test
    public void testPercentClamped() {
        SyncProgress.set(SyncLogHub.MSSQL, "Кламп", 150, "запись");
        HashMap rec = find(SyncProgress.snapshot(SyncLogHub.MSSQL), "Кламп");
        assertEquals("процент ограничен 100", 100, ((Integer) rec.get("percent")).intValue());
        SyncProgress.set(SyncLogHub.MSSQL, "Кламп", -5, "запись");
        rec = find(SyncProgress.snapshot(SyncLogHub.MSSQL), "Кламп");
        assertEquals("процент ограничен 0", 0, ((Integer) rec.get("percent")).intValue());
    }

    @Test
    public void testChannelsSeparated() {
        SyncProgress.start(SyncLogHub.MSSQL, "ОбщийТест", "mssql");
        SyncProgress.start(SyncLogHub.MYSQL, "проверка", "mysql");
        assertNotNull("MSSQL канал видит свою запись", find(SyncProgress.snapshot(SyncLogHub.MSSQL), "ОбщийТест"));
        assertNotNull("MYSQL канал видит свою запись", find(SyncProgress.snapshot(SyncLogHub.MYSQL), "проверка"));
        assertNull("MSSQL канал не видит mysql-запись", find(SyncProgress.snapshot(SyncLogHub.MSSQL), "проверка"));
    }

    @Test
    public void testNotices() {
        assertNull("сводки нет до записи", SyncProgress.getNotice(SyncLogHub.MSSQL));
        SyncProgress.putNotice(SyncLogHub.MSSQL, "Скан дубликатов LotRK: mySQL 500 (мусор 1, дубл. 2)");
        assertEquals("сводка прочитана", "Скан дубликатов LotRK: mySQL 500 (мусор 1, дубл. 2)",
                SyncProgress.getNotice(SyncLogHub.MSSQL));
        SyncProgress.putNotice(SyncLogHub.MSSQL, "обновленная сводка");
        assertEquals("последняя сводка перезаписывает предыдущую", "обновленная сводка",
                SyncProgress.getNotice(SyncLogHub.MSSQL));
        assertNull("каналы сводок независимы", SyncProgress.getNotice(SyncLogHub.MYSQL));
        SyncProgress.clearNotices();
        assertNull("после очистки сводок нет", SyncProgress.getNotice(SyncLogHub.MSSQL));
    }

    @Test
    public void testChecks() {
        SyncProgress.putCheck("LotRK", "6 проверок - OK", true);
        SyncProgress.putCheck("msk_rk", "1 из 6: первичные ключи", false);
        HashMap checks = SyncProgress.snapshotChecks();
        assertTrue("checks содержит LotRK", checks.containsKey("LotRK"));
        assertTrue("checks содержит msk_rk", checks.containsKey("msk_rk"));
        HashMap lot = (HashMap) checks.get("LotRK");
        assertEquals("краткий итог LotRK", "6 проверок - OK", lot.get("brief"));
        assertEquals("признак успеха true", "true", String.valueOf(lot.get("ok")));
        HashMap msk = (HashMap) checks.get("msk_rk");
        assertEquals("признак успеха false", "false", String.valueOf(msk.get("ok")));
        SyncProgress.clearNotices();
        assertTrue("после очистки проверок нет", SyncProgress.snapshotChecks().size() <= 1); // только "__time"
    }
}
