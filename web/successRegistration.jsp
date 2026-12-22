<%--
  ============================================================================
  Подтверждение успешной регистрации (современный интерфейс, как login.jsp).

  Сервлет AddUser после успешной записи кладёт объект Login.User в request
  (атрибут "reguser") — страница показывает введённые данные из request,
  а не из application-bean (раньше jsp:useBean scope="application" показывал
  данные чужой параллельной регистрации).
  ============================================================================
--%>
<%@page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8"%>
<%@page import="Login.User"%>
<%
    User user = (User) request.getAttribute("reguser");
%>
<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<title>Регистрация завершена — Морион НПК-2</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  * { box-sizing: border-box; }
  html, body { height: 100%; }
  html, body { overflow-x: hidden; } /* декоративный круг ::after не порождает фантомный скролл */
  body {
    margin: 0;
    font-family: 'Manrope','Segoe UI',Arial,sans-serif;
    background: #0f172a;
    background-image:
      radial-gradient(1100px 500px at 15% -10%, rgba(14,116,144,.28), transparent 60%),
      radial-gradient(900px 500px at 110% 110%, rgba(2,132,199,.22), transparent 55%);
    color: #e2e8f0;
    display: flex; flex-direction: column; align-items: center; justify-content: center;
    min-height: 100vh; padding: 18px;
  }
  .card {
    width: 100%; max-width: 640px;
    background: #101a2e;
    border: 1px solid #22304d; border-radius: 18px;
    overflow: hidden;
    box-shadow: 0 24px 70px rgba(2,6,23,.65);
  }
  .head {
    padding: 30px 34px 24px;
    background: linear-gradient(160deg, #0c2a3f 0%, #0e4266 55%, #075985 100%);
    position: relative; overflow: hidden;
  }
  .head::after {
    content: ""; position: absolute; right: -70px; bottom: -70px;
    width: 240px; height: 240px; border-radius: 50%;
    background: radial-gradient(circle, rgba(125,211,252,.16), transparent 70%);
  }
  .ok-ico {
    width: 52px; height: 52px; border-radius: 14px;
    background: rgba(52,211,153,.18);
    border: 1px solid rgba(52,211,153,.45);
    display: flex; align-items: center; justify-content: center;
    color: #34d399; margin-bottom: 14px;
  }
  .head h1 { margin: 0; font-size: 22px; line-height: 1.3; color: #fff; font-weight: 700; }
  .head p { margin: 8px 0 0; font-size: 13.5px; line-height: 1.55; color: #bfe3f7; }
  .body { padding: 26px 34px 28px; }
  .row { display: grid; grid-template-columns: 170px 1fr; gap: 8px 14px; font-size: 14px; }
  .row .k { color: #9fb2cc; font-weight: 600; font-size: 11.5px; text-transform: uppercase; letter-spacing: .4px; align-self: center; }
  .row .v { color: #e2e8f0; }
  .note {
    margin-top: 18px;
    background: #0c2a3f; border: 1px solid #155e75; border-radius: 12px;
    padding: 12px 14px; font-size: 12.5px; color: #bfe3f7; line-height: 1.55;
  }
  .row-actions { display: flex; gap: 10px; margin-top: 22px; }
  .btn {
    flex: 1; padding: 12px 14px; border: none; border-radius: 10px;
    font-size: 14px; font-weight: 700; font-family: inherit; cursor: pointer;
    text-align: center; text-decoration: none; display: inline-flex;
    align-items: center; justify-content: center;
    transition: filter .15s, transform .05s;
  }
  .btn:active { transform: translateY(1px); }
  .btn-primary { background: linear-gradient(135deg, #2563eb, #1d4ed8); color: #fff; }
  .btn-primary:hover { filter: brightness(1.12); }
  .btn-ghost { background: #16233c; color: #c7d6ec; border: 1px solid #2a3a5c; }
  .btn-ghost:hover { background: #1c2c4a; color: #fff; }
  @media (max-width: 560px) {
    .head { padding: 24px 22px 20px; }
    .body { padding: 20px 22px 22px; }
    .row { grid-template-columns: 1fr; gap: 2px 0; }
    .row .v { margin-bottom: 8px; }
  }
  @media (prefers-reduced-motion: reduce) { * { transition: none !important; } }
</style>
</head>
<body>
<div class="card">
  <div class="head">
    <div class="ok-ico">
      <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"/></svg>
    </div>
    <h1>Регистрация успешно завершена</h1>
    <p>Учётная запись создана. Проверьте данные — при ошибке обратитесь к администратору.</p>
  </div>
  <div class="body">
    <div class="row">
      <div class="k">Пользователь</div>      <div class="v"><%= user != null && user.getUser() != null ? user.getUser() : "" %></div>
      <div class="k">ФИО</div>              <div class="v"><%= user != null ? ((user.getFName() == null ? "" : user.getFName()) + " " + (user.getName() == null ? "" : user.getName()) + " " + (user.getPName() == null ? "" : user.getPName())).trim() : "" %></div>
      <div class="k">Email</div>            <div class="v"><%= user != null && user.getEmail() != null ? user.getEmail() : "" %></div>
      <div class="k">Телефон</div>          <div class="v"><%= user != null && user.getPhone() != null ? user.getPhone() : "" %></div>
      <div class="k">Комплекс</div>         <div class="v"><%= user != null && user.getComplex() != null ? user.getComplex() : "" %></div>
      <div class="k">Отдел</div>            <div class="v"><%= user != null && user.getOtdel() != null ? user.getOtdel() : "" %></div>
      <div class="k">Уровень допуска</div>  <div class="v">Гость<%= user != null ? " (" + user.getAccessLevel() + ")" : "" %></div>
    </div>
    <div class="note">Для изменения уровня доступа обратитесь к администратору портала. Пароль передаётся и хранится в системе без хеширования — после первого входа рекомендуем сменить его через администратора.</div>
    <div class="row-actions">
      <a class="btn btn-primary" href="login.jsp">Войти в систему</a>
      <a class="btn btn-ghost" href="index.jsp">На главную</a>
    </div>
  </div>
</div>
</body>
</html>
