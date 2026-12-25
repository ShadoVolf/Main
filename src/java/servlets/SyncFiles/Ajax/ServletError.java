/*
 * Единая обработка ошибок сервлетов обмена файлами настройки (Ajax-пакет).
 */
package servlets.SyncFiles.Ajax;

import java.io.IOException;
import java.io.ObjectOutputStream;
import javax.servlet.http.HttpServletResponse;
import servlets.service.LogError;

/**
 * Единая обработка ошибок сервлетов обмена файлами настройки.
 *
 * Раньше сервлеты заканчивались ПУСТЫМИ catch (IOException /
 * ClassNotFoundException / SQLException): исключение исчезало бесследно —
 * ни журнала сервера, ни ответа клиенту. Сервлет завершался нормально,
 * ничего не записав: клиент получал пустой ответ и молча считал запрос
 * неуспешным («Unexpected end of file from server», «строк: 0»), и причина
 * не была видна нигде — ни в журнале сервера, ни в логе клиента.
 *
 * Теперь: запись в журнал ошибок сервера (ErrorLog, таблица ErrorLog) +
 * stderr со стеком + ЯВНЫЙ маркер «ERROR: ...» клиенту, который клиент
 * печатает в подробный лог ([SETUP]) — причина сразу видна обеим сторонам.
 *
 * @author dima
 */
public class ServletError {

    private ServletError() {
    }

    /**
     * Логирует исключение (журнал ошибок сервера + stderr со стеком) и
     * пишет клиенту маркер ошибки «ERROR: ...» — если ответ ещё можно
     * отправить (клиент оборвал связь — написать некому, причина уже в
     * журнале).
     */
    static void report(String servlet, Throwable ex, HttpServletResponse response) {
        String mes = servlet + ": ошибка обработки запроса — " + ex.getClass().getSimpleName()
                + (ex.getMessage() != null ? ": " + ex.getMessage() : "");
        System.err.println("[" + servlet + "] " + mes);
        ex.printStackTrace(System.err);
        //сообщение без апострофов и переносов строк: LogError.ErrorLog
        //собирает SQL конкатенацией, колонка Message — ограниченной длины
        String safe = mes.replace('\'', '"').replace('\n', ' ').replace('\r', ' ');
        if (safe.length() > 500) {
            safe = safe.substring(0, 500);
        }
        try {
            new LogError().ErrorLog(safe);
        } catch (Throwable logEx) {
            System.err.println("[" + servlet + "] не записано в журнал ошибок — " + logEx);
        }
        try {
            ObjectOutputStream oos = new ObjectOutputStream(response.getOutputStream());
            oos.writeObject("ERROR:" + safe);
            oos.flush();
            oos.close();
        } catch (IOException outEx) {
            //ответить клиенту нельзя (связь оборвана) — причина уже в журнале
        }
    }
}
