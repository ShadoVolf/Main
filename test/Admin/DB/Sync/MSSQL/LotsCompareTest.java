/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import java.util.ArrayList;
import java.util.HashMap;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Тесты сравнительной таблицы mySQL <-> MSSQL (LotsCompare) - выполняются
 * БЕЗ подключения к БД: проверяется разметка строк (соответствует /
 * отличается / отсутствует) для ручного контроля синхронизации LotRK.
 *
 * @author dima
 */
public class LotsCompareTest {

    public LotsCompareTest() {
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
    private HashMap myRow(String id, String lotCode, String lot, String numbers, String notice) {
        HashMap r = new HashMap();
        r.put("ID", id);
        r.put("LotCode", lotCode);
        r.put("Lot", lot);
        r.put("Numbers", numbers);
        r.put("Извещение", notice);
        return r;
    }

    /** Строка MSSQL (ИзвещенияЗаказыНомераИзделий). */
    private HashMap rqRow(String code, String lotCode, String numbers, String notice) {
        HashMap r = new HashMap();
        r.put("Код", code);
        r.put("КодПартииЗаказаRQ", lotCode);
        r.put("НомераИзделий", numbers);
        r.put("КодПартииИзвещенияRQ", notice);
        return r;
    }

    private HashMap compare(ArrayList my, ArrayList rq) {
        return LotsCompare.compare(my, rq);
    }

    @Test
    public void testMatchRow() {
        ArrayList my = new ArrayList();
        my.add(myRow("5", "L100", "Извещение N5", "1,2,3", "45"));
        ArrayList rq = new ArrayList();
        rq.add(rqRow("5", "L100", "3,2,1", "45"));
        HashMap res = compare(my, rq);
        HashMap sum = (HashMap) res.get("summary");
        assertEquals("совпадений 1", 1, ((Integer) sum.get("match")).intValue());
        ArrayList rows = (ArrayList) res.get("rows");
        assertEquals("статус match", "match", ((HashMap) rows.get(0)).get("status"));
    }

    @Test
    public void testDiffRowShowsDifferences() {
        ArrayList my = new ArrayList();
        my.add(myRow("6", "L100", "", "1,2", "45"));
        ArrayList rq = new ArrayList();
        rq.add(rqRow("6", "L200", "1,2", "46"));
        HashMap res = compare(my, rq);
        HashMap sum = (HashMap) res.get("summary");
        assertEquals("отличающихся строк 1", 1, ((Integer) sum.get("diff")).intValue());
        HashMap row = (HashMap) ((ArrayList) res.get("rows")).get(0);
        assertEquals("статус diff", "diff", row.get("status"));
        String d = (String) row.get("diff");
        assertTrue("перечислено отличие LotCode", d.contains("LotCode"));
        assertTrue("перечислено отличие Извещение", d.contains("Извещение"));
        assertTrue("формат отличия mySQL -> MSSQL", d.contains("L100 -> L200"));
    }

    @Test
    public void testZeroNoticeEqualsEmpty() {
        ArrayList my = new ArrayList();
        my.add(myRow("7", "L100", "", "1,2", "0"));
        ArrayList rq = new ArrayList();
        rq.add(rqRow("7", "L100", "2,1", ""));
        HashMap res = compare(my, rq);
        HashMap sum = (HashMap) res.get("summary");
        assertEquals("0 и пустое извещение эквивалентны", 1, ((Integer) sum.get("match")).intValue());
    }

    @Test
    public void testOnlyInMySQL() {
        ArrayList my = new ArrayList();
        my.add(myRow("8", "L100", "Лот 8", "1,2", "0"));
        ArrayList rq = new ArrayList();
        HashMap res = compare(my, rq);
        HashMap sum = (HashMap) res.get("summary");
        assertEquals("строка только в mySQL", 1, ((Integer) sum.get("only_mysql")).intValue());
        HashMap row = (HashMap) ((ArrayList) res.get("rows")).get(0);
        assertEquals("статус only_mysql", "only_mysql", row.get("status"));
    }

    @Test
    public void testOnlyInMSSQL() {
        ArrayList my = new ArrayList();
        ArrayList rq = new ArrayList();
        rq.add(rqRow("9", "L100", "1,2", "55"));
        HashMap res = compare(my, rq);
        HashMap sum = (HashMap) res.get("summary");
        assertEquals("строка только в MSSQL", 1, ((Integer) sum.get("only_mssql")).intValue());
        HashMap row = (HashMap) ((ArrayList) res.get("rows")).get(0);
        assertEquals("статус only_mssql", "only_mssql", row.get("status"));
        assertEquals("Lot MSSQL подставлен из извещения", "55", row.get("mslot"));
    }

    @Test
    public void testSummaryTotals() {
        ArrayList my = new ArrayList();
        my.add(myRow("10", "L100", "", "1,2", "31"));
        my.add(myRow("11", "L100", "", "1,2", "0"));
        my.add(myRow("12", "L300", "", "9,9", "0"));
        ArrayList rq = new ArrayList();
        rq.add(rqRow("10", "L100", "2,1", "31"));
        rq.add(rqRow("11", "L100", "1,2", "99"));  // есть в MSSQL, извещение отличается
        rq.add(rqRow("13", "L400", "5", "0"));
        HashMap res = compare(my, rq);
        HashMap sum = (HashMap) res.get("summary");
        assertEquals("всего mySQL", 3, ((Integer) sum.get("mysql_total")).intValue());
        assertEquals("всего MSSQL", 3, ((Integer) sum.get("mssql_total")).intValue());
        assertEquals("совпадений 1 (ID 10)", 1, ((Integer) sum.get("match")).intValue());
        assertEquals("отличается 1 (ID 11: извещение 0 -> 99)", 1, ((Integer) sum.get("diff")).intValue());
        assertEquals("нет в MSSQL 1", 1, ((Integer) sum.get("only_mysql")).intValue());
        assertEquals("нет в mySQL 1", 1, ((Integer) sum.get("only_mssql")).intValue());
    }

    @Test
    public void testEmptyData() {
        HashMap res = compare(new ArrayList(), new ArrayList());
        HashMap sum = (HashMap) res.get("summary");
        assertEquals("пустые данные - нули", 0, ((Integer) sum.get("mysql_total")).intValue());
        assertEquals("строк нет", 0, ((ArrayList) res.get("rows")).size());
    }

    @Test
    public void testProblemRowsFirst() {
        // при усечении длинной выборки проблемные строки (diff / нет копии)
        // не должны пропасть - они идут первыми, совпадения - в конце
        ArrayList my = new ArrayList();
        my.add(myRow("20", "L100", "", "1,2", "31"));  // соответствует
        my.add(myRow("21", "L100", "", "1,2", "0"));   // отсутствует в MSSQL
        my.add(myRow("22", "L200", "", "3", "44"));    // отличается (извещение)
        ArrayList rq = new ArrayList();
        rq.add(rqRow("20", "L100", "2,1", "31"));
        rq.add(rqRow("22", "L200", "3", "99"));
        rq.add(rqRow("23", "L300", "5", "0"));         // отсутствует в mySQL
        HashMap res = compare(my, rq);
        ArrayList rows = (ArrayList) res.get("rows");
        assertEquals("порядок категорий: diff первым", "diff", ((HashMap) rows.get(0)).get("status"));
        assertEquals("затем только в mySQL (нет в MSSQL)", "only_mysql", ((HashMap) rows.get(1)).get("status"));
        assertEquals("затем только в MSSQL", "only_mssql", ((HashMap) rows.get(2)).get("status"));
        assertEquals("совпадения в конце", "match", ((HashMap) rows.get(3)).get("status"));
    }
}
