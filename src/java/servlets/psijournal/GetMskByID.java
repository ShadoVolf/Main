/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.psijournal;


import java.sql.SQLException;
import servlets.service.GetElementByID;

/**
 *
 * @author User
 */
public class GetMskByID {
  public static String getMsk(String ID){
         String msk=null;

        try {
          GetElementByID temp = new GetElementByID("MSSql","МСК");
           msk=temp.get(ID, "мскРеал", "мск");
        
        
        }
        catch (SQLException ex) {
            // ДИАГНОСТИКА: причина и запрошенный ID вместо безликого сообщения
            System.err.println("Error  get msk by ID ('" + ID + "'): " + ex);

        }
        
        
        return msk;
    }      
}
