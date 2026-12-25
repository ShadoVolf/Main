/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.SyncFiles;


import Admin.DB.Connect.Connect;
import Admin.DB.Read.GetElementByID;
import Admin.DB.Read.GetElementsArray;
import Admin.DB.Write.SaveIntoBase;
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
import servlets.Options.NPK2ServerConstants;
import servlets.programs.programs;
import servlets.service.LogError;
import servlets.service.MailBoxes;
import servlets.service.Loging;
import Utils.ServerDate;
import Utils.SplitString;
import Utils.Utility;
import static java.lang.System.err;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import servlets.service.Servers;

/**
 *
 * @author dima
 */
public class Files {
    public Files(){
        String tes ="";
    }
    public Vector testFiles(Vector data){
        Vector result = new Vector();
        GetElementsArray t = new GetElementsArray("mySql","files");
        int key=0;
        System.err.println("test");
        System.err.println(data);
        if (data != null && !data.isEmpty()) {
            
        for (Iterator it = data.iterator(); it.hasNext();) {
        
            HashMap datahash=(HashMap)it.next();
            if (datahash.containsKey("Ready") && datahash.get("Ready") != null) {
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
                                usl1.put("Name", data1.get("File").toString());
                                usl1.put("Machine_ID", M_ID);
                                ss.update(usl1, sav);
                                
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
    /**
     * Тип набора файлов установки для машины: machines.Setup_M_Type ?? M_Type.
     * Раздельные Setup-файлы Saunders старого/нового формата (см.
     * programs.getMachine): колонка machines.Setup_M_Type выделяет установке
     * отдельный набор файлов установки, НЕ меняя machines.M_Type — код M_Type
     * уходит в данные измерений (MeasureSQL пишет его в psi_data), DashBoard_New
     * выбирает по нему конфигурации протоколов. NULL/пусто/старый getMachine
     * без ключа Setup_Type → файлы установки ведутся по M_Type как раньше.
     */
    private String setupType(HashMap machine){
        Object st = machine.get("Setup_Type");
        if (st != null && st.toString().trim().length() > 0 && !st.toString().trim().equals("null")){
            return st.toString().trim();
        }
        return machine.get("Type").toString();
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
             //Пустая machine (сбой getMachine: нет строки установки, БД
             //недоступна) раньше падала NullPointerException в setupType —
             //сервлет возвращал ошибку 500, и клиент каждый цикл получал
             //«нет данных о файлах» вместо сравнения
             if (machine.get("Type")==null){
                 ErrorSend("Ошибка сравнения установочных файлов: не определена установка ID "+tty.get("ID").toString()+" — сравнение пропущено");
                 return result;
             }
             String Type=setupType(machine);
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
                        //NULL FileName/Path/MD5 в строке основного набора
                        //раньше падали NPE и роняли весь сервлет
                        if (temp1.get("MD5")!=null && temp1.get("FileName")!=null && temp1.get("Path")!=null){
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
                            //NULL в строке staging (например, MD5) раньше
                            //падал NPE и ронял весь сервлет сравнения
                            if (tempnew1.get("FileName")!=null && tempnew1.get("Path")!=null && tempnew1.get("MD5")!=null
                                    && tempnew1.get("FileName").toString().equals(datahash.get("File").toString()) & tempnew1.get("Path").toString().equals(datahash.get("Path").toString()) &tempnew1.get("MD5").toString().equals(datahash.get("MD5").toString())){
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
         //Раньше при сбое getMachine machine оставалась null и
         //setupType(machine) падал NullPointerException — сервлет
         //возвращал ошибку 500, и файлы установки НЕ ПРИНИМАЛИСЬ ВООБЩЕ
         //(в том числе для набора Setup_M_Type=27, где getMachine читает
         //и новую колонку machines)
         if (machine == null || machine.get("Type")==null){
             ErrorSend("Ошибка записи установочных файлов: не определена установка ID "+temp.get("ID").toString()+" — файлы не приняты");
             return false;
         }
         Type=setupType(machine);
      
        for (Iterator it = Data.iterator(); it.hasNext();) {
            HashMap Data1 = (HashMap)it.next();
            if ((Boolean)Data1.get("New")||(Boolean)Data1.get("Update")){
            //Прежние НЕ обработанные строки ЭТОГО файла (Command=2) в
            //staging стираются: при изменении файла на установке в
            //Setup_Machine_Files_New накапливалось по несколько версий
            //одного файла с Command=2 — администратору было неясно, какую
            //строку обрабатывать командой. Строки с уже выставленной
            //командой (3/4) не трогаются — не отменять решение
            //администратора
            HashMap del = new HashMap();
            del.put("Command", "2");
            del.put("M_Type", Type);
            del.put("FileName", Data1.get("File").toString());
            del.put("Path", Data1.get("Path").toString());
            SaveIntoBase dd = new SaveIntoBase("mySql","Setup_Machine_Files_New");
            try {
                dd.delete(del);
            } catch (SQLException exDel) {
                //не критично: без чистки строка просто задублируется
                ErrorSend("Ошибка очистки прежних строк staging при приёме файла "+Data1.get("File").toString()+": "+exDel);
            }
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
  /**
     * Перенос установочных файлов из Setup_Machine_Files_New (выгружено
     * установкой, Command=2) в основной набор Setup_Machine_Files по команде
     * администратора: Command=4 — ДОБАВИТЬ файл в основной набор,
     * Command=3 — ЗАМЕНИТЬ файл в основном наборе.
     *
     * ДО ИСПРАВЛЕНИЯ (набор Setup_M_Type=27, W2200(72739)): Command=4
     * обрабатывался ТОЛЬКО при Status=1, Command=3 — ТОЛЬКО при Status=2;
     * любое другое сочетание (например, команда на строке Status=2) молча
     * не переносилось. При этом удаление staging-строк шло ПОЛНОСТЬЮ по
     * Command (DELETE ... WHERE Command=...) и стирало и НЕ перенесённые
     * строки — «команда установлена, а файлы в основную таблицу не
     * уходят». Для Command=3 при отсутствии файла в основном наборе
     * (НОВЫЙ набор 27 — там ещё нет ни одной строки) UPDATE по
     * FileName+M_Type ни с чем не совпадал, и строки удалялись из staging,
     * так и не попав в основную таблицу. Ошибка SQL глоталась молча
     * (f=false без диагностики — MySQL strict отвергает INSERT без
     * объяснений). ТЕПЕРЬ: обработка идёт по Command (намерение
     * администратора), Status в staging в отборе не участвует; если
     * заменяемого файла в основном наборе нет — он вставляется как новый;
     * при любой ошибке перенос прекращается, строки ОСТАЮТСЯ в staging,
     * причина уходит в журнал ошибок и почту (ErrorSend).
     */
    public boolean Sync_Setup_Files(){
      boolean f = true;
      Vector Fields = new Vector();
            Fields.addElement("ID");
            Fields.addElement("MD5");
            Fields.addElement("M_Type");
            Fields.addElement("FileName");
            Fields.addElement("Path");
      Vector s_fields= new Vector();
      s_fields.addElement("M_Type");
      s_fields.addElement("File");
      s_fields.addElement("FileName");
      s_fields.addElement("Path");
      s_fields.addElement("MD5");
      s_fields.addElement("Size");
      s_fields.addElement("FileType");
      s_fields.addElement("Date");
      GetElementsArray d = new GetElementsArray("mySql","Setup_Machine_Files_New");
      SaveIntoBase tt1= new SaveIntoBase("mySql","Setup_Machine_Files");
              HashMap data_Up= new HashMap();
              data_Up.put("Status", "3");
      SaveIntoBase tt= new SaveIntoBase("mySql","Setup_Machine_Files_New");
        try {
            Connection base=Connect.getConnection("mySql");
            try {
            //Command=4 — добавить файлы в основной набор. Раньше отбор
            //требовал ещё и Status='1' (команда на строке Status=2 молча
            //игнорировалась). INSERT ... SELECT и последующий UPDATE
            //Status='3' выполняются для ВСЕХ строк с Command=4
            HashMap usl4 = new HashMap();
            usl4.put("Command", "4");
            usl4.put("Sort", "0");
            Vector datar =d.GetElementsHashMap(usl4, Fields, 0, 0);
            if (datar.size()>0){
            HashMap insUsl= new HashMap();
            insUsl.put("Command", "4");
            tt.insert(s_fields, s_fields,"Setup_Machine_Files_New" , "Setup_Machine_Files", insUsl);
            for (Iterator it = datar.iterator(); it.hasNext();) {
                HashMap datar1 = (HashMap)it.next();
                markSetupFileActive(tt1, datar1, data_Up, base);
            }
            tt.delete("Command", "4");
            }
            //Command=3 — заменить файлы в основном наборе. Раньше отбор
            //требовал Status='2' (команда на строке Status=1 молча
            //игнорировалась), а отсутствие файла в основном наборе
            //(новый набор) оставалось незамеченным
            HashMap usl1= new HashMap();
            usl1.put("Command", "3");
            usl1.put("Sort", "0");
            Vector data=d.GetElementsHashMap(usl1, Fields, 0, 0);
            if (data.size()>0){
            //true, пока все строки обработаны; при пропуске строки удаление
            //по Command не выполняется — иначе пропущенная строка терялась
            //бы молча (именно так терялись файлы набора 27 до исправления)
            boolean allProcessed=true;
            for (Iterator it = data.iterator(); it.hasNext();) {
              HashMap data1 = (HashMap)it.next();
              if (data1.get("FileName")==null || data1.get("M_Type")==null || data1.get("ID")==null){
                  //строка без ключей не сопоставляется с основным набором:
                  //остаётся в staging и диагностируется, а не теряется молча
                  ErrorSend("Синхронизация установочных файлов: строка Setup_Machine_Files_New ID "+data1.get("ID")+" без FileName/M_Type — команда не выполнена, строка оставлена (установите FileName/M_Type или удалите строку вручную)");
                  allProcessed=false;
                  continue;
              }
              if (setupFileExistsInMain(data1)){
              updateSetupFileFromNew(data1);
              }
              else {
                  //Файла в основном наборе НЕТ (новый набор — например,
                  //Setup_M_Type=27, файлов под этим кодом ещё не было):
                  //вставляем как новый. Раньше UPDATE по FileName+M_Type
                  //ни с чем не совпадал, но строка из staging всё равно
                  //удалялась — файл терялся, не попав в основную таблицу
                  copySetupFileFromNew(data1);
              }
              markSetupFileActive(tt1, data1, data_Up, base);
          }
          if (allProcessed){
              tt.delete("Command", "3");
          }
          else {
              f=false;
          }
            }
            } finally {
                //закрытие при любом исходе (раньше при SQLException
                //соединение оставалось открытым)
                try { base.close(); } catch (SQLException ignoreClose) {}
            }
        } catch (SQLException ex) {
           //Раньше ошибка глоталась молча (f=false): «команда стоит, а
           //файлы не уходят в основную таблицу» без единого сообщения.
           //Перенос и удаление строк идут в одном цикле — при сбое до
           //delete строки с командой ОСТАЮТСЯ в staging и будут
           //перенесены следующей попыткой (перенос идемпотентен:
           //повторный UPDATE безвреден, повторная вставка невозможна —
           //файл уже в основном наборе)
           ErrorSend("Ошибка переноса установочных файлов в основную таблицу Setup_Machine_Files (строки с Command 3/4 оставлены в Setup_Machine_Files_New): "+ex);
           f=false;
        }
      return f;
  }
  /** Есть ли файл FileName+M_Type в основном наборе Setup_Machine_Files.
   * Package-visible: используется также SetupFilesAdmin (страница ручной отправки). */
  boolean setupFileExistsInMain(HashMap row) throws SQLException {
      GetElementsArray t = new GetElementsArray("mySql","Setup_Machine_Files");
      HashMap usl = new HashMap();
      usl.put("FileName", row.get("FileName").toString());
      usl.put("M_Type", row.get("M_Type").toString());
      usl.put("Sort", "0");
      Vector temp = t.GetElementsHashMap(usl, null, 0, 0);
      return temp.size()>0;
  }
  /** Заменяет файл в основном наборе данными строки staging:
   * UPDATE Setup_Machine_Files_New, Setup_Machine_Files SET основной.поля = staging.поля
   * WHERE FileName+M_Type основного набора и ID строки staging.
   * Package-visible: используется также SetupFilesAdmin (страница ручной отправки). */
  void updateSetupFileFromNew(HashMap row) throws SQLException {
      HashMap FF= new HashMap();
      FF.put("M_Type", "M_Type");
      FF.put("File", "File");
      FF.put("Path", "Path");
      FF.put("MD5", "MD5");
      FF.put("Size", "Size");
      FF.put("Date", "Date");
      HashMap usl2= new HashMap();
      usl2.put("`Setup_Machine_Files`.`FileName`", row.get("FileName").toString());
      usl2.put("`Setup_Machine_Files`.`M_Type`", row.get("M_Type").toString());
      usl2.put("`Setup_Machine_Files_New`.`ID`", row.get("ID").toString());
      SaveIntoBase tt= new SaveIntoBase("mySql","Setup_Machine_Files_New");
      tt.update(FF,"Setup_Machine_Files_New" , "Setup_Machine_Files", usl2);
  }
  /** Копирует строку staging Setup_Machine_Files_New (с BLOB файла) в основной набор.
   * Package-visible: используется также SetupFilesAdmin (страница ручной отправки). */
  void copySetupFileFromNew(HashMap row) throws SQLException {
      GetElementByID t = new GetElementByID("mySql","Setup_Machine_Files_New");
      HashMap fields = new HashMap();
      fields.put("File", "Blob");
      fields.put("FileName", "String");
      fields.put("Path", "String");
      fields.put("MD5", "String");
      fields.put("Size", "String");
      fields.put("FileType", "String");
      fields.put("Date", "String");
      fields.put("M_Type", "String");
      HashMap usl = new HashMap();
      usl.put("ID", row.get("ID").toString());
      Vector temp = t.getData(usl, fields);
      if (temp.size()==0){
          throw new SQLException("Строка Setup_Machine_Files_New ID "+row.get("ID").toString()+" не читается");
      }
      HashMap src = (HashMap)temp.get(0);
      byte[] file = (byte[])src.get("File");
      if (file==null){
          throw new SQLException("Строка Setup_Machine_Files_New ID "+row.get("ID").toString()+" ("+src.get("FileName")+") без данных файла");
      }
      HashMap sav = new HashMap();
      sav.put("M_Type", src.get("M_Type"));
      sav.put("FileName", src.get("FileName"));
      sav.put("Path", src.get("Path"));
      sav.put("MD5", src.get("MD5"));
      sav.put("Size", src.get("Size"));
      sav.put("FileType", src.get("FileType"));
      sav.put("Date", src.get("Date"));
      sav.put("Status", "3");
      SaveIntoBase ss = new SaveIntoBase("mySql","Setup_Machine_Files");
      ByteArrayInputStream in = new ByteArrayInputStream(file);
      if (!ss.insert(sav, in, "File")){
          throw new SQLException("Не вставлена строка Setup_Machine_Files (файл "+src.get("FileName")+" набор "+src.get("M_Type")+")");
      }
  }
  /** Status='3' (активный файл) в основном наборе по FileName+M_Type. */
  private void markSetupFileActive(SaveIntoBase tt1, HashMap row, HashMap data_Up, Connection base) throws SQLException {
      if (row.get("FileName")==null || row.get("M_Type")==null){
          return;
      }
      HashMap usl3= new HashMap();
      usl3.put("FileName", row.get("FileName").toString());
      usl3.put("M_Type", row.get("M_Type").toString());
      tt1.update(usl3, data_Up, base);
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
 /**
  * записывает файлы в БД
  * @param data - Данные
  * @return 
  */
 public HashMap WriteToDBSyncFiles(HashMap data){
     boolean f=false;
     HashMap result = new HashMap();
     String FileName=data.get("FileName").toString();
     String ReportFileName=null;
     byte [] File=(byte[])data.get("File");
     byte [] Report_File=null;
     if (data.containsKey("ReportFile")){
         Report_File = (byte[])data.get("ReportFile");
         String mask=getMask(FileName);
         ReportFileName = mask+".RPT";
     }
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
              String ReportServerName=null; 
              if (data.containsKey("ReportFile")){ //Если есть в отправке файл RPT записываем его на диск
                  ReportServerName = WriteToDisk(ReportFileName,Path,Report_File); 
              }
               HashMap sav = new HashMap();
              
               String Type=pr.getMachineType(data.get("ID").toString());
               //Добавление файла в архив сервера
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
               //Запись в БД
               HashMap res_write = CopyToDB(Filename,data.get("ID").toString(),ServerName);
               result.putAll(res_write);
               if (res_write.get("Status").toString().equals("True")){
               log.put("Message", "Файл добавлен в БД "+FileName+" MD5 "+data.get("MD5").toString()+" Размер "+data.get("Size").toString()+" Установка №"+serial);
               ll.Log(log);
               //Отправитель - установка (приложение): FROM serial@домен почтового
               //сервера, письмо идёт в ящики app_* (см. Loging.LogMail).
               //Почта, репликация и удаление файла с диска выполняются в фоновом
               //потоке WriteFile-tail: раньше они шли в потоке запроса ДО
               //формирования ответа, и при их задержке (SMTP ~30 с, недоступные
               //серверы из ServerList, занятый файл) клиент не дожидался ответа
               //за свой read timeout 180 с - возникала ложная "Ошибка записи
               //на сервер" при фактически успешной записи в диск и БД
               final HashMap logF=log;
               final Loging llF=ll;
               final HashMap filenameF=Filename;
               final String serverNameF=ServerName;
               final String pathF=Path;
               final String msgDeleted="Файл удален с диска "+FileName+" MD5 "+data.get("MD5").toString()+" Размер "+data.get("Size").toString()+" Установка №"+serial;
               log.put("FROM", serial+"@"+MailBoxes.domain());
               new Thread(new Runnable() {
                   public void run() {
                       try {
                           llF.LogMail(logF);
                           if (isInDB(filenameF)){
                               deleteFileMask(serverNameF,pathF);
                               logF.put("Message", msgDeleted);
                           }
                           llF.Log(logF);
                       } catch (Exception ex) {
                           ErrorSend("Фоновая обработка после записи файла "+filenameF.get("Name").toString()+": "+ex.toString());
                       }
                   }
               },"WriteFile-tail").start();
               }
               else {
                   f=false;
                    
               }
               }else {
                   //Раньше ответ оставался пустым - без ключа Status: клиент
                   //трактовал успешную запись как сбой, а на сервере не
                   //оставалось следов для диагностики
                   ErrorSend("Не найден File_ID по MD5 "+data.get("MD5").toString()+" файл "+FileName+" ID программы "+data.get("ID").toString()+" Установка №"+serial);
                   result.put("Status", "False");
               }
               
        }
        catch (Exception ex) {
            String Mes="Ошибка записи файла на диск File"+data.get("FileName").toString()+" MD5 "+data.get("MD5").toString()+" Size "+data.get("Size").toString()+" ID программы "+data.get("ID").toString();
               ErrorSend(Mes);
           //Всегда "False": раньше при успешной вставке в files (f=true) catch
           //возвращал "True" - "тихий успех" при возможно незавершённом переносе
           //данных в таблицы замеров; клиент после него удалял исходный файл
           result.put("Status", "False");
           result.put("Stage", "WriteFile");
                 
        }
          
        return result;
 }
       public  boolean  deleteFileMask(String fileName,String path){
          boolean f1= false;
         String mask=getMask(fileName);
         File f = new File(path);
         String files[] = f.list(new FileMask(mask));
        if (files!=null){
        for (String file : files) {
            File g = new File(path+"\\" + file);
            //Ограниченное число попыток: раньше бесконечный цикл удаления
            //на занятом файле зависал в потоке обработки навсегда
            int attempts=0;
            while (!g.delete() && attempts<3){
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                }
                attempts++;
            }
            g.delete();
            if (g.exists()){
                System.err.println("[Files.deleteFileMask] файл занят, не удалён (будет удалён при следующей синхронизации): "+path+"\\"+file);
            }
        }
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
  
  public HashMap CopyToDB(HashMap FileName, String ID,String ServerName){
      HashMap result= new HashMap();
      boolean f =false;
      programs pr = new programs();
      String Type=pr.getMachineType(ID);
      GetElementByID t= new GetElementByID("mySql","machines");
      String MType;
      WriteDataFiles g3;
        try {
            MType = t.get(Type,"Type", "ID");
            switch (MType) {
                case ("Saunders"):
                   MdbWrite g= new MdbWrite(FileName,ID,ServerName); 
                   f=g.copyDBSaunders();
                   result.put("Status", "True");
                   break;
                case ("Transat"):
                   MdtWrite g1= new MdtWrite(FileName,ID,ServerName);
                   f=g1.writeTransat();
                   result.put("Status", "True");
                   break;
                case ("KH7700"):
                    g3= new DBFWrite(FileName, ID);
                    FileName.put("Type","11");
                    f=g3.Copy();
                    break;
                case ("ALPHA-N3"):
                    g3= new CSVWrite(FileName, ID);
                    f= g3.Copy();
                    result.putAll(g3.getFileInf()); 
                  break;
                case ("W5250"):
                    g3= new MDB_NA_Write(FileName, ID);
                    f= g3.Copy();
                    result.putAll(g3.getFileInf()); 
                    break;
                  case ("KH2200"):
                    g3= new KH2200_Data_Write(FileName, ID);
                    f= g3.Copy();
                    result.putAll(g3.getFileInf()); 
                    break;   
                default:
                    f = false;
                    ErrorSend("Нераспознан тип измерительной установки " +FileName.get("Name").toString()+" ID программы "+ID);
                   break; 
            }
           
        } catch (SQLException ex) {
         String Mes="Ошибка записи файла в таблицу Files БД"+FileName.get("Name").toString()+" MD5 "+FileName.get("MD5").toString()+" Size "+FileName.get("Size").toString()+" ID программы "+ID;
               ErrorSend(Mes);
               
        }
      if (f){
          result.put("Status", "True");
      }
      else {
        result.put("Status", "False");  
      }
      
      return result;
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
 * Получает список полей таблицы файла данных и их индексы
 * @param TableName Название таблицы фалов данных
     * @param machine_Type_ID - Идентификатор типа установки
 * @return Упорядоченный HashMap
 */
    public HashMap getTableHeaders(String TableName, String machine_Type_ID){
       HashMap result= new HashMap();
        try {
            
            GetElementsArray t = new GetElementsArray("mySql","MS_Table_Headers");
            HashMap usl = new HashMap();
            usl.put("TableName", TableName);
            usl.put("Machine_Type",machine_Type_ID);
            usl.put("Sort", "ID");
            ArrayList tem=t.GetArray(usl, null, 0, 0);
            result=Utils.Utility.ArrayList_To_HashMap(tem, "ID");
            
        } catch (SQLException ex) {
            ErrorSend("Ошибка получения полей файла данных для установки типа "+machine_Type_ID+" Таблица "+TableName);
            Logger.getLogger(WriteDataFiles.class.getName()).log(Level.SEVERE, null, ex);
            
        }
       return result; 
    }
  /**
   * Вовращает записанный файл в формате XLS
   * @param FileInf - информацию по файлу
   * @param ID - Идентификатор программы
   * @return HashMap FileInf + Data -XLS file
   */
  public HashMap getFileData(HashMap FileInf, String ID){
     HashMap result = new HashMap();
     programs pr = new programs();
        try {
            HashMap machine =  pr.getMachine(ID); //Получаем информацию по установке которая запращивает файл
            ArrayList TableList = getWritedTables(machine.get("Type_Name").toString()); //Получаем список записанных таблиц
            result.put("Tables", TableList);//Добавляем список таблиц
            for (Object key: TableList){
                String tableName =key.toString();
                GetElementsArray my_read =  new GetElementsArray("mySql",tableName);// Получаем данные
                HashMap usl = new HashMap();
                usl.put("File_ID", FileInf.get("ID").toString());
                ArrayList FileData = my_read.GetArray(usl, null, 0, 0);
                //Формируем исходящие данные
                ArrayList out = new ArrayList();
                //String[] Key_remove = null;
                HashMap keys_hash = getTableHeaders("Default",machine.get("Type").toString());
                ArrayList keys_remove = new ArrayList<>();
                for (Object key_: keys_hash.keySet()){ //Преобразуем набор полей таблицы в список
                    HashMap temp = (HashMap)keys_hash.get(key_);
                    keys_remove.add(temp.get("Out_Fields").toString());
                }
          
                
                if (tableName.equals("final_plating")){
                    HashMap temp = (HashMap)FileData.get(0);
                     result.put("MSK", temp.get("MSK").toString());
                     result.put("MeasureType", temp.get("Measure_Type").toString()); 
                     result.put("MeasureTypeName", getMeasureTypeName(temp.get("Measure_Type").toString()));
                     //Key_remove = new String[]{"ID","PH","Fs","L1","File_ID","Machine_Type","Machine","MSK","FileName","FileSize","MD5","Mesure_Type","Measure_ID"};
                } 
                else if(tableName.equals("transat")){
                    //Key_remove = new String[]{"ID","TYPE","TIME","TEMP","PHI","NUMFITED","NUMMEAS","CLSTATUS","ACL_PF","SERNAME","SERNUM","C0M_PF","C1M_PF","CPM_PF","CP2M_PF","CSM_PF","TABLEIDX","LASTMEAS","MEASTIME","FileName","Size","Machine","File_ID","MD5","M_Type"};
                }
                else if (tableName.equals("kh7700")){
                  // Key_remove = new String[]{"ID","FileName","FileSize","File_ID","Machine","File_MD5","M_Type","SSCAN_FS1","SSCAN_FS2","SSCAN_FS3","SSCAN_FS4","SSCAN_FS5","SSCAN_RS1","SSCAN_RS2","SSCAN_RS3","SSCAN_RS4","SSCAN_RS5"}; 
                }
                else if (tableName.equals("crystal data")){
                   //Key_remove = new String[]{"RecordID","Name","Size","File_ID","Machine","MD5","M_Type"}; 
                }
                else if (tableName.equals("setup data")){
                   //Key_remove = new String[]{"RecordID","Name","Size","File_ID","Machine","MD5","M_Type"}; 
                }
                else if (tableName.equals("configuration data")){
                   //Key_remove = new String[]{"RecordID","Name","Size","File_ID","Machine","MD5","M_Type"}; 
                }
                else if (tableName.equals("post process data")){
                  // Key_remove = new String[]{"RecordID","Name","Size","File_ID","Machine","MD5","M_Type"}; 
                }
                    for (Object tableRow:FileData) //Формируем данные
                    {
                       HashMap row = (HashMap)tableRow;    
                       LinkedHashMap row_ = Utility.removeHashKeysWhiteList(row, keys_remove);
                       out.add(row_);
                    }
                    result.put(tableName, out); // Добавляем данные по имени таблицы
                     
            }
            
        } catch (SQLException ex) {
            Logger.getLogger(Files.class.getName()).log(Level.SEVERE, null, ex);
        }

     
     return result;
  }
 /**
  * получает имя типа замера
  * @param MeasureType
  * @return 
  */
   private String getMeasureTypeName(String MeasureType){
        String result =null;
        //Определяем тип замера
           GetElementsArray my_read = new GetElementsArray("mySql","final_plating_measure_type");
           HashMap usl = new HashMap();
           usl.put("ID", MeasureType); 
           ArrayList measure_list;
           try {
               measure_list = my_read.GetArray(usl, null, 0, 0);
               HashMap temp = (HashMap)measure_list.get(0);
               result =  temp.get("Name").toString();
           } catch (SQLException ex) {
               
           } 
        return result;
    }
  /**
   * Получает список таблиц с записанныеми данными с указанной установки
   * @param Type_Name
   * @return 
   */
  private ArrayList getWritedTables(String Type_Name){
      ArrayList result = new ArrayList();
      GetElementsArray t = new GetElementsArray("mySql","machine_write_tables");
      HashMap usl = new HashMap();
      usl.put("Type", Type_Name);
      ArrayList temp_res;
        try {
            temp_res = t.GetArray(usl, null, 0, 0);
            if (temp_res.size()>0)
            {
                HashMap temp =(HashMap)temp_res.get(0);
                result = SplitString.StrToArray(temp.get("Tables").toString(), ",");
                
            }
        } catch (SQLException ex) {
            Logger.getLogger(Files.class.getName()).log(Level.SEVERE, null, ex);
        }
      
      return result;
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