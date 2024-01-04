
package Utils;

import java.util.HashMap;
import java.util.List;

/**
 *Класс вспомогательных функция для работы с таблицами в формате LIST of Map
 * @author dima
 */
public class Table {
 /**
  * Получает значение поля FIeld если в таблице array в поле FieldUsl содержится значение value
  * @param value - =Значение поля
  * @param Field - выходное поле
  * @param FieldUsl - поле условия
  * @param array - таблица
  * @return 
  */   
  public static String getValueConString(String value, String Field, String FieldUsl, List array){
       String result=null;
       for (Object row:array){
           HashMap temp=(HashMap)row;
           if (temp.get(FieldUsl).toString().contains(value)){
               result=temp.get(Field).toString();
           }
       }
       
       return result;
   }   
}
