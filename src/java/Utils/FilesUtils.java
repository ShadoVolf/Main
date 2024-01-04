/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Utils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;
import servlets.SyncFiles.FileMask;

/**
 *
 * @author dima
 */
public class FilesUtils {
    /**
     * Заменяет расширение файла на указанное в строке filtr
     * @param FileName hashMap (Name/Path)
     * @param filtr новое расширение
     * @return true при успешной замене
     */
    public static boolean renameFile(HashMap FileName, String filtr){
        boolean f2=false;
        int count =0;
       File f = new File(FileName.get("Path").toString()+"//"+FileName.get("Name").toString());
       if (f.exists()){
           while (!f2& count<10){
                 String filenamedbf=FileMask.getPointIndex(FileName.get("Name").toString())+filtr;
                  File f1 = new File(FileName.get("Path").toString()+"//"+filenamedbf);
                  f2=f.renameTo(f1);
                      if (!f2){
                            try {
                                Thread.sleep(5000);
                                 } catch (InterruptedException ex) {
                   
                                                                    }   
                             }
                    count++;  
                }
       }
       
       return f2;
       
    } 
    /**
     * Записывет Object в бинарный файл
     * @param Data - Данные
     * @return 
     */
   public static boolean WriteToBinFile(Object Data){
       FileOutputStream f= null;
       boolean result= false;
        try {
            
            File files = new File("E:\\Server_Bin_FIles\\temp.bin");
            f = new FileOutputStream(files);
            ObjectOutputStream s = new ObjectOutputStream(f);
            s.writeObject(Data);
            s.close();
            result=true;
        } catch (FileNotFoundException ex) {
            Logger.getLogger(FilesUtils.class.getName()).log(Level.SEVERE, null, ex);
        } catch (IOException ex) {
            Logger.getLogger(FilesUtils.class.getName()).log(Level.SEVERE, null, ex);
        } finally {
            try {
                f.close();
            } catch (IOException ex) {
                Logger.getLogger(FilesUtils.class.getName()).log(Level.SEVERE, null, ex);
            }
        }
        return result;
   } 
   
 /**
  * Сжимает обьект (Архивирует)
  * @param Data Данные
  * @return byte[]
  */ 
   public static byte[] ToZip(Object Data){
       GZIPOutputStream gzip= null;
       byte[] result = null;
        try {
           try (ByteArrayOutputStream byteOut = new ByteArrayOutputStream(); ObjectOutputStream out = new ObjectOutputStream(byteOut)) {
               out.writeObject(Data);
               ByteArrayOutputStream obj=new ByteArrayOutputStream();
               gzip = new GZIPOutputStream(obj);
               gzip.write(byteOut.toByteArray());
               gzip.close();
               result=obj.toByteArray();
           }           
        } catch (IOException ex) {
            Logger.getLogger(FilesUtils.class.getName()).log(Level.SEVERE, null, ex);
        } finally {
            try {
                gzip.close();
            } catch (IOException ex) {
                Logger.getLogger(FilesUtils.class.getName()).log(Level.SEVERE, null, ex);
            }
        }
        return result;
   }
   
    
}
