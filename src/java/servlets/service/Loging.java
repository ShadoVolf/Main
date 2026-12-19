/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.service;

import Admin.DB.Connect.Connect;
import Admin.DB.Write.SaveIntoBase;
import Admin.Servers.ServerDate;
import Admin.Servers.Servers;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import servlets.Options.NPK2ServerConstants;


/**
 *
 * @author dima
 */
public class Loging {
    public  boolean Log(HashMap temp){
       boolean t= false;
       String sql="insert into "+temp.get("LogType").toString()+" (`Type`,`Program_ID`,`Message`,`Date`,`IP`) values ('";
       sql=sql+temp.get("Type").toString()+"','";
       sql=sql+temp.get("ID").toString()+"','";
       sql=sql+temp.get("Message").toString()+"','";
       sql=sql+temp.get("Date").toString()+"','";
       sql=sql+temp.get("IP").toString()+"')";
        try {
            Connection base = Connect.getConnection("mySql");
            Statement st=base.createStatement();
            st.executeUpdate(sql);
            st.close();
            t=true;
        } catch (SQLException ex) {
           String Mes1="Ошибка записи Лога  в БД Logging/Log";
           LogError log = new LogError();
           log.ErrorMail(Mes1);
           t=false;
        }
      return t; 
   }
   
   public  boolean LogMail(HashMap temp){
        boolean t= false;
        //Маршрутизация по логике почтового сервера (P Mail Server):
        //от приложений (сервлеты Log_Servlet/ErrorLog_Servlet, установка-
        //отправитель FROM=serial@domain) - в ящики app_*,
        //от самого сервера - в ящики main_*.
        //Категория: ErrorLog -> error, предупреждение по тексту -> warning,
        //остальное -> log.
        boolean fromServer;
        Object from = temp.get("FROM");
        if (from == null || from.toString().trim().isEmpty()){
            //FROM не задан - сообщение формирует сам сервер (Loging/LogError
            //без FROM, например при сбоях БД)
            fromServer=true;
        }
        else {
            fromServer = from.toString().equalsIgnoreCase(NPK2ServerConstants.EMAIL);
        }
        //Сбой отправки письма (нет javax.activation на современных JDK, SMTP
        //недоступен и т.п.) не должен распространяться на вызывающий сервлет:
        //раньше исключение из sendText через ErrorLog/Error откатывало ответ
        //клиенту (HTTP 500 - клиент сообщал "сервер недоступен").
        try {
            String addres = MailBoxes.addressForLog(temp, fromServer);
            String subj= temp.get("Type").toString()+" #"+temp.get("ID").toString()+" IP "+temp.get("IP").toString()+" DATE "+temp.get("Date").toString();
            Mail mm = new Mail();
            //Отправитель конверта: исходный FROM (установка) если задан,
            //иначе ящик сервера. SMTP AUTH выполняется ящиком main в Mail.sendText
            //независимо от From (P Mail Server проверяет только получателя).
            String sender = (from == null || from.toString().trim().isEmpty()) ? NPK2ServerConstants.EMAIL : from.toString().trim();
            //Адрес сервера берётся из MailServerConfig; MAIL_SERVER_IP в вызове
            //сохранён для совместимости
            t=mm.sendText(NPK2ServerConstants.MAIL_SERVER_IP, addres, sender, subj, temp.get("Message").toString());
        } catch (Throwable ex) {
            System.err.println("Loging.LogMail: ошибка отправки письма (журнал/ошибка фиксируются без него): "+ex);
        }

        return t;
    }
   /**
    * Записывает лог синхронизации таблиц MSSQL
    * @param MainServer - основной сервер
    * @param ControlServer - контрольный сервер
    * @param mes - Сообщение
    * @param Detail -  детальный лог
    */
   public static void MS_DB_LOG(HashMap MainServer, HashMap ControlServer, String mes, String Detail){
       LOG_ALL(MainServer,ControlServer,mes,Detail,"db_mssql_sync_log");
   
   }
  /**
   * Записывает лог синхронизации таблиц mysql
   * @param MainServer -  Основной сервер
   * @param ControlServer - контрольный сервер
   * @param mes -  сообщение
   * @param Detail  - детальный лог
   */ 
   public static void DB_LOG(HashMap MainServer, HashMap ControlServer, String mes, String Detail){
       LOG_ALL(MainServer,ControlServer,mes,Detail,"db_sync_log");
        
   }
   
   private static void LOG_ALL(HashMap MainServer, HashMap ControlServer, String mes, String Detail, String Table){
        try {
            SaveIntoBase st = new SaveIntoBase("mySql",Table, ControlServer);
            HashMap Data = new HashMap();
            Data.put("Main_IP", MainServer.get("IP").toString());
            Data.put("Control_IP", ControlServer.get("IP").toString());
            Data.put("time", ServerDate.getDB_STR());
            Data.put("log", mes);
            Data.put("Detail", Detail);
            Servers sr= new Servers();
            Data.put("Aplication_ID", sr.getServerID());
            
            st.insert(Data);
        } catch (SQLException ex) {
            Logger.getLogger(Loging.class.getName()).log(Level.SEVERE, null, ex);
        }
   }
}
