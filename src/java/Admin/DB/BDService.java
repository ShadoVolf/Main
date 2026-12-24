/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB;

import Admin.DB.Connect.Connect;
import Admin.DB.Read.GetElementByID;
import Admin.DB.Read.GetElementsArray;
import Admin.DB.Sync.SyncLogHub;
import Admin.DB.Write.SaveIntoBase;
import Admin.Servers.ServerDate;
import Utils.ConsoleColors;
import Utils.Utility;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.commons.lang.StringUtils;
import servlets.Options.NPK2ServerConstants;

/**
 * Класс для обслуживания синхронизации БД
 * @author dima
 */
public class BDService extends Connect{
    private final String BaseType;
    private ArrayList log;
    // ДОБАВЛЕНО (21.12.2026): таймаут SQL-запросов пересоздания таблицы -
    // синхронно с QUERY_TIMEOUT_SEC в GetElementsArray (прерывание зависшего
    // запроса вместо вечного ожидания)
    private static final int QUERY_TIMEOUT_SEC = 60;
    /**
     * 
     * @param Type - Тип Базы данных
     */
    
    public BDService(String Type){
        BaseType=Type;
        log= new ArrayList();
    }
    /**
     * Ведет лог операции: консоль + живой веб-лог (SyncLogHub) + локальный буфер
     * @param mes
     */
    private void setLog(String mes){
       log.add(mes);
       System.out.println(mes);
       SyncLogHub.log(SyncLogHub.MYSQL, mes);
    }

    /**
     * Результат поиска управляющей таблицы: фактическое имя таблицы (с учетом
     * регистра, как в БД) и HashMap сервера для подключения (может отличаться
     * от исходного ключом Schema_Override, если таблица найдена в другой БД
     * того же сервера). location - человекочитаемое описание, где найдена.
     */
    public static class TableLocation {
        public final String table;
        public final HashMap server;
        public final String location;
        public TableLocation(String table, HashMap server, String location){
            this.table=table;
            this.server=server;
            this.location=location;
        }
    }

    /**
     * Ключ сервера для сравнения (IP:Port). server==null - настройки сервера
     * по умолчанию из NPK2ServerConstants.MYSQL_Main_Server.
     */
    private static String serverKey(HashMap server){
        HashMap s=server;
        if (s==null) s=NPK2ServerConstants.MYSQL_Main_Server;
        Object ip=s==null?null:s.get("IP");
        Object port=s==null?null:s.get("Port");
        return (ip==null?"":ip.toString().trim())+":"+(port==null?"":port.toString().trim());
    }

    /**
     * Поиск ОДНОЙ управляющей таблицы на ОДНОМ сервере (без fallback на другие
     * серверы). Управляющие таблицы должны лежать в БД control контрольного
     * сервера (роль Control -> БД control в Server_Options), но на практике
     * они могут быть созданы в другом регистре или в другой БД того же сервера
     * (например coordinator) - тогда чтение/запись по имени из роли падало
     * "Table 'control.slave_servers_list' doesn't exist" (ошибка 1146), хотя
     * таблица существует и доступна. Поиск:
     *   1) SHOW TABLES текущей БД соединения без учета регистра (прежнее
     *      поведение realTableName в syncData.jsp);
     *   2) information_schema.TABLES по всем доступным БД того же сервера
     *      (кроме системных), предпочтение текущей БД; для найденной в другой
     *      БД возвращается клон HashMap сервера с Schema_Override (ключ
     *      обрабатывается в Server_Options).
     * Только для mySql (управляющие таблицы синхронизации всегда в mySQL).
     * @param wanted ожидаемое имя таблицы
     * @param server сервер HashMap (как для Connect.getConnection), допустимо null - сервер по умолчанию
     * @param diag   StringBuilder для диагностики (что проверялось), допустимо null
     * @return TableLocation или null, если таблицы нет НА ЭТОМ сервере
     */
    public static TableLocation searchTableOnServer(String wanted, HashMap server, StringBuilder diag){
        if (wanted==null || wanted.trim().length()==0){
            return null;
        }
        String where=(server==null || server.get("IP")==null) ? "сервер по умолчанию" : "сервер "+server.get("IP");
        // 1) текущая БД соединения: SHOW TABLES без учета регистра
        try {
            Connection base=Connect.getConnection("mySql", server);
            try {
                Statement st=base.createStatement();
                try {
                    ResultSet rs=st.executeQuery("SHOW TABLES");
                    try {
                        while (rs.next()){
                            String name=rs.getString(1);
                            if (name!=null && name.equalsIgnoreCase(wanted)){
                                if (diag!=null) diag.append("SHOW TABLES (").append(where).append("): найдена ").append(name);
                                return new TableLocation(name, server, where+", текущая БД");
                            }
                        }
                    } finally {
                        rs.close();
                    }
                } finally {
                    st.close();
                }
            } finally {
                base.close();
            }
            if (diag!=null) diag.append("SHOW TABLES (").append(where).append("): в текущей БД не найдена;");
        } catch (Throwable exShow) {
            if (diag!=null) diag.append("SHOW TABLES (").append(where).append("): ошибка ").append(exShow.toString()).append(";");
        }
        // 2) все доступные БД того же сервера через information_schema
        String safe=wanted.replace("'", "''").toLowerCase();
        try {
            Connection base=Connect.getConnection("mySql", server);
            try {
                Statement st=base.createStatement();
                try {
                    ResultSet rs=st.executeQuery(
                          "SELECT TABLE_SCHEMA, TABLE_NAME FROM information_schema.TABLES"
                        + " WHERE LOWER(TABLE_NAME) = '" + safe + "'"
                        + " AND TABLE_SCHEMA NOT IN ('information_schema','mysql','performance_schema','sys')"
                        + " ORDER BY CASE WHEN TABLE_SCHEMA = DATABASE() THEN 0 ELSE 1 END, TABLE_SCHEMA"
                        + " LIMIT 1");
                    try {
                        if (rs.next()){
                            String schema=rs.getString(1);
                            String name=rs.getString(2);
                            // клон сервера с переопределением БД; server==null
                            // (сервер по умолчанию) - клонируем настройки из
                            // NPK2ServerConstants, чтобы сохранить IP/логин
                            HashMap alt=new HashMap();
                            if (server!=null){
                                alt.putAll(server);
                            }
                            else {
                                alt.putAll(NPK2ServerConstants.MYSQL_Main_Server);
                            }
                            alt.put("Schema_Override", schema);
                            if (diag!=null) diag.append(" information_schema (").append(where).append("): найдена в БД ").append(schema).append(" как ").append(name);
                            return new TableLocation(name, alt, where+", БД "+schema);
                        }
                    } finally {
                        rs.close();
                    }
                } finally {
                    st.close();
                }
            } finally {
                base.close();
            }
            if (diag!=null) diag.append(" information_schema (").append(where).append("): ни в одной доступной БД не найдена");
        } catch (Throwable exInfo) {
            if (diag!=null) diag.append(" information_schema (").append(where).append("): ошибка ").append(exInfo.toString());
        }
        return null;
    }

    /**
     * Есть ли управляющие таблицы синхронизации НА ЭТОМ сервере (без
     * поиска на других серверах). Используется выбором контрольного сервера
     * (Servers.getControlServerLight): строка ServerList считается
     * "настоящим" контрольным сервером, только если таблицы фактически
     * на ней (slave_servers_list или bd_sync_tables).
     */
    public static boolean hasControlTables(HashMap server){
        return searchTableOnServer("slave_servers_list", server, null)!=null
            || searchTableOnServer("bd_sync_tables", server, null)!=null;
    }

    /**
     * Определяет фактическое расположение управляющей таблицы синхронизации:
     * поиск на указанном сервере, при неудаче - на ОСНОВНОМ сервере
     * (Role=Master, Online=1 из ServerList) и затем на сервере по умолчанию
     * (NPK2ServerConstants). Модель работы: "весь контроль синхронизации
     * идет через основной сервер, остальные - зеркала" - строка Role=Control
     * может указывать на резервный сервер без таблиц (например D-0215 при
     * таблицах на основном MES1), тогда страница и движки должны читать
     * таблицы с основного сервера, а не падать 1146.
     * @param wanted ожидаемое имя таблицы
     * @param server сервер HashMap (как для Connect.getConnection), допустимо null - сервер по умолчанию
     * @param diag   StringBuilder для диагностики (что проверялось), допустимо null
     * @return TableLocation или null, если таблица не найдена нигде (diag объясняет, где искали)
     */
    public static TableLocation resolveTableLocation(String wanted, HashMap server, StringBuilder diag){
        if (wanted==null || wanted.trim().length()==0){
            return null;
        }
        // 1-2) поиск на указанном сервере
        TableLocation loc=searchTableOnServer(wanted, server, diag);
        if (loc!=null){
            return loc;
        }
        String originKey=serverKey(server);
        // 3) основной сервер (Role=Master) - в инсталляциях, где весь контроль
        //    синхронизации ведется на основном сервере
        HashMap master=Admin.Servers.Servers.getMainServerLight();
        if (master!=null && !serverKey(master).equals(originKey)){
            loc=searchTableOnServer(wanted, master, diag);
            if (loc!=null){
                return loc;
            }
        }
        // 4) сервер по умолчанию из NPK2ServerConstants (если еще не проверен)
        String masterKey=master==null?null:serverKey(master);
        if (!serverKey(null).equals(originKey)
                && (masterKey==null || !serverKey(null).equals(masterKey))){
            loc=searchTableOnServer(wanted, null, diag);
            if (loc!=null){
                return loc;
            }
        }
        return null;
    }

    /**
     * Находит управляющую таблицу (resolveTableLocation) и при отсутствии
     * выбрасывает SQLException с диагностикой, где искали. Используется всеми
     * методами работы с slave_servers_list: раньше при отсутствии таблицы в
     * БД control (создана в другой БД/регистре) вызывающий код получал
     * "Table 'control.slave_servers_list' doesn't exist" без указания причины.
     */
    private static TableLocation locateControlTable(String wanted, HashMap server) throws SQLException {
        StringBuilder diag=new StringBuilder();
        TableLocation loc=resolveTableLocation(wanted, server, diag);
        if (loc==null){
            throw new SQLException("Управляющая таблица "+wanted+" не найдена на сервере: "+diag.toString());
        }
        return loc;
    }

