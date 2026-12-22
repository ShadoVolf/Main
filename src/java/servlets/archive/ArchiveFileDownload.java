/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.archive;

import Admin.Servers.Servers;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import servlets.Options.NPK2ServerConstants;
import servlets.service.LogError;

/**
 * Выдача файла из файлового архива (таблица archive_files) с автовосстановлением.
 *
 * Файл физически отсутствует на текущем сервере приложений (не дошла рассылка
 * WriteArhiveFile, файл удалён, замена диска) - в этом случае сервлет обращается
 * по той же ссылке (http://IP:Port/Main/ArchiveFileDownload?Name=..&Path=..&remote=1)
 * к другим серверам приложений из ServerList (Type='Aplication', Online=1).
 * Найденный файл скачивается в нужную папку локального архива
 * (SYNC_FILES_ACHIVE_DIRECTORY\папка, та же схема, что у
 * Utils.FilesUtils.WriteToAchive) и отдаётся пользователю; последующие запросы
 * находят файл уже на текущем сервере.
 *
 * Параметры запроса:
 *   Name   - имя файла (колонка Name таблицы archive_files, например 123-456-01.12.26_10-15-00.zip)
 *   Path   - папка файла (колонка Path таблицы archive_files, например //Archive//W2200-1);
 *            служебный корень Archive не входит в физический путь и отбрасывается
 *   remote - признак запроса сервер-серверу: выдавать только локальный файл,
 *            без обращения к другим серверам (защита от зацикливания запросов)
 *
 * @author НПК-2
 */
public class ArchiveFileDownload extends HttpServlet {

    /** Имя файла (колонка Name таблицы archive_files) */
    private static final String PARAM_NAME = "Name";
    /** Папка файла (колонка Path таблицы archive_files) */
    private static final String PARAM_PATH = "Path";
    /** Признак запроса сервер-серверу: только локальная выдача файла */
    private static final String PARAM_REMOTE = "remote";
    /** Ключ директории архива в servers_options (см. Utils.FilesUtils.WriteToAchive) */
    private static final String ARCHIVE_DIRECTORY_KEY = "SYNC_FILES_ACHIVE_DIRECTORY";
    /** Путь приложения на серверах приложений (как в Admin.Send.Connect) */
    private static final String CONTEXT_PATH = "/Main/";
    /** Имя сервлета на других серверах приложений (тот же маппинг, что и в web.xml) */
    private static final String SERVLET_NAME = "ArchiveFileDownload";
    /** Тип серверов, у которых запрашивается отсутствующий файл */
    private static final String SERVER_TYPE = "Aplication";
    /** Таймаут соединения с другим сервером приложений, мс */
    private static final int CONNECT_TIMEOUT = 10000;
    /** Таймаут чтения файла с другого сервера приложений, мс */
    private static final int READ_TIMEOUT = 120000;
    /** Буфер копирования потока */
    private static final int BUFFER = 65536;
    /** Максимальная длина имени файла */
    private static final int MAX_NAME_LENGTH = 128;
    /** Максимальная глубина папки внутри директории архива */
    private static final int MAX_FOLDER_DEPTH = 4;

    /**
     * Processes requests for both HTTP <code>GET</code> and <code>POST</code> methods.
     *
     * @param request servlet request
     * @param response servlet response
     * @throws ServletException if a servlet-specific error occurs
     * @throws IOException if an I/O error occurs
     */
    protected void processRequest(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        String name = request.getParameter(PARAM_NAME);
        String path = request.getParameter(PARAM_PATH);
        boolean remote = request.getParameter(PARAM_REMOTE) != null;

        String fileName = safeFileName(name);
        String folder = safeFolderPath(path);
        if (fileName == null || folder == null) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Некорректное имя файла или папка файлового архива");
            return;
        }

        String archiveRoot = getArchiveRoot();
        if (archiveRoot == null) {
            logMail("Файловый архив: не задана директория архива (" + ARCHIVE_DIRECTORY_KEY
                    + ") в servers_options для текущего сервера, выдача файла " + fileName + " невозможна");
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            return;
        }

        File localFile = new File(new File(archiveRoot, folder), fileName);

        /* 1. Файл физически есть на текущем сервере - сразу отдаём пользователю */
        if (localFile.isFile()) {
            serveFile(localFile, fileName, response);
            return;
        }

