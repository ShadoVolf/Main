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
import java.util.Vector;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import servlets.SyncFiles.Files;
import servlets.service.SyncLog;

/**
 *
 * @author dima
 */
public class isNew extends HttpServlet {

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
         ObjectInputStream inputFromApplet = null;
         try {
                        SyncLog.info("isNew: запрос от клиента " + request.getRemoteAddr()
                                + ":" + request.getRemotePort()
                                + ", Content-Type=" + request.getContentType()
                                + ", Content-Length=" + request.getContentLength());
                        response.setContentType("application/x-java-serialized-object");
                        InputStream in = request.getInputStream();
                        inputFromApplet = new ObjectInputStream(in);
                        Object obj = inputFromApplet.readObject();
                        Vector echo = (Vector) obj;
                        SyncLog.info("isNew: принято объектов для проверки: "
                                + (echo == null ? "null" : String.valueOf(echo.size())));
                        Files ff = new Files();
                        Vector t=ff.testFiles(echo);
                        OutputStream outstr = response.getOutputStream();
                        ObjectOutputStream oos = new ObjectOutputStream(outstr);
                        oos.writeObject(t);
                        oos.flush();
                        oos.close();
                        SyncLog.info("isNew: ответ клиенту отправлен, записей в ответе: " + t.size());

                } catch (ClassCastException e) {
                    // Клиент прислал объект неожиданной структуры - отвечаем 400 вместо 500/NPE
                    SyncLog.severe("isNew: клиент прислал данные неожиданной структуры ("
                            + e.getMessage() + "), запрос отклонён", e);
                    writeError(request, response, 400, "Bad request data");
                } catch (IOException e) {
                    // Обрыв соединения/повреждённый поток - пишем в лог, не роняем сервлет
                    SyncLog.severe("isNew: IO ошибка при обмене с клиентом "
                            + request.getRemoteAddr() + ": " + e, e);
                } catch (ClassNotFoundException e) {
                    SyncLog.severe("isNew: не удалось десериализовать данные клиента (класс не найден): "
                            + e, e);
                    writeError(request, response, 400, "Cannot deserialize request");
                } catch (Throwable e) {
                    // Любая непредвиденная ошибка логируется и преобразуется в корректный HTTP-ответ,
                    // чтобы на клиенте был понятный код ошибки вместо голого 500 без деталей
                    SyncLog.severe("isNew: необработанная ошибка сервера при проверке файлов: " + e, e);
                    writeError(request, response, 500, "Internal server error");
                }
         finally {
             if (inputFromApplet != null) {
                 try { inputFromApplet.close(); } catch (IOException ignore) {}
             }
        }
    }

    /** Отправляет клиенту короткий текстовый ответ с HTTP-кодом ошибки. */
    private void writeError(HttpServletRequest request, HttpServletResponse response,
            int code, String message) {
        try {
            if (!response.isCommitted()) {
                response.reset();
                response.setContentType("text/plain; charset=UTF-8");
                response.sendError(code, message);
            }
        } catch (Exception ex) {
            SyncLog.warn("isNew: не удалось отправить клиенту ошибку '" + message + "': " + ex);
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
