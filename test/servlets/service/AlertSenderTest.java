/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.service;

import java.util.HashMap;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Тесты AlertSender (дублирование событий ПСИ в Rocket.Chat через
 * alert-сервер RoketBot) - БЕЗ сети и БД:
 *  - testMode подменяет отправку и фиксирует событие;
 *  - события Start/Stop формируются корректно;
 *  - отключённый сервис (нет настроек) не бросает исключений.
 *
 * @author dima
 */
public class AlertSenderTest {

    @After
    public void tearDown() {
        AlertSender.testMode = false;
        AlertSender.reload();
    }

    @Test
    public void testPsiEventInTestMode() {
        AlertSender.testMode = true;
        AlertSender.sendPsiEvent("Start", "ПСИ 1234", "Запуск программы");
        assertEquals("Start|ПСИ 1234|Запуск программы", AlertSender.lastTestRequest);
        AlertSender.sendPsiEvent("Stop", "ПСИ 1234", "Остановка");
        assertEquals("Stop|ПСИ 1234|Остановка", AlertSender.lastTestRequest);
    }

    @Test
    public void testSendTestAlertInTestMode() {
        // тестовое сообщение со страницы проверки серверов (servercheck.jsp):
        // в testMode фиксируется запрос, непустой host -> true
        AlertSender.testMode = true;
        AlertSender.lastTestRequest = null;
        assertTrue("непустой host - сообщение уходит", AlertSender.sendTestAlert("172.16.20.30", "8085", ""));
        assertEquals("Test|172.16.20.30|8085", AlertSender.lastTestRequest);
        assertFalse("пустой host - отправки нет", AlertSender.sendTestAlert("", "8085", ""));
    }

    @Test
    public void testSendTestAlertExchange() {
        // перегрузка с обменом "запрос/ответ" для живого лога servercheck.jsp:
        // exchange наполняется ключами request/response (testMode),
        // теперь и reason/channel - причина и канал доставки
        AlertSender.testMode = true;
        HashMap exchange = new HashMap();
        assertTrue(AlertSender.sendTestAlert("172.16.20.30", "8085", "tok", exchange));
        assertTrue("запрос записан", exchange.get("request").toString()
                .startsWith("POST http://172.16.20.30:8085/alert"));
        assertTrue("ответ записан", exchange.get("response").toString().startsWith("HTTP 200"));
        // причина и канал доставки - для details строки таблицы
        assertNotNull("причина записана", exchange.get("reason"));
        assertEquals("канал - общий", "alert", exchange.get("channel"));
        // повтор на канал ПСИ в testMode не выполняется - ключей request2/response2 нет
        assertNull("повтора на канал ПСИ нет", exchange.get("request2"));
        assertNull("ответа повтора нет", exchange.get("response2"));
        // токен в обмен не пишется
        assertFalse("токен не попадает в обмен", exchange.get("request").toString().contains("tok"));
        // null-обмен не ломает вызов (обратная совместимость)
        assertTrue(AlertSender.sendTestAlert("172.16.20.30", "8085", ""));
    }

    @Test
    public void testNonAsciiTokenBlocked() {
        // Кириллический токен нельзя передать в HTTP-заголовке X-Alert-Token
        // (Java отправит его искажённым, бот ответит 401 без объяснений;
        // httpx в P Mail Server падает с UnicodeEncodeError ещё до отправки).
        // Запрос не отправляется ВООБЩЕ - сразу причина и подсказка.
        HashMap exchange = new HashMap();
        assertFalse("не-ASCII токен -> отправка не выполняется",
                AlertSender.sendTestAlert("172.16.20.30", "8085", "секрет", exchange));
        assertTrue("запрос помечен как НЕ отправленный",
                exchange.get("request").toString().contains("НЕ отправлен"));
        assertTrue("причина - про не-ASCII токен",
                exchange.get("reason").toString().contains("не-ASCII"));
        assertNotNull("есть подсказка оператору", exchange.get("hint"));
        assertEquals("канал доставки не заполнен", "", exchange.get("channel"));
        // и без обмена не падает
        assertFalse(AlertSender.sendTestAlert("172.16.20.30", "8085", "секрет", null));
        // ASCII-токен проходит проверку и уходит в testMode
        AlertSender.testMode = true;
        AlertSender.lastTestRequest = null;
        assertTrue(AlertSender.sendTestAlert("172.16.20.30", "8085", "change-me-secret", null));
        assertEquals("Test|172.16.20.30|8085", AlertSender.lastTestRequest);
    }

