/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates.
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
import servlets.service.W2200Status;

/**
 * Приём состояния установки W2200 и её скриншотов от клиента JavaSync_New
 * (цикл ScreenShotSync, ветка web8-w2200-screens).
 *
 * Протокол как у WriteFile: HTTP POST, тело — java-сериализованный HashMap
 * (ContentType application/x-java-serialized-object). Внутри HashMap:
 *   - состояние камер (ключ Chambers, ArrayList<HashMap>) — пишется в
 *     таблицу w2200_status;
 *   - скриншот (ключ ScreenShot, byte[] PNG) — пишется на диск в
 *     папку W2200_screens КОРНЯ сервера (корня веб-приложения), в
 *     таблицу w2200_screens (метаданные) и последним текущим скрином —
 *     в НОВУЮ таблицу w2200_last_screen (название файла + картинка,
 *     PNG в MEDIUMBLOB — её же пишет напрямую в MySQL и клиент TCH2200,
 *     оба типа синхронизации; см. W2200Status.storeLastScreen);
 *     файл из корня сервера доступен по HTTP напрямую, без входа на
 *     портал (оттуда забирает бот RoketBot), а w2200Shot.jsp отдаёт
 *     скрины ИЗ ТАБЛИЦЫ, а не с сервера.
 * Ответ — сериализованный HashMap {Status: True/False, Message}
 * (клиент ждёт Status="True").
 */
public class UploadScreenShot extends HttpServlet {

    @Override
    public void init() throws ServletException {
        // Корень веб-приложения: сюда (папка W2200_screens) пишутся
        // скриншоты. Файлы из корня сервера Tomcat отдаёт по HTTP
        // напрямую (http://сервер:порт/W2200_screens/<имя>) БЕЗ входа
        // на портал — так последний скрин забирает бот RoketBot.
        // Запакованный WAR без распаковки -> getRealPath вернёт null ->
        // храним по прежней цепочке каталогов (servers_options).
        W2200Status.setWebappRoot(getServletContext().getRealPath("/"));
    }
    protected void processRequest(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        try {
            response.setContentType("application/x-java-serialized-object");
            InputStream in = request.getInputStream();
            ObjectInputStream inputFromApplet = new ObjectInputStream(in);
            HashMap echo = (HashMap) inputFromApplet.readObject();
            W2200Status w2200 = new W2200Status();
            HashMap t = w2200.receive(echo);
            OutputStream outstr = response.getOutputStream();
            ObjectOutputStream oos = new ObjectOutputStream(outstr);
            oos.writeObject(t);
            oos.flush();
            oos.close();
        } catch (IOException | ClassNotFoundException e) {
            // как в WriteFile: сетевые обрывы не пишем в журнал сервера
        }
    }

    // <editor-fold defaultstate="collapsed" desc="HttpServlet methods. Click the + sign on the left to edit the file.">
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
        return "W2200 status and screenshot upload (JavaSync_New ScreenShotSync)";
    }
    // </editor-fold>
}
