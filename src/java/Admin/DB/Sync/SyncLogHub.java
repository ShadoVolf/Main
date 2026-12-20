/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync;

import Admin.Servers.ServerDate;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * Централизованный живой лог синхронизации (в памяти JVM).
 *
 * Все модули синхронизации (mySQL репликация: DB_Sync, BDService,
 * DB_SYNC_SERVER; MSSQL: SyncLots, LotsRKSyncRun, SyncLotsRun, MSSQLStateCheck)
 * пишут сюда каждую строку своего журнала В МОМЕНТ выполнения. Веб-страница
 * sync.jsp опрашивает syncData.jsp (mode=log) и забирает записи с id больше
 * последнего полученного - так строится живой лог хода выполнения без
 * перезагрузки страницы.
 *
 * Консольный вывод (System.out.println) в классах сохранён - этот хаб
 * ДОБАВЛЯЕТ веб-лог, а не заменяет его. Записи в таблицы db_sync_log /
 * db_mssql_sync_log (Loging.DB_LOG / Loging.MS_DB_LOG) также сохранены -
 * они остаются постоянным журналом завершённых операций.
 *
 * Буфер ограничен (RING_SIZE записей на канал), старые записи вытесняются,
 * поэтому память JVM не растет при долгой работе таймеров синхронизации.
 *
 * @author dima
 */
public class SyncLogHub {

    /** Канал репликации серверов mySQL */
    public static final String MYSQL = "mysql";
    /** Канал синхронизации MSSQL -> mySQL / mySQL <-> MSSQL */
    public static final String MSSQL = "mssql";

    /* Уровни записей живого лога (отображаются на странице sync.jsp) */
    /** Обычная запись */
    public static final String INFO = "info";
    /** Предупреждение (например, удаление дубликатов) */
    public static final String WARN = "warn";
    /** Ошибка (удаление строки без кода партии, сбой записи в БД) */
    public static final String ERROR = "error";

    /** Максимум записей в буфере одного канала */
    private static final int RING_SIZE = 2000;

    private static long nextID = 1;
    private static final Object LOCK = new Object();
    private static final ArrayList<HashMap> MYSQL_LOG = new ArrayList<HashMap>();
    private static final ArrayList<HashMap> MSSQL_LOG = new ArrayList<HashMap>();
    /* Метка очистки журнала: MAX(ID) постоянного журнала БД на момент
       нажатия «Очистить» (канал -> id). Записи журнала БД с id <= метки
       больше не отдаются в mode=log - панель журнала действительно
       пустеет после очистки, при этом сами таблицы db_sync_log /
       db_mssql_sync_log в БД не изменяются (новые записи пишутся). */
    private static final HashMap<String, Long> DB_MARK = new HashMap<String, Long>();

    /**
     * Записывает сообщение в живой лог (каналы mysql/mssql), уровень INFO.
     * @param Channel - канал (SyncLogHub.MYSQL / SyncLogHub.MSSQL)
     * @param Message - текст сообщения
     * @return ID записи (монотонно возрастает)
     */
    public static long log(String Channel, String Message) {
        return log(Channel, Message, INFO);
    }

    /**
     * Записывает сообщение с явным уровнем (INFO/WARN/ERROR).
     * @param Channel - канал (SyncLogHub.MYSQL / SyncLogHub.MSSQL)
     * @param Message - текст сообщения
     * @param Level - уровень записи (SyncLogHub.INFO / WARN / ERROR)
     * @return ID записи (монотонно возрастает)
     */
    public static long log(String Channel, String Message, String Level) {
        HashMap rec = new HashMap();
        long id;
        synchronized (LOCK) {
            id = nextID++;
            rec.put("id", id);
            rec.put("time", ServerDate.getDB_STR());
            rec.put("log", Message == null ? "" : Message);
            rec.put("level", Level == null ? INFO : Level);
            if (MSSQL.equals(Channel)) {
                MSSQL_LOG.add(rec);
                trim(MSSQL_LOG);
            } else {
                MYSQL_LOG.add(rec);
                trim(MYSQL_LOG);
            }
        }
        return id;
    }

    /** Запись уровня "предупреждение" (удаление дубликатов и т.п.). */
    public static long logWarn(String Channel, String Message) {
        return log(Channel, Message, WARN);
    }

    /** Запись уровня "ошибка" (строки без кода партии, сбои записи в БД). */
    public static long logError(String Channel, String Message) {
        return log(Channel, Message, ERROR);
    }

    /** Удобная обертка: лог + печать в консоль (одним вызовом из модулей). */
    public static void logAndPrint(String Channel, String Message) {
        log(Channel, Message);
        System.out.println(Message);
    }

    private static void trim(ArrayList<HashMap> ring) {
        while (ring.size() > RING_SIZE) {
            ring.remove(0);
        }
    }

    /**
     * Возвращает записи канала с ID больше AfterID.
     * @param Channel - канал (mysql/mssql)
     * @param AfterID - возвращаются записи с id > AfterID (0 - все из буфера)
     * @param Limit - максимум записей (0 - без ограничения)
     * @return ArrayList<HashMap> c полями id, time, log
     */
    public static ArrayList<HashMap> getLog(String Channel, long AfterID, int Limit) {
        ArrayList<HashMap> result = new ArrayList<HashMap>();
        synchronized (LOCK) {
            ArrayList<HashMap> ring = MSSQL.equals(Channel) ? MSSQL_LOG : MYSQL_LOG;
            for (HashMap rec : ring) {
                long id = (Long) rec.get("id");
                if (id > AfterID) {
                    result.add(rec);
                    if (Limit > 0 && result.size() >= Limit) {
                        break;
                    }
                }
            }
        }
        return result;
    }

    /** Очищает буфер канала (используется тестами). */
    public static void clear(String Channel) {
        synchronized (LOCK) {
            if (MSSQL.equals(Channel)) {
                MSSQL_LOG.clear();
            } else {
                MYSQL_LOG.clear();
            }
        }
    }

    /**
     * Полная очистка живого лога обоих каналов (кнопка «Очистить» в sync.jsp).
     * Идентификаторы записей не сбрасываются - клиент, запрашивающий записи
     * после последнего полученного ID, не увидит старых данных. Постоянные
     * журналы db_sync_log / db_mssql_sync_log в БД не затрагиваются.
     */
    public static void clearAll() {
        synchronized (LOCK) {
            MYSQL_LOG.clear();
            MSSQL_LOG.clear();
        }
    }

    /**
     * Запоминает метку очистки постоянного журнала БД для канала: записи
     * журнала с id <= метки скрываются из выдачи mode=log (кнопка
     * «Очистить» в sync.jsp). Сами таблицы журналов в БД не изменяются.
     * @param Channel - канал (SyncLogHub.MYSQL / SyncLogHub.MSSQL)
     * @param MaxID - MAX(ID) журнала БД на момент очистки (0 - метки нет)
     */
    public static void setDbMark(String Channel, long MaxID) {
        synchronized (LOCK) {
            if (MaxID > 0) {
                DB_MARK.put(MSSQL.equals(Channel) ? MSSQL : MYSQL, Long.valueOf(MaxID));
            } else {
                DB_MARK.remove(MSSQL.equals(Channel) ? MSSQL : MYSQL);
            }
        }
    }

    /**
     * Метка очистки постоянного журнала БД для канала (0 - очистка не выполнялась).
     */
    public static long getDbMark(String Channel) {
        synchronized (LOCK) {
            Long mark = DB_MARK.get(MSSQL.equals(Channel) ? MSSQL : MYSQL);
            return mark == null ? 0 : mark.longValue();
        }
    }
}
