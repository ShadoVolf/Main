/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.SyncFiles;


import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Vector;
import java.util.logging.Level;
import java.util.logging.Logger;

import servlets.Options.NPK2ServerConstants;
import servlets.programs.programs;
import servlets.service.Connect.Connect;
import servlets.service.GetElementByID;
import servlets.service.GetElementsArray;
import servlets.service.LogError;
import servlets.service.Loging;
import servlets.service.SaveIntoBase;
import Utils.ServerDate;
import servlets.service.Servers;

/**
 *
 * @author dima
 */
public class Files {
    public Vector testFiles(Vector data){
        Vector result = new Vector();
        GetElementsArray t = new GetElementsArray("mySql","files");
        int key=0;
        for (Iterator it = data.iterator(); it.hasNext();) {
        
            HashMap datahash=(HashMap)it.next();
                if ((Boolean)datahash.get("Ready")){
             HashMap usl = new HashMap();
             usl.put("Sort", "0");
             usl.put("Name", datahash.get("File").toString());
             usl.put("Size", datahash.get("Size").toString());
             programs pr = new programs();
             String Type=pr.getMachineType(datahash.get("ID").toString());
             usl.put("Machine_Type", Type);
             Vector Fields = new Vector();
             Fields.addElement("Name");
             Fields.addElement("Size");
             Fields.addElement("MD5");
             HashMap dataNew = new HashMap();
             dataNew.put("FileName",datahash.get("File").toString());
             dataNew.put("Size", datahash.get("Size").toString());
             dataNew.put("MD5", datahash.get("MD5").toString());
             dataNew.put("New", true);
             
             
            try {
                Vector temp=t.GetElementsHashMap(usl, Fields, 0, 0);
                if (temp.size()>0){
                    
                    for (Iterator it1 = temp.iterator(); it1.hasNext();) {
                        HashMap temp1 = (HashMap)it1.next();
                        if (temp1.get("MD5")!=null){
                            if (temp1.get("MD5").toString().equals(datahash.get("MD5").toString())){
                                dataNew.put("New", false);
                                key++;
                                break;
                            }
                        }
                        else {
                           dataNew.put("New", true);
                           
                        }
                    }
                }
              
              
                
            } catch (SQLException ex) {
               String Mes="Ошибка тестирования файлов (файл) "+datahash.get("File").toString()+" MD5 "+datahash.get("MD5").toString()+" Size "+datahash.get("Size").toString();
               ErrorSend(Mes);
               
           
            }
     
           result.addElement(dataNew);  
                }
     
        }
  
        return result;
    }
    public boolean UploadCallFiles(Vector data){
        boolean f=false;
        if (data.size()>0){
            HashMap datah=(HashMap)data.get(0);
            String ID=datah.get("ID").toString();
            programs pr = new programs();
            String M_ID=pr.getMachineType(ID);
            
            GetElementsArray t = new GetElementsArray("mySql","Machine_Call_Files");
            HashMap usl = new HashMap();
            usl.put("Machine_ID", M_ID);
            usl.put("Sort", "0");
            try {
                Vector db=t.GetElementsHashMap(usl, null, 0, 0);
                for (Iterator it = data.iterator(); it.hasNext();) {
                    HashMap data1 = (HashMap)it.next();
                    boolean keynew=true;
                    for (Iterator it1 = db.iterator(); it1.hasNext();) {
                        HashMap db1 = (HashMap)it1.next();
                        if (data1.get("File").toString().equals(db1.get("Name").toString()) & data1.get("Path").toString().equals(db1.get("Path").toString())){
                            keynew=false;
                            if (!data1.get("MD5").toString().equals(db1.get("MD5").toString())){
                                HashMap sav = new HashMap();
                                sav.put("MD5", data1.get("MD5").toString());
                                sav.put("Date", ServerDate.get());
                                SaveIntoBase ss = new SaveIntoBase("mySql","Machine_Call_Files");
                                HashMap usl1=new HashMap();
                                usl1.put("Name", data1.get("Name").toString());
                                usl1.put("Machine_ID", M_ID);
                                ss.update(usl, sav);
                                
                            }
                        }
                    }
                  if (keynew){
                      HashMap sav = new HashMap();
                      sav.put("Name", data1.get("File").toString());
                      sav.put("Machine_ID", M_ID);
                      sav.put("MD5", data1.get("MD5").toString());
                      sav.put("Date", ServerDate.get());
                      sav.put("Path", data1.get("Path").toString());
                      SaveIntoBase ss=new SaveIntoBase("mySql","Machine_Call_Files");
                      f=ss.insert(sav);
                  }  
                }
            } catch (SQLException ex) {
                String Mes="Ошибка обновления файлов каллибровки (файл) ID "+ID;
               ErrorSend(Mes); 
            }
            
          }
        return f;
    }
    public  Vector testSetupFiles(Vector data){
        Vector result = new Vector();
         GetElementsArray t = new GetElementsArray("mySql","Setup_Machine_Files");
        if (data.size()>0){
        HashMap tty= (HashMap)data.get(0);
        HashMap usl = new HashMap();
             usl.put("Sort", "0");
             HashMap machine = new HashMap();
            try {
                programs pr = new programs();
                machine=pr.getMachine(tty.get("ID").toString());
            } catch (SQLException ex) {
               
            }
             String Type=machine.get("Type").toString();
             usl.put("M_Type", Type);
             Vector Fields = new Vector();
             Fields.addElement("FileName");
             Fields.addElement("MD5");
             Fields.addElement("Path");
              try {
             Vector temp=t.GetElementsHashMap(usl, Fields, 0, 0);
              for (Iterator it = data.iterator(); it.hasNext();) {
                    HashMap datahash=(HashMap)it.next();
                    datahash.put("New", true);
                    datahash.put("Update", false); 
                if ((Boolean)datahash.get("Ready") & temp.size()>0){
                    for (Iterator it1 = temp.iterator(); it1.hasNext();) {
                        HashMap temp1 = (HashMap)it1.next();
                        if (temp1.get("MD5")!=null){
                            if (temp1.get("FileName").toString().equals(datahash.get("File").toString()) & temp1.get("Path").toString().equals(datahash.get("Path").toString())){
                                datahash.put("New", false);
                                if (!temp1.get("MD5").toString().equals(datahash.get("MD5").toString())){
                                 datahash.put("Update", true);   
                                }
                                
                                break;
                            }
                        }
                       
                    }

           
                }
        result.addElement(datahash);  
        }
        GetElementsArray t1 = new GetElementsArray("mySql","Setup_Machine_Files_New");
        Vector tempnew=t1.GetElementsHashMap(usl, Fields, 0, 0);
        for (Iterator it = result.iterator(); it.hasNext();) {
                    HashMap datahash=(HashMap)it.next();
                if ((Boolean)datahash.get("Ready") & tempnew.size()>0){
                    for (Iterator it1 = tempnew.iterator(); it1.hasNext();) {
                        HashMap tempnew1 = (HashMap)it1.next();
                            if (tempnew1.get("FileName").toString().equals(datahash.get("File").toString()) & tempnew1.get("Path").toString().equals(datahash.get("Path").toString()) &tempnew1.get("MD5").toString().equals(datahash.get("MD5").toString())){
                                datahash.put("New", false);
                                datahash.put("Update",false);                                 
                                break;
                            }                                             
                    }

           
                } 
        }
             
             } catch (SQLException ex) {
               String Mes="Ошибка тестирования  установочных файлов установка "+tty.get("ID").toString();
               ErrorSend(Mes);
               
           
            }
       
        }
        return result;
    }
    public HashMap Get_Setup_File(HashMap usl){
        HashMap result = new HashMap();
        GetElementByID t = new GetElementByID("mySql","Setup_Machine_Files");
        HashMap Fields= new HashMap();
        Fields.put("File", "Blob");
        Fields.put("Path", "String");
        Fields.put("FileName", "String");
        Vector temp=t.getData(usl, Fields);
        if (temp.size()>0){
            result=(HashMap)temp.get(0);
        }
      
        return result;
    }
  public boolean Write_Setup_Files(Vector Data){
      boolean f= false;
      String Type;
      if (Data.size()>0){
          HashMap temp = (HashMap)Data.get(0);
          HashMap machine = null;
          try {
              programs pr = new programs();
              machine =pr.getMachine(temp.get("ID").toString());
          } catch (SQLException ex) {
           ErrorSend("Ошибка получения типа установки files/write_setup_files ID "+temp.get("ID").toString());   
          }
         Type=machine.get("Type").toString();
      
        for (Iterator it = Data.iterator(); it.hasNext();) {
            HashMap Data1 = (HashMap)it.next();
            if ((Boolean)Data1.get("New")||(Boolean)Data1.get("Update")){
            HashMap sav = new HashMap();
            sav.put("M_Type", Type);
            sav.put("FileName", Data1.get("File").toString());
            sav.put("Path", Data1.get("Path").toString());
            sav.put("MD5", Data1.get("MD5").toString());
            sav.put("Size", Data1.get("Size").toString());
            sav.put("FileType", Data1.get("Type").toString());
            if ((Boolean)Data1.get("New")){
            sav.put("Status", "1");
            }
            else {
             sav.put("Status", "2");   
            }
            sav.put("Command", "2");
            sav.put("Date",ServerDate.get() );
            SaveIntoBase ss = new SaveIntoBase("mySql","Setup_Machine_Files_New");
            byte[] file=(byte[])Data1.get("FileData");
            ByteArrayInputStream in = new ByteArrayInputStream(file);
              try {
                  f=ss.insert(sav,in, "File");
              } catch (SQLException ex) {
                 ErrorSend("Ошибка записи  нового  установочного файла "+Data1.get("File").toString());
              }
            }
        }
        
      }
      return f;
  } 
  public boolean Sync_Setup_Files(){
      boolean f;
      HashMap usl = new HashMap();
      usl.put("Status", "1");
      usl.put("Command", "4");
      HashMap usl5 = new HashMap();
      usl5.put("Status", "1");
      usl5.put("Command", "4");
      usl5.put("Sort", "0");
      Vector Fields = new Vector();
            Fields.addElement("ID");
            Fields.addElement("MD5");
            Fields.addElement("M_Type");
            Fields.addElement("FileName");
      GetElementsArray d = new GetElementsArray("mySql","Setup_Machine_Files_New");
      SaveIntoBase tt1= new SaveIntoBase("mySql","Setup_Machine_Files");
              HashMap data_Up= new HashMap();
              data_Up.put("Status", "3");
      Vector s_fields= new Vector();
      s_fields.addElement("M_Type");
      s_fields.addElement("File");
      s_fields.addElement("FileName");
      s_fields.addElement("Path");
      s_fields.addElement("MD5");
      s_fields.addElement("Size");
      s_fields.addElement("FileType");
      s_fields.addElement("Date");
      SaveIntoBase tt= new SaveIntoBase("mySql","Setup_Machine_Files_New");
        try {
            Vector datar =d.GetElementsHashMap(usl5, Fields, 0, 0);
            Connection base=Connect.getConnection("mySql");
            if (datar.size()>0){
            tt.insert(s_fields, s_fields,"Setup_Machine_Files_New" , "Setup_Machine_Files", usl);
            for (Iterator it = datar.iterator(); it.hasNext();) {
                HashMap datar1 = (HashMap)it.next();
                HashMap usl3= new HashMap();
              usl3.put("FileName", datar1.get("FileName").toString());
              usl3.put("M_Type", datar1.get("M_Type").toString());
              tt1.update(usl3, data_Up,base);
            }
            tt.delete("Command", "4");
            }
            HashMap usl1= new HashMap();
            usl1.put("Status", "2");
            usl1.put("Command", "3");
            usl1.put("Sort", "0");
            Vector data=d.GetElementsHashMap(usl1, Fields, 0, 0);
            HashMap FF= new HashMap();
            FF.put("M_Type", "M_Type");
            FF.put("File", "File");
            FF.put("Path", "Path");
            FF.put("MD5", "MD5");
            FF.put("Size", "Size");
            FF.put("Date", "Date");
          for (Iterator it = data.iterator(); it.hasNext();) {
              HashMap data1 = (HashMap)it.next();
              HashMap usl2= new HashMap();
              usl2.put("`Setup_Machine_Files`.`FileName`", data1.get("FileName").toString());
              usl2.put("`Setup_Machine_Files`.`M_Type`", data1.get("M_Type").toString());
              usl2.put("`Setup_Machine_Files_New`.`ID`", data1.get("ID").toString());
              tt.update(FF,"Setup_Machine_Files_New" , "Setup_Machine_Files", usl2);
              
              HashMap usl3= new HashMap();
              usl3.put("FileName", data1.get("FileName").toString());
              usl3.put("M_Type", data1.get("M_Type").toString());
              tt1.update(usl3, data_Up,base);
          }
          tt.delete("Command", "3");    
            f=true;
            base.close();
        } catch (SQLException ex) {
           f=false; 
           
        }
    
       
      return f;
  }
 public String WriteToDisk(String FileName,String Path,byte[] File) throws FileNotFoundException, IOException{
     boolean f= true;
     String Name;
     File file= new File(Path+"\\"+FileName);
     if (file.exists()){
         boolean test=file.delete();
         int i=0;
         Name=FileName;
         while (!test){
             Name=getMask(FileName)+"_"+String.valueOf(i)+".mdb";
             File filetest= new File(Path+"\\"+Name);
             if (filetest.exists()){
                 test=filetest.delete();
             }
             else {
                 test=true;
                 break;
             }
             i++;
         }
         
     }
     else {
         Name=FileName;
     }
     FileOutputStream t = new FileOutputStream(Path+"\\"+Name);
     t.write(File);
     t.flush();
     t.close();
     
     return Name;
 }   
 public void DeleteFromDisk (String FileName, String Path){
    deleteFileMask(FileName,Path);
 }
 
