/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Write;


import Admin.DB.Read.GetElementsArray;
import java.io.InputStream;
import Admin.DB.Connect.Connect;
import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.Vector;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 *
 * @author User
 */
public class SaveIntoBase extends Connect{
    private final String DBType;
    private final String Table;
    private final HashMap Server;
    /**
     * 
     * @param DBType Тип базы данных (mySql, MSSQL)
     * @param Table  название таблицы
     */
    public SaveIntoBase(String DBType, String Table){
        this.DBType=DBType;
        this.Table=Table;
        Server=null;    
    }
    /**
     * 
     * @param DBType Тип базы данных (mySql, MSSQL)
     * @param Table название таблицы
     * @param server Сервер БД
     */
    public SaveIntoBase(String DBType, String Table, HashMap server){
        this.DBType=DBType;
        this.Table=Table;
        Server=server;
            
    }
    public boolean insert(Vector Fields,Vector Values) throws SQLException{
        boolean s;
        HashMap Data= new HashMap();
        for (int i=0; i<Fields.size();i++){
            Data.put(Fields.get(i).toString(), Values.get(i).toString());
        }
        s=insert(Data);
        return s;
    }
    
 private String getInsertString(HashMap Data, String Type){
     String result = null;

     String open,close;
     if (Type.equals("mySql")){
         open="`";
         close="`";
     }
     else if (Type.equals("MSSql")){
         open="[";
         close="]";
     }
     else {
         open="";
         close="";
     }
        Set gg=Data.keySet();
        Object[] te=gg.toArray();

           result="Insert into "+open+Table +close+" ("+open;
                 for (int i=0;i<Data.size();i++){
                      result=result+te[i]+close+","+open;
                  }
                 result=result.substring(0,result.length()-2)+") VALUES ('";
                for (int i=0;i<Data.size();i++){
                    String temp;
                    if (Data.get(te[i])!=null){
                        temp=Data.get(te[i]).toString();
                    }
                    else {
                        temp="0";
                    }
                      result=result+temp+"','";
                  }
                result=result.substring(0,result.length()-2)+")";

     return result;
 }
 public boolean insertMSSQL(HashMap Data) throws SQLException{
   // ИСПРАВЛЕНО (утечка соединений): close в finally - при SQLException
   // соединение MSSQL оставалось открытым (накопление при повторных сбоях)
   boolean s=false;
    Connection base=Connect.getConnection("MSSql",Server);
    try {
        Statement st = base.createStatement();
        try {
            int k=st.executeUpdate(getInsertString(Data,"MSSql"));
            if (k>0){
                s=true;
            }
        } finally {
            try { st.close(); } catch (SQLException ignore) {}
        }
    } finally {
        try { base.close(); } catch (SQLException ignore) {}
    }
   return s;
 }
  public boolean insert(Vector DataV) throws SQLException{
        boolean s=false;
        for (Iterator it = DataV.iterator(); it.hasNext();) {
            Object DataV1 = it.next();
            HashMap Data = (HashMap) DataV1;
            if (DBType.equals("mySql")){
                s=insert(Data);
            }
            else {
                s=insertMSSQL(Data);
            }
        }
        return s;
    } 
  
