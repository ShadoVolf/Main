/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.update;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Vector;
import java.util.logging.Level;
import java.util.logging.Logger;
import servlets.service.GetElementByID;
import servlets.service.GetElementsArray;


/**
 *
 * @author dima
 */
public class Program_Update {
    private  HashMap Get_Program_Parameters(String ID){
        HashMap result = new HashMap();
        GetElementsArray t = new GetElementsArray("mySql","softversion");
        Vector Fields = new Vector();
        Fields.addElement("Version");
        Fields.addElement("Date");
        Fields.addElement("Size");
        Fields.addElement("MD5");
        HashMap usl = new HashMap();
        usl.put("Sort", "0");
        usl.put("Program_ID", ID);
        Vector temp = null;
        try {
            temp = t.GetElementsHashMap(usl, Fields, 0, 0);
        } catch (SQLException ex) {
            Logger.getLogger(Program_Update.class.getName()).log(Level.SEVERE, null, ex);
        }
        result=(HashMap)temp.get(0);
        return result;
    }
    public  boolean IsNeedUpdate(HashMap data){
        boolean result=true;
        if (data!=null){
            if(data.size()>0){
                    HashMap local = Get_Program_Parameters(data.get("ID").toString());
                     if (data.get("MD5")!=null){
                        if (data.get("Version").toString().equals(local.get("Version").toString()) & data.get("MD5").toString().equals(local.get("MD5").toString()) ){
                            result=false;
                        }
                     }
            }
            }
        return result;
    }
    public HashMap UpdateFile(HashMap data){
        HashMap result = new HashMap();
        HashMap local = Get_Program_Parameters(data.get("ID").toString());
        result.putAll(local);
        GetElementByID t = new GetElementByID("mySql","softversion");
        HashMap usl = new HashMap();
        usl.put("Field", "Bin");
        usl.put("Usl_Field", "Program_ID");
        usl.put("Usl_Value", data.get("ID").toString());
        try {
            byte[] file_data=t.getFile(usl);
            result.put("File", file_data);
            result.put("File_Length", file_data.length);
        } catch (SQLException ex) {
            result.put("File", null);
            result.put("File_Length", 0);
           Logger.getLogger(Program_Update.class.getName()).log(Level.SEVERE, null, ex); 
        }
        
        return result;
    }
    
    
}