 public boolean WriteToDBSyncFiles(HashMap data){
     boolean f=false;
     String FileName=data.get("FileName").toString();
     byte [] File=(byte[])data.get("File");
     Servers s= new Servers();
     String Path = NPK2ServerConstants.get_SERVER_DIRECTORY().get("SYNC_FILES_DIRECTORY").toString();
     programs pr = new programs();
     HashMap options = pr.LoadProgramOptions(data.get("ID").toString());
     String folder=options.get("ServerFileDirectory").toString();
     Path=Path+"\\"+folder;
     
     File folder1 = new File(Path);
    
     if (!folder1.exists()){
         folder1.mkdirs();
     }
        try {
            
              String ServerName=WriteToDisk(FileName,Path,File);          
               HashMap sav = new HashMap();
              
               String Type=pr.getMachineType(data.get("ID").toString());
               //CompressFile z= new CompressFile(Path,NPK2ServerConstants.SERVER_SYNC_FILES_ACHIVE_DIRECTORY[s.getServerID()-1]+"\\"+folder,Type,folder);
               CompressFile z= new CompressFile(Path,NPK2ServerConstants.get_SERVER_DIRECTORY().get("SYNC_FILES_ACHIVE_DIRECTORY").toString()+"\\"+folder,Type,folder);
               boolean f2=z.addFileToZip(ServerName);
               sav.put("Name", ServerName);
               sav.put("Size", data.get("Size").toString());
               sav.put("ProgramID", data.get("ID").toString());
               sav.put("Time", ServerDate.get());
               sav.put("Complete", "1");
               sav.put("MD5",data.get("MD5").toString());  
               GetElementByID tt = new GetElementByID("mySql","Program_Options_ID");
               String serial=tt.get(data.get("ID").toString(), "Serial", "ID");
               String IP=tt.get(data.get("ID").toString(), "IP", "ID");
               sav.put("Machine_Type", Type);
               SaveIntoBase t = new SaveIntoBase("mySql","files");
               f=t.insert(sav);
               Thread.sleep(1000);
              HashMap log = new HashMap();
               log.put("Type", Type);
               log.put("ID", data.get("ID").toString());
               log.put("Date", ServerDate.get());
               log.put("IP", IP);
               log.put("LogType", "Sync_LOG");
               if (f2){
               log.put("Message", "Файл добавлен в архив "+FileName+" MD5 "+data.get("MD5").toString()+" Размер "+data.get("Size").toString()+" Установка №"+serial);
               }
               else {
                   String Mes="Ошибка добавления файла в архив"+FileName+" MD5 "+data.get("MD5").toString()+" Размер "+data.get("Size").toString()+" Установка №"+serial;
                 ErrorSend(Mes);
               }
               Loging ll = new Loging();
               ll.Log(log);
               HashMap Filename = new HashMap();
               Filename.put("Name", ServerName);
               Filename.put("Size", data.get("Size").toString());
               Filename.put("MD5", data.get("MD5").toString());
               Filename.put("Path", Path);
               GetElementByID h = new GetElementByID("mySql","files");
               String File_ID=h.get(data.get("MD5").toString(), "ID", "MD5");
               if (File_ID!=null){
               Filename.put("ID", File_ID);
               if (CopyToDB(Filename,data.get("ID").toString(),ServerName)){
               log.put("Message", "Файл добавлен в БД "+FileName+" MD5 "+data.get("MD5").toString()+" Размер "+data.get("Size").toString()+" Установка №"+serial);
               ll.Log(log);
               log.put("FROM", serial+"@npk2.morion");
               ll.LogMail(log); 
               if (isInDB(Filename)){
                System.gc();
               deleteFileMask(ServerName,Path);
               log.put("Message", "Файл удален с диска "+FileName+" MD5 "+data.get("MD5").toString()+" Размер "+data.get("Size").toString()+" Установка №"+serial);
               }
               ll.Log(log);
                 
               }
               else {
                   f=false;
                    
               }
               }else {
                   f=false;
               }
               
        }
        catch (Exception ex) {
            String Mes="Ошибка записи файла на диск File"+data.get("FileName").toString()+" MD5 "+data.get("MD5").toString()+" Size "+data.get("Size").toString()+" ID программы "+data.get("ID").toString();
               ErrorSend(Mes);
              
                 
        }
          
        return f;
 }
       public  boolean  deleteFileMask(String fileName,String path){
          boolean f1= false;
         String mask=getMask(fileName);
         File f = new File(path);
         String files[] = f.list(new FileMask(mask));
        for (String file : files) {
            File g = new File(path+"\\" + file);
            while (!g.delete()){
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException ex) {
                   
                }
            }
                    
            g.delete();
        }
        File f2= new File(path+"\\" + fileName);
        if (!f2.exists()){
        f1=true;
        }
        return f1;
          
    } 
  public  String getMask(String fileName){
      int k=0;
      String name;
       for (int i=0; i<fileName.length(); i++){
          if (fileName.substring(i, i+1).equals(".")){
              k=i;
              break;
            }
      }
       name=fileName.substring(0, k);
       
       
      return name;
   }
  
  public boolean CopyToDB(HashMap FileName, String ID,String ServerName){
      boolean f= false;
      programs pr = new programs();
      String Type=pr.getMachineType(ID);
      GetElementByID t= new GetElementByID("mySql","machines");
      String MType;
        try {
            MType = t.get(Type,"M_Type", "ID");
            switch (MType) {
                case ("1"):
                   MdbWrite g= new MdbWrite(FileName,ID,ServerName); 
                   f=g.copyDBSaunders(); 
                   break;
                case ("2"):
                   MdtWrite g1= new MdtWrite(FileName,ID,ServerName);
                   f=g1.writeTransat();
                   break;
                case ("3"):
                    WriteDataFiles g3= new DBFWrite(FileName, ID);
                    FileName.put("Type","11");
                    f=g3.Copy();
            }
        } catch (SQLException ex) {
         String Mes="Ошибка записи файла в таблицу Files БД"+FileName.get("Name").toString()+" MD5 "+FileName.get("MD5").toString()+" Size "+FileName.get("Size").toString()+" ID программы "+ID;
               ErrorSend(Mes);
               
        }
      
      
      return f;
  }
  public boolean isInDB(HashMap FileName){
      boolean f=false;
      GetElementByID t1= new GetElementByID("mySql","files");
     
      GetElementByID t = new GetElementByID("mySql","saunders");
        try {
           String ID= t1.get(FileName.get("MD5").toString(), "ID", "MD5");
            t.get(ID,"Size", "File_ID");
            f=true;
        } catch (SQLException ex) {
            
        }
      return f;
  }
  
  public HashMap GetMD5String(String pathToFile)
{
    HashMap dat = new HashMap();
    try
    {
        File f = new File(pathToFile);
        if (f.exists())
        { 
            dat.put("Size", String.valueOf(f.length()));
            MessageDigest digest = MessageDigest.getInstance("MD5");
            InputStream is = new FileInputStream(f);
            byte[] buffer = new byte[819200];
            int read;
            while ((read = is.read(buffer)) > 0)
            {
                digest.update(buffer, 0, read);
            }
            byte[] md5sum = digest.digest();
            BigInteger bigInt = new BigInteger(1, md5sum);
            dat.put("MD5",bigInt.toString(16));
            is.close();
        }
       
    }
    catch (NoSuchAlgorithmException | IOException e)
    {
        
    }
    return dat;
   }
  /**
   * Добавляет запись о записанном файле в таблицу saunders,  а также устанавливает флаг записи в таблицу Files
   * @param filename - Имя файла
   * @param machine -  Установка
   * @param ProgramID  - Номер ИД программы
   */
    public  void dbWrite(HashMap filename,HashMap machine, String ProgramID){
              
        try {
            Admin.DB.Write.SaveIntoBase t = new Admin.DB.Write.SaveIntoBase("mySql","saunders");
            HashMap sav= new HashMap();
            sav.put("FileName", filename.get("Name").toString());
            sav.put("Size", filename.get("Size").toString());
            sav.put("Machine", machine.get("Name").toString());
            sav.put("File_ID", filename.get("ID").toString());
            sav.put("Date", ServerDate.get());
            t.insert(sav);
            
            Admin.DB.Write.SaveIntoBase t1 = new Admin.DB.Write.SaveIntoBase("mySql","files");
            HashMap usl= new HashMap();
            usl.put("ID", filename.get("ID").toString());
            HashMap data= new HashMap();
            data.put("WriteBD", "1");
            t1.UpdatePR(usl, data, "coordinator");
        } catch (SQLException ex) {
         String Mes="Ошибка записи информации о файле в талицу saunders путь "+ filename.get("Path").toString()+" файл "+filename.get("Name").toString()+" установка "+ProgramID+" тип установки "+machine.get("Name").toString()+" File_ID "+filename.get("ID").toString();
           ErrorSend(Mes);
          
            
        }   
       
       
   }
    public boolean isNeedUpdateRunFile(HashMap data){
        boolean f= true;
        String MD5=data.get("MD5").toString();
        String Name=data.get("Name").toString();
        String M_ID=data.get("M_ID").toString();
        
       GetElementByID t= new GetElementByID("mySql","Run_files");
        try {
            HashMap usl = new HashMap();
            usl.put("M_ID", M_ID);
            usl.put("Name", Name);
            
            String temp=t.get(usl, "MD5");
            if (temp!=null){
                f = !temp.equals(MD5);
            }
            else {
                addRun_File(data);
            }
        } catch (SQLException ex) {
            addRun_File(data);
            f=true;
        }
        
        return f;
    }
    private String GetRunFileID(HashMap data){
        GetElementByID t= new GetElementByID("mySql","Run_files");
        HashMap usl = new HashMap();
        String result = "";
            usl.put("M_ID", data.get("M_ID").toString());
            usl.put("Name", data.get("Name").toString());
        try {
            result=t.get(usl, "ID");
        } catch (SQLException ex) {
            String Mes="Ошибка получения ID Run FIle Установка "+data.get("M_ID").toString()+" Имя файла "+data.get("Name").toString();
          ErrorSend(Mes);  
        }
        return result;
    }
    public boolean writeRunFile(HashMap file){
        boolean f= false;
        Servers s= new Servers();
         //String Path = NPK2ServerConstants.SERVER_SYNC_FILES_DIRECTORY[s.getServerID()-1];
         String Path = NPK2ServerConstants.get_SERVER_DIRECTORY().get("SYNC_FILES_DIRECTORY").toString();
         String ID=file.get("ID").toString();
         programs pr = new programs();
        HashMap options = pr.LoadProgramOptions(file.get("ID").toString());
        String folder=options.get("ServerFileDirectory").toString();
        Path=Path+"\\"+folder;
        File folder1 = new File(Path);
        byte [] File=(byte[])file.get("File");
     if (!folder1.exists()){
         folder1.mkdirs();
     }
        try {
                 String ServerName=WriteToDisk(file.get("Name").toString(),Path,File);
                 //String Type=pr.getMachineType(ID);
                  String MType;
                  HashMap mm = pr.getMachine(ID);
                  MType=mm.get("Type").toString();
                  HashMap data = new HashMap();
                  data.put("Name", ServerName);
                  data.put("Path", Path);
                  data.put("File_ID", GetRunFileID(file));
                  data.put("MD5", file.get("MD5").toString());
                  data.put("Size", file.get("Size").toString());
                  WriteRunsFiles wr = null;
                  if (MType.equals("1")){
                       wr = new WriteRunsW2200(data,ID,NPK2ServerConstants.W2200Tables); 
                  }
                  else if (MType.equals("2")){
                      wr = new WriteRunsTTS100(data,ID,NPK2ServerConstants.TTS100Tables);  
                  }
                  if (wr!=null){
                  f=wr.Copy();
                  if (f){
                      DeleteFromDisk(ServerName,Path);
                  }
                  } 
 
        } catch (IOException ex) {
            String Mes="Ошибка записи на диск темп файла "+file.get("Name").toString()+" Путь "+Path;
            ErrorSend(Mes);
        } catch (SQLException ex) {
            String Mes="Ошибка получения типа установки при записи временного файла "+file.get("Name").toString()+" Путь "+Path;
            ErrorSend(Mes);
        }
        return f;
    }
    private  boolean addRun_File(HashMap data){
        boolean f=false;
        SaveIntoBase t= new SaveIntoBase("mySql","Run_files");
        try {
            f=t.insert(data);
        } catch (SQLException ex) {
            String Mes="Ошибка записи информации о файле в талицу RunFiles установка № " +data.get("M_ID").toString();
            ErrorSend(Mes);
         
            
        }
        return f;
    }
      protected  void ErrorSend(String Mes){
          LogError log = new LogError();
           log.ErrorLog(Mes);
           log.ErrorMail(Mes);
     }
}