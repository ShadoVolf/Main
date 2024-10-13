/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.SyncFiles;

import Admin.DB.Connect.Connect;
import Utils.Utility;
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

import servlets.service.Connect.ConnectAccess;
import servlets.service.GetElementsArray;
import servlets.service.LogError;
import servlets.service.Loging;
import servlets.service.Mail;
import servlets.service.SaveIntoBase;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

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
           DecimalFormat formatter = new DecimalFormat("#.#####"); // Используем # для нулей и запятую как разделитель
           DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ENGLISH); // Используем Locale.ENGLISH для точки как разделителя
           formatter.setDecimalFormatSymbols(symbols);
           formatter.setMaximumFractionDigits(5);
         
            
            while((rs!=null) && (rs.next()))
            {  
                
 
                
                Double Col8;
                String Col8_Str;
                if (Utility.isValidDouble(rs.getString(8))){
                    
                    Col8 =Double.parseDouble(rs.getString(8));
                    if (Math.abs(Col8)>50000){
                        Col8 = 1E+5;
                        
                    }
                }
                else {
                    Col8 = 1E+5;
                }
                Col8_Str = formatter.format(Col8);
                
                Double Col10;
                String Col10_Str;
                if (Utility.isValidDouble(rs.getString(10))){
                    Col10 =Double.parseDouble(rs.getString(10));
                    if (Math.abs(Col10)>50000){
                        Col10 = 1E+5;
                    }                   
                }
                else {
                    Col10 = 1E+5;
                }
                Col10_Str = formatter.format(Col10);
                
                Double Col12;
                String Col12_Str;
                if (Utility.isValidDouble(rs.getString(12))){
                    Col12 =Double.parseDouble(rs.getString(12));
                    if (Math.abs(Col12)>50000){
                        Col12 = 1E+5;
                    } 
                    
                }
                else {
                    Col12 = 1E+5;
                }
                Col12_Str = formatter.format(Col12);
                //C0
                  Double Col14;
                  String Col14_Str;
                  formatter = new DecimalFormat("0.###E0");
                  formatter.setDecimalFormatSymbols(symbols);
                  formatter.setMaximumFractionDigits(5);
                if (Utility.isValidDouble(rs.getString(14))){
                    Col14 =Double.parseDouble(rs.getString(14));
                    if (Math.abs(Col14)>100){
                        Col14 = 0.0;
                    } 
                }
                else {
                    Col14 = 0.0;
                }
                Col14_Str = formatter.format(Col14);
                //Cq
                  Double Col16;
                  String Col16_Str;
                if (Utility.isValidDouble(rs.getString(16))){
                    Col16 =Double.parseDouble(rs.getString(16));
                    if (Math.abs(Col16)>100){
                        Col16 = 0.0;
                    } 
                }
                else {
                    Col16 = 0.0;
                }
                Col16_Str = formatter.format(Col16);
                
                   Double Col18;
                   String Col18_Str;
                if (Utility.isValidDouble(rs.getString(18))){
                    Col18 =rs.getDouble(18);
                    if (Math.abs(Col18)>100000){
                        Col18 =1E+5;
                    }
                }
                else {
                    Col18 = 1E+30;
                }
                Col18_Str = formatter.format(Col18);
                formatter = new DecimalFormat("#.#####");
                formatter.setDecimalFormatSymbols(symbols);
                formatter.setMaximumFractionDigits(5);
                String Col20_Str;
                   Double Col20;
                if (Utility.isValidDouble(rs.getString(20))){
                    Col20 =rs.getDouble(20);
                    if (Col20<0 || Col20>50000){
                        Col20 =0.0;
                    }
                }
                else {
                    Col20 = 1E+30;
                }
                Col20_Str = formatter.format(Col20);

                String sql= "INSERT INTO `crystal data` (nDataID,nSetupFileIndex,strCrystalID,n3ColumnSort,n5ColumnSort,fSetTemperature,fActualTemperature,fFrequencyPPM,strQCStatusFrequency,fCurveFitPPM,strQCStatusCurveFit,fErrorPPM,strQCStatusError,fC0,strQCStatusC0,fC1,strQCStatusC1,fL,strQCStatusL,fRr,strQCStatusRr,dtMeasurementTime,nTableLineNumber,nRepeatCounter,Name,Size,Machine,MD5,M_Type,File_ID) VALUES ('"+
                        rs.getInt(1)+"','"+rs.getInt(2)+"','"+rs.getString(3)+"','"+rs.getInt(4)+"','"+rs.getInt(5)+"','"+rs.getDouble(6)+"','"+rs.getDouble(7)+"','"+Col8_Str+"','"+
                        rs.getString(9)+"','"+Col10_Str+"','"+rs.getString(11)+"','"+Col12_Str+"','"+rs.getString(13)+"','"+Col14_Str+"','"+rs.getString(15)+"','"+Col16_Str+"','"+
                        rs.getString(17)+"','"+Col18_Str+"','"+rs.getString(19)+"','"+Col20_Str+"','"+rs.getString(21)+"','"+rs.getString(22)+"','"+rs.getInt(23)+"','"+rs.getInt(24)+"','"+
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
           DecimalFormat formatter = new DecimalFormat("#.#####"); // Используем # для нулей и запятую как разделитель
           DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ENGLISH); // Используем Locale.ENGLISH для точки как разделителя
           formatter.setDecimalFormatSymbols(symbols);
           formatter.setMaximumFractionDigits(4);
         
            
            while((rs!=null) && (rs.next()))
            {   
                Double Col8;
                String Col8_Str;
                if (Utility.isValidDouble(rs.getString(8))){
                    
                    Col8 =Double.parseDouble(rs.getString(8));
                    if (Math.abs(Col8)>50000){
                        Col8 = 1E+30;
                        
                    }
                }
                else {
                    Col8 = 1E+30;
                }
                Col8_Str = formatter.format(Col8);
                
                
                 Double Col10;
                 String Col10_Str;
                if (Utility.isValidDouble(rs.getString(10))){
                    Col10 =Double.parseDouble(rs.getString(10));
                    if (Math.abs(Col10)>50000){
                        Col10 = 1E+30;
                        
                    }
                }
                else {
                    Col10 = 1E+30;
                }
                Col10_Str = formatter.format(Col10);
                
                String Col12_Str;
                 Double Col12;
                if (Utility.isValidDouble(rs.getString(12))){
                    Col12 =Double.parseDouble(rs.getString(12));
                    if (Math.abs(Col12)>50000){
                        Col12= 1E+30;
                        
                    }
                }
                else {
                    Col12 = 1E+30;
                }
                Col12_Str = formatter.format(Col12);
                
                 Double Col14;
                 String Col14_Str;
                if (Utility.isValidDouble(rs.getString(14))){
                    Col14 =Double.parseDouble(rs.getString(14));
                    if (Math.abs(Col14)>50000){
                        Col14= 1E+30;
                        
                    }
                }
                else {
                    Col14 = 1E+30;
                }
                 Col14_Str = formatter.format(Col14);
                 
                 
                 Double Col16;
                 String Col16_Str;
                if (Utility.isValidDouble(rs.getString(16))){
                    Col16 =Double.parseDouble(rs.getString(16));
                    if (Math.abs(Col16)>50000){
                        Col16= 1E+30;
                        
                    }
                }
                else {
                    Col16 = 1E+30;
                }
                Col16_Str = formatter.format(Col16);
                
                
                  Double Col18;
                  String Col18_Str;
                if (Utility.isValidDouble(rs.getString(18))){
                    Col18 =Double.parseDouble(rs.getString(18));
                    if (Math.abs(Col18)>50000){
                        Col18= 1E+30;
                        
                    }
                }
                else {
                    Col18 = 1E+30;
                }
                Col18_Str = formatter.format(Col18);
                
                
                  Double Col20;
                  String Col20_Str;
                if (Utility.isValidDouble(rs.getString(20))){
                    Col20 =Double.parseDouble(rs.getString(20));
                     if (Math.abs(Col20)>50000){
                        Col20= 1E+30;
                        
                    }
                }
                else {
                    Col20 = 1E+30;
                }
                Col20_Str = formatter.format(Col20);
                
                
                  Double Col22;
                  String Col22_Str;
                if (Utility.isValidDouble(rs.getString(22))){
                    Col22 =Double.parseDouble(rs.getString(22));
                    if (Math.abs(Col22)>50000){
                        Col22= 1E+30;
                        
                    }
                }
                else {
                    Col22 = 1E+30;
                }
                
                Col22_Str = formatter.format(Col22);
                
                
                  Double Col24;
                  String Col24_Str;
                if (Utility.isValidDouble(rs.getString(24))){
                    Col24 =Double.parseDouble(rs.getString(24));
                     if (Math.abs(Col24)>50000){
                        Col24= 1E+30;
                        
                    }
                }
                else {
                    Col24 = 1E+30;
                }
                Col24_Str = formatter.format(Col24);
                
                  Double Col26;
                if (Utility.isValidDouble(rs.getString(26))){
                    Col26 =Double.parseDouble(rs.getString(26));
                }
                else {
                    Col26 = 1E+30;
                }
                  Double Col28;
                if (Utility.isValidDouble(rs.getString(28))){
                    Col28 =Double.parseDouble(rs.getString(28));
                }
                else {
                    Col28 = 1E+30;
                }
                  Double Col30;
                if (Utility.isValidDouble(rs.getString(30))){
                    Col30 =Double.parseDouble(rs.getString(30));
                }
                else {
                    Col30 = 1E+30;
                }
                  Double Col32;
                if (Utility.isValidDouble(rs.getString(32))){
                    Col32 =Double.parseDouble(rs.getString(32));
                }
                else {
                    Col32 = 1E+30;
                }
                 Double Col34;
                if (Utility.isValidDouble(rs.getString(34))){
                    Col34 =Double.parseDouble(rs.getString(34));
                }
                else {
                    Col34 = 1E+30;
                }
                 Double Col36;
                if (Utility.isValidDouble(rs.getString(36))){
                    Col36 =Double.parseDouble(rs.getString(36));
                }
                else {
                    Col36 = 1E+30;
                }
                String sql= "INSERT INTO `setup data` (nDataID,nSetupFileIndex,strCrystalID,fSetTemperature,fActualTemperature,"+
                        "strOverallQCStatus,strQCStatus1,fValue1,strQCStatus2,fValue2,strQCStatus3,fValue3,strQCStatus4,fValue4,strQCStatus5,fValue5,strQCStatus6,fValue6,strQCStatus7,fValue7,strQCStatus8,fValue8,"
                        + "strQCStatus9,fValue9,strQCStatus10,fValue10,strQCStatus11,fValue11,strQCStatus12,fValue12,strQCStatus13,fValue13,strQCStatus14,fValue14,strQCStatus15,fValue15,"
                        + "Name,Size,Machine,MD5,M_Type,File_ID) VALUES ('"+
                        rs.getInt(1)+"','"+rs.getInt(2)+"','"+rs.getString(3)+"','"+rs.getDouble(4)+"','"+rs.getDouble(5)+"','"+rs.getString(6)+"','"+rs.getString(7)+"','"+Col8_Str+"','"+
                        rs.getString(9)+"','"+Col10_Str+"','"+rs.getString(11)+"','"+Col12_Str+"','"+rs.getString(13)+"','"+Col14_Str+"','"+rs.getString(15)+"','"+Col16_Str+"','"+
                        rs.getString(17)+"','"+Col18_Str+"','"+rs.getString(19)+"','"+Col20_Str+"','"+rs.getString(21)+"','"+Col22_Str+"','"+rs.getString(23)+"','"+Col24_Str+"','"+
                        rs.getString(25)+"','"+Col26+"','"+rs.getString(27)+"','"+Col28+"','"+rs.getString(29)+"','"+Col30+"','"+rs.getString(31)+"','"+Col32+"','"+
                        rs.getString(33)+"','"+Col34+"','"+rs.getString(35)+"','"+Col36+"','"+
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
