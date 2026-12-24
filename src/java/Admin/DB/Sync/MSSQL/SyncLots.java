/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import Admin.DB.BDService;
import Admin.DB.Connect.Connect;
import Admin.DB.Sync.SyncLogHub;
import Utils.Utility;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Set;
import java.util.Vector;
import java.util.logging.Level;
import java.util.logging.Logger;
import Admin.DB.Read.GetElementsArray;
import Admin.DB.Write.SaveIntoBase;
import Admin.Servers.ServerDate;
import Admin.Servers.Servers;
import java.text.DecimalFormat;
import java.util.Arrays;
import java.util.LinkedHashMap;
import org.apache.commons.lang.StringUtils;
import servlets.Options.NPK2ServerConstants;
import servlets.service.Loging;
import servlets.service.Mail;
import servlets.service.MailBoxes;

/**
 *
 * @author dima
 */
public class SyncLots {
    private final HashMap TableFields;
    private HashMap TableNames;
    private final String TableSql;
    private String Source;
    private String Target;
    private HashMap Count;
    private ArrayList log;
    private HashMap MainServer;
    private HashMap ControlServer;
    public SyncLots(String Table){
        log= new ArrayList();
         TableSql=Table;
        setTables();
        getMYSQLServers();
        try {
            testControlServertables();
        } catch (SQLException ex) {
            sqlError("проверки таблиц контрольного сервера", ex);
        }
       
        TableFields=getTableFields();
        Source="MSSql";
        Target="mySql";
        Count=new HashMap();
        Count.put("MySQL", 0);
        Count.put("MSSQL", 0);
       
        
}
   public SyncLots(String Table,String source, String target, boolean AutoFields){
       log= new ArrayList();
       TableSql=Table;
        Source=source;
        Target=target;
         setTables();
        getMYSQLServers();
        try {
            testControlServertables();
        } catch (SQLException ex) {
            sqlError("проверки таблиц контрольного сервера", ex);
        }
        
         if (AutoFields){
           TableFields=getTableFields();  
         }
         else {
             switch (Table) {
                 case ("LotRK"):
                    TableFields=LotsFields(); 
                 break;
                 default:
                    TableFields=getTableFields();
                 break;
             }
                   
         }
       Count=new HashMap();
        Count.put("MySQL", 0);
        Count.put("MSSQL", 0); 
        
 } 
   
   private HashMap LotsFields(){
       HashMap result= new HashMap();
       result.put("LotCode", "КодПартииЗаказаRQ");
       result.put("ID", "Код");
       result.put("Use", "Включить");
       result.put("Count", "Количество");
       result.put("Извещение", "КодПартииИзвещенияRQ"); 
       return result;
   }
   private void setTables(){
        TableNames= getTableNamesMap();
   }
   /**
    * Карта соответствия таблиц синхронизации: имя таблицы mySQL -> имя таблицы MSSQL.
    * Статический метод без обращения к БД (используется и проверками состояния).
    * @return HashMap соответствий
    */
   public static HashMap getTableNamesMap(){
        HashMap TableNames= new HashMap();
        TableNames.put("Извещение", "ИзвещениеЗаказЗапрос");
        TableNames.put("msk_rk", "мск");
        TableNames.put("DEPARTMENT", "DEPARTMENT");
        TableNames.put("nomeklatura_rk", "Номенклатура");
        TableNames.put("resonatorType_RQ", "НомРКНомера");
        TableNames.put("LotRK", "ИзвещенияЗаказыНомераИзделий");
        TableNames.put("заказы1с_новые", "Заказы1СНовые");
        return TableNames;
   }
 
   private void log_text(String mes){
       log.add(mes);
       System.out.println(mes);
       SyncLogHub.log(SyncLogHub.MSSQL, mes);
   }
   /** Запись уровня "предупреждение" в живой лог (консоль и журнал сохранены). */
   private void log_warn(String mes){
       log.add(mes);
       System.out.println(mes);
       SyncLogHub.logWarn(SyncLogHub.MSSQL, mes);
   }
   /** Запись уровня "ошибка" в живой лог (консоль и журнал сохранены). */
   private void log_error(String mes){
       log.add(mes);
       System.out.println(mes);
       SyncLogHub.logError(SyncLogHub.MSSQL, mes);
   }
   /** Максимум построчных записей лога удалений за один цикл (защита от затирания живого лога). */
   private static final int LOG_DELETE_DETAIL_LIMIT = 100;

   /**
    * Слияние строки mySQL (LotRK) со строкой MSSQL (ИзвещенияЗаказыНомераИзделий),
    * существующей с тем же первичным ключом. MSSQL - источник истины БЕЗ ИСКЛЮЧЕНИЙ:
    * при любом отличии значения колонки (в том числе ПУСТОЕ извещение в MSSQL)
    * в mySQL записывается значение MSSQL - после синхронизации значения колонок
    * обеих таблиц совпадают. Пустое/null/"0" извещение MSSQL записывается в mySQL
    * как "0" (конвенция LotRK: "0" = извещения нет); Use при null в MSSQL - "0".
    *
    * Метод чистый (без БД и логов) - покрыт юнит-тестами SyncLotsMergeTest.
    * @param myRow строка mySQL (модифицируется): ID, LotCode, Numbers, Use, Извещение
    * @param rqRow строка MSSQL: Код, КодПартииЗаказаRQ, НомераИзделий, Включить, КодПартииИзвещенияRQ
    * @return true - строка изменена (нужно добавить в UPDATE_SQL)
    */
   static boolean mergeMySQLRowFromRQ(HashMap myRow, HashMap rqRow){
       boolean changed=false;
       //---- извещение: любое отличие -> значение MSSQL (пустое -> "0") ----
       String rqNotice = rqRow.get("КодПартииИзвещенияRQ")==null ? "" : rqRow.get("КодПартииИзвещенияRQ").toString().trim();
       if (rqNotice.equals("0")){ rqNotice=""; }
       String myNotice = myRow.get("Извещение")==null ? "" : myRow.get("Извещение").toString().trim();
       if (myNotice.equals("0")){ myNotice=""; }
       if (!rqNotice.equals(myNotice)){
           myRow.put("Извещение", rqNotice.isEmpty() ? "0" : rqNotice);
           changed=true;
       }
       //---- флаг включения: Включить -> Use (null в MSSQL = "0") ----
       String rqUse = rqRow.get("Включить")==null ? "0" : rqRow.get("Включить").toString().trim();
       String myUse = myRow.get("Use")==null ? "" : myRow.get("Use").toString().trim();
       if (!rqUse.equals(myUse)){
           myRow.put("Use", rqUse);
           changed=true;
       }
       //---- код партии заказа ----
       String rqLot = rqRow.get("КодПартииЗаказаRQ")==null ? "" : rqRow.get("КодПартииЗаказаRQ").toString().trim();
       String myLot = myRow.get("LotCode")==null ? "" : myRow.get("LotCode").toString().trim();
       if (!rqLot.equals(myLot)){
           myRow.put("LotCode", rqLot);
           changed=true;
       }
       //---- номера изделий (пустой набор в MSSQL тоже переносится) ----
       String rqNumbers = rqRow.get("НомераИзделий")==null ? "" : rqRow.get("НомераИзделий").toString();
       String myNumbers = myRow.get("Numbers")==null ? "" : myRow.get("Numbers").toString();
       if (!rqNumbers.equals(myNumbers)){
           myRow.put("Numbers", rqNumbers);
           changed=true;
       }
       //---- счётчик (Количество -> Count): значение MSSQL НЕ-integer (мусор/
       // пустое/дробное/текстовое) записывается в mySQL как 0; целое
       // переносится как есть ----
       String rqCount = normalizeCount(rqRow.get("Количество"));
       String myCount = normalizeCount(myRow.get("Count"));
       if (!rqCount.equals(myCount)){
           myRow.put("Count", rqCount);
           changed=true;
       }
       return changed;
   }

   /**
    * Нормализация значения счётчика для колонки Count таблицы LotRK
    * (mySQL): целое число (в т.ч. с пробелами и знаком) возвращается как
    * строка целого; всё остальное (null, пустое, дробное, текстовый мусор)
    * -> "0". Требование постановки: при синхронизации LotRK, если значение
    * счётчика в MSSQL имеет тип НЕ integer, оно заменяется на 0 (count
    * в mysql). Метод чистый - покрыт юнит-тестами SyncLotsMergeTest.
    * @param raw значение счётчика (Количество из MSSQL / Count из mySQL)
    * @return строка целого числа ("0" - если значение не integer)
    */
   static String normalizeCount(Object raw){
       if (raw == null){
           return "0";
       }
       String s = raw.toString().trim();
       if (s.length() == 0){
           return "0";
       }
       try {
           long v = Long.parseLong(s);
           return String.valueOf(v);
       } catch (NumberFormatException ex) {
           return "0";
       }
   }

