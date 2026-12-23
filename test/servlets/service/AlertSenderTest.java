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

    @Test
    public void testTranslateStatuses() {
        // английские статусы клиента -> тексты для оператора в Rocket.Chat
        assertEquals("Run Finished", "Установка завершила работу",
                AlertSender.translateStatuses("Run Finished"));
        assertEquals("Run Stopped by Operator", "Установка остановлена оператором",
                AlertSender.translateStatuses("Run Stopped by Operator"));
        assertEquals("Run Stopped", "Установка остановлена",
                AlertSender.translateStatuses("Run Stopped"));
        assertEquals("статус внутри сообщения", "W2200: Установка завершила работу, программа 12",
                AlertSender.translateStatuses("W2200: Run Finished, программа 12"));
        // более длинный статус имеет приоритет: "run stopped by operator"
        // не должен испортиться заменой "run stopped"
        assertEquals("длинный статус целиком", "Установка остановлена оператором",
                AlertSender.translateStatuses("Run Stopped by Operator"));
        // русский текст не трогаем
        assertEquals("русский без изменений", "Установка запущена",
                AlertSender.translateStatuses("Установка запущена"));
        assertEquals("пусто -> пусто", "", AlertSender.translateStatuses(""));
    }

    @Test
    public void testSerialFrom() {
        // серийный номер установки из FROM (клиент шлёт Serial@домен)
        assertEquals("1234", AlertSender.serialFrom("1234@npk2.morion"));
        assertEquals("76648", AlertSender.serialFrom("76648@npk2.morion"));
        assertEquals("без домена", "1234", AlertSender.serialFrom("1234"));
        assertEquals("null -> пусто", "", AlertSender.serialFrom(null));
        assertEquals("пусто -> пусто", "", AlertSender.serialFrom(""));
        assertEquals("только домен -> пусто", "", AlertSender.serialFrom("@npk2.morion"));
        // ящики сервера/приложений серийником не являются
        assertEquals("main_log - не серийник", "", AlertSender.serialFrom("main_log@npk2.morion"));
        assertEquals("app_error - не серийник", "", AlertSender.serialFrom("app_error@npk2.morion"));
        assertEquals("app@ - не серийник", "", AlertSender.serialFrom("app@npk2.morion"));
    }

    @Test
    public void testSendLogMessageInTestMode() {
        // дублирование записи Log_Servlet/ErrorLog_Servlet в канал ПСИ:
        // уровень по категории (ошибка/предупреждение/инфо), источник -
        // установка с серийником из FROM, статусы переведены
        AlertSender.testMode = true;
        AlertSender.lastTestRequest = null;

        // ошибка установки (ErrorLog_Servlet проставляет LogType="ErrorLog"
        // до дублирования -> уровень error)
        HashMap err = new HashMap();
        err.put("ID", "8");
        err.put("IP", "172.16.20.30");
        err.put("Message", "Не удачная отправка Run file установка № 1234 файл Current1.mdb");
        err.put("LogType", "ErrorLog");
        err.put("FROM", "1234@npk2.morion");
        AlertSender.sendLogMessage(err);
        String req = AlertSender.lastTestRequest.toString();
        assertTrue("уровень error: " + req, req.startsWith("error|"));
        assertTrue("источник с серийником: " + req, req.contains("Установка 1234"));
        assertTrue("текст сохранён: " + req, req.contains("Не удачная отправка"));

        // предупреждение по тексту (warning)
        HashMap warn = new HashMap();
        warn.put("ID", "8");
        warn.put("Message", "Внимание: температура камеры выше уставки");
        warn.put("FROM", "1234@npk2.morion");
        AlertSender.sendLogMessage(warn);
        req = AlertSender.lastTestRequest.toString();
        assertTrue("уровень warning: " + req, req.startsWith("warning|"));

        // обычный лог (Sync_LOG без слов-предупреждений -> info) + перевод статуса
        HashMap logm = new HashMap();
        logm.put("ID", "8");
        logm.put("Message", "Запуск программы синхронизации ID 8 Серийный номер установки 1234 Run Started");
        logm.put("LogType", "Sync_LOG");
        logm.put("FROM", "1234@npk2.morion");
        AlertSender.sendLogMessage(logm);
        req = AlertSender.lastTestRequest.toString();
        assertTrue("уровень info: " + req, req.startsWith("info|"));
        assertTrue("статус переведён: " + req, req.contains("Установка запущена"));

        // сообщение сервера (FROM = ящик сервера) - источник "Сервер Main"
        HashMap srv = new HashMap();
        srv.put("ID", "8");
        srv.put("Message", "Ошибка записи Лога Ошибок в БД LogERROR");
        srv.put("FROM", "main@npk2.morion");
        srv.put("LogType", "ErrorLog");
        AlertSender.sendLogMessage(srv);
        req = AlertSender.lastTestRequest.toString();
        assertTrue("источник - сервер: " + req, req.contains("Сервер Main"));

        // пустое сообщение не отправляется
        AlertSender.lastTestRequest = null;
        HashMap empty = new HashMap();
        empty.put("FROM", "1234@npk2.morion");
        AlertSender.sendLogMessage(empty);
        assertNull("пустое сообщение не отправляется", AlertSender.lastTestRequest);

        // null-HashMap не падает
        AlertSender.sendLogMessage(null);
    }

    @Test
    public void testSendInstallationMessageInTestMode() {
        // общий асинхронный метод для событий установок (W2200 и др.)
        AlertSender.testMode = true;
        AlertSender.lastTestRequest = null;
        AlertSender.sendInstallationMessage("error", "W2200 (серийный 76648)",
                "Ошибка температуры (камера 1)");
        assertEquals("error|W2200 (серийный 76648)|Ошибка температуры (камера 1)",
                AlertSender.lastTestRequest);
    }
}
