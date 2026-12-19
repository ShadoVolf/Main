<%--
  ============================================================================
  Страница входа на портал НПК-2 (современный интерфейс).

  Механизм авторизации не изменён - используются те же сервлеты и поля:
    - POST "user" (ID из списка) + "password" + кнопка name="login"
        -> /Registration -> /CheckUser (сессия "loginuser", переход на index.jsp);
    - POST "BarCode" -> /RegistrationBarCode -> /CheckUserBarCode;
    - кнопка name="registration" -> /registration.jsp (форма регистрации).

  Список пользователей - Login.UserClass.listAllUsers() (таблица «пользователи»).
  ============================================================================
--%>
<%@page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8"%>
<%@page import="java.util.Vector"%>
<%@page import="java.util.Collections"%>
<%@page import="java.util.Comparator"%>
<%@page import="Login.UserClass"%>
<%!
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
%>
<%
    Vector userNames = new UserClass().listAllUsers();
    try {
        Collections.sort(userNames, new Comparator() {
            public int compare(Object a, Object b) {
                String n1 = String.valueOf(((Vector) a).get(0));
                String n2 = String.valueOf(((Vector) b).get(0));
                return n1.compareToIgnoreCase(n2);
            }
        });
    } catch (Exception ignore) { /* список и без сортировки рабочий */ }