   /** Нормализованное извещение mySQL для записи в MSSQL: пустое/"0" -> "0" ("0" = извещения нет). */
   static String noticeForRQ(Object myNotice){
       String s = myNotice==null ? "" : myNotice.toString().trim();
       return (s.isEmpty() || s.equals("0")) ? "0" : s;
   }

   /**
    * Предупреждение о дубликатах/пропусках дубликатов: живой лог (уровень
    * "предупреждение") + письмо в ящик main_warning почтового сервера
    * (категория warning, как в MailBoxes). Сбой отправки почты не влияет
    * на синхронизацию - фиксируется в журнале ошибок.
    * @param subject тема письма / строка лога
    * @param detail подробности (перечень строк)
    */
   private void warnDupMail(String subject, String detail){
       // Отметка для оценки LLM (классификатор писем на почтовом сервере
       // раскладывает по ключевым словам): явный тег уровня сообщения.
       // «Warning (Предупреждение)» в теме и начале текста.
       String tagged = "[Warning (Предупреждение)] " + subject;
       log_warn(tagged + (detail == null || detail.isEmpty() ? "" : "\n" + detail));
       String body = (detail == null || detail.isEmpty())
               ? tagged
               : tagged + "\n\n" + detail;
       try {
           Mail mm = new Mail();
           boolean sent = mm.sendText(null, MailBoxes.getAddress(MailBoxes.BOX_MAIN_WARNING),
                   NPK2ServerConstants.EMAIL, tagged, body);
           if (!sent && Mail.getLastError() != null && !Mail.getLastError().isEmpty()){
               System.err.println("SyncLots: не отправлено предупреждение на почту (" + Mail.getLastError() + ")");
           }
       } catch (Throwable t) {
           // почта недоступна - синхронизация продолжается, предупреждение уже в логах
           System.err.println("SyncLots: ошибка отправки предупреждения на почту: " + t.toString());
       }
   }

