/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.service;


import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Vector;
import java.util.logging.Level;
import java.util.logging.Logger;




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
 * Получает ID текущего сервера на основе таблицы ServerList и текущего IP адреса
 * @return 
 */
    public int getServerID  () {
    int programID=0;    
    //String config="C:\\appserver.config";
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
            Logger.getLogger(Servers.class.getName()).log(Level.SEVERE, null, ex);
        }
     //Раньше Integer.parseInt(ID) при ненайденном сервере бросал
     //NumberFormatException, который через LogError.ErrorLog ломал ответ
     //клиенту (HTTP 500, клиент сообщал "сервер недоступен"), а при
     //регистрации новой программы (RegProgramID -> Error -> LogError ->
     //getServerID) - саму регистрацию. Возвращаем 0 вместо падения.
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
        //Адрес 172.* может отсутствовать (тестовый/облачный сервер, машина
        //разработчика): раньше NPE здесь ронял getServerID -> LogError ->
        //ErrorLog/ErrorMail - ЛОМАЛАСЬ САМА ЗАПИСЬ ЖУРНАЛА и ответ клиенту
        //(HTTP 500). Возвращаем имя локального хоста.
        if (in != null){
            return in.getHostName();
        }
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException ex2) {
            return "localhost";
        }
    }  
    
    public String getIPLocal(){
 
     InetAddress in = null;
  
        try {
            in= InetAddress.getLocalHost();
        } catch (UnknownHostException ex) {
            String mes="Ошибка получения IP адреса текущего сервера Servers/getIPLocal()";
            Error(mes); 
        }
               
     //Имя хоста может не разрешаться (минимальный контейнер, нет записи в
     //hosts): раньше NPE выбрасывался в LogError.ErrorLog/ErrorMail при
     //КАЖДОЙ записи журнала - сбой регистрации новых программ и HTTP 500
     //вместо ответа клиенту. Возвращаем адрес петли.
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
            //Сервера FTP из системы убраны: для типа ftp ошибку отсутствия активных серверов не пишем
            else if (res.isEmpty() && !"ftp".equalsIgnoreCase(Type)){
              String mes="Внимание Не обнаружено активных серверов типа "+Type;
            Error(mes);
            }
            //Пустой результат (ftp и другие типы без активных серверов) больше не
            //приводит к IndexOutOfBoundsException на res.get(0): раньше это ломало
            //ответ Ajax.ActiveServer (HTTP 500) и клиент сообщал "сервер недоступен".
            if (res.isEmpty()){
                return data;
            }
           data=(HashMap)res.get(0);
        } catch (SQLException ex) {
           String mes="Ошибка получения IP адреса  Активного сервера Servers/getActiveServer";
            Error(mes); 
        }
      return data;        
  }
  public ArrayList listServers(String Type){
      
      ArrayList data = new ArrayList();
      GetElementsArray t = new GetElementsArray("mySql","ServerList");
      HashMap usl = new HashMap();
      usl.put("Sort", "0");
      usl.put("Online", "1");
      usl.put("Type", Type);
        try {
            Vector res = t.GetElementsHashMap(usl, null, 0, 0);
             //Сервера FTP из системы убраны: отсутствие серверов типа ftp ошибкой не считается,
             //проверка для ftp не выполняется (не пишем в ErrorLog и не рассылаем письма)
             if (res.isEmpty() && !"ftp".equalsIgnoreCase(Type)){
              String mes="Внимание Не обнаружено  серверов типа "+Type;
            Error(mes);
            }
        for (int i=0; i<res.size();i++){
            HashMap temp= new HashMap();
          temp=(HashMap)res.get(i);
          data.add(temp);
        }    
         
        } catch (SQLException ex) {
           String mes="Ошибка получения списка серверов типа "+Type;
            Error(mes); 
        }
      return data;        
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
  private void Error(String Mes){
      LogError log  = new LogError();
      log.ErrorLog(Mes);
      log.ErrorMail(Mes);
  }
}
