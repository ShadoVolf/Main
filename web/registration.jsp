<%--
  ============================================================================
  Форма регистрации посетителей портала НПК-2 (современный интерфейс).

  Дизайн повторяет login.jsp (тёмная карточка, Manrope, синие акценты),
  данные отправляет те же, что и старая форма 2012 года:
    POST "user", "password", "email", "phone",
         "Fname"/"Nname"/"Pname", "complex", "otdel", кнопка name="save"
      -> /AddUser -> successRegistration.jsp | errorRegistration.jsp
  Дополнительно:
    - при возврате с ошибкой сервлет кладёт в request атрибуты
      "errorMsg"/"errField" (см. AddUser) и делает forward на registration.jsp —
      сообщение показывается в баннере над формой, введённые значения
      сохраняются в полях (request-атрибуты "f_user" и т.п.);
    - простая клиентская проверка перед отправкой (совпадает с серверной).
  ============================================================================
--%>
<%@page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8"%>
<%
    /* ===== Данные возврата после серверной валидации (request-scope) ===== */
    String errorMsg = (String) request.getAttribute("errorMsg");
    String errField = (String) request.getAttribute("errField");
    String fUser    = (String) request.getAttribute("f_user");
    String fEmail   = (String) request.getAttribute("f_email");
    String fPhone   = (String) request.getAttribute("f_phone");
    String fFname   = (String) request.getAttribute("f_Fname");
    String fNname   = (String) request.getAttribute("f_Nname");
    String fPname   = (String) request.getAttribute("f_Pname");
    String fComplex = (String) request.getAttribute("f_complex");
    String fOtdel   = (String) request.getAttribute("f_otdel");