   /**
    * Единая обработка ошибки SQL: запись уровня "ошибка" в живой лог
    * (обязательно для ЛЮБОЙ ошибки записи/чтения БД) + журнал JVM.
    */
   private void sqlError(String operation, SQLException ex){
       log_error("ОШИБКА " + operation + ": " + ex.toString());
       Logger.getLogger(SyncLots.class.getName()).log(Level.SEVERE, null, ex);
   }
   public HashMap getMainServer(){
       return MainServer;
   }
   public HashMap getControlServer(){
       return ControlServer;
   }
   /**
    * 
   
    * @param TableName - Название таблицы
    * @return Вовращает данные опций синхронизации таблица synctablesrq
    * @throws SQLException 
    */
   public HashMap getTablesSyncOptions(String TableName) throws SQLException{
       String table="SyncTablesRQ";
       log_text("Проверка синхронизации таблицы "+TableName);
       long start=System.currentTimeMillis();
       HashMap result= new HashMap();
       BDService db= new BDService("mySql");
       ArrayList AllTables=db.getTablesNames(ControlServer);
       if (AllTables.contains(table.toLowerCase())){
          table=table.toLowerCase(); 
       }
       GetElementsArray t= new GetElementsArray("mySql",table, ControlServer);  
       HashMap usl= new HashMap();
       usl.put("Name", TableName);
       ArrayList temp=t.GetArray(usl, null, 0, 1);
       if (temp.size()>0){
           result=(HashMap)temp.get(0);
       }
     log_text("Проверка наличия таблицы на сервере "+TableName);  
   //Проверяем наличие таблицы на сервере и если нужно создаем    
       ArrayList MainServerTables=db.getTablesNames(MainServer);
       String Main_Table=TableName;
       if (MainServerTables.contains(Main_Table)){
           Main_Table=TableName;
       }
       else if(MainServerTables.contains(Main_Table.toLowerCase())){
           Main_Table=TableName.toLowerCase();
       }
       else {
           log_text("Создаем таблицу на сервере "+TableName+"  Сервер IP "+MainServer.get("IP").toString());  
           db.CreateTableIfNotExist(TableName.toLowerCase(), MainServer);
           Main_Table=TableName.toLowerCase();
       }
     //Проверяем статус синхронизации
     log_text("Проверяем статус синхронизации");
       GetElementsArray t_main= new GetElementsArray("mySql",Main_Table, MainServer);
       double main_count=t_main.GetCount(null);
       GetElementsArray t_ms= new GetElementsArray("MSSql",TableNames.get(TableName).toString());
       double ms_count=t_ms.GetCount(null);
       String Sync_Status_Str=null;
       if (ms_count!=0){ //Если На основном сервере данные в таблице отсуствуют установить статус синхронизации 100
                       double SyncStatus=(main_count/ms_count)*100;
                        DecimalFormat decimalFormat = new DecimalFormat("#.#####");
                        Sync_Status_Str = decimalFormat.format(SyncStatus);
                        Sync_Status_Str=Sync_Status_Str.replace(",", ".");
             } 
             else {
                 if (main_count>0){
                     Sync_Status_Str="200";
                 }
                 else {
                        Sync_Status_Str="100"; 
                 }
             } 
      log_text("Статус "+Sync_Status_Str+" Строк mySQL "+String.valueOf(main_count)+" Строк MSSQL "+String.valueOf(ms_count));
      long stop=System.currentTimeMillis()-start;
      
       result.put("Sync_Status", Sync_Status_Str);
   //Сохраняем результаты в БД    
       SaveIntoBase st = new SaveIntoBase("mySql",table, ControlServer);
       st.update(usl, result);
       log_text("Время проверки "+String.valueOf(stop));
       return result;
   }
   /**
    * Нормализация типа синхронизации из колонки Sync_Type (synctablesrq):
    * NULL/пусто = "" - штатный инкрементальный режим (не "Full", не "Add"),
    * ветка выбирается по статусу синхронизации. Раньше пустая колонка давала
    * NullPointerException в SyncLotsRun.run (все таблицы кроме LotRK).
    * @param raw значение Sync_Type из строки synctablesrq (может быть null)
    * @return "Full", "Add" или "" (инкрементальный)
    */
   public static String normalizeSyncType(Object raw){
       return raw==null ? "" : raw.toString().trim();
   }
  /**
   * Выводить основной и контролный сервера mysql
   */
   public void getMYSQLServers(){
       long start=System.currentTimeMillis();
       Servers sr= new Servers();
       HashMap servers=sr.getMYSQLServers();
       HashMap MainServerD=(HashMap)servers.get("Main");
       MainServer=(HashMap)MainServerD.get("Server");
       log_text("Определен основной сервер mySql IP "+MainServer.get("IP").toString()+" Чтение "+MainServerD.get("ReadTime").toString()+" Запись  "+MainServerD.get("WriteTime").toString());
       log_text("Лог проверки сервера");
       log.addAll((ArrayList)MainServerD.get("LOG"));
       HashMap ControlServerD=(HashMap)servers.get("Control");
       ControlServer = (HashMap)ControlServerD.get("Server");
       log_text("Определен контрольный сервер mySql IP "+ControlServer.get("IP").toString()+" Чтение "+ControlServerD.get("ReadTime").toString()+" Запись  "+ControlServerD.get("WriteTime").toString());
       log_text("Лог проверки сервера");
       log.addAll((ArrayList)ControlServerD.get("LOG"));
       long stop=System.currentTimeMillis()-start;
       log_text("Длительность "+String.valueOf(stop));
   }
   /**
    * Проверяет наличие на Контрольном сервере всех необходимых таблиц и если нужно создает
    * @throws SQLException 
    */
   public void testControlServertables() throws SQLException{
   //********************************************************************************************
// Проверка наличия необходимых таблиц на контрольном сервере и при необходимости их создание
//******************************************************************************************** 
 BDService db= new BDService("mySql");
   log_text("Проверка наличия таблиц на сервере");
    for (String str:NPK2ServerConstants.ControlServerTablesList){
      if(db.CreateTableIfNotExist(str, ControlServer)){
          log_text("Таблица "+str +" создана на сервере "+ ControlServer.get("IP").toString());
       }
      }  
   }
   
 
   public ArrayList AddRowIndex(String TableName, HashMap CurrentTable, String syncType) throws SQLException{
       // ДОБАВЛЕНО: пустой/null тип синхронизации = штатный инкрементальный
       // режим (Sync_Type в synctablesrq у большинства таблиц не заполнен)
       if (syncType==null){
           syncType="";
       }
       BDService db= new BDService("mySql");
   log_text("Начата синхронизация таблицы MSSQL "+CurrentTable.get("Name").toString()+"   "+ServerDate.getDB_STR());
   Admin.DB.Sync.SyncProgress.start(SyncLogHub.MSSQL, TableName, "проверка статуса синхронизации");
        long start=System.currentTimeMillis();
       //********************************************************************************************
// Проверка наличия необходимых таблиц на контрольном сервере и при необходимости их создание
//******************************************************************************************** 
  // testControlServertables();
 //Определяем опции синхронизации
  log_text("определяем статус синхронизации");
  double SyncStatus=Double.valueOf(CurrentTable.get("Sync_Status").toString());
  SaveIntoBase st_slave= new SaveIntoBase("mySql",TableName,MainServer);
  GetElementsArray main= new GetElementsArray("MSSql",TableNames.get(CurrentTable.get("Name").toString()).toString()); 
  GetElementsArray slave= new GetElementsArray("mySql",TableName,MainServer); 
  ArrayList Table_Main_Data= new ArrayList();
  if ((SyncStatus<100 & !syncType.equals("Full")) || (syncType.equals("Add"))){  
              log_text("Выбрано добавление строк");
                String PrimaryIndex=slave.getPrimaryKey(null);  
                HashMap sort= new HashMap();  // формируем сортировку по основному индексу таблицы
                if (PrimaryIndex!=null){
                    sort.put("Sort", PrimaryIndex);
                    sort.put("SortWay", "DESC");
                }
                ArrayList Fields = new ArrayList();
                Fields.add(PrimaryIndex);
                ArrayList tempMain=slave.GetArray(sort,Fields, 0, 1);
                String MainIndex;
                if (tempMain.isEmpty())
                {
                  MainIndex = "0";  
                }else {
                   HashMap MTem=(HashMap)tempMain.get(0);
                   MainIndex=MTem.get(PrimaryIndex).toString(); 
                }
                
                HashMap usl2 = new HashMap();
                usl2.put("Sign", ">");
                String PrimaryKey_Main=(String) Utils.Utility.getKeyByValue(TableFields,PrimaryIndex);
                usl2.put(PrimaryKey_Main, MainIndex);
                int rowCount=main.GetCount(usl2);
                int totalRows=rowCount; // для расчета процента (rowCount уменьшается в цикле)
                int bdCount=0;
                    while(rowCount>0){
                         log_text("Начато чтение данных... "+ServerDate.getTime());
                         usl2.put("Sort",PrimaryKey_Main);
                         usl2.put("Sign", ">");
                         Table_Main_Data=main.GetArray(usl2, null, bdCount, 2000);
                         log_text("Завершено чтение данных... "+ServerDate.getTime());
                         log_text("Начало записи данных в  "+ CurrentTable.get("Name").toString()+ " сервера "+MainServer.get("IP").toString()+"  "+ServerDate.getTime()+" Диапазон "+String.valueOf(bdCount)+"..."+ String.valueOf(bdCount+2000));
                         st_slave.insertByBlockPR(ChangeFieldsAR(Table_Main_Data), 50, true); // INSERT IGNORE: дубликаты не прерывают синхронизацию
                         Table_Main_Data=null;
                         System.gc();
                         bdCount=bdCount+2000;
                         rowCount=rowCount-2000;
                         log_text("Запись данных  завершена в  "+ CurrentTable.get("Name").toString()+ " сервера "+MainServer.get("IP").toString()+"  "+ServerDate.getTime());
                        // прогресс: поблочная запись MSSQL -> mySQL ~ 10-95%
                        Admin.DB.Sync.SyncProgress.set(SyncLogHub.MSSQL, TableName,
                                10+(totalRows>0?bdCount*85/totalRows:85), "перенос блоков MSSQL -> mySQL ("+String.valueOf(bdCount)+" из "+String.valueOf(totalRows)+")");

                    }
  }
  else if((SyncStatus>100.2 & !syncType.equals("Add")) || syncType.equals("Full")){
      log_text("Выбрано полная синхронизация");
//**************************************************************************************
// ИСПРАВЛЕНО (безопасность данных при сбое): раньше выполнялся TRUNCATE таблицы
// mySQL и затем поэтапная запись. При сбое в середине таблица оставалась частично
// заполненной. Теперь очистка и запись выполняются в ОДНОЙ транзакции - при любой
// ошибке выполняется ROLLBACK и данные остаются в исходном состоянии.
//**************************************************************************************
      int bdCount=0;
      int count=main.GetCount(null);
      int totalRows=count; // для расчета процента (count уменьшается в цикле)
      Connection base=Connect.getConnection("mySql", MainServer);
      boolean oldAutoCommit=base.getAutoCommit();
      try {
          base.setAutoCommit(false);
          try (Statement delSt = base.createStatement()) {
              delSt.executeUpdate("DELETE FROM `"+TableName+"`");
          }
          log_text("Таблица "+TableName+" очищена в транзакции, всего строк в источнике "+String.valueOf(count));
                   while(count>0){
                     log_text("Начато чтение данных... "+ServerDate.getTime());
                    Table_Main_Data=main.GetArray(null, null, bdCount, 2000);
                    log_text("Завершено чтение данных... "+ServerDate.getTime());
                    log_text("Начало записи данных в  "+ CurrentTable.get("Name").toString()+ " сервера "+MainServer.get("IP").toString()+"  "+ServerDate.getTime()+" Диапазон "+String.valueOf(bdCount)+"..."+ String.valueOf(bdCount+2000));
                    st_slave.insertByBlockPR(ChangeFieldsAR(Table_Main_Data), 100, true, base);
                    bdCount=bdCount+2000;
                    count=count-2000;
                    log_text("Запись данных  завершена в  "+ CurrentTable.get("Name").toString()+ " сервера "+MainServer.get("IP").toString()+"  "+ServerDate.getTime());
                    // прогресс: полная замена таблицы ~ 10-95%
                    Admin.DB.Sync.SyncProgress.set(SyncLogHub.MSSQL, TableName,
                            10+(totalRows>0?bdCount*85/totalRows:85), "полная замена таблицы ("+String.valueOf(bdCount)+" из "+String.valueOf(totalRows)+")");
                   }
          base.commit();
          log_text("Транзакция зафиксирована - таблица "+TableName+" заменена данными MSSQL "+ServerDate.getTime());
      } catch (SQLException transEx) {
          try {
              base.rollback();
              log_error("ОШИБКА - выполнен ROLLBACK, таблица "+TableName+" на сервере "+MainServer.get("IP").toString()+" не изменена");
          } catch (SQLException ex2) {
              sqlError("отката транзакции " + TableName, ex2);
          }
          throw transEx;
      } finally {
          try {
              base.setAutoCommit(oldAutoCommit);
          } catch (SQLException ex2) {
              sqlError("восстановления autocommit после сбоя транзакции", ex2);
          }
          base.close();
      }
  }   
  
  long stop=System.currentTimeMillis()-start;
  CurrentTable.put("Sync_Status", "100");
  CurrentTable.put("Duration", String.valueOf(stop));
  CurrentTable.put("Work", "false");
  CurrentTable.put("LastSync", ServerDate.getDB_STR());
  HashMap usl = new HashMap();
  usl.put("Name",CurrentTable.get("Name").toString());
  SaveIntoBase st_control= new SaveIntoBase("mySql","synctablesrq",ControlServer);
  st_control.UpdatePR(usl,CurrentTable,"control");
  Admin.DB.Sync.SyncProgress.done(SyncLogHub.MSSQL, TableName);
       return log;
   }  /**
   * Удаляем пустые записи и дубликаты из данных таблицы RQ (MSSQL).
   * Реализация вынесена в LotDedup (O(N), без утечек дублей, детерминированный
   * результат) - см. docs/db_sync_changes.md. Правила: мусорные строки (без
   * кода партии/номеров) и дубликаты "код партии + одинаковые номера"
   * попадают в список удаления; в группе дубликатов остаётся строка
   * с извещением, а без него - последняя добавленная (больший ID).
   * @param Data - данные MSSQL (строки с полями Код, КодПартииЗаказаRQ, НомераИзделий)
   * @param type - тип источника (совместимость со старой сигнатурой, не используется)
   * @return HashMap: "Data" - оставшиеся строки, "Delete" - строки на удаление
   */
  public HashMap ClearDataFraimRQ(ArrayList Data, String type){
      return LotDedup.clearDataFraimRQ(Data);
  }
  /**
   * Удаляем пустые записи и дубликаты из данных таблицы (mySQL).
   * Реализация вынесена в LotDedup (см. ClearDataFraimRQ).
   * @param Data - данные mySQL (строки с полями ID, LotCode, Numbers, Извещение)
   * @return HashMap: "Data" - оставшиеся строки, "Delete" - строки на удаление
   */
  public HashMap ClearDataFraim(ArrayList Data){
      return LotDedup.clearDataFraimMySQL(Data);
  }
  /**
   * Описание удаляемой строки для лога: ID | список номеров / Lot (если есть)
   * и Номенклатура - по нему оператор находит строку при ручном контроле.
   */
  private String rowDesc(HashMap row, String idField, String numField,
          String noticeField, String lotNameField, String nomeklField){
      String id = row.get(idField) == null ? "" : row.get(idField).toString().trim();
      String nums = row.get(numField) == null ? "" : row.get(numField).toString().trim();
      String lot = "";
      if (lotNameField != null && row.get(lotNameField) != null){
          lot = row.get(lotNameField).toString().trim();
      }
      if (lot.isEmpty() && noticeField != null && row.get(noticeField) != null){
          String n = row.get(noticeField).toString().trim();
          if (!n.isEmpty() && !"0".equals(n)){
              lot = n;
          }
      }
      String nomekl = (nomeklField != null && row.get(nomeklField) != null)
              ? row.get(nomeklField).toString().trim() : "";
      return "ID " + id + " | номера [" + nums + "]"
              + (lot.isEmpty() ? "" : " | Lot " + lot)
              + (nomekl.isEmpty() ? "" : " | Номенклатура " + nomekl);
  }
  /**
   * Построчный лог удалений по результатам дедупликации с уровнями:
   *  - строка БЕЗ кода партии (LotCode) - уровень "ошибка" (данные повреждены,
   *    строка не имела партии и не должна была появиться);
   *  - строка с пустым набором номеров - уровень "предупреждение";
   *  - дубликаты (набор номеров / первичный ключ) - уровень "предупреждение".
   * Подробные построчные записи ограничены LOG_DELETE_DETAIL_LIMIT на каждую
   * категорию, итог всегда пишется полностью.
   * @param clearRes - результат ClearDataFraim/ClearDataFraimRQ
   * @param side     - имя стороны для лога ("mySQL"/"MSSQL")
   * @param fields   - [0]=ключ, [1]=номера, [2]=извещение, [3]=имя лота (null для RQ), [4]=номенклатура (null для RQ)
   */
  private void logDeleteRows(HashMap clearRes, String side, String[] fields){
      ArrayList junk = (ArrayList) clearRes.get("DeleteJunk");
      ArrayList dups = (ArrayList) clearRes.get("DeleteDups");
      LinkedHashMap reasons = (LinkedHashMap) clearRes.get("DeleteReasons");
      if (junk == null || dups == null || reasons == null){
          return;
      }
      int junkNoLot = 0, junkNoNums = 0, noLotLogged = 0, noNumsLogged = 0;
      for (Object rec : junk){
          HashMap row = (HashMap) rec;
          String reason = (String) reasons.get(row);
          String desc = rowDesc(row, fields[0], fields[1], fields[2], fields[3], fields[4]);
          if (reason != null && reason.contains("отсутствует код партии")){
              junkNoLot++;
              if (noLotLogged < LOG_DELETE_DETAIL_LIMIT){
                  log_error("ОШИБКА: удаляется строка " + side + " без кода партии (LotCode): " + desc);
                  noLotLogged++;
              }
          } else {
              junkNoNums++;
              if (noNumsLogged < LOG_DELETE_DETAIL_LIMIT){
                  log_warn("ПРЕДУПРЕЖДЕНИЕ: удаляется строка " + side + " с пустым набором номеров: " + desc);
                  noNumsLogged++;
              }
          }
      }
      if (junkNoLot > noLotLogged){
          log_error("ОШИБКА: строк " + side + " без кода партии (LotCode) всего "
                  + String.valueOf(junkNoLot) + " - подробно записаны первые " + String.valueOf(noLotLogged));
      }
      if (junkNoNums > noNumsLogged){
          log_warn("ПРЕДУПРЕЖДЕНИЕ: строк " + side + " с пустым набором номеров всего "
                  + String.valueOf(junkNoNums) + " - подробно записаны первые " + String.valueOf(noNumsLogged));
      }
      int dupsLogged = 0;
      for (Object rec : dups){
          HashMap row = (HashMap) rec;
          String reason = (String) reasons.get(row);
          if (dupsLogged < LOG_DELETE_DETAIL_LIMIT){
              log_warn("ПРЕДУПРЕЖДЕНИЕ: удаляется дубликат " + side
                      + (reason != null ? " - " + reason : "") + ": "
                      + rowDesc(row, fields[0], fields[1], fields[2], fields[3], fields[4]));
              dupsLogged++;
          }
      }
      if (dups.size() > dupsLogged){
          log_warn("ПРЕДУПРЕЖДЕНИЕ: дубликатов " + side + " всего "
                  + String.valueOf(dups.size()) + " - подробно записаны первые " + String.valueOf(dupsLogged));
      }
  }
  /**
   * Лог предупреждений о группах с РАЗНЫМИ извещениями (не удаляются):
   * каждая группа - уровнем "предупреждение" в живой лог + письмо на почту.
   * @param clearRes - результат ClearDataFraim/ClearDataFraimRQ
   * @param side     - имя стороны для лога ("mySQL"/"MSSQL")
   */
  private void logWarnDupGroups(HashMap clearRes, String side){
      ArrayList warnDups = (ArrayList) clearRes.get("WarnDups");
      if (warnDups == null || warnDups.isEmpty()){
          return;
      }
      StringBuilder detail = new StringBuilder();
      int logged = 0;
      for (Object rec : warnDups){
          HashMap g = (HashMap) rec;
          if (logged < LOG_DELETE_DETAIL_LIMIT){
              String line = "ПРЕДУПРЕЖДЕНИЕ: дубликаты " + side + " с РАЗНЫМИ извещениями (строки не удалены): "
                      + "партия " + g.get("lot") + " | номера [" + g.get("numbers")
                      + "] | извещения: " + g.get("notices") + " | ID строк: " + g.get("ids");
              log_warn(line);
              detail.append(line).append("\n");
              logged++;
          }
      }
      if (warnDups.size() > logged){
          log_warn("ПРЕДУПРЕЖДЕНИЕ: групп дубликатов " + side + " с разными извещениями всего "
                  + String.valueOf(warnDups.size()) + " - подробно записаны первые " + String.valueOf(logged));
      }
      warnDupMail("Синхронизация LotRK: дубликаты " + side + " с разными извещениями (групп: "
              + String.valueOf(warnDups.size()) + "), строки сохранены",
              StringUtils.join(detail.toString().split("\n"), "\n"));
  }
  /**
   * 
   * @param Sql_data - Данные mysql
   * @param RQ_Data - Данный MSSQL
   * @return Выводит результат по сравнению таблиц на двух серверах
   */ 
   public HashMap JoinData(ArrayList Sql_data,ArrayList RQ_Data){
      HashMap result= new HashMap(); 
      long start=System.currentTimeMillis();
      
      ArrayList New_SQL_Data= new ArrayList();
      ArrayList New_RQ_Data = new ArrayList();
      
      ArrayList UPDATE_SQL_Data= new ArrayList();
      ArrayList UPDATE_RQ_Data= new ArrayList();
      
      ArrayList Delete_RQ_Data = new ArrayList();
      ArrayList Delete_SQL_Data = new ArrayList();
      
      ArrayList Fields= new ArrayList();
      Fields.add("Name");
      Fields.add("Customer");
      Fields.add("Spc");
      Count.put("MySQL",Sql_data.size());
      Count.put("MSSQL",RQ_Data.size());
      log_text("Обьединение таблиц..." + ServerDate.getDB_STR());
      
      
      
      log_text("Поиск новых и обновленных строк для сервера mySQL" + ServerDate.getDB_STR());
      log_text("Проверка дубликатов для сервера mySQL" + ServerDate.getDB_STR());
      HashMap clearDat = ClearDataFraim(Sql_data);      ArrayList delRows  = (ArrayList)clearDat.get("Delete");
      // ПОСТРОЧНЫЙ лог удалений: без кода партии - уровень "ошибка",
      // дубликаты (LotCode + одинаковые номера) - уровень "предупреждение"
      logDeleteRows(clearDat, "mySQL",
              new String[]{"ID", "Numbers", "Извещение", "Lot", "Nomeklature"});
      log_text("К удалению из mySQL: "+String.valueOf(delRows.size())+"  строк (мусорных "
              +((ArrayList)clearDat.get("DeleteJunk")).size()+", дубликатов "
              +((ArrayList)clearDat.get("DeleteDups")).size()+") " + ServerDate.getDB_STR());
      log_text("Проверка дубликатов для сервера RQ" + ServerDate.getDB_STR());
      HashMap clearDatRQ = ClearDataFraimRQ(RQ_Data,"RQ");
      ArrayList delRowsRQ  = (ArrayList)clearDatRQ.get("Delete");
      logDeleteRows(clearDatRQ, "MSSQL",
              new String[]{"Код", "НомераИзделий", "КодПартииИзвещенияRQ", null, null});
      log_text("К удалению из MSSQL: "+String.valueOf(delRowsRQ.size())+"  строк (мусорных "
              +((ArrayList)clearDatRQ.get("DeleteJunk")).size()+", дубликатов "
              +((ArrayList)clearDatRQ.get("DeleteDups")).size()+") " + ServerDate.getDB_STR());
      Sql_data = (ArrayList)clearDat.get("Data");
      RQ_Data = (ArrayList)clearDatRQ.get("Data");

      result.put("Delete_SQL", delRows);
      result.put("Delete_RQ", delRowsRQ);
      // группы дубликатов с РАЗНЫМИ извещениями - не удаляются, предупреждение
      // в живой лог (уровень "предупреждение") и на почту (main_warning)
      logWarnDupGroups(clearDat, "mySQL");
      logWarnDupGroups(clearDatRQ, "MSSQL");
      
      HashMap RQ_Data_Hash=Utils.Utility.ArrayList_To_HashMap(RQ_Data, "Код");
      HashMap MYSQL_Data_Hash=Utils.Utility.ArrayList_To_HashMap(Sql_data, "ID");
      
       for (Object msql:Sql_data){
           boolean ex=false;
           boolean ex_up=false;
           HashMap temp=(HashMap)msql;
           String lotCode=temp.get("LotCode")==null?"":temp.get("LotCode").toString();
           boolean lotCodeJunk=lotCode.equals("0")||lotCode.equals("");
           if (RQ_Data_Hash.containsKey(temp.get("ID").toString())){
               HashMap tempRQ=(HashMap)RQ_Data_Hash.get(temp.get("ID").toString());
               //Проверяем на наличие кода партии заказа
               if (!lotCodeJunk){
                 //**************************************************************************************
                 // ИЗМЕНЕНО (уточнение постановки): MSSQL - источник истины БЕЗ ИСКЛЮЧЕНИЙ.
                 // При любом отличии значения колонки (извещение, флаг Включить, код партии,
                 // номера) в mySQL записывается значение MSSQL - в том числе ПУСТОЕ извещение
                 // (пустое/"0" в mySQL пишется как "0"). Раньше пустое извещение MSSQL не
                 // затирало реальное извещение mySQL - значения таблиц после синхронизации
                 // могли расходиться. Логика вынесена в mergeMySQLRowFromRQ (юнит-тесты).
                 //**************************************************************************************
                 ex_up=mergeMySQLRowFromRQ(temp, tempRQ);
                 ex=true;
               }
               else {
                   //ИСПРАВЛЕНО: строки, отсутствующие в RQ, удалялись из mySQL даже
                   //если они сейчас же копируются в MSSQL (ветка !ex ниже). Строка
                   //"кочевала" между базами и воссоздавалась с обнуленным состоянием
                   //(Use=0, Извещение=0). Теперь из mySQL удаляются только строки-мусор
                   //(пустой код партии), а содержательные строки остаются - в
                   //следующем цикле они будут обновлены из MSSQL через UPDATE_SQL.
                   if (lotCodeJunk){
                       Delete_SQL_Data.add(temp);
                   }

               }
              }
              if (ex_up){
                UPDATE_SQL_Data.add(temp); 
              }
           
              if (!ex){
                  if (!lotCodeJunk){
                     HashMap temp2= new HashMap();
                     temp2.put("Код", temp.get("ID").toString());
                     temp2.put("КодПартииЗаказаRQ",lotCode);
                     temp2.put("НомераИзделий", temp.get("Numbers")==null?"":temp.get("Numbers").toString());
                     // ИЗМЕНЕНО (нормализация счётчика): значение Count mySQL,
                     // не являющееся integer, в MSSQL записывается как 0
                     temp2.put("Количество", normalizeCount(temp.get("Count")));
                     // ИЗМЕНЕНО: новая строка копируется в MSSQL ЦЕЛИКОМ - включая
                     // извещение (Извещение -> КодПартииИзвещенияRQ, пустое/"0" -> "0")
                     // и флаг включения (Use -> Включить, null -> "0"). Раньше эти
                     // колонки не переносились, и строка появлялась в MSSQL с
                     // обнуленным извещением - таблицы расходились уже при копировании.
                     temp2.put("КодПартииИзвещенияRQ", noticeForRQ(temp.get("Извещение")));
                     temp2.put("Включить", temp.get("Use")==null ? "0" : temp.get("Use").toString());
                     New_RQ_Data.add(temp2);
                  }
              }
      
       }
  log_text("Новых строк " +New_RQ_Data.size()+"Обновлено строк "+UPDATE_SQL_Data.size()+"   "+ ServerDate.getDB_STR());  
  log_text("Удалено строк " +Delete_SQL_Data.size()); 
  log_text("Поиск новых и обновленных строк для сервера MSSQL" + ServerDate.getDB_STR());       
  //**************************************************************************************
  // ИНДЕКС дубликатов mySQL по критериям "код партии + набор номеров": строка MSSQL,
  // отсутствующая в mySQL по первичному ключу, но имеющая дубль по этим критериям,
  // в mySQL НЕ добавляется (дублирующая строка) - пишется предупреждение в лог и на почту.
  // Раньше такая строка добавлялась и дубликат жил в обеих базах.
  //**************************************************************************************
  HashMap myLotNumIndex= new HashMap();
  for (Object myRec:Sql_data){
      HashMap myRow=(HashMap)myRec;
      String myLot=myRow.get("LotCode")==null?"":myRow.get("LotCode").toString().trim();
      String myNums=myRow.get("Numbers")==null?"":myRow.get("Numbers").toString();
      if (myLot.isEmpty() || myLot.equals("0") || myNums.trim().isEmpty()){
          continue;
      }
      String idxKey=myLot+"#"+LotDedup.normalizeNumbers(myNums);
      myLotNumIndex.put(idxKey, myRow.get("ID")==null?"":myRow.get("ID").toString());
  }
  ArrayList skippedDupRows= new ArrayList();
       for (Object rq:RQ_Data){
           HashMap tempRQ=(HashMap)rq;
           boolean ex1=false;
           if (MYSQL_Data_Hash.containsKey(tempRQ.get("Код").toString())){
               ex1=true; 
           }
    
           if (!ex1){
                  // проверка на дубликат по критериям mySQL (код партии + набор номеров)
                  String rqLot=tempRQ.get("КодПартииЗаказаRQ")==null?"":tempRQ.get("КодПартииЗаказаRQ").toString().trim();
                  String rqNums=tempRQ.get("НомераИзделий")==null?"":tempRQ.get("НомераИзделий").toString();
                  String dupIdxKey=rqLot+"#"+LotDedup.normalizeNumbers(rqNums);
                  if (myLotNumIndex.containsKey(dupIdxKey)){
                      log_warn("ПРЕДУПРЕЖДЕНИЕ: строка MSSQL (Код "+tempRQ.get("Код").toString()
                              +", партия "+rqLot+", номера ["+rqNums+"]) не добавлена в mySQL - "
                              + "дубликат по критериям (код партии + номера) строки ID "
                              + myLotNumIndex.get(dupIdxKey).toString());
                      HashMap skipRec= new HashMap();
                      skipRec.put("Код", tempRQ.get("Код").toString());
                      skipRec.put("Lot", rqLot);
                      skipRec.put("Numbers", rqNums);
                      skipRec.put("Извещение", tempRQ.get("КодПартииИзвещенияRQ")==null?"":tempRQ.get("КодПартииИзвещенияRQ").toString());
                      skipRec.put("Дубликат mySQL ID", myLotNumIndex.get(dupIdxKey).toString());
                      skippedDupRows.add(skipRec);
                      continue;
                  }
                  log_text("Добавлена запись "+tempRQ.get("Код").toString());
                  boolean ex_rq_new = true;
                  HashMap temp2= new HashMap();
                  temp2.put("ID",tempRQ.get("Код").toString());
                    if (tempRQ.get("КодПартииЗаказаRQ")!=null){
                        temp2.put("LotCode",tempRQ.get("КодПартииЗаказаRQ").toString());
                    }
                    else {
                        ex_rq_new = false;
                    }
                    if (tempRQ.get("НомераИзделий")!=null & !tempRQ.get("НомераИзделий").toString().isEmpty()){
                        temp2.put("Numbers",tempRQ.get("НомераИзделий").toString());
                    }
                    else {
                        ex_rq_new = false;
                    }
                    // ИЗМЕНЕНО (нормализация счётчика): значение Количество
                    // из MSSQL, не являющееся integer, в mySQL пишется как 0
                    temp2.put("Count", normalizeCount(tempRQ.get("Количество")));
                  GetElementsArray t = new GetElementsArray("mySql","Извещение");
                  HashMap usl = new HashMap();
              if (ex_rq_new ) {   
                  usl.put("Code", tempRQ.get("КодПартииЗаказаRQ").toString());
                 
               try {
                   ArrayList tempD=t.GetArray(usl, Fields, 0, 1);
                   
                   if (tempD.size()>0){
                       HashMap dd=(HashMap)tempD.get(0);
                       temp2.put("Lot",dd.get("Name"));
                       temp2.put("Customer",dd.get("Customer"));
                       temp2.put("Nomeklature",dd.get("Spc"));
                       
                   }
                   else {
                       temp2.put("Lot","");
                       temp2.put("Customer","");
                       temp2.put("Nomeklature","");
                   }
                   temp2.put("_Date",ServerDate.get());
                   // ИЗМЕНЕНО: новые строки переносятся из MSSQL ЦЕЛИКОМ - извещение
                   // (КодПартииИзвещенияRQ -> Извещение, пустое -> "0" по конвенции
                   // LotRK) и флаг включения (Включить -> Use, null -> "0").
                   // Раньше здесь стояли захардкоженные "0": извещение и флаг из
                   // MSSQL терялись при копировании, таблицы расходились с первого
                   // цикла, а "лечение" приходило только следующим проходом.
                   temp2.put("Use", tempRQ.get("Включить")==null ? "0" : tempRQ.get("Включить").toString());
                   temp2.put("Notice","");
                   temp2.put("Извещение", noticeForRQ(tempRQ.get("КодПартииИзвещенияRQ")));
                   temp2.put("Protokol_ID","0");
                   New_SQL_Data.add(temp2);
               } catch (SQLException ex) {
                   sqlError("чтения таблицы Извещение", ex);
               }
              } 
              else {
                 log_text("Номера отсутсвуют "+tempRQ.get("Код").toString()); 
                 //Добавить в список на удаление
              }
           }
       }
       log_text("Новых строк " +New_SQL_Data.size()+"   "+ ServerDate.getDB_STR());
       //**************************************************************************************
       // Пропущенные дубликаты (строки MSSQL, не добавленные в mySQL из-за совпадения
       // кода партии + набора номеров с существующей строкой mySQL): предупреждение
       // в живой лог уже записано построчно; здесь - сводное письмо на почту (main_warning)
       // и в постоянный журнал, чтобы дубликаты не потерялись молча.
       //**************************************************************************************
       if (!skippedDupRows.isEmpty()){
           StringBuilder skipDetail= new StringBuilder();
           int shown=0;
           for (Object rec:skippedDupRows){
               if (shown>=LOG_DELETE_DETAIL_LIMIT) break;
               HashMap r=(HashMap)rec;
               skipDetail.append("MSSQL Код ").append(r.get("Код"))
                       .append(" | партия ").append(r.get("Lot"))
                       .append(" | номера [").append(r.get("Numbers")).append("]")
                       .append(" | извещение ").append(r.get("Извещение"))
                       .append(" | дубликат mySQL ID ").append(r.get("Дубликат mySQL ID"))
                       .append("\n");
               shown++;
           }
           if (skippedDupRows.size()>shown){
               skipDetail.append("... всего пропущено ").append(String.valueOf(skippedDupRows.size()))
                       .append(", показано ").append(String.valueOf(shown));
           }
           warnDupMail("Синхронизация LotRK: пропущено дубликатов при добавлении в mySQL - "
                   +String.valueOf(skippedDupRows.size()), skipDetail.toString());
           log_warn("ПРЕДУПРЕЖДЕНИЕ: дубликатов MSSQL не добавлено в mySQL всего "
                   +String.valueOf(skippedDupRows.size())+" (детали - в письме main_warning и журнале)");
       }
       result.put("RQ", New_RQ_Data);
       result.put("SQL", New_SQL_Data);
       result.put("UPDATE_SQL", UPDATE_SQL_Data);
       if (Delete_SQL_Data.size()>0){
           ArrayList temp = (ArrayList) result.get("Delete_SQL");
           temp.addAll(Delete_SQL_Data);
           result.put("Delete_SQL", temp);
       }
       
       
       long stop=System.currentTimeMillis()-start;
        log_text("Обьединение таблиц "+TableNames.get(TableSql).toString()+" "+stop+" мс");
        result.put("LOG", log);
        
       return result;
   }
   
   
    public ArrayList getDataRQ(){
        ArrayList result= new ArrayList();
        long start=System.currentTimeMillis();
        GetElementsArray t= new GetElementsArray("MSSql",TableNames.get(TableSql).toString());
        try {
            result=t.GetArray(null, null, 0, 0);
        } catch (SQLException ex) {
            sqlError("чтения данных MSSQL " + TableNames.get(TableSql), ex);
        }
        long stop=System.currentTimeMillis()-start;
        System.out.println("MSSQL "+TableNames.get(TableSql).toString()+" "+stop+" мс");
        return result;
    }
    public ArrayList getDataSQL(){
        ArrayList result= new ArrayList();
        long start=System.currentTimeMillis();
        GetElementsArray t= new GetElementsArray("mySql",TableSql);
        try {
            result=t.GetArray(null, null, 0, 0);
        } catch (SQLException ex) {
            sqlError("чтения данных mySQL " + TableSql, ex);
        }
        long stop=System.currentTimeMillis()-start;
        System.out.println("mySQL "+TableNames.get(TableSql).toString()+" "+stop+" мс");
        return result;
    }
     public int GetTimer(){
        GetElementsArray t = new GetElementsArray("mySql","synctablesrq",ControlServer);
        HashMap usl = new HashMap();
        usl.put("Sort", "0");
        usl.put("Name", TableSql);
        int result=0;
        try {
            Vector data= t.GetElementsHashMapDesc(usl, null, 0, 0);
            // ДОБАВЛЕНО: пустая выборка/кривое значение раньше давали неявное
            // исключение (data.get(0)) и результат 0 - синхронизация тикала
            // каждую минуту. Теперь минимум 60 минут и запись в лог.
            if (data!=null && !data.isEmpty()){
                HashMap datat= (HashMap)data.get(0);
                Object timer=datat.get("Timer");
                if (timer!=null){
                    result=Integer.parseInt(timer.toString().trim());
                }
            }
            if (result<=0){
                log_warn("ВНИМАНИЕ таймер таблицы "+TableSql+" не задан (synctablesrq) - используется 60 мин");
                result=60;
            }
        } catch (SQLException ex) {
            sqlError("чтения таймера из synctablesrq", ex);
            result=60;
        } catch (NumberFormatException ex) {
            log_warn("ВНИМАНИЕ неверное значение таймера таблицы "+TableSql+" - используется 60 мин");
            result=60;
        }
        return result;
    }
  
