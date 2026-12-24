/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.Servers;

import Admin.DB.BDService;
import Admin.DB.Read.GetElementByID;
import Admin.DB.Read.GetElementsArray;
import Admin.DB.Sync.DB_Sync;
import Admin.DB.Write.SaveIntoBase;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Vector;
import java.util.logging.Level;
import java.util.logging.Logger;
import servlets.service.LogError;




/**
 *
 * @author dima
 */
public class Servers {
    public boolean ApplicationTest(){
       int ID=getServerID(); 
       boolean test=false;
       if (ID>0){
     GetElementByID r =  new GetElementByID("mySql","ServerList");
        try {
            HashMap usl = new HashMap();
            usl.put("Type", "Aplication");
            usl.put("ServerN",String.valueOf(ID));
            String status=r.get(usl, "Active");
            test = status.equals("1");
        } catch (SQLException ex) {
            String mes="Ошибка получения статуса активного сервера Servers/ApplicationTest";
            Error(mes); 
        }
       }
       else {
         String mes="Ошибка получения ID текущего сервера Servers/ApplicationTest";
            Error(mes);   
       }
 
        return test;
    }

   /**
    * 
    * @param server - Данные сервера
    * @return Возвращает скорость записи и чтения на MSSQL сервер
    */ 
  public  HashMap testMSSQLServer(HashMap server) {
         HashMap res= new  HashMap();
        try {
            long start =  System.currentTimeMillis();
            GetElementsArray t = new GetElementsArray("MSSql","Номенклатура");
            HashMap usl =  new HashMap();
            usl .put("номенклатура", "1");
            ArrayList Fields = new ArrayList();
            Fields.add("номенклатура");
            ArrayList result=t.GetArray(usl, null, 0, 0);
            if (result.size()>0){
             long stop = System.currentTimeMillis()-start;
              res.put("ReadTime", stop);
              res.put("WriteTime", stop);
              
            }
            else {
                res.put("ReadTime", "Error");
              res.put("WriteTime", "Error");
            }
            res.put("Server", server);
            
        } catch (SQLException ex) {
            
        }
        return res;
    }   
    
/**
 * Получает ID текущего сервера на основе таблицы ServerList и текущего IP адреса
 * @return 
 */
    public int getServerID  () {
    int programID=0;    
    String ID = null;
    String iplocal = getHostName();
    Admin.DB.Read.GetElementsArray t = new Admin.DB.Read.GetElementsArray("mySql","ServerList");
        try {
            HashMap usl = new HashMap();
            usl.put("Type", "Aplication");
            ArrayList ServerList = t.GetArray(usl, null, 0, 0);
            for (Object row:ServerList){
                HashMap temp = (HashMap)row;
                if (iplocal.contains(temp.get("Name").toString())){
                  ID = temp.get("ID").toString();
                }
            }
        } catch (SQLException ex) {
            Logger.getLogger(servlets.service.Servers.class.getName()).log(Level.SEVERE, null, ex);
        }
     //Раньше Integer.parseInt(ID) при ненайденном сервере бросал NumberFormatException,
     //который через LogError.ErrorLog ломал ответ клиенту (HTTP 500, клиент сообщал
     //"сервер недоступен"). Возвращаем 0 вместо падения.
     if (ID == null || ID.length() == 0){
         Logger.getLogger(Servers.class.getName()).log(Level.WARNING,
                 "getServerID: сервер ''{0}'' не найден в ServerList (Type=Aplication), возвращён ID=0", iplocal);
         return 0;
     }
     programID = Integer.parseInt(ID);

    return programID;
        
}
 /**
  * Получает директории для записи файлов при синхронизации
  * @return 
  */   
 public  HashMap getSyncDirectory(){
     HashMap result = new HashMap();
     Admin.DB.Read.GetElementsArray t = new Admin.DB.Read.GetElementsArray("mySql","servers_options");
     HashMap usl = new HashMap();
     usl.put("Server_ID", String.valueOf(getServerID()));
        try {
            ArrayList temp = t.GetArray(usl, null,0, 0);
            if (temp.isEmpty()){
               String mes="Ошибка получения директорий для синхронизации файлов: в таблице servers_options нет записей для сервера ID="+getServerID();
               Error(mes);
            }
            else {
                result = (HashMap) temp.get(0);
            }
        } catch (SQLException ex) {
            String mes="Ошибка получения директорий для синхронизации файлов/ ошибка доступа БД";
            Error(mes);
        }
     
     
     return result;
 }   
   /**
  * Возвращает значение имени текущего компьютера
  * @return 
  */
  public  String getHostName(){
 InetAddress in = null;
        try {

            Enumeration e = NetworkInterface.getNetworkInterfaces();
            while(e.hasMoreElements())
            {
                NetworkInterface n = (NetworkInterface) e.nextElement();
                Enumeration ee = n.getInetAddresses();
                while (ee.hasMoreElements())
                {
                    InetAddress i = (InetAddress) ee.nextElement();
                    String tr = i.getHostAddress();
                    if (tr.contains("172")){
                        in=i;
                    }
                }
            }
            
        } catch (SocketException ex) {
             String mes="Ошибка получения IP адреса текущего сервера Servers/getIPLocal()";
            Error(mes); 
            
        }
        //Сервер может не иметь адреса в подсети 172.* (тестовый или
        //облачный сервер). Раньше здесь падал NPE, который ломал
        //логирование и регистрацию новых программ (Error ->
        //LogError -> getServerID). Возвращаем имя локального хоста.
        if (in != null){
            return in.getHostName();
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException ex) {
            return "localhost";
        }
    }  
    /**
     * 
     * @return Возвращает IP адрес текущего сервера
     */
    public String getIPLocal(){
 
     InetAddress in = null;
  
        try {
            in= InetAddress.getLocalHost();
        } catch (UnknownHostException ex) {
            String mes="Ошибка получения IP адреса текущего сервера Servers/getIPLocal()";
            Error(mes); 
        }
               
     //Имя хоста может не разрешаться (например, минимальный контейнер):
        //возвращаем адрес петли вместо NPE.
        if (in==null){
            return "127.0.0.1";
        }
        return in.toString();
    }
    
