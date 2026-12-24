/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.Servers;

import java.util.HashMap;
import servlets.Options.NPK2ServerConstants;

/**
 * Класс для хранения настроек серверов БД.
 * @author dima
 */
public class Server_Options {
    
   private final String IP;
   private final String Port;
   private final String DATABASE;
   private final String Driver;
   private  String Type;
   private final String USER;
   private final String Password;
   /**
    * 
    * @param type Тип сервера (mySql,MSSQL)
    * @param data HashMap c данными сервера обязательные поля (IP, Port, Role, Login, Password)
    */
   public Server_Options(String type, HashMap data){
       Type=type;
       if (data.containsKey("Driver")){
           Type = data.get("Driver").toString();
       }
       switch (Type) {
           case "mySql":
               Driver="com.mysql.jdbc.Driver";
               break;
           case "MSSql":
               Driver="com.microsoft.sqlserver.jdbc.SQLServerDriver";
               break;
           case "MariaDB":
                Driver="org.mariadb.jdbc.Driver";
                break;   
           default:
               Driver="com.mysql.jdbc.Driver";
               break;
       }
     IP=data.get("IP").toString();
     Port=data.get("Port").toString();
     // База данных по умолчанию определяется ролью сервера; ниже может быть
     // переопределена ключом Schema_Override (см. комментарий в ветке mySql)
     String schema;
     if (Type.equals("mySql") || Type.equals("MariaDB")){
           switch (data.get("Role").toString()) {
               case "Master":
               case "Slave":
                   schema="coordinator";
                   break;
               case "Control":
                   schema="control";
                   break;
               case "mySql_SHEMA":
                 schema="information_schema";
                 break;
               default:
                   schema="";
                   break;
           }
           // ДОБАВЛЕНО: явное указание схемы БД в HashMap сервера (ключ
           // Schema_Override). Используется BDService.resolveTableLocation,
           // когда управляющая таблица (slave_servers_list, bd_sync_tables,
           // synctablesrq, журналы) найдена не в БД, назначенной роли сервера,
           // а в другой БД того же сервера. Обычные строки ServerList такого
           // ключа не содержат - поведение соединений не меняется.
           Object schemaOverride=data.get("Schema_Override");
           if (schemaOverride!=null && schemaOverride.toString().trim().length()>0){
               schema=schemaOverride.toString().trim();
           }
     }
     else {
        schema="RqSql";
     }
     DATABASE=schema;
     
     USER=data.get("Login").toString();
     Password=data.get("Password").toString();
       
   }
   /**
    * Задает сервер по умолчанию.
    * @param type Тип сервера (mySql,MSSQL)
    */
   public Server_Options(String type){
       Type=type;
       switch (Type) {
           case "mySql":
               Driver="com.mysql.jdbc.Driver";
               IP=NPK2ServerConstants.MYSQL_Main_Server.get("IP");
               Port=NPK2ServerConstants.MYSQL_Main_Server.get("Port");
               DATABASE=NPK2ServerConstants.MYSQL_Main_Server.get("DB");
               USER=NPK2ServerConstants.MYSQL_Main_Server.get("Login");
               Password=NPK2ServerConstants.MYSQL_Main_Server.get("Password");
               break;
           case "MSSql":
               Driver="com.microsoft.sqlserver.jdbc.SQLServerDriver";
               IP=NPK2ServerConstants.MSSQL_Server.get("IP");
               DATABASE=NPK2ServerConstants.MSSQL_Server.get("DB");
               Port=NPK2ServerConstants.MSSQL_Server.get("Port");
               USER=NPK2ServerConstants.MSSQL_Server.get("Login");
               Password=NPK2ServerConstants.MSSQL_Server.get("Password");
               break;
            case "MariaDB":
               Driver="org.mariadb.jdbc.Driver";
               IP=NPK2ServerConstants.MYSQL_Main_Server.get("IP");
               Port=NPK2ServerConstants.MYSQL_Main_Server.get("Port");
               DATABASE=NPK2ServerConstants.MYSQL_Main_Server.get("DB");
               USER=NPK2ServerConstants.MYSQL_Main_Server.get("Login");
               Password=NPK2ServerConstants.MYSQL_Main_Server.get("Password");
               break;   
           default:
               Driver="com.mysql.jdbc.Driver";
               IP=NPK2ServerConstants.MYSQL_Main_Server.get("IP");
               Port=NPK2ServerConstants.MYSQL_Main_Server.get("Port");
               DATABASE="information_schema";
               USER=NPK2ServerConstants.MYSQL_Main_Server.get("Login");
               Password=NPK2ServerConstants.MYSQL_Main_Server.get("Password");
               break;
       }
        
   }
   
   /**
    * 
    * @return Возвращает пользователя сервера
    */
   public String getUser(){
       return USER;
   }
   /**
    * 
    * @return Возвращает пароль сервера
    */
   public String getPassword(){
       return Password;
   }
   /**
    * 
    * @return Возвращает класс драйвера 
    */
   public String getDriver(){
       return Driver;
   }
   /**
    * 
    * @return Возвращает строку соединения
    */
   public String getURL(){
       String url = null;
       if (Type.equals("MSSql")){
           url="jdbc:sqlserver://"+IP+";databaseName="+DATABASE;
       }
       else if(Type.equals("mySql")){
           url="jdbc:mysql://"+IP+":"+Port+"/"+DATABASE;
       }
        else if(Type.equals("MariaDB")){
           url="jdbc:mariadb://"+IP+":"+Port+"/"+DATABASE;
       }
       return url;
   }

    
}