    public void SetStatus(String status){
        SaveIntoBase t= new SaveIntoBase("mySql","synctablesrq",ControlServer);
        HashMap data= new HashMap();
        data.put("Status", status);
        HashMap usl = new HashMap();
        usl.put("Name", TableSql);
        try {
            t.update(usl, data);
        } catch (SQLException ex) {
            sqlError("записи статуса в synctablesrq", ex);
        }
    }
    public String GetStatus(){
        GetElementsArray t = new GetElementsArray("mySql","synctablesrq",ControlServer);
        HashMap usl = new HashMap();
        usl.put("Sort", "0");
        usl.put("Name", TableSql);
        String result="Stop";
        try {
            Vector data= t.GetElementsHashMapDesc(usl, null, 0, 0);
            HashMap datat= (HashMap)data.get(0);
            result=datat.get("Status").toString();
            
        } catch (SQLException ex) {
            sqlError("чтения статуса из synctablesrq", ex);
        }
        return result;
    }
     public boolean GetWork(){
        GetElementsArray t = new GetElementsArray("mySql","synctablesrq",ControlServer);
        HashMap usl = new HashMap();
        usl.put("Sort", "0");
        usl.put("Name", TableSql);
        boolean result=false;
        try {
            Vector data= t.GetElementsHashMapDesc(usl, null, 0, 0);
            HashMap datat= (HashMap)data.get(0);
            result=datat.get("Work").toString().equals("true");
            
        } catch (SQLException ex) {
            sqlError("чтения флага Work из synctablesrq", ex);
        }
        return result;
    }
    public void setWork(boolean work){
        SaveIntoBase t= new SaveIntoBase("mySql","synctablesrq",ControlServer);
        HashMap data= new HashMap();
        if (work){
            data.put("Work", "true");
        }
        else {
           data.put("Work", "false"); 
        }
        HashMap usl = new HashMap();
        usl.put("Name", TableSql);
        try {
            t.update(usl, data);
        } catch (SQLException ex) {
            sqlError("записи флага Work в synctablesrq", ex);
        }
    }
    public void ClearSQLTable(){
        SaveIntoBase t = new SaveIntoBase("mySql",TableSql);
        try {
            t.Trancate();
        } catch (SQLException ex) {
            sqlError("очистки таблицы mySQL " + TableSql, ex);
        }
    }
       public void ClearRQTable(){
        SaveIntoBase t = new SaveIntoBase("MSSql",TableNames.get(TableSql).toString());
        try {
            t.DeleteAll();
        } catch (SQLException ex) {
            sqlError("очистки таблицы MSSQL " + TableNames.get(TableSql), ex);
        }
    }
    public HashMap getTableFields(){
        HashMap result= new HashMap();
        GetElementsArray t = new GetElementsArray("MSSql",TableNames.get(TableSql).toString());
        GetElementsArray t1 = new GetElementsArray("mySql",TableSql);
        try {
           ArrayList tempMS=t.GetColumnNames();
           ArrayList tempSql=t1.GetColumnNames();
           if (tempMS.size()!=tempSql.size()){
               log_text("Несовпадение числа полей таблицы источника и приемной таблицы");
               log_text("MSSQL "+TableNames.get(TableSql).toString()+"---"+String.valueOf(tempMS.size()));
               log_text("mySQL "+TableSql+"---"+String.valueOf(tempSql.size()));
               //**********************************************************************
               // ДОБАВЛЕНО: в mySQL автоматически добавляются недостающие колонки
               // по структуре MSSQL. Структура MSSQL не изменяется - только mySQL.
               // Раньше здесь просто писалась ошибка, TableFields оставался пустым
               // и синхронизация падала с NPE при первой же строке данных.
               //**********************************************************************
               ArrayList added=checkAndAddMissingColumns();
               if (!added.isEmpty()){
                   tempSql=t1.GetColumnNames(); // перечитываем колонки mySQL после ALTER
               }
           }
           //Формируем соответствие полей: колонки с одинаковым именем маппятся
           //напрямую, остальные - по позиции (прежнее поведение)
           HashMap mySqlSet= new HashMap();
           for (Object col:tempSql){
               mySqlSet.put(col.toString(), Boolean.TRUE);
           }
           for (int i=0;i<tempMS.size() && i<tempSql.size();i++){
               String msCol=tempMS.get(i).toString();
               String myCol=tempSql.get(i).toString();
               if (mySqlSet.containsKey(msCol) && !msCol.equals(myCol)){
                   // в mySQL есть колонка с таким же именем - маппим по имени
                   result.put(msCol, msCol);
               }
               else {
                   result.put(msCol, myCol);
               }
           }
           // колонки mySQL, совпадающие по имени с колонками MSSQL за пределами
           // позиционного диапазона (добавленные ранее), тоже маппятся по имени
           for (int i=tempSql.size();i<tempMS.size();i++){
               String msCol=tempMS.get(i).toString();
               if (mySqlSet.containsKey(msCol)){
                   result.put(msCol, msCol);
               }
           }
        } catch (SQLException ex) {
            sqlError("чтения структуры таблиц", ex);
        }


        return result;
    }

