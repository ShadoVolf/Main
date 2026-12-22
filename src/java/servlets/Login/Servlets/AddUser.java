/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.Login.Servlets;

import servlets.Options.NPK2ServerConstants;
import java.io.IOException;
import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import servlets.Dispatcher;
import Login.User;
import Login.UserClass;

/**
 * Обработка формы регистрации (registration.jsp).
 *
 * До правки 2026-12-22:
 *  - параметры читались как Cp1251 (форма в UTF-8 писала кириллицу в базу
 *    мусором);
 *  - не было ни валидации, ни проверки дубликата логина — второй одинаковый
 *    «user» просто падал ошибкой INSERT на errorRegistration.jsp;
 *  - объект пользователя клался в ServletContext (application) — при двух
 *    параллельных регистрациях successRegistration.jsp показывал данные
 *    чужого человека.
 *
 * После правки: request.setCharacterEncoding("UTF-8") ДО чтения параметров,
 * проверка обязательных полей/длины/пароля >= 4 символов, дубликат логина
 * проверяется через таблицу «пользователи», при любой ошибке валидации —
 * forward обратно на registration.jsp с баннером errorMsg и заполненными
 * полями (request-атрибуты f_*), успех — forward на successRegistration.jsp
 * c reguser в request scope.
 */
public class AddUser extends Dispatcher {
    @Override
     public String getServletInfo(){
        return "Add user servlet";
    }

    /** Экранирование HTML при выводе значений в JSP (защита от XSS в баннере). */
    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<') b.append("&lt;");
            else if (c == '>') b.append("&gt;");
            else if (c == '&') b.append("&amp;");
            else if (c == '"') b.append("&quot;");
            else b.append(c);
        }
        return b.toString();
    }

    /**
     * Возврат на форму с сообщением об ошибке и заполненными полями.
     * @param field имя поля формы (подсветка) либо null
     */
    private void back(HttpServletRequest request, HttpServletResponse response,
                      String msg, String field)
            throws ServletException, IOException {
        request.setAttribute("errorMsg", esc(msg));
        request.setAttribute("errField", field);
        request.setAttribute("f_user", esc(request.getParameter("user")));
        request.setAttribute("f_email", esc(request.getParameter("email")));
        request.setAttribute("f_phone", esc(request.getParameter("phone")));
        request.setAttribute("f_Fname", esc(request.getParameter("Fname")));
        request.setAttribute("f_Nname", esc(request.getParameter("Nname")));
        request.setAttribute("f_Pname", esc(request.getParameter("Pname")));
        request.setAttribute("f_complex", esc(request.getParameter("complex")));
        request.setAttribute("f_otdel", esc(request.getParameter("otdel")));
        this.forward("/registration.jsp", request, response);
    }

    @Override
       public void doPost(HttpServletRequest request, HttpServletResponse response)
    throws ServletException, IOException {
           ServletContext ctx = getServletContext();
            request.setCharacterEncoding("UTF-8");
        if (request.getParameter("save")!=null){
               String user = request.getParameter("user");
               String password = request.getParameter("password");
               String email = request.getParameter("email");
               String phone = request.getParameter("phone");
               String name = request.getParameter("Nname");
               String Fname = request.getParameter("Fname");
               String Pname = request.getParameter("Pname");
               String complex = request.getParameter("complex");
               String otdel = request.getParameter("otdel");

               /* ===== серверная валидация (зеркало клиентской в registration.jsp) ===== */
               if (user == null || user.trim().length() == 0) {
                   back(request, response, "Укажите имя пользователя (логин).", "user");
                   return;
               }
               if (password == null || password.length() < 4) {
                   back(request, response, "Пароль обязателен и не короче 4 символов.", "password");
                   return;
               }
               if (email == null || email.trim().length() == 0 || email.indexOf('@') < 1) {
                   back(request, response, "Укажите корректный email (обязательно, с символом @).", "email");
                   return;
               }
               if (Fname == null || Fname.trim().length() == 0) {
                   back(request, response, "Укажите фамилию.", "Fname");
                   return;
               }
               if (name == null || name.trim().length() == 0) {
                   back(request, response, "Укажите имя.", "Nname");
                   return;
               }
               if (complex == null || complex.trim().length() == 0) {
                   back(request, response, "Укажите номер комплекса.", "complex");
                   return;
               }
               if (user.length() > 50 || password.length() > 64 || email.length() > 64
                       || phone != null && phone.length() > 20
                       || Fname.length() > 40 || name.length() > 40
                       || Pname != null && Pname.length() > 40
                       || complex.length() > 30 || otdel != null && otdel.length() > 40) {
                   back(request, response, "Одно из полей превышает допустимую длину.", null);
                   return;
               }

               /* ===== проверка дубликата логина ===== */
               UserClass t = new UserClass();
               if (t.loginExists(user.trim())) {
                   back(request, response, "Пользователь с именем «" + user.trim() + "» уже зарегистрирован. Выберите другой логин.", "user");
                   return;
               }

               User newUser = new User();
               newUser.setUser(user.trim());
               newUser.setPassword(password);
               newUser.setEmail(email.trim());
               newUser.setPhone(phone == null ? "" : phone.trim());
               newUser.setName(name.trim());
               newUser.setComplex(complex.trim());
               newUser.setOtdel(otdel == null ? "" : otdel.trim());
               newUser.setFName(Fname.trim());
               newUser.setPName(Pname == null ? "" : Pname.trim());
               newUser.setAccessLevel(Integer.parseInt(NPK2ServerConstants.USER_DEFAULT_ACCESS_LEVEL));
               boolean res = t.saveUser(newUser);
               if (res) {
                   /* Данные подтверждения — в request scope: успех одного
                      человека не должен показывать данные другого при
                      параллельных регистрациях. */
                   request.setAttribute("reguser", newUser);
            this.forward("/successRegistration.jsp", request, response);
        } else {
            this.forward("/errorRegistration.jsp", request, response);
        }
        } else if (request.getParameter("cancel")!=null){
               this.forward("/index.jsp", request, response);
    }
}

}
