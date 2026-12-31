/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import java.io.IOException;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Сервлетный фильтр, журналирующий каждый HTTP-запрос в локальный журнал:
 * метод и путь, HTTP-статус, длительность, пользователь, IP, а также
 * исключение, вышедшее из сервлета/JSP (с полным стеком).
 *
 * Сам фильтр ничего не решает об ответе: исключения пробрасываются дальше
 * (как и без фильтра), в finally только формируется запись.
 * Когда журнал отключён, цепочка вызывается напрямую (без накладных расходов).
 *
 * Регистрация — в web.xml (filter OpLogRequestFilter, mapping /*, REQUEST).
 */
public final class OpLogRequestFilter implements Filter {

    @Override
    public void init(FilterConfig filterConfig) {
        // настройками управляет OpLogContextListener
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest) || !(response instanceof HttpServletResponse)) {
            chain.doFilter(request, response);
            return;
        }
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;
        OpLog log = OpLog.get();
        if (log.getConfig() == null) {
            chain.doFilter(request, response);
            return;
        }
        long start = System.currentTimeMillis();
        Throwable failure = null;
        try {
            chain.doFilter(request, response);
        } catch (ServletException e) {
            failure = e;
            throw e;
        } catch (IOException e) {
            failure = e;
            throw e;
        } catch (RuntimeException e) {
            failure = e;
            throw e;
        } catch (Error e) {
            failure = e;
            throw e;
        } finally {
            log.request(req, resp, start, failure);
        }
    }

    @Override
    public void destroy() {
        // ничего не держит
    }
}
