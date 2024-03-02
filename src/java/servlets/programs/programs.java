/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.programs;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Vector;
import java.util.logging.Level;
import java.util.logging.Logger;
import servlets.service.GetElementByID;
import servlets.service.GetElementsArray;
import servlets.service.LogError;
import servlets.service.SaveIntoBase;
import Utils.ServerDate;

/**
 *
 * @author dima
 */
public class programs {
    public  String getProgramID(HashMap data){
        String IP = data.get("IP").toString();
        String Type=data.get("Type").toString();
        String ID = "";
        GetElementByID t = new GetElementByID("mySql","Program_Options_ID");
        GetElementByID t1= new GetElementByID("mySql","programs_type");
        
        try {
            String PR_Typ_Str=t1.get(Type,"ID", "Name");
            HashMap temp= new HashMap();
            temp.put("IP", data.get("IP").toString());
            temp.put("Type", PR_Typ_Str);
            ID=t.get(temp,"ID");
            if (ID==null){
            String mes="Запуск не зарегистрированной программы IP"+IP+"Программа "+Type;
            Error(mes);    
            }
        } catch (SQLException ex) {
          String mes="Запуск не зарегистрированной программы IP"+IP+"Программа "+Type;
          Error(mes);
        }
        
        return ID;
    }
    public String getProgramType(String ID){
        GetElementByID t = new GetElementByID("mySql","Program_Options_ID");
        String result="";
        try {
            result=t.get(ID,"Type", "ID");
        } catch (SQLException ex) {
         String mes="Ошибка получения типа программы ID "+ID;
            Error(mes);      
        }
        return result;
    }
    public String getProgramTypeID(String Name){
        GetElementByID t = new GetElementByID("mySql","programs_type");
        String result="";
        try {
            result=t.get(Name,"ID", "Name");
        } catch (SQLException ex) {
         String mes="Ошибка получения типа программы типа "+Name;
            Error(mes);      
        }
        return result;
    }
    public  String getMachineType(String ID){
        String result = null;
        GetElementByID t = new GetElementByID("mySql","Program_Options_ID");
        try {     
            result=t.get(ID,"Machine_Type", "ID");
        } catch (SQLException ex) {
           String mes="Не удается получить тип установки для программы ID "+ID;
          Error(mes); 
        }
        
        return result;
    }
    public  HashMap getMachine(String ProgramID) throws SQLException{
       HashMap res = new HashMap();
       String Type =getMachineType(ProgramID);
       GetElementByID t1= new GetElementByID("mySql","machines");
       String Mtype=t1.get(Type, "M_Type", "ID");
       res.put("Type", Mtype);
       GetElementByID t = new GetElementByID("mySql","Program_Options_ID");
       String Serial=t.get(ProgramID, "Serial", "ID");
       res.put("Serial", Serial);
       String IP=t.get(ProgramID, "IP", "ID");
       res.put("IP", IP);
       String Name_1=t1.get(Type, "IP", "ID");
       res.put("Name", Name_1);
       res.put("M_ID",Type);
       return res;
   }
    public  String regProgram(HashMap data){
        String ID="";
        String Serial =data.get("Serial").toString();
        String IP=data.get("IP").toString();
        String PR_Type=data.get("Type").toString();
        
         String mes1="Начало регистрации программы IP"+IP+"Программа "+PR_Type+"Серийный номер установки "+Serial;
            Error(mes1);  
        GetElementByID t = new GetElementByID("mySql","machines");
        GetElementByID t1= new GetElementByID("mySql","programs_type");
        if (!Serial.equals("000")){
        try {
            String Type=t.get(Serial, "ID", "Serial_N");
            if (Type==null){
               String mes="Не найден серийный номер установки №"+Serial+" IP "+IP+"Программа "+PR_Type;
               Error(mes);
                
            }
            else {
                String PR_Typ_Str=t1.get(PR_Type,"ID", "Name");
                SaveIntoBase s = new SaveIntoBase("mySql","Program_Options_ID");
                HashMap sav= new HashMap();
                sav.put("Type", PR_Typ_Str);
                sav.put("IP", IP);
                sav.put("Serial", Serial);
                sav.put("Machine_Type", Type);
                GetElementByID tt = new GetElementByID("mySql","machines");
                String M_Type=tt.get(Serial,"M_Type", "Serial_N");
                boolean good=s.insert(sav);
                if (!good){
                String mes="Не удалось зарегистрировать программу №"+Serial+" IP "+IP+"Программа "+PR_Type;
               Error(mes); 
                }
                else {
                  HashMap d= new HashMap();
                  d.put("IP", IP);
                  d.put("Type",PR_Type);
                  ID=getProgramID(d);  
                  HashMap create = new HashMap();
                  create.put("MType", M_Type);
                  create.put("PRType", PR_Typ_Str);
                  create.put("ID", ID);
                  createProgramOptions(create);
                  setStatus(ID,PR_Typ_Str,IP);
                  String mes2="Завершена регистрации программы IP"+IP+"Программа "+PR_Type+"Серийный номер установки "+Serial+"ID программы "+ID;
                 Error(mes2);  
                }
            } 
        } catch (SQLException ex) {
            String mes="Не найден серийный номер установки №"+Serial+" IP "+IP+"Программа "+PR_Type;
                Error(mes);
        }
        }
        else {
            SaveIntoBase s = new SaveIntoBase("mySql","Program_Options_ID");
            HashMap sav= new HashMap();
                sav.put("Type", getProgramTypeID(PR_Type));
                sav.put("IP", IP);
                sav.put("Serial", Serial);
                sav.put("Machine_Type", 0);
                boolean good = false;
            try {
                good = s.insert(sav);
            } catch (SQLException ex) {
                Logger.getLogger(programs.class.getName()).log(Level.SEVERE, null, ex);
            }
                if (!good){
                String mes="Не удалось зарегистрировать программу №"+Serial+" IP "+IP+"Программа "+PR_Type;
               Error(mes); 
                }
                else {
                  setStatus(ID,getProgramTypeID(PR_Type),IP);  
                  String mes2="Завершена регистрации программы IP"+IP+"Программа "+PR_Type+"Серийный номер установки "+Serial+"ID программы "+ID;
                }
        }
        return ID;
    }
    