    /**
     * Проверяет наличие в mySQL-таблице всех колонок таблицы MSSQL и добавляет
     * недостающие (ALTER TABLE ADD COLUMN). Структура MSSQL НЕ изменяется.
     *
     * Соответствие типов MSSQL -> mySQL:
     *   int/bigint/smallint/tinyint  -> INT/BIGINT/SMALLINT/TINYINT
     *   bit                          -> TINYINT(1)
     *   nvarchar/varchar/char        -> VARCHAR(n)/CHAR(n) по точности JDBC
     *   text/ntext                   -> TEXT
     *   datetime/smalldatetime/date  -> CHAR(30) (в проекте даты хранятся строками)
     *   float/real                   -> DOUBLE
     *   decimal/numeric/money        -> DECIMAL(p,s)
     *   uniqueidentifier             -> CHAR(36)
     *   binary/varbinary             -> BLOB
     *
     * @return ArrayList<String> - список добавленных колонок ("имя тип")
     */
    public ArrayList checkAndAddMissingColumns(){
        ArrayList added= new ArrayList();
        // ДОБАВЛЕНО (22.12.2026, по требованию): в таблицу LotRK колонки из
        // MSSQL НЕ добавляем - структура LotRK фиксирована и управляется
        // вручную. Раньше при несовпадении числа полей выполнялся
        // ALTER TABLE ADD COLUMN и молча менял структуру LotRK.
        if (TableSql!=null && TableSql.equalsIgnoreCase("LotRK")){
            log_text("Добавление колонок из MSSQL в таблицу "+TableSql+" отключено (по требованию) - колонки не добавляем");
            return added;
        }
        try {
            String msTable=TableNames.get(TableSql).toString();
            GetElementsArray t = new GetElementsArray("MSSql",msTable);
            GetElementsArray t1 = new GetElementsArray("mySql",TableSql);
            ArrayList msMeta=t.getColumnsMeta();
            ArrayList myCols=t1.GetColumnNames();
            HashMap myColsSet= new HashMap();
            for (Object col:myCols){
                myColsSet.put(col.toString(), Boolean.TRUE);
            }
            Connection base=Connect.getConnection("mySql", MainServer);
            try (Statement st=base.createStatement()){
                for (Object metaObj:msMeta){
                    HashMap col=(HashMap)metaObj;
                    String colName=col.get("name").toString();
                    if (myColsSet.containsKey(colName)){
                        continue;
                    }
                    String myType=mapMSSQLTypeToMySQL(col);
                    String sql="ALTER TABLE `"+TableSql+"` ADD COLUMN `"+colName+"` "+myType+" NULL";
                    log_text("В mySQL таблице "+TableSql+" отсутствует колонка ["+colName+"] из MSSQL - добавляем ("+myType+")");
                    st.executeUpdate(sql);
                    added.add(colName+" "+myType);
                    log_text("Колонка ["+colName+"] добавлена в "+TableSql+" на сервере "+MainServer.get("IP").toString());
                }
            } finally {
                base.close();
            }
        } catch (SQLException ex) {
            log_text("ОШИБКА добавления недостающих колонок в "+TableSql+": "+ex.toString());
            sqlError("добавления недостающих колонок в " + TableSql, ex);
        }
        return added;
    }