    @Test
    public void testJsonField() {
        // разбор коротких ответов alert-сервера RoketBot (jsonField):
        // причина ошибки из {"ok": false, "error": "..."} не теряется
        assertEquals("ok true", "true",
                AlertSender.jsonField("{\"ok\": true}", "ok"));
        assertEquals("ok false", "false",
                AlertSender.jsonField("{\"ok\":false,\"error\":\"x\"}", "ok"));
        assertEquals("строковое поле", "неверный X-Alert-Token",
                AlertSender.jsonField("{\"ok\": false, \"error\": \"неверный X-Alert-Token\"}", "error"));
        assertEquals("ALERT_CHANNEL не задан", "ALERT_CHANNEL не задан (.env)",
                AlertSender.jsonField("{\"ok\": false, \"error\": \"ALERT_CHANNEL не задан (.env)\"}", "error"));
        assertEquals("отсутствующее поле -> пусто", "", AlertSender.jsonField("{\"ok\":true}", "error"));
        assertEquals("null -> пусто", "", AlertSender.jsonField(null, "ok"));
        assertEquals("экранированная кавычка", "a\"b",
                AlertSender.jsonField("{\"error\":\"a\\\"b\"}", "error"));
        assertEquals("пробелы после двоеточия", "true",
                AlertSender.jsonField("{\"ok\" :   true }", "ok"));
    }

    @Test
    public void testIsAscii() {
        // токен X-Alert-Token - только ASCII (HTTP-заголовок)
        assertTrue("null - ASCII", AlertSender.isAscii(null));
        assertTrue("пустая строка", AlertSender.isAscii(""));
        assertTrue("латиница/цифры/знаки", AlertSender.isAscii("change-me-secret 123!"));
        assertFalse("кириллица", AlertSender.isAscii("секрет"));
        assertFalse("смесь", AlertSender.isAscii("abc\u0430bc"));
    }

    @Test
    public void testDisabledSenderIsSilent() {
        // без настроек (БД недоступна, config-файла нет) отправка тихо отключена
        AlertSender.testMode = false;
        try {
            AlertSender.sendPsiEvent("Start", "ПСИ 1234", "Сообщение");
            // не упало и не повесило поток: без настроек возврат до создания потока
        } catch (Throwable t) {
            fail("отключённый AlertSender не должен бросать исключение: " + t);
        }
        HashMap<String, String> s = AlertSender.settings();
        assertEquals("", s.get(AlertSender.KEY_IP));
        assertEquals("false", s.get("enabled"));
    }

    @Test
    public void testJsonEscaping() throws Exception {
        // jsonEsc - пакетный доступ через рефлексию (метод приватный)
        java.lang.reflect.Method m = AlertSender.class.getDeclaredMethod("jsonEsc", String.class);
        m.setAccessible(true);
        assertEquals("без экранирования", "plain", m.invoke(null, "plain").toString());
        assertEquals("кавычка", "a\\\"b", m.invoke(null, "a\"b").toString());
        assertEquals("обратный слэш", "a\\\\b", m.invoke(null, "a\\b").toString());
        assertEquals("перевод строки", "a\\nb", m.invoke(null, "a\nb").toString());
        assertEquals("null -> пусто", "", m.invoke(null, (Object) null).toString());
    }
}
