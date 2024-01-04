/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package MSK.RQ;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Vector;
import java.util.logging.Level;
import java.util.logging.Logger;
import servlets.marker.getTextOptions;
import servlets.service.GetElementByID;

/**
 *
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
     Vector fields = new Vector();
     fields.addElement("НагрузочнаяЕмкость");
     fields.addElement("Участок");
     fields.addElement("Поларис");
     fields.addElement("КодНоменклатуры");
     fields.addElement("примечания");
     fields.addElement("ПМИ");
     fields.addElement("код Заказа");
     fields.addElement("мскРеал");
        try {
            data=t.getRowHash(msk, FF, fields);
        } catch (SQLException ex) {
            Logger.getLogger(getTextOptions.class.getName()).log(Level.SEVERE, null, ex);
        }  
     return data;
 }
}
