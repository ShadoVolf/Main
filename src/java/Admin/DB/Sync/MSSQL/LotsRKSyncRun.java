/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import Admin.DB.Write.SaveIntoBase;
import Utils.Utility;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Vector;
import Admin.Servers.ServerDate;
import java.sql.SQLException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.commons.lang.StringUtils;
import servlets.service.Loging;

/**
 *
 * @author dima
 */
public class LotsRKSyncRun implements Runnable {
    
 private final String Table;
 private ArrayList log;
 private ScheduledExecutorService Sheduler;
   public LotsRKSyncRun(String TableName,ScheduledExecutorService sheduler){ 
        Table=TableName;
        log= new ArrayList();
        Sheduler=sheduler;
   }
   public void log_text(String mes){
       log.add(mes);
       System.out.println(mes);
       Admin.DB.Sync.SyncLogHub.log(Admin.DB.Sync.SyncLogHub.MSSQL, mes);
   }
   /** Запись уровня "предупреждение" в живой лог (консоль и журнал сохранены). */
   public void log_warn(String mes){
       log.add(mes);
       System.out.println(mes);
       Admin.DB.Sync.SyncLogHub.logWarn(Admin.DB.Sync.SyncLogHub.MSSQL, mes);
   }
   /** Запись уровня "ошибка" в живой лог (консоль и журнал сохранены). */
   public void log_error(String mes){
       log.add(mes);
       System.out.println(mes);
       Admin.DB.Sync.SyncLogHub.logError(Admin.DB.Sync.SyncLogHub.MSSQL, mes);
   }
    @Override
    public void run() {
        SyncLots lot=new SyncLots(Table,"mySql","MSSql",false);
        if(lot.GetStatus().equals("Run")){
       log_text("Начата синхронизация таблицы "+Table+"  "+ServerDate.getDB_STR());
       long start=System.currentTimeMillis();
        if (!lot.GetWork()){
            try {
                lot.setWork(true);
                Admin.DB.Sync.SyncProgress.start(Admin.DB.Sync.SyncLogHub.MSSQL, Table, "проверка состояния");
                log_text("Проверка состояния синхронизации таблицы ");
                HashMap currentTable=lot.getTablesSyncOptions(Table);
                log_text("Статус синхронизации "+currentTable.get("Sync_Status"));
                        log_text("Получение данных таблиц и их обьединение");
                        Admin.DB.Sync.SyncProgress.set(Admin.DB.Sync.SyncLogHub.MSSQL, Table, 10, "чтение и слияние данных");
                        HashMap Data=lot.JoinData(lot.getDataSQL(), lot.getDataRQ());
                        log.addAll((ArrayList)Data.get("LOG"));
                        ArrayList d=(ArrayList)Data.get("SQL");
                        ArrayList sql_delete = (ArrayList)Data.get("Delete_SQL");
                        log_text("Удаление строк из таблицы mySQL строк "+sql_delete.size());
                        lot.DeleteSql(sql_delete);
                        ArrayList rq_delete =(ArrayList)Data.get("Delete_RQ");
                        log_text("Удаление строк из таблицы RQ строк "+rq_delete.size());
                        lot.DeleteRQ(rq_delete);
                        // ДОБАВЛЕНО: команда «Остановить» прерывает ТЕКУЩИЙ цикл
                        // между фазами (раньше Status=Stop останавливал только
                        // следующие запуски, цикл десятков тысяч строк дожёвывал
                        // весь прогон с 100% ЦП)
                        if (Admin.DB.Sync.MSSQL.SyncLotTimer.isStopRequested(Table)){
                            stopCycle(lot, "после удаления строк");
                            return;
                        }
                        log_text("Добавление строк в таблицу mySQL строк "+d.size());
                        lot.writeSql(d);
                        if (Admin.DB.Sync.MSSQL.SyncLotTimer.isStopRequested(Table)){
                            stopCycle(lot, "после записи строк в mySQL");
                            return;
                        }
                        log_text("Обновление таблицы mySQL строк "+((ArrayList)Data.get("UPDATE_SQL")).size());
                        lot.UpdateSql((ArrayList)Data.get("UPDATE_SQL"));
                        if (Admin.DB.Sync.MSSQL.SyncLotTimer.isStopRequested(Table)){
                            stopCycle(lot, "после обновления строк mySQL");
                            return;
                        }
                        Vector rq=Utility.ArrayListToVector((ArrayList)Data.get("RQ"));
                        log_text("Добавление строк в таблицу MSSQL строк "+rq.size());
                        lot.writeMSSQL(rq);
                        log_text("Освобождение таблицы");
                        Admin.DB.Sync.SyncProgress.set(Admin.DB.Sync.SyncLogHub.MSSQL, Table, 98, "обновление статуса");
                        long stop=System.currentTimeMillis()-start;
                        log_text("Завершена синхронизация "+Table+"  Время выполнения  "+String.valueOf(stop)+"   "+ServerDate.getDB_STR());
                        currentTable.put("Duration", String.valueOf(stop));
                        currentTable.put("Sync_Status", "100");
                        currentTable.put("LastSync",ServerDate.getDB_STR());
                        currentTable.put("Work","false");
                        SaveIntoBase st= new SaveIntoBase("mySql","synctablesrq",lot.getControlServer());
                        HashMap usl = new HashMap();
                        usl.put("Name", Table);
                        st.UpdatePR(usl, currentTable,"control");
                        Loging.MS_DB_LOG(lot.getMainServer(), lot.getControlServer(), "Синхронизация таблицы "+Table, StringUtils.join(log, "\n"));
                        Admin.DB.Sync.SyncProgress.done(Admin.DB.Sync.SyncLogHub.MSSQL, Table);
            } catch (SQLException ex) {
                releaseAfterError(lot, ex);
            } catch (Exception ex) {
                // ДОБАВЛЕНО: любая ошибка (в т.ч. NPE) раньше оставляла Work=true -
                // последующие запуски пропускались навсегда. Теперь флаг снимается.
                releaseAfterError(lot, ex);
            }
        }
    }
        else {
            // ИСПРАВЛЕНО (утечка потоков/CPU): раньше при Status=Stop задача
            // вызывала awaitTermination(30 c) ВНУТРИ потока самого планировщика -
            // планировщик 30 секунд ждал завершения СЕБЯ ЖЕ на каждом тике
            // таймера, поток жил и после «остановки». Теперь задача просто
            // выключает планировщик: scheduleWithFixedDelay после shutdown()
            // новых запусков не выполняет.
            try {
                Loging.MS_DB_LOG(lot.getMainServer(), lot.getControlServer(), "Остановка синхронизации "+Table, StringUtils.join(log, "\n"));
                Sheduler.shutdown();
                // ДОБАВЛЕНО: таблица изымается из реестра таймеров
                Admin.DB.Sync.MSSQL.SyncLotTimer.unregister(Table);
            } catch (Throwable ex) {
                Logger.getLogger(LotsRKSyncRun.class.getName()).log(Level.SEVERE, null, ex);
            }

        }
    }