  public boolean insertByBlock(Vector Data, int BlockSize) throws SQLException{
      return insertByBlockPR(new ArrayList(Data),BlockSize);
  }
  /**
   *
   * @param Data Данные вставки
   * @return Возвращает строку вставки в БД
   */
  private StringBuilder getInsertString(HashMap Data){
      return getInsertString(Data,false);
  }
  /**
   *
   * @param Data Данные вставки
   * @param Ignore true - INSERT IGNORE (MySQL): строка с существующим ключом
   *               пропускается вместо ошибки дубликата
   * @return Возвращает строку вставки в БД
   */
  private StringBuilder getInsertString(HashMap Data, boolean Ignore){
      StringBuilder sql = new StringBuilder();
      Set gg=Data.keySet();
            Object[] te=gg.toArray();
            sql.append(Ignore && "mySql".equals(DBType) ? "Insert IGNORE INTO " : "Insert INTO ")
            .append(Utils.Utility.getDBSeparator(DBType)[0]).append(Table).append(Utils.Utility.getDBSeparator(DBType)[1]);
            sql.append(" (");
            for (int i=0;i<Data.size();i++){
                sql.append(Utils.Utility.getDBSeparator(DBType)[0]).append(te[i]).append(Utils.Utility.getDBSeparator(DBType)[1]).append(",");
            }
            sql.delete(sql.length()-1, sql.length());
            sql.append(") VALUES (");
            for (int i=0;i<Data.size();i++){
                sql.append("?,");
            }
            sql.delete(sql.length()-1, sql.length());
            sql.append(")");
      return sql;
  }
  /**
   * 
   * @param Data Данные HashMap
   * @return Добавляет строку данных в БД
   * @throws SQLException 
   */
   public boolean insert(HashMap Data) throws SQLException{
      boolean s=false;
      StringBuilder sql;
        int k;
        try (Connection base = Connect.getConnection(DBType, Server)) {
            s=insert(Data, base);
        }
        return s;
  }
  /**
   * Вставка строки в УЖЕ ОТКРЫТОЕ соединение - для построчных циклов
   * синхронизации: раньше на каждую строку открывалось новое соединение
   * (DriverManager.getConnection - TCP+авторизация), десятки тысяч строк
   * давали 100% ЦП на весь цикл.
   * @param Data Данные HashMap
   * @param base открытое соединение с БД
   * @return TRUE если строка вставлена
   * @throws SQLException
   */
   public boolean insert(HashMap Data, Connection base) throws SQLException{
      boolean s=false;
      StringBuilder sql;
        int k;
        {
            PreparedStatement st;
            Set gg=Data.keySet();
            Object[] te=gg.toArray();
            sql=getInsertString(Data);
            String sql_str=sql.toString();
            st=base.prepareStatement(sql_str);
            HashSet numericCols=numericDateColumns(base, Table);
            for (int i=0;i<Data.size();i++){
                int k1=i+1;
                Object val=Data.get(te[i]);
                if (val!=null && val.toString().trim().length()>0){
                        st.setString(k1, val.toString());
               }
               else if (val!=null && numericCols.contains(te[i].toString().toUpperCase())){
                      // ДОБАВЛЕНО: пустая строка в числовой/датовой колонке -> NULL,
                      // иначе MySQL strict: "Incorrect integer value: '' for column
                      // coordinator.lotrk.Count" (синхронизация заказы1с_новые)
                      st.setNull(k1, java.sql.Types.INTEGER);

                   }
               else {
                      st.setNull(k1, java.sql.Types.VARCHAR);

                   }

            }
            k=st.executeUpdate();
            if (k>0){
                s=true;
            }
            st.close();
        }
        return s;
  }
   
/**
 * 
 * @param DataArray Массив данных в формате HashMap
 * @param BlockSize - Размер блока добавления
 * @return Добавляет массив строк в БД Добавление идет по BlockSize записей
 * @throws SQLException 
 */
  public boolean insertByBlockPR(ArrayList DataArray, int BlockSize) throws SQLException{
      return insertByBlockPR(DataArray,BlockSize,false);
  }
  /**
   *
   * @param DataArray Данные вставки
   * @param BlockSize - Размер блока добавления
   * @param Ignore true - INSERT IGNORE для MySQL: строки с уже существующим
   *               первичным ключом пропускаются (защита от падения
   *               синхронизации на дубликатах)
   * @return TRUE если операция прошла успешно
   * @throws SQLException
   */
  public boolean insertByBlockPR(ArrayList DataArray, int BlockSize, boolean Ignore) throws SQLException{
      boolean result =false;
      StringBuilder sql;
      try (Connection base = Connect.getConnection(DBType, Server)) {
            PreparedStatement st;
            if (DataArray.size()>0){
              HashMap Data=(HashMap)DataArray.get(0);
              Set gg=Data.keySet();
              Object[] te=gg.toArray();
              sql=getInsertString(Data,Ignore);
              String sql_str=sql.toString();
              st=base.prepareStatement(sql_str);
                 for (int j=0; j<DataArray.size();j++){
                    HashMap tempData=(HashMap)DataArray.get(j);
                    Set gg1=tempData.keySet();
                    Object[] te1=gg1.toArray();
                        for (int i=0;i<Data.size();i++){
                           int k1=i+1;
                              if (tempData.get(te1[i])!=null){
                                 st.setString(k1, tempData.get(te1[i]).toString());
                                }
                              else  {
                                 st.setNull(k1, java.sql.Types.VARCHAR);
                               }
                           }
                      st.addBatch();
                       if (j % BlockSize == 0 || j == DataArray.size()-1){
                         st.executeBatch();
                        }
                   }
            }
          result=true;

      }

      return result;
  }
  /**
   * Транзакционная полная замена содержимого таблицы (MySQL).
   *
   * Используется вместо связки TRUNCATE + поэтапная вставка в FULL-синхронизации:
   * очистка и запись выполняются в одной транзакции, при любом сбое
   * выполняется ROLLBACK и данные таблицы остаются в прежнем состоянии -
   * потеря данных при сбое исключена.
   *
   * @param DataArray - Данные вставки (ArrayList из HashMap)
   * @param BlockSize - Размер блока вставки
   * @return TRUE если замена выполнена успешно
   * @throws SQLException
   */
  public boolean transactionalReplace(ArrayList DataArray, int BlockSize) throws SQLException{
      boolean result=false;
      Connection base = Connect.getConnection(DBType, Server);
      boolean oldAutoCommit=base.getAutoCommit();
      try {
          base.setAutoCommit(false);
          try (Statement st = base.createStatement()) {
              StringBuilder sql= new StringBuilder("DELETE FROM ");
              sql.append(Utils.Utility.getDBSeparator(DBType)[0]).append(Table).append(Utils.Utility.getDBSeparator(DBType)[1]);
              st.executeUpdate(sql.toString());
          }
          insertByBlockPR(DataArray, BlockSize, true, base);
          base.commit();
          result=true;
      } catch (SQLException ex) {
          try {
              base.rollback();
          } catch (SQLException ex2) {
              Logger.getLogger(SaveIntoBase.class.getName()).log(Level.SEVERE, null, ex2);
          }
          throw ex;
      } finally {
          try {
              base.setAutoCommit(oldAutoCommit);
          } catch (SQLException ex2) {
              Logger.getLogger(SaveIntoBase.class.getName()).log(Level.SEVERE, null, ex2);
          }
          base.close();
      }
      return result;
  }
  /**
   * Вариант insertByBlockPR на заданном соединении (используется транзакционными
   * методами, соединение не закрывают).
   */
  public boolean insertByBlockPR(ArrayList DataArray, int BlockSize, boolean Ignore, Connection base) throws SQLException{
      boolean result =false;
      PreparedStatement st=null;
      try {
            if (DataArray.size()>0){
              HashMap Data=(HashMap)DataArray.get(0);
              Set gg=Data.keySet();
              Object[] te=gg.toArray();
              String sql_str=getInsertString(Data,Ignore).toString();
              st=base.prepareStatement(sql_str);
                 for (int j=0; j<DataArray.size();j++){
                    HashMap tempData=(HashMap)DataArray.get(j);
                    Set gg1=tempData.keySet();
                    Object[] te1=gg1.toArray();
                        for (int i=0;i<Data.size();i++){
                           int k1=i+1;
                              if (tempData.get(te1[i])!=null){
                                 st.setString(k1, tempData.get(te1[i]).toString());
                                }
                              else  {
                                 st.setNull(k1, java.sql.Types.VARCHAR);
                               }
                           }
                      st.addBatch();
                       if (j % BlockSize == 0 || j == DataArray.size()-1){
                         st.executeBatch();
                        }
                   }
            }
          result=true;
      } finally {
          if (st!=null) st.close();
      }
      return result;
  }
  /**
   * Транзакционная запись блока строк в MSSQL.
   *
   * Все строки записываются в ОДНОЙ транзакции на одном соединении: при сбое
   * выполняется ROLLBACK и таблица MSSQL остается в исходном состоянии -
   * частичная запись (потеря/порча данных при сбое) исключена. Структура БД
   * MSSQL не изменяется.
   *
   * @param DataArray - Данные вставки (ArrayList из HashMap)
   * @param BlockSize - Размер блока вставки
   * @return TRUE если запись выполнена успешно
   * @throws SQLException
   */
  public boolean insertBatchMSSQL(ArrayList DataArray, int BlockSize) throws SQLException{
      boolean result=false;
      Connection base = Connect.getConnection("MSSql", Server);
      boolean oldAutoCommit=base.getAutoCommit();
      PreparedStatement st=null;
      try {
          base.setAutoCommit(false);
          if (DataArray.size()>0){
              HashMap Data=(HashMap)DataArray.get(0);
              // запрос строится напрямую с квадратными скобками MSSQL
              String sql_str=buildMSSQLInsertString(Data);
              st=base.prepareStatement(sql_str);
              Set gg=Data.keySet();
              Object[] te=gg.toArray();
              for (int j=0; j<DataArray.size();j++){
                  HashMap tempData=(HashMap)DataArray.get(j);
                  Set gg1=tempData.keySet();
                  Object[] te1=gg1.toArray();
                  for (int i=0;i<Data.size();i++){
                      int k1=i+1;
                      if (tempData.get(te1[i])!=null){
                          st.setString(k1, tempData.get(te1[i]).toString());
                      }
                      else  {
                          st.setNull(k1, java.sql.Types.VARCHAR);
                      }
                  }
                  st.addBatch();
                  if (j % BlockSize == 0 || j == DataArray.size()-1){
                      st.executeBatch();
                  }
              }
          }
          base.commit();
          result=true;
      } catch (SQLException ex) {
          try {
              base.rollback();
          } catch (SQLException ex2) {
              Logger.getLogger(SaveIntoBase.class.getName()).log(Level.SEVERE, null, ex2);
          }
          throw ex;
      } finally {
          if (st!=null) st.close();
          try {
              base.setAutoCommit(oldAutoCommit);
          } catch (SQLException ex2) {
              Logger.getLogger(SaveIntoBase.class.getName()).log(Level.SEVERE, null, ex2);
          }
          base.close();
      }
      return result;
  }
  /** INSERT-запрос для MSSQL с квадратными скобками и плейсхолдерами. */
  private String buildMSSQLInsertString(HashMap Data){
      Set gg=Data.keySet();
      Object[] te=gg.toArray();
      StringBuilder sql=new StringBuilder();
      sql.append("Insert INTO [").append(Table).append("] (");
      for (int i=0;i<Data.size();i++){
          sql.append("[").append(te[i]).append("],");
      }
      sql.delete(sql.length()-1, sql.length());
      sql.append(") VALUES (");
      for (int i=0;i<Data.size();i++){
          sql.append("?,");
      }
      sql.delete(sql.length()-1, sql.length());
      sql.append(")");
      return sql.toString();
  }
  /**
   * Транзакционное удаление строк из MSSQL по списку значений ключа.
   *
   * Все удаления выполняются в ОДНОЙ транзакции: при сбое ROLLBACK -
   * часть строк не останется удаленной при незавершенной операции.
   *
   * @param KeyField - Имя ключевого поля
   * @param KeyValues - Список значений ключа на удаление
   * @return Число удаленных строк
   * @throws SQLException
   */
  public int deleteBatchMSSQL(String KeyField, ArrayList KeyValues) throws SQLException{
      int deleted=0;
      if (KeyValues==null || KeyValues.isEmpty()){
          return 0;
      }
      Connection base = Connect.getConnection("MSSql", Server);
      boolean oldAutoCommit=base.getAutoCommit();
      PreparedStatement st=null;
      try {
          base.setAutoCommit(false);
          String sql="Delete from ["+Table+"] where ["+KeyField+"]= ?";
          st=base.prepareStatement(sql);
          for (int i=0;i<KeyValues.size();i++){
              Object val=KeyValues.get(i);
              if (val!=null){
                  st.setString(1, val.toString());
              } else {
                  st.setNull(1, java.sql.Types.VARCHAR);
              }
              st.addBatch();
              if (i % 500 == 0 || i == KeyValues.size()-1){
                  int[] res=st.executeBatch();
                  for (int k=0;k<res.length;k++){
                      if (res[k]>0) deleted=deleted+res[k];
                  }
              }
          }
          base.commit();
      } catch (SQLException ex) {
          try {
              base.rollback();
          } catch (SQLException ex2) {
              Logger.getLogger(SaveIntoBase.class.getName()).log(Level.SEVERE, null, ex2);
          }
          throw ex;
      } finally {
          if (st!=null) st.close();
          try {
              base.setAutoCommit(oldAutoCommit);
          } catch (SQLException ex2) {
              Logger.getLogger(SaveIntoBase.class.getName()).log(Level.SEVERE, null, ex2);
          }
          base.close();
      }
      return deleted;
  }
  /**
   * 
   * @param Data - Набор данных в формате HashMap
   * @param file  - Входящий поток Допускается null Если данные уже содержится в HashMap
   * @param Field  Имя BLOB поля
   * @return Вставлянет строку в БД с наличием поля BLOB
   * @throws SQLException 
   */
  public boolean insert(HashMap Data, InputStream file,String Field) throws SQLException{
      boolean s=false;
        int k;
        if (Data.containsKey(Field)){                  //Проверяем есть ли поле BLOB ынутри HashMap 
            if (file==null){  
                if (Data.get(Field)!=null){// Если входной поток не задан формируем его из HashMap
                    byte[] temp=(byte[])Data.get(Field);  
                    file=new ByteArrayInputStream(temp);
                } 
            }
        }
        else {                                   //Добавляем поле BLOB в список полей для записи
            Data.put(Field, "");
        }
        try (Connection base = Connect.getConnection("mySql", Server)) {
            PreparedStatement st;
            Set gg=Data.keySet();
            Object[] te=gg.toArray();
            StringBuilder sql=getInsertString(Data);
            String sql_str=sql.toString();
            st=base.prepareStatement(sql_str);
            for (int i=0;i<Data.size();i++){
                int k1=i+1;
               if (Data.get(te[i])!=null){ 
                 if (te[i].toString().equals(Field)){
                       st.setBinaryStream(k1, file); 
                   }  
                  else {
                        st.setString(k1, Data.get(te[i]).toString());  
                    } 
               }
               else {
                   if(te[i].toString().equals(Field)){
                       st.setNull(k1, java.sql.Types.BLOB);
                   }
                   else {
                      st.setNull(k1, java.sql.Types.VARCHAR); 
                   }
                   
               }
            }
            k=st.executeUpdate();
            if (k>0){
                s=true;
            }
            st.close();
        }
        return s; 
  }
   
 
    /**
     * Добавляет данные из одной таблицы в другую через SQL
     * @param source_Fields -Список исходных полей
     * @param out_Fields - Список выходных полей
     * @param source - Таблица источник
     * @param out - Таблица приемник
     * @param usl - условие выбора из таблицы истояника
     * @throws SQLException 
     */
   public void insert(Vector source_Fields, Vector out_Fields,String source,String out,HashMap usl) throws SQLException{
    // ИСПРАВЛЕНО (утечка соединений): close в finally
       Connection base=Connect.getConnection("mySql", Server);
       try {
           Statement st = base.createStatement();
           try {
               StringBuilder builder = new StringBuilder();
               builder.append("Insert into `").append(out).append("`(`");
               for (Iterator it = out_Fields.iterator(); it.hasNext();) {
                   String out_Field = (String)it.next();
                   builder.append(out_Field).append("`,`");
               }
               builder.delete(builder.length()-2, builder.length());
               builder.append(") ").append("Select `");
               for (Iterator it = source_Fields.iterator(); it.hasNext();) {
                   String source_Field = (String)it.next();
                   builder.append(source_Field).append("`,`");
               }
               builder.delete(builder.length()-2, builder.length());
               builder.append(" ").append("from `").append(source).append("` where `");
               Set gg=usl.keySet();
               Object[] te=gg.toArray();
               for (int i=0;i<usl.size();i++){
                   builder.append(te[i].toString()).append("`='").append(usl.get(te[i].toString())).append("' and `");
               }
               builder.delete(builder.length()-6, builder.length());
               String sql=builder.toString();

               st.executeUpdate(sql);
           } finally {
               try { st.close(); } catch (SQLException ignore) {}
           }
       } finally {
           try { base.close(); } catch (SQLException ignore) {}
       }

   }
  public  void update(HashMap Fields,String source,String out,HashMap usl) throws SQLException{
    // ИСПРАВЛЕНО (утечка соединений): close в finally
     Connection base=Connect.getConnection("mySql", Server);
     try {
         Statement st = base.createStatement();
         try {
             StringBuilder builder = new StringBuilder();
             String s="`"+source+"`";
             String ou="`"+out+"`";
             builder.append("Update `").append(source).append("`,`").append(out).append("` set ");
             Set fields_keyset=Fields.keySet();
             Object[] te=fields_keyset.toArray();
             for (int i=0;i<Fields.size();i++){
                 builder.append(ou).append(".`").append(te[i].toString()).append("`=").append(s).append(".`").append(Fields.get(te[i].toString())).append("`,");
             }
             builder.delete(builder.length()-1, builder.length());
             builder.append("where ");
             Set gg=usl.keySet();
             Object[] te1=gg.toArray();
             for (int i=0;i<usl.size();i++){
                 builder.append(te1[i].toString()).append("='").append(usl.get(te1[i].toString())).append("' and ");
             }
             builder.delete(builder.length()-5, builder.length());
             String sql=builder.toString();
             st.executeUpdate(sql);
         } finally {
             try { st.close(); } catch (SQLException ignore) {}
         }
     } finally {
         try { base.close(); } catch (SQLException ignore) {}
     }
  }
 public boolean delete(String id, String idValue) throws SQLException{
    // ИСПРАВЛЕНО (утечка соединений): close в finally
    boolean s=false;
    Connection base=Connect.getConnection("mySql", Server);
    try {
        Statement st = base.createStatement();
        try {
            String sql = "Delete from `"+Table+"` where "+id+"='"+idValue+"'" ;
            int k=st.executeUpdate(sql);
            if (k>0){
                s=true;
            }
        } finally {
            try { st.close(); } catch (SQLException ignore) {}
        }
    } finally {
        try { base.close(); } catch (SQLException ignore) {}
    }
    return s;
 }  
 /**
  * Удаление строки из БД mysql по условию
  * @param usl
  * @return
  * @throws SQLException 
  */
 public boolean delete(HashMap usl) throws SQLException{
    // ИСПРАВЛЕНО (утечка соединений): close в finally
     boolean s=false;
    Connection base=Connect.getConnection("mySql", Server);
    try {
        Statement st = base.createStatement();
        try {
            StringBuilder builder = new StringBuilder();
            builder.append("Delete from `"+Table+"` where ");
            Set gg=usl.keySet();
            Object[] te1=gg.toArray();
            for (int i=0;i<usl.size();i++){
                builder.append(te1[i].toString()).append("='").append(usl.get(te1[i].toString())).append("' and ");
            }
            builder.delete(builder.length()-5, builder.length());
            String sql=builder.toString();
            st.executeUpdate(sql);
        } finally {
            try { st.close(); } catch (SQLException ignore) {}
        }
    } finally {
        try { base.close(); } catch (SQLException ignore) {}
    }
     return s;
 }
 /**
  * Удаление строк из БД RQ по условию
  * @param usl
  * @return
  * @throws SQLException 
  */
 public boolean deleteRQ(HashMap usl) throws SQLException{
     boolean s=false; 
        try (Connection base = Connect.getConnection("MSSql", Server); Statement st = base.createStatement()) {
            StringBuilder builder = new StringBuilder();
            builder.append("Delete from [").append(Table).append("] where ");
            Set gg=usl.keySet();
            Object[] te1=gg.toArray();
            for (int i=0;i<usl.size();i++){
                builder.append(Utils.Utility.getDBSeparator(DBType)[0]);
                builder.append(te1[i].toString()).append(Utils.Utility.getDBSeparator(DBType)[1]).append("='").append(usl.get(te1[i].toString())).append("' and ");  
            }
            builder.delete(builder.length()-5, builder.length());
            String sql=builder.toString();
            st.executeUpdate(sql);
        }
     return s;
 }
  public boolean update(String id, String idValue,Vector Fields ,Vector Values) throws SQLException{
    boolean s;
    HashMap usl = new HashMap();
    usl.put(id, idValue);
    HashMap data = new HashMap();
    for(int i=0; i<Fields.size();i++){
        data.put(Fields.get(i).toString(), Values.get(i).toString());
    }
    s=update(usl,data);
    return s;
 } 
  /**
   * Модификация строк таблицы mysql по условию
   * @param usl
   * @param data
   * @return
   * @throws SQLException 
   */
  public boolean update(HashMap usl, HashMap data) throws SQLException{
      boolean f=false;
        try (Connection base = Connect.getConnection("mySql", Server)) {
            f=update(usl,data,base);
        }
      return f;
  }
  /**
   * Модификация строк БД RQ 
   * @param usl
   * @param data
   * @return
   * @throws SQLException 
   */
  public boolean updateRQ(HashMap usl, HashMap data) throws SQLException{
      boolean f=false;
        try (Connection base = Connect.getConnection("MSSql", Server)) {
            f=update(usl,data,base);
        }
      return f;
  }
  
