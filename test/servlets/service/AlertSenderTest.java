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
        // exchange наполняется ключами request/response (testMode)
        AlertSender.testMode = true;
        HashMap exchange = new HashMap();
        assertTrue(AlertSender.sendTestAlert("172.16.20.30", "8085", "tok", exchange));
        assertTrue("запрос записан", exchange.get("request").toString()
                .startsWith("POST http://172.16.20.30:8085/alert"));
        assertTrue("ответ записан", exchange.get("response").toString().startsWith("HTTP 200"));
        // токен в обмен не пишется
        assertFalse("токен не попадает в обмен", exchange.get("request").toString().contains("tok"));
        // null-обмен не ломает вызов (обратная совместимость)
        assertTrue(AlertSender.sendTestAlert("172.16.20.30", "8085", ""));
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