    /** Преобразует тип колонки MSSQL в тип mySQL (по метаданным JDBC). */
    private String mapMSSQLTypeToMySQL(HashMap colMeta){
        String type=colMeta.get("type").toString().toLowerCase();
        int precision=0;
        int scale=0;
        try {
            precision=Integer.parseInt(colMeta.get("precision").toString());
        } catch (Exception e) {
            precision=0;
        }
        try {
            scale=Integer.parseInt(colMeta.get("scale").toString());
        } catch (Exception e) {
            scale=0;
        }
        if (type.equals("int") || type.equals("integer")){
            return "INT";
        }
        if (type.equals("bigint")){
            return "BIGINT";
        }
        if (type.equals("smallint")){
            return "SMALLINT";
        }
        if (type.equals("tinyint")){
            return "TINYINT";
        }
        if (type.equals("bit")){
            return "TINYINT(1)";
        }
        if (type.equals("nvarchar") || type.equals("varchar") || type.equals("nchar") || type.equals("char")){
            if (precision>0 && precision<=20000){
                String base=type.contains("char") && !type.contains("var") ? "CHAR" : "VARCHAR";
                return base+"("+precision+")";
            }
            return "TEXT";
        }
        if (type.equals("text") || type.equals("ntext")){
            return "TEXT";
        }
        if (type.equals("datetime") || type.equals("smalldatetime") || type.equals("date") || type.equals("time") || type.equals("datetime2")){
            return "CHAR(30)"; // в проекте даты хранятся строками (см. GetColumnNames)
        }
        if (type.equals("float") || type.equals("real")){
            return "DOUBLE";
        }
        if (type.equals("decimal") || type.equals("numeric")){
            if (precision>0){
                return "DECIMAL("+precision+","+(scale>0?scale:0)+")";
            }
            return "DECIMAL(19,4)";
        }
        if (type.equals("money") || type.equals("smallmoney")){
            return "DECIMAL(19,4)";
        }
        if (type.equals("uniqueidentifier")){
            return "CHAR(36)";
        }
        if (type.equals("binary") || type.equals("varbinary") || type.equals("image")){
            return "BLOB";
        }
        // неизвестный тип - строка достаточной длины
        return precision>0 && precision<=255 ? "VARCHAR("+precision+")" : "TEXT";
    }
 
