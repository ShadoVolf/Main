/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.SyncFiles;

import java.sql.Connection;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Vector;
import servlets.Options.NPK2ServerConstants;
import servlets.programs.programs;
import servlets.service.Connect.Connect;
import servlets.service.Connect.ConnectAccess;
import servlets.service.GetElementsArray;
import servlets.service.LogError;
import servlets.service.Loging;
import servlets.service.Mail;
import servlets.service.SaveIntoBase;

/**
 *
 * @author User
 */
public class MdbWrite {
    private HashMap filename;
    private HashMap machine;
    private String path;
    private String Name;
    private String ProgramID;
    private Connection conn;
   public  MdbWrite(HashMap file,String ID,String ServerName){
        this.filename=file;
        ProgramID=ID;
        machine= new HashMap();
         path=filename.get("Path").toString();
        Name=filename.get("Name").toString();
        try {
            conn=ConnectAccess.ConnectAccessFile(path, ServerName);
            programs pr = new programs();
            machine=pr.getMachine(ProgramID);
        } catch (SQLException ex) {
            String Mes="Не удается открыть файл данных путь "+ path+" файл "+Name+" установка "+ID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes); 
        }
        
        
             
    }
   
    private boolean  writeConfiguration(){
          boolean f=false;
        try {
                
                GetElementsArray ar = new GetElementsArray("Access","Configuration");
                  Vector Fields = new Vector();
                  Fields.addElement("nConfigurationID");
                  Fields.addElement("nSetupFileIndex");
                  Fields.addElement("strStartCrystalID");
                  Fields.addElement("strStopCrystalID");
                  Fields.addElement("strStartingSerialNumber");
                  Fields.addElement("nSetupFileIndex");
                  Fields.addElement("nSetupFileIndex");
                  Fields.addElement("nSetupFileIndex");
                  HashMap usl = new HashMap();
                  usl.put("Sort", "0");
                  Vector data=ar.GetElementsHashMap(usl, Fields, 0, 0, conn);
            for (Iterator it = data.iterator(); it.hasNext();) {
                Object data1 = it.next();
                HashMap temp = (HashMap) data1;
                temp.put("Name", Name);
                temp.put("Size", filename.get("Size").toString());
                temp.put("MD5", filename.get("MD5").toString());
                temp.put("File_ID", filename.get("ID").toString());
                temp.put("Machine", machine.get("Name").toString());
                temp.put("M_Type", machine.get("Type").toString());
                
            }
                SaveIntoBase ff= new SaveIntoBase("mySql","configuration");
                ff.insert(data);
                f=true;
                
                           }
            catch(Exception ex)
            {
           String Mes="Не удается записать данные в таблицу configuraton путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);      

            }
        return f;
              }
        
  
  private boolean writeCrystalData(){
     
       boolean f= false;
        try
        {
           
            String accdb = "SELECT * FROM `Crystal Data`" ;
            Statement s = conn.createStatement();
            s.execute(accdb);
            ResultSet rs = s.getResultSet();
            
       
       
            
        try {
            
            Connection base = Connect.getConnection("mySql");
            Statement temp = base.createStatement();
         
         
            
            while((rs!=null) && (rs.next()))
            {   
                String sql= "INSERT INTO `crystal data` (nDataID,nSetupFileIndex,strCrystalID,n3ColumnSort,n5ColumnSort,fSetTemperature,fActualTemperature,fFrequencyPPM,strQCStatusFrequency,fCurveFitPPM,strQCStatusCurveFit,fErrorPPM,strQCStatusError,fC0,strQCStatusC0,fC1,strQCStatusC1,fL,strQCStatusL,fRr,strQCStatusRr,dtMeasurementTime,nTableLineNumber,nRepeatCounter,Name,Size,Machine,MD5,M_Type,File_ID) VALUES ('"+
                        rs.getInt(1)+"','"+rs.getInt(2)+"','"+rs.getString(3)+"','"+rs.getInt(4)+"','"+rs.getInt(5)+"','"+rs.getDouble(6)+"','"+rs.getDouble(7)+"','"+rs.getDouble(8)+"','"+
                        rs.getString(9)+"','"+rs.getDouble(10)+"','"+rs.getString(11)+"','"+rs.getDouble(12)+"','"+rs.getString(13)+"','"+rs.getDouble(14)+"','"+rs.getString(15)+"','"+rs.getDouble(16)+"','"+
                        rs.getString(17)+"','"+rs.getDouble(18)+"','"+rs.getString(19)+"','"+rs.getDouble(20)+"','"+rs.getString(21)+"','"+rs.getString(22)+"','"+rs.getInt(23)+"','"+rs.getInt(24)+"','"+
                        filename.get("Name").toString()+"','"+filename.get("Size").toString()+"','"+machine.get("Name").toString()+"','"+filename.get("MD5").toString()+
                        "','"+machine.get("Type").toString()+"','"+filename.get("ID").toString()+"')";
                
               
               
                temp.executeUpdate(sql);
                
            }
            
             s.close();
            
            temp.close();
            base.close();
            f=true;
           
        }
        catch(Exception ex)
        {
          String Mes="Не удается записать данные в таблицу  crystal data путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);     
          
        }
          } catch (SQLException ex) {
              String Mes="Не удается записать данные в таблицу  crystal data путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);  
            
         } 
        return f;
    }

 private boolean writePostProcessData(){
        boolean f=false;
        try
        {
           
            
             String accdb = "SELECT * FROM `post process data`" ;
            Statement s = conn.createStatement();
            s.execute(accdb);
            ResultSet rs = s.getResultSet();
            
       
       
             
        try {
            
            Connection base = Connect.getConnection("mySql");
         Statement temp = base.createStatement();
            while((rs!=null) && (rs.next()))
            {   
                String sql= "INSERT INTO `post process data` (nCurveFitID,nSetupFileIndex,strCrystalID,strQCStatusCrystalData,strQCStatusSetupData,strQCStatusCurveFitData,fReferenceFrequency,fReferenceSetTemperature,"+
                        "fReferenceActualTemperature,fA0,strQCStatusA0,fA1,strQCStatusA1,fA2,strQCStatusA2,fA3,strQCStatusA3,fA4,strQCStatusA4,fTP1,strQCStatusTP1,fTP2,strQCStatusTP2,fTP3,strQCStatusTP3,fIT1,strQCStatusIT1,"+
                        "fIT2,strQCStatusIT2,fCrystalCut,strQCStatusCrystalCut,fRelativeAngle,strQCStatusRelativeAngle,fWCD,strQCStatusWCD,fWCDTemp,strQCStatusWCDTemp,fRMin,strQCStatusRMin,fRMax,strQCStatusRMax,fRDelta,"+
                        "strQCStatusRDelta,nNumberOfCrystals,strStartCrystalID,strStopCrystalID,fFMin,strQCStatusFMin,fFMax,strQCStatusFMax,fFDelta,strQCStatusFDelta,nGroupNumber,strGroupDescription,Name,Size,Machine,MD5,M_Type,File_ID) VALUES ('"+
                        rs.getInt(1)+"','"+rs.getInt(2)+"','"+rs.getString(3)+"','"+rs.getString(4)+"','"+rs.getString(5)+"','"+rs.getString(6)+"','"+rs.getDouble(7)+"','"+rs.getDouble(8)+"','"+
                        rs.getDouble(9)+"','"+rs.getDouble(10)+"','"+rs.getString(11)+"','"+rs.getDouble(12)+"','"+rs.getString(13)+"','"+rs.getDouble(14)+"','"+rs.getString(15)+"','"+rs.getDouble(16)+"','"+
                        rs.getString(17)+"','"+rs.getDouble(18)+"','"+rs.getString(19)+"','"+rs.getDouble(20)+"','"+rs.getString(21)+"','"+rs.getDouble(22)+"','"+rs.getString(23)+"','"+rs.getDouble(24)+"','"+
                        rs.getString(25)+"','"+rs.getDouble(26)+"','"+rs.getString(27)+"','"+rs.getDouble(28)+"','"+rs.getString(29)+"','"+rs.getDouble(30)+"','"+rs.getString(31)+"','"+rs.getDouble(32)+"','"+
                        rs.getString(33)+"','"+rs.getDouble(34)+"','"+rs.getString(35)+"','"+rs.getDouble(36)+"','"+rs.getString(37)+"','"+rs.getDouble(38)+"','"+rs.getString(39)+"','"+rs.getDouble(40)+"','"+
                        rs.getString(41)+"','"+rs.getDouble(42)+"','"+rs.getString(43)+"','"+rs.getInt(45)+"','"+rs.getString(46)+"','"+rs.getString(47)+"','" +
                        rs.getDouble(48)+"','"+rs.getString(49)+"','"+rs.getDouble(50)+"','"+rs.getString(51)+"','"+rs.getDouble(52)+"','"+rs.getString(53)+"','"+rs.getInt(54)+"','"+
                        rs.getString(55)+"','"+filename.get("Name").toString()+"','"+filename.get("Size").toString()+"','"+machine.get("Name").toString()+"','"+filename.get("MD5").toString()+
                        "','"+machine.get("Type").toString()+"','"+filename.get("ID").toString()+"')";
                    temp.executeUpdate(sql);
                
            }
            
             s.close();
            
            temp.close();
            base.close();
             f=true;
        }
        catch(Exception ex)
        {
           String Mes="Не удается записать данные в таблицу  post process data путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);  
            
        }
          } catch (SQLException ex) {
           String Mes="Не удается записать данные в таблицу  post process data путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);  
            
         }  
        return f;
    } 
  
 private boolean writeSetupData(){
        boolean f= false;
        try
        {
           
            
             String accdb = "SELECT * FROM `setup data`" ;
            Statement s = conn.createStatement();
            s.execute(accdb);
            ResultSet rs = s.getResultSet();
      
        try {

            Connection base = Connect.getConnection("mySql");
         Statement temp = base.createStatement();
        
         
            
            while((rs!=null) && (rs.next()))
            {   
                String sql= "INSERT INTO `setup data` (nDataID,nSetupFileIndex,strCrystalID,fSetTemperature,fActualTemperature,"+
                        "strOverallQCStatus,strQCStatus1,fValue1,strQCStatus2,fValue2,strQCStatus3,fValue3,strQCStatus4,fValue4,strQCStatus5,fValue5,strQCStatus6,fValue6,strQCStatus7,fValue7,strQCStatus8,fValue8,"
                        + "strQCStatus9,fValue9,strQCStatus10,fValue10,strQCStatus11,fValue11,strQCStatus12,fValue12,strQCStatus13,fValue13,strQCStatus14,fValue14,strQCStatus15,fValue15,"
                        + "Name,Size,Machine,MD5,M_Type,File_ID) VALUES ('"+
                        rs.getInt(1)+"','"+rs.getInt(2)+"','"+rs.getString(3)+"','"+rs.getDouble(4)+"','"+rs.getDouble(5)+"','"+rs.getString(6)+"','"+rs.getString(7)+"','"+rs.getDouble(8)+"','"+
                        rs.getString(9)+"','"+rs.getDouble(10)+"','"+rs.getString(11)+"','"+rs.getDouble(12)+"','"+rs.getString(13)+"','"+rs.getDouble(14)+"','"+rs.getString(15)+"','"+rs.getDouble(16)+"','"+
                        rs.getString(17)+"','"+rs.getDouble(18)+"','"+rs.getString(19)+"','"+rs.getDouble(20)+"','"+rs.getString(21)+"','"+rs.getDouble(22)+"','"+rs.getString(23)+"','"+rs.getDouble(24)+"','"+
                        rs.getString(25)+"','"+rs.getDouble(26)+"','"+rs.getString(27)+"','"+rs.getDouble(28)+"','"+rs.getString(29)+"','"+rs.getDouble(30)+"','"+rs.getString(31)+"','"+rs.getDouble(32)+"','"+
                        rs.getString(33)+"','"+rs.getDouble(34)+"','"+rs.getString(35)+"','"+rs.getDouble(36)+"','"+
                        filename.get("Name").toString()+"','"+filename.get("Size").toString()+"','"+machine.get("Name").toString()+"','"+filename.get("MD5").toString()+
                        "','"+machine.get("Type").toString()+"','"+filename.get("ID").toString()+"')";
               
                
              
               
                temp.executeUpdate(sql);
                
            }
            
             s.close();
            
            temp.close();
            base.close();
            f=true;
            
        }
        catch(Exception ex)
        {
             String Mes="Не удается записать данные в таблицу  post setup data путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes); 
            
        }
          } catch (SQLException ex) {
           String Mes="Не удается записать данные в таблицу  post setup data путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);   
            
         }  
        return f;
    }   

 private boolean writeSetupHeaders(){
        boolean f=false;
        try
        {
           
             String accdb = "SELECT * FROM `setup file headers`" ;
            Statement s = conn.createStatement();
            s.execute(accdb);
            ResultSet rs = s.getResultSet();
  
        try {
            
            Connection base = Connect.getConnection("mySql");
         Statement temp = base.createStatement();
        
         
            
            while((rs!=null) && (rs.next()))
            {   
                String sql= "INSERT INTO `setup file headers` (nSetupFilesID,nSetupFileIndex,strFileName,dtFileDate,strFrequencyType,"+
                        "fReferenceFrequency,fResistance,fPower,strBasePowerUnit,fReferenceCL,fPhysicalLoad,strLoadType,fSpurResistance1,fSpurPower1,strSpurPowerUnit1,"+
                        "fSearchDelay,fSearchSweepRange,fSearchSweepStart,fSearchSweepStop,fSearchStepSize,strSweepType,nAverages,Name,Size,Machine,MD5,M_Type,File_ID) VALUES ('"+
                        rs.getInt("nSetupFilesID")+"','"+rs.getInt("nSetupFileIndex")+"','"+rs.getString("strFileName")+"','"+rs.getString("dtFileDate")+"','"+rs.getString("strFrequencyType")+"','"+rs.getDouble("fReferenceFrequency")+"','"+rs.getDouble("fResistance")+"','"+rs.getDouble("fPower")+"','"+
                        rs.getString("strBasePowerUnit")+"','"+rs.getDouble("fReferenceCL")+"','"+rs.getDouble("fPhysicalLoad")+"','"+rs.getString("strLoadType")+"','"+rs.getDouble("fSpurResistance1")+"','"+rs.getDouble("fSpurPower1")+"','"+rs.getString("strSpurPowerUnit1")+"','"+rs.getDouble("fSearchDelay")+"','"+
                        rs.getDouble("fSearchSweepRange")+"','"+rs.getDouble("fSearchSweepStart")+"','"+rs.getDouble("fSearchSweepStop")+"','"+rs.getDouble("fSearchStepSize")+"','"+rs.getString("strSweepType")+"','"+rs.getInt("nAverages")+"','"+
                        filename.get("Name").toString()+"','"+filename.get("Size").toString()+"','"+machine.get("Name").toString()+"','"+filename.get("MD5").toString()+
                        "','"+machine.get("Type").toString()+"','"+filename.get("ID").toString()+"')";
               
                
              
               
                temp.executeUpdate(sql);
                
            }
            
             s.close();
            
            temp.close();
            base.close();
            f=true;
        }
        catch(Exception ex)
        {
         String Mes="Не удается записать данные в таблицу  Setup headers путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);    
           
        }
          } catch (SQLException ex) {
           String Mes="Не удается записать данные в таблицу  Setup headers путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);   
            
         } 
        return f;
    }   

 private boolean writeTemperatureTable(){
      boolean f= false;
        try
        {
           
            
             String accdb = "SELECT * FROM `temperature table`" ;
            Statement s = conn.createStatement();
            s.execute(accdb);
            ResultSet rs = s.getResultSet();
     
        try {

            Connection base = Connect.getConnection("mySql");
         Statement temp = base.createStatement();
        
         
            
            while((rs!=null) && (rs.next()))
            {   
                String sql= "INSERT INTO `temperature table` (nTemperatureTableID,strAction,strMeasure,strMeasureInterval,fSetTemperature,"+
                        "fSlewRate,fSoakTime,fStepSize,fInterval,nTimes,strParameter,Name,Size,Machine,MD5,M_Type,File_ID) VALUES ('"+
                        rs.getInt(1)+"','"+rs.getString(2)+"','"+rs.getString(3)+"','"+rs.getString(4)+"','"+rs.getDouble(5)+"','"+rs.getDouble(6)+"','"+rs.getDouble(7)+"','"+rs.getDouble(8)+"','"+
                        rs.getDouble(9)+"','"+rs.getInt(10)+"','"+rs.getString(11)+"','"+
                        filename.get("Name").toString() +"','"+filename.get("Size").toString() +"','"+machine.get("Name").toString()+"','"+filename.get("MD5").toString()+
                        "','"+machine.get("Type").toString()+"','"+filename.get("ID").toString()+"')";

                temp.executeUpdate(sql);
                
            }
            
             s.close();
            
            temp.close();
            base.close();
            f=true;
          
        }
        catch(Exception ex)
        {
         String Mes="Не удается записать данные в таблицу  temperature table путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);   
           
        }
          } catch (SQLException ex) {
          String Mes="Не удается записать данные в таблицу  temperature table путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           Error(Mes);  
            
         } 
        return f;
    }   
 
 
  
   public boolean copyDBSaunders(){
       boolean f=false;
        try {
            
       boolean f1=writeCrystalData();
       boolean f2=writeConfiguration();
       boolean f3=writePostProcessData();
       boolean f4=writeSetupData();
       boolean f5=writeSetupHeaders();
       boolean f6=writeTemperatureTable();
       conn.commit();
       conn.close();
       while (!conn.isClosed()){
           Thread.sleep(1000);
           conn.close();
       }
       conn=null;
       System.gc();
       Date crd = new Date();
       SimpleDateFormat sdf=new SimpleDateFormat("dd.MM.YY hh:mm:ss");
       String sdate=sdf.format(crd);
       if (f1&f2&f3&f4&f5&f6){
           String mes="Файл "+filename.get("Name").toString()+" добавлен в БД "+sdate+" Установка "+machine.get("Name").toString()+"# "+machine.get("Serial").toString();
           HashMap log = new HashMap();
           log.put("LogType","Sync_LOG");
           log.put("ID", ProgramID);
           log.put("Type", machine.get("Type").toString());
           log.put("Message", mes);
           log.put("IP", machine.get("IP").toString());
           log.put("Date", sdate);
           Loging log1 = new Loging();
           log1.Log(log);
           //log.put("FROM", NPK2ServerConstants.EMAIL);
           //log1.LogMail(log);
           Files ff= new Files();
           ff.dbWrite(filename, machine, ProgramID);
           f=true; 
 
       }
       else {
           SaveIntoBase ss0 = new SaveIntoBase("mySql","files");
           ss0.delete("ID", filename.get("ID").toString());
           SaveIntoBase ss = new SaveIntoBase("mySql","crystal data");
           ss.delete("File_ID", filename.get("ID").toString());
           SaveIntoBase ss1 = new SaveIntoBase("mySql","configuration");
           ss1.delete("File_ID", filename.get("ID").toString());
           SaveIntoBase ss2 = new SaveIntoBase("mySql","setup data");
           ss2.delete("File_ID", filename.get("ID").toString());
           SaveIntoBase ss3 = new SaveIntoBase("mySql","setup file headers");
           ss3.delete("File_ID", filename.get("ID").toString());
           SaveIntoBase ss4 = new SaveIntoBase("mySql","temperature table");
           ss4.delete("File_ID", filename.get("ID").toString());
           SaveIntoBase ss5 = new SaveIntoBase("mySql","post process data");
           ss5.delete("File_ID", filename.get("ID").toString());
           String Mes="Ошибка записи в БД файла путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("M_ID").toString()+" File_ID "+filename.get("Name").toString();
           Error(Mes); 
           Mail m = new Mail();
           
           m.sendMultiMessage(NPK2ServerConstants.EMAIL, "root@npk2.morion", Mes, Mes, path+"\\"+Name, NPK2ServerConstants.MAIL_SERVER_IP);
           
       }
       
        } catch (SQLException ex) {
        String Mes="Ошибка записи в БД файла путь "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("M_ID").toString()+" File_ID "+filename.get("Name").toString();
           Error(Mes);     
           try {
               conn.close();
           } catch (SQLException ex1) {
              Mes="Ошибка закрытия подключения к БД "+ path+" файл "+Name+" установка "+ProgramID+" тип установки "+machine.get("M_ID").toString()+" File_ID "+filename.get("Name").toString();
           Error(Mes); 
           }
        } catch (InterruptedException ex) {
            
        }
      
     return f;  
   }
   private void Error(String Mes){
       LogError log  = new LogError();
       log.ErrorLog(Mes);
       log.ErrorMail(Mes);
   }
}
