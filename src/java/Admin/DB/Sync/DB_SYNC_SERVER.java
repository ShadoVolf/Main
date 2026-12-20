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
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.commons.lang.StringUtils;
import servlets.service.Loging;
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
       try {
           Iterator it=TableSyncData.iterator();
           NoTableData =  new ArrayList();
//***********************************************************************************************
//Устанавливаем статус синхронизации
//*******************************************************************************************
log= new ArrayList();
long start=System.currentTimeMillis();
log_text("Запущена сихронизация IP "+ SlaveServer.get("IP").toString());
SyncProgress.start(SyncLogHub.MYSQL, "репликация", "запуск для "+SlaveServer.get("IP").toString());
db.setServerWorkStatus(ControlServer, SlaveServer, true);
ArrayList TableNames = null;

try {
    TableNames= db.getTablesNames(SlaveServer); // Получаем список таблиц на сервере
} catch (SQLException ex) {
    Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, ex);
}
// ДОБАВЛЕНО: защита от нечитаемого списка таблиц (раньше - NPE на log.addAll)
if (TableNames==null){
    log_text("ОШИБКА: не удалось получить список таблиц сервера "+SlaveServer.get("IP").toString()+" - цикл синхронизации прерван");
    db.setServerWorkStatus(ControlServer, SlaveServer, false);
    SyncProgress.error(SyncLogHub.MYSQL, "репликация", "не удалось получить список таблиц сервера "+SlaveServer.get("IP").toString());
    return;
}
log_text("Список таблиц сервера");
log.addAll(TableNames);


//*********************************************************************************************
//Запускаем цикл по всем имеющимся таблицам
//**************************************************************************************
int totalTables=TableSyncData.size();
int tableIndex=0;
while (it.hasNext()){
    HashMap CurrentTable= (HashMap)it.next();
    String TableName=CurrentTable.get("Table_Name").toString();
    tableIndex++;
    // общий прогресс репликации: по списку таблиц; и текущая таблица отдельно
    SyncProgress.set(SyncLogHub.MYSQL, "репликация", totalTables>0?(tableIndex-1)*100/totalTables:0,
            "таблица "+TableName+" ("+String.valueOf(tableIndex)+"/"+String.valueOf(totalTables)+")");
    SyncProgress.set(SyncLogHub.MYSQL, TableName, 3, "проверка статуса синхронизации");
    log_text("Проверка статуса синхронизации таблицы ["+TableName+"]");
    boolean isTableExist=false;
    if (TableNames.contains(TableName)){
        isTableExist=true;
    }
    else if(TableNames.contains(TableName.toLowerCase())){
        TableName=CurrentTable.get("Table_Name").toString().toLowerCase();
        isTableExist=true;
    }
    else {   
        if (db.CreateTableIfNotExist(TableName,SlaveServer,"sql_db_tables")){
          log_text("Создана Таблица ["+TableName+"] ");  
          TableName=CurrentTable.get("Table_Name").toString().toLowerCase();
          isTableExist=true;
        }
        else {
           log_text("ОШИБКА Таблица ["+TableName+"] отсутствует на сервере!!!!"); 
        }
        
    }
    if(isTableExist){
        String ServerNumber="1";
        try {
            CurrentTable=db.TestTable(CurrentTable.get("Table_Name").toString(),SlaveServer, MainServer, ControlServer);// Проверяем состояние синхронизации таблицы
            ServerNumber=db.getSlaveServerN(TableName, SlaveServer, ControlServer);
        } catch (SQLException ex) {
            Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, ex);
        }
        // ДОБАВЛЕНО: таблица не привязана к этому Slave в bd_sync_tables -
        // раньше дальше было NPE ("Servernull_Sync_Status")
        if (ServerNumber==null || CurrentTable==null || CurrentTable.isEmpty()
                || CurrentTable.get("Server"+ServerNumber+"_Sync_Status")==null
                || CurrentTable.get("SyncType")==null){
            log_text("Таблица ["+TableName+"] не привязана к серверу "+SlaveServer.get("IP").toString()+" в bd_sync_tables - пропущена");
            continue;
        }
        log_text("Статус синхронизации таблицы ["+TableName+"] "+CurrentTable.get("Server"+ServerNumber+"_Sync_Status").toString()+" %");
        log_text("Число строк таблицы ["+TableName+"] "+CurrentTable.get("Row_Count").toString());
        double SyncStatus;
        try {
            SyncStatus=Double.valueOf(CurrentTable.get("Server"+ServerNumber+"_Sync_Status").toString());
        } catch (NumberFormatException ex) {
            log_text("ОШИБКА статуса синхронизации таблицы ["+TableName+"] - пропущена: "+ex.toString());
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
                    Thread.sleep(20000);
                    CurrentTable.put("Work",db.getSyncTableStatus(ControlServer, TableName));
                    log_text("Ожидание таблицы 20 сек"+TableName);
                } catch (InterruptedException ex) {
                    Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, ex);
                }
                count++;
            }
            ArrayList temp_log;
            //******************************************************************************************************************
            //Запускаем синхронизацию в зависимости от установленного типа
            //******************************************************************************************************************
            SyncProgress.set(SyncLogHub.MYSQL, TableName, 10, "синхронизация "+CurrentTable.get("SyncType").toString());
            switch (CurrentTable.get("SyncType").toString()){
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
            }
            SyncProgress.done(SyncLogHub.MYSQL, TableName);

        }
        else{
            log_text("Таблица ["+TableName+"] Синхронизированна");
            SyncProgress.done(SyncLogHub.MYSQL, TableName);
        }
    }
    else {
        log_text("Таблица "+TableName+" Отсуствует на сервере "+SlaveServer.get("IP").toString());
        NoTableData.add(TableName);
    }
}
db.setServerWorkStatus(ControlServer, SlaveServer, false);
long stop=System.currentTimeMillis()-start;
SyncProgress.done(SyncLogHub.MYSQL, "репликация");
String server_status=db.getServerSyncStatusValue(ControlServer, SlaveServer);
db.setServerSyncData(ControlServer, SlaveServer, server_status, String.valueOf(stop));
Loging.DB_LOG(MainServer, ControlServer,"Синхронизация mySQL IP "+SlaveServer.get("IP").toString(), SplitString.ArrayToString(getLog(), "\n"));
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
           Logger.getLogger(DB_SYNC_SERVER.class.getName()).log(Level.SEVERE, null, ex);
       }
    }
    else {
        try {
                Loging.MS_DB_LOG(MainServer, ControlServer, "Остановка синхронизации Сервер IP "+SlaveServer.get("IP").toString() , StringUtils.join(getLog(), "\n"));
                Sheduler.awaitTermination(30, TimeUnit.SECONDS);
                Sheduler.shutdown();
            } catch (InterruptedException ex) {
                Logger.getLogger(LotsRKSyncRun.class.getName()).log(Level.SEVERE, null, ex);
            }
    }
    }
   
    
}
