/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.SyncFiles;

import Admin.DB.Read.GetElementsArray;
import Admin.DB.Write.SaveIntoBase;
import Utils.FilesUtils;
import com.linuxense.javadbf.DBFReader;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import servlets.SyncFiles.iintefaces.SyncFilesWrite;
import servlets.programs.programs;

import servlets.service.LogError;
import servlets.service.Loging;
import Utils.ServerDate;

/**
 *Абстрактныый класс получения и переноса в БД фалов измерительных установок
 * 
 */
public abstract class WriteDataFiles implements SyncFilesWrite{
    protected final HashMap file;  //Данные измерительного файла.
    protected final String Program_ID; //ID установки
    protected final String path;
    protected final String Name;
    protected  HashMap machine;
    protected HashMap RowHeaders;
    protected HashMap FilesData;
    public WriteDataFiles(HashMap file,String Program_ID){
        this.file=file;
        this.Program_ID=Program_ID;
        path=file.get("Path").toString();
        Name=file.get("Name").toString();
        machine= new HashMap();
         try {
            programs  pr = new programs();
            machine=pr.getMachine(Program_ID);
        } catch (SQLException ex) {
         Error("Ошибка полшучения данных установки "+Program_ID);   
        }
        
    }
 /**
   * Добавляет запись о записанном файле в таблицу saunders,  а также устанавливает флаг записи в таблицу Files
   * @param filename - Имя файла
   * @param machine -  Установка
   * @param ProgramID  - Номер ИД программы
   */
    private  void dbWrite(){
          
        try {
            Admin.DB.Write.SaveIntoBase t = new Admin.DB.Write.SaveIntoBase("mySql","saunders");
            HashMap sav= new HashMap();
            sav.put("FileName", file.get("Name").toString());
            sav.put("Size", file.get("Size").toString());
            sav.put("Machine", machine.get("Name").toString());
            sav.put("File_ID", file.get("ID").toString());
            sav.put("Date", ServerDate.get());
            t.insert(sav);
            
            Admin.DB.Write.SaveIntoBase t1 = new Admin.DB.Write.SaveIntoBase("mySql","files");
            HashMap usl= new HashMap();
            usl.put("ID", file.get("ID").toString());
            HashMap data= new HashMap();
            data.put("WriteBD", "1");
            t1.UpdatePR(usl, data, "coordinator");
        } catch (SQLException ex) {
         String Mes="Ошибка записи информации о файле в талицу saunders путь "+ file.get("Path").toString()+" файл "+file.get("Name").toString()+" установка "+Program_ID+" тип установки "+machine.get("Name").toString()+" File_ID "+file.get("ID").toString();
           Error(Mes);
             
        }      
    }
    