    /**
     * Прерывание текущего цикла по команде остановки («Остановить» на странице):
     * снимается флаг занятости, выключается планировщик (новые запуски не
     * выполняются), таблица изымается из реестра таймеров. Статус 100/LastSync
     * НЕ пишется - синхронизация не завершена, а остановлена.
     * @param lot - объект синхронизации
     * @param where - где именно прервано (для лога)
     */
    private void stopCycle(SyncLots lot, String where){
        log_text("Синхронизация "+Table+" прервана командой остановки ("+where+")");
        Admin.DB.Sync.SyncProgress.done(Admin.DB.Sync.SyncLogHub.MSSQL, Table);
        try {
            lot.setWork(false);
        } catch (Exception ex2) {
            Logger.getLogger(LotsRKSyncRun.class.getName()).log(Level.SEVERE, null, ex2);
        }
        try {
            Loging.MS_DB_LOG(lot.getMainServer(), lot.getControlServer(), "Остановка синхронизации "+Table, StringUtils.join(log, "\n"));
        } catch (Exception ex2) {
            Logger.getLogger(LotsRKSyncRun.class.getName()).log(Level.SEVERE, null, ex2);
        }
        try {
            Sheduler.shutdown();
        } catch (Throwable ex2) {
            Logger.getLogger(LotsRKSyncRun.class.getName()).log(Level.SEVERE, null, ex2);
        }
        Admin.DB.Sync.MSSQL.SyncLotTimer.unregister(Table);
    }

    /**
     * Общий обработчик сбоя синхронизации: лог ошибки и гарантированное
     * снятие флага занятости (Work=false) - в старой версии после сбоя
     * флаг оставался включенным и таблица больше не синхронизировалась.
     * @param lot - объект синхронизации
     * @param ex - исключение
     */
    private void releaseAfterError(SyncLots lot, Exception ex){
        log_error("ОШИБКА синхронизации "+Table+": "+ex.toString());
        Admin.DB.Sync.SyncProgress.error(Admin.DB.Sync.SyncLogHub.MSSQL, Table, ex.toString());
        Logger.getLogger(LotsRKSyncRun.class.getName()).log(Level.SEVERE, null, ex);
        try {
            lot.setWork(false);
            log_text("Флаг занятости таблицы "+Table+" снят - синхронизация будет повторена по таймеру");
        } catch (Exception ex2) {
            Logger.getLogger(LotsRKSyncRun.class.getName()).log(Level.SEVERE, null, ex2);
        }
        try {
            Loging.MS_DB_LOG(lot.getMainServer(), lot.getControlServer(), "Ошибка синхронизации таблицы "+Table, StringUtils.join(log, "\n"));
        } catch (Exception ex2) {
            Logger.getLogger(LotsRKSyncRun.class.getName()).log(Level.SEVERE, null, ex2);
        }
    }

}
