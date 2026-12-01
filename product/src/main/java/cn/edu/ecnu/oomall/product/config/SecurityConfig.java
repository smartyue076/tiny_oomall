package cn.edu.ecnu.oomall.product.config;

import java.io.IOException;

import org.springframework.stereotype.Component;

import cn.edu.ecnu.oomall.core.auth.UserContext;
import cn.edu.ecnu.oomall.product.service.ProductService;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;

/** 从请求头读取 Session，并在请求结束时清理当前线程的身份。 */
@Component
class SessionFilter implements Filter {
    private final ProductService service;

    SessionFilter(ProductService service) {
        this.service = service;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        try {
            String sessionId = ((HttpServletRequest) request).getHeader("X-Session-Id");
            if (sessionId != null && !sessionId.isBlank()) {
                UserContext.set(service.authenticate(sessionId));
            }
            chain.doFilter(request, response);
        } finally {
            UserContext.clear();
        }
    }
}