    private Vector ChangeFields(ArrayList Data){
       Vector data=new Vector(ChangeFieldsAR(Data));
       return data; 
    }
    private ArrayList ChangeFieldsAR(ArrayList Data){
       ArrayList data=new ArrayList();
        Iterator it= Data.iterator();
        while(it.hasNext()){
            HashMap temp=(HashMap)it.next();
            HashMap out= new HashMap();
            Set gg=temp.keySet();
            Object[] te=gg.toArray();
            for (Object key:te){
              // ДОБАВЛЕНО: защита от колонок MSSQL, отсутствующих в таблице
              // соответствий (раньше здесь был NPE и падала вся синхронизация)
              Object mapped=TableFields.get(key);
              if (mapped==null){
                  if (!WarnedUnknownFields.contains(key.toString())){
                      WarnedUnknownFields.add(key.toString());
                      log_text("Внимание: колонка ["+key.toString()+"] MSSQL отсутствует в таблице соответствий - данные колонки не переносятся");
                  }
                  continue;
              }
              if (temp.get(key)!=null){
                 String Kkey;
                     if (temp.get(key).toString().contains("'")){
                            Kkey=temp.get(key).toString().replaceAll("'", "*");
                        }
                    else {
                       Kkey= temp.get(key).toString();
                     }
                out.put(mapped.toString(), Kkey);
              }
              else {
               out.put(mapped.toString(), temp.get(key));
              }
            }
            data.add(out);
        }
       return data;
    }
    /** Ключи MSSQL, отсутствие которых в таблице соответствий уже логировалось */
    private static final java.util.HashSet<String> WarnedUnknownFields= new java.util.HashSet<String>();
    /**
     * Удаление строк из таблицы синхронизации для mysql
     * @param Data
     * @return 
     */
    public boolean DeleteSql(ArrayList Data){
        boolean result= false;
        Admin.DB.Sync.SyncProgress.set(SyncLogHub.MSSQL, TableSql, 22, "удаление лишних строк из mySQL ("+String.valueOf(Data==null?0:Data.size())+")");
        SaveIntoBase t = new SaveIntoBase("mySql",TableSql);
        for (Object rec:Data){
            if (SyncLotTimer.isStopRequested(TableSql)){
                log_text("DeleteSql "+TableSql+": остановка по команде");
                break;
            }
            HashMap temp=(HashMap)rec;
            HashMap usl = new HashMap();
            usl.put("ID", temp.get("ID").toString());
            try {
                t.delete(usl);
            } catch (SQLException ex) {
                sqlError("удаления строки из mySQL " + TableSql, ex);
            }
        }

        return result;
    }
    /**
     * Удаляет записи из таблицы RQ (MSSQL).
     * ИСПРАВЛЕНО: удаление выполняется одной транзакцией (SaveIntoBase.deleteBatchMSSQL)
     * - при сбое выполняется ROLLBACK и исключается частичное удаление.
     * @param Data - строки на удаление (с полем Код)
     * @return TRUE если операция выполнена успешно
     */
    public boolean DeleteRQ(ArrayList Data){
        boolean result= false;
        ArrayList keys= new ArrayList();
        for (Object rec:Data){
            HashMap temp=(HashMap)rec;
            if (temp.get("Код")!=null){
                keys.add(temp.get("Код"));
            }
        }
        if (keys.isEmpty()){
            return true;
        }
        SaveIntoBase t = new SaveIntoBase("MSSql",TableNames.get(TableSql).toString());
        try {
            int deleted=t.deleteBatchMSSQL("Код", keys);
            log_text("Удалено строк из MSSQL (транзакционно): "+String.valueOf(deleted));
            result=true;
        } catch (SQLException ex) {
            log_text("ОШИБКА удаления строк из MSSQL (ROLLBACK): "+ex.toString());
            sqlError("удаления строк из MSSQL (ROLLBACK)", ex);
        }
        return result;
    } 
    