  public HashMap getActiveServer(String Type){
      HashMap data = new HashMap();
      GetElementsArray t = new GetElementsArray("mySql","ServerList");
      HashMap usl = new HashMap();
      usl.put("Sort", "0");
      usl.put("Online", "1");
      usl.put("Active", "1");
      usl.put("Type", Type);
        try {
            Vector res = t.GetElementsHashMap(usl, null, 0, 0);
            if (res.size()>1){
            String mes="Внимание обнаружено несколько активных серверов типа "+Type;
            Error(mes);      
            }
            else if (res.isEmpty()){
              String mes="Внимание Не обнаружено активных серверов типа "+Type;
            Error(mes);    
            }
           data=(HashMap)res.get(0);
        } catch (SQLException ex) {
           String mes="Ошибка получения IP адреса  Активного сервера Servers/getActiveServer";
            Error(mes); 
        }
      return data;        
  }
  /**
   * 
   * @param Type Тип сервера (mySql,Aplication, Mail, FTP, Report) 
   * @return  Список серверов в формате HashMap
   * (ID, name, IP, Port, Online, Active, Type, ServerN, Role, Login, Password)
   */
  public static ArrayList listServers(String Type){
      
      ArrayList data = new ArrayList();
      GetElementsArray t = new GetElementsArray("mySql","ServerList");
      HashMap usl = new HashMap();
      usl.put("Online", "1");
      usl.put("Type", Type);
        try {
            data = t.GetArray(usl, null, 0, 0);
            if (data.isEmpty()){
                System.err.println("Не найдены сервера типа " +Type);
            }
        } catch (SQLException ex) {
                 System.err.println("Ошибка получения списка серверов " +Type);
                 System.err.println(ex.toString());
        }
      return data;        
  }
  /**
 * Проверка времени чтения и записи на сервер Если тестовая таблица не существует то создается из шаблона
 * @param Name - Название сервера
 * @param server  - Сервер в формате HashMap c данными сервера обязательные поля (IP, Port, Role, Login, Password)
 * @return - Данные проверки сервера
 */
    private HashMap test_server(String Name, HashMap server){
       HashMap result= new HashMap();
       ArrayList log = new ArrayList();
       result.put("Server", server);
        log.add("Запущена проверка сервера "+Name);
       log.add(server.get("IP").toString()+"   PORT "+server.get("Port").toString());
    //Проверка наличия тестовой таблицы)   
        try {  
            if (new BDService("mySql").CreateTableIfNotExist("test", server)){
             log.add("Создана таблица test ");  
            }
        } catch (SQLException ex) {
            log.add(ex.toString());
            Logger.getLogger(DB_Sync.class.getName()).log(Level.SEVERE, null, ex);
        }
     //Проверка времени   
       HashMap speed=Test_mySQL_Server(server);
       result.put("ReadTime",speed.get("Read").toString());
       result.put("WriteTime", speed.get("Write").toString());
       log.add("Время чтения "+speed.get("Read").toString()+" мс   Время записи "+speed.get("Write").toString()+" мс");
       result.put("LOG", log);
       return result;
    }
    /**
     * Основной сервер mySQL (Role=Master, Online=1) из ServerList - ПОСЛЕДНЯЯ
     * такая строка (как в getMYSQLServers/DB_Sync, где значения перезаписываются
     * в цикле). null - нет online-строки Master. Легкое чтение: один SELECT из
     * ServerList, без тестов скорости.
     * @return HashMap строки сервера или null
     */
    public static HashMap getMainServerLight(){
        HashMap main=null;
        try {
            ArrayList serv=listServers("mySql");
            for(Object rec:serv){
                HashMap temp=(HashMap)rec;
                if (temp.get("Online")!=null && "1".equals(temp.get("Online").toString())
                        && temp.get("Role")!=null && "Master".equals(temp.get("Role").toString())){
                    main=temp;
                }
            }
        } catch (Throwable t) {
            /* список серверов недоступен */
        }
        return main;
    }
    /**
     * Контрольный сервер mySQL для таблиц параметров синхронизации и журналов
     * (slave_servers_list, bd_sync_tables, synctablesrq, db_sync_log,
     * db_mssql_sync_log). Раньше страница (syncData.jsp controlServerLight)
     * брала ПЕРВУЮ строку Role=Control из ServerList, а движки
     * (getMYSQLServers/DB_Sync) - ПОСЛЕДНУЮ (перезапись в цикле): при строке
     * Control, указывающей на резервный сервер (D-0215), страница читала
     * журналы/настройки с него и падала "Table 'control.slave_servers_list'
     * doesn't exist", хотя весь контроль синхронизации фактически велся на
     * ОСНОВНОМ сервере. ЕДИНЫЙ выбор (страница + getMYSQLServers + DB_Sync):
     *   1) основной сервер (Role=Master, Online=1), если на нем реально есть
     *      управляющие таблицы - модель работы "весь контроль синхронизации
     *      идет через основной сервер, остальные - зеркала";
     *   2) иначе ПОСЛЕДНЯЯ строка Role=Control (Online=1), на сервере которой
     *      управляющие таблицы фактически есть;
     *   3) иначе последняя строка Role=Control (прежнее поведение движков;
     *      диагностика BDService.resolveTableLocation покажет, где искали).
     * Легкое чтение: один SELECT из ServerList + SHOW TABLES/information_schema
     * на серверах-кандидатах (без тестов скорости).
     * @return HashMap строки сервера или null, если нет ни Control, ни Master
     */
    public static HashMap getControlServerLight(){
        HashMap lastControl=null;
        HashMap lastControlWithTables=null;
        HashMap master=null;
        try {
            ArrayList serv=listServers("mySql");
            for(Object rec:serv){
                HashMap temp=(HashMap)rec;
                if (temp.get("Online")==null || !"1".equals(temp.get("Online").toString())){
                    continue;
                }
                String role=temp.get("Role")==null?"":temp.get("Role").toString();
                if ("Control".equals(role)){
                    lastControl=temp;
                    if (Admin.DB.BDService.hasControlTables(temp)){
                        lastControlWithTables=temp;
                    }
                }
                else if ("Master".equals(role)){
                    master=temp;
                }
            }
        } catch (Throwable t) {
            /* список серверов недоступен */
        }
        if (master!=null && Admin.DB.BDService.hasControlTables(master)){
            return master;
        }
        if (lastControlWithTables!=null){
            return lastControlWithTables;
        }
        return lastControl;
    }
    /**
     *
     * @return Возвращает список серверов для mySQL вместе с данными проверки и логом
     */
  public HashMap getMYSQLServers(){
      HashMap result= new HashMap();
      ArrayList serv=listServers("mySql");
      ArrayList Slave= new ArrayList();
      for(Object rec:serv){
          HashMap temp=(HashMap)rec;
          if (temp.get("Online").toString().equals("1")){
                  if (temp.get("Role").toString().equals("Master")){
                     result.put("Main",test_server("Основной сервер",temp));
                  }
                  if (temp.get("Role").toString().equals("Slave")){
                     Slave.add(test_server("Резервный сервер",temp));
                  }
                }
      }
      // ИЗМЕНЕНО: контрольный сервер выбирается ЕДИНООБРАЗНО со страницей
      // синхронизации и DB_Sync (getControlServerLight - строка с фактическими
      // управляющими таблицами, основной сервер приоритетнее); раньше здесь
      // бралась ПОСЛЕДНЯЯ строка Role=Control (перезапись в цикле), а страница
      // брала ПЕРВУЮ - при строке Control на резервном сервере страница читала
      // журналы/настройки не оттуда, куда пишет движок
      HashMap control=getControlServerLight();
      if (control!=null){
          result.put("Control",test_server("Контрольный сервер",control));
      }
      result.put("Slave", Slave);
      return result;
  }
  
