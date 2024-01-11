/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.Options;

import Admin.Servers.Servers;
import java.util.HashMap;
import servlets.service.LogError;


/**
 *
 * @author User
 */
public class NPK2ServerConstants {
   public static final  String FTP_PATH="/FTPROOT";  
   //Основной mysql сервер
   public static  String MYSQL_SERVER_IP="172.16.20.30";
   public static final  String MYSQL_SERVER_DATABASE="coordinator";
   public static final  String MYSQL_Driver="com.mysql.jdbc.Driver";
   public static final  String MYSQL_SERVER_USER="root";
   public static final  String MYSQL_SERVER_PASSWORD="arcanum";
   
   public static final HashMap  <String, String> MYSQL_Main_Server= new HashMap<>();  
   static {
       MYSQL_Main_Server.put("IP", "172.16.20.30");
       MYSQL_Main_Server.put("DB", "coordinator");
       MYSQL_Main_Server.put("Login", "root");
       MYSQL_Main_Server.put("Password", "arcanum");
       MYSQL_Main_Server.put("Port", "3306");
   }
     
   //Контрольный mySQL сервер  
   public static final HashMap  <String, String> MYSQL_Control_Server= new HashMap<>();  
   static {
       MYSQL_Control_Server.put("IP", "MES1");
       MYSQL_Control_Server.put("DB", "control");
       MYSQL_Control_Server.put("Login", "root");
       MYSQL_Control_Server.put("Password", "arcanum");
       MYSQL_Control_Server.put("Port", "3306");
   }
   // Сервер MSSQL
   public static final  String MSSQL_SERVER_IP="SQL4\\SQLAPPS"; 
   public static final  String MSSQL_SERVER_DATABASE="RqSql";
   public static final  String MSSQL_Driver="com.microsoft.sqlserver.jdbc.SQLServerDriver";
   public static final  String MSSQL_SERVER_USER="msql";
   public static final  String MSSQL_SERVER_PASSWORD="MkndKfEquAqDexj";
   
   
    public static final HashMap  <String, String> MSSQL_Server= new HashMap<>();  
   static {
       MSSQL_Server.put("IP", "SQL4\\SQLAPPS");
       MSSQL_Server.put("DB", "RqSql");
       MSSQL_Server.put("Login", "msql");
       MSSQL_Server.put("Password", "MkndKfEquAqDexj");
       MSSQL_Server.put("Port", "1433");
       
   }
   
   
   public static final  String USER_DEFAULT_ACCESS_LEVEL="8"; 
   public static boolean LOG_ERRORS_DB=true;
   public static boolean LOG_ERRORS_MAIL=true;
   public static String MAIL_SERVER_IP="172.16.20.20";
   public static final String EMAIL="Application.Server@npk2.morion";
   public static final String MarkerM10exe ="C:\\SinMark\\MARKER.exe";
   public static final String MarkerM10temp ="C:\\\\temp\\\\";

  public static final String MarkerLNCSexe ="C:\\marker\\marker.exe";
   

   public static final String MarkerLNCStemp ="\"C://marker//files//";
  // public static String[] SERVER_SYNC_FILES_DIRECTORY ={"E:\\Server\\Server_Data_Files","C:\\BitNamiJBossStack\\jboss\\welcome-content\\FTPROOT",
    //                                                 "C:\\glassfish-5.0\\glassfish5\\glassfish\\domains\\domain1\\docroot\\Machines\\Files"};
   //public static String[] SERVER_SYNC_FILES_ACHIVE_DIRECTORY ={"C:\\Server\\Archive","C:\\BitNamiJBossStack\\jboss\\welcome-content\\FTPROOT\\Archive",
    //                                                 "C:\\glassfish-5.0\\glassfish5\\glassfish\\domains\\domain1\\docroot\\Machines\\Files\\Archive"};

   public static final String[] W2200Tables=  {"Configuration","Crystal Measurements","General Storage","Run Information","Setup File Headers","Setup Measurements","Temperature Table"};
   public static final String[] TTS100Tables={"ProductionTest","MeasResults"};
   //Разделитель БД
   public static final String[] mySQL_Separator={"`","`"};
   public static final String[] MSSQL_Separator={"[","]"};
   
   public static final String[] ControlServerTablesList={"bd_sync_tables","db_mssql_sync_log","db_sync_log","slave_servers_list","synctablesrq","test"};
   
   public static final String[] BlockTables={"Psi_stat_","configuration_","crystal_data_","lianoz_new_","numbercurrent_","post_process_data_",
       "setup_data_", "setup_file_headers_","transat_temp_","transatconfig_","Test_","test","KH7700_config_","KH7700_temp_"};
   private static HashMap SERVER_DIRECTORY;
  /**
   * Возвращает рабочии директории сервера
   * @return 
   */ 
   public static HashMap get_SERVER_DIRECTORY(){
       if (SERVER_DIRECTORY != null){
            return SERVER_DIRECTORY;
       }
       else {
           Servers ser =  new Servers();
           SERVER_DIRECTORY = ser.getSyncDirectory();
           return SERVER_DIRECTORY;
       }
       
   }
    protected static void ErrorSend(String Mes){
          LogError log = new LogError();
           log.ErrorLog(Mes);
           log.ErrorMail(Mes);
     } 
}
