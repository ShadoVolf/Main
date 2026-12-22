/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync;

import Admin.DB.BDService;
import Admin.DB.Sync.MSSQL.LotsRKSyncRun;
import Utils.SplitString;
import Utils.Table;
import Utils.TableList;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.concurrent.ScheduledExecutorService;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.commons.lang.StringUtils;
import servlets.Options.NPK2ServerConstants;
import servlets.service.Loging;
import servlets.service.Mail;
import servlets.service.MailBoxes;
import Utils.TableList;

/**
 * Класс синхронизации сервера
 * @author dima
 */
public class DB_SYNC_SERVER implements Runnable{

   private final HashMap MainServer;
   private final HashMap ControlServer;
   private final HashMap SlaveServer;
   private final ArrayList TableSyncData;
   private ArrayList NoTableData;
   private ArrayList log;
   private BDService db;
   private ScheduledExecutorService Sheduler;
   public DB_SYNC_SERVER(HashMap main, HashMap control, HashMap slave, ArrayList tableData,ScheduledExecutorService sheduler){
       MainServer=main;
       ControlServer=control;
       SlaveServer=slave;
       TableSyncData=tableData;
       db= new BDService("mySql");
       Sheduler=sheduler;
   }

   public ArrayList getLog(){
       return log;
   }
   /**
    * Запись в лог: буфер класса + консоль + живой веб-лог (SyncLogHub)
    * @param mes - сообщение
    */
   private void log_text(String mes){
       log.add(mes);
       System.out.println(mes);
       SyncLogHub.log(SyncLogHub.MYSQL, mes);
   }
   /**
    * Запись уровня "ошибка": буфер класса + консоль + живой веб-лог
    * (уровень error - строка подсвечивается красным в панели).
    */
   private void log_error(String mes){
       log.add(mes);
       System.err.println(mes);
       SyncLogHub.logError(SyncLogHub.MYSQL, mes);
   }
   /**
    * Запись уровня "предупреждение": буфер класса + консоль + живой веб-лог.
    */
   private void log_warn(String mes){
       log.add(mes);
       System.out.println(mes);
       SyncLogHub.logWarn(SyncLogHub.MYSQL, mes);
   }
   /**
    * Письмо-предупреждение в ящик main_warning почтового сервера
    * (маршрутизация как в MailBoxes: категория warning). Сбой отправки
    * не влияет на синхронизацию - фиксируется в консоли.
    * @param subject тема письма / строка лога
    * @param detail подробности
    */
   private void warnMail(String subject, String detail){
       try {
           Mail mm = new Mail();
           boolean sent = mm.sendText(null, MailBoxes.getAddress(MailBoxes.BOX_MAIN_WARNING),
                   NPK2ServerConstants.EMAIL, subject,
                   (detail == null || detail.isEmpty() ? subject : subject + "\n\n" + detail));
           if (!sent && Mail.getLastError() != null && !Mail.getLastError().isEmpty()){
               System.err.println("DB_SYNC_SERVER: не отправлено предупреждение на почту (" + Mail.getLastError() + ")");
           }
       } catch (Throwable t) {
           // почта недоступна - синхронизация продолжается, предупреждение уже в логах
           System.err.println("DB_SYNC_SERVER: ошибка отправки предупреждения на почту: " + t.toString());
       }
   }
   public void setStatus(String Status){
       db.setServerSyncStatus(ControlServer, SlaveServer, Status);
   }
   public String getStatus(){
       return db.getServerSyncStatus(ControlServer, SlaveServer);
   }
//****************************************************************RUN*******************************************************
    @Override
    public void run() {
    if (getStatus().equals("Run")){
       int tableIndex=0;          // номер текущей таблицы (для диагностики места сбоя)
       int syncErrors=0;          // счётчик ошибок за проход (для итогового письма)
       int totalTables=TableSyncData.size();
       String stopTable=null;     // таблица, на которой цикл прервался исключением
       try {
           Iterator it=TableSyncData.iterator();
           NoTableData =  new ArrayList();
//***********************************************************************************************
//Устанавливаем статус синхронизации
//*******************************************************************************************
log= new ArrayList();
long start=System.currentTimeMillis();
log_text("Запущена сихронизация IP "+ SlaveServer.get("IP").toString());
log_text("Таблиц к синхронизации: "+String.valueOf(totalTables));
SyncProgress.start(SyncLogHub.MYSQL, "репликация", "запуск для "+SlaveServer.get("IP").toString());
db.setServerWorkStatus(ControlServer, SlaveServer, true);
ArrayList TableNames = null;

try {
    TableNames= db.getTablesNames(SlaveServer); // Получаем список таблиц на сервере
} catch (SQLException ex) {
    // УСИЛЕНО: раньше исключение только в журнал JVM - в живом логе и веб-
    // интерфейсе это выглядело как молчаливое завершение после пары таблиц
    log_error("ОШИБКА чтения списка таблиц сервера "+SlaveServer.get("IP").toString()+": "+ex.toString());
    Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, ex);
}
// ДОБАВЛЕНО: защита от нечитаемого списка таблиц (раньше - NPE на log.addAll)
if (TableNames==null){
    log_text("ОШИБКА: не удалось получить список таблиц сервера "+SlaveServer.get("IP").toString()+" - цикл синхронизации прерван");
    db.setServerWorkStatus(ControlServer, SlaveServer, false);
    SyncProgress.error(SyncLogHub.MYSQL, "репликация", "не удалось получить список таблиц сервера "+SlaveServer.get("IP").toString());
    warnMail("Синхронизация mySQL прервана: не получен список таблиц сервера "+SlaveServer.get("IP").toString(),
            "Сервер: "+SlaveServer.get("IP").toString()+"\nОшибка чтения списка таблиц - цикл синхронизации прерван.\nПроверьте доступность сервера и права пользователя БД.");
    return;
}
log_text("Список таблиц сервера");
log.addAll(TableNames);


//*********************************************************************************************
//Запускаем цикл по всем имеющимся таблицам
//**************************************************************************************
while (it.hasNext()){
    HashMap CurrentTable= (HashMap)it.next();
    String TableName=CurrentTable.get("Table_Name").toString();
    tableIndex++;
    // общий прогресс репликации: по списку таблиц; и текущая таблица отдельно
    SyncProgress.set(SyncLogHub.MYSQL, "репликация", totalTables>0?(tableIndex-1)*100/totalTables:0,
            "таблица "+TableName+" ("+String.valueOf(tableIndex)+"/"+String.valueOf(totalTables)+")");
    SyncProgress.set(SyncLogHub.MYSQL, TableName, 3, "проверка статуса синхронизации");
    log_text("["+String.valueOf(tableIndex)+"/"+String.valueOf(totalTables)+"] Проверка статуса синхронизации таблицы ["+TableName+"]");
    boolean isTableExist=false;
    if (TableNames.contains(TableName)){
        isTableExist=true;
    }
    else if(TableNames.contains(TableName.toLowerCase())){
        TableName=CurrentTable.get("Table_Name").toString().toLowerCase();
        isTableExist=true;
    }
    else {   
        // ИЗМЕНЕНО (22.12.2026, по требованию): отсутствующая на slave таблица
        // создается по скрипту create из реестра sql_db_tables (имя БД
        // совпадает с основным сервером). Имя НЕ приводится к нижнему регистру:
        // таблица создается с исходным именем, а на Linux MySQL имена таблиц
        // чувствительны к регистру - приведение ломало последующие запросы
        if (db.CreateTableIfNotExist(TableName,SlaveServer,"sql_db_tables")){
          log_text("Создана Таблица ["+TableName+"] ");  
          isTableExist=true;
        }
        else {
           log_error("ОШИБКА Таблица ["+TableName+"] отсутствует на сервере "+SlaveServer.get("IP").toString()+" и не создана - пропущена"); 
        }
        
    }
    if(isTableExist){
        String ServerNumber="1";
        try {
            CurrentTable=db.TestTable(CurrentTable.get("Table_Name").toString(),SlaveServer, MainServer, ControlServer);// Проверяем состояние синхронизации таблицы
            // ИЗМЕНЕНО (22.12.2026, по требованию): номер сервера определяется
            // по результату TestTable (в нем уже закреплен Server1..3_Name).
            // Раньше поиск шел по TableName, который мог быть приведен к нижнему
            // регистру и не находился в bd_sync_tables - таблица пропускалась
            // с "не привязана к серверу", а результаты проверки не сохранялись
            ServerNumber=db.getSlaveServerN(CurrentTable, SlaveServer);
        } catch (SQLException ex) {
            // УСИЛЕНО: раньше исключение глушилось (только журнал JVM) -
            // CurrentTable оставался без статуса и таблица молча пропускалась
            log_error("ОШИБКА проверки статуса таблицы ["+TableName+"]: "+ex.toString()+" - таблица пропущена");
            syncErrors++;
            Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, ex);
            continue;
        }
        // ДОБАВЛЕНО: таблица не привязана к этому Slave в bd_sync_tables -
        // раньше дальше было NPE ("Servernull_Sync_Status")
        if (ServerNumber==null || CurrentTable==null || CurrentTable.isEmpty()
                || CurrentTable.get("Server"+ServerNumber+"_Sync_Status")==null
                || CurrentTable.get("SyncType")==null){
            log_warn("ВНИМАНИЕ Таблица ["+TableName+"] не привязана к серверу "+SlaveServer.get("IP").toString()+" в bd_sync_tables - пропущена");
            continue;
        }
        log_text("Статус синхронизации таблицы ["+TableName+"] "+CurrentTable.get("Server"+ServerNumber+"_Sync_Status").toString()+" %");
        log_text("Число строк таблицы ["+TableName+"] "+CurrentTable.get("Row_Count").toString());
        double SyncStatus;
        try {
            SyncStatus=Double.valueOf(CurrentTable.get("Server"+ServerNumber+"_Sync_Status").toString());
        } catch (NumberFormatException ex) {
            log_error("ОШИБКА статуса синхронизации таблицы ["+TableName+"] ("+CurrentTable.get("Server"+ServerNumber+"_Sync_Status").toString()+") - пропущена: "+ex.toString());
            syncErrors++;
            continue;
        }
        Table ttt = new Table();
        ttt.print_table_Status(CurrentTable, ServerNumber);
        if (SyncStatus<100 || SyncStatus>100 || CurrentTable.get("Force").toString().equals("1")) {
            // Флаг Force - разовый: сбрасываем ДО запуска, чтобы таблица не
            // синхронизировалась на каждом проходе таймера (раньше флаг
            // оставался равным 1 навсегда). Если строка не успеет
            // синхронизироваться, обычное условие SyncStatus<100 снова
            // запустит синхронизацию на следующем проходе.
            if (CurrentTable.get("Force").toString().equals("1")) {
                db.setTableForce(ControlServer, TableName, false);
                log_text("Таблица ["+TableName+"] принудительная синхронизация (Force=1, флаг сброшен)");
            }
            int count=0;
            //************************************************************************************************
            //Проверяем свободна ли текущая таблица и если нет ждем с интревалом в 20 сек. но не более 5 минут пока освободится
            //**************************************************************************************************************      
            while (CurrentTable.get("Work")!=null && CurrentTable.get("Work").toString().equals("1") & count< 10){
                try {
                    log_warn("ВНИМАНИЕ Таблица ["+TableName+"] занята (Work=1), ожидание 20 сек (попытка "+String.valueOf(count+1)+" из 10)");
                    Thread.sleep(20000);
                    CurrentTable.put("Work",db.getSyncTableStatus(ControlServer, TableName));
                } catch (InterruptedException ex) {
                    Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, ex);
                }
                count++;
            }
            if (count>=10 && CurrentTable.get("Work")!=null && CurrentTable.get("Work").toString().equals("1")){
                // УСИЛЕНО: раньше после 5 минут ожидания таблица молча
                // пропускалась - в логе не было ни слова, почему
                log_error("ОШИБКА Таблица ["+TableName+"] занята другим процессом более 5 минут (Work=1) - синхронизация таблицы пропущена");
                syncErrors++;
                SyncProgress.error(SyncLogHub.MYSQL, TableName, "таблица занята (Work=1) более 5 минут - пропущена");
                continue;
            }
            ArrayList temp_log;
            //******************************************************************************************************************
            //Запускаем синхронизацию в зависимости от установленного типа
            //******************************************************************************************************************
            String SyncType=CurrentTable.get("SyncType").toString();
            log_text("Запуск синхронизации таблицы ["+TableName+"] тип "+SyncType);
            SyncProgress.set(SyncLogHub.MYSQL, TableName, 10, "синхронизация "+SyncType);
            switch (SyncType){
                case ("FULL"):
                    temp_log=db.makeFullSync(MainServer, ControlServer, SlaveServer, CurrentTable, TableName);
                    log.addAll(temp_log);
                    
                    break;
                case ("AddRows"):
                    temp_log=db.makeAddRows(MainServer, ControlServer, SlaveServer, CurrentTable, TableName);
                    log.addAll(temp_log);
                    
                    break;
                case ("AddRowsIndex"):
                    temp_log=db.makeAddRowsIndex(MainServer, ControlServer, SlaveServer, CurrentTable, TableName);
                    log.addAll(temp_log);
                    ;
                    break;
                case ("BLOB"):
                    temp_log=db.makeBlob(MainServer, ControlServer, SlaveServer, CurrentTable, TableName);
                    log.addAll(temp_log);
                    
                    
                    break;
                case ("Record"):
                    temp_log=db.makeRecord(MainServer, ControlServer, SlaveServer, CurrentTable, TableName);
                    log.addAll(temp_log);
                    break;
                 case ("RecordIndex"):
                    temp_log=db.makeRecordIndex(MainServer, ControlServer, SlaveServer, CurrentTable, TableName,1000);
                    log.addAll(temp_log);
                    break;
                default:
                    // УСИЛЕНО: неизвестный тип (например, вручную исправленный в
                    // bd_sync_tables) раньше молча пропускался без синхронизации
                    log_error("ОШИБКА неизвестный тип синхронизации ["+SyncType+"] таблицы ["+TableName+"] - таблица пропущена (допустимо: FULL, AddRows, AddRowsIndex, BLOB, Record, RecordIndex)");
                    syncErrors++;
                    SyncProgress.error(SyncLogHub.MYSQL, TableName, "неизвестный тип синхронизации "+SyncType);
                    continue;
            }
            // УСИЛЕНО: методы синхронизации при сбое возвращают null -
            // раньше addAll(null) кидал NPE и ВЕСЬ цикл обрывался на текущей
            // таблице без единого сообщения (выглядело как "остановился на 3 таблице")
            if (temp_log==null){
                log_error("ОШИБКА синхронизации таблицы ["+TableName+"] (тип "+SyncType+") - метод вернул пустой лог, таблица не синхронизирована");
                syncErrors++;
                SyncProgress.error(SyncLogHub.MYSQL, TableName, "сбой синхронизации (тип "+SyncType+")");
                continue;
            }
            log_text("Завершена синхронизация таблицы ["+TableName+"] тип "+SyncType);
            SyncProgress.done(SyncLogHub.MYSQL, TableName);

        }
        else{
            log_text("Таблица ["+TableName+"] Синхронизированна");
            SyncProgress.done(SyncLogHub.MYSQL, TableName);
        }
    }
    else {
        log_warn("ВНИМАНИЕ Таблица ["+TableName+"] отсутствует на сервере "+SlaveServer.get("IP").toString()+" - внесена в список отсутствующих");
        NoTableData.add(TableName);
    }
}
db.setServerWorkStatus(ControlServer, SlaveServer, false);
long stop=System.currentTimeMillis()-start;
SyncProgress.set(SyncLogHub.MYSQL, "репликация", 100, "завершено за "+String.valueOf(stop/1000)+" сек");
SyncProgress.done(SyncLogHub.MYSQL, "репликация");
String server_status=db.getServerSyncStatusValue(ControlServer, SlaveServer);
db.setServerSyncData(ControlServer, SlaveServer, server_status, String.valueOf(stop));
log_text("Цикл синхронизации IP "+SlaveServer.get("IP").toString()+" завершён: таблиц "+String.valueOf(totalTables)
        +", ошибок "+String.valueOf(syncErrors)+", длительность "+String.valueOf(stop)+" мс");
Loging.DB_LOG(MainServer, ControlServer,"Синхронизация mySQL IP "+SlaveServer.get("IP").toString(), SplitString.ArrayToString(getLog(), "\n"));
// УСИЛЕНО: сводное письмо в main_warning, если за проход были ошибки или
// отсутствующие таблицы - раньше о единичных сбоях таблиц узнавали только
// разбирая детальный журнал
if (syncErrors>0 || !NoTableData.isEmpty()){
    StringBuilder warn=new StringBuilder();
    warn.append("Синхронизация mySQL сервера ").append(SlaveServer.get("IP").toString())
        .append(" завершена с проблемами: обработано таблиц ").append(totalTables)
        .append(", ошибок ").append(syncErrors);
    if (!NoTableData.isEmpty()){
        warn.append(", отсутствуют на сервере (").append(NoTableData.size()).append("): ");
        warn.append(StringUtils.join(NoTableData.iterator(), ", "));
    }
    warn.append(". Длительность ").append(stop).append(" мс. Детали - в живом логе и журнале db_sync_log.");
    log_warn(warn.toString());
    warnMail(warn.toString(), SplitString.ArrayToString(getLog(), "\n"));
}
//*****************************************Печать списка отстуствующих таблиц)******************************
System.out.println("Отсутсвующие на сервере  таблицы "+SlaveServer.get("IP").toString());
TableList tl = new TableList(2, "#", "Название").sortBy(0).withUnicode(false);
int count=0;
    for (Object row:NoTableData){
        String temp = row.toString();
        tl.addRow(String.valueOf(count),temp);
        count++;
        
    }
tl.print();
//**************************************************************************************************************
       } catch (SQLException ex) {
           // УСИЛЕНО: раньше исключение всего цикла уходило только в журнал
           // JVM - в живом логе веб-интерфейса процесс просто "замолкал"
           stopTable="таблица #"+String.valueOf(tableIndex)+" из "+String.valueOf(totalTables);
           String mes="ОШИБКА цикл синхронизации IP "+SlaveServer.get("IP").toString()+" прерван ("+stopTable+"): "+ex.toString();
           if (log==null){ log=new ArrayList(); }
           log_error(mes);
           SyncProgress.error(SyncLogHub.MYSQL, "репликация", "цикл прерван на "+stopTable+": "+ex.toString());
           db.setServerWorkStatus(ControlServer, SlaveServer, false);
           warnMail("Синхронизация mySQL прервана: "+SlaveServer.get("IP").toString(), mes);
           Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, ex);
       }
       catch (Throwable th) {
           // УСИЛЕНО: любые непредвиденные ошибки (NPE и т.п.) тоже не должны
           // глушиться - это и есть источник "остановился без комментариев"
           stopTable="таблица #"+String.valueOf(tableIndex)+" из "+String.valueOf(totalTables);
           String mes="КРИТИЧЕСКАЯ ОШИБКА цикл синхронизации IP "+SlaveServer.get("IP").toString()+" прерван ("+stopTable+"): "+th.toString();
           if (log==null){ log=new ArrayList(); }
           log_error(mes);
           SyncProgress.error(SyncLogHub.MYSQL, "репликация", "цикл прерван на "+stopTable+": "+th.toString());
           try { db.setServerWorkStatus(ControlServer, SlaveServer, false); } catch (Throwable ignore) {}
           warnMail("Синхронизация mySQL прервана: "+SlaveServer.get("IP").toString(), mes);
           Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, th);
       }
    }
    else {
        // ИСПРАВЛЕНО (утечка потоков/CPU): awaitTermination(30 c) внутри потока
        // самого планировщика не завершал его после «остановки» - поток жил и
        // продолжал тикать. Теперь просто shutdown(): новых запусков нет.
        try {
                Loging.MS_DB_LOG(MainServer, ControlServer, "Остановка синхронизации Сервер IP "+SlaveServer.get("IP").toString() , StringUtils.join(getLog(), "\n"));
                Sheduler.shutdown();
            } catch (Throwable ex) {
                Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, ex);
            }
    }
    }
   
    
}