   public boolean TestServer(){
      
      boolean result=false;
      GetElementsArray t = new GetElementsArray("mySql","ServerList");
      HashMap usl = new HashMap();
      usl.put("Sort", "0");
      usl.put("Online", "1");
      usl.put("Type", "Aplication");
        try {
            Vector res = t.GetElementsHashMap(usl, null, 0, 0);
             if (res.isEmpty()){
              String mes="Внимание Не обнаружено  серверов типа "+"Aplication";
            Error(mes);    
            }
             else {
                 result=true;
             }
         
        } catch (SQLException ex) {
           String mes="Ошибка получения списка серверов типа "+"Aplication";
            Error(mes); 
            result=false;
        }
      return result;        
  }
  /**
   * 
   * @param server Сервер для подключения
   * @return Проверка скорости работы mySQL сервера возвращает HASHMAP с полями Read (Время чтения записи, мс) Write (время записи значения, мс)
   * Запись ведется в таблицу TEST.
   */ 
  public HashMap Test_mySQL_Server(HashMap server){
      HashMap result= new HashMap();
      GetElementByID t = new GetElementByID("mySql","test",server);
      HashMap usl = new HashMap();
      usl.put("Test", "Read");
      String ReadStr;
        try {
            //Проверка скорости чтения с сервера
            Date date1= new Date();
            ReadStr = t.get(usl, "time");
            Date date2= new Date();
            long ml= date2.getTime()-date1.getTime();
            if (ReadStr!=null){
                result.put("Read", ml);
            }
            else {
                result.put("Read", "Error");
            }
          // Проверка скорости записи на сервер  
         SaveIntoBase st = new SaveIntoBase("mySql","test", server);
         HashMap data= new HashMap();
         data.put("time", result.get("Read").toString());
         HashMap usl1= new HashMap();
         usl1.put("test", "Read");
         Date date3= new Date();
         boolean write=st.update(usl, data);
         Date date4= new Date();
         long ml1= date4.getTime()-date3.getTime();
         if (write){
             result.put("Write", ml1);
         }
         else {
            result.put("Write", "Error"); 
         }
         usl1.put("test", "Write");
         data.put("time", result.get("Write").toString());
         st.update(usl, data);
        } catch (SQLException ex) {
            Logger.getLogger(Servers.class.getName()).log(Level.SEVERE, null, ex);
        }
      
      return result;
  } 
  
  private void Error(String Mes){
      LogError log  = new LogError();
      log.ErrorLog(Mes);
      log.ErrorMail(Mes);
  }
}
