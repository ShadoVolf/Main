/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import java.util.HashMap;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Тесты логики слияния строки mySQL (LotRK) со строкой MSSQL
 * (ИзвещенияЗаказыНомераИзделий) - SyncLots.mergeMySQLRowFromRQ.
 * Выполняются БЕЗ подключения к БД: MSSQL - источник истины БЕЗ ИСКЛЮЧЕНИЙ,
 * после синхронизации значения колонок обеих таблиц должны совпадать.
 *
 * @author dima
 */
public class SyncLotsMergeTest {

    public SyncLotsMergeTest() {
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

    /** Строка mySQL (LotRK). */
    private HashMap myRow(String lotCode, String numbers, String use, String notice) {
        HashMap r = new HashMap();
        r.put("ID", "7");
        r.put("LotCode", lotCode);
        r.put("Numbers", numbers);
        r.put("Use", use);
        r.put("Извещение", notice);
        return r;
    }

    /** Строка MSSQL (ИзвещенияЗаказыНомераИзделий). */
    private HashMap rqRow(String lotCode, String numbers, String use, String notice) {
        HashMap r = new HashMap();
        r.put("Код", "7");
        r.put("КодПартииЗаказаRQ", lotCode);
        r.put("НомераИзделий", numbers);
        r.put("Включить", use);
        r.put("КодПартииИзвещенияRQ", notice);
        return r;
    }

    @Test
    public void testEqualRowsNotChanged() {
        HashMap my = myRow("L1", "1,2", "1", "55");
        HashMap rq = rqRow("L1", "1,2", "1", "55");
        boolean changed = SyncLots.mergeMySQLRowFromRQ(my, rq);
        assertFalse("идентичные строки не меняются", changed);
        assertEquals("55", my.get("Извещение"));
        assertEquals("L1", my.get("LotCode"));
    }

    @Test
    public void testDifferentNoticeTakenFromMSSQL() {
        // отличается значение извещения -> берём данные из MSSQL, в mySQL меняем
        HashMap my = myRow("L1", "1,2", "1", "55");
        HashMap rq = rqRow("L1", "1,2", "1", "77");
        boolean changed = SyncLots.mergeMySQLRowFromRQ(my, rq);
        assertTrue(changed);
        assertEquals("извещение из MSSQL", "77", my.get("Извещение"));
    }

    @Test
    public void testEmptyNoticeInMSSQLOverwrites() {
        // ПОСТАНОВКА (уточнение): пустое извещение в MSSQL - НЕ исключение:
        // в mySQL тоже ставим пустое ("0"), таблицы после синхронизации совпадают
        HashMap my = myRow("L1", "1,2", "1", "55");
        HashMap rq = rqRow("L1", "1,2", "1", null);
        boolean changed = SyncLots.mergeMySQLRowFromRQ(my, rq);
        assertTrue("пустое извещение MSSQL затирает извещение mySQL", changed);
        assertEquals("пустое извещение записывается как 0", "0", my.get("Извещение"));
    }

    @Test
    public void testZeroNoticeInMSSQLOverwrites() {
        // "0" в MSSQL эквивалентен пустому - тоже затирает реальное извещение mySQL
        HashMap my = myRow("L1", "1,2", "1", "55");
        HashMap rq = rqRow("L1", "1,2", "1", "0");
        boolean changed = SyncLots.mergeMySQLRowFromRQ(my, rq);
        assertTrue(changed);
        assertEquals("0", my.get("Извещение"));
    }

    @Test
    public void testEmptyMyNoticeFilledFromMSSQL() {
        // обратное направление: в mySQL пусто, в MSSQL есть извещение -> копируем
        HashMap my = myRow("L1", "1,2", "1", "0");
        HashMap rq = rqRow("L1", "1,2", "1", "99");
        boolean changed = SyncLots.mergeMySQLRowFromRQ(my, rq);
        assertTrue(changed);
        assertEquals("99", my.get("Извещение"));
    }

    @Test
    public void testNumbersTakenFromMSSQL() {
        // отличаются номера - берём из MSSQL (включая пустой набор)
        HashMap my = myRow("L1", "1,2", "1", "0");
        HashMap rq = rqRow("L1", "2,1", "1", "0");
        assertTrue(SyncLots.mergeMySQLRowFromRQ(my, rq));
        assertEquals("номера из MSSQL (как есть, порядок хранит БД)", "2,1", my.get("Numbers"));

        // пустой набор в MSSQL тоже переносится - без исключений
        HashMap my2 = myRow("L1", "1,2", "1", "0");
        HashMap rq2 = rqRow("L1", null, "1", "0");
        assertTrue("пустые номера MSSQL заменяют непустые mySQL", SyncLots.mergeMySQLRowFromRQ(my2, rq2));
        assertEquals("", my2.get("Numbers"));
    }

    @Test
    public void testLotCodeAndUseTakenFromMSSQL() {
        HashMap my = myRow("L1", "1,2", "1", "0");
        HashMap rq = rqRow("L2", "1,2", "0", "0");
        assertTrue(SyncLots.mergeMySQLRowFromRQ(my, rq));
        assertEquals("код партии из MSSQL", "L2", my.get("LotCode"));
        assertEquals("флаг Use из MSSQL", "0", my.get("Use"));

        // Use = null в MSSQL -> "0" в mySQL (конвенция LotRK)
        HashMap my2 = myRow("L1", "1,2", "1", "0");
        HashMap rq2 = rqRow("L1", "1,2", null, "0");
        assertTrue(SyncLots.mergeMySQLRowFromRQ(my2, rq2));
        assertEquals("Use null -> 0", "0", my2.get("Use"));
    }

    @Test
    public void testZeroAndEmptyMyNoticeEquivalent() {
        // "0" и пустое извещение mySQL эквивалентны - изменение не нужно
        HashMap my = myRow("L1", "1,2", "1", "");
        HashMap rq = rqRow("L1", "1,2", "1", "0");
        assertFalse(SyncLots.mergeMySQLRowFromRQ(my, rq));
        // значение остаётся пустым (оно эквивалентно "0"), главное - не "лечится" лишний UPDATE
        HashMap my2 = myRow("L1", "1,2", "1", null);
        HashMap rq2 = rqRow("L1", "1,2", "1", null);
        assertFalse(SyncLots.mergeMySQLRowFromRQ(my2, rq2));
    }

    @Test
    public void testNoticeForRQ() {
        // нормализация извещения при копировании mySQL -> MSSQL: пустое/"0" -> "0"
        assertEquals("0", SyncLots.noticeForRQ(null));
        assertEquals("0", SyncLots.noticeForRQ(""));
        assertEquals("0", SyncLots.noticeForRQ("0"));
        assertEquals("0", SyncLots.noticeForRQ("  "));
        assertEquals("77", SyncLots.noticeForRQ("77"));
        assertEquals("77", SyncLots.noticeForRQ(" 77 "));
    }
}
