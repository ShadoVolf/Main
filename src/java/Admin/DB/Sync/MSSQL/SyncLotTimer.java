 /*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import java.util.HashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;


/**
 * Таймеры синхронизации таблиц MSSQL.
 *
 * ИСПРАВЛЕНО (утечка потоков/CPU при остановленной синхронизации): раньше
 * КАЖДЫЙ вызов RunTimer (кнопки «Запуск синхронизации MSSQL...», сервлеты
 * SyncMSSQL/SuncLotsRK/SyncLotsData) создавал НОВЫЙ ScheduledExecutorService
 * и НОВУЮ задачу независимо от того, что предыдущий таймер той же таблицы
 * уже работает: два и более планировщика тикали по одной таблице, а после
 * «остановки» (Status=Stop) старые продолжали жить и крутили ЦП/память.
 * Теперь RunTimer ведёт реестр активных планировщиков по имени таблицы:
 * повторный запуск для работающей таблицы отклоняется (в лог), при
 * остановке задачи планировщик выключается и изымается из реестра.
 *
 * @author dima
 */
public class SyncLotTimer {

    /** Реестр активных планировщиков: имя таблицы -> пул (защита от дублей). */
    private static final HashMap<String, ScheduledExecutorService> ACTIVE = new HashMap<String, ScheduledExecutorService>();
    private static final Object LOCK = new Object();
    /** Команды остановки ТЕКУЩЕГО цикла (кнопка «Остановить»): имя таблицы.
     *  Статус Stop в synctablesrq останавливает только СЛЕДУЮЩИЕ запуски -
     *  текущий цикл десятков тысяч строк без этого флага продолжал молотить
     *  ЦП до самого конца прогона. */
    private static final HashMap<String, Boolean> STOP_REQUESTED = new HashMap<String, Boolean>();

    /** Команда остановки текущего цикла таблицы (вызывается при stop_mssql). */
    public static void requestStop(String Table) {
        synchronized (LOCK) {
            STOP_REQUESTED.put(Table, Boolean.TRUE);
        }
    }

    /** Признак остановки текущего цикла (проверка в построчных циклах записи). */
    public static boolean isStopRequested(String Table) {
        synchronized (LOCK) {
            return STOP_REQUESTED.containsKey(Table);
        }
    }

    /** Снять команду остановки (при запуске таймера и после выхода из цикла). */
    static void clearStop(String Table) {
        synchronized (LOCK) {
            STOP_REQUESTED.remove(Table);
        }
    }

    /** Изъять планировщик из реестра (задача завершилась/остановилась). */
    static void unregister(String Table) {
        synchronized (LOCK) {
            ACTIVE.remove(Table);
            STOP_REQUESTED.remove(Table);
        }
    }

    /**
     * Запуск таймера синхронизации таблицы.
     * @param Table имя таблицы (LotRK, Извещение, msk_rk...)
     * @throws InterruptedException не бросается (совместимость со старым кодом)
     */
    public void RunTimer(String Table) throws InterruptedException{
        //ИЗМЕНЕНО: повторный запуск уже работающего таймера таблицы отклоняется -
        //раньше создавался второй планировщик и таблица синхронизировалась дважды
        synchronized (LOCK) {
            ScheduledExecutorService existing = ACTIVE.get(Table);
            if (existing != null && !existing.isShutdown()) {
                System.out.println("Повторный запуск таймера таблицы "+Table+" отклонён: таймер уже работает");
                Admin.DB.Sync.SyncLogHub.logWarn(Admin.DB.Sync.SyncLogHub.MSSQL,
                        "Повторный запуск таймера таблицы "+Table+" отклонён: синхронизация уже выполняется");
                return;
            }
            ACTIVE.remove(Table);
            STOP_REQUESTED.remove(Table);
        }
         ScheduledExecutorService ses = Executors.newScheduledThreadPool(1);
         ScheduledFuture<?> scheduledFuture;
         int time;
         SyncLots lot;
         if (Table.equals("LotRK")){
            LotsRKSyncRun work = new LotsRKSyncRun(Table,ses);

              lot= new SyncLots(Table,"mySql","MSSql",false);
              lot.SetStatus("Run");
                time=lot.GetTimer();

                 scheduledFuture = ses.scheduleWithFixedDelay(work, 0, time, TimeUnit.MINUTES);

         }
         else {
            SyncLotsRun work = new SyncLotsRun(Table,ses);

           lot= new SyncLots(Table);
           lot.SetStatus("Run");
           time=lot.GetTimer();
           scheduledFuture = ses.scheduleWithFixedDelay(work, 0, time, TimeUnit.MINUTES);
         }
         //ИЗМЕНЕНО: фиксируем пул в реестре; задача при остановке сама вызовет
         //ses.shutdown() (Status=Stop) - isTerminated/isShutdown используется выше
         synchronized (LOCK) {
             ACTIVE.put(Table, ses);
         }
         //Ссылка на future не используется после планирования - снимаем
         //(раньше переменная просто висела без cancel; выключение - через Status=Stop)
         if (scheduledFuture != null) {
             scheduledFuture = null;
         }
    }

    /** Число активных (не выключенных) таймеров - для диагностики/тестов. */
    public static int activeTimers() {
        synchronized (LOCK) {
            int n = 0;
            for (ScheduledExecutorService s : ACTIVE.values()) {
                if (s != null && !s.isShutdown()) {
                    n++;
                }
            }
            return n;
        }
    }

    /** Остановить все таймеры (вызывается при остановке синхронизации MSSQL). */
    public static void shutdownAll() {
        synchronized (LOCK) {
            for (ScheduledExecutorService s : ACTIVE.values()) {
                if (s != null && !s.isShutdown()) {
                    try { s.shutdown(); } catch (Throwable ignore) {}
                }
            }
            ACTIVE.clear();
            STOP_REQUESTED.clear();
        }
    }
}
