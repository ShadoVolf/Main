/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.SPEKTR;

import RQ.SPEKTR.Bloks;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.util.HashMap;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 *Сервлет для списания блоков и мск спектра
 * @author dima
 */
public class Spektr extends HttpServlet {

    /**
     * Processes requests for both HTTP <code>GET</code> and <code>POST</code>
     * methods.
     *
     * @param request servlet request
     * @param response servlet response
     * @throws ServletException if a servlet-specific error occurs
     * @throws IOException if an I/O error occurs
     */
    protected void processRequest(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        response.setContentType("text/html;charset=UTF-8");
       try {
			response.setContentType("application/x-java-serialized-object");	
			InputStream in = request.getInputStream();
			ObjectInputStream inputFromApplet = new ObjectInputStream(in);
			HashMap echo = (HashMap) inputFromApplet.readObject();
                        HashMap out = new HashMap();
                        HashMap MskList;
                        Bloks bl ;
                        String ID;
                        if (echo.size() > 0){
                            if (echo.containsKey("Command")){
                                String Command = echo.get("Command").toString();
                                switch (Command){
                                    case "WriteMSKBlocks": //Списание блоков спектра в таблице Блоки расход и spektr_out
                                        MskList = (HashMap)echo.get("List");
                                        ID = echo.get("ID").toString();
                                        bl = new Bloks(ID);
                                        HashMap temp = bl.Write_All(MskList);
                                        out.put("result", temp);
                                        break;
                                    case "TestMSKRQ": //Проверка статуса МСК и если блоков нет ее списание
                                        MskList = (HashMap)echo.get("List");
                                        HashMap temp_1 = MSK.RQ.MSK.test_MSK_RQ(MskList);
                                        out.put("result", temp_1);
                                        break;
                                    case "CloseCancel": //Отмена списания мск в базе RQ
                                        MskList = (HashMap)echo.get("List");
                                        HashMap temp_2 = MSK.RQ.MSK.cancel_close_MSK_RQ(MskList);
                                        out.put("result", temp_2);
                                        break;
                                    case "WriteBlocksCancel": //Отмена списания блоков спектра
                                        MskList = (HashMap)echo.get("List");
                                        ID = echo.get("ID").toString();
                                        bl = new Bloks(ID);
                                        bl.Delete_All(MskList);
                                        out.put("result", true);
                                        break;    
                                    default:    
                                        
                                      break;  
                                }
                                
                            }
                        }

                        OutputStream outstr = response.getOutputStream();
			ObjectOutputStream oos = new ObjectOutputStream(outstr);
			oos.writeObject(out);
			oos.flush();
			oos.close();
                       
		} catch (IOException | ClassNotFoundException e) {
			
		}
         finally {            
            
        }
    }

    // <editor-fold defaultstate="collapsed" desc="HttpServlet methods. Click on the + sign on the left to edit the code.">
    /**
     * Handles the HTTP <code>GET</code> method.
     *
     * @param request servlet request
     * @param response servlet response
     * @throws ServletException if a servlet-specific error occurs
     * @throws IOException if an I/O error occurs
     */
    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        processRequest(request, response);
    }

    /**
     * Handles the HTTP <code>POST</code> method.
     *
     * @param request servlet request
     * @param response servlet response
     * @throws ServletException if a servlet-specific error occurs
     * @throws IOException if an I/O error occurs
     */
    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        processRequest(request, response);
    }

    /**
     * Returns a short description of the servlet.
     *
     * @return a String containing servlet description
     */
    @Override
    public String getServletInfo() {
        return "Short description";
    }// </editor-fold>

}
