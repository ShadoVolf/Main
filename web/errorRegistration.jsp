<%--
  ============================================================================
  Ошибка регистрации (современный интерфейс, как login.jsp).

  Сюда попадаем только при сбое записи в БД (по прежней логике AddUser).
  Все ошибки валидации и дубликата логина AddUser теперь возвращает forward-ом
  на registration.jsp с баннером и заполненными полями — сюда ведёт только
  невозможность INSERT (БД недоступна, сбой SQL).
  ============================================================================
--%>
<%@page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8"%>
<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<title>Ошибка регистрации — Морион НПК-2</title>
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
    background: linear-gradient(160deg, #3f1d20 0%, #7f1d1d 100%);
    position: relative; overflow: hidden;
  }
  .head::after {
    content: ""; position: absolute; right: -70px; bottom: -70px;
    width: 240px; height: 240px; border-radius: 50%;
    background: radial-gradient(circle, rgba(252,165,165,.14), transparent 70%);
  }
  .err-ico {
    width: 52px; height: 52px; border-radius: 14px;
    background: rgba(248,113,113,.16);
    border: 1px solid rgba(248,113,113,.45);
    display: flex; align-items: center; justify-content: center;
    color: #f87171; margin-bottom: 14px;
  }
  .head h1 { margin: 0; font-size: 22px; line-height: 1.3; color: #fff; font-weight: 700; }
  .head p { margin: 8px 0 0; font-size: 13.5px; line-height: 1.55; color: #fecaca; }
  .body { padding: 26px 34px 28px; }
  .note {
    background: #451a1a; border: 1px solid #b91c1c; border-radius: 12px;
    padding: 12px 14px; font-size: 12.5px; color: #fecaca; line-height: 1.55;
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
  }
  @media (prefers-reduced-motion: reduce) { * { transition: none !important; } }
</style>
</head>
<body>
<div class="card">
  <div class="head">
    <div class="err-ico">
      <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M12 8v4M12 16h.01"/></svg>
    </div>
    <h1>Не удалось завершить регистрацию</h1>
    <p>Данные не были записаны в базу. Повторите попытку — при повторной ошибке обратитесь к администратору.</p>
  </div>
  <div class="body">
    <div class="note">Сбой при сохранении в таблицу &laquo;пользователи&raquo;: сервер базы данных мог быть недоступен в момент регистрации. Проверьте введённые данные и попробуйте снова; если ошибка повторяется — сообщите администратору портала.</div>
    <div class="row-actions">
      <a class="btn btn-primary" href="registration.jsp">Повторить регистрацию</a>
      <a class="btn btn-ghost" href="login.jsp">На страницу входа</a>
    </div>
  </div>
</div>
</body>
</html>