        /* 2. Запрос сервер-серверу: только локальная выдача, без обращения к другим серверам */
        if (remote) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        /* 3. Файла нет - обращаемся по той же ссылке к другим серверам приложений из ServerList */
        File restored = restoreFromServers(localFile, folder, fileName);
        if (restored != null) {
            serveFile(restored, fileName, response);
        } else {
            logMail("Файловый архив: файл " + fileName + " (папка " + folder
                    + ") не найден на текущем сервере и на других серверах приложений (ServerList)");
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    /**
     * Обходит серверы приложений из ServerList (Type='Aplication', Online=1),
     * кроме текущего, и скачивает файл с первого сервера, на котором он есть.
     *
     * @param localFile целевой файл в папке локального архива
     * @param folder папка файла (для ссылки на другие серверы)
     * @param fileName имя файла (для ссылки на другие серверы)
     * @return файл на локальном диске или null, если файл не найден ни на одном сервере
     */
    private File restoreFromServers(File localFile, String folder, String fileName) {
        int ownID = 0;
        try {
            ownID = new Servers().getServerID();
        } catch (Exception ex) {
            /* ID текущего сервера не определён (ServerList/hostname) - обращаемся ко всем серверам:
               зацикливание исключено параметром remote */
            Logger.getLogger(ArchiveFileDownload.class.getName()).log(Level.WARNING,
                    "Не определён ID текущего сервера, файл " + fileName + " запрашивается у всех серверов приложений", ex);
        }
        ArrayList serverList;
        try {
            serverList = Servers.listServers(SERVER_TYPE);
        } catch (Exception ex) {
            logDB("Файловый архив: ошибка получения списка серверов типа " + SERVER_TYPE + ": " + ex);
            return null;
        }
        for (Object server : serverList) {
            HashMap serverMap = (HashMap) server;
            String id = valueOf(serverMap.get("ID"));
            String ip = valueOf(serverMap.get("IP"));
            String port = valueOf(serverMap.get("Port"));
            if (id.length() == 0 || ip.length() == 0 || port.length() == 0) {
                continue;
            }
            /* Свой сервер пропускаем - локальный файл уже искали */
            if (ownID > 0 && id.equals(String.valueOf(ownID))) {
                continue;
            }
            try {
                File restored = downloadFromServer(ip, port, localFile, folder, fileName);
                if (restored != null) {
                    logDB("Файловый архив: файл " + fileName + " (папка " + folder
                            + ") восстановлен с сервера приложений #" + id + " (" + ip + ":" + port + ")");
                    return restored;
                }
            } catch (Exception ex) {
                /* Сервер недоступен или вернул ошибку - пишем в журнал и пробуем следующий */
                logDB("Файловый архив: ошибка скачивания файла " + fileName + " с сервера приложений "
                        + ip + ":" + port + ": " + ex);
            }
        }
        return null;
    }

    /**
     * Скачивает файл с другого сервера приложений в папку локального архива.
     * Файл пишется во временный файл и переименовывается после полной загрузки,
     * чтобы при обрыве соединения в архиве не остался частично загруженный файл.
     *
     * @return файл на локальном диске или null, если файла на сервере нет
     */
    private File downloadFromServer(String ip, String port, File localFile, String folder, String fileName)
            throws IOException {
        String query = PARAM_NAME + "=" + encode(fileName) + "&" + PARAM_PATH + "=" + encode(folder)
                + "&" + PARAM_REMOTE + "=1";
        URL url = new URL("http", ip, Integer.parseInt(port), CONTEXT_PATH + SERVLET_NAME + "?" + query);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(CONNECT_TIMEOUT);
        connection.setReadTimeout(READ_TIMEOUT);
        connection.setUseCaches(false);
        try {
            int code = connection.getResponseCode();
            /* 404 - файла на сервере нет (или сервлет ещё не развёрнут), пробуем следующий сервер */
            if (code != HttpURLConnection.HTTP_OK) {
                return null;
            }
            /* Страховка от контейнера, вернувшего 200 с html-страницей вместо файла */
            String contentType = connection.getContentType();
            if (contentType != null && contentType.toLowerCase().contains("text/html")) {
                return null;
            }
            InputStream in = new BufferedInputStream(connection.getInputStream(), BUFFER);
            File dir = localFile.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            File tempFile = new File(dir, fileName + ".restore" + System.nanoTime());
            OutputStream out = null;
            try {
                out = new BufferedOutputStream(new FileOutputStream(tempFile), BUFFER);
                byte[] buffer = new byte[BUFFER];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    out.write(buffer, 0, count);
                }
                out.flush();
            } finally {
                if (out != null) {
                    try {
                        out.close();
                    } catch (IOException ignored) { }
                }
                try {
                    in.close();
                } catch (IOException ignored) { }
            }
            /* Полный файл получен - сохраняем под окончательным именем */
            if (localFile.exists()) {
                /* файл уже восстановлен параллельным запросом */
                tempFile.delete();
            } else if (!tempFile.renameTo(localFile)) {
                /* переименование не прошло (блокировка файла) - отдаём временный файл,
                   повторная попытка восстановления выполнится следующим запросом */
                logDB("Файловый архив: не удалось переименовать " + tempFile.getName() + " в " + fileName
                        + ", файл отдан из временной копии");
                return tempFile;
            }
            return localFile.isFile() ? localFile : tempFile;
        } finally {
            connection.disconnect();
        }
    }

