/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.programs.Servlet.Ajax;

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
import servlets.programs.programs;


/**
 *
 * @author dima
 */
public class getProgramID extends HttpServlet {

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
        ObjectOutputStream oos = null;
        try {
			response.setContentType("application/x-java-serialized-object");
			InputStream in = request.getInputStream();
			ObjectInputStream inputFromApplet = new ObjectInputStream(in);
			HashMap echo = (HashMap) inputFromApplet.readObject();
                        programs pr = new programs();
                        String  t =pr.getProgramID(echo);
                        //ПУСТАЯ строка вместо null: раньше при сбое БД
                        //(SQLException внутри getProgramID) сервлет закрывал
                        //соединение БЕЗ ответа - клиент видел «Unexpected end
                        //of file from server» и не мог отличить «нет
                        //регистрации» от «сервер завис»; старый клиент без
                        //таймаутов при этом мог висеть. Теперь клиент всегда
                        //получает объект: пустая строка = не зарегистрирован.
                        if (t == null){
                            t = "";
                        }
                        OutputStream outstr = response.getOutputStream();
			oos = new ObjectOutputStream(outstr);
			oos.writeObject(t);
			oos.flush();

		} catch (IOException e) {
            System.err.println("getProgramID: IO error - " + e);
		} catch (ClassNotFoundException e) {
            System.err.println("getProgramID: read error - " + e);
        } finally {
            if (oos != null){
                try { oos.close(); } catch (IOException ignore) { }
            }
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
