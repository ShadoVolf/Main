/*
 * To change this license header, choose License Headers in Project Properties.
 * and open the template in the editor.
 */
package servlets.SyncFiles.Ajax;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.HashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import servlets.SyncFiles.Files;

/**
 * Принимает файл от программы синхронизации (JavaSync2), записывает его в
 * архив / БД и возвращает HashMap с ключом "Status".
 *
 * Исправление ошибки клиента "SocketTimeoutException: Read timed out" при
 * корректно выполненной сервером операции:
 *  1. Результат вычисляется ДО записи ответа и сериализуется ЯВНО в byte[],
 *     чтобы тело HTTP-ответа было полностью сформировано до возврата из
 *     метода (иначе при закрытии соединения часть ответа могла теряться).
 *  2. Устанавливаются Content-Length и anti-cache заголовки.
 *  3. Ошибки больше не проглатываются молча — пишутся в лог сервера, а
 *     клиент получает валидный ответ Status=False вместо зависшего/пустого.
 *
 * @author dima
 */
public class WriteFile extends HttpServlet {

    private static final Logger LOG = Logger.getLogger("WriteFile");

    /**
     * Сериализует объект ответа в массив байт. Делается до начала отправки,
     * чтобы тело ответа было готово целиком и записывалось одним блоком.
     */
    private static byte[] serialize(Object o) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ObjectOutputStream oos = new ObjectOutputStream(bos);
        oos.writeObject(o);
        oos.flush();
        oos.close();
        return bos.toByteArray();
    }

    /** Отправляет готовый сериализованный ответ с корректным Content-Length. */
    private static void sendResponse(HttpServletResponse response, byte[] body)
            throws IOException {
        response.reset();
        response.setContentType("application/x-java-serialized-object");
        response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate");
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.getOutputStream().flush();
    }

    protected void processRequest(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        HashMap result = new HashMap();
        try {
            InputStream in = request.getInputStream();
            ObjectInputStream inputFromApplet = new ObjectInputStream(in);
            HashMap echo = (HashMap) inputFromApplet.readObject();
            Files ff = new Files();
            HashMap t = ff.WriteToDBSyncFiles(echo);
            if (t == null || !t.containsKey("Status")) {
                // Сервер отработал, но статус не вернул — отдаем явный False,
                // чтобы клиент повторил отправку на следующем цикле
                result.put("Status", "False");
                LOG.warning("WriteToDBSyncFiles не вернул Status для файла "
                        + (echo != null && echo.get("FileName") != null
                        ? echo.get("FileName").toString() : "?"));
                if (t != null) {
                    result.putAll(t);
                    result.put("Status", "False");
                }
            } else {
                result.putAll(t);
            }
        } catch (IOException | ClassNotFoundException e) {
            LOG.log(Level.SEVERE, "WriteFile: ошибка чтения/разбора запроса", e);
            result.clear();
            result.put("Status", "False");
            result.put("Error", e.getClass().getSimpleName() + ": " + e.getMessage());
        } catch (Exception e) {
            // Любая неожиданная ошибка — клиент должен получить валидный ответ,
            // а не ждать по таймауту
            LOG.log(Level.SEVERE, "WriteFile: внутренняя ошибка обработки", e);
            result.clear();
            result.put("Status", "False");
            result.put("Error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }

        // Ответ формируем ВСЕГДА, даже если обработка упала
        try {
            sendResponse(response, serialize(result));
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "WriteFile: не удалось отправить ответ клиенту", ex);
        }
    }

    // <editor-fold defaultstate="collapsed" desc="HttpServlet methods. Click on the + sign on the left to edit the code.">
    /**
     * Handles the HTTP <code>GET</code> method.
     */
    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        processRequest(request, response);
    }

    /**
     * Handles the HTTP <code>POST</code> method.
     */
    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        processRequest(request, response);
    }

    /**
     * Returns a short description of the servlet.
     */
    @Override
    public String getServletInfo() {
        return "WriteFile - запись файла синхронизации в архив и БД";
    }// </editor-fold>

}