  /**
   * Обновляет данные в таблице с учетом типов полей
   * @param usl -  Условия 
   * @param data - массив данных
     * @param shema
   * @return - TRUE если операция прошла успешно
   * @throws SQLException 
   */
  public boolean UpdatePR(HashMap usl, HashMap data, String shema) throws SQLException{
      boolean f=false;
        try (Connection base = Connect.getConnection(DBType, Server)) {
            GetElementsArray t= new GetElementsArray(DBType,Table,Server);
            HashMap FieldTypes=t.getColumnTypes(shema);
            StringBuilder sql= new StringBuilder();
            sql.append("Update ").append(Utils.Utility.getDBSeparator(DBType)[0]).append(Table).append(Utils.Utility.getDBSeparator(DBType)[1]);
            sql.append(" Set ");
            Set gg=data.keySet();
            Set uslset;
            Object[] uslkey = null;
            Object[] te=gg.toArray();
            for (Object te1 : te) {
                sql.append(Utils.Utility.getDBSeparator(DBType)[0]).append(te1.toString()).append(Utils.Utility.getDBSeparator(DBType)[1]);
                sql.append("=").append("?").append(", ");
            }
            sql.delete(sql.length()-2, sql.length());
            if (usl!=null){
                uslset=usl.keySet();
                uslkey=uslset.toArray();
                if (usl.size()>0){
                    sql.append(" WHERE ");
                    
                    for (Object uslkey1 : uslkey) {
                        sql.append(Utils.Utility.getDBSeparator(DBType)[0]).append(uslkey1.toString()).append(Utils.Utility.getDBSeparator(DBType)[1]);
                        sql.append("=?").append(" and ");
                    }
                    sql.delete(sql.length()-4, sql.length());
                }
            }
            String sqlStr=sql.toString();
          try (PreparedStatement st = base.prepareStatement(sqlStr)) {
              int count=1;
                for (Object te1 : te) {
                    Object val=data.get(te1);
                    // ДОБАВЛЕНО: пустая строка в числовой/датовой колонке отвергается
                    // MySQL strict ("Incorrect integer value: ''") - пишем NULL;
                    // для символьных колонок поведение прежнее ('' сохраняется)
                    boolean emptyNumeric=false;
                    if (val!=null && val.toString().trim().length()==0 && FieldTypes.containsKey(te1)){
                        emptyNumeric=isNumericDateTypeName(FieldTypes.get(te1).toString());
                    }
                    if (val!=null && !emptyNumeric) {
                        st.setString(count, val.toString());
                    } else {
                        if (FieldTypes.containsKey(te1)) {
                            String Type = FieldTypes.get(te1).toString();
                            if (Type.contains("CHAR")){
                                st.setNull(count, java.sql.Types.CHAR);
                            }
                            else if(Type.contains("INT") || Type.contains("DOUBLE")){
                                st.setNull(count, java.sql.Types.INTEGER);
                            }
                            else if(Type.contains("FLOAT")){
                                st.setNull(count, java.sql.Types.FLOAT);
                            }
                            else if(Type.contains("DOUBLE")){
                                st.setNull(count, java.sql.Types.DOUBLE);
                            }
                            else if(Type.contains("DECIMAL")){
                                st.setNull(count, java.sql.Types.DECIMAL);
                            }
                            else {
                                st.setNull(count, java.sql.Types.CHAR);
                            }
                        }
                    }
                    count++;
                }
              if(usl!=null){
                  for (Object uslkey1 : uslkey) {
                      if (usl.get(uslkey1) != null) {
                          st.setString(count, usl.get(uslkey1).toString());
                      } else {
                          String Type = FieldTypes.get(uslkey1).toString();
                          if (Type.contains("CHAR")){
                              st.setNull(count, java.sql.Types.CHAR);
                          }
                          else if(Type.contains("INT") || Type.contains("DOUBLE")){
                              st.setNull(count, java.sql.Types.INTEGER);
                          }
                          else if(Type.contains("FLOAT")){
                              st.setNull(count, java.sql.Types.FLOAT);
                          }
                          else if(Type.contains("DOUBLE")){
                              st.setNull(count, java.sql.Types.DOUBLE);
                          }
                          else if(Type.contains("DECIMAL")){
                              st.setNull(count, java.sql.Types.DECIMAL);
                          }
                          else {
                              st.setNull(count, java.sql.Types.CHAR);
                          }
                      }
                      count++;
                  }
              }
              int k=st.executeUpdate();
              if (k>0){
                  f=true;
              }
          }
        }
      return f;
  }
  /**
   * Числовой или датовый тип колонки (для замены пустого значения на NULL).
   * MySQL в режиме STRICT_TRANS_TABLES отвергает пустую строку для таких
   * колонок: "Data truncation: Incorrect integer value: '' for column
   * coordinator.lotrk.Count" - при синхронизации NULL из MSSQL превращался
   * в '' и запись/обновление строки падало. MSSQL такие значения принимал
   * молча ('' -> 0 для int), поэтому ошибка проявилась только на mySQL.
   */
  static boolean isNumericDateTypeName(String typeName){
      if (typeName==null){
          return false;
      }
      String t=typeName.toUpperCase();
      return t.contains("INT")||t.contains("DECIMAL")||t.contains("NUMERIC")
              ||t.contains("DOUBLE")||t.contains("FLOAT")||t.contains("REAL")
              ||t.contains("DATE")||t.contains("TIME")||t.equals("YEAR");
  }
  /**
   * Кэш числовых/датовых колонок таблиц: ключ "catalog|table", значение -
   * HashSet имен колонок в верхнем регистре. update()/insert() вызываются
   * построчно для тысяч строк синхронизации - запрос метаданных на каждую
   * строку недопустим, типы колонок определяются один раз на таблицу.
   */
  private static final HashMap NumericDateColumnsCache=new HashMap();
  /**
   * Имена числовых и датовых колонок таблицы по метаданным соединения,
   * в верхнем регистре (isNumericDateTypeName). При ошибке метаданных
   * возвращается пустой набор - поведение прежнее ('' пишется как раньше).
   */
  private static HashSet numericDateColumns(Connection base, String table){
      String catalog="";
      try {
          String c=base.getCatalog();
          if (c!=null){
              catalog=c;
          }
      } catch (Throwable ex) {
          /* каталог недоступен - ключ без него */
      }
      String key=catalog+"|"+table;
      synchronized (NumericDateColumnsCache) {
          if (NumericDateColumnsCache.containsKey(key)){
              return (HashSet)NumericDateColumnsCache.get(key);
          }
      }
      HashSet cols=new HashSet();
      boolean ok=false;
      try {
          ResultSet rs=base.getMetaData().getColumns(catalog, null, table, "%");
          try {
              while (rs.next()){
                  String col=rs.getString("COLUMN_NAME");
                  String type=rs.getString("TYPE_NAME");
                  if (col!=null && isNumericDateTypeName(type)){
                      cols.add(col.toUpperCase());
                  }
              }
          } finally {
              rs.close();
          }
          ok=true;
      } catch (Throwable ex) {
          /* метаданные недоступны - пустая строка пишется как прежде ('') */
      }
      if (ok){
          synchronized (NumericDateColumnsCache) {
              NumericDateColumnsCache.put(key, cols);
          }
      }
      return cols;
  }
  /**
   * Универсальный Update для баз MS b My
   * @param usl
   * @param data
   * @param base - подключение к БД
   * @return
   * @throws SQLException
   */
   public boolean update(HashMap usl, HashMap data, Connection base) throws SQLException{
      boolean f=false;
        try (Statement st = base.createStatement()) {
            StringBuilder sql_b= new StringBuilder();
            sql_b.append("Update ").append(Utils.Utility.getDBSeparator(DBType)[0]).append(Table).append(Utils.Utility.getDBSeparator(DBType)[1]);
            sql_b.append(" Set ");
            String sql = null;
            Set gg=data.keySet();
            Object[] te=gg.toArray();
            HashSet numericCols=numericDateColumns(base, Table);
            for (Object te1 : te) {
                String temp="";
                if (data.get(te1)!=null){
                    temp= data.get(te1).toString();
                }
                sql_b.append(Utils.Utility.getDBSeparator(DBType)[0]).append(te1.toString()).append(Utils.Utility.getDBSeparator(DBType)[1]);
                // ДОБАВЛЕНО: пустое значение числовой/датовой колонки пишется
                // как NULL, а не '' - MySQL strict отвергает "Incorrect integer
                // value: ''" (column lotrk.Count при синхронизации заказы1с_новые)
                if (temp.trim().length()==0 && numericCols.contains(te1.toString().toUpperCase())){
                    sql_b.append(" = ").append("NULL").append(",").append(" ");
                }
                else {
                    sql_b.append(" = ").append("'").append(temp).append("'").append(",").append(" ");
                }
            }
            sql_b.delete(sql_b.length()-2, sql_b.length());
            if (usl!=null){
                sql_b.append(" WHERE ");
                Set uslset=usl.keySet();
                Object[] uslkey=uslset.toArray();
                for (Object uslkey1 : uslkey) {
                    sql_b.append(Utils.Utility.getDBSeparator(DBType)[0]).append(uslkey1.toString()).append(Utils.Utility.getDBSeparator(DBType)[1]);
                    sql_b.append(" = ").append("'").append(usl.get(uslkey1).toString()).append("'").append(" and ");
                }
                sql_b.delete(sql_b.length()-4, sql_b.length());
                sql =sql_b.toString();
            }
            int k=st.executeUpdate(sql);
            if (k>0){
                f=true;
            }
        }
      return f;
  }
   public void DeleteAll() throws SQLException{
     Connection base=Connect.getConnection(DBType, Server);
          Statement st = base.createStatement(); 
          String sql= "Delete from ";
           if (DBType.equals("MSSql") || DBType.equals("Access") ){
         sql=sql+"[";   
        }
         else if(DBType.equals("mySql")){
           sql=sql+"`";    
         }
         sql=sql+Table;
         if (DBType.equals("MSSql") || DBType.equals("Access")){
         sql=sql+"]";   
        }
         else if(DBType.equals("mySql")){
           sql=sql+"`";    
         }
        st.executeUpdate(sql);  
   }
   public void Trancate() throws SQLException{
         Connection base=Connect.getConnection(DBType, Server);
          Statement st = base.createStatement(); 
          String sql= "TRUNCATE TABLE ";
           if (DBType.equals("MSSql") || DBType.equals("Access") ){
         sql=sql+"[";   
        }
         else if(DBType.equals("mySql")){
           sql=sql+"`";    
         }
         sql=sql+Table;
         if (DBType.equals("MSSql") || DBType.equals("Access")){
         sql=sql+"]";   
        }
         else if(DBType.equals("mySql")){
           sql=sql+"`";    
         }
        st.executeUpdate(sql);
        
   }
   /**
    * Создает новую таблицу по имени скрипта указанного на сервере в таблице TestTablesSql 
    * @param Name Имя таблицы
     * @param SQl_Table - имя таблицы со скриптами create
     * @return Возвращает TRUE если имется в базе данные для создания таблицы
    * @throws SQLException 
    */
  public boolean CreateTable(String Name, String SQl_Table) throws SQLException{
      boolean result=false;
      GetElementsArray t = new GetElementsArray("mySql",SQl_Table);
      HashMap usl= new HashMap();
      usl.put("Sort", "0");
      usl.put("Name", Name);
      Vector data=t.GetElementsHashMap(usl, null, 0, 0);
     if (data.size()>0){
        Connection base=Connect.getConnection(DBType,Server);
        Statement st = base.createStatement();
        String sql;
        HashMap datat= (HashMap)data.get(0);
        sql=datat.get("Create").toString();
        st.execute(sql);
        st.close();
        st = base.createStatement();
        if (datat.containsKey("Data")){
            if (datat.get("Data")!=null){
            String[] temp=datat.get("Data").toString().split("/");
            ArrayList datalist=new ArrayList(Arrays.asList(temp));
                for (Object Field:datalist){
                     sql=Field.toString();
                     st.execute(sql);
               }
            }    
        }       
        st.close();
        base.close();
        result=true;
     }  
    return result;  
  } 

