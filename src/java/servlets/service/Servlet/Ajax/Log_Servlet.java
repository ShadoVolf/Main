/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.service.Servlet.Ajax;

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
import servlets.service.Loging;
import servlets.service.MailBoxes;
import servlets.Options.NPK2ServerConstants;

/**
 *
 * @author dima
 */
public class Log_Servlet extends HttpServlet {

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
			HashMap echo = (HashMap) inputFromApplet.readObject();  
                        String t;
                        Loging log = new Loging();
                        //Сообщения от приложений: отправитель всегда не сервер.
                        //Если программа не передала FROM, подставляем адрес ящика
                        //установки app@домен, чтобы письмо шло в ящики app_*
                        //(см. Loging.LogMail), а не в серверные main_*
                        if (echo.get("FROM")==null || echo.get("FROM").toString().trim().isEmpty()){
                            echo.put("FROM", "app@"+MailBoxes.domain());
                        }
                        if (log.Log(echo) & log.LogMail(echo)){
                        t ="True";  
                        }
                        else {
                            t="False";
                        }
                        // Дублирование сообщения установки в Rocket.Chat
                        // (канал ПСИ, alert-сервер RoketBot): асинхронно, сбой
                        // доставки не влияет на запись журнала/почту. Именно
                        // через этот сервлет клиент JavaSync шлёт РАБОЧИЕ
                        // события (запуск/остановка, температура, Run Finished,
                        // предупреждения) - StateEvent для Start/Stop
                        // используется только частью клиентов.
                        servlets.service.AlertSender.sendLogMessage(echo);
                        OutputStream outstr = response.getOutputStream();
			ObjectOutputStream oos = new ObjectOutputStream(outstr);
			oos.writeObject(t);
			oos.flush();
			oos.close();
                       
		} catch (IOException e) {
			
		} catch (ClassNotFoundException e) {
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