%>
<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<title>Регистрация — Морион НПК-2</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  * { box-sizing: border-box; }
  html, body { height: 100%; }
  /* Фантомный горизонтальный скролл на узких экранах: декоративный круг
     .brand::after (right:-70px) при overflow:hidden на .brand всё равно
     расширяет scrollWidth страницы. Лечится скрытием горизонтального
     переполнения на html/body. */
  html, body { overflow-x: hidden; }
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
    width: 100%; max-width: 920px;
    display: grid; grid-template-columns: 1.05fr 1fr;
    background: #101a2e;
    border: 1px solid #22304d; border-radius: 18px;
    overflow: hidden;
    box-shadow: 0 24px 70px rgba(2,6,23,.65);
  }
  /* ---------- левая панель ---------- */
  .brand {
    padding: 34px 34px 26px;
    background: linear-gradient(160deg, #0c2a3f 0%, #0e4266 55%, #075985 100%);
    display: flex; flex-direction: column; gap: 14px;
    position: relative; overflow: hidden;
  }
  .brand::after {
    content: ""; position: absolute; right: -70px; bottom: -70px;
    width: 240px; height: 240px; border-radius: 50%;
    background: radial-gradient(circle, rgba(125,211,252,.16), transparent 70%);
  }
  .logo { display: flex; align-items: center; gap: 12px; }
  .logo .mark {
    width: 44px; height: 44px; border-radius: 12px; flex: none;
    background: linear-gradient(135deg, #38bdf8, #0369a1);
    display: flex; align-items: center; justify-content: center;
    box-shadow: 0 8px 22px rgba(56,189,248,.35);
  }
  .logo .t1 { font-size: 17px; font-weight: 700; color: #fff; letter-spacing: .3px; }
  .logo .t2 { font-size: 11.5px; color: #a5d8f3; margin-top: 1px; }
  .brand h1 { margin: 16px 0 0; font-size: 24px; line-height: 1.25; color: #fff; font-weight: 700; }
  .brand p { margin: 0; font-size: 13.5px; line-height: 1.55; color: #bfe3f7; }
  .feats { margin: auto 0 0; padding-top: 18px; display: grid; gap: 8px; }
  .feat { display: flex; align-items: center; gap: 9px; font-size: 12.5px; color: #cfeaf9; }
  .feat svg { flex: none; color: #7dd3fc; }
  .brand .foot { margin-top: 16px; font-size: 11px; color: #7ea8c4; }
  /* ---------- правая панель ---------- */
  .panel { padding: 30px 34px 26px; display: flex; flex-direction: column; }
  .panel h2 { margin: 0 0 4px; font-size: 19px; color: #fff; }
  .panel .sub { font-size: 12.5px; color: #8fa3bf; margin-bottom: 16px; }
  form { display: flex; flex-direction: column; gap: 12px; }
  .field label { display: block; font-size: 11.5px; font-weight: 600; color: #9fb2cc; margin: 0 0 6px 2px; text-transform: uppercase; letter-spacing: .4px; }
  input[type="password"], input[type="text"], input[type="email"] {
    width: 100%; padding: 11px 13px;
    background: #0c1526; color: #e2e8f0;
    border: 1px solid #2a3a5c; border-radius: 10px;
    font-size: 14px; font-family: inherit;
    outline: none; transition: border-color .15s, box-shadow .15s;
  }
  input:focus { border-color: #38bdf8; box-shadow: 0 0 0 3px rgba(56,189,248,.16); }
  .grid { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
  .pass-wrap { position: relative; }
  .pass-wrap .eye {
    position: absolute; right: 6px; top: 50%; transform: translateY(-50%);
    background: none; border: none; color: #7d93b4; cursor: pointer;
    padding: 7px; border-radius: 8px; display: flex;
  }
  .pass-wrap .eye:hover { color: #cfe0f5; }
  .row { display: flex; gap: 10px; margin-top: 4px; }
  .btn {
    flex: 1; padding: 12px 14px; border: none; border-radius: 10px;
    font-size: 14px; font-weight: 700; font-family: inherit; cursor: pointer;
    transition: filter .15s, transform .05s;
  }
  .btn:active { transform: translateY(1px); }
  .btn-primary { background: linear-gradient(135deg, #2563eb, #1d4ed8); color: #fff; }
  .btn-primary:hover { filter: brightness(1.12); }
  .btn-ghost { background: #16233c; color: #c7d6ec; border: 1px solid #2a3a5c; }
  .btn-ghost:hover { background: #1c2c4a; color: #fff; }
  .hint { font-size: 11.5px; color: #7488a6; line-height: 1.5; margin-top: 2px; }
  .err {
    background: #451a1a; border: 1px solid #b91c1c; color: #fecaca;
    border-radius: 10px; padding: 10px 13px; font-size: 12.5px; margin-bottom: 4px;
  }
  .links { margin-top: auto; padding-top: 18px; display: flex; flex-wrap: wrap; gap: 16px; border-top: 1px solid #1d2a44; }
  .links a { color: #7dd3fc; font-size: 12.5px; text-decoration: none; display: inline-flex; align-items: center; gap: 6px; }
  .links a:hover { text-decoration: underline; }
  input.invalid { border-color: #b91c1c; }
  .req { color: #f87171; }
  @media (max-width: 760px) {
    .card { grid-template-columns: 1fr; max-width: 460px; }
    .brand { padding: 24px 24px 20px; gap: 10px; }
    .brand h1 { font-size: 20px; margin-top: 8px; }
    .feats { display: none; }
    .panel { padding: 22px 22px 20px; }
    .grid { grid-template-columns: 1fr; }
  }
  @media (prefers-reduced-motion: reduce) { * { transition: none !important; } }
</style>
</head>
<body>
<div class="card">
  <div class="brand">
    <div class="logo">
      <div class="mark">
        <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="#062a44" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="3"/><path d="M12 2v4M12 18v4M2 12h4M18 12h4M4.9 4.9l2.8 2.8M16.3 16.3l2.8 2.8M19.1 4.9l-2.8 2.8M7.7 16.3l-2.8 2.8"/></svg>
      </div>
      <div>
        <div class="t1">Морион &laquo;НПК-2&raquo;</div>
        <div class="t2">Портал управления производством</div>
      </div>
    </div>
    <h1>Регистрация посетителя</h1>
    <p>Заполните короткую форму — учётная запись создаётся с уровнем доступа &laquo;Гость&raquo;, права выдаёт администратор после проверки.</p>
    <div class="feats">
      <div class="feat"><svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"/></svg>Журнал испытаний и МСК</div>
      <div class="feat"><svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"/></svg>Контроль синхронизации MySQL / MSSQL</div>
      <div class="feat"><svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"/></svg>Архив ZIP-файлов с установок</div>
    </div>
    <div class="foot">&copy; НПК-2, предприятие &laquo;Морион&raquo;</div>
  </div>
  <div class="panel">
    <h2>Новая учётная запись</h2>
    <div class="sub">Все поля обязательны, кроме телефона, отчества и отдела</div>
    <% if (errorMsg != null && errorMsg.length() > 0) { %>
    <div class="err"><%= errorMsg %></div>
    <% } %>

    <form action="AddUser" method="post" id="regForm" autocomplete="on">
      <div class="field">
        <label for="user">Пользователь <span class="req">*</span></label>
        <input type="text" name="user" id="user" maxlength="50" placeholder="Логин для входа" required
               value="<%= fUser == null ? "" : fUser %>" <%= "user".equals(errField) ? "class=\"invalid\"" : "" %>>
      </div>
      <div class="field">
        <label for="password">Пароль <span class="req">*</span></label>
        <div class="pass-wrap">
          <input type="password" name="password" id="password" maxlength="64" placeholder="Не менее 4 символов" autocomplete="new-password" required>
          <button class="eye" type="button" id="eye" title="Показать пароль" aria-label="Показать или скрыть пароль">
            <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7z"/><circle cx="12" cy="12" r="3"/></svg>
          </button>
        </div>
      </div>
      <div class="field">
        <label for="email">Email <span class="req">*</span></label>
        <input type="email" name="email" id="email" maxlength="64" placeholder="user@morion.ru" required
               value="<%= fEmail == null ? "" : fEmail %>" <%= "email".equals(errField) ? "class=\"invalid\"" : "" %>>
      </div>
      <div class="field">
        <label for="phone">Телефон</label>
        <input type="text" name="phone" id="phone" maxlength="20" placeholder="+7 (___) ___-__-__"
               value="<%= fPhone == null ? "" : fPhone %>" <%= "phone".equals(errField) ? "class=\"invalid\"" : "" %>>
      </div>
      <div class="grid">
        <div class="field">
          <label for="Fname">Фамилия <span class="req">*</span></label>
          <input type="text" name="Fname" id="Fname" maxlength="40" placeholder="Иванов" required
                 value="<%= fFname == null ? "" : fFname %>" <%= "Fname".equals(errField) ? "class=\"invalid\"" : "" %>>
        </div>
        <div class="field">
          <label for="Nname">Имя <span class="req">*</span></label>
          <input type="text" name="Nname" id="Nname" maxlength="40" placeholder="Иван" required
                 value="<%= fNname == null ? "" : fNname %>" <%= "Nname".equals(errField) ? "class=\"invalid\"" : "" %>>
        </div>
      </div>
      <div class="grid">
        <div class="field">
          <label for="Pname">Отчество</label>
          <input type="text" name="Pname" id="Pname" maxlength="40" placeholder="Иванович"
                 value="<%= fPname == null ? "" : fPname %>" <%= "Pname".equals(errField) ? "class=\"invalid\"" : "" %>>
        </div>
        <div class="field">
          <label for="complex">Комплекс <span class="req">*</span></label>
          <input type="text" name="complex" id="complex" maxlength="30" placeholder="№ комплекса" required
                 value="<%= fComplex == null ? "" : fComplex %>" <%= "complex".equals(errField) ? "class=\"invalid\"" : "" %>>
        </div>
      </div>
      <div class="field">
        <label for="otdel">Отдел</label>
        <input type="text" name="otdel" id="otdel" maxlength="40" placeholder="Например, ОТК"
               value="<%= fOtdel == null ? "" : fOtdel %>" <%= "otdel".equals(errField) ? "class=\"invalid\"" : "" %>>
      </div>
      <div class="row">
        <button class="btn btn-primary" type="submit" name="save" value="1">Зарегистрироваться</button>
        <button class="btn btn-ghost" type="button" id="btnCancel">Отмена</button>
      </div>
      <div class="hint">Учётная запись создаётся с уровнем доступа &laquo;Гость&raquo; (уровень 8 по классификации портала); повышение уровня — через администратора.</div>
    </form>

    <div class="links">
      <a href="login.jsp">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 12l2 2 4-4"/><rect x="3" y="3" width="18" height="18" rx="2"/></svg>
        Уже есть учётная запись
      </a>
      <a href="index.jsp">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><path d="M9 22V12h6v10"/></svg>
        На главную
      </a>
    </div>
  </div>
</div>
<script>
(function () {
  /* Показ/скрытие пароля — как на login.jsp */
  var btn = document.getElementById('eye'), inp = document.getElementById('password');
  btn.onclick = function () {
    var show = inp.type === 'password';
    inp.type = show ? 'text' : 'password';
    btn.title = show ? 'Скрыть пароль' : 'Показать пароль';
    inp.focus();
  };
  /* Отмена — возврат ко входу */
  document.getElementById('btnCancel').onclick = function () {
    window.location.href = 'login.jsp';
  };
  /* Клиентская проверка — набор правил совпадает с серверной (AddUser) */
  document.getElementById('regForm').onsubmit = function (e) {
    var required = ['user', 'password', 'email', 'Fname', 'Nname', 'complex'];
    for (var i = 0; i < required.length; i++) {
      var el = document.getElementById(required[i]);
      if (!el.value || !el.value.trim()) {
        e.preventDefault();
        el.classList.add('invalid');
        el.focus();
        return false;
      }
      el.classList.remove('invalid');
    }
    var pass = document.getElementById('password');
    if (pass.value.length < 4) {
      e.preventDefault();
      pass.classList.add('invalid');
      pass.focus();
      return false;
    }
    return true;
  };
})();
</script>
</body>
</html>
