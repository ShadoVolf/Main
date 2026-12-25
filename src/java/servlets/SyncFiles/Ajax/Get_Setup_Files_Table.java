/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.SyncFiles.Ajax;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Vector;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import servlets.service.GetElementsArray;

/**
 *
 * @author dima
 */
public class Get_Setup_Files_Table extends HttpServlet {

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
      try {
			response.setContentType("application/x-java-serialized-object");	
			InputStream in = request.getInputStream();
			ObjectInputStream inputFromApplet = new ObjectInputStream(in);
			HashMap echo =  (HashMap)inputFromApplet.readObject();  
                        GetElementsArray tt= new GetElementsArray("mySql","Setup_Machine_Files");
                        Vector Fields= new Vector();
                        Fields.addElement("ID");
                        Fields.addElement("FileName");
                        Fields.addElement("Path");
                        Fields.addElement("MD5");
                        //Status/FileType/Size/Date — для страницы «Файлы
                        //набора» web-интерфейса клиента: видно, почему строка
                        //не скачивается автоматически (автоскачивание берёт
                        //только Status='3' и свой код FileType). Ответ
                        //обратно-совместим: прежние клиенты читают только
                        //свои ключи ID/FileName/Path/MD5
                        Fields.addElement("Status");
                        Fields.addElement("FileType");
                        Fields.addElement("Size");
                        Fields.addElement("Date");
                        Vector t=tt.GetElementsHashMap(echo, Fields,0,0);
                        OutputStream outstr = response.getOutputStream();
			ObjectOutputStream oos = new ObjectOutputStream(outstr);
			oos.writeObject(t);
			oos.flush();
			oos.close();

		} catch (Throwable ex) {
			//раньше пустые catch (IOException/ClassNotFoundException/
			//SQLException): исключение исчезало бесследно, ответ не
			//писался — клиент получал «сервер не ответил»/«строк: 0» и
			//молча не скачивал набор; теперь причина в журнале сервера
			//и в подробном логе клиента ([SETUP])
			ServletError.report("Get_Setup_Files_Table", ex, response);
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
