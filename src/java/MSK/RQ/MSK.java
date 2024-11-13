/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package MSK.RQ;

import Admin.DB.Read.GetElementByID;
import Admin.DB.Read.GetElementsArray;
import Admin.DB.Write.SaveIntoBase;
import Admin.Servers.ServerDate;
import static RQ.SPEKTR.Bloks.getWritesBloks_Count;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import servlets.marker.getTextOptions;


/**
 *Получает строку МСК с указанными полями
 * @author dima
 */
public class MSK {
    public static HashMap getMsk(String msk,boolean Code){
     HashMap<String,String> data= new HashMap<>();
     GetElementByID t = new GetElementByID("MSSql","МСК");
     String FF;
     if (Code){
         FF="мск";
     }
     else {
         FF="мскРеал";
     }    
        try {
            data=t.getRowHash(msk, FF, null);
        } catch (SQLException ex) {
            Logger.getLogger(getTextOptions.class.getName()).log(Level.SEVERE, null, ex);
        }  
     return data;
 }
  /**
   * Получает код мск по названию
   * @param Msk
   * @return 
   */  
  public static int getMskCode(String Msk){
      int result = 0;
      HashMap<String,String> data= new HashMap<>();
     GetElementByID t = new GetElementByID("MSSql","МСК");
     String[] f ={"мск", "мскРеал"};
     ArrayList fields = new ArrayList(Arrays.asList(f));
        try {
            data=t.getRowHash(Msk, "мскРеал", fields);
        } catch (SQLException ex) {
            Logger.getLogger(getTextOptions.class.getName()).log(Level.SEVERE, null, ex);
        }  
      if (!data.isEmpty()){
          result = Integer.parseInt(data.get("мск"));
      }
      
      return result;
  } 
  