  /**
   * Копирует данные файла DBF в указанную таблицу
   * @param TableName Имя таблицы в БД mySQL
   * @return TRUE если копирование прошло успешно. 
   * @throws SQLException Исключения записи в БД
   */  
  protected boolean CopyDBF(String TableName) throws SQLException{
       boolean result=false;
            InputStream inputStream = null;
            DBFReader reader = null;  
            ArrayList allData = new ArrayList();   
      try {
           
            inputStream = new FileInputStream(path+"\\"+FileMask.getPointIndex(Name)+".DBF");
            reader = new DBFReader(inputStream);
            HashMap TableHeaders=getTableHeaders("Default");
            Object[] rowObjects;
            while((rowObjects = reader.nextRecord()) != null)
            {
                HashMap data= new HashMap();
                for (int i=0;i<rowObjects.length;i++){
                    if (TableHeaders.containsKey(String.valueOf(i))){
                        HashMap FieldsData=(HashMap)TableHeaders.get(String.valueOf(i));
                        String Field=FieldsData.get("Name").toString();
                        if (rowObjects[i]==null || rowObjects[i].toString().isEmpty()){
                            rowObjects[i]=0;
                        }
                        else {
                            String Column_Type=FieldsData.get("Type").toString();
                            if (Column_Type.equals("Double")){
                                double temp=Double.valueOf(rowObjects[i].toString());
                                rowObjects[i]=String.valueOf(temp);
                            }
                        }
                        data.put(Field, rowObjects[i]);
                    }
                }
                addFilesData(data);
                allData.add(data);
                SaveIntoBase st = new SaveIntoBase("mySql",TableName);
                result=st.insert(data);
            }
           dbWrite(); 
            String mes="Файл "+file.get("Name").toString()+" добавлен в БД "+ServerDate.get()+" Установка "+machine.get("Name").toString()+" # "+machine.get("Serial").toString();
            logMes(mes);
        } catch (FileNotFoundException ex) {
            result=false;
            Error("Ошибка доступа к файлу " +Name+" Установка "+machine.get("Name").toString());
            Logger.getLogger(WriteDataFiles.class.getName()).log(Level.SEVERE, null, ex);
        }
      finally {
          if (reader!=null){
              reader.close();
              try {
                  if (inputStream!=null){
                         inputStream.close();
                  }
              } catch (IOException ex) {
                  Logger.getLogger(WriteDataFiles.class.getName()).log(Level.SEVERE, null, ex);
              }
          }
      }
      try {
            WriteToMSFiles(allData);
      }
      catch (Exception ex){
        Error("Ошибка отправки файла в таблицу MS_Files "+machine.get("Type").toString());  
      }
    return result;  
  }  
 /**
  * Записывает результаты измерения в таблицу MS_Files Данные предварительно сжимаются. 
  * @param Data Данные ArrayList of HashMap
  * @return true при нормальной записи. 
  */ 
private boolean WriteToMSFiles(ArrayList Data){
    boolean result=false;
    SaveIntoBase st = new SaveIntoBase("mySql","MS_Files");
    HashMap save= new HashMap();
    save.put("FileName", file.get("Name").toString());
    save.put("FileSize", file.get("Size").toString());
    save.put("FileType", file.get("Type").toString());
    save.put("File_MD5", file.get("MD5").toString());
    save.put("File_ID", file.get("ID").toString());
    save.put("FileName", file.get("Name").toString());
    save.put("M_Type", machine.get("Type").toString());
    save.put("Machine", machine.get("Name").toString());
    save.put("Data", FilesUtils.ToZip(Data));
        try {
            result=st.insert(save, null, "Data");
        } catch (SQLException ex) {
             Error("Ошибка отправки файла в таблицу MS_Files "+machine.get("Type").toString());
            Logger.getLogger(WriteDataFiles.class.getName()).log(Level.SEVERE, null, ex);
        }
    return result;
}  
  /**
   * Добавляет параметры файла данных в исходящую строку данных БД
   * @param temp строка данных БД
   */  
protected void addFilesData(HashMap temp){
    temp.put(FilesData.get("Name"), file.get("Name").toString());
    temp.put(FilesData.get("Size"), file.get("Size").toString());
    temp.put(FilesData.get("MD5"), file.get("MD5").toString());
    temp.put(FilesData.get("ID"), file.get("ID").toString());
    temp.put(FilesData.get("M_Type"), machine.get("Type").toString());
    temp.put(FilesData.get("Machine"), machine.get("Name").toString());
}    
    
/**
 * Получает список полей таблицы файла данных и их индексы
 * @param TableName Название таблицы фалов данных
 * @return 
 */
    protected HashMap getTableHeaders(String TableName){
       HashMap result= new HashMap();
        try {
            
            GetElementsArray t = new GetElementsArray("mySql","MS_Table_Headers");
            HashMap usl = new HashMap();
            usl.put("TableName", TableName);
            usl.put("Machine_Type", machine.get("Type").toString());
            ArrayList tem=t.GetArray(usl, null, 0, 0);
            result=Utils.Utility.ArrayList_To_HashMap(tem, "ID");
            
        } catch (SQLException ex) {
            Error("Ошибка получения полей файла данных для установки типа "+machine.get("Type").toString()+" Таблица "+TableName);
            Logger.getLogger(WriteDataFiles.class.getName()).log(Level.SEVERE, null, ex);
            
        }
       return result; 
    }
    /**
     * Лог процесса
     * @param Mes 
     */
    protected void logMes(String Mes){
                HashMap log = new HashMap();
                log.put("LogType","Sync_LOG");
                log.put("ID", Program_ID);
                log.put("Type", machine.get("Type").toString());
                log.put("Message", Mes);
                log.put("IP", machine.get("IP").toString());
                log.put("Date", ServerDate.get());
                Loging log1 = new Loging();
                log1.Log(log);
    }
    /**
     * Сообщение об ошибке
     * @param Mes 
     */
    protected void Error(String Mes){
     LogError log = new LogError();
     log.ErrorLog(Mes);
     log.ErrorMail(Mes);
 } 
    
}
