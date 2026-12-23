/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools and Templates
 * and open the template file in the editor and in the editor.
 */
package servlets.service.Servlet;

import java.util.HashMap;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Тесты ServerCheck (страница проверки доступности серверов) - БЕЗ сети и БД:
 *  - JSON-экранирование ответа сервлета (jsonEsc);
 *  - логика выбора типа проверки по строке ServerList (checkServer:
 *    Online=0 -> skip, пустой IP -> skip);
 *  - nvl (null -> пустая строка).
 *
 * Сетевые проверки (TCP/SQL/HTTP) требуют живых серверов и в юнит-тестах
 * не выполняются - они покрыты ручной проверкой на стенде.
 *
 * @author dima
 */
public class ServerCheckTest {

    /** jsonEsc - приватный статический метод, доступ через рефлексию. */
    private static String jsonEsc(Object[] args) throws Exception {
        // вызов через экземпляр: метод приватный нестатический нельзя,
        // jsonEsc в ServerCheck - private static String jsonEsc(String)
        java.lang.reflect.Method m = ServerCheck.class.getDeclaredMethod("jsonEsc", String.class);
        m.setAccessible(true);
        return (String) m.invoke(null, args[0]);
    }

    @Test
    public void testJsonEscaping() throws Exception {
        assertEquals("простая строка", "\"plain\"", jsonEsc(new Object[]{"plain"}));
        assertEquals("кавычка", "\"a\\\"b\"", jsonEsc(new Object[]{"a\"b"}));
        assertEquals("обратный слэш", "\"a\\\\b\"", jsonEsc(new Object[]{"a\\b"}));
        assertEquals("перевод строки", "\"a\\nb\"", jsonEsc(new Object[]{"a\nb"}));
        assertEquals("null -> пустая строка в кавычках", "\"\"", jsonEsc(new Object[]{null}));
        // кириллица не искажается
        assertEquals("кириллица", "\"проверка серверов\"", jsonEsc(new Object[]{"проверка серверов"}));
    }

    @Test
    public void testSkipLogic() throws Exception {
        // checkServer - приватный; строка Online=0 -> skip без обращения к сети
        ServerCheck check = new ServerCheck();
        java.lang.reflect.Method m = ServerCheck.class.getDeclaredMethod("checkServer", HashMap.class);
        m.setAccessible(true);

        HashMap srv = new HashMap();
        srv.put("type", "Mail");
        srv.put("ip", "172.16.20.20");
        srv.put("port", "8010");
        srv.put("online", "0");
        srv.put("id", "1");
        m.invoke(check, srv);
        assertEquals("Online=0 -> skip", "skip", srv.get("check"));
        // в живой лог пишется пояснение
        java.util.Vector log = (java.util.Vector) srv.get("log");
        assertNotNull("лог создан", log);
        assertFalse("лог не пуст", log.isEmpty());
        assertEquals("первая строка - заголовок проверки", "== Проверка сервера #1 [Mail] ", log.get(0));

        srv = new HashMap();
        srv.put("type", "Mail");
        srv.put("ip", "");
        srv.put("port", "8010");
        srv.put("online", "1");
        srv.put("id", "2");
        m.invoke(check, srv);
        assertEquals("пустой IP -> skip", "skip", srv.get("check"));
        assertEquals("пустой IP -> пояснение", "Не задан IP", srv.get("details"));
        // время проверки заполнено (skip завершается штатно)
        assertEquals("время = 0 для skip", "0", srv.get("time"));
    }

    @Test
    public void testNvl() throws Exception {
        ServerCheck check = new ServerCheck();
        java.lang.reflect.Method m = ServerCheck.class.getDeclaredMethod("nvl", Object.class);
        m.setAccessible(true);
        assertEquals("null -> пусто", "", m.invoke(check, (Object) null).toString());
        assertEquals("значение с пробелами обрезается", "8085", m.invoke(check, " 8085 ").toString());
    }

    @Test
    public void testParseId() {
        // разбор параметра ID: номер строки ServerList или null (все серверы)
        assertEquals("8", ServerCheck.parseId("8"));
        assertEquals("пробелы обрезаются", "8", ServerCheck.parseId(" 8 "));
        assertEquals("ведущие нули нормализуются", "8", ServerCheck.parseId("08"));
        assertEquals("большое число", "12345", ServerCheck.parseId("12345"));
        assertNull("null -> все серверы", ServerCheck.parseId(null));
        assertNull("пусто -> все серверы", ServerCheck.parseId(""));
        assertNull("пробел -> все серверы", ServerCheck.parseId("   "));
        assertNull("буквы -> все серверы", ServerCheck.parseId("abc"));
        assertNull("число с буквой -> все серверы", ServerCheck.parseId("8a"));
        assertNull("отрицательное -> все серверы", ServerCheck.parseId("-8"));
        assertNull("длиннее 10 цифр -> все серверы", ServerCheck.parseId("12345678901"));
    }
}