    /**
     * Отдаёт файл пользователю как вложение (attachment).
     *
     * @param file файл на локальном диске
     * @param fileName имя файла в заголовке Content-Disposition
     * @param response ответ пользователю
     * @throws IOException при ошибке чтения файла или записи ответа
     */
    private void serveFile(File file, String fileName, HttpServletResponse response) throws IOException {
        String contentType = fileName.toLowerCase().endsWith(".zip") ? "application/zip" : "application/octet-stream";
        response.setContentType(contentType);
        response.setHeader("Content-Disposition", "attachment; filename=\"" + fileName + "\"");
        response.setHeader("Content-Length", String.valueOf(file.length()));
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            OutputStream out = response.getOutputStream();
            byte[] buffer = new byte[BUFFER];
            int count;
            while ((count = in.read(buffer)) != -1) {
                out.write(buffer, 0, count);
            }
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) { }
            }
        }
    }

    /**
     * Директория файлового архива текущего сервера (servers_options,
     * ключ SYNC_FILES_ACHIVE_DIRECTORY).
     *
     * @return директория архива или null, если не настроена
     */
    private String getArchiveRoot() {
        try {
            HashMap directories = NPK2ServerConstants.get_SERVER_DIRECTORY();
            if (directories != null) {
                Object root = directories.get(ARCHIVE_DIRECTORY_KEY);
                if (root != null && root.toString().trim().length() > 0) {
                    return root.toString().trim();
                }
            }
        } catch (Exception ex) {
            Logger.getLogger(ArchiveFileDownload.class.getName()).log(Level.WARNING,
                    "Ошибка чтения директорий сервера (servers_options)", ex);
        }
        return null;
    }

    /**
     * Проверяет имя файла из запроса: имя без пути, без "..",
     * только печатные символы, длина не более MAX_NAME_LENGTH.
     *
     * @return проверенное имя файла или null при некорректном значении
     */
    private String safeFileName(String value) {
        if (value == null) {
            return null;
        }
        String name = value.trim();
        if (name.length() == 0 || name.length() > MAX_NAME_LENGTH) {
            return null;
        }
        if (name.contains("..")) {
            return null;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|' || c < 32) {
                return null;
            }
        }
        return name;
    }

    /**
     * Преобразует папку файла из колонки Path таблицы archive_files
     * (//Archive//папка) в относительный путь внутри директории архива:
     * файлы хранятся в SYNC_FILES_ACHIVE_DIRECTORY\папка (см. FilesUtils.WriteToAchive,
     * CompressFile: Directory = папка, Path = "//Archive//"+папка).
     * Служебный корень Archive отбрасывается, каждая часть пути проверяется.
     *
     * @return относительная папка ("" для корня архива) или null при некорректном значении
     */
    private String safeFolderPath(String value) {
        if (value == null || value.trim().length() == 0) {
            return "";
        }
        String path = value.trim().replace('\\', '/');
        ArrayList parts = new ArrayList();
        for (String part : path.split("/")) {
            String p = part.trim();
            if (p.length() > 0) {
                parts.add(p);
            }
        }
        if (!parts.isEmpty() && "archive".equalsIgnoreCase(parts.get(0).toString())) {
            parts.remove(0);
        }
        if (parts.size() > MAX_FOLDER_DEPTH) {
            return null;
        }
        for (Object part : parts) {
            String p = part.toString();
            if (p.equals(".") || p.contains("..")) {
                return null;
            }
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|' || c < 32) {
                    return null;
                }
            }
        }
        StringBuilder result = new StringBuilder();
        for (Object part : parts) {
            if (result.length() > 0) {
                result.append(File.separatorChar);
            }
            result.append(part.toString());
        }
        return result.toString();
    }

    /**
     * Кодирует значение параметра ссылки (UTF-8 поддерживается любой JVM).
     */
    private String encode(String value) throws IOException {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException ex) {
            throw new IOException(ex);
        }
    }

    /**
     * Строковое значение поля записи ServerList (null -> "").
     */
    private String valueOf(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    /**
     * Запись сообщения в журнал ErrorLog (таблица ErrorLog).
     */
    private void logDB(String message) {
        try {
            new LogError().ErrorLog(message);
        } catch (Exception ignored) { }
    }

    /**
     * Запись сообщения в журнал ErrorLog и письмо администратору (LogError.ErrorMail).
     */
    private void logMail(String message) {
        try {
            LogError log = new LogError();
            log.ErrorLog(message);
            log.ErrorMail(message);
        } catch (Exception ignored) { }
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
        return "Выдача файла из файлового архива с автовосстановлением с других серверов приложений (ServerList)";
    }// </editor-fold>
}