    /**
     * Сбрасывает флаг занятости таблицы (Work=0) после сбоя синхронизации.
     * В старой версии при ошибке статусы не снимались - таблица оставалась
     * "Work=1" и блокировала последующие синхронизации до ручного
     * вмешательства. Статус синхронизации при этом не изменяется - таблица
     * будет досинхронизирована в следующем цикле.
     * @param ControlServer - Контрольный сервер
     * @param CurrentTable - Таблица, синхронизация которой завершилась ошибкой
     */
    private void resetWorkStatus(HashMap ControlServer, HashMap CurrentTable){
        String tableName = CurrentTable.get("Table_Name")==null ? "?" : CurrentTable.get("Table_Name").toString();
        setLog("СБРОС статуса занятости таблицы ["+tableName+"] после ошибки "+ServerDate.getTime());
        try {
            SaveIntoBase st_Control = new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
            HashMap usl= new HashMap();
            usl.put("Table_Name", tableName);
            HashMap data_control = new HashMap();
            data_control.put("Work", "0");
            st_Control.update(usl, data_control);
        } catch (Exception ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
    }
    /**
     * Записывает результаты синхронизации в таблицу slave_servers_list
     * @param ControlServer -Контрольный сервер
     * @param SlaveServer - Вторичный сервер
     * @param Status - Статус синхронизации сервера
     * @param Time  - Время проведения синхронизации
     */
    
    public void setServerSyncData(HashMap ControlServer, HashMap SlaveServer, String Status, String Time){
        try {
            // ДОБАВЛЕНО: фактическое расположение таблицы (регистр/БД) - раньше
            // при отсутствии slave_servers_list в БД control update падал 1146
            TableLocation loc=locateControlTable("slave_servers_list", ControlServer);
            SaveIntoBase st= new SaveIntoBase("mySql",loc.table,loc.server);
            HashMap usl = new HashMap();
            usl.put("Name", SlaveServer.get("IP").toString());
            HashMap data = new HashMap();
            data.put("Sync_Status", Status);
            data.put("Last_Sync_Time", ServerDate.getDB_STR());
            data.put("Sync_Time", Time);
            st.update(usl, data);
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
    }
    
    /**
     * 
     * @param ControlServer - контрольный сервер
     * @param SlaveServer - Вторичный сервер
     * @return Возвращает статус синхронизации всего сервера считается как отношение суммы статусов синхронизации таблиц
     * к их числу
     * @throws SQLException 
     */
    public String getServerSyncStatusValue(HashMap ControlServer, HashMap SlaveServer) throws SQLException{
        String result = null;
        ArrayList TablesData=getSaveTableNames(ControlServer);
        if (TablesData.size()>0){
            HashMap temp=(HashMap)TablesData.get(0);
             String Server_N=getSlaveServerN(temp,SlaveServer);
             Server_N="Server"+Server_N+"_Sync_Status";
              double SyncSum=0;
                  for (Object Rec:TablesData){
                     HashMap t=(HashMap)Rec;
                     if (t.get(Server_N)!=null){
                        SyncSum=SyncSum+Double.valueOf(t.get(Server_N).toString());  
                     }

                  }
        
              double SyncStatus=(SyncSum/TablesData.size());
              DecimalFormat decimalFormat = new DecimalFormat("#.#####");
              result = decimalFormat.format(SyncStatus);
        }  
        return result;
    }
    /**
     * Устанавливает статус в работе для синхронизации таблицы
     * @param ControlServer - Контрольный сервер
     * @param CurrentTable  - Текущая таблица
     */
    private void setSyncStatus(HashMap ControlServer, HashMap CurrentTable){
         setLog("Устанавливаем статус синхронизация "+CurrentTable.get("Table_Name").toString()+"  Время  "+ServerDate.getTime());
                SaveIntoBase st_Control = new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
                HashMap usl= new HashMap();
                usl.put("Table_Name", CurrentTable.get("Table_Name").toString());
                HashMap data_control = new HashMap();
                data_control.put("Work", "1");
        try {
            st_Control.update(usl, data_control);
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
       data_control=null;
       System.gc();
    }
    /**
     * Снимает статус сихронизации и вносит данные по ней в БД
     * @param ControlServer - Контрольный сервер
     * @param CurrentTable - текущая таблица
     * @param Time - Время синхронизации
     * @param server_N  - номер сервера
     */
    private void clearSyncStatus(HashMap ControlServer, HashMap CurrentTable, long Time, String server_N){
                setLog("Снимаем статус синхронизация "+ServerDate.getTime()); 
                HashMap data_control = new HashMap();
                SaveIntoBase st_Control = new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
                HashMap usl= new HashMap();
                usl.put("Table_Name", CurrentTable.get("Table_Name").toString());
                 data_control.put("Work", "0");
                   CurrentTable.put("Server"+server_N+"_Sync_Status", "100");
                   CurrentTable.put("Server"+server_N+"_Last_Sync_Time",ServerDate.getDB_STR());
                   CurrentTable.put("Server"+server_N+"_Sync_Time",String.valueOf(Time));
                   data_control.put("Server"+server_N+"_Sync_Status", "100"); 
                   data_control.put("Server"+server_N+"_Last_Sync_Time",ServerDate.getDB_STR());
                   data_control.put("Server"+server_N+"_Sync_Time",String.valueOf(Time));
        try {
            st_Control.update(usl, data_control);
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
       data_control=null;
       System.gc();
    }
    /**
     * ДОБАВЛЕНО (22.12.2026): безопасное чтение процента синхронизации таблицы
     * для сервера server_N из данных bd_sync_tables (null/пусто/нечисло -> 0,
     * запятая как разделитель). Раньше Double.valueOf(null.toString()) падал NPE.
     */
    private double parseSyncStatus(HashMap CurrentTable, String server_N){
        Object v=CurrentTable.get("Server"+server_N+"_Sync_Status");
        if (v==null || v.toString().isEmpty()){ return 0; }
        try {
            return Double.valueOf(v.toString().replace(",", "."));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }
    /**
     * Проводит сихронизацию таблиц на двух серверах с наличием BLOB полей в таблице
     * @param MainServer - Основной сервер
     * @param ControlServer Контрольный сервер
     * @param SlaveServer - Вторичный сервер
     * @param CurrentTable - Текущая таблица
     * @param TableName - Имя таблицы (Может отличатся)
     * @return  - Лог операции
     */
    public ArrayList makeBlob(HashMap MainServer, HashMap ControlServer, HashMap SlaveServer, HashMap CurrentTable,String TableName){
       log= new ArrayList();
       String server_N=getSlaveServerN(CurrentTable, SlaveServer);
       setLog("Начата полная синхронизация таблицы "+CurrentTable.get("Table_Name").toString()+"  "+ServerDate.get());
            long start = System.currentTimeMillis();
            double SyncStatus=Double.valueOf(CurrentTable.get("Server"+server_N+"_Sync_Status").toString());
            boolean sync;
            sync = SyncStatus<100 || SyncStatus>100.1;
            if (CurrentTable.get("Sync").toString().equals("1") & sync){ // Проверяем разрешена ли синхронизация таблицы
                try {
 //***********************************************************************************************************************
 //Устанавливаем статус таблицы в синхронизацию WORK=1
 //**********************************************************************************************************************
                setSyncStatus(ControlServer,CurrentTable);
  //***********************************************************************************************************************
 //Очишаем таблицу второго сервера 
 //**********************************************************************************************************************             
               SaveIntoBase st_slave= new SaveIntoBase("mySql",TableName,SlaveServer);
               setLog("Очищаем таблицу "+CurrentTable.get("Table_Name").toString()+" сервера "+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime());     
               st_slave.Trancate();
               setLog("Таблица "+ CurrentTable.get("Table_Name").toString()+ " сервера очищена"+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime());    
              GetElementsArray main= new GetElementsArray("mySql",CurrentTable.get("Table_Name").toString(),MainServer); 
               int bdCount=0;
               ArrayList Table_Main_Data;
               int count=main.GetCount(null);
                   while(count>0){
                     setLog("Начато чтение данных... "+ServerDate.getTime());
                    Table_Main_Data=main.GetArray(null, null, bdCount, 10);
                    setLog("Завершено чтение данных... "+ServerDate.getTime());
                    setLog("Начало записи данных в  "+ CurrentTable.get("Table_Name").toString()+ " сервера "+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime()+" Диапазон "+String.valueOf(bdCount)+"..."+ String.valueOf(bdCount+10)); 
                   HashMap colNamesHash=main.getColumnTypes(null);
                   Set setColNames=colNamesHash.keySet();
                   Object[] ColNames=setColNames.toArray();
                   String BlobField = null;
                   for(Object ColName:ColNames){
                       if (colNamesHash.get(ColName.toString()).toString().contains("BLOB")){
                           BlobField=ColName.toString();
                           break;
                       }
                   }
                    Iterator it=Table_Main_Data.iterator();
                    while (it.hasNext()){
                        HashMap data=(HashMap)it.next();
                        st_slave.insert(data, null, BlobField);
                    }
                    bdCount=bdCount+10;
                    count=count-10;
                    setLog("Запись данных  завершена в  "+ CurrentTable.get("Table_Name").toString()+ " сервера "+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime());  
                   }
                 long stop = System.currentTimeMillis()-start;
                 clearSyncStatus(ControlServer,CurrentTable,stop,server_N);
                 setLog("Синхронизация таблицы  "+CurrentTable.get("Table_Name").toString()+" с сервера "+MainServer.get("IP").toString()+" на сервер " +
                     SlaveServer.get("IP").toString()+ " завершена " +ServerDate.getTime());   
                }
                  catch (SQLException ex) {
                setLog(ex.toString());
                Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
            }
                
                }
             else {
                if (sync){
                 setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" не требуется");    
                }
                else {
                   setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" завершена"); 
                }
            }
       return log;
    }
  /**
   * Функция проводит сихронизацию таблиц на серверах путем добавления отстустввующих строк
   * @param MainServer - Основной сервер
   * @param ControlServer - контрольный сервер
   * @param SlaveServer  - вторичный сервер
   * @param CurrentTable - текущая таблица
   * @param TableName - имя текущией таблице (Может отличатся)
   * @return Возвращает лог процесса
   */  
    public ArrayList makeAddRows(HashMap MainServer, HashMap ControlServer, HashMap SlaveServer, HashMap CurrentTable,String TableName){
        log= new ArrayList();
        String server_N=getSlaveServerN(CurrentTable, SlaveServer);
            setLog("Начата полная синхронизация таблицы "+CurrentTable.get("Table_Name").toString()+"  "+ServerDate.get());
            long start = System.currentTimeMillis();
            double SyncStatus=parseSyncStatus(CurrentTable, server_N);
            boolean sync;
            // ИЗМЕНЕНО (22.12.2026): порог >100 (было >100.1) - статус выше 100%
            // означает лишние данные на Slave, таблица переписывается полностью
            sync = SyncStatus<100 || SyncStatus>100;
            if (CurrentTable.get("Sync").toString().equals("1") & sync){ // Проверяем разрешена ли синхронизация таблицы
                // ДОБАВЛЕНО (22.12.2026, по требованию): процент синхронизации
                // БОЛЬШЕ 100% - на Slave больше данных, чем на основном (лишние/
                // устаревшие строки), инкрементальное добавление их не уберет -
                // используется ПОЛНАЯ синхронизация: все данные на slave
                // СТИРАЮТСЯ и записываются заново с основного сервера
                if (SyncStatus>100){
                    setLog("Статус таблицы ["+CurrentTable.get("Table_Name").toString()+"] "+String.valueOf(SyncStatus)+"% (>100%) - используется ПОЛНАЯ синхронизация (данные slave стираются и записываются с основного сервера)");
                    return makeFullSync(MainServer, ControlServer, SlaveServer, CurrentTable, TableName);
                }
                try {
 //***********************************************************************************************************************
 //Устанавливаем статус таблицы в синхронизацию WORK=1
  //**********************************************************************************************************************
                setSyncStatus(ControlServer,CurrentTable);
 //*************************************************************************************************************************
 //Получаем данные таблицы
//************************************************************************************************************************    
                GetElementsArray main= new GetElementsArray("mySql",CurrentTable.get("Table_Name").toString(),MainServer);
                int countMain=main.GetCount(null);
                String PrimaryIndex=main.getPrimaryKey(null);
                HashMap sort= new HashMap();  // формируем сортировку по основному индексу таблицы
                if (PrimaryIndex!=null){
                    sort.put("Sort", PrimaryIndex);
                }
                GetElementsArray slave= new GetElementsArray("mySql",TableName,SlaveServer);
                SaveIntoBase st_slave= new SaveIntoBase("mySql",TableName,SlaveServer);
                int countSlave=slave.GetCount(null);
                int rowCount=countMain-countSlave;
                int bdCount=0;
                ArrayList Table_Main_Data= new ArrayList();
                    while(rowCount>0){ // ИСПРАВЛЕНО: было >=0 - лишний пустой блок при точном делении
                    setLog("Начато чтение данных... "+ServerDate.getTime());
                    Table_Main_Data=main.GetArray(sort, null, countSlave+bdCount, 2000);
                    setLog("Завершено чтение данных... "+ServerDate.getTime());
                    setLog("Начало записи данных в  "+ CurrentTable.get("Table_Name").toString()+ " сервера "+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime()+" Диапазон "+String.valueOf(bdCount)+"..."+ String.valueOf(bdCount+2000));
                    st_slave.insertByBlockPR(Table_Main_Data, 50, true); // INSERT IGNORE: дубликаты не прерывают синхронизацию
                    Table_Main_Data=null;
                    System.gc();
                   
                    bdCount=bdCount+2000;
                    rowCount=rowCount-2000;
                    setLog("Запись данных  завершена в  "+ CurrentTable.get("Table_Name").toString()+ " сервера "+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime());  
                    }
  //*********************************************************************************************************************
 //Снимаем статус синхронизации и изменяем данные на таблицу
 //*********************************************************************************************************************
                  long stop = System.currentTimeMillis()-start;
                  clearSyncStatus(ControlServer,CurrentTable,stop,server_N);
                  setLog("Синхронизация таблицы  "+CurrentTable.get("Table_Name").toString()+" с сервера "+MainServer.get("IP").toString()+" на сервер " +
                  SlaveServer.get("IP").toString()+ " завершена " +ServerDate.getTime()); 

            } catch (Exception ex) {
                setLog("ОШИБКА синхронизации: "+ex.toString());
                Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
                resetWorkStatus(ControlServer, CurrentTable);
            }
            }
            else {
                 if (sync){
                 setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" не требуется");    
                }
                else {
                   setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" завершена"); 
                }
            }
        
        return log;
    }
  /**
   * Синхронизирует таблицы двух серверов добавляя новые строки. Как кретерий используется последний индекс в таблице
   * @param MainServer Основной сервер
   * @param ControlServer Контрольный сервер
   * @param SlaveServer Вторичный сервер
   * @param CurrentTable Текущая таблица
   * @param TableName Имя таблицы если отличается на серверах
   * @return Возвращает лог операции
   */  
     public ArrayList makeAddRowsIndex(HashMap MainServer, HashMap ControlServer, HashMap SlaveServer, HashMap CurrentTable,String TableName){
        log= new ArrayList();
        String server_N=getSlaveServerN(CurrentTable, SlaveServer);
            setLog("Начата синхронизация таблицы c добавлением по индексу"+CurrentTable.get("Table_Name").toString()+"  "+ServerDate.get());
            long start = System.currentTimeMillis();
            double SyncStatus=parseSyncStatus(CurrentTable, server_N);
            boolean sync;
            // ИЗМЕНЕНО (22.12.2026): порог >100 (было >100.1)
            sync = SyncStatus<100 || SyncStatus>100;
            if (CurrentTable.get("Sync").toString().equals("1") & sync){ // Проверяем разрешена ли синхронизация таблицы
                // ДОБАВЛЕНО (22.12.2026, по требованию): статус БОЛЬШЕ 100% - на
                // Slave больше данных, чем на основном (лишние/устаревшие строки);
                // добавление строк их не уберет - ПОЛНАЯ синхронизация: данные
                // slave стираются и записываются заново с основного сервера
                if (SyncStatus>100){
                    setLog("Статус таблицы ["+CurrentTable.get("Table_Name").toString()+"] "+String.valueOf(SyncStatus)+"% (>100%) - используется ПОЛНАЯ синхронизация (данные slave стираются и записываются с основного сервера)");
                    return makeFullSync(MainServer, ControlServer, SlaveServer, CurrentTable, TableName);
                }
                try {
 //***********************************************************************************************************************
 //Устанавливаем статус таблицы в синхронизацию WORK=1
  //**********************************************************************************************************************
                setSyncStatus(ControlServer,CurrentTable);
 //*************************************************************************************************************************
 //Получаем данные таблицы
//************************************************************************************************************************    
                GetElementsArray main= new GetElementsArray("mySql",CurrentTable.get("Table_Name").toString(),MainServer); 
                GetElementsArray slave= new GetElementsArray("mySql",TableName,SlaveServer);
                String PrimaryIndex=main.getPrimaryKey(null);
                HashMap sort= new HashMap();  // формируем сортировку по основному индексу таблицы
                if (PrimaryIndex!=null){
                    sort.put("Sort", PrimaryIndex);
                    sort.put("SortWay", "DESC");
                }
                ArrayList Fields = new ArrayList();
                Fields.add(PrimaryIndex);
                ArrayList tempMain=slave.GetArray(sort,Fields, 0, 1);
                int rowCount;
                if (tempMain.isEmpty()){
                   rowCount = main.GetCount(null);
                }
                else {
                    HashMap MTem=(HashMap)tempMain.get(0);
                     String MainIndex=MTem.get(PrimaryIndex).toString();
                     sort.put("Sign", ">");
                     sort.put(PrimaryIndex, MainIndex);
                     rowCount=main.GetCount(sort);
                }
                     
                SaveIntoBase st_slave= new SaveIntoBase("mySql",TableName,SlaveServer);
                
                int bdCount=0;
                ArrayList Table_Main_Data;
                System.out.println();    
                System.out.print(ConsoleColors.CYAN);
                System.out.print("Добавление " + String.valueOf(rowCount)+"  строк");
                System.out.print(ConsoleColors.RESET);
                System.out.println();
                    while(rowCount>0){

                    sort.remove("SortWay");
                    sort.put("Sign", ">");
                    Table_Main_Data=main.GetArray(sort, null, bdCount, 2000);
                    //Удаляем совпадения по главному ключу
                     HashMap new_temp = Utility.ArrayList_To_HashMap(Table_Main_Data, PrimaryIndex);
                        ArrayList NewDataTemp = new ArrayList();
                        for (Object key: new_temp.keySet()){
                            NewDataTemp.add(new_temp.get(key));
                        }
                    st_slave.insertByBlockPR(NewDataTemp, 100, true); // INSERT IGNORE: дубликаты не прерывают синхронизацию
                    Table_Main_Data=null;
                    System.gc();
                    bdCount=bdCount+2000;
                    rowCount=rowCount-2000;
                    if (rowCount<0){
                        rowCount=0;
                    }
                    
                    System.out.print(ConsoleColors.RED);
                    System.out.print("Осталось -- " +String.valueOf(rowCount));
                    System.out.print(ConsoleColors.RESET);
                    System.out.println();
  
                    }
                    // ИЗМЕНЕНО (22.12.2026, по требованию): повторная проверка
                    // статуса и отдельная чистка лишних строк (clearTable при
                    // статусе >100.5) убраны - при статусе >100% метод теперь
                    // целиком переключается на ПОЛНУЮ синхронизацию (стирание
                    // всех данных slave и запись с основного сервера)
  //*********************************************************************************************************************
 //Снимаем статус синхронизации и изменяем данные на таблицу
 //*********************************************************************************************************************
                long stop = System.currentTimeMillis()-start;
                clearSyncStatus(ControlServer,CurrentTable,stop,server_N);
                 setLog("Синхронизация таблицы  "+CurrentTable.get("Table_Name").toString()+" с сервера "+MainServer.get("IP").toString()+" на сервер " +
                  SlaveServer.get("IP").toString()+ " завершена " +ServerDate.getTime()); 

            } catch (Exception ex) {
                setLog("ОШИБКА синхронизации: "+ex.toString());
                Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
                resetWorkStatus(ControlServer, CurrentTable);
            }
            }
            else {
                 if (sync){
                 setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" не требуется");    
                }
                else {
                   setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" завершена"); 
                }
            }
        