  /**
   * Возвращает код номинала для заданной мск
   * @param Msk
   * @return 
   */
 public static String getCode(String Msk){
     String result="";
     GetElementsArray t = new GetElementsArray("mySql","msk_rk");
     ArrayList Fields = new ArrayList();
     Fields.add("note");
     HashMap usl = new HashMap();
     usl.put("мскРеал", Msk);
     ArrayList temp= new ArrayList();
        try {
            temp = t.GetArray(usl, Fields, 0, 0);
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
     if (temp.size() > 0){
         HashMap temp_H = (HashMap)temp.get(0);
         if (temp_H.get("note")!=null){
            result = temp_H.get("note").toString();
            result = result.replace(".", ",");
            if (!result.contains("(")){
                result = "("+result+")";
            }
         }else {
             result = "(*,*)";
         }
     }
     
     return result;
 } 
    /**
     * Получает остаток резонаторов в накопителе МСК
     * @param msk - код мск
     * @return 
     */
 public static int getMskCount_100(String msk){
     int result =0;
     GetElementsArray t = new GetElementsArray("MSSql","Операции");
     HashMap usl = new HashMap();
     usl.put("код операции", "100");
     usl.put("мск", msk);
     String[] F_list = {"поступило", "брак"};
     ArrayList Fields = new ArrayList(Arrays.asList(F_list));
        try {
            ArrayList temp_res = t.GetArray(usl, Fields, 0, 1);
            if (temp_res.size()>0){
                HashMap temp = (HashMap)temp_res.get(0);
                int good = Integer.parseInt(temp.get("поступило").toString());
                int bad = Integer.parseInt(temp.get("брак").toString());
                result =good - bad;
            }
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
     
     return result;
 }
 
 /**
  * Модифицирует значение остатка и статус шт таблицы МСК RQ. 
  * @param MSK - Название МСК
  * @return true если модификация успешна
  */
 public static boolean edit_MSK_RQ_Count(String MSK){
     boolean result = false;
     int MskCode = getMskCode(MSK); //Получаем код МСК
     int All = getMskCount_100(String.valueOf(MskCode)); // Получаем количество поступивших изделий
     int add = getWritesBloks_Count(String.valueOf(MskCode));//Получаем количество списанных блоков
     int out =All - add;
     SaveIntoBase rq = new SaveIntoBase("MSSql","МСК"); //Выбираем таблицу БД
     HashMap usl = new HashMap();
     usl.put("мскРеал", MSK);
     HashMap Data = new HashMap();
     Data.put("остаток", String.valueOf(out));
     Data.put("статус шт", String.valueOf(out));
        try {
            result = rq.updateRQ(usl, Data);//Сохраняем результаты
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
    return result; 
 }
 /**
  * Получает номер последеней операции по мск
  * @param MskCode -  код мск
  * @return код операции / сток
  */
 private static HashMap getMSK_Last_Operation(String MskCode){
     HashMap result = new HashMap();
      GetElementsArray rq_read = new GetElementsArray("MSSql","Операции");//Открываем таблицу операции
      HashMap usl_rq = new HashMap();
      usl_rq.put("мск", MskCode);
      usl_rq.put("Sort", "Счетчик");
        try {
            ArrayList temp =  rq_read.GetArray(usl_rq, null, 0, 0); //Получаем дланные на все операции данной мск сортированные по времени
            if (temp.size() >0){
                HashMap op = (HashMap) temp.get(temp.size()-1);
                result.put("код операции", op.get("код операции").toString());
                result.put("сток", op.get("сток").toString());
            }
            
            
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
     return result;
 }
 
 /**
  * Отменяет закрытие мск для списка
  * @param mskList
  * @return Название мск - true/false true - если была проведена отмена закрытия
  */
 public static HashMap cancel_close_MSK_RQ(HashMap mskList){
     HashMap result = new HashMap();
     Iterator it1 = mskList.entrySet().iterator();
        while(it1.hasNext()){ //цикл по всем мск в списке
            Map.Entry msk_en= (Map.Entry)it1.next();
            HashMap msk=(HashMap)msk_en.getValue();
            boolean temp = cancel_close_MSK_RQ(msk.get("MSK").toString());
            result.put(msk.get("MSK").toString(), temp);
           }
     return result;   
 }
 /**
  * Отменяет закрытие мск
  * @param Msk -Название мск
  * @return 
  */
 public static boolean cancel_close_MSK_RQ(String Msk){
     boolean result = false;
     int MskCode = getMskCode(Msk); //Получаем код МСК
     //ПРоверяем наличие строк в таблице операции с кодом 99 и 104
     SaveIntoBase rq = new SaveIntoBase("MSSql","Операции");
     HashMap usl = new HashMap();
     usl.put("мск", String.valueOf(MskCode));
     usl.put("код операции", String.valueOf(99));
     usl.put("источник", String.valueOf(100));
        try {
            rq.deleteRQ(usl); //Удаляем строку с кодом операции 99
            usl.put("код операции", String.valueOf(104));
            usl.put("источник", String.valueOf(99));
            rq.deleteRQ(usl); // удаляем строку с кодом операции 104
            GetElementsArray rq_read = new GetElementsArray("MSSql","МСК"); //Проверяем текущее состояние МСК
            HashMap usl_rq = new HashMap();
            usl_rq.put("мскРеал", Msk);
            ArrayList tem_rq = rq_read.GetArray(usl_rq, null, 0, 0);
            boolean MskClose=false;
            if (tem_rq.size() > 0){ //Проверяем закрыта ли мск
                HashMap temp = (HashMap)tem_rq.get(0);
                if (temp.get("закрыта").toString().equals("1")){
                    MskClose = true;
                }
                
            }
            if (MskClose){// Если мск закрыта отменяем это
                SaveIntoBase rq_msk = new SaveIntoBase("MSSql","МСК"); //Выбираем таблицу БД
                HashMap data = new HashMap();
                data.put("закрыта", String.valueOf(0));
                HashMap op = getMSK_Last_Operation(String.valueOf(MskCode));
                data.put("статус", op.get("сток").toString());
                data.put("статусСлед", op.get("код операции").toString());
                data.put("дата сдачи", "");
                data.put("сдано шт", String.valueOf(0));
                rq_msk.updateRQ(usl_rq, data);
                edit_MSK_RQ_Count(Msk);
                SaveIntoBase rq_write = new SaveIntoBase("MSSql","Операции");
                HashMap usl_wr = new HashMap();
                usl_wr.put("мск", String.valueOf(MskCode));
                usl_wr.put("код операции", String.valueOf(100));
                HashMap data_wr = new HashMap();
                data_wr.put("сток", String.valueOf(0));
                rq_write.updateRQ(usl_wr, data_wr);//обновляем последнюю операцию в таблице операций код 100
                
            }
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
     
     
     return result;
 }
 /**
  * Закрывает мск с заданным названием
  * @param Msk - название мск
  * @return 
  */
 public static boolean close_MSK_RQ(String Msk){
     boolean result = false;
     int MskCode = getMskCode(Msk); //Получаем код МСК
     int add = getWritesBloks_Count(String.valueOf(MskCode));//Получаем количество списанных блоков
     SaveIntoBase rq = new SaveIntoBase("MSSql","МСК"); //Выбираем таблицу БД
     HashMap usl = new HashMap();
     usl.put("мскРеал", Msk);
     HashMap Data = new HashMap();
     Data.put("закрыта", String.valueOf(1));
     Data.put("дата сдачи", ServerDate.getDB_STR());
     Data.put("статус", String.valueOf(99));
     Data.put("статусСлед", String.valueOf(104));
     Data.put("статус шт", String.valueOf(0));
     Data.put("сдано шт", String.valueOf(add));
        try {
           result = rq.updateRQ(usl, Data);
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
        
      
      
      
     return result;
 }
 /**
  * Проверяет статус всех мск из списка и выдает HashMap
  * @param MskList
  * @return Номер МСК/ true - если мск списана false - если нет.
  */
 public static HashMap test_MSK_RQ(HashMap MskList){
     HashMap result =  new HashMap();
     Iterator it1 = MskList.entrySet().iterator();
        while(it1.hasNext()){ //цикл по всем мск в списке
            Map.Entry msk_en= (Map.Entry)it1.next();
            HashMap msk=(HashMap)msk_en.getValue();
            result.put(msk.get("MSK").toString(), test_MSK_RQ(msk.get("MSK").toString()));
           }
     return result;
 }
 /**
  * Проверяет списана ли в архив данная мск
  * @param MSK
  * @return True если да и False сли нет.
  */
 public static boolean isClose(String MSK){
     boolean result = false;
     GetElementsArray rq_read = new GetElementsArray("MSSql","МСК"); //Проверяем текущее состояние МСК
                    HashMap usl_rq = new HashMap();
                    usl_rq.put("мскРеал", MSK);
                    usl_rq.put("Sort", "мск");
                    ArrayList tem_rq = new ArrayList();
        try {
            tem_rq = rq_read.GetArray(usl_rq, null, 0, 1);
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
                    if (tem_rq.size() > 0){
                        HashMap temp1 = (HashMap)tem_rq.get(0);
                       if (temp1.get("закрыта").toString().equals("1")){ //Если МСК списано повторное списание не делаем
                           result = true;
                       } 
                    }
                    GetElementsArray rq_read_w = new GetElementsArray("MSSql","Операции");
                    
                    HashMap usl_rq_read_w = new HashMap();
                    usl_rq_read_w.put("код операции", String.valueOf(104));
                    int MskCode = getMskCode(MSK); //Получаем код МСК
                    usl_rq_read_w.put("мск", String.valueOf(MskCode));
                    ArrayList test_op = new ArrayList();
        try {
            test_op = rq_read_w.GetArray(usl_rq_read_w, null, 0, 0);
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
                    
        if (result & !test_op.isEmpty())
        {
             result = true;   
        }
     
     return result;
 }
  /**
   * Проверка статуса мск Если в МСК нет резонаторов то она списывается в архив
   * @param msk
   * @return 
   */
 public static boolean test_MSK_RQ(String msk){
     boolean result = false;
     GetElementsArray t = new GetElementsArray("mySql","spektr_msk");
     HashMap usl = new HashMap();
     usl.put("MSK", msk);
        try {
            ArrayList temp = t.GetArray(usl, null, 0, 1);
            if (temp.size() > 0){
                HashMap msk_spk = (HashMap)temp.get(0);
                int count = Integer.parseInt(msk_spk.get("Count").toString());
                if (count == 0){
                    int MskCode = getMskCode(msk); //Получаем код МСК 
                    if (!isClose(msk))
                    {
                        int All = getMskCount_100(String.valueOf(MskCode)); // Получаем количество поступивших изделий
                        int add = getWritesBloks_Count(String.valueOf(MskCode));//Получаем количество списанных блоков
                        SaveIntoBase rq_write = new SaveIntoBase("MSSql","Операции");
                        HashMap usl_wr = new HashMap();
                        usl_wr.put("мск", String.valueOf(MskCode));
                        usl_wr.put("код операции", String.valueOf(100));
                        HashMap data_wr = new HashMap();
                        data_wr.put("сток", String.valueOf(99));
                        data_wr.put("годных", String.valueOf(add));
                        data_wr.put("брак", String.valueOf(All - add));
                        rq_write.updateRQ(usl_wr, data_wr);//обновляем последнюю операцию в таблице операций
                        add_operation(msk, 99, 100, add, add); // Добавляем операцию окончания МСК
                        add_operation(msk, 104, 99, 0, 0); //Списываем МСК в архив
                        close_MSK_RQ(msk); //Закрываем МСК
                    }  
                }
            }
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
     
     return result;
 }
 /**
  * Добавляет операцию в таблицу Операции базы RQ
  * @param Msk - Название МСК
  * @param Op_Code - Код операции
  * @param OP_Source_Code - Код источника операции
  * @param All - Всего поступило
  * @param Good - годных изделий
  * @return true если запись прошла успешно
  */
 private static boolean add_operation(String Msk, int Op_Code, int OP_Source_Code, int All, int Good){
     boolean result=false;
     int mskCode = getMskCode(Msk);
     //Проверяем наличие записи в таблице операций
     GetElementsArray rq_read =  new GetElementsArray("MSSql","Операции");
     HashMap usl = new HashMap();
     usl.put("мск", String.valueOf(mskCode));
     usl.put("код операции", String.valueOf(Op_Code));
     usl.put("источник", String.valueOf(OP_Source_Code));
     usl.put("Sort", "мск");
     
     HashMap data = new HashMap();
      data.put("источник", String.valueOf(OP_Source_Code));//Формируем данные
      data.put("поступило", String.valueOf(All));
      data.put("годных", String.valueOf(Good));
      data.put("брак", String.valueOf(All - Good));
      data.put("проведена", String.valueOf(1));
      data.put("примечания", "MeasureSQL2 Комплектовка спектра");
      data.put("дата", ServerDate.getDB_STR());
      SaveIntoBase rq = new SaveIntoBase("MSSql","Операции");//Выбираем таблицу БД     
        try {
            ArrayList temp = rq_read.GetArray(usl, null, 0, 1);
            if (temp.size()>0){
                //Если есть обновляем текущую
                 result = rq.updateRQ(usl, data);  
            }
            else { //Если записи нет добавляем  
                data.put("код операции", String.valueOf(Op_Code));
                data.put("мск", String.valueOf(mskCode));
                result = rq.insertMSSQL(data);
    
            }
            
        } catch (SQLException ex) {
            Logger.getLogger(MSK.class.getName()).log(Level.SEVERE, null, ex);
        }
     
     
     
     return result;
 }
 
}