 public boolean createProgramOptions(HashMap data){
     boolean f= false;
     
     String ID=data.get("ID").toString();
     programs pr = new programs();
     String M_Type = "";
        try {
            HashMap machine =pr.getMachine(ID);
            M_Type=machine.get("Type").toString();
        } catch (SQLException ex) {
            
        }
     String pr_Type=data.get("PRType").toString();
     GetElementsArray t = new GetElementsArray("mySql","Program_Options_Type");
     HashMap usl = new HashMap();
     usl.put("Sort", "0");
     usl.put("Type", pr_Type);
     usl.put("ID", M_Type);
        try {
            Vector res = t.GetElementsHashMap(usl, null, 0, 0);
         for (Iterator it = res.iterator(); it.hasNext();) {
             HashMap re = (HashMap)it.next();
             HashMap new_str= new HashMap();
             new_str.put("ID", ID);
             new_str.put("Parametr", re.get("Parametr").toString());
             new_str.put("Value", re.get("Value").toString());
             SaveIntoBase s= new SaveIntoBase("mySql","Program_Options_Service");
             boolean good=s.insert(new_str);
             if (!good){
                String mes="Ошибка записи опций программы ID"+ID+"Программа "+pr_Type+" вызвано programs/createProgramOptions";
                Error(mes); 
             }
            
         }
         
                String mes="Созданы настройки опций программы ID"+ID+"Программа "+pr_Type+"";
                Error(mes);
             
            
        } catch (SQLException ex) {
          String mes="Ошибка создания опций программы ID"+ID+"Программа "+pr_Type+" вызвано programs/createProgramOptions";
                Error(mes);
        }
     
     
     return f;
 }   
 
 public  boolean setStatus(String ID,String Type,String IP){
     boolean f=false;
     HashMap data = new HashMap();
     data.put("Type", Type);
     data.put("Status","ONLINE");
     data.put("Program_ID", ID);
     data.put("Date", ServerDate.get());
     data.put("IP", IP);
     GetElementByID t1 = new GetElementByID("mySql","Program_Status");
     SaveIntoBase t= new SaveIntoBase("mySql","Program_Status");
     if (ID!=null & Type!=null & IP!=null){
     
        try {
            if (t1.get(ID,"Status", "Program_ID")!=null){
             
                Vector Fields = new Vector();
                Fields.addElement("Type");
                Fields.addElement("Status");
                Fields.addElement("Date");
                Fields.addElement("IP");
                Vector Values = new Vector();
                Values.addElement(Type);
                Values.addElement("ONLINE");
                Values.addElement(ServerDate.get());
                Values.addElement(IP);
             t.update("Program_ID", ID, Fields, Values);
                
            }  
            else {
                 t.insert(data);
            }
            f=true;
        } 
        catch (SQLException ex) {
          String mes="Ошибка обновления статуса программы ID"+ID+"Программа "+Type+"IP  "+IP+" вызвано programs/setStatus";
                Error(mes);  
     f=false;
        } 
     }  
     else {
         if (IP==null){
             IP ="Error";
         }
       String mes="Ошибка обновления статуса программы ID"+ID+"Программа "+Type+"IP  "+ IP;  
       Error(mes);
     }
     return f;
 }
 public boolean setStatus(String ID){
     String Type=getMachineType(ID);
     GetElementByID t = new GetElementByID("mySql","Program_Options_ID");
     String IP;
        try {
            IP = t.get(ID, "IP", "ID");
            return setStatus(ID,Type,IP);
        } catch (SQLException ex) {
            String mes="Ошибка обновления статуса программы ID"+ID+"Программа "+Type+" вызвано programs/setStatus";
               Error(mes);
           return false; 
        }
     
 }
 public HashMap LoadProgramOptions(String ID){
     HashMap data = new HashMap();
     GetElementsArray t = new GetElementsArray("mySql","Program_Options_Service");
     HashMap usl= new HashMap();
     usl.put("Sort", "0");
     usl.put("ID", ID);
     Vector Fields = new Vector();
     Fields.addElement("Parametr");
     Fields.addElement("Value");
        try {
            Vector temp= t.GetElementsHashMap(usl,Fields ,0,0);
         for (Iterator it = temp.iterator(); it.hasNext();) {
             HashMap temp1 = (HashMap)it.next();
             GetElementByID t1= new GetElementByID("mySql","Program_Options_Parameters");
             String ParName =t1.get(temp1.get("Parametr").toString(),"Name", "ID");
             data.put(ParName, temp1.get("Value").toString());
         }
        } catch (SQLException ex) {
            String mes="Ошибка загрузки опций программы ID "+ID;
            Error(mes);
        }
     return data;
 }
 private void Error(String Mes){
     LogError er  = new LogError();
     er.ErrorLog(Mes);
     er.ErrorMail(Mes);
 }
    
}
