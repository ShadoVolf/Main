/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync;

import Admin.Servers.ServerDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Текущий прогресс синхронизации и краткие сводки диагностик - в памяти JVM.
 *
 * Прогресс ведется ПО КАНАЛАМ и ТАБЛИЦАМ:
 *  - канал MSSQL (SyncLogHub.MSSQL): по каждой таблице synctablesrq отдельно
 *    (чтение данных, дедупликация, запись mySQL, обновление, запись MSSQL);
 *  - канал MYSQL (SyncLogHub.MYSQL): общая проверка/запуск (DB_Sync),
 *    репликация по списку таблиц (DB_SYNC_SERVER) и текущая
 *    синхронизируемая таблица.
 *
 * Статусы записи: "running" - выполняется; "done" - завершено (100%);
 * "error" - прервано ошибкой (поле "error").
 *
 * Дополнительно хранит краткие однострочные результаты диагностик для строки
 * статуса веб-страницы sync.jsp:
 *  - putNotice / getNotice - последний краткий ответ действия (скан
 *    дубликатов, проверка MSSQL и т.п.);
 *  - putCheck / snapshotChecks - краткий результат проверки состояния ПО
 *    КАЖДОЙ таблице (test_mssql).
 *
 * Класс не обращается к БД. Данные сбрасываются перезапуском JVM (это
 * текущее состояние, а не журнал - журналы в SyncLogHub / db_*_sync_log).
 *
 * @author dima
 */
public class SyncProgress {

    /** Канал/ключ = "канал|таблица" -> запись прогресса */
    private static final HashMap<String, HashMap> PROGRESS = new HashMap<String, HashMap>();
    /** Канал -> последняя краткая сводка для строки статуса */
    private static final HashMap<String, String> NOTICES = new HashMap<String, String>();
    /** Таблица -> краткий результат проверки состояния (test_mssql) */
    private static final LinkedHashMap<String, HashMap> CHECKS = new LinkedHashMap<String, HashMap>();
    /** Время последнего прогона проверок (для строки статуса) */
    private static String checksTime = "";

    private static final Object LOCK = new Object();

    /** Начало операции: статус running, 0%. */
    public static void start(String channel, String table, String stage) {
        set(channel, table, 0, stage);
    }

    /**
     * Обновление прогресса операции.
     * @param channel - SyncLogHub.MYSQL / SyncLogHub.MSSQL
     * @param table - имя таблицы (для MYSQL может быть служебное имя этапа)
     * @param percent - 0..100
     * @param stage - текущая стадия ("чтение данных", "запись в mySQL"...)
     */
    public static void set(String channel, String table, int percent, String stage) {
        if (table == null || table.length() == 0) {
            return;
        }
        HashMap rec = new HashMap();
        int p = percent < 0 ? 0 : (percent > 100 ? 100 : percent);
        rec.put("table", table);
        rec.put("percent", p);
        rec.put("stage", stage == null ? "" : stage);
        rec.put("status", "running");
        rec.put("time", ServerDate.getDB_STR());
        synchronized (LOCK) {
            PROGRESS.put(channel + "|" + table, rec);
        }
    }

    /** Операция завершена: 100%, статус done, стадия "завершено". */
    public static void done(String channel, String table) {
        HashMap rec = new HashMap();
        rec.put("table", table);
        rec.put("percent", 100);
        rec.put("stage", "завершено");
        rec.put("status", "done");
        rec.put("time", ServerDate.getDB_STR());
        synchronized (LOCK) {
            PROGRESS.put(channel + "|" + table, rec);
        }
    }

    /** Операция прервана ошибкой: статус error + текст ошибки. */
    public static void error(String channel, String table, String message) {
        HashMap rec = new HashMap();
        rec.put("table", table);
        rec.put("percent", 0);
        rec.put("stage", "остановлено по ошибке");
        rec.put("status", "error");
        rec.put("error", message == null ? "" : message);
        rec.put("time", ServerDate.getDB_STR());
        synchronized (LOCK) {
            PROGRESS.put(channel + "|" + table, rec);
        }
    }

    /**
     * Снимок прогресса канала: список записей (table, percent, stage, status, time, error).
     * @param channel - канал (SyncLogHub.MYSQL / SyncLogHub.MSSQL)
     * @return ArrayList<HashMap>
     */
    public static ArrayList<HashMap> snapshot(String channel) {
        ArrayList<HashMap> out = new ArrayList<HashMap>();
        synchronized (LOCK) {
            String prefix = channel + "|";
            Iterator<Map.Entry<String, HashMap>> it = PROGRESS.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, HashMap> e = it.next();
                if (e.getKey().startsWith(prefix)) {
                    out.add(e.getValue());
                }
            }
        }
        return out;
    }

    /** Последняя краткая сводка канала (для строки статуса), null если нет. */
    public static String getNotice(String channel) {
        synchronized (LOCK) {
            return NOTICES.get(channel);
        }
    }

    /**
     * Записывает краткий однострочный результат действия (скан дубликатов,
     * проверка MSSQL) - показывается в строке статуса страницы sync.jsp.
     * @param channel - канал
     * @param text - краткий текст (одна строка)
     */
    public static void putNotice(String channel, String text) {
        if (text == null) {
            return;
        }
        synchronized (LOCK) {
            NOTICES.put(channel, text);
        }
    }

    /** Очистка кратких сводок (используется при очистке живого лога). */
    public static void clearNotices() {
        synchronized (LOCK) {
            NOTICES.clear();
            CHECKS.clear();
            checksTime = "";
        }
    }

    /**
     * Краткий результат проверки состояния по одной таблице (test_mssql).
     * @param table - имя таблицы
     * @param brief - краткий итог ("OK" / "2 проблемы: соединение, ключи")
     * @param ok - признак успешной проверки
     */
    public static void putCheck(String table, String brief, boolean ok) {
        if (table == null) {
            return;
        }
        HashMap rec = new HashMap();
        rec.put("brief", brief == null ? "" : brief);
        rec.put("ok", ok);
        synchronized (LOCK) {
            CHECKS.put(table, rec);
            checksTime = ServerDate.getDB_STR();
        }
    }

    /** Снимок результатов проверок: {таблица: {brief, ok}} + поле "__time". */
    public static HashMap<String, Object> snapshotChecks() {
        HashMap<String, Object> out = new HashMap<String, Object>();
        synchronized (LOCK) {
            Iterator<Map.Entry<String, HashMap>> it = CHECKS.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, HashMap> e = it.next();
                out.put(e.getKey(), e.getValue());
            }
            out.put("__time", checksTime);
        }
        return out;
    }
}
