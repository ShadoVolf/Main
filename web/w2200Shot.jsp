<%--
  ============================================================================
  Отдача скриншота экрана установки W2200 (PNG) по его ID из w2200_screens.

  Параметры:
    ID      — номер записи в w2200_screens (обязательный);
    thumb=1 — уменьшенная копия для карточки галереи (ширина 600 px,
              без записи в кэш браузера).

  Файлы хранятся на диске: папка W2200_screens в КОРНЕ сервера (корне
  веб-приложения — оттуда Tomcat отдаёт их по HTTP напрямую, без входа);
  см. servlets.service.W2200Status.screensDirectory()/findScreenFile(),
  имя файла берётся из колонки FileName. Прежние места
  (SYNC_FILES_DIRECTORY/W2200_screens из servers_options) тоже
  просматриваются — старые скриншоты остаются доступны. Отдаётся как
  image/png (файлы пишет клиент PNG).

  Доступ: только авторизованные пользователи портала (сессия "loginuser",
  AccessLevel <= 10 — как на index.jsp). При отсутствии файла/записи —
  404 с кратким пояснением (поиск по всем местам, без входа файл
  доступен только из папки корня сервера — /W2200_screens/<имя>).
  ============================================================================
--%>
<%@page contentType="image/png;charset=UTF-8" pageEncoding="UTF-8"%>
<%@page import="Login.User"%>
<%@page import="servlets.service.GetElementsArray"%>
<%@page import="servlets.service.W2200Status"%>
<%@page import="java.util.HashMap"%>
<%@page import="java.util.ArrayList"%>
<%@page import="java.util.Vector"%>
<%@page import="java.io.File"%>
<%@page import="java.io.FileInputStream"%>
<%@page import="java.io.OutputStream"%>
<%@page import="java.awt.image.BufferedImage"%>
<%@page import="java.awt.Graphics2D"%>
<%@page import="java.awt.RenderingHints"%>
<%@page import="javax.imageio.ImageIO"%>
<%
    // ===== Авторизация =====
    User loginuser = (User) session.getAttribute("loginuser");
    boolean authOk = (loginuser != null && loginuser.getName() != null && loginuser.getAccessLevel() <= 10);
    if (!authOk){
        response.setStatus(401);
        response.setContentType("text/plain;charset=UTF-8");
        out.print("unauthorized");
        return;
    }

    String id = request.getParameter("ID");
    boolean thumb = "1".equals(request.getParameter("thumb"));
    if (id == null || id.trim().length() == 0 || !id.trim().matches("\\d+")){
        response.setStatus(404);
        response.setContentType("text/plain;charset=UTF-8");
        out.print("screenshot not found (bad ID)");
        return;
    }

    // Читаем запись из w2200_screens
    String fileName = "";
    try {
        GetElementsArray tc = new GetElementsArray("mySql", W2200Status.TABLE_SCREENS);
        Vector fields = new Vector();
        fields.addElement("ID");
        fields.addElement("FileName");
        HashMap usl = new HashMap();
        usl.put("ID", id.trim());
        // ВАЖНО: ключ "Sort" обязателен — GetElementsHashMap без него падает
        // NullPointerException (usl.get("Sort").toString()), запрос молча
        // ловится в catch и картинка отдаёт 404 (скрин не отображается)
        usl.put("Sort", "ID");
        Vector rows = tc.GetElementsHashMap(usl, fields, 0, 1);
        if (rows != null && !rows.isEmpty()){
            HashMap r = (HashMap) rows.get(0);
            fileName = r.get("FileName") == null ? "" : r.get("FileName").toString().trim();
        }
    } catch (Exception e) {
        // таблицы может не быть — ответим 404 ниже
    }
    if (fileName.length() == 0){
        response.setStatus(404);
        response.setContentType("text/plain;charset=UTF-8");
        out.print("screenshot not found");
        return;
    }

    // Имя без пути: защита от «..»; файл ищется во ВСЕХ местах хранения
    // (корень сервера + прежние каталоги — W2200Status.findScreenFile)
    String safeName = new File(fileName).getName();
    File png = W2200Status.findScreenFile(safeName);
    if (!png.exists() || !png.isFile()){
        response.setStatus(404);
        response.setContentType("text/plain;charset=UTF-8");
        out.print("screenshot file missing: " + safeName
                + " (searched: " + W2200Status.searchDirsText() + ")");
        return;
    }

    response.setHeader("Cache-Control", "no-store");
    if (!thumb){
        // Полный размер: отдаём байты с диска как есть
        response.setContentType("image/png");
        response.setContentLength((int) png.length());
        FileInputStream fis = new FileInputStream(png);
        OutputStream os = response.getOutputStream();
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) >= 0){
                os.write(buf, 0, n);
            }
        } finally {
            fis.close();
            os.flush();
        }
        return;
    }

    // Миниатюра (ширина 600): декодируем и масштабируем
    try {
        BufferedImage src = ImageIO.read(png);
        if (src == null){
            response.setStatus(404);
            response.setContentType("text/plain;charset=UTF-8");
            out.print("screenshot not decodable");
            return;
        }
        int w = Math.min(600, src.getWidth());
        int h = Math.max(1, (int) Math.round(src.getHeight() * (double) w / src.getWidth()));
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        } catch (Throwable ignore) { }
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        response.setContentType("image/png");
        OutputStream os = response.getOutputStream();
        ImageIO.write(dst, "png", os);
        os.flush();
    } catch (Throwable t) {
        response.setStatus(500);
        response.setContentType("text/plain;charset=UTF-8");
        out.print("thumbnail error: " + t);
    }
%>