  public void DropTable() throws SQLException{
     Connection base=Connect.getConnection(DBType, Server);
     Statement st = base.createStatement(); 
     String sql = null;
        sql="DROP TABLE IF EXISTS "+Table;
     st.execute(sql);
     st.close();
     base.close();
  }
  public boolean create(HashMap data, String Engine) throws SQLException{
      boolean f= false;
      Connection base=Connect.getConnection(DBType, Server);
      Statement st = base.createStatement();
      String sql="CREATE TABLE IF NOT EXISTS ";
       if (DBType.equals("MSSql") || DBType.equals("Access") ){
         sql=sql+"[";   
        }
         else if(DBType.equals("mySql")){
           sql=sql+"`";    
         }
       sql=sql+Table;
       if (DBType.equals("MSSql") || DBType.equals("Access") ){
         sql=sql+"]";   
        }
         else if(DBType.equals("mySql")){
           sql=sql+"`";    
         }
       sql=sql+"(";
      Set gg=data.keySet();
      Object[] te=gg.toArray();
      for (Object te1 : te) {
          sql=sql+te1.toString()+" "+data.get(te1).toString()+",";
      }
      sql=sql.substring(0,sql.length()-1)+") ENGINE="+Engine+
" AVG_ROW_LENGTH=25 ROW_FORMAT=FIXED CHARACTER SET 'cp1251' COLLATE 'cp1251_general_ci';";
       int k=st.executeUpdate(sql);
               if (k==0){
                   f=true;
               }
          st.close();
          base.close();
      return f;
  }
}