%>
<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<title>Вход — Морион НПК-2</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  * { box-sizing: border-box; }
  html, body { height: 100%; }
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
  .tabs { display: flex; gap: 6px; background: #0c1526; border: 1px solid #22304d; border-radius: 11px; padding: 4px; margin-bottom: 18px; }
  .tab {
    flex: 1; text-align: center; padding: 8px 10px; border-radius: 8px;
    font-size: 13px; font-weight: 600; color: #8fa3bf; cursor: pointer;
    border: none; background: transparent; font-family: inherit;
  }
  .tab.active { background: #1d4ed8; color: #fff; }
  .tab:not(.active):hover { color: #cfe0f5; }
  form { display: flex; flex-direction: column; gap: 12px; }
  .field label { display: block; font-size: 11.5px; font-weight: 600; color: #9fb2cc; margin: 0 0 6px 2px; text-transform: uppercase; letter-spacing: .4px; }
  .sel-wrap { position: relative; }
  select, input[type="password"], input[type="text"] {
    width: 100%; padding: 11px 38px 11px 13px;
    background: #0c1526; color: #e2e8f0;
    border: 1px solid #2a3a5c; border-radius: 10px;
    font-size: 14px; font-family: inherit;
    outline: none; transition: border-color .15s, box-shadow .15s;
    appearance: none; -webkit-appearance: none;
  }
  select { cursor: pointer; }
  select:focus, input:focus { border-color: #38bdf8; box-shadow: 0 0 0 3px rgba(56,189,248,.16); }
  .sel-wrap::after {
    content: ""; position: absolute; right: 14px; top: 50%; margin-top: -2px;
    border: 5px solid transparent; border-top-color: #7d93b4; pointer-events: none;
  }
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
  .links { margin-top: auto; padding-top: 18px; display: flex; flex-wrap: wrap; gap: 16px; border-top: 1px solid #1d2a44; }
  .links a { color: #7dd3fc; font-size: 12.5px; text-decoration: none; display: inline-flex; align-items: center; gap: 6px; }
  .links a:hover { text-decoration: underline; }
  .err {
    display: none; background: #451a1a; border: 1px solid #b91c1c; color: #fecaca;
    border-radius: 10px; padding: 10px 13px; font-size: 12.5px; margin-bottom: 4px;
  }
  .err.show { display: block; }
  @media (max-width: 760px) {
    .card { grid-template-columns: 1fr; max-width: 460px; }
    .brand { padding: 24px 24px 20px; gap: 10px; }
    .brand h1 { font-size: 20px; margin-top: 8px; }
    .feats { display: none; }
    .panel { padding: 22px 22px 20px; }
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
    <h1>Вход на портал</h1>
    <p>Журнал ПСИ, маркировка, файловый архив установок и контроль синхронизации баз данных — в одном интерфейсе.</p>
    <div class="feats">
      <div class="feat"><svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"/></svg>Журнал испытаний и МСК</div>
      <div class="feat"><svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"/></svg>Контроль синхронизации MySQL / MSSQL</div>
      <div class="feat"><svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"/></svg>Архив ZIP-файлов с установок</div>
    </div>
    <div class="foot">&copy; НПК-2, предприятие &laquo;Морион&raquo;</div>
  </div>
  <div class="panel">
    <h2>Авторизация</h2>
    <div class="sub">Выберите пользователя и введите пароль либо личный код</div>
    <div class="err" id="err"></div>
    <div class="tabs" role="tablist">
      <button class="tab active" type="button" id="tabPass" role="tab" aria-selected="true">Пароль</button>
      <button class="tab" type="button" id="tabCode" role="tab" aria-selected="false">Личный код</button>
    </div>

    <form action="Registration" method="post" id="formPass" autocomplete="on">
      <div class="field">
        <label for="user">Пользователь</label>
        <div class="sel-wrap">
          <select name="user" id="user" required>
            <%
              for (int i = 0; i < userNames.size(); i++) {
                  Vector u = (Vector) userNames.get(i);
            %>
            <option value="<%= esc(String.valueOf(u.get(1))) %>"><%= esc(String.valueOf(u.get(0))) %></option>
            <%
              }
            %>
          </select>
        </div>
      </div>
      <div class="field">
        <label for="password">Пароль</label>
        <div class="pass-wrap">
          <input type="password" name="password" id="password" placeholder="Введите пароль" autocomplete="current-password">
          <button class="eye" type="button" id="eye" title="Показать пароль" aria-label="Показать или скрыть пароль">
            <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7z"/><circle cx="12" cy="12" r="3"/></svg>
          </button>
        </div>
      </div>
      <div class="row">
        <button class="btn btn-primary" type="submit" name="login" value="1">Войти</button>
        <button class="btn btn-ghost" type="submit" name="registration" value="1">Регистрация</button>
      </div>
      <div class="hint">Нет учётной записи? Нажмите &laquo;Регистрация&raquo; — заполните короткую форму, и администратор выдаст доступ.</div>
    </form>

    <form action="RegistrationBarCode" method="post" id="formCode" style="display:none">
      <div class="field">
        <label for="BarCode">Личный идентификационный код</label>
        <div class="pass-wrap">
          <input type="password" name="BarCode" id="BarCode" placeholder="Считайте личный код сканером" autocomplete="off">
          <button class="eye" type="button" id="eye2" title="Показать код" aria-label="Показать или скрыть код">
            <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7z"/><circle cx="12" cy="12" r="3"/></svg>
          </button>
        </div>
      </div>
      <div class="row">
        <button class="btn btn-primary" type="submit">Войти по коду</button>
      </div>
      <div class="hint">Личный код напечатан на пропуске — отсканируйте его или введите вручную.</div>
    </form>

    <div class="links">
      <a href="http://10.0.7.14:3000">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="4" width="20" height="16" rx="2"/><path d="m22 7-8.97 5.7a1.94 1.94 0 0 1-2.06 0L2 7"/></svg>
        Почта
      </a>
      <a href="GetAddressBook">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M6 2v14a2 2 0 0 0 2 2h14"/><path d="M18 22V8a2 2 0 0 0-2-2H2"/></svg>
        Список адресатов
      </a>
    </div>
  </div>
</div>
<script>
(function () {
  var tabPass = document.getElementById('tabPass');
  var tabCode = document.getElementById('tabCode');
  var formPass = document.getElementById('formPass');
  var formCode = document.getElementById('formCode');
  function show(pass) {
    tabPass.className = 'tab' + (pass ? ' active' : '');
    tabCode.className = 'tab' + (pass ? '' : ' active');
    tabPass.setAttribute('aria-selected', pass ? 'true' : 'false');
    tabCode.setAttribute('aria-selected', pass ? 'false' : 'true');
    formPass.style.display = pass ? '' : 'none';
    formCode.style.display = pass ? 'none' : '';
    (pass ? document.getElementById('password') : document.getElementById('BarCode')).focus();
  }
  tabPass.onclick = function () { show(true); };
  tabCode.onclick = function () { show(false); };

  function bindEye(btnId, inputId) {
    var btn = document.getElementById(btnId), inp = document.getElementById(inputId);
    btn.onclick = function () {
      var show = inp.type === 'password';
      inp.type = show ? 'text' : 'password';
      btn.title = show ? 'Скрыть' : 'Показать';
      inp.focus();
    };
  }
  bindEye('eye', 'password');
  bindEye('eye2', 'BarCode');
})();
</script>
</body>
</html>
