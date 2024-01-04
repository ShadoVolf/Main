/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.service.Connect;

import servlets.Options.NPK2ServerConstants;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Properties;

/**
 *
 * @author User
 */
public class Connect {
   
   public static Connection getConnection(String Type) throws SQLException{
       
       Connection base = null;
       if (Type.equals("MSSql")){
            
        try {
            Class.forName(NPK2ServerConstants.MSSQL_Driver).newInstance();            
        } catch (Exception e) {
        }        
          Properties properties = new Properties();
            properties.setProperty("user", NPK2ServerConstants.MSSQL_SERVER_USER);
            properties.setProperty("password", NPK2ServerConstants.MSSQL_SERVER_PASSWORD);
            properties.setProperty("useUnicode", "true");
            properties.setProperty("characterEncoding", "cp1251");
            String connectionUrl = "jdbc:sqlserver://"+NPK2ServerConstants.MSSQL_SERVER_IP+
                    ";databaseName="+NPK2ServerConstants.MSSQL_SERVER_DATABASE;
            base = DriverManager.getConnection(connectionUrl, properties); 
  
       }
       else if(Type.equals("mySql")){
         
        try {
            Class.forName(NPK2ServerConstants.MYSQL_Driver).newInstance();            
        } catch (Exception e) {
        }          
        Properties properties = new Properties();
            properties.setProperty("user",NPK2ServerConstants.MYSQL_SERVER_USER );
            properties.setProperty("password", NPK2ServerConstants.MYSQL_SERVER_PASSWORD);
            properties.setProperty("useUnicode", "true");
            properties.setProperty("characterEncoding", "cp1251");
            String sql="jdbc:mysql://"+NPK2ServerConstants.MYSQL_SERVER_IP+
                    ":3306/"+NPK2ServerConstants.MYSQL_SERVER_DATABASE;
            base = DriverManager.getConnection("jdbc:mysql://"+NPK2ServerConstants.MYSQL_SERVER_IP+
                    ":3306/"+NPK2ServerConstants.MYSQL_SERVER_DATABASE, properties);   
       }
       
       
       
       
       return base;
   } 
   
   private static String getConnectionURL(String DBType, HashMap server){
       String result = "jdbc:";
       if (DBType.equals("mySql")){
       result="jdbc:mysql://"+server.get("IP").toString()+
                    ":"+server.get("Port").toString()+"//"+server.get("DB").toString();
       }
        if (DBType.equals("MSSql")){
       result = "jdbc:sqlserver://"+server.get("IP").toString()+
                    ";databaseName="+server.get("DB").toString();
       }
       
       return result;
   }
   
   public static Connection getConnection(String Type, HashMap Server) throws SQLException{
       HashMap ConServer= new HashMap();
       Connection base = null;
      if (Type.equals("MSSql")){
                if (Server==null){
                    ConServer=NPK2ServerConstants.MSSQL_Server;
                }
                else {
                   ConServer.put("Driver", NPK2ServerConstants.MSSQL_Driver);
                   ConServer.put("DB", NPK2ServerConstants.MSSQL_Server.get("DB"));
                }
      }
      else if(Type.equals("mySql")){
           if (Server==null){
                    ConServer=NPK2ServerConstants.MYSQL_Main_Server;
                }
                else {
                   ConServer.put("Driver", NPK2ServerConstants.MYSQL_Driver);
                   if (ConServer.containsKey("Role")){
                       if (ConServer.get("Role").toString().equals("Control")){
                            ConServer.put("DB", NPK2ServerConstants.MYSQL_Control_Server.get("DB"));
                       }
                       else {
                            ConServer.put("DB", NPK2ServerConstants.MYSQL_Main_Server.get("DB"));
                       }
                   }  
                }
      }
        try {
            Class.forName(ConServer.get("Driver").toString()).newInstance();            
        } catch (ClassNotFoundException | IllegalAccessException | InstantiationException e) {
        }        
          Properties properties = new Properties();
            properties.setProperty("user", ConServer.get("Login").toString());
            properties.setProperty("password", ConServer.get("Password").toString());
            properties.setProperty("useUnicode", "true");
            properties.setProperty("characterEncoding", "cp1251");
            base = DriverManager.getConnection(getConnectionURL(Type,ConServer), properties); 
  
       return base;
   } 
    
    
}
