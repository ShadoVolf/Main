/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import Admin.Servers.ServerDate;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.commons.lang.StringUtils;
import servlets.service.Loging;

/**
 *
 * @author dima
 */
public class SyncLotsRun implements Runnable {

   private final String Table;
   private ScheduledExecutorService Sheduler;
   private ArrayList log;
   public SyncLotsRun(String TableName,ScheduledExecutorService sheduler){
  Sheduler=sheduler;
   Table=TableName;
   log= new ArrayList();
   }
    
    @Override
    public void run() {

       SyncLots lot=new SyncLots(Table);
      if(lot.GetStatus().equals("Run")){
       log_text("Begin "+Table+"  "+ServerDate.get());
        if (!lot.GetWork()){
           try {
               lot.setWork(true);
               Admin.DB.Sync.SyncProgress.start(Admin.DB.Sync.SyncLogHub.MSSQL, Table, "проверка состояния");
               HashMap CurrentTable=lot.getTablesSyncOptions(Table);
               // ДОБАВЛЕНО: строки нет в synctablesrq (getTablesSyncOptions вернул
               // пустой HashMap) - раньше NPE глубже в AddRowIndex
               if (CurrentTable==null || CurrentTable.isEmpty()){
                   log_text("Таблица "+Table+" не найдена в synctablesrq - синхронизация пропущена");
                   Admin.DB.Sync.SyncProgress.done(Admin.DB.Sync.SyncLogHub.MSSQL, Table);
                   lot.setWork(false);
                   return;
               }
               // ИСПРАВЛЕНО (NPE синхронизации всех таблиц кроме LotRK): колонка
               // Sync_Type в строках synctablesrq этих таблиц пуста (NULL) -
               // CurrentTable.get("Sync_Type").toString() падал NullPointerException
               // на каждом тике таймера. Пустой тип = штатный инкрементальный
               // режим (не "Full", не "Add") - выбор ветки по статусу синхронизации.
               String syncType = SyncLots.normalizeSyncType(CurrentTable.get("Sync_Type"));
                  log=lot.AddRowIndex(Table, CurrentTable, syncType);

               log_text("End "+Table+"   "+ServerDate.get());
               Admin.DB.Sync.SyncProgress.done(Admin.DB.Sync.SyncLogHub.MSSQL, Table);
               Loging.MS_DB_LOG(lot.getMainServer(), lot.getControlServer(),"Синхронизация таблицы "+Table, StringUtils.join(log, "\n"));
           } catch (SQLException ex) {
               releaseAfterError(lot, ex);
           } catch (Exception ex) {
               // ДОБАВЛЕНО: любая ошибка раньше оставляла Work=true - таблица
               // больше не синхронизировалась. Теперь флаг гарантированно снимается.
               releaseAfterError(lot, ex);
           }
        }
      }
      else {
          // ИСПРАВЛЕНО (утечка потоков/CPU): как в LotsRKSyncRun - раньше
          // awaitTermination(30 c) выполнялся потоком самого планировщика
          // и не завершал его после «остановки».
          try {
                Loging.MS_DB_LOG(lot.getMainServer(), lot.getControlServer(), "Остановка синхронизации "+Table, StringUtils.join(log, "\n"));
                Sheduler.shutdown();
            } catch (Throwable ex) {
                Logger.getLogger(LotsRKSyncRun.class.getName()).log(Level.SEVERE, null, ex);
            }
      }
    }

   private void log_text(String mes){
       log.add(mes);
       System.out.println(mes);
       Admin.DB.Sync.SyncLogHub.log(Admin.DB.Sync.SyncLogHub.MSSQL, mes);
   }

   /**
    * Общий обработчик сбоя: лог ошибки и снятие флага занятости (Work=false).
    * @param lot - объект синхронизации
    * @param ex - исключение
    */
   private void releaseAfterError(SyncLots lot, Exception ex){
       log_text("ОШИБКА синхронизации "+Table+": "+ex.toString());
       Admin.DB.Sync.SyncProgress.error(Admin.DB.Sync.SyncLogHub.MSSQL, Table, ex.toString());
       Logger.getLogger(SyncLotsRun.class.getName()).log(Level.SEVERE, null, ex);
       try {
           lot.setWork(false);
           log_text("Флаг занятости таблицы "+Table+" снят - синхронизация будет повторена по таймеру");
       } catch (Exception ex2) {
           Logger.getLogger(SyncLotsRun.class.getName()).log(Level.SEVERE, null, ex2);
       }
       try {
           Loging.MS_DB_LOG(lot.getMainServer(), lot.getControlServer(), "Ошибка синхронизации таблицы "+Table, StringUtils.join(log, "\n"));
       } catch (Exception ex2) {
           Logger.getLogger(SyncLotsRun.class.getName()).log(Level.SEVERE, null, ex2);
       }
   }

   /** Запись уровня "ошибка" в живой лог (консоль и журнал сохранены). */
   private void log_error(String mes){
       log.add(mes);
       System.out.println(mes);
       Admin.DB.Sync.SyncLogHub.logError(Admin.DB.Sync.SyncLogHub.MSSQL, mes);
   }

}
