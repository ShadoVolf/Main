/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.service.DB.Servlet;

import Admin.DB.Write.SaveIntoBase;
import Admin.Servers.Servers;
import java.io.IOException;
import java.io.PrintWriter;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 *
 * @author dima
 */
public class DB_mySQL_SYNC_STOP extends HttpServlet {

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
        try (PrintWriter out = response.getWriter()) {
            /* TODO output your page here. You may use following sample code. */
            out.println("<!DOCTYPE html>");
            out.println("<html>");
            out.println("<head>");
            out.println("<title>Остановка синхронизации mySQL</title>");            
            out.println("</head>");
            out.println("<body>");
            out.println("<h1>Остановка синхронизации mySQL</h1>");
            Servers sr = new Servers();
            HashMap serv=sr.getMYSQLServers();
            HashMap ControlServer=(HashMap)serv.get("Control");
            HashMap Control=(HashMap)ControlServer.get("Server");
            // ДОБАВЛЕНО: фактическое расположение таблицы (регистр/БД) - раньше
            // при отсутствии slave_servers_list в БД control UpdatePR падал 1146
            Admin.DB.BDService.TableLocation loc=Admin.DB.BDService.resolveTableLocation("slave_servers_list", Control, null);
            if (loc==null){
                throw new SQLException("Управляющая таблица slave_servers_list не найдена на контрольном сервере "
                        +(Control==null||Control.get("IP")==null?"":Control.get("IP").toString()));
            }
            SaveIntoBase st = new SaveIntoBase("mySql",loc.table,loc.server);
            HashMap Data = new HashMap();
            Data.put("Sync", "Stop");
            Data.put("Work", "0");
            st.UpdatePR(null, Data,"control");
            out.println("<h1>Остановка синхронизации Выполнена</h1>");
            // ДОБАВЛЕНО (утечка потоков/CPU): как в DB_MSSQL_SYNC_STOP -
            // остановка репликации mySQL гасит таймеры серверов
            // (DB_SYNC_SERVER_Timer), иначе планировщики продолжали жить.
            Admin.DB.Sync.DB_SYNC_SERVER_Timer.shutdownAll();
            out.println("</body>");
            out.println("</html>");
        } catch (SQLException ex) {
            Logger.getLogger(DB_mySQL_SYNC_STOP.class.getName()).log(Level.SEVERE, null, ex);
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