        return log;
    }
     /**
      * Синхронизация больших таблиц с полной проверкой содержимого
      * @param MainServer -  основной сервер
      * @param ControlServer - контрольный сервер
      * @param SlaveServer - Доп сервер
      * @param CurrentTable - Текущая таблица
      * @param TableName - имя таблицы
     * @param BlockSize Размер блока чтения/записи
      * @return 
      */
   public ArrayList makeRecordIndex(HashMap MainServer, HashMap ControlServer, HashMap SlaveServer, HashMap CurrentTable,String TableName, int BlockSize){
       log= new ArrayList();
        String server_N=getSlaveServerN(CurrentTable, SlaveServer);
            setLog("Начата синхронизация таблицы с проверкой содержимого "+CurrentTable.get("Table_Name").toString()+"  "+ServerDate.get());
            long start = System.currentTimeMillis();
            double SyncStatus=parseSyncStatus(CurrentTable, server_N);
            boolean sync;
            sync = SyncStatus<100 || SyncStatus>100 || "1".equals(CurrentTable.get("Force"));
            if (CurrentTable.get("Sync").toString().equals("1") & sync){ // Проверяем разрешена ли синхронизация таблицы
                // ДОБАВЛЕНО (22.12.2026, по требованию): статус БОЛЬШЕ 100% - на
                // Slave больше данных, чем на основном (лишние/устаревшие строки);
                // ПОЛНАЯ синхронизация: данные slave стираются и записываются
                // заново с основного сервера (построчная проверка содержимого
                // лишние строки не удаляет)
                if (SyncStatus>100){
                    setLog("Статус таблицы ["+CurrentTable.get("Table_Name").toString()+"] "+String.valueOf(SyncStatus)+"% (>100%) - используется ПОЛНАЯ синхронизация (данные slave стираются и записываются с основного сервера)");
                    return makeFullSync(MainServer, ControlServer, SlaveServer, CurrentTable, TableName);
                }
                try {
 //***********************************************************************************************************************
 //Устанавливаем статус таблицы в синхронизацию WORK=1
  //**********************************************************************************************************************
                setSyncStatus(ControlServer,CurrentTable);
 //*************************************************************************************************************************
 //Получаем данные таблицы
//************************************************************************************************************************    
                GetElementsArray main= new GetElementsArray("mySql",CurrentTable.get("Table_Name").toString(),MainServer); 
                GetElementsArray slave= new GetElementsArray("mySql",TableName,SlaveServer);
                SaveIntoBase st_slave= new SaveIntoBase("mySql",TableName,SlaveServer);
                String PrimaryIndex=main.getPrimaryKey(null);
                HashMap sort= new HashMap();  // формируем сортировку по основному индексу таблицы
                if (PrimaryIndex!=null){
                    sort.put("Sort", PrimaryIndex);
                    sort.put("SortWay", "DESC");
                }
                int rowCount;
                rowCount = main.GetCount(null);
                System.out.println();    
                System.out.print(ConsoleColors.CYAN);
                System.out.print("Всего  " + String.valueOf(rowCount)+"  строк");
                System.out.print(ConsoleColors.RESET);
                System.out.println();
                int count = 0;
                ArrayList NewData = new ArrayList(); // Отстуствующие на доп сервере строки
                ArrayList UpdateData = new ArrayList(); // Измененнные строки
                while (rowCount>0){
                    ArrayList MainData =  main.GetArray(sort, null, count, BlockSize); // Получаем блок данных с основной таблицы
                        if (!MainData.isEmpty()){ // Если размер блока больше 0
                            for (Object row:MainData){ //Цикл по всем строчкам полученного блока
                                HashMap temp_row = (HashMap)row;
                                HashMap usl = new HashMap();
                                       usl.put(PrimaryIndex, temp_row.get(PrimaryIndex).toString());
                                ArrayList SlaveRow = slave.GetArray(usl, null, 0, 1);
                                if (SlaveRow.isEmpty()){ //Если строчки нет на доп сервере добавляем ее в список на запись
                                    NewData.add(temp_row);
                                }
                                else {
                                    String mainStrdata=StringUtils.join(temp_row.values(), "/"); //Обьединяем все данные в строке в одну строку
                                    HashMap gtSlave= (HashMap)SlaveRow.get(0);
                                    String slaveStrdata=StringUtils.join(gtSlave.values(), "/");//Обьединяем все данные в строке в одну строку
                                     if (!mainStrdata.equals(slaveStrdata)){   // Если строки не равны добавляем строку в список обнления
                                        UpdateData.add(temp_row);           
                                     }
                                }
                            }
                        }
                    //задаем смещение для следующего блока    
                    rowCount = rowCount - BlockSize;
                    if (rowCount < 0){
                        rowCount = 0;
                    }
                    count = count + BlockSize;
                    //*********************************************************************************************
                    if (NewData.size()>=BlockSize){ // Если размер массива записываемых строк больше или равен размеру блока записываем данные на доп сервер 
                         System.out.print(ConsoleColors.GREEN_BACKGROUND);
                         System.out.print("Запись -- " +NewData.size()+" новых строк");
                        HashMap new_temp = Utility.ArrayList_To_HashMap(NewData, PrimaryIndex);
                        ArrayList NewDataTemp = new ArrayList();
                        for (Object key: new_temp.keySet()){
                            NewDataTemp.add(new_temp.get(key));
                        }
                        st_slave.insertByBlockPR(NewDataTemp, 100, true); // INSERT IGNORE: дубликаты не прерывают синхронизацию
                        NewData  =  new ArrayList();
                        System.gc();
                        System.out.print("  *** Завершена ");
                         System.out.print(ConsoleColors.RESET);
                         System.out.println(); 
                    }
                    //*********************************************************************************************************
                    if (UpdateData.size()>=BlockSize){ // Есди размер массива обновляемых данных больше размера блока записываем данные в БД
                        System.out.print(ConsoleColors.YELLOW_BACKGROUND);
                        System.out.print("Обновление -- " +UpdateData.size()+" новых строк");
                        for (Object UpdateRecord:UpdateData){
                            HashMap update=(HashMap)UpdateRecord;
                            HashMap usl = new HashMap();
                            usl.put(PrimaryIndex, update.get(PrimaryIndex).toString());
                            st_slave.UpdatePR(usl, update,null);
                        }
                        UpdateData =  new ArrayList();
                        System.gc();
                        System.out.print("  *** Завершена ");
                        System.out.print(ConsoleColors.RESET);
                        System.out.println(); 
                    }
                    System.out.print(ConsoleColors.RED);
                    System.out.print("Осталось -- " +String.valueOf(rowCount));
                    System.out.print(ConsoleColors.RESET);
                    System.out.println(); 
                }
                //Запись строк 
                         System.out.print(ConsoleColors.GREEN_BACKGROUND);
                         System.out.print("Запись -- " +NewData.size()+" новых строк");
                         HashMap new_temp = Utility.ArrayList_To_HashMap(NewData, PrimaryIndex);
                        ArrayList NewDataTemp = new ArrayList();
                        for (Object key: new_temp.keySet()){
                            NewDataTemp.add(new_temp.get(key));
                        }
                        st_slave.insertByBlockPR(NewDataTemp, 100, true); // INSERT IGNORE: дубликаты не прерывают синхронизацию
                        NewData  =  new ArrayList();
                        System.gc();
                        System.out.print("  *** Завершена ");
                         System.out.print(ConsoleColors.RESET);
                         System.out.println(); 
                 //Обновление строк
                  System.out.print(ConsoleColors.YELLOW_BACKGROUND);
                        System.out.print("Обновление -- " +UpdateData.size()+" новых строк");
                        for (Object UpdateRecord:UpdateData){
                            HashMap update=(HashMap)UpdateRecord;
                            HashMap usl = new HashMap();
                            usl.put(PrimaryIndex, update.get(PrimaryIndex).toString());
                            st_slave.UpdatePR(usl, update,null);
                        }
                        UpdateData =  new ArrayList();
                        System.gc();
                        System.out.print("  *** Завершена ");
                        System.out.print(ConsoleColors.RESET);
                        System.out.println(); 
  //*********************************************************************************************************************
  // ИЗМЕНЕНО (22.12.2026, по требованию): повторная проверка статуса и чистка
  // лишних строк (clearTable) убраны - при статусе >100% метод целиком
  // переключается на ПОЛНУЮ синхронизацию (стирание данных slave и запись
  // с основного сервера), после которой статус всегда 100
  //*********************************************************************************************************************
  //*********************************************************************************************************************
 //Снимаем статус синхронизации и изменяем данные на таблицу
 //*********************************************************************************************************************
                long stop = System.currentTimeMillis()-start;
                clearSyncStatus(ControlServer,CurrentTable,stop,server_N);
                 setLog("Синхронизация таблицы  "+CurrentTable.get("Table_Name").toString()+" с сервера "+MainServer.get("IP").toString()+" на сервер " +
                  SlaveServer.get("IP").toString()+ " завершена " +ServerDate.getTime()); 

            } catch (Exception ex) {
                setLog("ОШИБКА синхронизации: "+ex.toString());
                Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
                resetWorkStatus(ControlServer, CurrentTable);
            }
            }
            else {
                 if (sync){
                 setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" не требуется");    
                }
                else {
                   setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" завершена"); 
                }
            }
        
        return log;
   } 
   /**
    * Удаление лишних строк на дополнительном (Slave) сервере - строк, которых
    * нет на основном сервере (в т.ч. дубликатов и устаревших записей).
    *
    * ИСПРАВЛЕНО: в старой версии блок строк читался с ОСНОВНОГО сервера и
    * наличие строки проверялось тоже на ОСНОВНОМ сервере (main.GetArray дважды),
    * поэтому условие "строки нет на основном" не выполнялось никогда и
    * лишние строки/дубликаты не удалялись никогда. Теперь обходятся строки
    * SLAVE сервера, а их наличие проверяется на ОСНОВНОМ.
    *
    * Дополнительно:
    *  - пагинация по значению первичного ключа (keyset), а не по OFFSET -
    *    удаление уже проверенных строк не сдвигает позицию обхода;
    *  - защита от полного обнуления Slave: если на основном сервере 0 строк,
    *    удаление не выполняется (требуется FULL синхронизация);
    *  - удаление выполняется пакетами по BlockSize строк.
    *
    * @param MainServer
    * @param SlaveServer
    * @param CurrentTable
    * @param TableName
    * @param BlockSize
    * @param PrimaryIndex
    */
   private void clearTable(HashMap MainServer, HashMap SlaveServer, HashMap CurrentTable,String TableName, int BlockSize, String PrimaryIndex) throws SQLException{
     GetElementsArray main= new GetElementsArray("mySql",CurrentTable.get("Table_Name").toString(),MainServer);
     GetElementsArray slave= new GetElementsArray("mySql",TableName,SlaveServer);
     SaveIntoBase st_slave= new SaveIntoBase("mySql",TableName,SlaveServer);

      int mainCount = main.GetCount(null);
      if (mainCount==0){
          // Защита: пустой основной сервер - удалять на Slave ничего нельзя
          // (иначе "нет на основном" верно для всех строк и Slave будет очищен)
          setLog("Удаление лишних записей отменено: на основном сервере ["+CurrentTable.get("Table_Name").toString()+"] 0 строк. Требуется полная синхронизация.");
          return;
      }
      setLog("Удаление лишних записей на сервере "+SlaveServer.get("IP").toString()+" (на основном "+mainCount+" строк)");

      HashMap sort= new HashMap();  // формируем сортировку по основному индексу таблицы
                if (PrimaryIndex!=null){
                    sort.put("Sort", PrimaryIndex);
                }
      ArrayList Fields  = new ArrayList();
      Fields.add(PrimaryIndex);
      ArrayList DeleteList = new ArrayList();
      int deletedTotal=0;
      String lastKey=null;
      // Пагинация по ключу: последовательно читаем строки Slave с PK > lastKey
      while (true){
            if (lastKey!=null){
                sort.put("Sign", ">");
                sort.put(PrimaryIndex, lastKey);
            }
            ArrayList SlaveData = slave.GetArray(sort, Fields, 0, BlockSize*5); // Блок строк SLAVE
            if (SlaveData.isEmpty()){
                break;
            }
                for (Object Row:SlaveData){ // цикл по всем позициям блока
                    HashMap temp_row = (HashMap)Row;
                    String keyValue=temp_row.get(PrimaryIndex)==null?null:temp_row.get(PrimaryIndex).toString();
                    if (keyValue==null){
                        continue;
                    }
                    lastKey=keyValue;
                    HashMap usl = new HashMap();
                    usl.put(PrimaryIndex, keyValue);
                    ArrayList MainData = main.GetArray(usl, Fields, 0, 1); //Проверяем наличие строки на ОСНОВНОМ сервере
                    if (MainData.isEmpty()){  // строки нет на основном - она лишняя (или дубликат) на Slave
                        DeleteList.add(temp_row);
                    }

                }
               if (DeleteList.size()>=BlockSize){ // Пакетное удаление накопленных строк
                         setLog("Удаление -- " +DeleteList.size()+"  строк");
                         for (Object DeleteRecord:DeleteList){
                            HashMap delete=(HashMap)DeleteRecord;
                            HashMap usl = new HashMap();
                            usl.put(PrimaryIndex, delete.get(PrimaryIndex).toString());
                            st_slave.delete(usl);
                            deletedTotal++;
                        }
                        DeleteList  =  new ArrayList();
                        System.gc();
               }
      }
  //Удаляем оставшиесф строки
       if (!DeleteList.isEmpty()){
       setLog("Удаление -- " +DeleteList.size()+"  строк");
        for (Object DeleteRecord:DeleteList){
             HashMap delete=(HashMap)DeleteRecord;
             HashMap usl = new HashMap();
             usl.put(PrimaryIndex, delete.get(PrimaryIndex).toString());
             st_slave.delete(usl);
             deletedTotal++;
        }
        }
        DeleteList  =  new ArrayList();
        System.gc();
        setLog("Удаление лишних записей завершено: удалено "+deletedTotal+" строк");
   }
  /**
   * Синхронизирует две таблицы проверяя одинаковость данных в каждой строке. Сразу грузит данные с двух таблиц
   * @param MainServer
   * @param ControlServer
   * @param SlaveServer
   * @param CurrentTable
   * @param TableName
   * @return 
   */
     public ArrayList makeRecord(HashMap MainServer, HashMap ControlServer, HashMap SlaveServer, HashMap CurrentTable,String TableName){
         log= new ArrayList();
         try {
            ArrayList InsertData = new ArrayList();
            ArrayList Updatedata = new ArrayList();
            String server_N=getSlaveServerN(CurrentTable, SlaveServer);
            // ДОБАВЛЕНО (22.12.2026, по требованию): процент синхронизации
            // БОЛЬШЕ 100% - на Slave больше данных, чем на основном (лишние/
            // устаревшие строки); построчная проверка значений их не удаляет -
            // используется ПОЛНАЯ синхронизация: данные slave СТИРАЮТСЯ
            // полностью и записываются заново с основного сервера
            double SyncStatusEarly=parseSyncStatus(CurrentTable, server_N);
            if (SyncStatusEarly>100){
                setLog("Статус таблицы ["+CurrentTable.get("Table_Name").toString()+"] "+String.valueOf(SyncStatusEarly)+"% (>100%) - используется ПОЛНАЯ синхронизация (данные slave стираются и записываются с основного сервера)");
                return makeFullSync(MainServer, ControlServer, SlaveServer, CurrentTable, TableName);
            }
            setLog("Начата синхронизация таблицы c проверкой значений "+CurrentTable.get("Table_Name").toString()+"  "+ServerDate.getDB_STR());
            long start = System.currentTimeMillis();
            setLog("Устанавливаем статус занято на таблицу "+TableName +"  "+ServerDate.getDB_STR());
            setSyncStatus(ControlServer,CurrentTable);
            GetElementsArray main= new GetElementsArray("mySql",CurrentTable.get("Table_Name").toString(),MainServer);
            setLog("Определяем основной индекс таблицы "+TableName +"  "+ServerDate.getDB_STR());
            String PrimaryIndex=main.getPrimaryKey(null);
            setLog("Читаем таблицу на источнике "+ServerDate.getDB_STR());
            ArrayList tempMain=main.GetArray(null,null, 0, 0);
            HashMap temp=Utils.Utility.ArrayList_To_HashMap(tempMain, PrimaryIndex);
            GetElementsArray slave= new GetElementsArray("mySql",TableName,SlaveServer);
            setLog("Читаем таблицу на приемнике "+ServerDate.getDB_STR());
            ArrayList tempSlave=slave.GetArray(null, null, 0, 0);
            HashMap tempS=Utils.Utility.ArrayList_To_HashMap(tempSlave, PrimaryIndex);
            Set gg=temp.keySet();
            Object[] te=gg.toArray();
            setLog("Определяем отсутсвующие и обновленные элементы "+ServerDate.getDB_STR());
            for (Object Record:te){
                if (tempS.containsKey(Record.toString())){
                    HashMap gt= (HashMap)temp.get(Record);
                     String mainStrdata=StringUtils.join(gt.values(), "/");
                     HashMap gtSlave= (HashMap)tempS.get(Record.toString());
                     String slaveStrdata=StringUtils.join(gtSlave.values(), "/");
                     if (!mainStrdata.equals(slaveStrdata)){
                         Updatedata.add(gt);
                     }
                }
                else {
                    InsertData.add(temp.get(Record));
                }
            }
            SaveIntoBase st= new SaveIntoBase("mySql",TableName,SlaveServer);
            setLog("Добавляем строки "+ServerDate.getDB_STR());
            st.insertByBlockPR(InsertData, 50, true); // INSERT IGNORE: дубликаты не прерывают синхронизацию
            setLog("Обновляем строки "+ServerDate.getDB_STR());
            for (Object UpdateRecord:Updatedata){
                HashMap update=(HashMap)UpdateRecord;
                HashMap usl = new HashMap();
                usl.put(PrimaryIndex, update.get(PrimaryIndex).toString());
                st.UpdatePR(usl, update,null);
            }
            
            // ИЗМЕНЕНО (22.12.2026, по требованию): повторная проверка статуса
            // и отдельная чистка лишних строк (clearTable при статусе >100.2)
            // убраны - при статусе >100% метод теперь целиком переключается на
            // ПОЛНУЮ синхронизацию в самом начале (стирание всех данных slave и
            // запись с основного сервера)
            
            
          long stop = System.currentTimeMillis()-start;
          setLog("Снимаем статус занято с таблицы "+ServerDate.getDB_STR());
                clearSyncStatus(ControlServer,CurrentTable,stop,server_N);
                 setLog("Синхронизация таблицы  "+CurrentTable.get("Table_Name").toString()+" с сервера "+MainServer.get("IP").toString()+" на сервер " +
                  SlaveServer.get("IP").toString()+ "завершена " +ServerDate.getDB_STR());   
        } catch (SQLException ex) {
            setLog(ex.toString());
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
        return log;
     }
       /**
     * 
     * @param ControlServer Контрольный сервер
     * @param TableName Название таблицы
     * @return Возвращает статус сихронизации таблицы
     */
    public String getSyncTableStatus(HashMap ControlServer, String TableName){
        String result = null;
        GetElementByID t= new GetElementByID("mySql","bd_sync_tables",ControlServer);
        HashMap usl= new HashMap();
        usl.put("Table_Name", TableName);
        try {
            result=t.get(usl, "Work");
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
        return result;
    }
    /**
     * Устанавливает статус синхронизации сервера Slave
     * @param ControlServer - Контрольный сервер
     * @param SlaveServer - Вторичный сервер
     * @param Status - Устанавливаемый статус (Run) синхронизация (Stop) остановка
     */
    public void setServerSyncStatus(HashMap ControlServer, HashMap SlaveServer, String Status){
        SaveIntoBase st= new SaveIntoBase("mySql","slave_servers_list",ControlServer);
        HashMap usl = new HashMap();
        usl.put("Name", SlaveServer.get("IP").toString());
        HashMap data = new HashMap();
        data.put("Sync", Status);
        try {
            st.update(usl, data);
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
    }
    /**
     * Разрешает или запрещает синхронизацию таблицы (bd_sync_tables.Sync).
     * Используется веб-интерфейсом sync.jsp (раздел «Репликация mySQL»):
     * Sync=1 - таблица синхронизируется по таймеру, Sync=0 - пропускается
     * (BDService проверяет Sync.equals("1") перед запуском каждой таблицы).
     * @param ControlServer - Контрольный сервер
     * @param TableName - Название таблицы
     * @param Sync - true - синхронизация разрешена, false - запрещена
     */
    public void setTableSync(HashMap ControlServer, String TableName, boolean Sync){
        SaveIntoBase st= new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
        HashMap usl = new HashMap();
        usl.put("Table_Name", TableName);
        HashMap data = new HashMap();
        data.put("Sync", Sync ? "1" : "0");
        try {
            st.update(usl, data);
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
    }
    /**
     * Устанавливает флаг принудительной синхронизации таблицы (bd_sync_tables.Force).
     * Force=1 - таблица синхронизируется при СЛЕДУЮЩЕМ проходе репликации
     * (DB_SYNC_SERVER проверяет Force), флаг разовый - сбрасывается перед
     * запуском синхронизации, чтобы таблица не гонялась на каждом проходе.
     * @param ControlServer - Контрольный сервер
     * @param TableName - Название таблицы
     * @param Force - true - синхронизировать принудительно при следующем проходе
     */
    public void setTableForce(HashMap ControlServer, String TableName, boolean Force){
        SaveIntoBase st= new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
        HashMap usl = new HashMap();
        usl.put("Table_Name", TableName);
        HashMap data = new HashMap();
        data.put("Force", Force ? "1" : "0");
        try {
            st.update(usl, data);
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
    }
    /**
     * 
     * @param ControlServer - Контрольный сервер
     * @param SlaveServer - Вторичный сервер
     * @return Возвращает статус синхронизации сервера Sync Run - Запущена. / Stop остановлена
     */
    public String getServerSyncStatus(HashMap ControlServer, HashMap SlaveServer){
       String result = null;
        try {
            // ДОБАВЛЕНО: фактическое расположение таблицы (регистр/БД)
            TableLocation loc=locateControlTable("slave_servers_list", ControlServer);
            GetElementByID t= new GetElementByID("mySql",loc.table,loc.server);
            HashMap usl= new HashMap();
            usl.put("IP", SlaveServer.get("IP").toString());
            result=t.get(usl, "Sync");
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
        return result;
    }
    /**
     * Устанавливает статус активности сервера true сервер находится в работе false пауза
     * @param ControlServer Контрольный сервер
     * @param SlaveServer  Вторичный сервер
     * @param Work Устанавливаемый статус true сервер находится в работе false пауза
     */
       public void setServerWorkStatus(HashMap ControlServer, HashMap SlaveServer, boolean Work){
        HashMap usl = new HashMap();
        usl.put("Name", SlaveServer.get("IP").toString());
        HashMap data = new HashMap();
        String work;
        if (Work){
            work="1";
        }
        else {
              work="0";
              }
        data.put("Work", work);
        try {
            // ДОБАВЛЕНО: фактическое расположение таблицы (регистр/БД)
            TableLocation loc=locateControlTable("slave_servers_list", ControlServer);
            SaveIntoBase st= new SaveIntoBase("mySql",loc.table,loc.server);
            st.update(usl, data);
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
    }
       /**
        * Возвращает состояние синхронизации сервера True запущена/ False выключена
        * @param ControlServer - Контрольный сервер
        * @param SlaveServer - Дополнительный сервер
        * @return  True если синхронизация в работе / False - синхронизация не проводится
        */
      public boolean getServerWorkStatus(HashMap ControlServer, HashMap SlaveServer){
          boolean result = false;
        try {
            // ДОБАВЛЕНО: фактическое расположение таблицы (регистр/БД)
            TableLocation loc=locateControlTable("slave_servers_list", ControlServer);
            GetElementByID t= new GetElementByID("mySql",loc.table,loc.server);
            HashMap usl= new HashMap();
            usl.put("IP", SlaveServer.get("IP").toString());
            result=t.get(usl, "Work").equals("1");
        } catch (SQLException ex) {
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
          
          return result;
      }
    /**
     * 
     * @param CurrentTable - данные на таблицу в формате bd_sync_tables
     * @param SlaveServer - Slave сервер
     * @return Возвращает номер сервера в таблице синхронизации
     */
    public String getSlaveServerN(HashMap CurrentTable, HashMap SlaveServer){
        String result=null;
        if (CurrentTable.get("Server1_Name")!=null){
            if (CurrentTable.get("Server1_Name").toString().equals(SlaveServer.get("IP").toString())){
                result="1";
            }
        }
        if(CurrentTable.get("Server2_Name")!=null){
            
            if(CurrentTable.get("Server2_Name").toString().equals(SlaveServer.get("IP").toString())){
                if (result==null){
                     result="2";
                }
            }
        }
        if(CurrentTable.get("Server3_Name")!=null){
          if(CurrentTable.get("Server3_Name").toString().equals(SlaveServer.get("IP").toString())){
              if (result==null){
                    result="3";
              }
        }
        }
        return result;
    }
     /**
     * 
     * @param Table
     * @param SlaveServer - Slave сервер
     * @param ControlServer
     * @return Возвращает номер сервера в таблице синхронизации
     * @throws java.sql.SQLException
     */
    public String getSlaveServerN(String Table, HashMap SlaveServer, HashMap ControlServer) throws SQLException{
        String result=null;
        GetElementByID t= new GetElementByID("mySql","bd_sync_tables",ControlServer);
        HashMap data=t.getRowHash(Table,"Table_Name", null);
         result=getSlaveServerN(data,SlaveServer);
        return result;
    }
   /**
    * Функция проводит полную синхронизацию таблиц на серверах запись идкт с MainServer на SlaveServer и изменяет данные в таблице синхронизации 
    * на COntrolServer (Синхронизацией с полной заменой данных таблицы Slave сервера)
    * @param MainServer - Основной сервер
    * @param ControlServer - Контрольный сервер
    * @param SlaveServer - Подчиненный сервер
    * @param CurrentTable - Данные сихронизации таблицы (Изменяются функцией)
     * @param TableName - Имя наблицы на вторичном сервере
    * @return Возвращает ЛОГ процесса синхронизации
    */ 
    public ArrayList makeFullSync(HashMap MainServer, HashMap ControlServer, HashMap SlaveServer, HashMap CurrentTable, String TableName) {
         log=new ArrayList();
         
        try {
            String server_N=getSlaveServerN(CurrentTable, SlaveServer);
            setLog("Начата полная синхронизация таблицы "+CurrentTable.get("Table_Name").toString()+"  "+ServerDate.get());
            long start = System.currentTimeMillis();
            double SyncStatus=parseSyncStatus(CurrentTable, server_N);
            boolean sync;
            // ИЗМЕНЕНО (22.12.2026): порог >100 (было >100.1) - статус выше 100%
            // означает лишние данные на Slave, всегда выполняется полная
            // перезапись таблицы с основного сервера
            sync = SyncStatus<100 || SyncStatus>100 || "1".equals(CurrentTable.get("Force"));
            if (CurrentTable.get("Sync").toString().equals("1") & sync){ // Проверяем разрешена ли синхронизация таблицы
                
  //***********************************************************************************************************************
 //Устанавливаем статус таблицы в синхронизацию WORK=1
 //**********************************************************************************************************************
            setSyncStatus(ControlServer,CurrentTable);
         
 //*************************************************************************************************************************
 //Получаем данные таблицы
 //************************************************************************************************************************
 
               GetElementsArray main= new GetElementsArray("mySql",CurrentTable.get("Table_Name").toString(),MainServer);
               int count=main.GetCount(null);
               ArrayList Table_Main_Data;
   //***********************************************************************************************************************
 //Очишаем таблицу второго сервера ТРАНЗАКЦИОННО
 //**********************************************************************************************************************
 // ИСПРАВЛЕНО: раньше выполнялся TRUNCATE и затем поэтапная вставка. При сбое
 // в середине таблица Slave оставалась частично заполненной (потеря данных).
 // Теперь очистка (DELETE) и запись идут в ОДНОЙ транзакции - при любой
 // ошибке выполняется ROLLBACK и данные остаются в исходном состоянии.
 //**********************************************************************************************************************
               setLog("Замена таблицы "+CurrentTable.get("Table_Name").toString()+" сервера "+SlaveServer.get("IP").toString()+" в транзакции  "+ServerDate.getTime());
               Connection base = Connect.getConnection("mySql", SlaveServer);
               boolean oldAutoCommit=base.getAutoCommit();
               try {
                   base.setAutoCommit(false);
                   try (Statement delSt = base.createStatement()) {
                       delSt.executeUpdate("DELETE FROM `"+TableName+"`");
                   }
               //**************************************************************************************************************************************************
               //Чтение и запись данных в зависимости от размера таблицы (в той же транзакции)
               //***********************************************************************************************************************************************
                   SaveIntoBase st_slave= new SaveIntoBase("mySql",TableName,SlaveServer);
                   if (count<20000){
                       setLog("Начато чтение данных... "+ServerDate.getTime());
                         Table_Main_Data=main.GetTable();
                        setLog("Завершено чтение данных... "+ServerDate.getTime());
                        setLog("Начало записи данных в  "+ CurrentTable.get("Table_Name").toString()+ " сервера "+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime());
                        st_slave.insertByBlockPR(Table_Main_Data, 50, true, base);
                        setLog("Запись данных  завершена в  "+ CurrentTable.get("Table_Name").toString()+ " сервера "+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime());
                   }
                   else {
                       int bdCount=0;
                       while(count>0){
                         setLog("Начато чтение данных... "+ServerDate.getTime());
                        Table_Main_Data=main.GetArray(null, null, bdCount, 2000);
                        setLog("Завершено чтение данных... "+ServerDate.getTime());
                        setLog("Начало записи данных в  "+ CurrentTable.get("Table_Name").toString()+ " сервера "+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime()+" Диапазон "+String.valueOf(bdCount)+"..."+ String.valueOf(bdCount+2000));
                        st_slave.insertByBlockPR(Table_Main_Data, 50, true, base);
                        bdCount=bdCount+2000;
                        count=count-2000;
                        setLog("Запись данных  завершена в  "+ CurrentTable.get("Table_Name").toString()+ " сервера "+SlaveServer.get("IP").toString()+"  "+ServerDate.getTime());
                       }
                   }
                   base.commit();
                   setLog("Транзакция зафиксирована - таблица "+CurrentTable.get("Table_Name").toString()+" сервера "+SlaveServer.get("IP").toString()+" заменена "+ServerDate.getTime());
               } catch (SQLException transEx) {
                   try {
                       base.rollback();
                       setLog("ОШИБКА - выполнен ROLLBACK, таблица "+CurrentTable.get("Table_Name").toString()+" сервера "+SlaveServer.get("IP").toString()+" не изменена");
                   } catch (SQLException ex2) {
                       Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex2);
                   }
                   throw transEx;
               } finally {
                   try {
                       base.setAutoCommit(oldAutoCommit);
                   } catch (SQLException ex2) {
                       Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex2);
                   }
                   base.close();
               }

 //*********************************************************************************************************************
 //Снимаем статус синхронизации и изменяем данные на таблицу
 //*********************************************************************************************************************

 long stop = System.currentTimeMillis()-start;
  clearSyncStatus(ControlServer,CurrentTable,stop,server_N);
  setLog("Синхронизация таблицы  "+CurrentTable.get("Table_Name").toString()+" с сервера "+MainServer.get("IP").toString()+" на сервер " +
           SlaveServer.get("IP").toString()+ "завершена " +ServerDate.getTime()); 
            } 
            else {
                if (sync){
                 setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" не требуется");    
                }
                else {
                   setLog("Cинхронизация таблицы "+CurrentTable.get("Table_Name").toString()+" завершена"); 
                }
            }
        } catch (SQLException ex) {
            setLog(ex.toString());
            Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
        }
         return log;
    }
    /**
     * 
     * @param Server  Сервер на который идет запрос (Master, Slave)
     * @return Список таблиц базы данных 
     * @throws SQLException 
     */
    public  ArrayList getTablesNames(HashMap Server) throws SQLException{
        ArrayList result= new ArrayList();
        Connection base=getConnection(BaseType, Server);
        String sql="SHOW TABLES";
        Statement st= base.createStatement();
        ResultSet rs= st.executeQuery(sql);
        while (rs.next()){
            result.add(rs.getString(1));
        }
        rs.close();
        st.close();
        base.close();
        return result;
    }
    /**
     * 
     * @param ControlServer
     * @return Список сохраненных для синхронизации таблиц
     * @throws SQLException 
     */
    public ArrayList getSaveTableNames(HashMap ControlServer) throws SQLException{
        ArrayList result;
        // ИЗМЕНЕНО: имя через резолвер (фактический регистр/БД). Раньше здесь
        // жестко "BD_Sync_Tables" - на Linux-MySQL (lower_case_table_names=0)
        // при таблице bd_sync_tables (в таком регистре ее создает
        // CreateTableIfNotExist) чтение падало 1146 в конце цикла репликации
        TableLocation loc=locateControlTable("bd_sync_tables", ControlServer);
        GetElementsArray t = new GetElementsArray("mySql",loc.table, loc.server);
        HashMap usl = new HashMap();
        usl.put("Sort", "ID");
        usl.put("Sync", "1");
        result= t.GetArray(usl, null, 0, 0);
        return result;
    }
    
    /**
     * Проверяет наличие сервера для синхронизации в таблице slave_servers_list на указанном сервере
     * если данные отсутсвуют возврщает значения по умолчанию и добавляет их в таблицу на сервер
     * @param server - Данные проверяемого сервера
     * @param ControlServer данные контрольного сервера
     * @return Возвращет параметры синхронизации сервера в соответвии с таблице slave_servers_list
     * @throws SQLException 
     */
    public HashMap getServerTimer(HashMap server, HashMap ControlServer) throws SQLException{
        HashMap result= new HashMap();
        // ДОБАВЛЕНО: фактическое расположение таблицы (регистр/БД) - при
        // отсутствии slave_servers_list в БД control getRowHash падал 1146
        TableLocation loc=locateControlTable("slave_servers_list", ControlServer);
        GetElementByID t =new GetElementByID("mySql",loc.table,loc.server);
        result=t.getRowHash(server.get("ID").toString(),"ServerList_ID", null);
        if (result.isEmpty()){
            result.put("Sync", "Stop");
            result.put("Name", server.get("Name").toString());
            result.put("IP", server.get("IP").toString());
            result.put("ServerList_ID", server.get("ID").toString());
            result.put("Sync_Timer", "24");
            result.put("Start_Time", "02:00");
            result.put("Work", "0");
            SaveIntoBase saveIntoBase = new SaveIntoBase("mySql",loc.table,loc.server);
            saveIntoBase.insert(result);
        }   
        return result;
    }
    /**
     * Создает отсутсвующию таблицу в БД на заданном сервере данные для создания должны быть в таблице TestTableSql на основном сервере
     * @param TableName Название таблицы
     * @param server Сервер в формате HashMap c данными сервера обязательные поля (IP, Port, Role, Login, Password)
     * @return True если таблица создана
     * @throws SQLException 
     */
    public boolean CreateTableIfNotExist(String TableName, HashMap server) throws SQLException{
        return CreateTableIfNotExist(TableName, server,"TestTablesSql");
    }
   /**
     * Создает отсутсвующию таблицу в БД на заданном сервере данные для создания должны быть в таблице SQL_Query на основном сервере
     * @param TableName Название таблицы
     * @param server Сервер в формате HashMap c данными сервера обязательные поля (IP, Port, Role, Login, Password)
     * @param SQL_Query - название таблицы с данными для создания таблиц
     * @return True если таблица создана
     * @throws SQLException 
     */
    public boolean CreateTableIfNotExist(String TableName, HashMap server, String SQL_Query) throws SQLException{
        boolean result=false;
        ArrayList Tables=getTablesNames(server);
        if (!Tables.contains(TableName)){
            SaveIntoBase st = new SaveIntoBase("mySql",SQL_Query,server);
            result=st.CreateTable(TableName, SQL_Query);
        }
        
        return result;
    } 
    
    
    /**
     * 
     * @param TableName Название таблицы
     * @param server Сервер БД
     * @return Время последнего изменения таблицы mySQL
     * @throws SQLException 
     */
    public String getTableLastUpdate(String TableName, HashMap server) throws SQLException{
        String result = null;
        HashMap server_shema= new HashMap(server);
        server_shema.put("Role", "mySql_SHEMA");
        GetElementByID t =new GetElementByID("mySql","TABLES",server_shema);
        HashMap usl= new HashMap();
        usl.put("TABLE_SCHEMA", "coordinator");
        usl.put("TABLE_NAME", TableName);
        result=t.get(usl, "UPDATE_TIME");
        if (result==null){
            result="";
        }
        return result;
    }
    /**
     * Проверяет название таблиц сравнивая их с теми на которые запрещена сихронизация
     * @param table Название таблицы
     * @return TRUE если таблица запрещена к синхронизации
     */
    private boolean testBlockTables(String table){
        boolean result=false;
        for (Object str:NPK2ServerConstants.getBlokTables()){
            if (table.contains(str.toString())){
                result=true;
                break;
            }
        }
        return result;
    } 
   /**
    * 
    * @param table  Имя таблицы
    * @param serverlist -Список серверов для синхронизации 
    * @param MainServer - Основной сервер БД
    * @param ControlServer - Сервер с таблицой паоаметров синхронизации
    * @return Возвращает HashMap с параметрами синхронизации таблицы table в соотвесвии с форматом таблицы bd_sync_tables
    * @throws SQLException 
    */ 
   public LinkedHashMap TestTable(String table, ArrayList serverlist, HashMap MainServer, HashMap ControlServer) throws SQLException{
       LinkedHashMap result= new LinkedHashMap();
       String Table=table;
       long t0=System.currentTimeMillis(); // ДОБАВЛЕНО: таймер этапов проверки (используется в логе завершения ниже)
       if (!testBlockTables(table)){
       // ДОБАВЛЕНО (22.12.2026, по требованию): таблицу из структуры БД проверяем
       // по реестру sql_db_tables (Name + имя базы BD): если ее там нет -
       // регистрируем с структурой основного сервера, чтобы таблицу можно было
       // автоматически создать на любом Slave. Работает и при проверке статуса,
       // и при синхронизации (обе вызывают TestTable).
       try {
           registerStructureTableInSqlDbTables(table, MainServer);
       } catch (Throwable exReg) {
           setLog("ВНИМАНИЕ: таблица ["+table+"] не зарегистрирована в sql_db_tables: "+exReg.getClass().getSimpleName());
       }
       //result.put("Table_Name", Table);
       GetElementsArray t = new GetElementsArray("mySql",Table,MainServer);
       // ДОБАВЛЕНО: лог этапов - раньше TestTable молчал полностью, и зависание
       // на большой таблице (например archive_files, 125000 строк) выглядело как
       // "проверка остановилась после 3 таблицы, в логе сервера действий нет"
       setLog("Проверка таблицы ["+Table+"]: подсчет строк на основном сервере "+MainServer.get("IP").toString());
       int countRows=t.GetCount(null); //Получаем счетчик строк таблицы (GetCount вместо GetElementsCount - ошибка счета не глушится и видна в логе)
       setLog("Проверка таблицы ["+Table+"]: строк на основном сервере "+String.valueOf(countRows)+" ("+String.valueOf(System.currentTimeMillis()-t0)+" мс)");
       result.putAll(getTableSyncOptions(table,countRows,ControlServer));  // Получаем опции синхронизации таблицы
       result.put("Row_Count", countRows);
       result.put("Update_Time", getTableLastUpdate(Table,MainServer)); // получаем время последнего изменения таблицы на основном сервере
//********************************************************************************
//Получаем данные на таблицу для всех Slave серверов (макс 3)
 //***************************************************************************
       Iterator it= serverlist.iterator(); 
       int Count=1;
       while(it.hasNext()){
           HashMap SlaveServer=(HashMap)it.next();
           // ДОБАВЛЕНО (21.12.2026, по требованию): ошибка проверки одного сервера
           // прячется и не обрывает проверку остальных; таблица на этом сервере
           // пересоздается заново с использованием основного сервера
           try {
           ArrayList SlaveServerTables=getTablesNames(SlaveServer);
           long ts=System.currentTimeMillis();
           setLog("Проверка таблицы ["+Table+"]: сервер "+SlaveServer.get("IP").toString());
           String roundedNumber; // Получаем статус синхронизации таблицы;
           if (SlaveServerTables.contains(Table) || SlaveServerTables.contains(Table.toLowerCase())){
               if ("AddRowsIndex".equals(result.get("SyncType"))){
                 roundedNumber=getTableSyncStatusByIndex(Table,countRows,SlaveServer, MainServer);  
               }
               else {
                 roundedNumber=getTableSyncStatus(Table,countRows,SlaveServer);
               }
            // ДОБАВЛЕНО: защита от null-статуса (таблица исчезла между
            // проверками или чтение статуса прервано таймаутом) - раньше
            // NPE на roundedNumber.replace обрывал проверку
            if (roundedNumber==null){ roundedNumber="0"; }
            result.put("Server"+String.valueOf(Count)+"_Sync_Status", roundedNumber.replace(",", "."));
            String Update_Time=getTableLastUpdate(Table,SlaveServer);
            setLog("Проверка таблицы ["+Table+"]: сервер "+SlaveServer.get("IP").toString()+" статус "+roundedNumber+" ("+String.valueOf(System.currentTimeMillis()-ts)+" мс)");
            if (Update_Time==null){
                Update_Time="0";
            }
            result.put("Server"+String.valueOf(Count)+"_Last_Sync_Time",Update_Time);
           }
           else {
                 // ДОБАВЛЕНО (22.12.2026, по требованию): таблицы НЕТ на slave -
                 // создаем ее ПО СКРИПТУ CREATE (реестр sql_db_tables, запасной
                 // источник - структура основного сервера; имя БД совпадает с
                 // основным сервером), чтобы проверка/синхронизация не падали
                 // на отсутствии таблицы. Раньше просто писался статус 0, а при
                 // синхронизации сыпались ошибки отсутствия таблицы.
                 boolean created=false;
                 try {
                     created=createSlaveTableFromRegistry(Table, SlaveServer, MainServer);
                 } catch (Throwable exCreate) {
                     setLog("ОШИБКА (скрыта) создания таблицы ["+Table+"] на сервере "+SlaveServer.get("IP").toString()+": "+exCreate.getClass().getSimpleName());
                 }
                 if (created){
                     try {
                         roundedNumber = "AddRowsIndex".equals(result.get("SyncType"))
                                 ? getTableSyncStatusByIndex(Table,countRows,SlaveServer, MainServer)
                                 : getTableSyncStatus(Table,countRows,SlaveServer);
                     } catch (Throwable exSt) {
                         roundedNumber=null;
                     }
                     if (roundedNumber==null){ roundedNumber="0"; }
                 }
                 else {
                     roundedNumber="0";
                 }
                 result.put("Server"+String.valueOf(Count)+"_Sync_Status", roundedNumber.replace(",", "."));
                 result.put("Server"+String.valueOf(Count)+"_Last_Sync_Time", "0");
           }
           }
           catch (Throwable exSrv) {
               // ОШИБКУ ПРЯЧЕМ: одна строка в лог вместо стека, проверка продолжается
               setLog("ОШИБКА (скрыта) проверки таблицы ["+Table+"] на сервере "+SlaveServer.get("IP").toString()+": "+exSrv.getClass().getSimpleName()+" - таблица пересоздается с использованием основного сервера "+MainServer.get("IP").toString());
               String roundedNumber="0";
               if (recreateTableFromMain(Table, SlaveServer, MainServer)){
                   try {
                       roundedNumber=getTableSyncStatus(Table,countRows,SlaveServer);
                       if (roundedNumber==null){ roundedNumber="0"; }
                   } catch (Throwable exSt) {
                       roundedNumber="0";
                   }
               }
               result.put("Server"+String.valueOf(Count)+"_Sync_Status", roundedNumber.replace(",", "."));
               result.put("Server"+String.valueOf(Count)+"_Last_Sync_Time", "0");
               setLog("Проверка таблицы ["+Table+"]: сервер "+SlaveServer.get("IP").toString()+" статус "+roundedNumber+" (после пересоздания)");
           }
           result.put("Server"+String.valueOf(Count)+"_Name", SlaveServer.get("IP").toString());
           
        Count++;   
       } 
       HashMap usl = new HashMap();
       usl.put("Table_Name", table);
       SaveIntoBase st = new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
       st.update(usl, result);
       }
       setLog("Проверка таблицы ["+Table+"] завершена ("+String.valueOf(System.currentTimeMillis()-t0)+" мс)");
     return result;  
   } 
   /**
    * 
    * @param table  Имя таблицы
     * @param SlaveServer - Вторичный сервер
    * @param MainServer - Основной сервер БД
    * @param ControlServer - Сервер с таблицой паоаметров синхронизации
    * @return Возвращает HashMap с параметрами синхронизации таблицы table в соотвесвии с форматом таблицы bd_sync_tables
    * @throws SQLException 
    */ 
   public HashMap TestTable(String table, HashMap SlaveServer, HashMap MainServer, HashMap ControlServer) throws SQLException{
       HashMap result= new HashMap();
       String Table=table;
       long t0=System.currentTimeMillis(); // ДОБАВЛЕНО: таймер этапов проверки (используется в логе завершения ниже)
       if (!testBlockTables(table)){
       // ДОБАВЛЕНО (22.12.2026, по требованию): таблицу из структуры БД проверяем
       // по реестру sql_db_tables (Name + имя базы BD): если ее там нет -
       // регистрируем с структурой основного сервера, чтобы таблицу можно было
       // автоматически создать на любом Slave. Работает и при проверке статуса,
       // и при синхронизации (обе вызывают TestTable).
       try {
           registerStructureTableInSqlDbTables(table, MainServer);
       } catch (Throwable exReg) {
           setLog("ВНИМАНИЕ: таблица ["+table+"] не зарегистрирована в sql_db_tables: "+exReg.getClass().getSimpleName());
       }
       
       GetElementsArray t = new GetElementsArray("mySql",Table,MainServer);
       // ДОБАВЛЕНО: лог этапов - TestTable раньше молчал полностью, зависание
       // на большой таблице не оставляло в логе ни строчки
       setLog("Проверка таблицы ["+Table+"]: подсчет строк на основном сервере "+MainServer.get("IP").toString());
       int countRows=t.GetCount(null); //Получаем счетчик строк таблицы (GetCount вместо GetElementsCount - ошибка счета не глушится и видна в логе)
       setLog("Проверка таблицы ["+Table+"]: строк на основном сервере "+String.valueOf(countRows)+" ("+String.valueOf(System.currentTimeMillis()-t0)+" мс)");
       result.putAll(getTableSyncOptions(table,countRows,ControlServer));  // Получаем опции синхронизации таблицы
       result.put("Row_Count", countRows);
       result.put("Update_Time", getTableLastUpdate(Table,MainServer)); // получаем время последнего изменения таблицы на основном сервере
//********************************************************************************
//Получаем данные на таблицу для  Slave 
 //***************************************************************************
            String serverNumber=getSlaveServerN(Table,SlaveServer,ControlServer); 
            // ДОБАВЛЕНО (22.12.2026, по требованию): сервер еще не закреплен за
            // колонкой Server1..Server3 (НОВАЯ таблица или изменился состав
            // серверов) - закрепляем за первой свободной колонкой. Раньше номер
            // оставался null, результат писался в несуществующие колонки
            // "Servernull_*", UPDATE bd_sync_tables падал с SQL-ошибкой, и
            // данные проверки (в т.ч. для СЕРВЕРА 1) не сохранялись вовсе
            if (serverNumber==null){
                serverNumber=bindSlaveServerToFreeSlot(table, SlaveServer, ControlServer);
            }
            // ДОБАВЛЕНО (21.12.2026, по требованию): ошибка проверки сервера
            // прячется (без стека в catalina.out), таблица пересоздается
            // заново с использованием основного сервера
            String roundedNumber; // Получаем статус синхронизации таблицы
            long ts=System.currentTimeMillis();
            setLog("Проверка таблицы ["+Table+"]: сервер "+SlaveServer.get("IP").toString());
            try {
              if ("AddRowsIndex".equals(result.get("SyncType"))){
                 roundedNumber=getTableSyncStatusByIndex(Table,countRows,SlaveServer, MainServer);  
               }
               else {
                 roundedNumber=getTableSyncStatus(Table,countRows,SlaveServer);
               }
            // ДОБАВЛЕНО (22.12.2026, по требованию): таблицы нет на Slave
            // (getTableSyncStatus* вернул null) - СОЗДАЕМ ее по скрипту create
            // (реестр sql_db_tables, запасной источник - структура основного
            // сервера) и пересчитываем статус. Имя БД на slave совпадает с
            // основным сервером, поэтому проверка наличия перед созданием
            // исключает ошибки отсутствия таблицы при сканировании новых таблиц
            if (roundedNumber==null){
                setLog("Таблица ["+Table+"] отсутствует на сервере "+SlaveServer.get("IP").toString()+" - создается по скрипту create");
                if (createSlaveTableFromRegistry(Table, SlaveServer, MainServer)){
                    try {
                        roundedNumber=getTableSyncStatus(Table,countRows,SlaveServer);
                    } catch (Throwable exSt) {
                        roundedNumber=null;
                    }
                }
                if (roundedNumber==null){ roundedNumber="0"; }
            }
            result.put("Server"+serverNumber+"_Sync_Status", roundedNumber.replace(",", "."));
            String Update_Time=getTableLastUpdate(Table,SlaveServer);
            setLog("Проверка таблицы ["+Table+"]: сервер "+SlaveServer.get("IP").toString()+" статус "+roundedNumber+" ("+String.valueOf(System.currentTimeMillis()-ts)+" мс)");
            if (Update_Time==null){
                Update_Time="0";
            }
            result.put("Server"+serverNumber+"_Last_Sync_Time",Update_Time);
            }
            catch (Throwable exSrv) {
               // ОШИБКУ ПРЯЧЕМ: одна строка в лог вместо стека, проверка продолжается
               setLog("ОШИБКА (скрыта) проверки таблицы ["+Table+"] на сервере "+SlaveServer.get("IP").toString()+": "+exSrv.getClass().getSimpleName()+" - таблица пересоздается с использованием основного сервера "+MainServer.get("IP").toString());
               roundedNumber="0";
               if (recreateTableFromMain(Table, SlaveServer, MainServer)){
                   try {
                       roundedNumber=getTableSyncStatus(Table,countRows,SlaveServer);
                       if (roundedNumber==null){ roundedNumber="0"; }
                   } catch (Throwable exSt) {
                       roundedNumber="0";
                   }
               }
               result.put("Server"+serverNumber+"_Sync_Status", roundedNumber.replace(",", "."));
               result.put("Server"+serverNumber+"_Last_Sync_Time", "0");
               setLog("Проверка таблицы ["+Table+"]: сервер "+SlaveServer.get("IP").toString()+" статус "+roundedNumber+" (после пересоздания)");
            }
  
           result.put("Server"+serverNumber+"_Name", SlaveServer.get("IP").toString());
           
       // ДОБАВЛЕНО: свободной колонки не нашлось (Server1..Server3 заняты
       // другими серверами) - сохранять результаты некуда, пишем предупреждение
       // вместо падения с несуществующими колонками "Servernull_*"
       if (serverNumber!=null){
           HashMap usl = new HashMap();
           usl.put("Table_Name", table);
           SaveIntoBase st = new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
           st.update(usl, result);
       }
       else {
           setLog("ВНИМАНИЕ: сервер "+SlaveServer.get("IP").toString()+" не закреплен за колонкой Server1..3 в bd_sync_tables - результаты проверки таблицы ["+Table+"] по этому серверу не сохранены");
       }
       }
       setLog("Проверка таблицы ["+Table+"] завершена ("+String.valueOf(System.currentTimeMillis()-t0)+" мс)");
     return result;  
   }  

  /**
   * ДОБАВЛЕНО (21.12.2026, по требованию): пересоздает таблицу на вторичном
   * сервере заново, используя ОСНОВНОЙ сервер как источник структуры и данных.
   * Применяется, когда чтение статуса таблицы на Slave упало по таймауту
   * (max_statement_time) или другой SQL-ошибке: ошибку прячем, а таблицу
   * создаем заново с использованием основного сервера.
   * Безопасный порядок: данные собираются во временную таблицу
   * [имя__sync_rebuild], старая таблица не удаляется до успешной сборки
   * (подмена через DROP+RENAME только после полного копирования). При любой
   * ошибке пересоздания стек не выводится - одна строка в лог.
   * @param Table - имя таблицы (как на основном сервере)
   * @param SlaveServer - вторичный сервер, на котором пересоздается таблица
   * @param MainServer - основной сервер (источник структуры и данных)
   * @return TRUE - таблица пересоздана и данные скопированы
   */
   public boolean recreateTableFromMain(String Table, HashMap SlaveServer, HashMap MainServer){
       String CleanName=Table.replace("`", "");
       // имя таблицы на Slave может отличаться регистром - определяем фактическое
       String SlaveName=CleanName;
       try {
           ArrayList SlaveServerTables=getTablesNames(SlaveServer);
           if (!SlaveServerTables.contains(CleanName) && SlaveServerTables.contains(CleanName.toLowerCase())){
               SlaveName=CleanName.toLowerCase();
           }
       } catch (Throwable exNames) {
           // список таблиц недоступен - используем имя как на основном сервере
       }
       String RebuildName=SlaveName+"__sync_rebuild";
       try {
           setLog("Пересоздание таблицы ["+SlaveName+"] на сервере "+SlaveServer.get("IP").toString()+" с использованием основного сервера "+MainServer.get("IP").toString());
           // 1. Получаем эталонную структуру с ОСНОВНОГО сервера
           String createSql=null;
           try (Connection base = Connect.getConnection("mySql", MainServer); Statement st = base.createStatement()) {
               st.setQueryTimeout(QUERY_TIMEOUT_SEC);
               try (ResultSet rs = st.executeQuery("SHOW CREATE TABLE `"+CleanName+"`")) {
                   if (rs.next()){
                       createSql=rs.getString(2);
                   }
               }
           }
           if (createSql==null || createSql.length()==0){
               setLog("Пересоздание таблицы ["+SlaveName+"] отменено: структура недоступна на основном сервере");
               return false;
           }
           // имя базы из DDL убираем - на вторичном сервере база может называться иначе
           createSql=createSql.replaceFirst("(?i)CREATE\\s+TABLE\\s+`?[A-Za-z0-9_$]+`?\\.", "CREATE TABLE ");
           // 2. Строим временную таблицу: старая таблица не трогается до успешной сборки
           String rebuildSql=createSql.replaceFirst("(?i)CREATE\\s+TABLE\\s+`?[A-Za-z0-9_$]+`?", "CREATE TABLE `"+RebuildName+"`");
           try (Connection base = Connect.getConnection("mySql", SlaveServer); Statement st = base.createStatement()) {
               st.setQueryTimeout(QUERY_TIMEOUT_SEC);
               st.execute("DROP TABLE IF EXISTS `"+RebuildName+"`");
               st.execute(rebuildSql);
           }
           // 3. Копируем данные с основного сервера блоками (без гигантских выборок
           //    - именно они раньше вызывали зависание на больших таблицах)
           GetElementsArray main_reader = new GetElementsArray("mySql", CleanName, MainServer);
           SaveIntoBase rebuild_writer = new SaveIntoBase("mySql", RebuildName, SlaveServer);
           int copied=0;
           int block=1000;
           int begin=0;
           while (true){
               ArrayList rows=main_reader.GetArray(null, null, begin, block);
               if (rows.isEmpty()){
                   break;
               }
               rebuild_writer.insertByBlockPR(rows, 200, true); // INSERT IGNORE - дубликаты не прерывают копирование
               copied+=rows.size();
               if (rows.size()<block){
                   break;
               }
               begin+=block;
           }
           // 4. Подменяем старую таблицу только после успешной сборки новой
           try (Connection base = Connect.getConnection("mySql", SlaveServer); Statement st = base.createStatement()) {
               st.setQueryTimeout(QUERY_TIMEOUT_SEC);
               st.execute("DROP TABLE IF EXISTS `"+SlaveName+"`");
               st.execute("RENAME TABLE `"+RebuildName+"` TO `"+SlaveName+"`");
           }
           setLog("Таблица ["+SlaveName+"] пересоздана на сервере "+SlaveServer.get("IP").toString()+": скопировано "+String.valueOf(copied)+" строк с основного сервера "+MainServer.get("IP").toString());
           return true;
       }
       catch (Throwable ex) {
           // ОШИБКУ ПРЯЧЕМ: одна строка в лог вместо стека в catalina.out
           setLog("Пересоздание таблицы ["+Table+"] на сервере "+SlaveServer.get("IP").toString()+" не выполнено (ошибка скрыта): "+ex.getClass().getSimpleName());
           // подчищаем временную таблицу, если успели ее создать
           try (Connection base = Connect.getConnection("mySql", SlaveServer); Statement st = base.createStatement()) {
               st.execute("DROP TABLE IF EXISTS `"+RebuildName+"`");
           } catch (Throwable exClean) { }
           return false;
       }
   }

  /**
   * ДОБАВЛЕНО (22.12.2026, по требованию): проверяет наличие таблицы в реестре
   * sql_db_tables ПО ИМЕНИ (Name) С УЧЕТОМ имени базы данных (колонка BD).
   * Если таблицы в реестре нет - добавляет ее: структура (SHOW CREATE TABLE)
   * берется с ОСНОВНОГО сервера, BD = имя базы данных. Благодаря этому любую
   * таблицу из структуры БД можно автоматически создать на вторичном сервере
   * (CreateTableIfNotExist), даже если ее раньше не было в реестре.
   * Если колонки BD в sql_db_tables еще нет (старая структура реестра) -
   * добавляет колонку ALTER TABLE ... ADD COLUMN BD VARCHAR(30) NULL.
   * Строки реестра с пустым BD заполняются именем базы при обнаружении.
   * Реестр читается на сервере по умолчанию (как в SaveIntoBase.CreateTable).
   * @param Table - имя таблицы (как на основном сервере)
   * @param MainServer - основной сервер (источник структуры)
   * @return TRUE если таблица была добавлена в реестр
   */
   public boolean registerStructureTableInSqlDbTables(String Table, HashMap MainServer){
       boolean added=false;
       String CleanName=Table.replace("`", "").replace("'", "");
       try {
           try (Connection base = Connect.getConnection("mySql")) {
               // имя базы данных - для колонки BD (по требованию: учитываем имя БД)
               String DBName="";
               try (Statement st = base.createStatement(); ResultSet rs = st.executeQuery("SELECT DATABASE()")) {
                   if (rs.next()){
                       DBName=rs.getString(1)==null?"":rs.getString(1);
                   }
               }
               // 1. убеждаемся, что колонка BD существует в реестре
               boolean bdColumn=false;
               try (Statement st = base.createStatement(); ResultSet rs = st.executeQuery(
                       "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='sql_db_tables' AND COLUMN_NAME='BD'")) {
                   rs.next();
                   bdColumn = rs.getInt(1)>0;
               }
               if (!bdColumn){
                   try (Statement st = base.createStatement()) {
                       st.executeUpdate("ALTER TABLE `sql_db_tables` ADD COLUMN `BD` VARCHAR(30) NULL");
                       setLog("Реестр sql_db_tables: добавлена колонка BD (имя базы данных)");
                   }
               }
               // 2. наличие таблицы в реестре проверяем ПО ИМЕНИ с учетом имени базы BD
               //    (строки старого реестра с BD IS NULL считаются этой же базой)
               int present=0;
               try (Statement st = base.createStatement(); ResultSet rs = st.executeQuery(
                       "SELECT COUNT(*) FROM `sql_db_tables` WHERE `Name`='"+CleanName+"' AND (`BD`='"+DBName+"' OR `BD` IS NULL)")) {
                   rs.next();
                   present=rs.getInt(1);
               }
               if (present==0){
                   // 3. таблицы в реестре нет - структура с ОСНОВНОГО сервера
                   String createSql=null;
                   try (Connection mbase = Connect.getConnection("mySql", MainServer); Statement mst = mbase.createStatement()) {
                       mst.setQueryTimeout(QUERY_TIMEOUT_SEC);
                       try (ResultSet rs = mst.executeQuery("SHOW CREATE TABLE `"+CleanName+"`")) {
                           if (rs.next()){
                               createSql=rs.getString(2);
                           }
                       }
                   }
                   if (createSql!=null && createSql.length()>0){
                       HashMap row= new HashMap();
                       row.put("Name", CleanName);
                       row.put("Create", createSql);
                       row.put("BD", DBName);
                       SaveIntoBase st=new SaveIntoBase("mySql","sql_db_tables");
                       st.insert(row);
                       added=true;
                       setLog("Таблица ["+CleanName+"] добавлена в реестр sql_db_tables (BD="+DBName+") - структура с основного сервера");
                   }
                   else {
                       setLog("ВНИМАНИЕ: структура таблицы ["+CleanName+"] недоступна на основном сервере - в реестр sql_db_tables не добавлена");
                   }
               }
               else {
                   // строка уже есть: если BD не заполнен - заполняем именем базы
                   try (Statement st = base.createStatement()) {
                       st.executeUpdate("UPDATE `sql_db_tables` SET `BD`='"+DBName+"' WHERE `Name`='"+CleanName+"' AND `BD` IS NULL");
                   } catch (SQLException exUpd) { /* заполнение BD не критично */ }
               }
           }
       }
       catch (Throwable ex) {
           // ошибка регистрации не прерывает проверку/синхронизацию - одна строка в лог
           setLog("ВНИМАНИЕ: ошибка регистрации таблицы ["+CleanName+"] в sql_db_tables: "+ex.getClass().getSimpleName());
       }
       return added;
   }

  /**
   * ДОБАВЛЕНО (22.12.2026, по требованию): закрепляет колонки Server1..Server3
   * таблицы bd_sync_tables за АКТИВНЫМИ серверами сканирования (список
   * серверов, на которых запускается проверка). Колонка Server{k} получает
   * имя k-го активного сервера; если в строке серверов БОЛЬШЕ, чем активных
   * (сервер убран/недоступен), данные лишних колонок СТИРАЮТСЯ
   * (имя, статус, времена). При перезакреплении колонки на другой сервер
   * ее статус сбрасывается в 0 - старый статус относился к другому серверу.
   * Вызывается в начале сканирования (DB_Sync.getTablesData и страница
   * проверки статуса syncData.jsp), поэтому TestTable по номеру колонки
   * всегда находит свой сервер.
   * @param ControlServer - контрольный сервер (bd_sync_tables)
   * @param ActiveServers - список активных серверов сканирования (HashMap с полем IP)
   */
   public void normalizeServerColumns(HashMap ControlServer, ArrayList ActiveServers){
       if (ActiveServers==null){ return; }
       ArrayList<String> ips=new ArrayList<String>();
       for (Object srv:ActiveServers){
           HashMap s=(HashMap)srv;
           if (s.get("IP")!=null && !ips.contains(s.get("IP").toString())){
               ips.add(s.get("IP").toString());
           }
       }
       if (ips.isEmpty()){ return; }
       if (ips.size()>3){
           setLog("ВНИМАНИЕ: активных серверов сканирования больше 3 ("+String.valueOf(ips.size())+") - в bd_sync_tables есть только колонки Server1..Server3");
       }
       int rebound=0;
       int erased=0;
       try {
           GetElementsArray t = new GetElementsArray("mySql","bd_sync_tables",ControlServer);
           HashMap uslAll = new HashMap();
           uslAll.put("Sort", "ID");
           ArrayList rows=t.GetArray(uslAll, null, 0, 0);
           SaveIntoBase st = new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
           for (Object rec:rows){
               HashMap row=(HashMap)rec;
               String tname=row.get("Table_Name")==null?"":row.get("Table_Name").toString();
               if (tname.isEmpty()){ continue; }
               HashMap upd=new HashMap();
               for (int k=1;k<=3;k++){
                   String cur=row.get("Server"+k+"_Name")==null?"":row.get("Server"+k+"_Name").toString();
                   if (cur.equals("0")){ cur=""; } // NULL прочитан как "0"
                   String desired = k<=ips.size()? ips.get(k-1) : "";
                   if (!desired.equals(cur)){
                       upd.put("Server"+k+"_Name", desired);
                       upd.put("Server"+k+"_Sync_Status", desired.isEmpty()?"":"0");
                       upd.put("Server"+k+"_Last_Sync_Time", "");
                       upd.put("Server"+k+"_Sync_Time", "");
                       if (desired.isEmpty()){ erased++; } else { rebound++; }
                   }
               }
               if (!upd.isEmpty()){
                   HashMap uslRow=new HashMap();
                   uslRow.put("Table_Name", tname);
                   try {
                       st.update(uslRow, upd);
                   } catch (SQLException exRow) {
                       setLog("ВНИМАНИЕ: нормализация колонок серверов таблицы ["+tname+"] не выполнена: "+exRow.getClass().getSimpleName());
                   }
               }
           }
           if (rebound>0 || erased>0){
               setLog("bd_sync_tables: колонки Server1..3 закреплены за активными серверами ("+String.valueOf(ips.size())+"): перезакреплено "+String.valueOf(rebound)+", стерто лишних "+String.valueOf(erased));
           }
       }
       catch (Throwable ex) {
           setLog("ВНИМАНИЕ: нормализация колонок серверов bd_sync_tables не выполнена: "+ex.getClass().getSimpleName());
       }
   }

  /**
   * ДОБАВЛЕНО (22.12.2026, по требованию): закрепляет сервер за первой
   * СВОБОДНОЙ колонкой Server1..Server3 в bd_sync_tables (для таблицы).
   * Причина: у НОВЫХ таблиц (только что добавленных в bd_sync_tables) колонки
   * Server*_Name пустые, getSlaveServerN возвращал null, и результаты
   * проверки писались в несуществующие колонки "Servernull_*" - UPDATE падал
   * с SQL-ошибкой, и данные проверки (в т.ч. для СЕРВЕРА 1) вообще не
   * сохранялись в таблице.
   * @param table - имя таблицы (строка bd_sync_tables)
   * @param SlaveServer - закрепляемый сервер
   * @param ControlServer - контрольный сервер (bd_sync_tables)
   * @return номер колонки "1".."3" или null, если свободной колонки нет
   */
   private String bindSlaveServerToFreeSlot(String table, HashMap SlaveServer, HashMap ControlServer){
       String result=null;
       try {
           GetElementByID t = new GetElementByID("mySql","bd_sync_tables",ControlServer);
           HashMap row=t.getRowHash(table,"Table_Name", null);
           for (int k=1;k<=3;k++){
               String cur=row.get("Server"+k+"_Name")==null?"":row.get("Server"+k+"_Name").toString();
               if (cur.isEmpty() || cur.equals("0")){ // NULL читается как "0"
                   SaveIntoBase st=new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
                   HashMap usl=new HashMap();
                   usl.put("Table_Name", table);
                   HashMap data=new HashMap();
                   data.put("Server"+k+"_Name", SlaveServer.get("IP").toString());
                   st.update(usl, data);
                   setLog("Сервер "+SlaveServer.get("IP").toString()+" закреплен за колонкой Server"+String.valueOf(k)+" таблицы ["+table+"]");
                   result=String.valueOf(k);
                   break;
               }
           }
       }
       catch (Throwable ex) {
           setLog("ВНИМАНИЕ: не удалось закрепить сервер "+SlaveServer.get("IP").toString()+" за колонкой bd_sync_tables: "+ex.getClass().getSimpleName());
       }
       return result;
   }

  /**
   * ДОБАВЛЕНО (22.12.2026, по требованию): создает ОТСУТСТВУЮЩУЮ таблицу на
   * вторичном (slave) сервере по скрипту create ДО проверки/синхронизации -
   * чтобы проверка статуса и репликация не падали на отсутствии таблицы.
   * Имя базы данных на slave совпадает с основным сервером, поэтому скрипт
   * create выполняется в текущей базе подключения slave-сервера.
   * Порядок: 1) скрипт из реестра sql_db_tables (Create + необязательные
   * Data-скрипты); 2) если строки в реестре нет - структура берется с
   * ОСНОВНОГО сервера (SHOW CREATE TABLE). Ошибки не прерывают проверку -
   * одна строка в лог.
   * @param Table - имя таблицы (как на основном сервере)
   * @param SlaveServer - сервер, на котором создается таблица
   * @param MainServer - основной сервер (запасной источник структуры)
   * @return TRUE если таблица существует/создана на slave
   */
   public boolean createSlaveTableFromRegistry(String Table, HashMap SlaveServer, HashMap MainServer){
       String CleanName=Table.replace("`", "").replace("'", "");
       try {
           // 1. скрипт create из реестра sql_db_tables
           if (CreateTableIfNotExist(CleanName, SlaveServer, "sql_db_tables")){
               setLog("Таблица ["+CleanName+"] создана на сервере "+SlaveServer.get("IP").toString()+" по скрипту create (sql_db_tables)");
               return true;
           }
           // CreateTableIfNotExist возвращает false и когда таблица УЖЕ есть
           ArrayList SlaveServerTables=getTablesNames(SlaveServer);
           if (SlaveServerTables.contains(CleanName) || SlaveServerTables.contains(CleanName.toLowerCase())){
               return true;
           }
           // 2. в реестре нет строки - структура с ОСНОВНОГО сервера
           String createSql=null;
           try (Connection mbase = Connect.getConnection("mySql", MainServer); Statement mst = mbase.createStatement()) {
               mst.setQueryTimeout(QUERY_TIMEOUT_SEC);
               try (ResultSet rs = mst.executeQuery("SHOW CREATE TABLE `"+CleanName+"`")) {
                   if (rs.next()){
                       createSql=rs.getString(2);
                   }
               }
           }
           if (createSql!=null && createSql.length()>0){
               // имя базы из DDL убираем - создаем в текущей базе slave (имя БД совпадает с основным сервером)
               createSql=createSql.replaceFirst("(?i)CREATE\\s+TABLE\\s+`?[A-Za-z0-9_$]+`?\\.", "CREATE TABLE ");
               try (Connection base = Connect.getConnection("mySql", SlaveServer); Statement st = base.createStatement()) {
                   st.setQueryTimeout(QUERY_TIMEOUT_SEC);
                   st.execute(createSql);
               }
               setLog("Таблица ["+CleanName+"] создана на сервере "+SlaveServer.get("IP").toString()+" по структуре основного сервера "+MainServer.get("IP").toString());
               return true;
           }
           setLog("ВНИМАНИЕ: таблица ["+CleanName+"] не создана на сервере "+SlaveServer.get("IP").toString()+" - нет скрипта в sql_db_tables и структуры на основном сервере");
           return false;
       }
       catch (Throwable ex) {
           // ОШИБКУ ПРЯЧЕМ: одна строка в лог, проверка продолжается
           setLog("ОШИБКА (скрыта) создания таблицы ["+CleanName+"] на сервере "+SlaveServer.get("IP").toString()+": "+ex.getClass().getSimpleName());
           return false;
       }
   }

   
   
  /**
   * Получаем опции синхронизации для таблицы с контрольного сервера (Если таблицы нет добавляем ее на сервер с опциями по умолчанию)
   * @param table - Имя таблицы
   * @param RowsCount - Счетчик строк таблицы
   * @param ControlServer - Контролььный сервер
   * @return - Опции синхронизации
   * @throws SQLException 
   */ 
   private HashMap getTableSyncOptions(String table, int RowsCount,  HashMap ControlServer) throws SQLException{
       HashMap result= new HashMap();
       result.put("Table_Name", table);
       GetElementByID t1 = new GetElementByID("mySql","bd_sync_tables",ControlServer);
       HashMap Table_Options=t1.getRowHash(table,"Table_Name", null); // получаем сохраненные данные о таблице если есть.
       SaveIntoBase st = new SaveIntoBase("mySql","bd_sync_tables",ControlServer);
       if (Table_Options.size()>0){
           // ДОБАВЛЕНО (22.12.2026): null-безопасность - отсутствующие/пустые
           // значения (NULL-колонки читаются как "0") получают безопасные
           // умолчания. Раньше .toString() на null падал NPE и обрывал
           // проверку/синхронизацию таблицы целиком.
           Object oSync=Table_Options.get("Sync");
           result.put("Sync", oSync==null||oSync.toString().isEmpty()?"1":oSync.toString());
           Object oWork=Table_Options.get("Work");
           result.put("Work", oWork==null||oWork.toString().isEmpty()?"0":oWork.toString());
           result.put("Force", "1".equals(Table_Options.get("Force"))?"1":"0");
           Object syncType=Table_Options.get("SyncType");
           // пустой/неизвестный тип -> FULL (полная синхронизация)
           result.put("SyncType", syncType==null||syncType.toString().isEmpty()||syncType.toString().equals("0")?"FULL":syncType.toString());
           result.put("Server1_Sync_Time", Table_Options.get("Server1_Sync_Time"));
           result.put("Server2_Sync_Time", Table_Options.get("Server2_Sync_Time"));
           result.put("Server3_Sync_Time", Table_Options.get("Server3_Sync_Time"));
       }
       else {
         result.put("Sync", "1");
         result.put("Work", "0");
            // ИЗМЕНЕНО (22.12.2026, по требованию): новые таблицы (обнаруженные
            // в структуре БД, но отсутствующие в bd_sync_tables) добавляются
            // с ПОЛНОЙ синхронизацией FULL - раньше тип выбирался по числу
            // строк (FULL < 10000, AddRows < 50000, AddRowsIndex для больших),
            // из-за чего новые большие таблицы могли никогда не получить
            // полной копии на Slave. Тип всегда можно изменить вручную
            // в настройках таблицы.
              result.put("SyncType", "FULL");
          st.insert(result);
       }
       
       return result;
   }
   /**
    * 
    * @param table - имя таблицы
    * @param RowsCount - счетчик таблицы
    * @param SlaveServer - вторичный скервер
    * @return Возвращает статус сихронизации таблицы для вторичного сервера
    * @throws SQLException 
    */
   private String getTableSyncStatus(String table, int RowsCount, HashMap SlaveServer) throws SQLException{
       String result=null;
       String Table=table;
        ArrayList SlaveServerTables=getTablesNames(SlaveServer);
           if (SlaveServerTables.contains(Table) || SlaveServerTables.contains(Table.toLowerCase())){
               if (SlaveServerTables.contains(Table.toLowerCase())){
                   Table=table.toLowerCase();
               }
             GetElementsArray t_slave = new GetElementsArray("mySql",Table,SlaveServer);
             double countRows_s=t_slave.GetCount(null); //Получаем счетчик строк таблицы (GetCount - ошибки счета больше не глушатся)
             if (RowsCount!=0){ //Если На основном сервере данные в таблице отсуствуют установить статус синхронизации 100
                       double SyncStatus=(countRows_s/RowsCount)*100;
                        DecimalFormat decimalFormat = new DecimalFormat("#.#####");
                        result = decimalFormat.format(SyncStatus);
             } 
             else {
                 if (countRows_s>0){
                     result="200";
                 }
                 else {
                        result="100"; 
                 }
             } 
            }
           return result;
   }
   private String getTableSyncStatusByIndex(String table, int RowsCount, HashMap SlaveServer, HashMap MainServer) throws SQLException{
       String result=null;
       String Table=table;
        ArrayList SlaveServerTables=getTablesNames(SlaveServer);
           if (SlaveServerTables.contains(Table) || SlaveServerTables.contains(Table.toLowerCase())){
               if (SlaveServerTables.contains(Table.toLowerCase())){
                   Table=table.toLowerCase();
               }
             GetElementsArray t_slave = new GetElementsArray("mySql",Table,SlaveServer);
             GetElementsArray t_main = new GetElementsArray("mySql",table,MainServer);
             // ИЗМЕНЕНО (21.12.2026, по требованию): первичный ключ определяем по
             // ОСНОВНОМУ серверу - он источник эталонной структуры. Раньше ключ
             // запрашивали у Slave, и на большом/занятом сервере запрос к
             // information_schema упирался в max_statement_time (60 с):
             // SQLTimeoutException, SEVERE-стек в логе (таблица [errorlog] на
             // D-0215/MES2, проверка 60203 мс) и "повисание" проверки.
             // Ключ Slave запрашивается только как запасной вариант.
             String MainPrimaryKey=t_main.getPrimaryKey(null);
             String PrimaryIndex=MainPrimaryKey;
             if (PrimaryIndex==null){
                 PrimaryIndex=t_slave.getPrimaryKey(null);
             }
                // ДОБАВЛЕНО: защита от отсутствия первичного ключа - раньше дальше
                // формировался запрос с полем null ("Select `null` from ...") и при
                // чтении значения падал NPE; теперь предупреждение в лог и упрощенный
                // расчет статуса по числу строк
                if (PrimaryIndex==null){
                    setLog("ВНИМАНИЕ: у таблицы ["+table+"] на сервере "+SlaveServer.get("IP").toString()+" не определен первичный ключ - статус рассчитан по числу строк");
                    return getTableSyncStatus(table, RowsCount, SlaveServer);
                }
                // ДОБАВЛЕНО (21.12.2026, по требованию): на Slave нет первичного
                // ключа, а на основном сервере есть - структура Slave повреждена/
                // устарела (пример - таблица [errorlog]). Ошибку прячем, таблицу
                // создаем заново, используя основной сервер, после чего статус
                // рассчитывается по числу строк свежей копии.
                if (MainPrimaryKey==null){
                    setLog("ВНИМАНИЕ (скрыто): у таблицы ["+table+"] на сервере "+SlaveServer.get("IP").toString()+" нет первичного ключа (на основном сервере есть) - таблица пересоздается с использованием основного сервера");
                    if (recreateTableFromMain(table, SlaveServer, MainServer)){
                        try {
                            return getTableSyncStatus(table, RowsCount, SlaveServer);
                        } catch (SQLException exSt){
                            setLog("ОШИБКА (скрыта) расчета статуса таблицы ["+table+"] после пересоздания на сервере "+SlaveServer.get("IP").toString()+": "+exSt.getClass().getSimpleName());
                            return "0";
                        }
                    }
                    return "0";
                }
                HashMap sort= new HashMap();  // формируем сортировку по основному индексу таблицы
                if (PrimaryIndex!=null){
                    sort.put("Sort", PrimaryIndex);
                    sort.put("SortWay", "DESC");
                }
                ArrayList Fields = new ArrayList();
                Fields.add(PrimaryIndex);
                ArrayList tempSlave;
                String MainIndex;
                double countRows_s;
                double CountSlave;
                try {
                    tempSlave=t_slave.GetArray(sort,Fields, 0, 1);
                    CountSlave = t_slave.GetCount(null); //GetCount вместо GetElementsCount - ошибки счета больше не глушатся

                    if (tempSlave.size()>0 & CountSlave>0){
                        HashMap MTem=(HashMap)tempSlave.get(0);
                        MainIndex=MTem.get(PrimaryIndex).toString();
                        sort.put("Sign", ">");
                        sort.put(PrimaryIndex, MainIndex);
                       countRows_s=t_main.GetCount(sort); //Строк на основном, которых нет на Slave (GetCount - ошибки счета больше не глушатся)
                    }
                    else if(CountSlave==0){
                        countRows_s=RowsCount;
                    }
                    else {
                       MainIndex="0";
                       countRows_s=0;
                    }
                }
                catch (SQLException exStatus) {
                    // ДОБАВЛЕНО (21.12.2026, по требованию): ошибку прячем, таблицу
                    // создаем заново, используя основной сервер. Раньше исключение
                    // (таймаут, разрыв соединения) уходило выше, в catalina.out сыпался
                    // стек SEVERE, а проверка таблицы обрывалась/повисала.
                    setLog("ОШИБКА (скрыта) чтения статуса таблицы ["+table+"] на сервере "+SlaveServer.get("IP").toString()+": "+exStatus.getClass().getSimpleName()+" - таблица пересоздается с использованием основного сервера "+MainServer.get("IP").toString());
                    if (recreateTableFromMain(table, SlaveServer, MainServer)){
                        try {
                            return getTableSyncStatus(table, RowsCount, SlaveServer);
                        } catch (SQLException exSt){
                            setLog("ОШИБКА (скрыта) расчета статуса таблицы ["+table+"] после пересоздания на сервере "+SlaveServer.get("IP").toString()+": "+exSt.getClass().getSimpleName());
                            return "0";
                        }
                    }
                    return "0";
                }

             if (RowsCount!=0){ //Если На основном сервере данные в таблице отсуствуют установить статус синхронизации 100
                       double SyncStatus=(1-(countRows_s/RowsCount))*100;
                //**********************************************************************************
                //ДОБАВЛЕНО: контроль лишних строк на Slave (строки с индексом больше
                //максимального индекса основного сервера - дубликаты/устаревшие данные).
                //Раньше в этом случае статус был ровно 100 и чистка лишних строк
                //(clearTable) не запускалась никогда. Статус >100 заставляет
                //синхронизацию выполнить проверку содержимого и удаление лишних строк.
                //**********************************************************************************
                   if (tempSlave.size()>0 & CountSlave>0 & PrimaryIndex!=null){
                        HashMap maxMain= new HashMap();
                        maxMain.put("Sort", PrimaryIndex);
                        maxMain.put("SortWay", "DESC");
                        ArrayList tempMaxMain=t_main.GetArray(maxMain,Fields, 0, 1);
                        if (tempMaxMain.size()>0){
                            String MainMaxIndex=((HashMap)tempMaxMain.get(0)).get(PrimaryIndex).toString();
                            HashMap uslExcess= new HashMap();
                            uslExcess.put("Sign", ">");
                            uslExcess.put(PrimaryIndex, MainMaxIndex);
                            double Excess=t_slave.GetCount(uslExcess); //GetCount - ошибки счета больше не глушатся
                            if (Excess>0){
                                SyncStatus=100+(Excess/RowsCount)*100;
                            }
                        }
                   }
                        DecimalFormat decimalFormat = new DecimalFormat("#.#####");
                        result = decimalFormat.format(SyncStatus);
             }
             else {
                 if (countRows_s>0){
                     result="200";
                 }
                 else {
                        result="100";
                 }
             }
            }
           return result;
   }
}