    public boolean UpdateSql(ArrayList Data){
        boolean result= false;
        SaveIntoBase t = new SaveIntoBase("mySql",TableSql);
        int total=(Data==null?0:Data.size());
        int done=0;
        // ИЗМЕНЕНО: ОДНО соединение на весь цикл и проверка команды остановки.
        // Раньше: update(usl,temp) открывал НОВОЕ соединение (DriverManager,
        // TCP+авторизация) на КАЖДУЮ строку - десятки тысяч строк = 100% ЦП
        // на весь прогон; после «Остановить» на странице цикл продолжал
        // работать до конца (Status=Stop останавливает только новые запуски).
        java.sql.Connection base=null;
        boolean interrupted=false;
        try {
            base=Connect.getConnection("mySql", null);
            for (Object rec:Data){
               if (SyncLotTimer.isStopRequested(TableSql)){
                   interrupted=true;
                   log_text("UpdateSql "+TableSql+": остановка по команде, осталось строк "+(total-done));
                   break;
               }
               HashMap temp=(HashMap)rec;
               HashMap usl = new HashMap();
               usl.put("ID", temp.get("ID").toString());
            try {
                t.update(usl, temp, base);
            } catch (SQLException ex) {
                sqlError("обновления строк в mySQL " + TableSql, ex);
            }
            // прогресс: обновление mySQL ~ 60-70%
            done++;
            Admin.DB.Sync.SyncProgress.set(SyncLogHub.MSSQL, TableSql, 60+(total>0?done*10/total:10), "обновление mySQL ("+String.valueOf(done)+"/"+String.valueOf(total)+")");
           }
        } catch (SQLException ex) {
            sqlError("соединения с mySQL " + TableSql + " (UpdateSql)", ex);
        } finally {
            if (base!=null){
                try { base.close(); } catch (SQLException ignore) {}
            }
        }
        if (interrupted){
            Admin.DB.Sync.SyncLogHub.logWarn(SyncLogHub.MSSQL, "UpdateSql "+TableSql+": цикл прерван командой остановки ("+String.valueOf(done)+"/"+String.valueOf(total)+")");
        }
     return result;
    }
    public boolean writeSql(ArrayList Data){
        boolean result= false;
        int ok=0;
        int fail=0;
        SaveIntoBase t = new SaveIntoBase("mySql",TableSql);
        int total=(Data==null?0:Data.size());
        int done=0;
        // ИЗМЕНЕНО: ОДНО соединение на весь цикл и проверка команды остановки
        // (как в UpdateSql - раньше соединение на каждую строку)
        java.sql.Connection base=null;
        boolean interrupted=false;
        try {
            base=Connect.getConnection("mySql", null);
           for (Object rec:Data){
               if (SyncLotTimer.isStopRequested(TableSql)){
                   interrupted=true;
                   log_text("writeSql "+TableSql+": остановка по команде, осталось строк "+(total-done));
                   break;
               }
               // ДОБАВЛЕНО: построчная обработка ошибок - сбой одной строки
               // не прерывает перенос остальных
               try {
                   t.insert((HashMap)rec, base);
                   ok++;
               } catch (SQLException ex) {
                   fail++;
                   log_text("ОШИБКА записи строки в mySQL "+TableSql+": "+ex.toString());
                   sqlError("записи строки в mySQL " + TableSql, ex);
               }
               // прогресс: запись mySQL ~ 25-60%
               done++;
               Admin.DB.Sync.SyncProgress.set(SyncLogHub.MSSQL, TableSql, 25+(total>0?done*35/total:35), "запись в mySQL ("+String.valueOf(done)+"/"+String.valueOf(total)+")");
           }
        } catch (SQLException ex) {
            sqlError("соединения с mySQL " + TableSql + " (writeSql)", ex);
        } finally {
            if (base!=null){
                try { base.close(); } catch (SQLException ignore) {}
            }
        }
           if (Data!=null && !Data.isEmpty()){
               log_text("Записано строк в mySQL: "+String.valueOf(ok)+(fail>0?", ошибок: "+String.valueOf(fail):"")
                       +(interrupted?", прервано командой остановки ("+String.valueOf(done)+"/"+String.valueOf(total)+")":""));
           }
           result=fail==0;
        return result;
    }
    public boolean writeMSSQL(Vector Data){
       boolean result= false;
       if (Data==null || Data.isEmpty()){
           return true;
       }
       // ИСПРАВЛЕНО: запись в MSSQL выполняется одной транзакцией
       // (SaveIntoBase.insertBatchMSSQL) - при сбое ROLLBACK, частичная запись
       // и порча данных исключены. Раньше каждая строка писалась отдельным
       // соединением с autocommit.
       Admin.DB.Sync.SyncProgress.set(SyncLogHub.MSSQL, TableSql, 72, "запись в MSSQL ("+String.valueOf(Data.size())+" строк, транзакция)");
       SaveIntoBase t = new SaveIntoBase("MSSql",TableNames.get(TableSql).toString());
       try {
           ArrayList arr= new ArrayList(Data);
           result= t.insertBatchMSSQL(arr, 500);
           log_text("Записано строк в MSSQL (транзакционно): "+String.valueOf(arr.size()));
        } catch (SQLException ex) {
            log_text("ОШИБКА записи в MSSQL (ROLLBACK): "+ex.toString());
            sqlError("записи в MSSQL (ROLLBACK)", ex);
        }

      return result;
    }
   public boolean writeAll(ArrayList Data){
      boolean result= false; 
      if (Target.equals("mySql") & Source.equals("MSSql")){
          result=writeSql(ChangeFieldsAR(Data));
      }
      else if(Target.equals("MSSql") & Source.equals("mySql")) {
          Vector data=ChangeFields(Data);
          result=writeMSSQL(data); 
          
      }
      
      
      return result; 
   } 
}
