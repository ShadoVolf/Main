# Изменения от 31.12.2026: маркировка в веб вместо аплета (ветка `feature/marker-web`)

- Удалён `build/web/JavaMarker.jar` и все ссылки на проект JavaMarker
  (`nbproject/project.properties`, `project.xml`, `build-impl.xml`).
- `marker.jsp` больше не содержит `<applet>`: вкладки «Журнал маркировки», «Скрипты»,
  «Картинки»; данные — `markerData.jsp` + `servlets.marker.web.MarkerWeb` (см. `docs/marker.md`).
- Исправлена ссылка «Назад» (вела на недоступный `measure.jsp`); меню страницы — как у
  остальных разделов портала; вход без сессии → `login.jsp`.
- Тест `MarkerWebTest` (4 сценария, без БД). Сборка JDK 7 и компиляция обеих страниц
  Jasper'ом проходят.

Не пересобран `dist/Main.war` — перед развёртыванием собрать проект («Clean and Build»).
