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
 * Тесты дедупликации данных лотов (LotDedup) - выполняются БЕЗ подключения
 * к БД: проверяется чистая логика удаления дубликатов и мусорных строк,
 * которая используется при синхронизации mySQL <-> MSSQL.
 *
 * Формат строки mySQL:  ID, LotCode, Numbers, Извещение
 * Формат строки MSSQL:  Код, КодПартииЗаказаRQ, НомераИзделий, КодПартииИзвещенияRQ
 *
 * @author dima
 */
public class LotDedupTest {

    public LotDedupTest() {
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

    /** Строка mySQL. */
    private HashMap myRow(String id, String lotCode, String numbers, String notice) {
        HashMap r = new HashMap();
        r.put("ID", id);
        r.put("LotCode", lotCode);
        r.put("Numbers", numbers);
        r.put("Извещение", notice);
        r.put("Count", "1");
        return r;
    }

    /** Строка MSSQL. */
    private HashMap rqRow(String code, String lotCode, String numbers, String notice) {
        HashMap r = new HashMap();
        r.put("Код", code);
        r.put("КодПартииЗаказаRQ", lotCode);
        r.put("НомераИзделий", numbers);
        r.put("КодПартииИзвещенияRQ", notice);
        r.put("Количество", "1");
        return r;
    }

    @Test
    public void testJunkRowsDeleted() {
        ArrayList data = new ArrayList();
        data.add(myRow("1", "L100", "1,2,3", "0"));
        data.add(myRow("2", "0", "1,2", "0"));      // нулевой код партии - мусор
        data.add(myRow("3", "", "1,2", "0"));       // пустой код партии - мусор
        data.add(myRow("4", "L101", "", "5"));      // пустые номера - мусор
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("остается 1 строка", 1, kept.size());
        assertEquals("удаляется 3 строки-мусора", 3, deleted.size());
        assertEquals("осталась правильная строка", "1", ((HashMap) kept.get(0)).get("ID"));
        // суммарно все строки учтены ровно один раз
        assertEquals("kept+delete == input", data.size(), kept.size() + deleted.size());
    }

    @Test
    public void testNullLotCodeDoesNotThrow() {
        ArrayList data = new ArrayList();
        data.add(myRow("1", null, "1,2", "0"));
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("строка с null кодом партии удалена как мусор", 1, deleted.size());
    }

    @Test
    public void testDuplicateWithNoticeKept() {
        ArrayList data = new ArrayList();
        // дубликат: одинаковые код партии и набор номеров
        data.add(myRow("10", "L200", "1,2,3", "0"));   // без извещения - удаляется
        data.add(myRow("11", "L200", "3,2,1", "45"));  // с извещением - остается
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("остается 1 строка", 1, kept.size());
        assertEquals("дубликат без извещения удален", 1, deleted.size());
        assertEquals("осталась строка с извещением", "11", ((HashMap) kept.get(0)).get("ID"));
    }

    @Test
    public void testDuplicateOrderInsensitive() {
        ArrayList data = new ArrayList();
        // один набор номеров в разном порядке + дубликат-лишний номер внутри
        data.add(myRow("20", "L300", "5,6,7", "77"));
        data.add(myRow("21", "L300", "7,5,6", "0"));
        data.add(myRow("22", "L300", "7,5,6,6", "0")); // повтор номера - тот же набор
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("все три строки - дубликаты, остается 1", 1, kept.size());
        assertEquals("осталась строка с извещением", "20", ((HashMap) kept.get(0)).get("ID"));
        assertEquals("удалено 2 дубликата", 2, deleted.size());
    }

    @Test
    public void testDuplicatesWithDifferentNoticesKeepAllAndWarn() {
        ArrayList data = new ArrayList();
        // обе строки с РАЗНЫМИ реальными кодами извещения - это НЕ дубликат:
        // по постановке обе строки сохраняются, группа попадает в WarnDups
        // (синхронизация пишет предупреждение в лог и на почту)
        data.add(myRow("30", "L400", "1,2", "31"));
        data.add(myRow("31", "L400", "2,1", "32"));
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        ArrayList warns = (ArrayList) res.get("WarnDups");
        assertEquals("разные извещения - обе строки сохранены", 2, kept.size());
        assertEquals("удаления нет", 0, deleted.size());
        assertEquals("группа отмечена как предупреждение", 1, warns.size());
        HashMap g = (HashMap) warns.get(0);
        assertEquals("в предупреждении указаны оба извещения", "31, 32", g.get("notices"));
        assertEquals("в предупреждении указаны ID строк", "30, 31", g.get("ids"));
    }

    @Test
    public void testDuplicateSameNoticesKeepLargestId() {
        ArrayList data = new ArrayList();
        // одинаковый реальный код извещения у обеих строк - полный дубликат:
        // остается последняя добавленная в БД (с большим ID)
        data.add(myRow("30", "L401", "1,2", "31"));
        data.add(myRow("31", "L401", "2,1", "31"));
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("полный дубликат - остается 1 строка", 1, kept.size());
        assertEquals("осталась последняя добавленная (больший ID)", "31", ((HashMap) kept.get(0)).get("ID"));
        assertEquals("дубликат удален", 1, deleted.size());
    }

    @Test
    public void testDuplicateNoticeZeroEqualsEmpty() {
        ArrayList data = new ArrayList();
        // "0" и пустое извещение эквивалентны: обе строки "без извещения" -
        // полный дубликат, остается больший ID
        data.add(myRow("41", "L402", "7,8", "0"));
        data.add(myRow("42", "L402", "8,7", ""));
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        assertEquals("остается 1 строка", 1, kept.size());
        assertEquals("осталась строка с большим ID", "42", ((HashMap) kept.get(0)).get("ID"));
    }

    @Test
    public void testDuplicateKeepNoticeEvenIfSmallerId() {
        ArrayList data = new ArrayList();
        // строка с извещением имеет МЕНЬШИЙ ID - все равно остается она
        data.add(myRow("205", "L410", "5,6", "0"));
        data.add(myRow("209", "L410", "6,5", "77"));
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        assertEquals("остается 1 строка", 1, kept.size());
        assertEquals("приоритет у строки с извещением, а не с большим ID", "209", ((HashMap) kept.get(0)).get("ID"));
    }

    @Test
    public void testDuplicatesWithoutNoticeKeepLargestId() {
        ArrayList data = new ArrayList();
        // извещения нет ни у одной строки группы - остается последняя
        // добавленная в БД (с большим ID)
        data.add(myRow("105", "L420", "1,2,3", "0"));
        data.add(myRow("102", "L420", "3,2,1", "0"));
        data.add(myRow("110", "L420", "1,2,3", "0"));
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("остается одна строка", 1, kept.size());
        assertEquals("осталась строка с большим ID", "110", ((HashMap) kept.get(0)).get("ID"));
        assertEquals("удалены два дубликата", 2, deleted.size());
    }

    @Test
    public void testLargestIdComparedNumerically() {
        ArrayList data = new ArrayList();
        // "10" больше "9" числово, хотя лексически меньше
        data.add(myRow("9", "L430", "1,2", "0"));
        data.add(myRow("10", "L430", "2,1", "0"));
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        assertEquals("ID сравниваются как числа", "10", ((HashMap) kept.get(0)).get("ID"));
    }

    @Test
    public void testDeleteClassification() {
        ArrayList data = new ArrayList();
        data.add(myRow("1", "0", "1,2", "0"));        // мусор: нет кода партии
        data.add(myRow("2", "L100", "1,2", "44"));    // остается
        data.add(myRow("3", "L100", "2,1", "0"));     // дубликат
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        assertEquals("мусорных строк 1", 1, ((ArrayList) res.get("DeleteJunk")).size());
        assertEquals("дубликатов 1", 1, ((ArrayList) res.get("DeleteDups")).size());
        assertEquals("удалено всего 2", 2, ((ArrayList) res.get("Delete")).size());
    }

    @Test
    public void testDistinctLotsNotTouched() {
        ArrayList data = new ArrayList();
        data.add(myRow("40", "L500", "1,2", "11"));
        data.add(myRow("41", "L600", "1,2", "22"));  // другой код партии - не дубликат
        data.add(myRow("42", "L700", "1,3", "33"));  // другой набор - не дубликат
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("разные партии не удаляются", 3, kept.size());
        assertEquals("удалений нет", 0, deleted.size());
    }

    @Test
    public void testSameIdDuplicatesCollapsed() {
        ArrayList data = new ArrayList();
        data.add(myRow("50", "L800", "1,2", "0"));
        data.add(myRow("50", "L800", "1,2", "88")); // тот же ID с извещением
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        assertEquals("по первичному ключу остается 1 строка", 1, kept.size());
        assertEquals("осталась строка с извещением", "88", ((HashMap) kept.get(0)).get("Извещение"));
    }

    @Test
    public void testMSSQLSide() {
        ArrayList data = new ArrayList();
        data.add(rqRow("101", "КодA", "1,2", "0"));
        data.add(rqRow("102", "КодA", "2,1", "55")); // дубликат с извещением
        data.add(rqRow("103", "0", "3,4", "0"));     // мусор
        HashMap res = LotDedup.clearDataFraimRQ(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("остается 1 строка", 1, kept.size());
        assertEquals("удаляются дубликат и мусор", 2, deleted.size());
        assertEquals("осталась строка с извещением", "102", ((HashMap) kept.get(0)).get("Код"));
    }

    @Test
    public void testMSSQLFullDuplicateOneDeleted() {
        // ПОСТАНОВКА: дубликаты в MSSQL, колонки полностью идентичны по всем
        // позициям включая извещение -> один из дубликатов удаляем
        ArrayList data = new ArrayList();
        data.add(rqRow("201", "P100", "10,11,12", "77"));
        data.add(rqRow("202", "P100", "12,11,10", "77"));
        HashMap res = LotDedup.clearDataFraimRQ(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("полные дубликаты: остается 1 строка", 1, kept.size());
        assertEquals("второй дубликат удален", 1, deleted.size());
        assertEquals("осталась последняя добавленная (больший Код)", "202", ((HashMap) kept.get(0)).get("Код"));
    }

    @Test
    public void testMSSQLDuplicateWithAndWithoutNotice() {
        // ПОСТАНОВКА: если в одном дубликате есть значение извещения, в другом нет -
        // удаляем тот, в котором нет
        ArrayList data = new ArrayList();
        data.add(rqRow("301", "P200", "20,21", ""));   // без извещения - удаляется
        data.add(rqRow("302", "P200", "21,20", "99")); // с извещением - остается
        HashMap res = LotDedup.clearDataFraimRQ(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("остается строка с извещением", 1, kept.size());
        assertEquals("302", ((HashMap) kept.get(0)).get("Код"));
        assertEquals("дубликат без извещения удален", 1, deleted.size());
    }

    @Test
    public void testMSSQLDuplicateBothWithNoticeDifferent() {
        // ПОСТАНОВКА (продолжение): обе строки содержат номер извещения, но
        // значения разные - строки не идентичны, обе сохраняются,
        // группа попадает в WarnDups (предупреждение в лог и на почту)
        ArrayList data = new ArrayList();
        data.add(rqRow("401", "P300", "30,31", "111"));
        data.add(rqRow("402", "P300", "31,30", "222"));
        HashMap res = LotDedup.clearDataFraimRQ(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        ArrayList warns = (ArrayList) res.get("WarnDups");
        assertEquals("разные извещения - обе строки сохранены", 2, kept.size());
        assertEquals("удаления нет", 0, deleted.size());
        assertEquals("группа в списке предупреждений", 1, warns.size());
        HashMap g = (HashMap) warns.get(0);
        assertEquals("111, 222", g.get("notices"));
        assertEquals("401, 402", g.get("ids"));
    }

    @Test
    public void testMixedGroupOneNotice() {
        // группа из 3 строк: одна с извещением, две без - без извещения удаляются
        ArrayList data = new ArrayList();
        data.add(myRow("501", "M100", "1,2", "0"));
        data.add(myRow("502", "M100", "2,1", ""));
        data.add(myRow("503", "M100", "1,2", "65"));
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        ArrayList kept = (ArrayList) res.get("Data");
        ArrayList deleted = (ArrayList) res.get("Delete");
        assertEquals("остается строка с извещением", 1, kept.size());
        assertEquals("503", ((HashMap) kept.get(0)).get("ID"));
        assertEquals("обе строки без извещения удалены", 2, deleted.size());
    }

    @Test
    public void testEmptyData() {
        HashMap res = LotDedup.clearDataFraimMySQL(new ArrayList());
        assertEquals("пустой вход - пустой выход", 0, ((ArrayList) res.get("Data")).size());
        assertEquals("пустой вход - пустой выход", 0, ((ArrayList) res.get("Delete")).size());
    }

    @Test
    public void testNormalizeNumbers() {
        assertEquals("1,2,3", LotDedup.normalizeNumbers("3, 2, 1"));
        assertEquals("1,2,3", LotDedup.normalizeNumbers("1,2,2,3"));
        assertEquals("", LotDedup.normalizeNumbers(null));
        assertEquals("", LotDedup.normalizeNumbers(" , , "));
    }

    @Test
    public void testDeleteReasonsPresent() {
        ArrayList data = new ArrayList();
        data.add(myRow("1", "0", "1", "0"));
        HashMap res = LotDedup.clearDataFraimMySQL(data);
        assertNotNull("причины удаления выдаются для лога", res.get("DeleteReasons"));
    }
}
